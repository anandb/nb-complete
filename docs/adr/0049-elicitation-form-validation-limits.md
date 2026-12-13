# ADR 0049: Elicitation form validation limits

- **Status:** Accepted
- **Date:** 2026-12-13
- **Deciders:** Anand Balasubramanian
- **Related:** `ui/permission/ElicitationFormBuilder`, `manager/AcpRequestRouter#handleCreateElicitation`, `model/ElicitationRecords`, ACP `elicitation/create`

## Context

An `elicitation/create` request carries a JSON Schema written by the agent, not by us. Every
constraint in it is an instruction to render and validate a form, and the whole schema is
untrusted input: the plugin builds Swing fields from it and validates the answer on the EDT,
in a `DocumentListener` that fires on every keystroke.

Two shapes from that schema cannot be honored safely:

- **`pattern`.** A regular expression supplied over the wire is compiled and executed against
  text the user types. Java's backtracking engine has no timeout, and input length bounds
  (4096 characters) are far above what an ambiguous expression such as `(a+)+$` needs to blow
  up exponentially. Running it per keystroke on the EDT is an IDE freeze the agent controls.
- **Choice lists on scalar types.** `enum`/`oneOf`/`anyOf` arrive on `integer`, `number` and
  `boolean` properties too. The advertised contract renders typed choices only for `string`
  (single select) and `array` (multi select); a numeric field that ignores its own `enum`
  accepts values the schema forbids and answers `accept` with them.

Both need a client-side rule, because leaving them to chance produces either a hung UI or a
schema-violating answer the agent must reject anyway.

## Decision

1. **The client does not validate `pattern`.** `ElicitationFormBuilder` neither compiles nor
   matches the schema's regular expression. `required`, `minLength`/`maxLength` and `format`
   are still enforced; `pattern` is enforced by the agent when it consumes the answer. A schema
   pattern is never executed on the EDT, so no agent can wedge the IDE through it.
2. **A choice list on a scalar type is unrenderable, and unrenderable means cancel.**
   `AcpRequestRouter#parseElicitationProperty` returns `null` for `integer`/`number`/`boolean`
   properties that declare `enum`/`oneOf` choices, and a request whose schema contains any
   unrenderable property answers `{ "action": "cancel" }` instead of showing a partial form.
   The same rule already applies to unknown property types and to array properties without a
   choice list: we never answer `accept` with a shape the schema did not request.

## Alternatives considered

- **Time-bounded regex match through a custom `CharSequence`.** Rejected: the check is still a
  per-keystroke guess, and a timeout silently turns a required constraint into a no-op that
  looks enforced. The agent validates `pattern` on its side regardless.
- **Validate `pattern` only on Submit.** Rejected: one catastrophic match is still enough to
  hang the EDT, and the user is stuck in a dialog they cannot leave except through Stop.
- **Keep pattern matching and cap input length harder.** Rejected: exponential backtracking
  needs about 25-30 characters, so no practical bound makes it safe.
- **Render numeric/boolean choice lists as a typed single select.** Rejected: it adds a second
  selection model (Long/Double/Boolean options) to the form builder for shapes the advertised
  contract never promised, and an agent that gets a dropdown where it asked for a number field
  has no reason to expect one.
- **Render the scalar field and ignore its `enum`.** Rejected: it silently accepts a value the
  schema forbids, which is worse than cancelling — the agent cannot tell a refused form from a
  wrong answer.

## Consequences

- Elicitation answers satisfy every constraint the client renders, and `pattern` conformance is
  the agent's to check. A user can type text that violates a schema `pattern`; the agent rejects
  it and may re-ask, which is the intended division of labour.
- An agent that sends a form we cannot render in full — an unsupported property type, a scalar
  with a choice list, an array without choices — gets `cancel` and must fall back to asking in
  plain text. It never receives a partial or schema-violating `accept`.
- `ElicitationProperty.pattern()` stays in the model as wire data with no client-side consumer,
  so a future non-EDT validator can adopt it without another protocol change.
- `ElicitationFormBuilder` holds no compiled schema pattern and no input-length cap: `pattern` is
  parsed into the model as wire data only, and `MSG_ElicitationPattern` / `MSG_ElicitationTooLong`
  do not exist in the bundle.
