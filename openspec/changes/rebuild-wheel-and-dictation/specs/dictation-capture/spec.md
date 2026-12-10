# Dictation Capture Spec Delta

## Purpose

A take is audio in, ordered text out, with no text lost — not its tail, not a seam. This delta
restates the contract so the take layer can be implemented independently of any earlier code, and
keeps the two behaviours that took real fixes to reach: tail retention past the window boundary,
and seam stitching that never duplicates or drops a word.

## ADDED Requirements

### Requirement: A take buffers audio independently of the decoder

A take SHALL accept mono float samples at a configured rate into a pre-allocated buffer sized for a
bounded backlog (56 s), reporting how much room remains, how much is retained, whether it is still
recording and whether it has finished. Capture MUST NOT be gated on a decode completing: holding
the wheel keeps recording while earlier windows are still being transcribed.

#### Scenario: Hold past the first window

- **WHEN** the user keeps holding and speaking past the first window
- **THEN** samples keep accumulating while decoding proceeds and no audio is discarded

### Requirement: Windows are emitted on a fixed schedule with overlap

The take SHALL emit offline windows of 28 s with a 24 s stride, so consecutive windows share a 4 s
overlap, and SHALL assign each emitted window an ownership range whose lower bound is the midpoint
of its overlap with the previous window. Only one decode SHALL be in flight at a time; a request
for the next window while a decode is outstanding MUST return nothing with a preview rather than
queueing duplicates.

#### Scenario: Windows advance

- **WHEN** enough audio has accumulated for a window
- **THEN** one window is handed out with its sample bounds and ownership range
- **AND** the next request while that decode is outstanding yields nothing

### Requirement: The tail of a take is never dropped

When capture ends, the remaining unmapped audio SHALL be emitted as a final window even when it is
shorter than a full window or ends inside the previous window's ownership boundary. The final
window's text SHALL be appended after stitching, and stitching SHALL accept a text that overlaps
the already stitched text without discarding either side's unique words.

#### Scenario: Release mid-window

- **WHEN** the user releases 6 s after a window boundary
- **THEN** a final window covering those 6 s is decoded and its text is kept

#### Scenario: Release inside the overlap

- **WHEN** the release lands inside the previous window's ownership range
- **THEN** the final window is still emitted and its unique words still appear in the result

### Requirement: Seam stitching neither duplicates nor reorders

Stitching SHALL reconcile an overlapping window with what is already stitched by matching on
normalised words, preferring the longest non-repeating overlap, so a seam never repeats a word and
never drops one. Where an anchor is ambiguous the stitcher SHALL prefer the candidate that keeps
both windows' tails. When the transcription path returns text only, without timestamps, the
overlap SHALL be reconciled from normalised word suffixes and prefixes with the same final-window
leniency.

#### Scenario: Repeated word at the seam

- **WHEN** the first window ends "…send the" and the second begins "the report"
- **THEN** the stitched text reads "…send the report"

#### Scenario: No shared words

- **WHEN** two windows share no normalised word
- **THEN** both are appended in order and nothing is dropped

### Requirement: A take ends explicitly and can be discarded

The take SHALL distinguish committing the text from releasing the key and from ending capture:
commit marks the take as wanted, release ends the key gesture, end-of-capture closes the buffer.
Cancelling SHALL discard the text and leave the caller's draft untouched. A take MUST NOT end by
silently discarding text because a buffer filled.

#### Scenario: Commit on release

- **WHEN** the user releases having spoken
- **THEN** the take is committed, capture ends and the text reaches the caller

#### Scenario: Cancel

- **WHEN** the gesture is cancelled
- **THEN** the text is discarded, the draft is unchanged and nothing is sent

### Requirement: The five-minute ceiling is a product limit

Capture SHALL stop at 300 s of audio in one take and end the take as committed, keeping everything
decoded so far, with no silent truncation of the text already produced.

#### Scenario: Very long hold

- **WHEN** a take reaches 300 s
- **THEN** capture stops, the take completes with the text decoded so far, and the caller is told
  the limit was reached

### Requirement: Thread safety is explicit

Every operation that crosses the capture, decode and UI threads SHALL be mutually exclusive on the
take's own monitor, so a cancel, a completion and an append cannot interleave into inconsistent
state.

#### Scenario: Cancel during a decode

- **WHEN** a decode completes while the take is being cancelled
- **THEN** the text is discarded exactly once and no further window is requested
