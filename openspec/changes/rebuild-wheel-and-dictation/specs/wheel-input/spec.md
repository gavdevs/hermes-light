# Wheel Input Spec Delta

## Purpose

One semantic control behind the phone's physical keys: the wheel and the camera shutter. Every
screen that accepts a key event goes through this layer, and hold-to-talk must never regress. This
delta restates the contract the layer must satisfy so it can be implemented independently of any
earlier code, and closes the diagnostics gap where the hint named a single culprit.

## ADDED Requirements

### Requirement: Key classification

The layer SHALL map the SDK device keys first — rotary turn up, rotary turn down, rotary button
press, shutter half press, shutter press — and SHALL fall back to the raw Android codes an
emulator or a differently configured phone sends (19, 20, 66, 80, 27) when the SDK maps nothing.
A key that maps to none of these MUST NOT be consumed, so unrelated keys keep their normal
behaviour. Presses with a repeat count greater than zero MUST be ignored rather than treated as a
new press.

#### Scenario: A wheel press is ours, a volume key is not

- **WHEN** the wheel is pressed
- **THEN** the layer consumes the event and reports it as a click candidate
- **AND WHEN** a volume key is pressed instead
- **THEN** the layer consumes nothing and the system handles the key

#### Scenario: Auto-repeat is not a new press

- **WHEN** a click-key DOWN arrives with a non-zero repeat count
- **THEN** no new press starts, no timer is armed and no counter increments

### Requirement: A press is a click or a hold, decided by time

A press released before the hold threshold (320 ms) with no turn in between SHALL be a click. A
press that lasts the threshold with no turn SHALL start a take at the threshold and end it on
release. Because a held wheel on this phone produces no key repeat, the split MUST be decided by
elapsed time, never by repeat events.

#### Scenario: Quick click

- **WHEN** the wheel is pressed and released within 320 ms without turning
- **THEN** exactly one click action fires and no take starts

#### Scenario: Hold to talk

- **WHEN** the wheel is held past 320 ms
- **THEN** the take starts at the threshold, while the key is still down, and ends on release
- **AND** no click fires for that press

### Requirement: A late hold timer never loses a take

If the press is released after the threshold and nothing else has spent it, the take SHALL start on
release and end immediately, so a hold that outlasted the threshold is never degraded to a click by
a timer that had not run yet.

#### Scenario: Late timer

- **WHEN** the timer callback has not run and the key is released after the threshold
- **THEN** the take starts and ends for that press instead of degrading to a click

### Requirement: A turn while pressed spends the press

A turn that arrives while the wheel is pressed SHALL spend the press: a running take is cancelled
immediately, no click and no scroll follow from that press, and the release that follows acts on
nothing. Further turns inside the same press MUST be no-ops so a cancel is reported once.

#### Scenario: Turn to cancel a take

- **WHEN** the user turns the wheel while holding it
- **THEN** the take is cancelled at once with no prompt submitted
- **AND** releasing the wheel afterwards fires neither a click nor a send

#### Scenario: Press and turn without a take

- **WHEN** a turn arrives while the wheel is pressed on a screen that has voice enabled but before
  the threshold
- **THEN** the turn cancels the press rather than scrolling or clicking

### Requirement: A bare turn scrolls

A turn with no press in progress SHALL report a step (+1 up, −1 down) and SHALL state whether the
turn came from the rotary hardware or from a keyboard arrow, so callers can distinguish the two.

#### Scenario: Scroll with the wheel

- **WHEN** the wheel is turned with nothing pressed
- **THEN** one step is reported per notch, marked as rotary
- **AND WHEN** an arrow key is pressed instead
- **THEN** one step is reported, marked as not rotary

### Requirement: Screens without voice keep clicks

Where voice is disabled (list and menu screens) there MUST be no hold timer: a press always
releases as a click and turns always scroll. A turn during such a press SHALL still spend the
press, so press-and-turn never turns into a click.

#### Scenario: List screen

- **WHEN** voice is disabled and the wheel is pressed and released after any duration
- **THEN** one click action fires and no take starts

### Requirement: Key loss never fabricates a gesture

A release with no matching press MUST NOT produce a click. A press with no matching release from
an earlier gesture SHALL end that earlier gesture first. When the screen goes away mid-press the
layer SHALL cancel any active take and MUST NOT send, and no queued timer may fire afterwards.

#### Scenario: Orphan release

- **WHEN** a release arrives with no press outstanding
- **THEN** nothing fires

#### Scenario: Screen goes away mid-take

- **WHEN** the activity is finishing while a take is recording
- **THEN** the take is cancelled, nothing is sent, and no timer later starts a take

### Requirement: The shutter behaves as a second push-to-talk

A shutter key that reaches the app SHALL start a take on press and end it on release, one gesture
at a time: it MUST NOT start while another take or an unspent press owns the gesture, and if it
cancelled a gesture its own release ends the gesture silently.

#### Scenario: Hold the camera button

- **WHEN** the shutter is held
- **THEN** the take starts on press and ends on release

#### Scenario: Shutter released after a cancel

- **WHEN** a gesture was cancelled and the shutter is then released
- **THEN** nothing is sent and the gesture ends

### Requirement: Arrival counters expose the gesture history

The layer SHALL count presses seen, turns, takes started and cancels, process-wide, and SHALL
expose those counters for the diagnostics readout. Counting a press SHALL mean the key arrived at
this app, not that the gesture completed, because that is the fact a swallowed key withholds.

#### Scenario: The wheel works

- **WHEN** at least one press has arrived
- **THEN** no swallowed-key line is shown and the counters report the press

### Requirement: A swallowed press is named after enough turns

After 12 turns with no press ever seen, the readout SHALL surface one line naming the class of
cause — a key-filtering accessibility service holding the wheel press, whether BrightControl or a
replacement remapper such as Key Mapper or Button Mapper — plus the remedy for each: the per-app
rule set to hands-off in BrightControl, or an app constraint excluding Hermes Light in a remapper.
Before that evidence the readout MUST stay silent.

#### Scenario: Turns but no press

- **WHEN** twelve turns have been counted and no press has arrived
- **THEN** the readout shows the swallowed-key line naming both remedies
