## Purpose

A dictation take's last short window contributes what was said in it, even when its transcript cannot be reconciled word-for-word with the window before it.

## ADDED Requirements

### Requirement: A final window always contributes its text

`DictationTake` SHALL treat reconciliation of a `final` window as lenient: an exact suffix/prefix anchor is preferred, otherwise the longest consistent match is used, otherwise the whole tail transcript is appended with only an immediately repeated word run collapsed. A final window's unreconcilable, missing or ambiguous anchor SHALL NOT discard the tail.

#### Scenario: Short tail that starts mid-sentence
- **WHEN** a take longer than 28 s is released and the drained tail's transcript shares no verbatim word with the previous window's committed closing words
- **THEN** the take sends the committed prefix followed by the tail's words

#### Scenario: Repeated words across the final seam
- **WHEN** two word-run lengths at the final seam both match the previous window
- **THEN** the longest match is removed and the remaining tail words are appended, with no abort

#### Scenario: No overlap at all
- **WHEN** the final window's text begins with no word from the previous window
- **THEN** the whole tail text is appended, with an immediately repeated prefix run collapsed so no word is duplicated by the stitch

### Requirement: Strictness where a later window exists

A required non-final window SHALL keep aborting on a missing, changed or ambiguous anchor, keeping the stitched prefix, because a wrong seam there corrupts every later window.

#### Scenario: Mid-take seam mismatch
- **WHEN** a required window that is not the last one has an unreconcilable anchor
- **THEN** the take is aborted as today (`State.TextKept`) and no guessed text is sent

### Requirement: Failed final decode still keeps the prefix

A final window whose decode fails or times out SHALL commit the stitched prefix only; leniency SHALL NOT invent or placeholder text.

#### Scenario: Final decode failure
- **WHEN** the final window's transcription raises or times out
- **THEN** the take commits the earlier text and reports `TextKept`
