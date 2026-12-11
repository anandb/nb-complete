#!/usr/bin/env python3
"""Probe an ACP harness over stdio and print the configuration it implies.

The NetBeans plugin launches ACP agents as a child process and speaks
newline-delimited JSON-RPC 2.0 over stdin/stdout. This script performs the
same handshake a client does (initialize, session/new), records what the
agent advertises, optionally exercises the session methods, and emits the
capability facts that decide the entry in
``src/main/resources/github/anandb/netbeans/model/harness-catalog.yaml``.

Usage:
    python3 scripts/probe_acp.py --command junie --launch-args "--acp=true"
    python3 scripts/probe_acp.py --command junie --prompt "reply with exactly: pong"
    python3 scripts/probe_acp.py --command junie --model-id junie-lite --prompt "count to 50" \
        --steer "also mention BANANA" --json /tmp/junie.json
    python3 scripts/probe_acp.py --command junie --exercise --json /tmp/junie.json

Only the Python standard library is used. The probe never writes to the
agent's transcript beyond the optional prompt, and always terminates the
child process group on exit.
"""

from __future__ import annotations

import argparse
import json
import os
import queue
import signal
import subprocess
import sys
import threading
import time
from dataclasses import dataclass, field
from typing import Any

JSONRPC_VERSION = "2.0"
PROTOCOL_VERSION = 1

# ACP session capabilities the plugin captures per connection.
SESSION_CAPABILITIES = ("close", "delete", "fork", "resume", "list", "load")


class RpcError(RuntimeError):
    """A JSON-RPC error response returned by the agent."""

    def __init__(self, code: int, message: str, data: Any = None):
        super().__init__(f"{code}: {message}")
        self.code = code
        self.message = message
        self.data = data


@dataclass
class AgentRequest:
    """An inbound request from the agent that the client must answer."""

    id: Any
    method: str
    params: Any


