# Approvals Spec Delta

## ADDED Requirements

### Requirement: Blocking approval rows

`approval.request` SHALL render in the thread as a blocking set: the question, the requesting tool or
site, then `Yes` / `No` / `Always` rows (the last only when the payload permits `all`). Focus SHALL
start on `Yes`. The rows MUST remain until the request is answered, expires, or settles — and
nothing MAY be answered automatically, on screen-open, or by any default action.

#### Scenario: Approve

- **WHEN** the user selects `Yes` on a pending approval
- **THEN** the app sends `approval.respond {session_id, execution_generation, prompt_id, choice}`, shows "sending…" until `approval.received`, then replaces the rows with the outcome

#### Scenario: Never auto-accept

- **WHEN** the screen is not open, or the app starts with a pending approval waiting
- **THEN** no response is sent; the approval renders as pending and the Home strip shows one line pointing at it

#### Scenario: Expired

- **WHEN** the approval expires before an answer
- **THEN** the rows are replaced by "expired — answer on desktop" and the strip clears

### Requirement: Answer fences

An answer SHALL be sent only as the canonical four-key frame. A decision SHALL hold `prompt_id` and
`execution_generation` before a press can send; a resume snapshot that supplies them SHALL make a
restored approval answerable, and a later projection omitting them MUST NOT erase them. A pending
decision without both fences SHALL send nothing and say so in one line.

#### Scenario: A restored approval is answerable

- **WHEN** the app opens a session whose approval was raised before it connected, and the resume snapshot lists that approval with `prompt_id` and `execution_generation`
- **THEN** the card renders as pending with its `Yes` / `No` rows
- **AND** selecting one sends the four-key frame for that prompt and generation

#### Scenario: A sparse replay cannot erase the fences

- **WHEN** a pending-approval snapshot lists the same request without its fences after a fenced event or resume snapshot supplied them
- **THEN** the held `prompt_id` and `execution_generation` are kept and the card stays answerable
- **AND** a payload carrying an older generation never replaces a newer prompt

#### Scenario: Unanswerable press states why

- **WHEN** a pending approval holds no `prompt_id` or `execution_generation`
- **THEN** pressing a row sends nothing and the row states that reopening the chat reloads the approval
