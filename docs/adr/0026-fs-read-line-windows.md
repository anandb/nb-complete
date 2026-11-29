# ADR 0026: fs/read_text_file line windows

- **Status:** Proposed
- **Date:** 2026-11-29
- **Deciders:** Anand Balasubramanian
- **Related:** `manager/AcpRequestRouter`

## Context

ACP's `fs/read_text_file` can request a line window with `line` and `limit`.
Harnesses use it to read a slice of a large file, and they disagree about edge
cases: a missing line, a limit of zero, a start past EOF.

The slice must match what an editor shows: line numbers are 1-based, the last
selected line keeps its trailing newline, and CRLF files are not rewritten.

## Decision

`AcpRequestRouter.selectLines(content, startLine, limit)` slices content from
both the editor document and disk:

- `line` is 1-based. Absent means 1; a value below 1 is clamped to 1.
- `limit` absent means to EOF.
- A non-positive `limit` returns an empty string.
- The slice keeps the trailing newline of the last selected line.
- A start line past EOF returns an empty string.
- The whole file is read before slicing. Do not "optimize" that without
  preserving CRLF and trailing-newline semantics.

## Alternatives considered

- **0-based indexing.** Rejected: off by one against both ACP and the editor.
- **Do not read the whole file.** Rejected: a streaming reader would have to
  reproduce line-ending and trailing-newline handling; the current cost is
  acceptable and the semantics are exact.
- **Treat a non-positive `limit` as "to EOF".** Rejected: it is ambiguous with an
  absent limit; an explicit zero must mean zero bytes.
- **Trim the trailing newline of the slice.** Rejected: concatenating windows
  would lose the line boundary.

## Consequences

- Window semantics are identical for editor content and disk content.
- A start past EOF is an empty read, not an error; callers can append safely.
- CRLF files keep their bytes and their trailing newline.
- A future streaming implementation must pass the same edge-case tests before
  replacing the whole-file read.