class AcpProbe:
    """A minimal ACP client: one writer lock, one reader thread, no retries."""

    def __init__(self, argv: list[str], cwd: str, startup_delay: float):
        self.argv = argv
        self.cwd = cwd
        self.startup_delay = startup_delay
        self.process: subprocess.Popen[str] | None = None
        self._write_lock = threading.Lock()
        self._next_id = 0
        self._pending: dict[int, queue.Queue[Any]] = {}
        self._pending_lock = threading.Lock()
        self._reader: threading.Thread | None = None
        self._stderr_thread: threading.Thread | None = None
        self.stderr_lines: list[str] = []
        self.updates: list[dict[str, Any]] = []
        self.agent_notifications: list[dict[str, Any]] = []
        self.agent_requests: list[dict[str, Any]] = []
        self._closed = threading.Event()

    # -- process lifecycle -------------------------------------------------

    def start(self) -> None:
        self.process = subprocess.Popen(
            self.argv,
            cwd=self.cwd,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            encoding="utf-8",
            errors="replace",
            bufsize=1,
            start_new_session=True,
        )
        self._reader = threading.Thread(target=self._read_loop, name="acp-reader", daemon=True)
        self._reader.start()
        self._stderr_thread = threading.Thread(target=self._drain_stderr, name="acp-stderr", daemon=True)
        self._stderr_thread.start()
        time.sleep(self.startup_delay)

    def stop(self) -> None:
        self._closed.set()
        process = self.process
        if process is None:
            return
        try:
            if process.poll() is None and process.stdin is not None:
                process.stdin.close()
        except OSError:
            pass
        try:
            os.killpg(process.pid, signal.SIGTERM)
        except OSError:
            pass
        try:
            process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except OSError:
                pass
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                pass
        for thread in (self._reader, self._stderr_thread):
            if thread is not None:
                thread.join(timeout=2)

    # -- transport ---------------------------------------------------------

    def _drain_stderr(self) -> None:
        process = self.process
        if process is None or process.stderr is None:
            return
        for line in process.stderr:
            self.stderr_lines.append(line.rstrip("\n"))

    def _read_loop(self) -> None:
        process = self.process
        if process is None or process.stdout is None:
            return
        for line in process.stdout:
            line = line.strip()
            if not line:
                continue
            try:
                message = json.loads(line)
            except json.JSONDecodeError:
                self.stderr_lines.append(f"[non-JSON stdout] {line}")
                continue
            self._dispatch(message)
        self._closed.set()
        with self._pending_lock:
            pending = list(self._pending.values())
            self._pending.clear()
        for waiter in pending:
            waiter.put(None)

    def _dispatch(self, message: dict[str, Any]) -> None:
        method = message.get("method")
        if method is not None and "id" in message:
            request = AgentRequest(message["id"], method, message.get("params"))
            self.agent_requests.append({"method": method, "params": request.params})
            self._answer(request)
            return
        if method is not None:
            entry = {"method": method, "params": message.get("params")}
            if method == "session/update":
                update = message.get("params") or {}
                self.updates.append(update.get("update") or update)
            else:
                self.agent_notifications.append(entry)
            return
        if "id" in message:
            with self._pending_lock:
                waiter = self._pending.pop(message["id"], None)
            if waiter is not None:
                waiter.put(message)
            return
        # A response without a pending request is a protocol violation; keep it.
        self.agent_notifications.append({"method": "<stray response>", "params": message})

    def _answer(self, request: AgentRequest) -> None:
        """Answer client-side requests the probe does not implement."""
        if request.method == "session/request_permission":
            result = {"outcome": {"outcome": "cancelled"}}
        elif request.method == "fs/read_text_file":
            try:
                path = (request.params or {}).get("path", "")
                with open(path, "r", encoding="utf-8", errors="replace") as handle:
                    result = {"content": handle.read()}
            except OSError as exc:
                self._send_error(request.id, -32603, f"cannot read file: {exc}")
                return
        else:
            # The plugin advertises fs read/write and no terminal. Anything else
            # is answered method-not-found, which a tolerant agent ignores.
            self._send_error(request.id, -32601, f"method not found: {request.method}")
            return
        self._send({"jsonrpc": JSONRPC_VERSION, "id": request.id, "result": result})

    def _send(self, message: dict[str, Any]) -> None:
        process = self.process
        if process is None or process.stdin is None or process.stdin.closed:
            raise RpcError(-32000, "agent stdin is closed")
        payload = json.dumps(message, separators=(",", ":"))
        with self._write_lock:
            process.stdin.write(payload + "\n")
            process.stdin.flush()

    def _send_error(self, request_id: Any, code: int, message: str) -> None:
        self._send({"jsonrpc": JSONRPC_VERSION, "id": request_id,
                    "error": {"code": code, "message": message}})

    def notify(self, method: str, params: Any = None) -> None:
        message: dict[str, Any] = {"jsonrpc": JSONRPC_VERSION, "method": method}
        if params is not None:
            message["params"] = params
        self._send(message)

    def request(self, method: str, params: Any, timeout: float) -> Any:
        self._next_id += 1
        request_id = self._next_id
        waiter: queue.Queue[Any] = queue.Queue(maxsize=1)
        with self._pending_lock:
            self._pending[request_id] = waiter
        self._send({"jsonrpc": JSONRPC_VERSION, "id": request_id,
                    "method": method, "params": params})
        try:
            response = waiter.get(timeout=timeout)
        except queue.Empty:
            with self._pending_lock:
                self._pending.pop(request_id, None)
            raise RpcError(-32000, f"{method} timed out after {timeout:g}s") from None
        if response is None:
            raise RpcError(-32000, f"{method}: agent closed the connection")
        if "error" in response:
            error = response["error"] or {}
            raise RpcError(error.get("code", -32000), error.get("message", "unknown error"),
                           error.get("data"))
        return response.get("result")


# -- probing ---------------------------------------------------------------


@dataclass
class ProbeReport:
    command: list[str]
    cwd: str
    initialize: Any = None
    auth_methods: list[dict[str, Any]] = field(default_factory=list)
    session_new_error: str | None = None
    session_id: str | None = None
    models: Any = None
    modes: Any = None
    config_options: Any = None
    methods: dict[str, Any] = field(default_factory=dict)
    prompt_result: Any = None
    steer_result: Any = None
    steer_error: str | None = None
    update_types: list[str] = field(default_factory=list)
    chunk_message_ids: bool | None = None
    usage_updates: int = 0
    stderr_tail: list[str] = field(default_factory=list)

    def as_json(self) -> dict[str, Any]:
        return {
            "command": self.command,
            "cwd": self.cwd,
            "initialize": self.initialize,
            "authMethods": self.auth_methods,
            "sessionNewError": self.session_new_error,
            "sessionId": self.session_id,
            "models": self.models,
            "modes": self.modes,
            "configOptions": self.config_options,
            "methods": self.methods,
            "promptResult": self.prompt_result,
            "steerResult": self.steer_result,
            "steerError": self.steer_error,
            "updateTypes": self.update_types,
            "chunkMessageIds": self.chunk_message_ids,
            "usageUpdates": self.usage_updates,
            "stderrTail": self.stderr_tail,
        }


