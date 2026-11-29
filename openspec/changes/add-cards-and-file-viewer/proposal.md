# Proposal — Cards: files, questions, secure entry

## Why

Three kinds of content arrive in a thread that the phone currently flattens into a tool line:
- **files** an agent writes (the web UI shows a card with preview/download; today we show `· terminal — ok`),
- **questions** the agent asks (partly handled, but only the single-question, choices-only shape),
- **requests for secrets** (credentials, tokens) where the phone must not echo the value back.

## What Changes

- **File card.** A tool result carrying `resolved_path` + `bytes_written` (or `read_file`'s path/size)
  renders as a card: name, extension, size, and `open`, using only the tool JSON. Rendering or
  refreshing cards never reads file contents. Opening the viewer makes exactly one
  `GET api/files/read?path=…` request per open (`{name, path, size, mime_type, data_url}`).
  The viewer shows text monospace and wheel-scrollable, images inline, and an `X` to close. Binary that cannot render
  shows name, type and size with its path.
- **Question card.** All `clarify` shapes: one or many questions (`qid`), `choices_offered` (labels
  verbatim), `multi_select`, the `(Recommended)` marker preserved, and a typed answer when a question
  offers no choices. Answered state shows the chosen label(s); `expired` disables the card.
- **Secure entry card.** A credential request (a question tagged as a secret, or the agent asking for a
  password/token) opens a masked entry: the SDK editor with masked rendering, the value never written to
  logs or the transcript (the card shows `•••• sent`), submitted through `clarify.respond`.

## Impact

`ConversationRows`/`ToolSummary` (card detection and rendering), new `FileViewerScreen`,
`ui/DecisionBlock` (question shapes), `net/Api` (`files/read`), `Diagnostics` (explicit redaction rules).
No new permissions; viewer reads through the dashboard, not the phone's filesystem.
