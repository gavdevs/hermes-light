# Sending Spec Delta

## MODIFIED Requirements

### Requirement: Attachments survive every send path

A prompt row SHALL own every attachment it was sent with, including id, name, MIME type, photo flag,
upload state and upload path, for the whole life of the row.

Every submit path that carries a row — live send, queued promotion, Retry, and create-and-resubmit
recovery — SHALL bind those attachments to the current runtime with `image.attach` / `file.attach`
and submit the prepared text, exactly as the live send does. A missing upload path SHALL be uploaded
again from the row's source when that source is still openable.

If any attachment cannot be uploaded or attached, the send SHALL stop before `prompt.submit`, the
row SHALL show `attachment not sent: <item>: <reason>`, and the text and attachments SHALL remain
recoverable through the existing row actions. No path SHALL submit a prompt whose attachments failed
to bind. The queued row SHALL show its attachment chip until the resend completes.

The client SHALL NOT deduplicate a resend against the transcript: resending identical text on
purpose is a supported action.

#### Scenario: Queued send is promoted

- **WHEN** a queued prompt carrying a photo is cancelled and resent directly
- **THEN** the client attaches the photo to the resumed runtime and submits the prepared text
- **AND** the agent's turn receives the image rather than text only

#### Scenario: Upload path is gone

- **WHEN** a promoted or retried row has an attachment whose upload path is missing
- **THEN** the client uploads that item again and binds the new path before submitting

#### Scenario: Attach is rejected

- **WHEN** `image.attach` or `file.attach` refuses an item, or the upload fails
- **THEN** nothing is submitted, the row reads `attachment not sent: …` with the failure reason
- **AND** the text and the attachment stay on the row for Retry

#### Scenario: Row survives a restart

- **WHEN** a queued row carrying attachments is restored after the app restarts
- **THEN** the row still owns its attachments and re-binds them when it is resumed