def _try(report: ProbeReport, probe: AcpProbe, name: str, method: str, params: Any,
         timeout: float) -> Any:
    """Runs a method and records the outcome; returns the result or an error marker."""
    try:
        result = probe.request(method, params, timeout)
        report.methods[name] = {"ok": True, "result": result}
        return result
    except RpcError as exc:
        report.methods[name] = {"ok": False, "error": {"code": exc.code,
                                                       "message": exc.message,
                                                       "data": exc.data}}
        return None


def _session_capabilities(initialize: Any) -> dict[str, bool]:
    caps = ((initialize or {}).get("agentCapabilities") or {}).get("sessionCapabilities") or {}
    return {name: name in caps for name in SESSION_CAPABILITIES}


def _mode_ids(modes: Any) -> list[str]:
    if not isinstance(modes, dict):
        return []
    return [mode.get("id") for mode in modes.get("availableModes") or [] if mode.get("id")]


def _config_ids(config_options: Any) -> list[str]:
    if not isinstance(config_options, list):
        return []
    return [option.get("id") for option in config_options if option.get("id")]


def _first_free_value(option: dict[str, Any]) -> Any:
    """Picks a harmless value for a config option: the current one."""
    if "currentValue" in option:
        return option["currentValue"]
    values = option.get("options") or []
    if values and isinstance(values[0], dict):
        return values[0].get("value")
    return None


def _prompt_with_steer(report: ProbeReport, probe_client: AcpProbe, args: argparse.Namespace,
                       updates_before: int) -> None:
    """Starts a prompt, sends `_session/steering` mid-turn, then waits for the turn."""
    outcome: dict[str, Any] = {}
    prompt_params = {"sessionId": report.session_id,
                     "prompt": [{"type": "text", "text": args.prompt}]}

    def run_prompt() -> None:
        try:
            outcome["result"] = probe_client.request("session/prompt", prompt_params,
                                                     args.prompt_timeout)
        except RpcError as exc:
            outcome["error"] = exc

    thread = threading.Thread(target=run_prompt, name="acp-prompt", daemon=True)
    thread.start()
    deadline = time.monotonic() + args.steer_delay
    while time.monotonic() < deadline:
        if any((update.get("sessionUpdate") or update.get("type")) == "agent_message_chunk"
               for update in probe_client.updates[updates_before:]):
            break
        time.sleep(0.05)
    params = {
        "sessionId": report.session_id,
        "prompt": [{"type": "text", "text": args.steer}],
        "_meta": {"steering": {"idleBehavior": "promptRequired"}},
    }
    try:
        report.steer_result = probe_client.request("_session/steering", params, args.timeout)
        report.methods["_session/steering"] = {"ok": True, "result": report.steer_result}
    except RpcError as exc:
        report.steer_error = f"{exc.code}: {exc.message}"
        report.methods["_session/steering"] = {
            "ok": False, "error": {"code": exc.code, "message": exc.message, "data": exc.data}}
    thread.join(args.prompt_timeout + 5)
    if "result" in outcome:
        report.prompt_result = outcome["result"]
        report.methods["session/prompt"] = {"ok": True, "result": outcome["result"]}
    else:
        error = outcome.get("error")
        if isinstance(error, RpcError):
            report.methods["session/prompt"] = {
                "ok": False, "error": {"code": error.code, "message": error.message,
                                       "data": error.data}}


