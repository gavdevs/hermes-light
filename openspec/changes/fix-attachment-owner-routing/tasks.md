# Tasks — fix-attachment-owner-routing

## 1. Owner-routed binds

- [x] 1.1 Send legacy attachment binds through the owner-profile envelope (`sessionRequest` with
      default routing), keeping payloads unchanged and the default-profile wire free of a
      `profile` key.
- [x] 1.2 Recover one explicit `4001 session not found` attach refusal: invalidate the cached
      runtime, resume on the owner authority, retry the bind with the fresh runtime id; a second
      refusal raises `AttachmentBindException` naming the item and never submits the prompt.

## 2. Tests (hermetic fake-gateway / fake-runtime)

- [x] 2.1 A photo bind on a session owned by `coach` sends `image.attach` with `profile=coach`.
- [x] 2.2 A default-profile session's attach payload has no `profile` key.
- [x] 2.3 First `image.attach` answered `4001 session not found`, then resume + a second attach
      with a fresh runtime id ends with the prompt submitted and the attachment bound.
- [x] 2.4 Two consecutive `4001 session not found` answers produce `AttachmentBindException`, no
      `prompt.submit`, and the row keeps its attachment chip with a readable failure.
- [x] 2.5 `file.attach` follows the same routing/recovery rule.

## 3. Gates

- [x] 3.1 ktlint, color and square-corner guards, `:tool:testDebugUnitTest`, `:tool:assembleDebug`
      and `openspec validate --strict` pass.
