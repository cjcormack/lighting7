# After the pantomime: the work held back, in sessions

> **Document status: PLANNED, 2026-12-23.** Work deliberately left out of changes made during the
> pantomime run, now the run is over. Thirteen sessions, each one PR, each stacked on the one before
> while that one is unmerged, each run by `/next-session` (§5). Seven implement; six design, and each of
> those hands its work to a plan, new or existing (§3).
>
> The notes the sessions work from are in §6. Where a decision in §2 and a note disagree, the decision
> wins.

## 1. Context

Twenty-four items were held back during the run, each with why it waited and what doing it means. They
are of two kinds. Some say what to change and need one PR. Others need a choice from Chris, or several
PRs, before anyone writes code. This plan implements the first kind and plans the second.

One of the twenty-four, `AP-EDIT-HOLDS-WRITER`, is already part of another plan (§7). The other
twenty-three are in the sessions below.

Two things outside this plan set part of its order:

- [`cue-transitions-plan.md`](completed/cue-transitions-plan.md) session 3 puts a strobe channel on a fading lane, so
  it waits for [`stepped-channels-plan.md`](completed/stepped-channels-plan.md), which session 2 here designs.
- [`ui-latency-plan.md`](completed/ui-latency-plan.md) session 4 re-measures how long a cue edit delays a GO, which
  session 6 here reads if it has landed.

## 2. Decisions

Agreed with Chris, 2026-12-23.

| # | Decision |
|---|---|
| D1 | **Work that needs design, or more than one PR, is designed first.** Its session here ends in an agreed page and a plan, and implements nothing (§3). |
| D2 | **Stage faults first, designs early.** The GO BACK swing, then stepped channels, then the rest mixed. X-Touch Layer B is last, because an unmet *Needs* stops a run at that session. |
| D3 | **GO and surface latency is one design.** Its seven items measure each other and share code. A session each, and building the measuring tools first, were declined. |
| D4 | **A run's *Matinee* or *Evening* is designed with the show schedule**, so the stored run and the sync format change once. Fixing it first was declined. |
| D5 | **A head a GO takes dark stays where it is**, on a stack using Move in dark: until its planned move starts, and for as long as it is dark when no move is planned. It goes to neutral only when a cue lights it without setting a position. |
| D6 | **Fog is named in the Timeline's existing rig cells.** `ATMOSPHERE` is a new category within the Beam family. A column of its own for fog, which needs a new kind of stored column, was declined. |
| D7 | **X-Touch Layer B is built from a capture of the real device**, not from the factory map. |

This plan's own:

- **P1. The notes stay in §6.** A session that lands an item adds its row to the Completed table in
  [`followups.md`](followups.md) and leaves the note, corrected where the code showed it wrong.
- **P2. A designed item is closed by the plan it went to.** The design session names that plan in the
  *Session* column of §6's index, and the plan's own sessions add the Completed rows.
- **P3. Reproduce before fixing.** Most causes in the notes were read, not reproduced. A session that
  cannot reproduce its fault records what it tried and asks Chris before changing anything.

## 3. How a design session ends

`/next-session` §4a runs a session marked `**Kind:** design`. Chris has to be there to answer. It ends
with four things:

1. A design page, published and gone through with Chris.
2. His answers to its questions, asked interactively with a recommendation each, the last being whether
   the design is agreed.
3. A plan `/next-session` can run, with the record and the agreed page in its design directory. That is a
   new `docs/plans/<name>-plan.md` and `docs/plans/<name>-design/`, or an existing plan that takes the
   work, whose design directory is added to.
4. A PR holding those, reviewed for high-level faults only. The sessions that implement the plan cover its
   detail.

The work can start once that PR has merged, beside this plan. If the answer is to leave an item as it
is, it goes into `followups.md` as Rejected, with the reason.

## 4. Meeting other plans

- **Cue transitions** works in the crossfade code that session 3 here fixes. Whichever lands second reads
  the other's change first.
- **Stepped channels**, session 2's plan, changes the same crossfade code. The same rule applies.
- **UI latency** redraws the sheets that sessions 7, 9 and 11 here add to, and those sessions follow the
  drawing and saving rules it has set by then.
- **Looks in cues**, session 8's plan, makes the programmer's opening view one editable grid. Sessions 9 and 11
  change the Controls column and group rows in that grid, so whichever lands second keeps the other's.
- Several plans move the sync format version and the database step. Take the next free number.