def probe(args: argparse.Namespace) -> ProbeReport:
    argv = [args.command, *args.launch_args.split()] if args.launch_args else [args.command]
    report = ProbeReport(command=argv, cwd=args.cwd)
    probe_client = AcpProbe(argv, args.cwd, args.startup_delay)
    try:
        probe_client.start()
        initialize_params = {
            "protocolVersion": PROTOCOL_VERSION,
            "clientCapabilities": {
                "fs": {"readTextFile": True, "writeTextFile": False},
                "terminal": False,
            },
            "clientInfo": {"name": "beanbot-acp-probe", "version": "1.0"},
        }
        report.initialize = probe_client.request("initialize", initialize_params, args.timeout)
        agent_caps = (report.initialize or {}).get("agentCapabilities") or {}
        report.auth_methods = (report.initialize or {}).get("authMethods") or []
        session_caps = _session_capabilities(report.initialize)
        report.methods["sessionCapabilities"] = session_caps
        report.methods["promptCapabilities"] = agent_caps.get("promptCapabilities") or {}
        report.methods["mcpCapabilities"] = agent_caps.get("mcpCapabilities") or {}
        report.methods["loadSession"] = bool((report.initialize or {}).get("loadSession")
                                             or agent_caps.get("loadSession"))
        report.methods["steering"] = (((report.initialize or {}).get("_meta") or {})
                                      .get("steering") or {})

        if args.authenticate is not None:
            method = next((m for m in report.auth_methods
                           if m.get("id") == args.authenticate), None)
            if method is None:
                method = next((m for m in report.auth_methods
                               if m.get("type") == "env_var"), None)
            if method is None and report.auth_methods:
                method = report.auth_methods[0]
            if method is None:
                report.methods["authenticate"] = {"ok": False, "error": "no auth method advertised"}
            else:
                _try(report, probe_client, "authenticate", "authenticate",
                     {"methodId": method.get("id")}, args.timeout)

        created = _try(report, probe_client, "session/new", "session/new",
                       {"cwd": args.cwd, "mcpServers": [], "additionalDirectories": []},
                       args.timeout)
        if created is None:
            error = report.methods.get("session/new", {}).get("error") or {}
            report.session_new_error = f"{error.get('code')}: {error.get('message')}"
            return report
        report.session_id = created.get("sessionId")
        report.models = created.get("models")
        report.modes = created.get("modes")
        report.config_options = created.get("configOptions")

        if args.model_id:
            # Some agents answer -32002 until a model is selected even though
            # session/new carried no model option (Junie).
            _try(report, probe_client, "session/set_model", "session/set_model",
                 {"sessionId": report.session_id, "modelId": args.model_id}, args.timeout)
            time.sleep(1.0)  # let the server publish its model config option

        if args.exercise:
            mode_ids = _mode_ids(report.modes)
            if not mode_ids:
                # Some agents (Junie) report modes only as a config option with id "mode".
                for option in report.config_options or []:
                    if option.get("id") == "mode":
                        mode_ids = [value.get("value") for value in option.get("options") or []
                                    if value.get("value")]
            if mode_ids:
                _try(report, probe_client, "session/set_mode", "session/set_mode",
                     {"sessionId": report.session_id, "modeId": mode_ids[-1]}, args.timeout)
            for option in report.config_options or []:
                value = _first_free_value(option)
                if value is not None:
                    _try(report, probe_client, f"session/set_config_option[{option.get('id')}]",
                         "session/set_config_option",
                         {"sessionId": report.session_id, "configId": option.get("id"),
                          "value": value}, args.timeout)
            current_model = (report.models or {}).get("currentModelId")
            if current_model:
                _try(report, probe_client, "session/set_model", "session/set_model",
                     {"sessionId": report.session_id, "modelId": current_model}, args.timeout)

        if session_caps.get("list"):
            _try(report, probe_client, "session/list", "session/list",
                 {"cwd": args.cwd}, args.timeout)

        if args.prompt:
            if args.prompt_delay > 0:
                time.sleep(args.prompt_delay)
            updates_before = len(probe_client.updates)
            if args.steer:
                _prompt_with_steer(report, probe_client, args, updates_before)
            else:
                report.prompt_result = _try(
                    report, probe_client, "session/prompt", "session/prompt",
                    {"sessionId": report.session_id,
                     "prompt": [{"type": "text", "text": args.prompt}]},
                    args.prompt_timeout)
            for update in probe_client.updates[updates_before:]:
                kind = update.get("sessionUpdate") or update.get("type")
                if kind and kind not in report.update_types:
                    report.update_types.append(kind)
                if kind == "usage_update":
                    report.usage_updates += 1
                if kind == "agent_message_chunk" and report.chunk_message_ids is None:
                    report.chunk_message_ids = bool(update.get("messageId"))
        if session_caps.get("close") and report.session_id:
            _try(report, probe_client, "session/close", "session/close",
                 {"sessionId": report.session_id}, args.timeout)
        report.stderr_tail = probe_client.stderr_lines[-20:]
        return report
    finally:
        probe_client.stop()


# -- reporting -------------------------------------------------------------


def render(report: ProbeReport) -> str:
    init = report.initialize or {}
    agent = init.get("agentInfo") or {}
    caps = init.get("agentCapabilities") or {}
    session_caps = report.methods.get("sessionCapabilities") or {}
    lines = [
        f"command: {' '.join(report.command)}",
        f"agent: {agent.get('name', '?')} {agent.get('version', '')}".rstrip(),
        f"cwd: {report.cwd}",
        "",
        "initialize",
        f"  loadSession: {report.methods.get('loadSession')}",
        f"  sessionCapabilities: {', '.join(k for k, v in session_caps.items() if v) or '(none)'}",
        f"  promptCapabilities: {json.dumps(report.methods.get('promptCapabilities'))}",
        f"  mcpCapabilities: {json.dumps(report.methods.get('mcpCapabilities'))}",
        f"  steering: {json.dumps(report.methods.get('steering'))}",
    ]
    if report.auth_methods:
        lines.append("  authMethods:")
        for method in report.auth_methods:
            lines.append(f"    - {json.dumps(method)}")
    lines.append("")
    if report.session_new_error:
        lines += ["session/new FAILED", f"  {report.session_new_error}",
                  "  -> the harness needs authentication or a configured provider before ACP works"]
    else:
        lines.append(f"session/new: {report.session_id}")
        lines.append(f"  models: {json.dumps(report.models)}")
        lines.append(f"  modes: {json.dumps([m.get('id') for m in (report.modes or {}).get('availableModes') or []])}")
        lines.append(f"  configOptions: {json.dumps([o.get('id') for o in report.config_options or []])}")
        for name, outcome in report.methods.items():
            if name in ("sessionCapabilities", "promptCapabilities", "mcpCapabilities",
                        "loadSession", "steering"):
                continue
            if not isinstance(outcome, dict) or "ok" not in outcome:
                continue
            if outcome["ok"]:
                if name == "_session/steering":
                    lines.append(f"  {name}: {json.dumps(outcome['result'])}")
                else:
                    lines.append(f"  {name}: ok")
            else:
                error = outcome["error"]
                lines.append(f"  {name}: {error.get('code')} {error.get('message')}")
        if report.update_types:
            lines.append(f"  updates: {', '.join(report.update_types)}")
        if report.chunk_message_ids is not None:
            lines.append(f"  chunk messageId: {report.chunk_message_ids}")
        if report.usage_updates:
            lines.append(f"  usage_update frames: {report.usage_updates}")
    if report.stderr_tail:
        lines += ["", "stderr (tail)"] + [f"  {line}" for line in report.stderr_tail]
    return "\n".join(lines)