## 5. Implementation: thirteen sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *After panto: session N —
title*. Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | GO BACK without the swing | merged | `claude/friendly-lovelace-zdx2vs` | [#605](https://github.com/cjcormack/lighting7/pull/605) | `fc7db7ebc` |
| 2 | Design: channels that must not fade | merged | `claude/epic-noether-fhjwyc` | [#606](https://github.com/cjcormack/lighting7/pull/606) | `c4194acf9` |
| 3 | Loose holds under a crossfade | merged | `claude/zen-hypatia-ibfw1x` | [#608](https://github.com/cjcormack/lighting7/pull/608) | `f740894c1` |
| 4 | Design: show schedule, reset and a run's slot | merged | `claude/happy-pascal-bux28o` | [#609](https://github.com/cjcormack/lighting7/pull/609) | `46b7a71d1` |
| 5 | The WAL on quit | merged | `claude/vibrant-franklin-oufzrc` | [#611](https://github.com/cjcormack/lighting7/pull/611) | `65313bf02` |
| 6 | Design: GO and surface latency | merged | `claude/happy-cannon-rayclx` | [#612](https://github.com/cjcormack/lighting7/pull/612) | `2e0ebc968` |
| 7 | Controls column: Spread, typed values and FX | merged | `claude/gracious-darwin-kunh6o` | [#614](https://github.com/cjcormack/lighting7/pull/614) | `bc4699299` |
| 8 | Design: Looks inside a cue | merged | `claude/magical-lamport-8xekp0` | [#615](https://github.com/cjcormack/lighting7/pull/615) | `da3b1a67c` |
| 9 | Fog by name | merged | `claude/sleepy-darwin-8vi92p` | [#616](https://github.com/cjcormack/lighting7/pull/616) | `9fb889f35` |
| 10 | Design: sync beside a show | merged | `claude/optimistic-volta-k37nyu` | [#618](https://github.com/cjcormack/lighting7/pull/618) | `f940a26cd` |
| 11 | Group rows with mixed controls | merged | `claude/funny-goodall-dgorhd` | [#622](https://github.com/cjcormack/lighting7/pull/622) | `878479c2e` |
| 12 | Design: moves while lit | in review | `claude/brave-cori-x8ghrd` | | |
| 13 | X-Touch Layer B | planned | | | |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — GO BACK without the swing

Takes [`AP-BACK-MOVE-IN-DARK`](#ap-back-move-in-dark).

- **Reproduce first (P3):** in `MoveInDarkServiceTest`, sample pan and tilt from Q12 back to Q11 and show
  the head going to neutral and back.
- **The fix (D5):** the head holds its place from the moment the GO takes it dark. A planned move starts
  from there, and one that ends where the head already stands does not move it.
- **Unchanged:** a stack where nothing uses Move in dark, a dark head whose own cue sets a position, and a
  stop, which releases the head as now.
- **Tests:** GO BACK, GO forward into a cue that sets no position, a GO BACK during a fade, *Late*, no move
  planned, and a later cue that lights the head with no position.
- **Docs:** `docs/cue-stacks-engineering.md` §"Move in dark"; a `manual-validation.md` row for the FOH
  Revolutions.
- **Checks:** `fx.*` and `show.*`.

### Session 2 — Design: channels that must not fade

**Kind:** design

Takes [`AP-STEPPED-CHANNELS`](#ap-stepped-channels). Early, because `cue-transitions-plan.md` session 3 waits
on it.

**Settle:**

- When a step falls. A shutter should open before the level comes up and close after it has gone.
- What a cue that sets no strobe means on a head whose 0 is closed.
- What fades within a proportional range and what steps between bands, for each kind of channel.
- Which fixture types it touches, from a list of every banded slider, and what a type that declares no bands
  does.
- Every path that fades: a cue's crossfade, a release, a programmer fade, a playback fader's level, Move in
  dark's ramp, and a fade under an FX.

**Hand over:** which plan carries the implementation, its own or cue transitions. Edit
`cue-transitions-plan.md` to match, in this PR: its D6 and session 3, and session 3's *Needs* if the
implementation has to land first.

### Session 3 — Loose holds under a crossfade

Takes [`AP-HTP-LOOSE-DIP`](#ap-htp-loose-dip).

- **Reproduce first (P3):** a playback level at 30% under a stack fading 80% to 80% dips mid-fade. So
  should a second running stack holding the head at 30%.
- **The fix:** each crossfading pair blends linearly on its own, and every other contributor on the key joins
  the result by highest-takes-precedence: a playback level, a cue pad's loose cue, or another running
  stack's cue. `composeHandoverScalar` has the same weight rule as `composeHtpScalar`, so check both.
- **Unchanged:** a crossfade with nothing else on the key gives the same levels as before. A pad hold (a
  palette or Look pad) stays latest on top: it composes by latest-takes-precedence and does not dip.
- **Tests:** a playback level, a cue pad's loose cue and a second stack's cue, each above and below the pair,
  with the pair level, rising and falling, and across a stack taking over from another. One more pins the pad
  hold's rule.
- **Docs:** `docs/lighting-composition-model.md`; `cue-transitions-plan.md` §8, which names this item.
- **Checks:** `fx.*`, and the `[crossfade]` benchmark before and after.
- **Corrected in the session:** both functions had the fault, and one rule replaced them. `composeHandoverScalar`
  and the `Handover` it read are gone; `crossedLevel` does both jobs (see the note in §6).
- **Measured**, 2026-12-23, in a cloud container, eight runs each in alternating blocks of four: before p50
  median 1241 µs (980 to 1466), after 1340 µs (1180 to 1480), about 810 and 830 kB a frame. The ranges overlap.

### Session 4 — Design: show schedule, reset and a run's slot

**Kind:** design

Takes [`AP-SHOW-SCHEDULE`](#ap-show-schedule) and [`AP-RUN-SLOT`](#ap-run-slot) (D4).

**Settle:**

- How shows are listed (date, curtain, type), and where the operator picks or confirms one at a Start.
- What a Start with no scheduled show is. The note proposes a test, not recorded.
- What *Reset show* leaves: a stopped show, or the first cue standing. What it does about armed standbys,
  tempos, playback levels and fired events.
- When a stopped run is resumed and when a Start begins afresh.
- How a run gets *Matinee* or *Evening*: from its scheduled curtain, set by hand, or both. What happens to a
  run with neither, and to the runs already recorded.
- Whether the schedule syncs, as runs do.

**Hand over:** a plan with one sync format change for the schedule and the slot together.

### Session 5 — The WAL on quit

Takes [`AP-WAL-ON-QUIT`](#ap-wal-on-quit).

- **Reproduce first (P3):** by the note's steps, with a mock-output desk.
- **The fix:** *Quit desk* and a SIGTERM both leave no `-wal` file beside the database. Work still running at
  the quit must not lose a write or hang the exit.
- **Measure:** that the WAL stays near 4 MB over a long run with the reader pool busy, and record the figure
  in this section.
- **Tests:** a database closed by the quit path has no `-wal` and holds its last write; a quit with a query
  still running ends in bounded time.
- **Docs:** `docs/database-engineering.md`, corrected, saying that the three files travel together.
- **Checks:** the package tests of what it touches (`state.*` at least), then a real desk quit both ways.
- **Corrected in the session:** the pools close on `ApplicationStopped`, not `ApplicationStopping`, and wait for work
  under way (see the note in §6).
- **Measured**, 2026-12-24, in a cloud container: over 43 minutes the WAL reached 4,124,152 bytes after 75 s and
  never grew again, through 24,026 cue edits (about nine a second) and 948,000 reads from eight clients on the
  reader pool. A SIGTERM with that load still running ended in 3.4 s, left no `-wal`, and kept the last edits.

### Session 6 — Design: GO and surface latency

**Kind:** design

Takes [`AP-SOAK-HARNESS`](#ap-soak-harness), [`AP-MIDI-TRACING`](#ap-midi-tracing),
[`AP-GO-FROM-MEMORY`](#ap-go-from-memory), [`AP-GO-HOLDS-SURFACE`](#ap-go-holds-surface),
[`AP-SURFACE-INPUT-THREAD`](#ap-surface-input-thread), [`AP-COLD-START-GO`](#ap-cold-start-go) and
[`AP-SNAP-WRITE-DIRECT`](#ap-snap-write-direct) (D3).

**Settle:**

- Targets: how quickly a press should reach Art-Net, warm and just after a start, and how a second press
  close behind the first should behave.
- Which items are worth doing against those targets. The note on snap writes calls itself unproven, so it
  needs a measurement or a condition for dropping it.
- The order. Measuring comes before the changes it judges.
- How far the soak harness goes: which parts of its note are in, and whether the surface path is.
- What order surface input keeps once the work after a GO leaves the input thread.
- What is left of `AP-EDIT-HOLDS-WRITER`, if UI latency session 4 has re-measured it.

**Hand over:** a plan whose sessions each name the figure they move, and a harness the sync plan (session 10)
can use.

### Session 7 — Controls column: Spread, typed values and FX

Takes [`AP-CONTROLS-SPREAD`](#ap-controls-spread), [`AP-CONTROLS-TYPED`](#ap-controls-typed) and
[`AP-CONTROLS-FX`](#ap-controls-fx).

- **Spread** asks which control, then spreads that one as raw bytes.
- **Typing** over a marquee whose cells all share exactly one control seeds that control's field. Where they
  share several, the line saying to type into one stays.
- **FX:** the cell opens the FX picker on the Controls family, with Slot Steps on the control last touched.
- **Both hosts:** the programmer grid and the cue editor.
- **Tests:** Vitest for each, over one shared control, several and none.
- **Docs:** `frontend/docs/ui-programmer.md` §"The Controls column".
- **Checks:** `npm run check:quick`.

### Session 8 — Design: Looks inside a cue

**Kind:** design

Takes [`AP-LOOKS-IN-CUES`](#ap-looks-in-cues). Start from cues Chris made for the pantomime, and how each
one got to look right.

**Settle:**

- How a cue's Looks and local values are edited as one picture in the programmer.
- Where an adjustment goes: into this cue alone, or into the Look and so every cue using it. How the operator
  chooses, and how they see which happened.
- How a cue changes a Look for itself alone and still shares the rest of it.
- What a later edit to the shared Look does to a cue that has changed it.
- Whether today's layers can carry this, or the cue model has to change.

**Hand over:** a plan, with what happens to the cues in existing shows.

### Session 9 — Fog by name

Takes [`AP-FOG-CATEGORY`](#ap-fog-category) and [`AP-CONTROLS-TIMELINE`](#ap-controls-timeline).

- **The category (D6):** `ATMOSPHERE` on the desk and in the browser, in the Beam family, filed with the
  controls. The Fog Fury Jett's `fog` takes it and stays an attribute, not a trigger.
- **The Timeline (D6):** a rig cell names the fog control and its level, so a rig column on the machine reads
  its cues down the stack. Other controls that show there unnamed get their names too.
- **Move in dark never carries it:** `ATMOSPHERE` joins `MoveInDarkPlanner`'s `NEVER_MOVES`. Otherwise a
  stack that moves Beam in the dark could fire fog before its cue.
- **The Stage view** recognises the category.
- **Tests:** the two family maps agree; a rig cell for a fog cue; a Look that holds fog still reports Beam; the
  planner leaves a fog row for its GO on a stack that moves Beam.
- **Docs:** `docs/fixtures-engineering.md`, `docs/cue-stacks-engineering.md` §"Rig columns" and §"Move in
  dark", `docs/api-reference.md`, `frontend/docs/ui-programmer.md`.
- **Checks:** `fixture.*`, `fx.*` and `routes.*`; `npm run check:quick`.
- **Corrected in the session:** the Stage view reads a category only to draw it, and there is no fog to draw,
  so recognising `ATMOSPHERE` is the browser's category list and its family map (see the note in §6). The cell
  names its controls on a dark cell too: a fog machine with its LEDs out read only *—*. They
  take a line of their own under the colour and level, since a *Compact* cell's one line cut the fog's level
  off; a cell with more controls than fit counts the rest (*+1*) and names them in its title.

### Session 10 — Design: sync beside a show

**Kind:** design

Takes [`AP-SYNC-SHOW-SAFE`](#ap-sync-show-safe), after session 6. [`go-latency-plan.md`](completed/go-latency-plan.md) session 1
builds the harness that measures it, with a scenario for a sync run beside GOs, and its session 3 takes a GO's reads off the
writer. What a long sync can still hold up is an edit, a GO that crosses stacks, starting or
stopping the show, and the show's go-to.

**Settle:**

- How long a sync run may hold the writer while a show runs.
- How the import is split or bounded, and what a half-finished import leaves if the desk stops.
- What a run does when the show is edited while it works from a snapshot.
- What proves it safe enough to lift the hold on auto-sync during a show, and who lifts it.
- Whether a manual *Sync now* during a show warns first.

**Hand over:** a plan that ends by removing the show-running hold, or says why it stays.

### Session 11 — Group rows with mixed controls

Takes [`AP-CONTROLS-GROUP-MIXED`](#ap-controls-group-mixed).

- **Reading:** a group row lists every member's controls, each noting which members take it.
- **Writing:** a control goes to the members that have it and skips the rest, in the programmer and in a
  cue's own row for the group.
- **Unchanged:** a group whose members all share the same controls.
- **Tests:** a fog machine and a moving head in one group, in every scope: set, release, record into a cue,
  play it back.
- **Docs:** `frontend/docs/ui-programmer.md` §"The Controls column"; `docs/groups-engineering.md` if the
  desk's side changes.
- **Checks:** `npm run check:quick`, and the package tests of any route it touches.

### Session 12 — Design: moves while lit

**Kind:** design

Takes [`AP-LIT-MOVES`](#ap-lit-moves). Start from the pantomime's worst GOs, which Chris names, and design
against the cue transitions plan as it then stands: its Position lane, *Transition* tab and scrubbing.

**Settle:**

- What counts as a lit move worth reporting, movement FX included, by distance, speed and brightness. A
  beam channel counts too: a Revolution's iris was seen moving while lit.
- Where a stack's lit moves are listed, and what the operator can do from the list.
- How a head's path is drawn on the Stage view and in the *Transition* tab.
- Which mitigations are in: dipping the head, delaying or slowing the move, easing an FX to rest, other heads
  covering, suggesting heads for an FX.
- Which of those the desk does by itself, and which it offers.

**Hand over:** a plan that names the cue-transitions sessions it depends on in its *Needs* lines.

### Session 13 — X-Touch Layer B

**Needs:** operator: capture what the X-Touch Compact sends on Layer B and record it in this plan

Takes [`AP-XTOUCH-LAYER-B`](#ap-xtouch-layer-b).

**The capture (D7):** run `receivemidi dev "X-TOUCH COMPACT"`, press the device's Layer B button, then move every
fader, touch each one, turn and push every encoder, and press every button. Put the numbers in this section.
Until they are here, the need is not met.

- **Two maps:** each control has its number on each layer. Input is read, and feedback sent, on the active
  layer's numbers.
- **After a layer change**, a move is judged against where the new layer's fader stands, and an unbound fader
  there cannot jump a value.
- **Tests:** each control on each layer; feedback after a change; a move that arrives before the motors do.
- **Docs:** the surface docs that describe the profile; step 7 of `FU-MANUAL-SURFACE-SETUP-S1` in
  [`manual-validation.md`](manual-validation.md).
- **Checks:** `midi.*`, then Chris on the device.

## 6. The notes

As recorded during and just after the run. *From* is where each came from.

| Slug | Session | Area | From |
|---|---|---|---|
| [`AP-CONTROLS-SPREAD`](#ap-controls-spread) | 7 | FE | the Controls column |
| [`AP-CONTROLS-TYPED`](#ap-controls-typed) | 7 | FE | the Controls column |
| [`AP-CONTROLS-FX`](#ap-controls-fx) | 7 | FE | the Controls column |
| [`AP-CONTROLS-TIMELINE`](#ap-controls-timeline) | 9 | FE | the Controls column |
| [`AP-CONTROLS-GROUP-MIXED`](#ap-controls-group-mixed) | 11 | FE | the Controls column |
| [`AP-FOG-CATEGORY`](#ap-fog-category) | 9 | Fixtures | the Controls column |
| [`AP-HTP-LOOSE-DIP`](#ap-htp-loose-dip) | 3 | Cues | surface playback levels |
| [`AP-LOOKS-IN-CUES`](#ap-looks-in-cues) | 8, then [`looks-in-cues-plan.md`](looks-in-cues-plan.md) | Programmer, cues | programming the pantomime |
| [`AP-XTOUCH-LAYER-B`](#ap-xtouch-layer-b) | 13 | Surfaces | debugging the surface at the desk |
| [`AP-SYNC-SHOW-SAFE`](#ap-sync-show-safe) | 10, then [`sync-beside-show-plan.md`](completed/sync-beside-show-plan.md) | Sync | a slow GO in the 13 December 12:30 show |
| [`AP-GO-FROM-MEMORY`](#ap-go-from-memory) | 6, then [`go-latency-plan.md`](completed/go-latency-plan.md) | Cues, surfaces | the MIDI latency investigation |
| [`AP-SURFACE-INPUT-THREAD`](#ap-surface-input-thread) | 6, then [`go-latency-plan.md`](completed/go-latency-plan.md) | Surfaces | the MIDI latency investigation |
| [`AP-SNAP-WRITE-DIRECT`](#ap-snap-write-direct) | 6, [rejected, then reopened to investigate](followups.md#ap-snap-write-direct) | DMX | the MIDI latency investigation |
| [`AP-MIDI-TRACING`](#ap-midi-tracing) | 6, then [`go-latency-plan.md`](completed/go-latency-plan.md) | Observability | the MIDI latency investigation |
| [`AP-WAL-ON-QUIT`](#ap-wal-on-quit) | 5 | Database | the soak test of the WAL change |
| [`AP-COLD-START-GO`](#ap-cold-start-go) | 6, then [`go-latency-plan.md`](completed/go-latency-plan.md) | Cues, surfaces | the soak test of the WAL change |
| [`AP-GO-HOLDS-SURFACE`](#ap-go-holds-surface) | 6, then [`go-latency-plan.md`](completed/go-latency-plan.md) | Cues, surfaces | the soak test of the WAL change |
| [`AP-SOAK-HARNESS`](#ap-soak-harness) | 6, then [`go-latency-plan.md`](completed/go-latency-plan.md) | Testing | the soak test of the WAL change |
| [`AP-BACK-MOVE-IN-DARK`](#ap-back-move-in-dark) | 1 | Cues | running the pantomime |
| [`AP-STEPPED-CHANNELS`](#ap-stepped-channels) | 2, then [`stepped-channels-plan.md`](completed/stepped-channels-plan.md) | Cues, fixtures | running the pantomime |
| [`AP-LIT-MOVES`](#ap-lit-moves) | 12, then [`lit-moves-plan.md`](lit-moves-plan.md) | Cues, programmer | programming the pantomime |
| [`AP-SHOW-SCHEDULE`](#ap-show-schedule) | 4, then [`show-schedule-plan.md`](show-schedule-plan.md) | Show time | running the pantomime |
| [`AP-RUN-SLOT`](#ap-run-slot) | 4, then [`show-schedule-plan.md`](show-schedule-plan.md) | Show time, FE | running the pantomime |

The MIDI latency investigation of 14 December (the write-up is the artifact
`https://claude.ai/artifact/5w4MdUKwnTL3qjBHphc7D9`) traced a surface button from its MIDI byte to
the Art-Net frame and matched every slow press in the 13 December show with a database wait in the
same 30 s window. Its two cheapest fixes went in during the run: a GO, back, go-to or stop no longer
announces `cueStackListChanged`, and binding health is re-judged on a throttled worker; and
`midi.queue_wait` and `midi.dropped` measured the input queue. The second is now `midi.backlog` (`midiBacklog`
in `/perf/desk`), since the queue no longer drops anything. The four items the index credits to it
are the rest.

The Controls column is the programmer grid's and the cue editor's column for the channels no other
column covers (`frontend/docs/ui-programmer.md` §"The Controls column"). Its first version sets and
releases controls one at a time; these are what it left out.

### `AP-CONTROLS-SPREAD`

**Spread across the Controls column.** A marquee over Controls cells offers no Spread
(`spreadAttributeForColumn` answers null and `useMarqueeSpreadPlans` builds a raw plan for Speed alone;
`SPREAD_COLUMNS` is only the plain lists' row selection), because a Controls cell is several properties
and Spread spreads one. **Then**: let Spread ask which
control first, and spread that one as raw bytes, as the Speed column does (editor-kit plan D15).

### `AP-CONTROLS-TYPED`

**A typed value across a marquee of Controls cells.** A character typed at a Controls cell opens its
editor with a line saying to type into one control: the cell has no one number for the keystroke to
land in. **Then**: where every cell in the marquee shares exactly one control (a row of Fog Fury Jetts),
seed that control's field with the keystroke, as the level cell does; keep the line where they share
several.

### `AP-CONTROLS-FX`

**Starting an FX from the Controls column.** The column has no FX lens or picker of its own, and a
controls cell's FX are started from the fixture sheet's tray. **Then**: open `FxPicker` on the Controls
family from the cell, its Slot Steps on the control the editor last touched. Slot Steps is filed under
Beam and listed under Controls by the `setting` sentinel, which the picker has to resolve to that control.

### `AP-CONTROLS-TIMELINE`

**The Timeline's rig columns.** The stack Timeline's rig cells compare a cue's state per family
(`docs/cue-stacks-engineering.md` §"Rig columns"), and controls fall in Beam there, unnamed. **Then**:
decide whether a control (fog above all) earns a rig column of its own, so a stack's fog cues read down
one column. D6 decided against that column: the existing cell names each control it sets.

### `AP-CONTROLS-GROUP-MIXED`

**Group rows whose members' controls differ.** A group row's Controls cell lists only the controls
every member shares (`sharedControls`), in every scope, and a cue's group own row is written only for
a control they share. A group of a fog machine and a moving head therefore shows nothing of either's own
controls. **Then**: list every member's controls, each noting which members take it, and skip the rest
on write, as a marquee across fixture types already does.

**Corrected 2026-12-25**, from reproducing it: the desk had the fault too. `buildCueAssignmentsForCue` read a
cue's group row through the group's first member, so a fog row on a group whose first member is a moving head
was skipped at playback, and its health read as a missing attribute. Masks filed such a row by the first
member as well. The desk now reads a group row through the first member that has its attribute, and plays it
on every member that does.

### `AP-FOG-CATEGORY`

**A category of its own for fog.** The Fog Fury Jett's `fog` slider is category `OTHER`
(`fixture/dmx/AdjFogFuryJettFixture.kt`), which says nothing about what it does. It stays an attribute
(a level held for as long as fog is wanted, LTP), never a one-shot `@FixtureTrigger`. **Then**: add an
`ATMOSPHERE` category on both sides (backend `AttributeCategory`, frontend `AttributeCategory`, and the
family map in `lib/attributeFamily.ts` with the backend's `family()`), file it with the controls, and let
the Stage view and the Timeline recognise it. The Stage view knows the category and draws nothing for it:
haze that follows a machine's output is [`FU-STAGE-HAZE-FOLLOWS-HAZER`](followups.md#fu-stage-haze-follows-hazer),
which waits for a hazer a rig can name. The `hazer` type's pump keeps `OTHER`.

### `AP-HTP-LOOSE-DIP`

**A stack crossfade dips under a loose hold on the same head.** A loose Layer 4 contributor (a pad
hold at `setAssignments`' default weight 1.0, `fx/CueHolds.kt`; a playback level at its fader's weight)
pushes an HTP bucket's weights over 1 while a stack crossfades on that head (`fx/CueCrossfadeDriver.kt`
gives the outgoing cue 1 − e and the incoming e), so `composeHtpScalar` (`fx/CueAssignmentResolver.kt`)
leaves the linear blend for max(value × weight). A playback at 30% under a stack fading 80% → 80% shows
about 40% mid-fade instead of 80%. **Then**: leave loose holds at full weight out of the crossfade pair's
sum in `composeHtpScalar`, so the pair blends linearly and the hold takes part by HTP; check pad holds
as well as playback levels.

**Corrected 2026-12-23**, from reading the code: a pad hold does not dip. `CueAssignmentLayer.grouped` makes
its rows LTP, so they never reach `composeHtpScalar`. The loose holds that do are playback levels and a cue
pad's loose cue. The dip is wider than loose holds, since the sum takes in every contributor: a second
running stack's cue on the head causes it too.

**Reproduced in session 3**, through to DMX: a playback level at 76 of 255 under a pair crossing 204 to 204 read
204, 184, 164, 145, 122, 102, 120 and back up, a tenth of the fade apart. The same rule had three more faults.
With only one of the two cues setting the head, the hold was added to it until the weights passed 1, and then
the level dropped: 213, then 160. A stopping stack was added to a playback level under it, and jumped the
other way. Two playback faders on one head added up while their levels came to 100 % or less.

The resolver used to guess a crossfade from weights adding up to 1. The driver now says which cues are going
out, `CueCrossings` keeps a share for each pair of cues that have crossed, and on each head those cues'
levels count together at their shares, whichever stacks they are in. Stopping one stack while starting another crosses as before, and does so
now with something else on the head too. Two stacks stopped together used to jump up half way, once their weights
came to 1 or less, and two started together jumped down. Both now read the higher level throughout.

A GO back onto a stack that is stopping dipped, onto either cue when the stop came part way through a
crossfade: 163, up to 198, then 154. The shares carry on through a stop and a GO, so it now rises from 163 to
204. A GO during its own stack's GO fade no longer jumps either (`cue-transitions-plan.md` D4, session 2).
`CueCrossfadeHtpTest` plays random runs of GOs and stops over three stacks and checks that none moves a head as
it lands.

### `AP-LOOKS-IN-CUES`

**How Looks layer into a cue in the programmer.** The intent was to build a set of Looks and compose
cues from them (`docs/lighting-composition-model.md` §"Looks, palettes and layers"). Programming the
pantomime, that is not how cues got made: getting a cue to look right means adjusting all of its Looks
and its local values together, and with Looks that is a walk between several of them. Sometimes the
change should stay in this cue and not reach the other cues using the Look, while other times the Look
is shared on purpose. Looks still seem a useful idea; the workflow around them has not been. **Then**:
revisit how a cue's Looks and local values are edited as one picture in the programmer, and how a cue
changes a Look for itself alone while still sharing it elsewhere.

**Corrected 2026-12-24**, in session 8. Looks were how the cues got made until 8 December, when the 98 Look
layers in Acts 1 and 2 were flattened into their 61 cues. A cue could already change a Look for itself alone, since its own value
beats the Look's. The programmer never showed that, or the whole cue in one editable grid.

**Designed** in [`looks-in-cues-plan.md`](looks-in-cues-plan.md), which carries the work: one editable grid; an edit stays
in the cue until *Put into the Look…* shares it; each Look gets a level in the cue; a cue can change or leave out one of a
Look's FX; and Update offers the same change to other cues.

### `AP-XTOUCH-LAYER-B`

**The X-Touch Compact's Layer B.** The profile (`midi/devices/XTouchCompactStandard.kt`) maps only the
hardware's Layer A MIDI: faders CC 1–9, touch CC 101–109, encoders CC 10–25, pushes notes 0–15,
buttons notes 16–54. The device's own Layer B button switches it to a second map, so on B its faders
fall to the device's stored Layer B positions (0), the desk's motor feedback on Layer A's CCs never
reaches them (the Grand Master fader sits at 0 while the desk reads 100%), and B's bindings appear not
to fire. This is the open step 7 of `FU-MANUAL-SURFACE-SETUP-S1` in
[`manual-validation.md`](manual-validation.md). A layer change also races its resync: `setBank` lands
at once (`SurfaceInputRouter`), while the motors' new positions come later off
`ActiveBankState.changes` (`SurfaceFeedbackPublisher`), and in between a move is judged against what
the fader showed on the old layer (`SoftTakeoverStateMachine.acceptInboundFader`). A fader unbound
there shows nothing and so takes any move, a jump to 0 included. **Then**: capture what the device
sends on Layer B (`receivemidi dev "X-TOUCH COMPACT"`; Behringer's factory map is believed to be
faders CC 28–36, touch CC 111–119, encoders CC 37–52, pushes notes 55–70, buttons notes 71–109), give
each control a per-layer address so input routes and feedback goes out on the active layer's numbers,
and judge a move after a layer change against the new layer's readback rather than the old one's.

### `AP-SYNC-SHOW-SAFE`

**Make a sync run safe beside a show, and let auto-sync run again during one.** In the 13 December
12:30 show the desk's writer connection was held for 4.2 s by the 12:40 auto-sync run
(`db.connection.wait`), and two GOs earlier in that show waited 227 ms and 261 ms for it. A run
snapshots, diffs and imports in long transactions on the one writer connection (`maximumPoolSize = 1`,
`docs/database-engineering.md`), so a GO, the FX tick's transactions and every other write queue behind
it. For the run, `AutoSyncScheduler` held every project's auto-sync while a cue stack ran in this desk
(the live show's active stacks rather than a saved playhead), writing one
`AUTO_SYNC_SKIPPED` activity row per show, and a manual `Sync now` still ran whenever it was pressed.

**Then**: take the run's long work off the writer, so a GO never waits behind it:
- export the snapshot on a reader connection, which in WAL needs no writer;
- do the git and diff work outside any transaction;
- import in short transactions, or as one transaction measured and shown to stay brief.

Measure a real show's run with `db.connection.wait` and the `cue.go` spans, then remove the show-running
hold. Decide at the same time whether a manual `Sync now` during a show should warn first.

**Designed** in [`sync-beside-show-plan.md`](completed/sync-beside-show-plan.md), whose last session removes the hold. Measuring in session 10 found two
faults worse than the wait, both there today with *Sync now*: a pull into a running show stops every stack, and an edit saved while a
pull runs is lost. The export moves to a read-only connection, as above. The git and diff work was outside any
transaction already. The import stays one transaction and puts in only what changed, since split up it could leave half a pull.
`sync_state`, rewritten whole after each push or pull, held the writer as long as the export and was not in this note. Another desk's changes wait until someone presses Stop, or
for 30 minutes with nothing running, and *Sync now* asks first only when some are waiting.

### `AP-GO-FROM-MEMORY`

**A GO that opens one transaction, not six.** A surface show GO reads the playhead
(`DaoProject.activeStackId`), the stack's row and `runState.effectiveNext` before `cueStackGo`, which
resolves the stack's uuid and then runs `advanceStack` and `activate`, each in its own transaction on
the writer. WAL took the screens' reads off that connection, so each costs a few milliseconds when
nothing else writes, but any write in front of one still delays the light. **Then**: answer the
playhead, the stack's run settings and the on-deck entry from the run state the desk already holds
(`showChanged`, `CueRunStateTracker`), and cache uuid → id for stacks, cues and entries as
`stackIdForUuid` does, invalidated on the list-change signals. Count the connection acquisitions per GO
in a `RouteIntegrationTest` before and after (`DeskMetrics.global.dbConnectionWait.count`).

**Designed** in [`go-latency-plan.md`](completed/go-latency-plan.md) session 3, which keeps the aim and not the method. The six reads before the light move to
read-only connections that never wait for a write, gathered into one. Answering them from memory was declined, because a
missed refresh would fire the wrong cue. Measured in session 6: a surface GO takes the writer about ten times, six of them
before the light, and none of the six writes.

### `AP-SURFACE-INPUT-THREAD`

**One input thread per surface, faders coalesced, buttons never dropped.** Each device's events run
one at a time on a `Dispatchers.Default` collector, so a slow press holds every later event, faders
included, and a long stall can overflow the 256-event `DROP_OLDEST` buffer, which may drop a release
and leave a flash on. `midi.dropped` counted those drops, until the queue stopped dropping and
`midi.backlog` (`midiBacklog` in `/perf/desk`) replaced it. **Then**: give each surface a
single-thread dispatcher as OSC has, conflate `Move` events per control so a backlog is one write per
fader, and carry presses and releases on a queue that never drops. Changing how input is ordered is why
this waited for the run to end.

**Designed** in [`go-latency-plan.md`](completed/go-latency-plan.md) session 5: presses and releases are never dropped, and waiting moves of one fader merge. A
thread for each device was declined. In session 6, 400 fader moves 15 ms apart with GOs among them never backed up the
queue.

### `AP-SNAP-WRITE-DIRECT`

**A snap write that skips the changer pool.** `ControllerTransaction.apply()` blocks on `runBlocking`,
under the publish lock, until each channel's changer on the shared `ArtNet-changer` pool has taken the
write, and during a big crossfade those changers are busy with 10 ms fade steps. Faders peaked at
32 ms in the show, so this is unproven. **Then**: measure the wait inside `apply()` under a crossfade
first; if it matters, let a write with `fadeMs = 0` go straight to `currentValues`.

**Rejected**, with the reason in [`followups.md`](followups.md#ap-snap-write-direct). Measured in session 6: of 2,335 calls
to `apply()`, in crossfades and fader sweeps, the longest waited 9 ms.

### `AP-MIDI-TRACING`

**Trace a surface input as OSC's messages are.** MIDI has no transaction of its own, so a `cue.go`
span cannot say which door it came through, and `midi.latency`'s `ingressButton` mixes the dispatch
with every listener a GO fires (and times a button's release too). **Then**: a sampled
`surface.input` transaction with child spans (as `osc.message` has), `ingressButton` split into
dispatch and listeners, a count of database acquisitions per input, and `egressLed`/`egressMotor`
timed from enqueue to the USB write rather than the enqueue alone (`docs/observability-engineering.md`).

**Designed** in [`go-latency-plan.md`](completed/go-latency-plan.md) session 2.

The soak test of the WAL and GO changes on 14 December (the report is the artifact
`https://claude.ai/artifact/DL8DrH2Zy6DVJA1ms9W1W2`) ran the Sleeping Beauty show under load on both
builds and found the items below, and `AP-EDIT-HOLDS-WRITER` (§7). None loses data or stops a GO, so they
waited for the run to end.

### `AP-WAL-ON-QUIT`

**The desk never folds its WAL in when it quits.** `docs/database-engineering.md` says closing the last
connection folds the WAL back in, but nothing closes the pools on a real desk: `State.shutdown()`, which
closes them, is only called by tests, and *Quit desk* ends in `exitProcess(0)`. Every quit leaves
`lighting7.db-wal` and `lighting7.db-shm` beside the database holding the latest writes (107 KB, a
minute of cue edits, in the test). SQLite replays them at the next start, so nothing is lost; a copy of
`lighting7.db` on its own is missing them. In the soak the WAL also grew steadily, about 37 KB a minute,
and reached 3.5 MB in 75 minutes without shrinking.

To reproduce: start the desk, edit a cue, quit (SIGTERM or *Quit desk*), and list the data directory.
The log has no Hikari `Shutdown initiated` line.

**Then**: close the reader and writer pools on `ApplicationStopping` and before `exitDesk()`, or run
`PRAGMA wal_checkpoint(TRUNCATE)` there, and check a quit leaves no `-wal`. Correct the doc whichever
way it goes, and say there that the three files travel together. Confirm in a long run that SQLite's
automatic checkpoint caps the WAL near 4 MB while the reader pool is busy.

**Reproduced in session 5**, and worse than noted on a new desk: after a SIGTERM the `.db` was one 4 KB page and
all 803 KB of the database was in the WAL, so the `.db` copied alone held nothing. Closing the pools on
`ApplicationStopping`, as suggested, would strand a transaction still running: `HikariDataSource.close()` drops a
connection in use, and SQLite's driver ignores the abort. So the desk closes them on `ApplicationStopped`, after
the last request, and waits up to 5 s for work under way. *Quit desk* needs nothing of its own, as its
`exitProcess` runs the same shutdown hook. The Windows launcher's tray *Quit* and its updates still leave the
WAL, because Windows ends the backend without its hooks.

### `AP-COLD-START-GO`

**The first few minutes after a desk starts are slow.** The first GO after each of four starts took
121–207 ms to reach Art-Net, against about 30 ms once warm. In the first 30 s window the desk's own
`midi.latency` for a surface button reached 183–305 ms and `midi.queue_wait` 107–217 ms, and windows
stayed above 60 ms for about five minutes. From then on, over five shows, no window passed 68 ms and
`midi.queue_wait` stayed under 11 ms. Both builds showed it, so it is not the WAL change's doing; a desk
restarted between shows, or reinstalled during the run, meets it on the first cues of the next show.

To reproduce: start the desk, start a show, GO through its first cues from the surface, and read
`midi.latency` (`ingressButton`) and `midi.queue_wait` for the first windows against later ones, or time
the first GOs to Art-Net.

**Then**: find what the first GOs pay for. Likely suspects are JIT and class loading on the GO, cook and
surface dispatch paths, first use of Exposed statements and the record cache, and show startup work still
running in the background. Trace the first GOs after a start with `cue.go` spans, then warm what the
operator's first press needs before the show is marked ready: a cue cook of each stack's first entries,
one dry dispatch through the surface router, the GO's queries, or a class-data-sharing archive for the
class loading. Until then, run a few cues before the house opens.

**Designed** in [`go-latency-plan.md`](completed/go-latency-plan.md) session 4. Session 6 found the main cause, which is none of the suspects above: the first input after a start
loads the show's undo history on the input thread (`HistoryService.ensure`), 488 and 624 ms in two starts. A first GO took 654 ms
to Art-Net. First use of code and queries is the rest, about 140 ms. The soak's 121 to 207 ms did not show the history load,
perhaps because something had already written.

### `AP-GO-HOLDS-SURFACE`

**A surface GO keeps the input thread after the light has changed.** In the four-hour soak of the WAL
change (20 shows, 1,978 surface GOs, warm desk), every GO reached Art-Net within 95 ms, but the desk's
own `midi.latency` for buttons, which times the whole dispatch on the surface's input thread, reached
103–149 ms in 6 of 398 30 s windows; every GO in those windows had reached Art-Net within 65 ms. Whatever
runs after the cue is applied holds the thread, and a press made meanwhile waits behind it: the worst
`midi.queue_wait` after warm-up was 58 ms. It costs nothing unless two presses come close together, such
as a quick GO, GO or a GO then a fader.

To reproduce: GO through a stack from the surface, and compare each window's `midi.latency`
(`ingressButton`) with the GO's time to its first Art-Net change.

**Then**: put a span on the post-apply part of a surface GO (history entry, run marks, the run-state and
show publishes, feedback) to find what takes the time, then return from the input thread once the cue
is applied and run the rest elsewhere, keeping its order. `AP-SURFACE-INPUT-THREAD` would stop a slow
press holding faders, but not presses holding each other.

**Designed** in [`go-latency-plan.md`](completed/go-latency-plan.md) session 5. Session 6 found what holds the thread: redrawing the surface reads the playhead, and waits 12 to
29 ms for the writer while move in dark plans its next move on it. Session 3 of that plan takes both off the writer, and session 5
moves what follows the light off the input thread. A second GO on one stack within 400 ms is refused, so what waits is a
fader, a flash or another stack's GO.

### `AP-SOAK-HARNESS`

**A soak harness in the repo, for the next change made during a run.** The WAL change was cleared for a
mid-run install by a throwaway harness in a cloud session; none of it survives the session, so the next
such change starts from nothing. **Then**: add `scripts/soak/`, written fresh and documented in
`docs/testing-engineering.md`, with:

- **Probe channels.** A script that patches a few spare generic dimmers into a copy of a show (one per
  stack) and makes every cue set its stack's probe, alternating full and zero. A GO is timed to its
  probe's first move, which no fade or effect already running can hide, so no cue has to be left out.
- **Art-Net capture.** An `AF_PACKET` socket on loopback with `SO_TIMESTAMPNS`, keeping outgoing ArtDMX
  only, so a frame is timed as it leaves the desk. Universes are pointed at `127.0.0.2`.
- **A GO driver.** GOs over REST (`/cue-stacks/{id}/advance`, `/activate` when stopped) and OSC with
  replies on, a warm-up show before measuring, no press during an automatic follow, simulated screens
  re-reading the allowlisted GETs, cue edits during or between shows, and auto-sync on. Project and stacks
  are arguments, not constants.
- **Analysis.** p50 to max per run, per ten-minute window and per show; screen GETs; the desk log's
  `SQLITE_BUSY`, `SQLITE_READONLY` and errors; sync activity; heap, threads, file handles and WAL size
  over time. Two runs, `main` and a branch, on copies of one data folder, compared side by side.
- **Optional diagnostics.** Java Flight Recorder on the desk, a CPU and run-queue sampler, and a copy of
  Sentry's offline cache every 0.2 s, for explaining a slow GO.
- **The surface path.** Two lines in `KtmidiAccessSource` that open libremidi's JACK API when an
  environment variable is set, with a test, and a JACK client named as the X-Touch Compact sending its
  notes and CCs. Its limits go in the doc: the dummy driver loses about 2% of messages, libremidi leaves
  a JACK client and its port objects behind on every port poll (start `jackd` with `--port-max 4096`),
  and the Windows `javax.sound.midi` layer is not exercised.

Leave out anything tied to one show: pyro timings, house moments on particular pages, the report page.

**Designed** in [`go-latency-plan.md`](completed/go-latency-plan.md) session 1, trimmed: the X-Touch is a pretend device inside the desk, behind a start-up switch, in place of
JACK, and a loopback receiver times the frames. The optional diagnostics are left out. A sync beside GOs is in, for session
10.

The five items below are Chris's notes from programming and running the show, added on 23 December. What
each says about the code was read, not reproduced.

### `AP-BACK-MOVE-IN-DARK`

**GO BACK swings a head to neutral and back again.** Pressing back, the FOH Revolutions (`Source4RevolutionFixture`
heads) move noticeably to a neutral position, then return to the position they were already in, which an
early *Move in dark* had set.

A likely cause: Q12 lights a head that Move in dark placed during Q11. Once Q12's fade ends, the move's
rows are let go and only Q12 holds the position (`MoveInDarkService.endHandOvers`). Going back to Q11,
which keeps the head dark and sets no position, nothing holds it when the fade ends, so it goes to the
baseline, pan and tilt 128 (`FxTarget.baselineFallback`). The head has only just gone dark, so the service
waits its delay (1 s by default) and then moves it to Q12's position, where it began. A GO forward out of a
lit cue into one that sets no position would swing by way of neutral too.

Reproduced in session 1, and the cause holds: from Q12 back to Q11 the head read Q12's position, then 128, 128
from the end of the fade, then Q12's position again after the delay. A GO forward, a snap, *Late* and a GO BACK
during a fade did the same, as did a head whose target stopped lighting it.

**Then**: reproduce it first in `MoveInDarkServiceTest`, sampling pan and tilt from Q12 back to Q11. If the
cause holds, keep a head where it is when a GO takes it dark and the plan has a move for it, until that
move starts; one whose next position is where it stands then never moves. Decide whether a dark head
with no move ahead should also stay put rather than go to neutral. Check a GO forward, a GO BACK during a
fade, and *Late*.

### `AP-STEPPED-CHANNELS`

**Channels that must not fade.** Some channels a head needs in order to work at all are faded with
everything else. The Orbits strobe on the way up and down, as their strobe channel runs between 0 and 97%.
Two corrections from session 2. The MAC 250 and Robe 575 have a fault of the same cause: their shutters open
late on a fade up and shut early on a fade down. The iris Chris saw was a Source Four Revolution's, moving
while lit, which is a real fade and is now in [`AP-LIT-MOVES`](#ap-lit-moves).

97% is DMX 248, the Orbit 70's *LEDs open* band, and 0 is its *LEDs off* band. Between are strobe, pulse
and random flash, with narrow open bands among them (`fixture/dmx/Gear4MusicOrbit70Fixture.kt`). The desk already knows this, as the
channel declares its `StrobeBand`s, but the channel is a slider, and `CueAssignmentResolver` blends every
slider in a straight line. Only a `DmxFixtureSetting` changes in one step, half way. The Robe ColorSpot 575's
iris likewise has pulse bands beside its proportional range (`activeMin` / `activeMax`).

**Designed** in [`stepped-channels-plan.md`](completed/stepped-channels-plan.md), which carries the work: the four types
that are dark at 0 rest open, a fade between two strobe settings follows the lit side, two values inside one
setting still fade, and iris, frost, speed and list-type sliders get rules of their own.
[`cue-transitions-plan.md`](completed/cue-transitions-plan.md) session 3 waits for it.

### `AP-LIT-MOVES`

**Ugly moves while lit, between cues.** Movers often moved visibly on a GO: the Shehds would run a beam or
movement FX through a song, then swing back to their natural wash position in the next cue. *Move in dark*
cannot help a head lit on both sides, and a venue like TCH has too few fixtures to rest one while it moves.
This needs design work first; what is wanted is tools to understand, see and mitigate these moves.

What exists: the stack's static plan already names heads that will move lit into a cue, and why
(`MoveInDarkPlanner.staticPlan`, `LIT_BEFORE` and the other reasons), but it compares the two cues' rows only,
in the families the stack's Move in dark moves. A head swinging on a movement FX over the same stored position
is not listed, which is the Shehds' case. The transitions plan adds a Position lane, a *Transition* tab and
scrubbing on the Stage view.

A Source Four Revolution's iris was also seen moving while lit (session 2), so beam channels count too.

**Then**: explore these, starting from the pantomime's own worst GOs:

- **Find them.** List a stack's lit moves, movement FX included, with how far and how fast each head swings.
- **See them.** Draw a head's path through the GO on the Stage view and in the *Transition* tab.
- **Mitigate them.** Dip a head out, move it and bring it back within the fade; delay or slow the move behind
  another change; ease a movement FX to rest before the GO, or leave it at the nearest point; have other
  heads cover the wash; or suggest which heads to use for an FX, given what the next cue needs of them.

**Designed** in [`lit-moves-plan.md`](lit-moves-plan.md), which carries the work. Measuring in session 12 found nine lit
swings over 100°, all of them heads turning over to an aim they could have reached by a shorter way. The desk counts the
moves that matter, lists them, and lets one be marked as meant. It offers three fixes: going the short way, slowing down
and dipping the head. Its last four sessions wait for cue transitions.

### `AP-SHOW-SCHEDULE`

**Schedule and run a specific show, and reset one under way.** A test run of the stack looks like a real
performance and has to be tidied up afterwards. There is also no way to start the show, step through a few
cues to test the desk, and return to the pre-show state as though it had not happened.

What exists: *Not recorded* and *New run* in the show time panel (`docs/show-time-engineering.md`), and an
admin can delete a run. Each has to be remembered at the time. A new run takes the last run's type, so a test
after a performance is recorded as a performance, and a Start on the same show day resumes a stopped run, so
the real show can carry on from the test.

**Then**: design two things:

- **Scheduled shows**: a list of dates, curtain times and types. A Start is for the scheduled show the
  operator picks or confirms, and anything else is a test, not recorded.
- **Reset show**: stop the show, discard the run under way after a confirm, and leave the next Start to begin
  afresh. Decide whether the pre-show state is a stopped show or the first cue standing, and what a reset
  does about whatever else the test changed (armed standbys, tempos, playback levels, fired events).

Decide whether the schedule syncs, as runs do.

**Designed** in [`show-schedule-plan.md`](show-schedule-plan.md), which carries the work: shows are scheduled,
Start asks which one it is for or whether it is a test, and offers to continue a stopped run, picked first for 30
minutes after the Stop once an act had begun.
There is no *Reset show*. The one Stop asks whether to keep or discard the run and disarms every standby; tempos,
playback levels and the rest of what a test changed stay.

### `AP-RUN-SLOT`

**Early evening shows are listed as matinees.** *Matinee* or *Evening* is worked out in the browser from when
the run was started, against a fixed 17:00 (`runSlot`, `frontend/src/lib/showRuns.ts`). The show is started
before curtain up, so a 17:00 curtain started at 16:30 reads as a matinee, and nothing can change it.

**Then**: let the operator set a run's slot, as they do its type. Without one, judge by the booked curtain
where there is one, and make the hour an evening begins a show setting or drop the guess. A stored slot is a
portable field on the run, so it needs its sync work (`docs/sync-engineering.md`). If `AP-SHOW-SCHEDULE`
comes first, the slot can come from the scheduled show.

**Designed** in [`show-schedule-plan.md`](show-schedule-plan.md): a run takes its scheduled show's slot, which the
operator can change. The booked curtain is no guide on its own. Two of the pantomime's matinees booked the evening's
17:30, so a run with no show goes by when Act 1 began, still against 17:00.

## 7. Explicitly out of scope

- **A cue edit delaying the next GO.** `AP-EDIT-HOLDS-WRITER` was re-measured by
  [`ui-latency-plan.md`](completed/ui-latency-plan.md) session 4, which left it open. Its note is in
  [`followups.md`](followups.md#ap-edit-holds-writer). [`go-latency-plan.md`](completed/go-latency-plan.md) session 3 stops a GO waiting for
  the edit.
- **Implementing a design here.** A design session's work belongs to the plan it hands to.
- **Transition lanes and the *Transition* tab**, which are the cue transitions plan's.

## 8. Follow-ups

- Merging a session changes no running desk; Chris chooses the release that carries it.

## 9. Verification

- **Session 1:** on the rig, GO BACK from a cue lighting the FOH Revolutions leaves them still.
- **Session 3:** a wash crossfading between two cues at one level shows no dip under a lower playback level,
  a lower cue fired from a pad, or a second stack holding it lower.
- **Session 5:** after *Quit desk*, the data directory holds `lighting7.db` and no `-wal`.
- **Session 7:** a marquee over several Fog Fury Jetts takes a typed level, a Spread and an FX.
- **Session 9:** a rig column on the fog machine reads its cues down Act 1.
- **Session 11:** a group of a fog machine and a moving head shows and sets the controls of both.
- **Session 13:** the X-Touch's Layer B moves its motors to the desk's levels, and its buttons fire.
- **Sessions 2, 4, 6, 8, 10 and 12:** once merged, `/next-session` with the name of the plan that took the
  work finds that plan's next session. An item rejected instead is in `followups.md` with its reason.