def catalog_snippet(report: ProbeReport, harness_id: str, display_name: str,
                    binary_name: str, icon_base: str) -> str:
    """Prints a YAML skeleton for harness-catalog.yaml with detected flags."""
    init = report.initialize or {}
    caps = init.get("agentCapabilities") or {}
    session_caps = report.methods.get("sessionCapabilities") or {}
    modes = _mode_ids(report.modes)
    config_ids = _config_ids(report.config_options)
    prompt_caps = caps.get("promptCapabilities") or {}
    mcp_caps = caps.get("mcpCapabilities") or {}
    has_models = isinstance(report.models, dict)
    steering = (report.methods.get("steering") or {}).get("supported") is True
    set_mode = report.methods.get("session/set_mode", {}).get("ok", False)
    set_model = report.methods.get("session/set_model", {}).get("ok", False)
    set_config = any(name.startswith("session/set_config_option[")
                     and outcome.get("ok") for name, outcome in report.methods.items())

    lines = [
        "# Detected by scripts/probe_acp.py; review every line before committing.",
        f"  - id: {json.dumps(harness_id)}",
        f"    displayName: {json.dumps(display_name)}",
        f"    iconBase: {json.dumps(icon_base)}",
        f"    binaryNames: [{json.dumps(binary_name)}]",
        f"    launchArgs: {json.dumps(' '.join(report.command[1:]))}",
        "    requiresMessageQueue: true",
    ]
    if not report.methods.get("loadSession"):
        lines.append("    # initialize does not advertise loadSession")
    if session_caps.get("list"):
        lines.append("    supportsSessionList: true")
    else:
        lines.append("    supportsSessionList: false")
    if modes:
        lines.append(f"    # modes: {', '.join(modes)}")
    lines.append(f"    supportsSessionSetMode: {'true' if set_mode else 'false'}")
    lines.append(f"    supportsSessionSetConfigOption: {'true' if set_config else 'false'}")
    lines.append(f"    supportsSessionSetModel: {'true' if set_model else 'false'}")
    if has_models:
        lines.append(f"    # models block: current={ (report.models or {}).get('currentModelId') }")
    else:
        lines.append("    # supportsModelSelection: unknown (no models block; may be auth-gated)")
    if report.chunk_message_ids is True:
        lines.append("    supportsMessageIds: true")
    elif report.chunk_message_ids is False:
        lines.append("    supportsMessageIds: false")
    else:
        lines.append("    # supportsMessageIds: unknown (run with --prompt to see chunk messageId)")
    if any(name.startswith("session/set_config_option[model]")
           for name in report.methods):
        lines.append("    # model also accepts session/set_config_option")
    if report.steer_result is not None:
        lines.append(f"    # _session/steering outcome: {report.steer_result}")
    if not steering:
        lines.append("    # no _meta.steering: keep requiresMessageQueue")
    lines.append(f"    # promptCapabilities: image={bool(prompt_caps.get('image'))}, "
                 f"embeddedContext={bool(prompt_caps.get('embeddedContext'))}, "
                 f"audio={bool(prompt_caps.get('audio'))}")
    lines.append(f"    # mcpCapabilities: stdio={bool(mcp_caps.get('stdio'))}, "
                 f"http={bool(mcp_caps.get('http'))}, sse={bool(mcp_caps.get('sse'))}")
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Probe an ACP harness over stdio.")
    parser.add_argument("--command", default="junie", help="agent binary (default: junie)")
    parser.add_argument("--launch-args", default="--acp=true",
                        help="arguments that start the ACP server (default: --acp=true)")
    parser.add_argument("--cwd", default=os.getcwd(), help="session working directory")
    parser.add_argument("--startup-delay", type=float, default=0.5,
                        help="seconds to wait after spawn before initialize")
    parser.add_argument("--timeout", type=float, default=60.0, help="per-request timeout")
    parser.add_argument("--prompt-timeout", type=float, default=180.0,
                        help="timeout for session/prompt")
    parser.add_argument("--prompt-delay", type=float, default=0.0,
                        help="seconds to wait before session/prompt (model discovery can lag startup)")
    parser.add_argument("--exercise", action="store_true",
                        help="call set_mode/set_config_option/set_model on the test session")
    parser.add_argument("--prompt", help="send this text as one session/prompt")
    parser.add_argument("--model-id",
                        help="select this model with session/set_model after session/new")
    parser.add_argument("--steer", help="send this text through _session/steering during --prompt")
    parser.add_argument("--steer-delay", type=float, default=30.0,
                        help="seconds to wait for the first response chunk before steering")
    parser.add_argument("--authenticate", metavar="METHOD_ID",
                        help="call authenticate with this method id (or the first advertised one)")
    parser.add_argument("--json", metavar="PATH", help="write the full report as JSON")
    parser.add_argument("--snippet", action="store_true",
                        help="print a harness-catalog.yaml skeleton")
    parser.add_argument("--harness-id", default="junie")
    parser.add_argument("--display-name", default="Junie")
    parser.add_argument("--binary-name", default="junie")
    parser.add_argument("--icon-base", default="junie")
    args = parser.parse_args(argv)
    if args.steer and not args.prompt:
        parser.error("--steer requires --prompt")

    try:
        report = probe(args)
    except (OSError, RpcError) as exc:
        print(f"probe failed: {exc}", file=sys.stderr)
        return 1

    print(render(report))
    if args.snippet:
        print("\n# harness-catalog.yaml skeleton")
        print(catalog_snippet(report, args.harness_id, args.display_name,
                              args.binary_name, args.icon_base))
    if args.json:
        with open(args.json, "w", encoding="utf-8") as handle:
            json.dump(report.as_json(), handle, indent=2)
            handle.write("\n")
        print(f"\nJSON report: {args.json}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
