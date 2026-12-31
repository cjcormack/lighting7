# Cue Stacks Engineering Documentation

This document describes the Cue Stack system — ordered containers for sequential cue playback with looping and per-cue auto-advance and crossfades of values and FX.

## Overview

A **Cue Stack** is a named, project-scoped entity that groups cues into an ordered sequence for theatre-style playback:
- **An ordered list of entries** (`cue_stack_entries`) — each a cue's place in the stack, or a marker
- **Looping** — wraps from last cue back to first (and vice versa)
- **Per-cue auto-advance** — each cue can individually enable timed progression to the next cue
- **Per-cue crossfade** — each cue can configure its own fade-in duration and easing curve
- **Multiple active stacks** — several stacks can be active simultaneously

Key behaviours:
- A cue may be in any number of stacks, twice in one, or in none — a **loose** cue (cue model plan
  D1, D7). A stack's list names cues; it never owns them: removing an entry or deleting the stack
  leaves the cue (`cues-engineering.md` §"Delete"). The Cues table (`/projects/:id/cues`, cue model
  plan §3.7) lists every cue once from `GET /cues`, each with its entries and its `usedBy` — the busk
  pads, cue slots and `FireCue` bindings naming it — which is where a loose cue is found
- Activating a stack applies the first (or specified) cue's FX
- Advancing steps through the list's cue entries in order, markers skipped
- Deactivating removes all FX tagged with the stack's ID

## Data Model

### Database Tables

```
cue_stacks
├── id (auto-increment PK)
├── name (varchar 255)
├── project_id (FK → projects)
├── loop (boolean, default false)
├── in_running_order (boolean, default true — off is a busk stack)
├── release_at_end (boolean, default false — After the last cue: Release)
├── continue_at_end (boolean, default false — After the last cue: Continue)
├── release_time (Duration, default 2 s — a stop's fade; nanoseconds on disk)
└── unique(project_id, name)

cue_stack_entries (cue model plan session 1 — `models/cueStackEntries.kt`)
├── id (auto-increment PK)
├── stack_id (FK → cue_stacks)
├── cue_id (FK → cues, nullable — null exactly when kind is MARKER)
├── kind (varchar 20 — CUE or MARKER)
├── label (varchar 255, nullable — a marker's text)
├── ordinal (double, default 0.0 — the list's order; ties by uuid, `ENTRY_ORDER`)
├── cue_number (varchar 20, nullable — a number, 0–9999.9999, in its canonical spelling)
├── cue_number_auto (boolean, default false — cue_number was derived from position)
├── auto_advance (boolean, default false — the follow)
├── auto_advance_delay (Duration, nullable — nanoseconds on disk)
├── uuid
└── index(stack_id, ordinal), index(cue_id)

Partial unique index: uq_entry_number_per_stack (stack_id, cue_number)
                      WHERE cue_number IS NOT NULL AND kind = 'CUE'
```

The cue itself (`cues`, `cues-engineering.md` §"Data Model") keeps only what it is — name, fade,
notes, stomp, children; everything that is a matter of the list is its entry's. A list plays in
`(ordinal, uuid)` order (`ENTRY_ORDER`, cue model plan P6) — never by id, which each desk mints for
itself. Every handler writes the order through `writeEntryOrder`, which changes as few entries as it
can (`planEntryOrdinals`): the entries already in order keep their ordinals, and an insert or a drag
takes the midpoint of its neighbours, an append the next whole number. A handler names the entry it
just made or moved in from another stack as **fresh**, so that entry's placeholder ordinal is never
taken for one already in place. It never writes a tie, and
renormalises the stack to `1.0, 2.0, …` only when doubles leave no room. The wire still speaks of a
**position** — `sortOrder` on `NewCue`, `add-cue` and the DTOs is the entry's index in the list,
markers counted.

#### The startup migration

The entries arrived by a one-off migration, `state/CueModelMigration.kt` (cue model plan D5), which
`State.initDatabase` runs **before** the schema is reconciled, while `cues` still has
`cue_stack_id`. It backs the database up with `VACUUM INTO '<db>.pre-cue-model-<utc>.db'`, then in
one transaction makes each cue an entry (its stack, its sort order renormalised per stack by
`(sort_order, id)`, its number, auto flag and follow), each MARKER cue a marker entry labelled with
its name and keeping its uuid (the cue and its children, pads and slots deleted), re-points every
prompt-book anchor to its cue's entry (dropping one whose cue is gone), rebuilds `cues` and
`prompt_book_anchors` from the model and drops `uq_cue_number_per_stack`. A converted database has
no `cue_stack_id`, so a second start does nothing. Its KDoc explains why it is the exception to
`InstallBootstrap.kt`'s "after the schema is created"; `CueModelMigrationTest` runs it over
`src/test/resources/db/pre-cue-model.sql`, the old shape frozen.

#### In the sync archive

From `formatVersion` 32 (cue model plan session 3, `docs/sync-engineering.md` §"Version 32") each
entry is its own record, `cueStackEntries/{uuid}.json`: its stack, its cue (or `kind: MARKER` and a
label), its ordinal, its follow, and its number when explicit — every reader derives the auto
numbers from position, so a drag is one changed file and a renumber touches only the entries whose
written number moved. From v54 the archive carries no auto number at all (§"Auto Numbering"). An
anchor names its entry. A cue file says nothing about where the cue sits.

A v5–v31 archive still imports: each cue becomes one entry in its stack, named with **its cue's
uuid** at its 0-based place, and a MARKER cue a marker entry; a cue with no stack is loose. The
entries a desk held before the bump were renamed the same way once, at startup
(`state/CueEntryUuidMigration.kt`), and each given its 0-based position as its ordinal, so two desks
write the same file for the same place. Two explicit numbers alike in one stack after a merge keep
the number on the lower uuid and make the other auto, and the sync result names it.

### Entry kinds

- **CUE** — places one cue. Participates in advance, go-to and standby.
- **MARKER** — an inert, labelled section divider with no cue behind it (cue model plan D12): made,
  renamed and removed through `/{stackId}/markers`, never through `/cues`. A Prompt Book bookmark's
  *Add as stack marker* (`POST …/prompt-book/bookmarks/{id}/marker`, `…/bookmarks/markers`, and
  `mark_up_prompt_book`'s `markers`) also adds one, before the first cue anchored after the bookmark
  (`docs/prompt-book-engineering.md` §"Bookmarks and stack markers"). Invisible to `advance`;
  `go-to` and `standby` naming one are HTTP 400. Not moved by `sort-by-cue-number`. A row's kind
  reaches the wire as `cueType` (`STANDARD` | `MARKER`), the REST vocabulary — the v32 archive says
  `kind` on the entry record, and only a pre-v32 archive's cue file says `cueType`.

### Cue Number Model

See [`cueNumbering.kt`](../src/main/kotlin/uk/me/cormack/lighting7/routes/cueNumbering.kt); the
frontend mirrors it in `frontend/src/lib/cueNumber.ts`.

A cue number is a **number**: 0 to 9999.9999, at most four decimal places, sorted by value — as on
Eos, grandMA3 and MagicQ. `2.1` and `2.10` are one number, `2.15` sits between `2.1` and `2.2`, and
`10` comes after `9`. It is stored in one canonical spelling (`canonicalCueNumber`: `2.10` is `2.1`,
`007` is `7`, `.5` is `0.5`, a leading `Q` dropped), which is what lets `uq_entry_number_per_stack`
refuse two spellings of one number. Every write boundary — the entry `PATCH`, `add-cue`, `POST /cues`,
Record, `renumber` and the MCP tools — reads a typed number through `parseTypedCueNumber`, refusing
anything else 400 `CUE_NUMBER_INVALID` with `CUE_NUMBER_RULE`; one another entry holds explicitly is
409 `CUE_NUMBER_TAKEN`. A blank one is the auto scheme's.

Prefixes, letter suffixes and dotted runs (`S1-3`, `14A`, `1.2.3`) were allowed until database step
11 (`state/CueNumberMigration.kt`), which cleared every number that was not one and wrote the rest in
their canonical spelling, each such entry then numbered from its place. An archive an older desk
wrote can still carry one: the importer clears it the same way (`importedCueNumber`), warning.

### Placement: a number that reads out of order

A number **reads out of order** where it sits when the nearest numbered cue before it is not below it,
or the nearest after it is not above it (`outOfOrderAt`; an auto number equal to it does not count,
since the write takes it over). Every door that writes a number to a cue in a stack — the entry
`PATCH`, `add-cue`, `POST /cues` and Record — takes a `placement` (`CueNumberPlacement`,
`routes/cueNumberPlacement.kt`):

- **`HERE`** (the default) writes it where the cue is, or where it was asked to go — out of order or
  not. The desk's number edit has always done this, and the MCP tools still do.
- **`BY_NUMBER`** writes it and moves the cue to its number's place: just after the last cue numbered
  below it, else just before the first numbered cue (`positionForNumber`). The cues it passes take
  numbers from where they land, as *Fix Order*'s do. `add-cue`'s older `insertByNumber: true` is this.
- **`ASK`** writes nothing when the number would read out of order, answering 409
  `CUE_NUMBER_OUT_OF_ORDER` `{error, code, number, previous?, next?}` (the neighbours it reads out of
  order against); in order, it is `HERE`. The client then asks the operator — *Move to its place* or
  *Keep it here* (`frontend/src/components/cues/CueNumberPlacement.tsx`) — and sends again. Every
  number field in the UI sends `ASK` first: the cue sheet's Cue # column, the cue editor's header, the
  card, the Prompt Book's rail and card, and Record's *Cue #* (the Prompt Book's create-a-cue sheet places
  by page order and only checks the number). The error toast leaves that code to its caller (`SILENT_CODES`).

### Renumber

`POST /{stackId}/renumber {entryIds, start, step?}` numbers the named cue entries, **in their stack
order**, `start`, `start + step`, … as explicit **whole** numbers (`step` defaults to 1). Nothing
moves; a number that then reads out of order waits for *Fix Order*. The numbers are written in two
passes, so the named entries may trade numbers, and an auto number in the way gives way as a typed
one's does; one an unnamed entry holds explicitly is 409 `CUE_NUMBER_TAKEN`, naming each. 400
`CUE_NUMBER_INVALID` for no entries, a marker or another stack's entry, a start below 0, a step below
1, or a last number past 9999. The cue sheet's selection bar draws it as *Renumber…*
(`RenumberCuesButton`), and so do several of its Cue # cells set at once, through one `RenumberForm`,
starting from the first selected cue's whole number or the digit typed at the grid.

| Class | Rule | Examples | Behaviour |
|-------|------|----------|-----------|
| **Numbered** | a number | "1", "1.5", "14.25" | Sorted by value |
| **Unnumbered** | `cue_number` is null | — | Given an auto number (below) |

### Auto Numbering

A cue entry with no typed number is given one derived from its position, flagged with
`cue_number_auto`. `renumberAutoEntries(stack)` recomputes them and is called from every handler
that changes a stack's membership, order or numbers: cue create / delete / copy, `reorder`,
`add-cue`, Remove from stack (each stack an entry left), `sort-by-cue-number`, `renumber`, the marker
routes, Record's new cue, the AI's `build_cue_stack` (once, after it has placed every cue), the entry
`PATCH` when it changes a number, an import and an undo's restore. Marker entries take no number and
are not an auto cue's neighbours.

**Every auto number is derived from position and the typed numbers alone**, on every stack write
(venue-rig-fixes plan D6). An auto entry's stored number is never read, so a list always reads the
same however it got there: typing a number moves the auto numbers after it (a typed Q30 is followed
by Q31, and in five auto cues the second typed `4.5` reads 1, 4.5, 5, 6, 7). Typed numbers are never
touched. **A number the show calls should be typed**: an auto number moves when a number before it is
typed or a cue before it comes or goes.

A typed number **is in place** when it is above the previous typed number in place; the first is in
place when the cues before it fit the free whole numbers below it, counting from 1 or else from 0
(D7). The cues between are labelled in maximal runs from the typed numbers in place either side, with
**whole numbers**:

- The whole numbers after the one before that are free in the stack and below the one after: `3` →
  `4`, `5`.
- Only the cues there are not enough of those for take **decimals**, between the last whole number
  and the next typed one, evenly spaced in the fewest places that fit (exact first, so a midpoint is a
  midpoint): one cue between `3` and `4` is `3.5`, one between `3` and `3.5` is `3.25`, two between
  `3` and `4` are `3.3` and `3.7`, three between `1` and `4` are `2`, `3` and `3.5`. This is the point
  cue Eos and MagicQ give an insert between consecutive numbers.

A run with nothing in place before it **counts up from 1** where that fits below the cue that follows
(two cues before `30` are `1` and `2`), else takes the highest free whole numbers below it (a lone cue
before `1`, or before `0.5`, is `0`). With nothing in place either side the run counts up from 1, so a
fresh stack numbers `1`, `2`, `3`. A cue with no room even in four places (between `3` and `3.0001`)
stays blank.

**A typed number out of place neither anchors nor bounds a run**: the run counts through it, taking
its step but never its number (numbers are unique in a stack), and the frontend's out-of-order check
offers *Fix Order*. So 38 auto cues before a typed `30` read 1–29 and 31–39, the 30 out of place, and
the auto cue after it 41; two auto cues before a typed `1` read 2, 3. A typed number too low for the
cues before it reads out of order rather than renumbering them. `CueNumberingTest` pins the rule,
`CueNumberingRouteTest` and `EntryNumberingTest` (a marker in the list) through the routes.

**An import derives auto numbers from scratch**: the archive carries typed numbers only (sync v54), so
the importer — a pull, a clone, an import — numbers every stack's auto entries from position once its
entries are in, and every desk reading one archive numbers it alike. A v53-or-older archive could also
carry an auto number its writer held in place, which nothing tells apart from a typed one, so every
number an archive carries imports as typed; the Cue # cell's Clear hands a stray one back.
`copy_to_project` stores `cue_number` and `cue_number_auto` as they are. Database step 16
(`state/AutoNumberTidyMigration.kt`) derived every stack's auto numbers once, when this rule arrived.

Typing an explicit number releases that value from any auto sibling holding it (`releaseAutoNumber`)
so the edit can't be rejected by `uq_entry_number_per_stack`; clearing the field hands the cue back to
the auto scheme. `renumberAutoEntries` writes in two passes with a flush between, since two auto
numbers swapping places would otherwise be a transient duplicate.

### Key Design Decisions

- **A stack lists cues; it does not own them** (D1) — `add-cue` adds an entry, sharing a cue another
  stack already holds; deleting a stack deletes its entries, their anchors and its set, and leaves
  its cues, loose where it was their last stack (`?deleteLooseCues=true` deletes those, D17). The
  caller always names the stack and the entry (P7) — nothing picks a cue's "home" stack
- **Ordinal** as a double, ties broken by uuid, so an insert or a drag lands between two entries
  without rewriting the list (`writeEntryOrder`), and two desks inserting into one gap play their
  entries in the same order (sync v32, one archive file per entry)
- **Per-cue fade settings** allow different transition timing for each cue in a stack; `fade_duration = null` means snap-cut
- **`cue_number` does not play the stack** — the entries' order remains the authoritative playback order; a number is what the operator reads and types, and *Fix Order* or a `BY_NUMBER` placement is how it moves a cue
- **Markers are entries, not cues** — `advance`, `go-to` and standby only target cue entries
- **Per-cue auto-advance** allows some cues to auto-advance while others wait for manual progression
- **EasingCurve enum** (LINEAR, SINE_IN_OUT, CUBIC_IN_OUT, etc.) stored as string for extensibility

## The running order and busk stacks

The show is the project's ordered stacks, and its playhead is `projects.active_stack_id`. The
**running order** is the stacks in it: `STACK` rows with **In the running order** on
(`cue_stacks.in_running_order`, busk-stack plan D1, D2). A stack with it off is a **busk stack** — a
song or a moment run from its own GO, a pad, a binding, MCP or OSC — which the playhead never reaches:
`/show/activate`, `/show/advance` in either direction and the client's boundary GO and next-stack label
walk only the running order (`orderedStacks` in `routes/projectShow.kt`, `lib/runningOrder.ts` on the
client), and `/show/go-to` on one is 409 `CUE_STACK_NOT_IN_SHOW`. Every stack that existed before the
column, and every new one, is in it.

A busk stack is never the playhead (D4): taking the playhead stack out of the running order is 409
`CUE_STACK_IS_PLAYHEAD` (stop the show or move the playhead first), and an undo that does it clears
the playhead, as an undo of the stack's delete does (`RecordRestorer.stopLeavingStacks`); import and
pull already clear it. The Show view lists busk stacks after the show's own, past a *Busk* divider, on
the tab strip and the stack list, each running one with a live dot and its live cue's number; the
off-playhead banner offers *Jump to live* but not *Make this stack live* for one. A drag in the stack
list reorders within its side of the divider; which side a stack is on is its setting's.

### After the last cue: Stay, Loop, Release or Continue

What a GO past the last cue entry does is one choice (D3): **Stay** on it (as before), **Loop** to the
first, **Release** the stack (`release_at_end`), or, on a stack in the running order, **Continue** into
the next stack (`continue_at_end`). Any two of Loop, Release and Continue together, and Continue on a
busk stack, are 400 `CUE_STACK_INVALID`, judged on the stored stack with the request laid over it, as is
a release time outside 0–60 s; the `PUT`'s run settings, like `moveInDark`, keep what is stored when
absent. A `POST` or `PUT` that makes a busk stack and names no `releaseAtEnd` sets it unless the stack
loops, and one that names no `continueAtEnd` clears it (`CueStackRunSettings.resolve`, which MCP's
`create_cue_stack` and `build_cue_stack` share).

A busk stack also says how it sits **over the show** (D7, `over_show`): **Adds**, the default, composes
its cues with the show's by the usual rules, in the busk band above every show stack; **Replaces**
makes every key its cue sets its own, intensity included, the FX under it held back until it releases
(§"Holds"; `docs/lighting-composition-model.md` §"Replacing stacks"). Replaces on a stack in the running
order is `CUE_STACK_INVALID`, and a `PUT` that puts a stack back into the running order and names no
`overShow` sets Adds.

Release at the end is `advanceStack` FORWARD from the last cue entry with nothing armed: it stops the
stack as [the stop](#a-stop-fades) does and answers `ActivateResult.released`, which the REST advance
words as the stack stopped (`CueStackDeactivateResponse.released`) and MCP's `go_cue_stack` and
`advance_cue_stack` as a release. A follow off the last cue releases it the same way, from inside the
follow's own job, after its last suspension, so the stop's cancel of that job is harmless. The run
state carries `releasedAtEnd` (`CueRunState`, `cueRunStateChanged`, omitted when false) until the
stack's next start, and `stacksWithRunState` includes such a stack, so a window that connects later
learns it; the desk still names the first cue as next, which is what a start would fire.

Continue at the end is `advanceStack` FORWARD from the last cue entry with nothing armed, on the show's
playhead stack: the manager hands it to `continueToNextStack`, which the show sets to
`performShowContinue` (`routes/projectShow.kt`), and that is the show's boundary GO,
`performShowAdvance` FORWARD: the playhead moves to the next stack in the running order, its first cue
(or its armed standby) fires, and the stack left is held on stage until that cue lands, then goes over
its fade. The GO answers as that stack's GO. A follow off the last cue continues the same way, from
inside the follow's own job, which is how a blackout followed by the next act's house cue runs with
no GO. A stack set to Continue that is not the playhead's, or is the last stack in the running order,
stays on its last cue. A next stack that cannot start (no cue entry, or `CUE_STACK_LIMIT`) refuses the
GO, 400 or 409 at the advance route, and moves nothing: `performShowAdvance`'s `keepOnRefusal` puts the
playhead back and takes the stack off hold, so it stays live on its last cue, and a follow logs the
refusal.

The Show view's GO reads two predicates (`lib/runningOrder.ts`): **GO releases** — the playhead stack
is set to Release, live, with nothing armed — sends GO to the stack's own advance, which releases it;
**nothing on deck** — no next cue, or the stack released at its end — makes GO the boundary GO into the
next stack in the running order. On the last stack the phone's GO reads END.

### A stop fades

A deliberate stop is `CueStackManager.stopStack` (D6): the REST deactivate, `/show/deactivate`, MCP's
`deactivate_cue_stack`, a stack pad's *Release* and a solo bank's release of a sibling stack, a
`CueStackStop` button and OSC's `/stop`, and Release at the end. The stack reads stopped at once — out of the live table,
its follow cancelled, its run state stopped — and each cue it had on stage (its live cue and,
mid-crossfade, the cue that fade was taking out, or the stage hold of §"A GO during a fade") fades from the
weight it stood at to 0 over the stack's **Release time** (`release_time`, default 2 s), its FX shrinking with
it, as do those of the cues a hold stands for, or stays at full where
another hold (a loose press, another stack) keeps it. It is never left at part weight. The rest of the
teardown — the stack's own cue-less FX, Move in dark, the standby, scenery and the desk's arm — runs as
before. A release time of 0 is the old snap. A replacing stack's release hands every key it set back to what
the stacks below it compose to, by the same weight.

The mechanics: the crossfade driver's **release** (`CueCrossfadeDriver.startRelease`) holds every cue
of the stop with the weight it started from, ramped as w₀ × (1 − eased) and dropped at the end;
`cancel`, `forgetOutgoing` and the end of the fade treat each as outgoing. The stop takes the in-flight
GO fade off the stack without moving its weights (`detach`), and lets its hold go with
`Departure.RELEASE`, which skips `takeOff`'s pin to full that a GO's `FADE_OUT` keeps.

- A stop on a stack already stopped and still releasing changes nothing: the release runs on.
- A GO or restart mid-release fades its new cue in over that cue's fade, as every start does, and leaves
  the release running: the driver takes it out of the stack's slot (`detachRelease`), and its cues go on
  down from where they stand on its own clock, dropped at its end. A cue the GO brings back on leaves the
  release (`forgetOutgoing`) and fades up from the weight it stood at to full over its fade and curve,
  never dipping (`CueCrossfadeDriver.start`'s `incomingFrom`; a 0 s fade snaps it to full), and an
  effect it shares with a released cue is taken back from where it stands rather than started again
  beside it (`CueHolds.acquire`'s `adoptLeavingFrom`). Both hold for a later GO while the detached
  release still runs, the stack live again by then. The stack keeps its rank until every release of
  its has ended, through a later stop too; a `deactivateStack` cuts the detached releases short.
- A stack delete, a project switch and the undo restorer let go at once (`deactivateStack`), cutting a
  release short. The show's advance and go-to hold the live stack they left until the next operator GO
  on the playhead's stack (`holdUntilPlayheadGo`), the "already on this entry" GO and a Release at the
  end included. That GO lets it go after its own cue is on, over its own fade time and curve rather
  than the held stack's release time, the release paced by the GO's fade (`startRelease`'s `pacedBy`)
  so both ramps land in one weight update a tick. The incoming cue's HTP levels cross with the held stack's
  cues as with the GO's own outgoing cue, so a level held on both sides stays steady however many cues go
  out ([lighting-composition-model.md](lighting-composition-model.md) §"Crossfade behaviour").
  A GO that snaps, or lands nothing new, lets it go at once. A
  follow on either stack does not release it; an operator's GO on the held stack itself takes it out
  of the hold. The hold is carried across a same-project reload (`ShowCarry.heldForPlayheadGo`), and
  the show's Stop, or anything that clears the playhead (a stack delete, an undo), stops the held
  stacks over their release times, since no playhead GO will come. A reload that finds the playhead cleared
  (a sync pull deleted its stack) does not bring them back, and they go out in its own crossfade. The advance and go-to leave a
  stack that is stopped and still releasing alone (`isReleasing`), so a GO into Act 2 during Act 1's
  release lets it finish; a stack stopped with no release running is torn down by the advance as
  before, its standby with it.
- *Make this stack live* fires nothing: it is the go-to's `STANDBY`.

## Runtime: CueStackManager and the hold registry

`CueStackManager` (`fx/CueStackManager.kt`) runs stacks: which **entry** each live stack is on, its
auto-advance timer, and GO / GO TO / BACK. It does not make a cue live itself — every path that puts
a cue on stage or takes it off goes through the **hold registry**, `fx/CueHolds.kt`, reached as
`cueStackManager.holds` (cue model plan P3, §3.4).

Three halves of running a stack live beside it rather than in it:

| Class | Owns |
|-------|------|
| `fx/CueHolds.kt` | What holds each live cue, its priority, and bringing a cue on (first hold) and taking it off (last release) — FX, Tier 4 rows, stomp, timed FX, triggers and events |
| `fx/CueCrossfadeDriver.kt` | The Tier 4 fade weights: one in-flight fade per stack, its tick loop, the outgoing cue it must drop (rows and leaving FX) if cancelled — unless a hold has that cue again — and the stage hold a GO during a fade starts from (`fx/StageHold.kt`). FX envelopes ramp on their own (`fx/FxEnvelope.kt`) |
| `fx/CueRunStateTracker.kt` | Standby arming, the definition of "next", `CueRunState` and its broadcast. Reached as `cueStackManager.runState` |

The tracker reads the manager's bookkeeping through a `LiveStacks` snapshot rather than the mutable
entry, so one broadcast frame can't describe two moments.

### Holds

A cue is live while anything **holds** it, and comes off with its last hold (D3: a cue live in two
places is one contribution, never two). A hold is one of:

- **`Stack(stackId, entryId)`** — a running stack whose live entry names the cue. A GO, GO TO, BACK,
  activate or auto-advance moves it from entry to entry.
- **`Loose(seq)`** — a press with no stack behind it (D6): `POST /cues/{id}/apply`, the MCP
  `apply_cue`, a busk cue pad, a cue slot, MIDI `FireCue` and a hand place. One loose hold per cue;
  pressing it again re-stamps it as the newest. `/cues/{id}/stop`, `stop_cue`, a second pad or slot
  press and a solo bank sibling let it go.

The registry decides three things:

- **`acquire` on a cue's first hold brings it on** — its ad-hoc and Look FX (growing from
  nothing over the GO's fade, effects plan D1), its Tier 4 rows (at weight 0 when a crossfade will
  bring them in), its stomp, its timed FX and triggers, and its **events** (D15). Any other
  acquire only restamps its priority: nothing on stage moves.
- **`release` of its last hold takes it off** — triggers and timed FX stopped, FX removed
  or shrinking to nothing over the GO's fade, its rows dropped or left at full weight for the
  caller's crossfade to take down. Any other release only restamps.
- **A cue's priority is its highest hold's.** A stack hold composes at its stack's band and rank,
  then the entry's position, markers counted (`stackPriority`; busk-stack plan D5, P3: **latest GO
  wins**, show stacks below busk stacks — `docs/lighting-composition-model.md` §"Holds and the loose
  band"); a loose hold at `LOOSE_BAND + seq` (`2_000_000_000 +`), above every stack, the newest press
  on top (D10). So a pad pressed over a running stack wins on every LTP attribute until it is let go,
  and the stack takes over again on release with nothing re-fired. A write that shifts entry
  positions (reorder, add-cue, sort, a cue created, recorded or deleted mid-list, an entry or a marker
  added or removed) calls `holds.restampEntries(stackEntryPositions(stack))`, `stackId → entryId →
  position`, which re-ranks only the stack holds of the stacks it names, each at its stack's rank.
- **The ranks** (`CueHolds.ranks`, `fx/StackRanks.kt`): an operator's GO — start, GO, GO TO, BACK,
  the REST and MCP doors, a pad — takes the top of its band (`activateEntry(…, operator = true)`, the
  default); a follow (`scheduleAutoAdvance`) and a reload's re-GO keep the stack's rank. A stop gives
  it up once its release ends (`CueCrossfadeDriver.onReleaseEnded`), a snap stop at once, and the
  stack PUT moving a live stack into or out of the running order takes the top of its new band
  (`onBandChanged`). `applyRankChanges` restamps every moved stack's holds, the rows and leaving
  effects its crossfade or release still has fading (`fadingCuesOf`) and its Move in dark
  contributor. A 1 000th running stack in one band is 409 `CUE_STACK_LIMIT` on the activate, advance
  and go-to routes.
- **Replaces** (D7): a hold of a busk stack on *Over the show: Replaces* (`DaoCueStack.replacesShow`,
  read at the GO) gives its cue a **replace group**, beside its priority as `CueStamp`, which the
  layer stamps on its rows and keeps while they fade; the resolver folds such a key to the stack's
  rows over whatever is under them, and the effects under it are held back by its weight
  (`docs/lighting-composition-model.md` §"Replacing stacks"). A change to the setting lands at the
  stack's next GO.

So FX envelopes follow the holds, as the rows' weights do (effects plan §3.5): a GO between
two entries of a cue that stays held moves no envelope, a GO onto a cue another stack or a press
already holds moves none, and a stack moving off a cue a press still holds leaves its FX at
full. A loose hold has no fade: its FX snap on and off with its rows. Each FX a cue coming
on cooks to is matched by one rule (`continues`: the same stored FX row —
`FxInstance.layerFxUuid`, a Look's, a palette's or the cue's own ad-hoc row's uuid — on the same
target and attribute, with the same `lookFxSettings()`), an ad-hoc one across a GO by its run key
(`handsRunTo`, below), and arrives one of four ways:

- **Taken back.** A cue brought on again while its fade-out is still running (Chris's answer,
  session 4) keeps its own instances: they grow from where they stand over the new hold's fade, or
  return to full at once on a snap — no respawn, no phase jump. That covers a press, another
  stack's GO and a GO BACK or GO TO on the same stack, which leaves the returning cue's
  FX for its acquire. One the cue no longer cooks to (it was edited meanwhile) finishes
  going, and one the engine retired in that instant is spawned afresh.
- **Adopted** (P4). A GO that takes one cue off and brings another on hands the incoming acquire
  the outgoing cue (`adoptFrom`: the outgoing cue's only hold is this stack's live entry). An
  incoming FX matching one of its live instances takes that instance over, id and phase kept,
  and is not faded — unless it is paused or has Runs set, which the incoming cue starts afresh. A
  Look layered at two speed masters is two FX, so one leaves and one arrives. Should a press
  take the outgoing cue between the two holds, or the acquire fail, the adoptions go back
  (`giveBack`) and the incoming cue runs its own.
- **Handed on** (stack-timeline plan D7, D8). An ad-hoc FX's row is its cue's alone, so it is
  never adopted by `continues`; its **run key** (`cue_ad_hoc_fx.run_uuid`) is what carries it
  across a GO. Under the same `adoptFrom` and the same paused and Runs rule — an incoming row with Runs
  starts afresh too, an accent its GO fires — an incoming ad-hoc FX with a key takes over
  the outgoing cue's instance with that key, target and attribute,
  restamped with the incoming row's uuid. Same settings, it runs on untouched; different ones, it is
  edited in place at the GO, not over the fade (`FxAligner`, `routes.alignFx`: phase kept, but
  a move between Seconds and a master restarts it), and an edit refused leaves the instance to its
  cue, which fades it out while the incoming row spawns. `giveBack` restores a handed-on instance's
  cue, row uuid and settings; should the edit back be refused, the cue it returns to is marked edited
  since GO, so *Update stage* puts it right. The candidates are tried in compose order and each is taken once, so a
  key two rows of one cue share (an import, which keeps keys as they arrive) hands one instance to at
  most one row, the same one every time; a loose press hands on nothing.
- **Spawned**, growing from nothing over the fade.

Instances carried over get fresh compose orders in the cue's layer order (`restampComposeOrder`),
so a cue composes the same however it was reached.

The engine parts below stay keyed by cue — `CueAssignmentLayer`'s rows and fade weights,
`CueTriggerManager`'s jobs, `FxInstance.cueId` — which is what D3 makes correct. An FX a cue
brings on is tagged with the stack that brought it (`cueStackId`), for the FX list's readout;
nothing removes FX by that tag any more (`removeFxForCueStack` removes only
stack-scoped FX with no cue).

The registry's lock covers the bookkeeping only; the engine work runs outside it, and reads
(`isHeld`, `priorityOf`, `stackOf`) take a volatile view. A stack delete stops its stack inside its
own transaction, and the pool is one SQLite connection, so a lock held across a cook (which can read
the Look cache) would deadlock the two until Hikari timed out.

What holds every live cue is published as **`cueHolds.state`** — `State.cueHoldsFrame`, a
`StateFlow` that outlives a show so a socket survives a project switch (§"WebSocket"). Runtime only:
never persisted, never synced. A same-project reload carries the stacks' entries, their ranks, their
standbys and the loose cues in press order (`ShowCarry`), restoring the ranks before the re-GOs and
re-taking each loose hold without firing its events; a project switch starts empty.

### Edited since GO and Update stage

A stored cue edit sends nothing to the stage (show-cue-editing plan P2), so a held cue whose rows,
layers or FX are written is **edited since GO**: the stage still shows it as it came on. The
registry keeps the mark (`CueHolds.markEdited`, a set beside the holds) and `cueHolds.state` carries
it as `edited: true`.

- **What sets it**: the cue's `PUT` and `PATCH` when the write changes what *Update stage* would
  send — `DaoCue.stageContent()`, its own rows' values and its untimed layers and ad-hoc FX,
  compared across the write — and only while something holds the cue. A name, fade, notes, scenery
  or events write does not, nor a row's own fade, nor a timed layer or FX: Update
  stage sends none of them (Chris's call, 2026-10-17, narrowing plan §3.5). **A Look or palette edit
  that moves its FX** marks every live cue layering it (Chris's call, 2026-10-17, amending §3.5):
  `republishForSourceEdit` republishes those cues' rows, never their FX, and
  `CueHolds.markIfLayerFxMoved` compares what the cue's untimed layer FX cook to now with
  what they cooked to as it came on or was last brought in line — a held cue with no rows of its
  own included, which the row republish never visits. A values-only edit republishes and marks
  nothing.
- **What clears it**: the cue's first hold (it comes on as stored), its last release and *Update
  stage*. A Record, an Update or the patch-edit tool's republish (`republishCueIfLive`) leaves it:
  it moves the rows and not the FX (Chris's call, 2026-10-17, amending §3.5). Nor does a
  Record or Update into a held cue set it: the FX it recorded are the programmer's instances,
  still running, which an *Update stage* would start a second copy of.
- **`POST /cues/{id}/update-stage {dryRun?}`** (`routes/cueUpdateStage.kt`) sends a live cue's stored
  rows and FX to the stage and answers `{rows, fx: {edited, stopped, started}, fadeMs,
  curve}`; `dryRun` answers the same and sends nothing, which is what the confirm words its fade
  from. 409 `CUE_NOT_LIVE` when nothing holds the cue. One runs at a time.
  - **Rows and FX come from one cook** (`buildCombinedCueLayerCook`, fired timed layers
    included), so both read one version of every Look. The rows go through `CueHolds.restage` →
    `CueAssignmentLayer.restageAssignments`, which asks under the publish lock whether a hold still
    has the cue — a release's row drop takes that lock too — so no rows are left behind a cue a GO
    took off meanwhile. A key that moves ramps over the cue's own fade and curve, released keys
    included, and a snap cue snaps. A setting goes at once, and so does a slider whose ramp would run through
    levels that mean something else: a strobe changing band, a list, or an iris, frost or speed outside its normal
    range. A strobe going to closed goes at the end
    ([lighting-composition-model.md](lighting-composition-model.md) §"Fades"). The ramp is a transmit-time fade (`TransmitFade`, the curve
    threaded through `resetToFallback` to the controller's `ChannelChange`), so a cue with rows keeps
    its crossfade weight, and one with none that a GO is still bringing in takes the weight that
    crossfade has reached (`CueCrossfadeDriver.incomingMove`). A GO's fade is not borrowed: a GO
    between two entries of one cue moves nothing, the driver holds one fade per stack, and a loose cue
    has no stack. `rows` counts the (head, attribute) keys whose value changes.
  - **A key a running FX covers does not ramp**: the publish leaves it to the FX, whose tick
    re-reads the base with no fade, so the base under an FX moves at once, and under an FX
    the update starts the ramp is overwritten on the FX's first tick. A row's own fade has the
    same limit; a ramp there needs a per-cue fade in the resolver rather than at transmit
    (`FU-UPDATE-STAGE-EFFECT-RAMP`).
  - **FX** are reconciled against the running instances the cue's holds spawned, by stored
    uuid, cue layer, target and attribute (`CueFxKey`; `cueFxInstances` builds what a first
    hold would spawn, as `bringOn` does). A matched instance whose settings differ is edited in place
    through `applyFxUpdate`, no `targets`: id and phase kept, but a move between Own tempo and a
    master restarts its loop. One the in-place edit refuses is started afresh. An unmatched running
    instance shrinks to nothing over the cue's fade. An unmatched stored FX grows from nothing
    over it, at the cue's priority — **but only one the cue newly gained**: the registry keeps what
    the cue's first hold spawned (`spawnedFx`, updated by each Update stage), and an FX in it
    with no running instance — one whose Runs ran out, one another cue's stomp removed — stays off. A
    changed layer brings its FX in line the same way, a palette layer's head by head.
  - **Settings compare with master 1 spelled once** (`comparableFxSettings`): a stored null and
    master 1's uuid are one master, and only the master an FX's timing reads is compared — so an
    FX moved onto master 1 by uuid still matches its stored FX, here and in a later GO's P4
    adoption (`CueHolds.continues`).
  - **Compose order** is restamped only when the cue's untimed instances are out of its layer order,
    and its timed and script-spawned instances then keep their order after them.
  - **Not re-run**: events, scenery, stomp and the cue's speed-master tempos (a GO's, as events
    are), and the cue's **timed** FX and layers — fired
    things, whose timers keep what the last first hold armed; their next GO lands them (Chris's call,
    2026-10-17). Their instances carry no stored uuid, which is how the reconcile leaves them. A
    recurring timed layer's next fire re-cooks the rows as they were armed, as it did after a Record;
    and an FX moved from timed to untimed starts beside the copy its timer already fired, which
    runs on until the next GO (`FU-UPDATE-STAGE-TIMED`).
  - Current project only and both roles, as a GO is: it stores nothing.

### Per-Stack State

```kotlin
private data class ActiveStackState(
    val stackId: Int,
    val activeEntryId: Int,
    val activeCueId: Int,
    var autoAdvanceJob: Job?,
    // Copied from the live cue at activation, so the run-state broadcast can describe
    // the stack without going back to the DB.
    var fadeDurationMs: Long?,
    // How long the GO's crossfade runs: the cue's fade, or its lanes' length (§"Transition lanes").
    var transitionDurationMs: Long?,
    // The cue's own flag. What goes on the wire is derived from `autoAdvanceJob` instead —
    // "will it advance", not "is it configured to".
    var autoAdvance: Boolean,
    var autoAdvanceDelayMs: Long?,
    // Null unless a real crossfade is under way — a cue that snapped, or a GO between two
    // holds of cues that were already on and stay on, has no elapsed time to report.
    var fadeStartedAtMs: Long?,
)
```

Stored in a `ConcurrentHashMap<Int, ActiveStackState>`, keyed by stack. The live **entry** is the
stack's position (P2); the cue is what that entry names.

### Standby — the armed "next"

Lives in `CueRunStateTracker`, reached as `cueStackManager.runState`.

`standbys: ConcurrentHashMap<Int, CueEntryRef>` (`stackId → entry`) holds the entry an operator has
armed as the next GO. It sits **beside** `activeStacks`, not inside `ActiveStackState`, for two
reasons: an entry can be armed before the stack is running (pre-show), and activation replaces the
whole `ActiveStackState` entry. A marker is never armed.

Transient runtime state — never persisted, never synced (see `docs/sync-engineering.md`'s
decision tree).

It used to live in the browser. Each session computed "next" for itself, so a cue armed on a
tablet was invisible to the desk and the two disagreed about what GO would fire. There is now
one definition, `effectiveNext`:

> the armed standby, when one is set and isn't already live — else the positional next
> cue entry, honouring `loop`. Null at the end of a non-looping stack.

Everything reads it: `advanceStack` FORWARD **fires** it (so a client calls `advance`
unconditionally instead of choosing between `advance` and `go-to`), `activateAtFirstCue` starts a
stopped stack on it, `CueStackDetails.nextEntryId` / `nextCueId` report it, and the run-state
broadcast carries it. A GO consumes the standby; deactivating a stack clears it.

`orderedCueEntries` (the stack's cue entries, markers left out, as `CueEntryRef(entryId, cueId)`) +
`positional` are the shared primitives — `advanceStack` and `effectiveNext` cannot drift because
they walk the same list by the same rules. Both walk **entries**, so a stack that names one cue
twice steps through both. The one difference is at a non-looping boundary: `positional` returns null
there, which GO reads as "stay on the current entry" and "next" reads as "nothing on deck".

### The GO cooldown

An operator GO on a stack within `show.goCooldown` (`local.conf`, default 400 ms, `0` off) of the
last GO that stack took is refused, so a bouncing surface button or a double-click fires one cue,
not two. `fx/GoCooldown.kt` keeps one time per stack, on the `State` so a project switch keeps it;
transient, never synced.

The presses are the doors an operator uses for GO: `CueStackManager.go` (a surface GO, a stack pad,
OSC `/stack/{s}/go`, MCP's `go_cue_stack`), `POST …/cue-stacks/{id}/activate` with no entry and
`…/advance` FORWARD (the Show view's GO) and their MCP twins `activate_cue_stack` with no entry and
`advance_cue_stack` FORWARD, and an operator's `/show/advance` FORWARD and the surface's
boundary GO, which press the playhead's stack. A GO that lands on another stack (a boundary GO,
Continue) starts that stack's window too, and so does `/show/activate`'s first GO. Auto-follow,
Continue's own crossing, BACK, go-to and OSC `/stack/{s}/cue/{n}/go` never ask. A refused GO
does not restart the window, and a GO refused for another reason, or one that fired nothing, leaves
the last one standing; a boundary GO that moved the playhead keeps its window even when the next
stack refuses its GO.

The refusal is 409 `GO_TOO_SOON` on REST, `ActionOutcome.Refused` with that code on a surface or
OSC (the address log), and an MCP error. The Show view puts back the cursors it moved before the
desk answered (`runnerSlice.goRefused`); the toast says why.

### Key Methods

| Method | Description |
|--------|-------------|
| `activateEntry(state, stackId, entryId, scope, fireEvents)` | Make an entry the stack's live one (handles the crossfade and auto-advance) |
| `advanceStack(state, stackId, direction, scope)` | Advance forward/backward respecting loop; BACKWARD fires no events |
| `goToEntry(state, stackId, entryId, scope)` | Jump to a specific entry |
| `go(state, stackId, scope)` / `activateAtFirstCue(...)` | GO a live stack, or start a stopped one on its effective next; `go` is an operator's press, through `goCooldown` |
| `stopStack(state, stackId)` | The deliberate stop: reads stopped at once, its cues fading over the release time (§"A stop fades") |
| `deactivateStack(stackId, state)` | Release the stack's hold at once, cancel its fade (a release included) and timers |
| `getActiveEntryId(stackId)` / `getActiveCueId(stackId)` | The live entry, and the cue it names (or null) |
| `getActiveStackIds()` / `isStackActive(stackId)` | Live stacks |

On `cueStackManager.holds` (`CueHolds`):

| Method | Description |
|--------|-------------|
| `isHeld(cueId)` / `looseHeld(cueId)` / `holdsOf(cueId)` / `priorityOf(cueId)` | What holds a cue and at what priority |
| `snapshot()` | Every live cue with its holds, as `cueHolds.state` carries it |
| `cuesHeldOnlyBy(stackId)` | The cues a stack alone holds — what preview takes out of the base |
| `takeLooseCue(state, cueId)` / `toggleLooseCue(state, cueId)` | A press: take a loose hold (or re-stamp it as the newest), or take/let go by its current state |
| `dropLoose(state, cueId)` / `dropAllLoose(state, exceptCueId)` / `dropAll(state, cueId)` | Let a press go; every press but one (`/apply?replaceAll`, `apply_cue`'s `replaceAll`); every hold of a deleted cue |
| `restampEntries(entryPriorities)` | Re-rank the stack holds after a write that moved entry positions |

On `cueStackManager.runState` (`CueRunStateTracker`):

| Method | Description |
|--------|-------------|
| `setStandby(state, stackId, entryId)` / `clearStandby(state, stackId)` | Arm / disarm the next GO. Refuses an entry of another stack and a marker — arming is a deferred GO |
| `getStandbyEntryId(stackId)` / `getStandbyCueId(stackId)` | The explicitly armed entry, and the cue it names |
| `effectiveNext(...)` | What the next GO fires, as a `CueEntryRef`. Two overloads: one taking the stack's already-loaded entries (for the details DTO), one that queries |
| `runStateFor(state, stackId)` | The stack's run state, for the broadcast and the connect-time snapshot |
| `stacksWithRunState()` | Stacks that are live or hold an armed entry — what the connect snapshot walks |

### Activate Flow

0. **Read, off the writer.** The stack, its next entry, the entry's cue and the playhead are read in one
   transaction on the show lane (`DbLane.showRead`, `docs/database-engineering.md`): `advanceStack` and
   `activateAtFirstCue` read what is next and the GO onto it (`goRead`) together, so they agree, and hand
   it on; a direct `activateEntry` reads its own. A GO never waits for an edit's commit, and fires the cue
   as last committed. A GO within a stack takes the writer not at all before its light; crossing stacks
   (Continue, the show's GO at a stack's end) and the show's Start, Stop and go-to still write the playhead
   on the writer (go-latency plan D4). Inside a transaction already open on the writer, the GO reads
   there, so it sees that transaction's own writes.
1. Cancel this stack's auto-advance, and take over its in-progress crossfade. A GO with a fade starts from
   what the stage shows (§"A GO during a fade"); a snap, or a re-fire of the live entry, cancels the fade,
   and the driver drops its outgoing cue's rows unless a hold has that cue again. A stopped stack's running
   release is neither but detached (§"Release").
2. **Acquire the incoming entry's hold, then release the outgoing's** — in that order, so a GO
   between two entries naming one cue (D7) never lets it go. With a fade, the incoming cue arrives at
   weight 0 if this is its first hold — a stopped stack's first GO included — and the outgoing cue's
   rows are left at full weight if this was its last.
3. Fade only what moved: the incoming cue if its hold was the first, the outgoing cue if its release
   was the last. A cue already held elsewhere stays at full on both sides, so a GO from A1 to A2 of
   the same cue — or onto a cue another stack already holds — moves nothing, and the run state
   reports no fade (`fadeStartedAtMs` null).
4. FX fade by weight with the values (effects plan D1): on a crossfading GO the incoming cue's
   new FX grow from nothing and the outgoing cue's shrink to nothing, each instance's envelope
   ramping on the clock over the cue's fade and curve, or by the *FX in* or *FX out* lane of its target
   (§"Transition lanes"); the FX the two cues share run on
   (§"Holds", P4). A side with FX and no rows fades all the same — the gate is rows *or*
   FX, so an FX-only cue fades. A first GO from a stopped stack fades the same way with nothing
   going out: an HTP key's one contributor reads value × weight, so it fades up from 0 (or from a
   lower stack's level), and an LTP key with one contributor lands at once, as on a console — but for a
   dimmerless head's colour mix, which is its level and so fades up from black (and a cue going out
   with nothing to cross to takes it down to black over the fade; `Assignment.colourIsIntensity`). A 0 s
   (or null) fade, a re-fire and a reload's re-GO (`operator = false` on a stopped stack) snap, values
   and FX alike, so a reload never moves the rig.
5. The **incoming** entry's follow schedules the auto-advance, even when it names the cue that was
   already live (D7).
6. **The cue is on stage. What follows only tells others of it**, and runs in the follow-on queue (below):
   the run state, then the scenery (`SceneryService.onEntryLive`, §"Scenery"). The GO returns without
   waiting for either. Every stop (`stopStack`, `deactivateStack`, through `afterStop`) hands over the same
   two, its scenery by `onStackStopped`. Both read on the show lane, as do Move in dark's plan, the run
   recorder's timing map and the body of a cue's activation or deactivation script.
7. The cue's **events** fire inside step 2's acquire — on the cue's **first** hold only (D15), and
   never on the BACKWARD arm of `advanceStack`. A GO onto a cue another stack or a press already
   holds fires none. Every stop drops the desk's arm (`onStackStopped`)

**The follow-on queue** (`state/FollowOnQueue.kt`, `State.followOn`) is one thread for the desk that runs
what follows a change to playback, in the order the changes were made, whichever door they came through:

| In the queue | On the caller, before it returns |
|---|---|
| a stack's run state, for the screens and the surfaces' lights (`publishRunState`): a GO, a stop, a pause, an arm, a list edit | the cue's rows and FX, the crossfade, the stacks a GO releases |
| the playhead (`Show.announcePlayhead` → `showChanged`): a Start, Stop, go-to or crossing | Move in dark's hold and re-plan |
| the held-cue lights (`cueHoldsChanged`) | the show-time recorder, which stamps the time when it is told, and has a loop of its own |
| the scenery of a GO, a stop, a loose hold taken or let go | the desk's arm dropping on a stop (`effectsService.onStackStopped`), and *Show on* |

- **Every action uses the one queue**, so a Stop just behind a GO cannot clear the scenery before the GO's
  piece puts it back.
- **A run state says what its own action made**: the live entry, the armed one and *released at end* are taken when
  it is queued, in one step with its stamp (`CueRunState.seq`), so frames leave in stamp order. Only the stack's
  list is read in the queue, on the show lane. Inside a transaction the list is read there and then, since only that
  transaction sees what it has written.
- **A piece that throws, or takes over half a second, is logged**, and holds up only what is queued behind it.
- **A reload of the same project finishes the queue first** (for at most 5 s), so what it carries is up to date. A
  switch to another project, and a quit, drop it.
- **A test that reads a broadcast or the scenery after a GO waits for it** with `State.awaitFollowOn()`
  (`testsupport/FollowOn.kt`); `SceneryService.awaitIdle()` does so itself.

A loose press runs the same acquire with a `Loose` hold and no crossfade: the cue's FX, rows,
stomp, timed FX, triggers and events come on exactly as a GO's would (the old separate apply
path is gone), and its scenery is tracked as a loose track (`SceneryService.onLooseHeld`).

A step "merge cue palette into stack palette" used to sit in this flow, and the stack carried a
positional colour list its cues inherited. That whole grammar is gone — an FX parameter names a
colour palette (`pal:{uuid}`) whose answer does not depend on which stack is running — so a stack
carries no colour state at all.

## Crossfade (Option B — Intensity Envelope)

A GO's fade moves two things over the same time and curve: each live cue's Tier 4 fade weight,
which `CueCrossfadeDriver` ticks, and each of its FX's **envelope**, which ticks itself. A cue with transition
lanes has a weight for each lane instead (§"Transition lanes").

A strobe does not fade between its bands: the side that is lit has it, and two lit sides change half way. A cue
behind a closed shutter leaves its dimmer out of the fade
([lighting-composition-model.md](lighting-composition-model.md) §"A strobe steps").

### The FX envelope

`FxInstance.envelope` is an immutable `FxEnvelope` (`fx/FxEnvelope.kt`): a level, or a ramp
from one level to another over a duration on an `EasingCurve`, read on the clock wherever the weight
is read (`intensityMultiplier` is its level now). So the FX need no loop of their own: `CueHolds`
sets the ramps as the holds move — `bringOn` spawns an arriving cue's FX on `0 → 1` before they
are added, `takeOff` sets a leaving cue's on `now → 0` — and every change of fade is one
compare-and-set on the instance. An instance on its way out is **leaving**: it belongs to no cue,
layer or Release any more, and the engine's 50 Hz ticker-woken passes remove it once it reaches 0
(`FxEngine.retireFinishedLeaving`, which runs whatever is running, so a paused or beat FX ends
on time too).

### The envelope is a weight, not a scale

`FxOutput.scaled()` is gone (effects plan session 1). `intensityMultiplier` is the **envelope**, one
factor of the weight applied after the blend — `out = before + (blended − before)
× amount × envelope × stackAmount`, the last the cue stack's runtime FX amount (effects plan D10) — so an envelope going to 0 hands the attribute back to what is underneath rather
than driving an `OVERRIDE` to 0. See `docs/fx-engineering.md` §"Amount, direction and runs".

Applied in the target, after the blend: `calculateFxOutput` returns the raw output, and each of
the three FX output sites hands `FxTarget.applyValue` the pass's weight (`FxEngine.weightOf`, which is `FxInstance.weight` with the stack's amount). Beat and wall-clock FX share those three, differing only in
the `PhaseSource` the compose pass hands them:
1. `processFixtureFx` — direct fixture
2. `processGroupFx` — group member direct
3. `processElementKeys` — per-element distribution, serving both the multi-element fixture
   expansion and a group's `FLAT`/`PER_FIXTURE` element lists (they became the same walk once
   the expansion started arriving pre-resolved — see `FxTargetExpansion`)

### Crossfade Coroutine

`CueCrossfadeDriver.runFade`, launched by `CueCrossfadeDriver.start`.

```kotlin
private suspend fun runFade(outgoingCueId, incomingCueId, durationMs, easingCurve) {
    val startedAtMs = clock() // the driver's: CueStackManager.crossfadeClock, the system's on the desk
    while (true) {
        val progress = ((clock() - startedAtMs) / durationMs).coerceIn(0.0, 1.0)
        val eased = easingCurve.apply(progress)
        // Outgoing: 1→0, Incoming: 0→1 — one list, so the engine republishes once per tick
        fxEngine.cueLayer.advanceFades(buildList {
            outgoingCueId?.let { add(CueFades.Move(it, leaves = true, weight = 1.0 - eased)) }
            incomingCueId?.let { add(CueFades.Move(it, leaves = false, weight = eased)) }
        })
        if (progress >= 1.0) break
        delay(CROSSFADE_TICK_MS) // 16 ms, ~60fps
    }
    // Remove outgoing's Tier 4, pin incoming at 1.0
}
```

Cancelling mid-flight (a snap GO, a re-fire, or the stack stopping at once) drops the outgoing cue's
assignments too — end-of-fade would have removed them, so without that they'd linger frozen at
whatever weight the fade had reached. **Unless a hold has that cue again** (`cancel(stackId,
isHeld)`): then its rows are pinned at full instead, since another stack or a press is holding it
on stage. The incoming cue is pinned at full. A fade's two sides are read every tick, so a cue
that gains a hold mid-fade is taken out of it (`forgetOutgoing`) rather than faded off under it. A tick reads
them and writes their weights in one step under the publish lock, as does whatever takes a cue out of a fade, so
no late tick writes an old weight over a cue just put at full.

`cancel` treats the FX as it treats the rows: the abandoned outgoing cue's leaving FX are
removed at once (`FxEngine.retireLeaving`) unless a hold has it again — that hold took them back — or
the cancelling GO is bringing it back (`returning`), whose acquire takes them back. The incoming
cue's FX are left as they are: once its hold has gone, the stack manager puts at full (`settleFx`) only those
that stay on, because another hold keeps the cue or the next cue adopted them. The driver is started for a
side with FX and no rows too, so that a cancel can find them; its tick moves only rows.

### A GO during a fade

A GO with a fade of its own, while the stack's last GO is still fading, goes on from what the stage shows: no
light jumps as it lands (`CueCrossfadeDriver.interrupt`).

- **The stage hold.** What the stack's cues show on each key they set is composed at that instant
  (`CueAssignmentResolver.standing`) and published as one set of rows (`CueAssignmentLayer.holdStage`), in the
  same publish that drops the cues' own. The hold is the new fade's outgoing side, and goes when it ends. It
  takes in every cue the stack has on: both sides of the fade, the last hold if that fade started from one, and
  what its detached releases are still taking down. So a stack never has two.
- **Its id** (`StageHold`) is no cue's: provenance reports its keys with their stack and no cue, and
  `activeCueIds`, the previews' `assignmentsExcludingCues` and the hold registry never list it. It composes at the
  live cue's priority, moves with its stack's rank, and does not follow an edit to the cues it stands for.
- **What it holds.** An LTP value is composed over the stacks beneath and held at full weight, since a cue half
  way in over another stack shows a blend that neither alone would give. An HTP level counts the other stacks'
  cues it was crossing with. In a replacing stack the hold keeps the weight the stack had over what it covers, but
  for a strobe and the levels its shutter can close on, which are held at full, and a key nothing else sets while
  the stack is at no weight (a *Step* curve), which it goes on showing.
- **FX** go on from where they stand, over the new GO's fade: both old cues' shrink from the level they have
  reached, and one the new cue shares grows back from there. A cue the GO goes BACK to takes its own back. The
  cues whose rows are in the hold and whose FX are still going are the fade's `leavingFx`, for a rank change, a
  stop or a cancel to find.
- **A head Move in dark set for the cue coming up** is held where that cue put it, not at the crossfade's blend
  beneath the move (`MoveInDarkService.handingOver`). A move for a later cue is never in the hold.
- **A cue held elsewhere too** (another stack, a press) goes to full, as in `cancel`, and is not in the hold.
- **A GO onto another entry of the cue still fading in** carries it on up from the hold, over the new entry's fade.
- **A stop** during such a fade releases the hold with the live cue, from the weights they stand at. **A GO that
  fails** puts the live cue back at full.

What still jumps as a GO lands, with or without a hold: a stack above, itself part way in, crosses with only the
next contributor down; and the first GO on a stack still releasing two cues on one LTP key crosses with the higher.

### Easing Curves

`EasingCurve` (`dmx/EasingCurve.kt`) has twelve: `LINEAR`; `SINE_`, `QUAD_` and `CUBIC_`, each `IN`, `OUT` and
`IN_OUT`; `STEP`, which jumps at the end, and `STEP_HALF`, half way. A cue stores one by name in
`cues.fade_curve`, and `toCueApplyData` parses it once, so a GO and *Update stage* play the same curve. The cue
`POST`, `PUT` and `PATCH` refuse any other name with 400 `FADE_CURVE_UNKNOWN`, listing the twelve; a name is
read in any case and stored in capitals.

The screens once offered `EASE_IN`, `EASE_OUT` and `EASE_IN_OUT`, which the desk had no curve for and played as
`LINEAR`. Database step 24 (`state/FadeCurveMigration.kt`) and `LegacyNames.fadeCurve`, for an archive, read
them as `SINE_IN`, `SINE_OUT` and `SINE_IN_OUT`. Any other unknown name becomes `LINEAR` with a warning.

The browser draws each curve beside its name (`CurveGlyph`) from `frontend/src/lib/easing.ts`, held to the enum
by `src/test/resources/dmx/easingCurves.fixture.json`, which both suites read. Change a curve in Kotlin first.

### Transition lanes

A cue's **transition** is how a GO into it crosses from what was on stage. Its fade and curve are the default for
everything in it; a **lane** is an exception, for one kind of change and optionally one group or fixture within
it (cue-transitions plan, `docs/plans/completed/cue-transitions-plan.md`). The lanes belong to the cue being gone to.

They are one JSON list on the cue, `cues.transition`, empty by default (`models/cueTransition.kt`,
`TransitionLaneDto`):

| Field | Holds | On |
|---|---|---|
| `kind` | `UP` (*Intensity up*), `DOWN` (*Intensity down*), `COLOUR` (*Colour*), `POSITION` (*Position*), `BEAM` (*Beam*), `FX_IN` (*FX in*), `FX_OUT` (*FX out*) | every lane |
| `target` | `{type: group \| fixture, key}`; absent is everything of the kind | any |
| `startMs` | how long after the GO it starts, 0 to 600 000 | any |
| `timeMs` | how long it takes, 0 to 600 000; 0 lands at its start | any |
| `curve` | an `EasingCurve` name | any |
| `perHeadMs` | how much later each head starts than the one before, 0 to 60 000 | all but `FX_IN`, `FX_OUT` |
| `order` | a `SpreadOrder` name but `PING_PONG` and `UNIFIED`, which start no head after another | all but `FX_IN`, `FX_OUT` |
| `colourPath` | *Colour path*: `STRAIGHT`, or round the colour wheel, `SHORT` or `LONG` | `COLOUR` |
| `settingsAt` | when a stepped setting, such as a gobo, changes: `START`, `HALF`, `END` | `COLOUR`, `BEAM` |

An absent field is inherited, from the kind's lane or else from the cue. A lane that sets no field is not
stored. A cue has one lane for each kind and target, and at most 64. A cue with no fade may have lanes.

The cue `POST`, `PUT` and `PATCH` take `transition`, the whole list. Absent, a `PUT` and a `PATCH` keep what is
stored; `[]` clears it, as `null` does on a `PATCH`. A write that breaks a rule is 400 `TRANSITION_INVALID`, naming every problem,
and writes nothing. A target the rig lacks is kept, and the cue's read-only `unknownTargets` lists it.

*Duplicate* and a copy to another show carry the lanes, a copy reporting each target the other rig lacks.
Renaming a fixture or a group (`RigKeyReferences`) renames it in the lanes, and removing one names the cue. The
Timeline's `before` image carries them, so its `restore` puts them back. They are not in `stageContent`, so
writing one does not mark a held cue *Edited since GO*, as a fade edit does not.

#### What a GO does with them

Every GO plays them: the button, GO BACK, a follow, a surface, OSC, Claude. A loose press and *Update stage* keep
the cue's one fade. `TransitionPlan.compile` works them out once at the GO, from the lanes, the cue's fade and
curve and the rows of both sides; the outgoing side is the outgoing cue, or the stage hold of a GO during a fade. A cue
whose lanes time nothing gets no plan, and its GO is the one weight of §"Crossfade".

- **Each (target, family) has a slot**: a start, a time, a curve, a `settingsAt` and a colour path, found field by field from the closest
  lane. That is the fixture's (an element's own, then its fixture's), then a group's holding it (the later in the list
  first), then the kind's, then the cue.
- **Up or Down goes by the head**, from its level on the two sides, a side that sets none being 0: lower is Down, equal
  or higher Up. A head with no dimmer has its colour on Up or Down where one side of it is dark, else on Colour. A strobe is
  on its head's lane. White and amber go with the colour, and fine channels with the position.
- **`perHeadMs` starts heads one after another**: a head's place in the `order`, from 0, times `perHeadMs` is added to its start. The place is
  `SpreadOrder.steps`, the rank the order gives an FX, so *Centre out* starts a pair together.
  - The closest lane to set `perHeadMs` or `order` ranks its own heads, less those a closer one ranks. One that sets only an `order`
    rolls them among themselves at the `perHeadMs` it inherits, from the lane's start. A group with neither keeps its place in the kind's roll.
  - Only heads the GO moves on the kind are ranked, so one that stays as it is, or that Move in dark has in place or catches up
    (`MoveInDarkService.landedBy`), leaves no gap.
  - A kind's heads are fixtures in patch order and a group's its members in theirs, a fixture's elements together. The lane of a
    fixture with elements rolls across those.
  - `RANDOM` is drawn from the cue's uuid, so it is the same at every GO, in the tab and on another desk.
  - What a released stack leaves on a head the cue does not set rolls on Down.
- **`colourPath`** is how the slot's colour crosses (`fx/ColourPaths.kt`): straight in RGB, or by hue, saturation and lightness round the wheel. The rule
  is in `docs/lighting-composition-model.md` §"Crossfade behaviour". A fade cut short part way keeps its path, so nothing jumps, and a cue fully in has none.
- **`CueFades` gives each part of the rig its own weights.** The fading cues' weights and `CueCrossings` are divided
  into fields, one for each set of keys that every running plan times alike, so a level both cues hold stays
  steady under any lanes, and what lands early lands on its own. They are one again once no plan is running and
  nothing fades. `CueAssignmentResolver` reads the field of each key it composes.
- **An attribute only one side sets** lands at the GO, or stands until the whole transition ends, whatever its lane says. A
  level, and a dimmerless head's colour, fade on their lanes.
- **`settingsAt`** moves the change of whatever steps on a Colour or Beam lane, a setting or a slider, to the lane's start or
  end. It goes by the lane's clock and not its curve.
- **A cue with no fade may have lanes**: what a lane gives time takes it, and the rest lands at the GO. That GO is a
  crossfade, which plays no row's own fade time, so a Look that fades in over 2 s on a snap GO lands at once here, even on
  a key no lane is for.
- **The length** is the end of the last lane that moves something: a lane for what neither side changes, or what Move in dark has in place or catches up, adds none. An FX
  coming, going or still growing counts its own lane, or the cue's fade. A cue already up, held elsewhere, adds nothing of its own. It is how long the outgoing cue is kept, what Move in dark waits for and
  what the run state sends as `transitionDurationMs`. A follow still counts from the GO.
- **`FX_IN` and `FX_OUT` time each FX the GO brings on or takes off**, on its envelope and not a slot (`TransitionPlan.FxTimes`; `docs/fx-engineering.md`,
  *The envelope*). A cue whose only lanes are these has a plan too.
  - An FX goes by its target's lane, found field by field as a slot is: a fixture's own, a group's own, then the kind's, then the cue. One on a
    selection goes by the first of its targets that has a lane, its own or its group's.
  - One waiting to start runs at 0, in phase with an FX started at the GO. One with a fixed number of runs counts them from its start instead. If a GO or a stop takes it off before then, it is never seen.
  - An FX both cues share runs on and has no lane. One still growing or going when a GO cuts a fade goes on from where it stands, by the new cue's lanes.
  - The envelopes and the crossfade start from one instant (`FadeStart`), so an FX and a light on lanes alike move together.
- **A stack the playhead's GO lets go of** goes out on the lanes of the cue the GO goes to, joined to its fade: with the
  cue's own lane where the cue sets the same thing, else on Down. Its FX go by `FX_OUT`, and on the Down lane of each FX's own target in each field no `FX_OUT` lane sets. Where the GO moves nothing of
  its own, its cue being up already, the release plays the lanes by itself.
- **A GO, a GO BACK or a stop part way along** starts from what the stage shows, each part from where its lane had it.

The stack read gives each row whose cue has lanes a `transitionDurationMs` too, worked out against the entry above it
(`stackTransitions`, which matches effects as the transition read does), with `transitionSpans`, `[{kind, startMs, endMs}]` for each kind that moves something, and Move in dark's static plan counts a follow's dark from it. The GO's own can differ:
the stage may not stand where the cue above would have left it.

## Move in dark

When a moving head goes dark, the desk moves its position, colour and beam to the cue that lights it
next, so that cue's GO only brings it up (move-in-dark plan, `docs/plans/completed/move-in-dark-plan.md`). It
is live, never stored: nothing is written to a cue, and turning it off undoes it at once (D1).

**The setting is the stack's** (D2): `cue_stacks.move_in_dark`, `move_in_dark_when` (`EARLY | LATE`),
`move_in_dark_delay` and `move_in_dark_time` (`duration()`, 1 s and 2 s) and `move_in_dark_families`
(a sorted comma list of `POSITION`, `COLOUR`, `BEAM`), read through `DaoCueStack.moveInDarkSettings`
(`models/moveInDark.kt`). The column defaults are off, so every stack that existed before reads off;
every door that creates a stack — `POST /cue-stacks`, `create_cue_stack`, `build_cue_stack` — writes
it **on** unless the request says otherwise. A clone, an import and a copy between projects keep what
is stored. The wire's `moveInDark {on, when, delayMs, timeMs, families}` is on `NewCueStack` and
`CueStackDetails`; on a `PUT` an absent object, or an absent field, keeps what is stored. 400
`MOVE_IN_DARK_INVALID` names every problem at once (a delay or time outside 0–30 s, an unknown `when`,
an empty or unknown family). A `PUT` applies at once, without releasing the stack.

**The cue that lights a head has a setting of its own** (D3): `cues.move_in_dark_mode` (`STACK | EARLY
| LATE | OFF`, default `STACK`), `move_in_dark_delay` and `move_in_dark_time` (nullable `duration()`,
null the stack's) and `move_in_dark_live` (a JSON list of head keys), read through
`DaoCue.moveInDarkSettings`. Whether, when and how fast a head moves is its **target** cue's
(`CueMoveInDarkSettings.effective`): *Stack* follows the stack's setting; *Early* and *Late* apply even
on a stack that is off; *Off* — and a head the cue keeps live, a fixture's key covering its elements —
moves in the GO's fade, lit, and is neither moved ahead nor caught up at that GO. A delay or a move
time the cue sets is its own; the families are always the stack's. The cue `POST`, `PUT` and `PATCH`
take `moveInDark {mode, delayMs, timeMs, live}`, each field absent keeping what is stored (the default
on a create; a `PUT` or `PATCH` without the object keeps it, a `PATCH` naming `null` resets it), and
`CueDetails.moveInDark` reads it back with `unknownLive`, the live keys the running rig lacks — kept, as
a row's dead target is. `parseCueMoveInDark` refuses an unknown mode or field, a delay or time outside
0–30 s, a live key that is not a string, as 400 `MOVE_IN_DARK_INVALID`, every problem at once.
*Duplicate*, `POST /cues/copy-from` and MCP's `copy_to_project` carry it (`CueCopier`). A stack that is
off still plans while a cue of its list sets *Early* or *Late* (`anyCueMovesOnItsOwn`).

**Dark** is read on the output (D4, `fx/HeadIntensity.kt`): every channel that lights a head — its
own DIMMER and UV, an LED ring's effect channel, its parent's master dimmer for an element, and on a
dimmerless head its colour mix —
is 0 as composed (a parent lit only through its elements, a bar whose cells carry every level, reads
their channels, so what it carries itself can move) (cues, FX, the programmer and park; `DmxController.getValue` under the show's
layered park), before the grand master, a blackout and the venue hold. A head an Intensity FX drives
(on its own dimmer or strobe, or its parent's) is lit whatever the FX outputs this frame.
`HeadIntensity.classify` is also what the grand master scales (`GlobalScalerState.refreshClassification`
reads each head's `ownLevels`), so the two cannot disagree about what lights a head (P3).

**The planner** (`fx/MoveInDarkPlanner.kt`, pure) walks the play order from the live entry — the
effective next (`CueRunStateTracker.effectiveNext`: the armed standby, else positional), then on,
wrapping a looping stack, at most once round and never back onto the live entry — and gives each head
the first entry whose cue lights it: an intensity row above 0 on it (or a DIMMER above 0 on its
parent), or an Intensity FX on it, and the target's setting decides: nothing for *Off*, a head kept
live, or a stack that is off under *Stack*; under *Late* only when the target is the effective next.
The walk is always the whole one, since a target's own *Early* reaches past the next GO on a *Late*
stack. A cue's content is what a GO
would cook (`buildCombinedCueLayerCook`: Looks, palettes, own rows, groups expanded), read by
`fx/MoveInDarkPlans.kt`, which loads only the live cue and the entries the walk can reach. What moves
is only what the target sets on the head, in the stack's families. Nothing that lights a head moves:
DIMMER, STROBE, UV, an LED ring or macro, a colour carrying UV, Colour on a head whose colour is its
intensity. Nor does ATMOSPHERE, a fog machine's output: moved with Beam, it would come out before its cue.

**Instant rows** (venue-rig-fixes plan D22–D23). A row is instant when nothing in the head travels to
make it, judged by its value and attribute (`MoveInDarkPlanner.isInstant`, over what
`HeadIntensity.classify` reads of the head: `wheels` and `travels`):

| Instant | Travels |
|---|---|
| A mixed colour (`AttributeValue.Colour`), WHITE, AMBER | A colour wheel or scroller declared as a COLOUR setting: its row is a slot level |
| A SETTING or OTHER that is not a wheel or media slot (no option declares a colour preview or a gobo, and no `media`) — a blinder's program | A SETTING or OTHER that is one, whatever its category |
| A SPEED on a head with nothing that travels — a blinder's program speed | A SPEED on a head that has — a mover's vector speed, a timing channel |
| | GOBO, GOBO_ROTATION, GOBO_ROTATION_MODE, PRISM, PRISM_ROTATION, FOCUS, ZOOM, IRIS, FROST, SHUTTER, SHUTTER_ROTATION, MOVEMENT_MACRO, and the position categories |

A head whose moving rows are **all** instant is set the moment it goes dark: its move has no delay and
no move time, so the static plan never reads it `TOO_QUICK`, and the service takes it straight to
`SET`. Lit straight through it is still `LIT_BEFORE`, and on a *Late* cue it is set at the dark too. A
head with any travelling row moves all its rows, instant ones included, with the stack's delay and
time, as one move.

**The service** (`fx/MoveInDarkService.kt`) is one per `Show`, started in `start` and stopped in
`close`. A 50 ms tick re-plans each stack marked since the last tick and watches each planned head:
dark since *t* it is `WAITING`; at *t* + delay `MOVING`, its rows joining the stack's contributor and
ramping over the move time; after it `SET`. `statusOf(stackId)` reports them. Plans are made outside
the service's lock and dropped when a GO lands while one is made, so nothing in the GO path waits on
one.

**Re-planning** (D9). Anything that may move "next" or what a cue sets marks every live stack: a GO
(GO TO and GO BACK go through the same `activate`), a standby armed or cleared
(`CueRunStateTracker.onNextMayHaveMoved`), a stack `PUT` (`onStackSettingsChanged`), and every
announcement the service hears as a `FixturesChangeListener` — `cueStackListChanged` (an entry placed,
moved or removed: `announceEntriesPlaced`, `announceEntryMoved`, `afterEntriesRemoved`),
`cueListChanged` (a cue `PUT`/`PATCH`, Record, Update), `cuesRecomposed` (a Look or palette
republish), a Look or palette list change and a repatch. It hooks the announcement, never the
route, so a new write that announces is covered. A plan applied over the heads keeps a head heading
for the same target as it was; a head moving or set that is given another target moves there over
the move time; one given none, or that the stack's live cue now lights, goes back to what the live
cues say over the move time; a head not yet held simply takes its new move.

**Lit early** (D8). A head that lights while moving or set reads `LIT_EARLY`: its rows go, ramping
back to the live cues' values over the move time, and once dark again it waits the delay and moves
again. One that lights while waiting goes back to idle.

**The contributor** of a stack's moves is one entry in `CueAssignmentLayer` (its places, below, are a second), keyed `-stackId`
(`MoveInDarkService.contributorId`): cue ids are row ids and never negative. It composes at the
stack's live priority + 500 — above the stack's live cue (`+1`), below its next entry (`+1 000`), a
higher stack, the programmer, park and FX (D6, D12: two stacks on one head, the higher stack's
contributor wins as LTP decides). Its priority follows the live entry's through a GO and through
`CueHolds.restampEntries` when the list's order changes (`onEntriesRestamped`). Its rows are its own:
the target's group origin (which specificity would drop beside the contributor's own direct rows, all one cue id) and its legacy row
flag are not copied. Provenance names its stack and no cue (`CueAssignmentLayer.cueIdOf`,
`cueStackIdFor`), and the readers of `activeCueIds` that look cues up by id find nothing for it.
**It is published head by head** (`CueAssignmentLayer.setContributorAssignments`, a `TransmitFade`
for every key the publish moves, released keys included): each head whose rows changed is published
on its own fade — a join, a retarget and a release over the head's move time, a hand-over's end, a
catch-up, a stop or a project switch at once. `publishCueLayerToControllers` writes only keys whose
composed value changed, so a head already moving keeps its ramp. Record and Update read the cues
alone (`cuesOnly`), since nothing about a move is recorded (D1).

**A dark head stays where it is** (after-panto plan D5). With nothing pointing it a head would go to
neutral, pan and tilt 128, when the GO that took it dark finished, and swing back when its move began. So on
a stack that uses Move in dark (it is on, or a cue of its list sets *Early* or *Late*) and moves Position, each
head the leaving cue points keeps that position as its **place**, from the GO, whether the cue faded or
snapped. A place follows the head's moves: a move starts from it, one that ends where the head already
stands writes nothing, and a head whose target goes away stays where it was moved. The places are a second
contributor per stack, keyed `placeContributorId`, and **a place composes only while nothing else points its
head** (`CueAssignmentLayer.standingPlaces`): any other row that sets the head's `position`, `pan` or `tilt`, in
whichever stack or press and however faded, takes the place out whole. So a place stands in for neutral and no
more: a cue that fades in lands the head at the start of its fade, while it is dark, one that fades out keeps
the head until its rows go, and then the head is back in its place. Of two stacks' places on one head the higher
stack's stands. The one exception is the stack's own GO onto a cue set *Off*, or that keeps the head live: the
place lies under that cue alone, which flies the head in from it over its fade, when it sets the same attributes
(a cue that sets `pan` alone after a `position` lands at once). A place goes:

- when the stack's GO brings on a cue that lights the head and sets it no position: to neutral, at once while
  the head is dark, over the stack's move time when something else is lighting it;
- when another stack's cue or a press does the same: to neutral over the stack's move time, as *Lit early* does;
- once the stack's own live cue lights and points the head and is fully in;
- when the stack stops (at once), or no longer uses Move in dark or moves Position (over the move time).

A head only the programmer's levels light stays put, so raising a dark head to look at it does not move it. An
Intensity FX that is fading out lights nothing here (`FxEngine.stayingFxCoverage`), so a head its cue lit by one
keeps its place. `position` shares its channels with `pan` and `tilt`: a publish that releases one of them writes
the head's others again after it (`CascadePublisher`). Colour and Beam are not
held: in the dark they fall to their base as they did. Record, Update and the cue previews leave a place out,
and provenance names its stack and no cue.

**At a GO** (D7): `CueStackManager.activate` calls `beforeGo` with the incoming hold's priority
before the cue arrives. It ends a hand-over an earlier GO left running, notes every head dark at that
moment (on the output, no Intensity FX on it), and restamps the contributor above the incoming cue —
and above the outgoing cue, which outranks it on a GO back — until the GO's fade is over, when it
settles to the live priority. Then `afterGo`, once the cue's rows are published: a head moving or set
for that entry holds its rows — which equal the cue's — until the crossfade ends, then lets go, so
nothing moves while it comes up. And every head dark as the GO began that the incoming cue lights,
but that is not already set for it, **catches up**: a head still waiting or moving for it (the GO came
too soon), one set for a later cue, one never planned (a GO TO, a standby armed late) takes the
incoming cue's own rows in its moving families into the contributor at once, a ramp in progress ended
(`CueAssignmentLayer.snapKeys`), held to the end of the fade. A head the incoming cue lights that sets
nothing to move, but held for another cue, is let go at once while it is still dark. This is the same
contributor and the same hand-over. The catch-up reads the **incoming** cue's setting, which
`activate` reads in its own transaction (`MoveInDarkService.Go`): a cue set *Off*, or on *Stack* in a
stack that is off, catches nothing up (P4), and a head the cue keeps live is skipped, so it flies in.

**Stop, switch, reload.** `deactivateStack` and the show's close let every move go at once. A
same-project reload carries only the places (`ShowCarry.darkPlaces`): `Show.resume` calls `MoveInDarkService.resume`
with the carried frame after the GOs and standbys, which plans each live stack and starts set every
head that frame shows dark whose planned rows it already shows on their channels, so nothing moves;
any other head starts idle and moves as usual. Every place whose head is still patched is carried, a head the
programmer lights included.

**What it reports.** `MoveInDarkService.state` is the `moveInDark.state` frame's source
(`docs/websocket-engineering.md` §"Move in dark"): every reported head with its state, target, label,
families, the target's pan and tilt, and the delay or move time left, republished on a change of
state at most every 100 ms. The key stack's `MOVE_IN_DARK` row (`ProvenanceService.keyStack`,
`holdingOf`) names the move on a key the contributor wins (`docs/lighting-composition-model.md`
§"Reading one attribute's stack"), and so does `provenanceState`'s entry for that key, as
`moveInDark` (`docs/websocket-engineering.md` §"Programmer — `ProgrammerSocket.kt`"), from the same `holdingOf`.

**The static plan** (`GET /cue-stacks/{id}/move-in-dark`, `routes/cueStackMoveInDark.kt`,
`MoveInDarkPlanner.staticPlan`) is what the stored list does with no other stack running, entry by
entry in play order, markers left out: `{entryId, cueId, mode, heads: [{target, fromEntryId, families}],
live: [{target, reason, families}]}`, and a summary `{heads, cues, live, off}` — the moves in the dark, the cues
they are for, the heads that move lit, the entries set *Off*. A head the target lights that would move
something is moved from the **first entry it is dark in** (walking back to the last entry that lights
it; the entry before the target under *Late*), or listed with a reason: `LIT_BEFORE` (the entry before
lights it and sets something else), `CUE_OFF`, `KEPT_LIVE`, `TOO_QUICK` (every GO from that first dark
entry to the target is a follow, and their delays — less the first entry's fade where it takes the
head out — add up to less than the delay plus the move time; exactly that is enough, and a manual GO
is never too quick). A head lit by the entry before at the same values is in neither list, nor is
anything of a cue on *Stack* in a stack that is off, or the first entry of a list that does not loop.
Stored data, so any project and both roles; the plan reads the running rig, so a project that is not
current answers every entry empty with `rigLoaded: false`. MCP's `get_current_state` `cue_stacks`
reports each stack's setting with this summary, and `cue_run` the heads the service is watching or
holding; `set_move_in_dark` writes a stack's or a cue's setting (`docs/mcp-engineering.md`).

**The per-row flag is gone** (D13): `cue_attribute_assignments.move_in_dark` snapped a flagged
position at GO when another cue's dimmer row stored 0, read the cue tier alone, and nothing could set
it. Database step 9 (`state/MoveInDarkRowFlagMigration.kt`) gave every cue with a flagged row the mode
*Early* and dropped the column; the importer does the same for an archive below v46. The catch-up
above does what the flag did, on the output rather than on stored rows, **for a stack GO only**: the
flag snapped in the resolver whatever fired the cue, and a loose hold (a busk cue pad, `apply_cue`, a
cue slot, MIDI `FireCue`) has no Move in dark, so a migrated cue fired loose over a dark cue now
crossfades its position lit, as any value does (Chris's call, 2026-10-31; `FU-MOVE-IN-DARK-LOOSE`).
A GO whose incoming cue moves nothing in the dark — *Off*, or on *Stack* in a stack that is off —
still lets go, at once and while it is dark, of a head held for another cue that it lights.

Sessions 4 and 5 of the plan: the screens.

## REST API

All endpoints under `/api/rest/projects/{projectId}/cue-stacks`.

| Method | Endpoint | Description |
|--------|----------|-------------|
| GET | `/` | List all stacks with ordered cues + active cue info |
| POST | `/` | Create stack |
| GET | `/{stackId}` | Get stack details |
| PUT | `/{stackId}` | Update stack settings |
| DELETE | `/{stackId}` | Delete stack, its entries and its set; its cues stay. `?deleteLooseCues=true` deletes those it left in no stack. Answers `{ looseCueIds, deletedCueIds }` |
| POST | `/{stackId}/reorder` | Reorder the list: body `{ entryIds: [3, 1, 5] }`, markers included; an entry left out keeps its relative order after the named ones |
| POST | `/{stackId}/add-cue` | Add a cue to this stack as a new entry — shared, never moved: body `{ cueId, sortOrder?, insertByNumber?, cueNumber?, placement? }` |
| PATCH | `/{stackId}/entries/{entryId}` | An entry's number and follow: `{ cueNumber?, placement?, autoAdvance?, autoAdvanceDelayMs? }`, the fields present only (§"Placement"). Answers the row |
| POST | `/{stackId}/renumber` | Number cue entries in stack order from a whole number: `{ entryIds, start, step? }` (§"Renumber"). Answers the stack |
| DELETE | `/{stackId}/entries/{entryId}` | Remove from stack: the entry and its anchor go, the cue stays. The live entry's removal moves nothing until the next GO (`cues-engineering.md` §"Cue Stack Membership") |
| POST | `/{stackId}/activate` | Activate stack: optional `{ entryId }`; absent starts at the armed standby, else the first cue entry. HTTP 400 for a marker or another stack's entry |
| POST | `/{stackId}/deactivate` | Stop the stack, fading over its release time; `{snap: true}` lets go at once |
| POST | `/{stackId}/advance` | Advance through cue entries only (markers skipped): body `{ direction: "FORWARD"\|"BACKWARD" }` |
| POST | `/{stackId}/go-to` | Go to a specific entry: body `{ entryId }` — HTTP 400 for a marker or another stack's entry |
| POST | `/{stackId}/standby` | Arm the next GO: body `{ entryId }`; `{ entryId: null }` disarms. HTTP 400 for a marker or another stack's entry |
| POST | `/{stackId}/markers` | Add a marker entry: body `{ label, sortOrder? }` (a position; appended if omitted). 201 with its row |
| PUT / DELETE | `/{stackId}/markers/{entryId}` | Rename (`{ label }`) or remove a marker; 404 for a cue's entry |
| GET | `/{stackId}/preview?entryId=` | Compose an entry's cue without firing it (absent → the effective next). See below |
| GET | `/{stackId}/timeline` | The stack's Timeline read: every entry with its cue's stored layers, ad-hoc FX, scenery and tracked scenery. See below |
| GET | `/{stackId}/timeline/cues?ids=&open=&scenery=` | Some of the stack's cues, as every read of the stack answers them now: what a window asks for once `records.changed` names them, and the `after` of a timeline edit (`routes/cueStackTimelineCues.kt`) |
| POST | `/{stackId}/timeline/edit` | One Timeline gesture: `{ ops, dryRun?, open? }`, a batch over the stack's stored cues in one transaction, nothing sent to the stage. See §"Timeline" |
| POST | `/{stackId}/sort-by-cue-number` | *Fix Order*: sort the numbered cues by number |

### `timeline`

`GET /{stackId}/timeline` (stack-timeline plan §3.5, `routes/cueStackTimeline.kt`) is what the
Show view's Timeline derives its grid from (P6): `{stackId, entries: [{entryId, kind: CUE | MARKER,
label?, cueId?, layers, fx, scenery, trackedScenery}]}`, one entry per row in `ENTRY_ORDER`. Under
`withProject` like the stack GET, so it reads any project's stack. Names, fade, follow, numbers and
live state are not repeated: the client has them from the stack list, `cueRunStateChanged` and
`cueHolds.state`, and the read rides those lists' invalidations rather than a frame of its own.

- **`layers`**, in layer order (`sortOrder`, then id): `{id, source: {kind, id, uuid, name,
  families}, targets, heads, sortOrder, rank, enabled, amount, blendMode, attributeMask, stomp, timed,
  delayMs, intervalMs, randomWindowMs, speedMasterUuid, rateSpeedMasterUuid, reference?}`. A value
  palette the cue holds as reference rows (palette-references plan D13) reads as one more entry per
  palette, `reference: true`, id `-paletteId`, ranked above the stored layers since a cue's rows beat
  them, its targets the rows' (none for a per-fixture palette, which fills its own-heads cell) and no
  settings of its own. `rank` is the layer's
  place among **every** stored layer of the cue, from 1 at the bottom, so a layer whose source is gone
  — left out of the list — still holds its place and the ranks above it do not shift. `families` is a
  Look's `derivedFamilyGroups` (its rows' attributes and its FX's families) or a palette's
  `familyOf`. `targets` are a palette layer's; a Look layer's are none, since a Look lands whole
  (absolute-looks plan D1). `heads` are the fixture keys the layer lands on, groups expanded
  (`TargetCoverage.expand`): a Look's own heads (`ownTargets`); a per-fixture palette's row heads,
  narrowed as `LayerPressRules.paletteHeads` narrows a press; a generic palette's targets. `timed` is
  a delay, interval or random window.
- **`fx`**: `{id, uuid, runUuid, fxType, attribute, targetType, targetKey, family, heads,
  settings}`, the target canonical (`canonicalTarget`). `family` is the group of the attribute it
  drives as Record reads it — the first head's attribute, else the library `family`'s. `settings` is
  what `comparableFxSettings` compares, built from the **row** rather than a live instance: the
  canonical type, the parameters over the library's defaults, an element mode as `ElementMode.stored`
  keeps it (over members, or `WHOLE` on a lone fixture), a
  filter or Timing only where not the default, and only the master the timing reads, master 1
  by its uuid. Two rows of one run with equal settings are one FX to a GO; unequal, an edit in
  place (◆, D8) — unless either has Runs set, which a GO never hands on.
- **`scenery`** `{elementUuid, state, transitionMs}` and **`trackedScenery`** `{elementUuid, state,
  fromCueId}` (null from the stack's set) — the latter from `trackedSceneryOfStack`, one read of the
  stack's scenery for every entry, at each **place** of a cue placed twice (`trackedSceneryAt` reads
  the same function for its one entry, resolving that place alone).

A cue placed twice carries the same children at both entries; each child is read once per cue. The
rig-derived fields — `heads`, a Look's row families, an FX's family by head — read the live
patch, so for a project that is not current the heads are the targets unexpanded and a Look's
families its FX's alone.

### `add-cue` with `insertByNumber`

`insertByNumber: true` is `placement: BY_NUMBER` (§"Placement"): the new entry goes at its
`cueNumber`'s place among the stack's numbered cues, markers included in the shift. 400 without a
`cueNumber`; with no numbered cue in the stack it goes at `sortOrder`, else at the end. An explicit
`cueNumber` another cue entry of the stack already holds explicitly is refused 409
`CUE_NUMBER_TAKEN` (as on the entry `PATCH` and `POST /cues`) rather than tripping the unique index;
an auto one is released and derived again. Without `cueNumber` the entry is auto-numbered where it
lands.

### `sort-by-cue-number`

Sorts the numbered cue entries by number among the places numbered cue entries already occupy
(`numericCueOrder`), so markers and unnumbered cues never move. Afterwards every auto number is
derived again from where the cues landed (§"Auto Numbering").

Response: `{ updatedCues: [...], pinnedCount, nullNumberCount }` — `pinnedCount` counts numbers that
are not numbers, left in place (none since step 11). No longer returns 400 when nothing was eligible; a stack that
needs no sorting simply comes back unchanged.

Both this and `reorder` also call `holds.restampEntries`, since a stack hold's priority is derived
from the entry's position — see [cues-engineering.md](cues-engineering.md) §Priority.

### DTOs

- `NewCueStack` — name, loop
- `CueStackDetails` — full stack with ordered cues, `activeEntryId` / `activeCueId`, `standbyEntryId` / `standbyCueId`, `nextEntryId` / `nextCueId` (what GO fires), canEdit, canDelete
- `CueStackCueEntry` — one **row** of the list: `entryId` (what reorder, standby and go-to name), `id` (the cue's; null on a marker), name (a marker's label), sortOrder (its position), layerCount, adHocFxCount, autoAdvance, autoAdvanceDelayMs, fadeDurationMs, transitionDurationMs and transitionSpans (absent but for a cue with lanes, §"Transition lanes"), fadeCurve, cueNumber, cueNumberAuto, notes, cueType, scenery (the cue's own scenery changes, always encoded — §"Scenery")
- `CueStackActivateResponse` — stackId, entryId, cueId, cueName, fxCount
- `CueStackDeactivateResponse` — stackId, removedCount
- `SortByNumberResponse` — updatedCues, pinnedCount, nullNumberCount

## Timeline

`POST /{stackId}/timeline/edit` `{ops, dryRun?, open?}` (stack-timeline plan §3.6, C3, P5;
`routes/cueStackTimelineEdit.kt`) is every write the Show view's Timeline makes: one gesture, one
request. Under `withCurrentProject` (409 off it), and 404 for another project's stack. The batch is
**one transaction, all or nothing**: its ops run in order, each over the state the one before it left
(a copy's source excepted, read as the batch found it), and every cue an op names must have an entry
in this stack. **Nothing is sent to the stage.** The answer's `after` is what the stack's three reads say of
the changed cues once the batch is saved, read side by side (`readStackCues`), and the window that sent it draws from
that rather than reading again. The frontend predicts the ops' effect to draw them at once
([ui-saving.md](../frontend/docs/ui-saving.md)); `stackTimeline/edits.fixture.json` holds the cases both
sides must answer alike, so a changed rule here needs a case there.

| Op | Does |
|---|---|
| `layerOn {cueId, source: {kind, id}, target?, settingsFrom?}` | The cue editor's press (`decideCueLayerPress`, shared with `POST /cues/{id}/layers/press`, not copied) of a palette on one target — or none, its own heads — or of a Look, whole: an op naming a target for a Look is refused, `LOOK_LAYER_TARGETED`. It takes `settingsFrom`'s settings (D6): a layer of the same record in any cue of the project (timeline-rig P5) — this stack's as the batch found it, so one an earlier op took off still lends them. Else a fresh press's. A new layer goes on top; the top layer of the record is widened where it carries the same settings, keeping its own identity. A cell already on is left alone |
| `layerOff {cueId, source, target?}` | The off press; a Look's takes every layer of it off. A cell already off is left alone. A **value** palette's `layerOn` / `layerOff` write and remove its reference rows instead (`pressValuePaletteInCue`, as the cue editor's press does), `settingsFrom` naming nothing for it |
| `layerPress {cueId, source, targets?, families?}` | The cue editor's band press itself, as `POST /cues/{id}/layers/press` makes it: a toggle onto `targets`, on or off as the cue stands, a palette's mask judged against `families` (`PALETTE_OUTSIDE_MASK`'s message); a value palette's writes and removes its reference rows (`pressValuePaletteInCue`). A Look's `targets` and `families` are not read. Each answers a `presses` entry `{op, action, omitted, notCovered}`: the arm it took, and what a value palette left out. The rig popover's bands send it |
| `layerSettings {cueId, layerId \| cell, fields?, settingsFrom?}` | The Looks tab's fields: `enabled`, `amount` (0–1), `blendMode`, `attributeMask` (a comma list, or null), `stomp`, `delayMs`, `intervalMs`, `randomWindowMs`, `speedMasterUuid`, `rateSpeedMasterUuid` (a project's master, or null). An unknown field is a problem. The layer is `layerId`, or the top layer filling `cell` (`{source, target?}`) as the batch has the cue then, so a paste can turn a cell on and set it in one batch; a value palette's cell has no layer and is refused. `settingsFrom`, a layer of any cue of the project, lends its amount, blend, mask, stomp and timing (*Paste settings*, timeline-rig plan §3.5), with `fields` over them |
| `replace {cueIds, from, to, keepSettings}` | In each cue holding `from` (a palette's layer naming its target, or none for its own heads; any layer of a Look, which names no target — one naming any is refused, `LOOK_LAYER_TARGETED`): where the cue lacks `to`, `from` comes off and `to` goes on with `from`'s settings **where `from` was** (`keepSettings`; a palette's mask is its family), else on top with a press's defaults; where the cue already has `to`, `from` comes off. Still the press, so a palette arriving takes its family's others off its heads |
| `fxOn {cueId, fromFxUuid \| effect, target?, newRun?}` | `effect` in place of `fromFxUuid` is a fresh effect, as the FX picker stores one (the rig popover's pick): on top of the cue's FX in no run, or over the row already in its column (same target, property and type), which keeps its place, uuid and run key. Otherwise copies an ad-hoc FX row of any cue of the project (timeline-rig P5) into the cue, on top of its FX, with a uuid of its own (D6). The copy takes the source's run key; a source in this stack with none is given a fresh one and the copy shares it, so the two are one run (D7); a keyless source outside the stack gives the copy a fresh key and is not written. `target` puts the copy on another fixture, group or selection and `newRun` keeps it on its own target, each on a fresh key — a paste into a cue that is not the source's neighbour — and a target where no head has the FX's attribute is refused. A source in this stack is copied as the batch found it, so one an earlier op wrote over or deleted still lends what was copied. Only the copy is checked and written, so a stale FX the cue already holds cannot refuse it. Onto a cue already filling the column — an FX of the same `CueFxKey` — the source's settings are written over that row, which keeps its place, uuid and run key |
| `fxOff {cueId, fxUuid}` | Deletes that FX row of the cue |
| `breakRun {cueId, fxUuid, entryId?}` | A fresh run key for the cell and the cells of its run below it: down the stack's cue entries from the place `entryId` names (else the cue's first), markers passed over, while the column's cell (the cue's first FX of that `CueFxKey`) still carries the old key. A cell in no run, or already first in its run, is left alone, so a break sent twice breaks once. Where the cue above is placed again below, its key stays |
| `joinRun {cueId, fxUuid, entryId?}` | The key of the cell directly above in the column — the cue entry above that place, markers passed over — for the cell and the rest of its run below; where that cell has no key it is given a fresh one, which is how an FX stored before run keys joins (C5). Refused when that cell is empty: a run joins neighbours only, so a key taken across a gap would join nothing |
| `scenerySet {cueId, elementUuid, state \| from, transitionMs?}` / `sceneryClear {cueId, elementUuid}` | One element's change, checked by `parseSceneryList` with the rest of the cue's list and written by `replaceCueScenery`; a clear hands the cue back to tracking. `from: {cueId, elementUuid}` copies a stored change of any cue of the project, its state and (unless the op gives one) its transition, refused onto an element of another kind |
| `stateCopy {from: {cueId, target}, to: {cueId, target}, families?}` | A rig cell's state pasted (timeline-rig plan §3.3, D11–D13): what `from` lands its fixture, head or group in made what `to` lands its target in, onto the same fixture type, with the fewest own rows. `from`'s cue may be any cue of the project (P5). See §"Copying a state" |
| `stateSet {cueId, target, attribute, value}` / `stateClear {cueId, target, families?}` | A rig cell edited (timeline-rig plan §3.4): one own row of a fixture or group written or replaced in place, a null `value` taking it away; refused where no head of the target has the attribute (`position` where none has a pan or a tilt), and checked as any cue row is by `writeCueChildren` (a `pal:` reference it cannot name is `PALETTE_REFERENCE_INVALID`'s message). The clear takes the target's own rows away for the families named (all by default), handing it back to its group and the cue's Looks: a fixture's are its own and its cells', a group's its own alone |
| `transitionSet {cueId, lanes, entryId?, fromEntryId?}` | Writes the fields each of `lanes` gives over the cue's stored lane of its kind and target (`editTransition`), checked as a cue write's `transition` is: `null` clears a field, one absent stays, a lane left with nothing set goes, and a new one goes last. A lane named twice is a problem |
| `transitionClear {cueId, kind?, target?, entryId?, fromEntryId?}` | Takes lanes away: with both, that lane; with `kind` alone, the kind's own and not its groups' and fixtures'; with `target` alone, every kind's for it; with neither, all of them |
| `transitionStretch {cueId, toMs, entryId?, fromEntryId?}` | Scales every lane's `startMs`, `timeMs` and `perHeadMs` and the cue's fade by one ratio, each to the nearest 10 ms, so that going to `entryId` (else the cue's first place) from `fromEntryId` (else the entry above) takes `toMs`. The length it scales from is that GO's, cooked as the transition read cooks it (`transitionLength`). One that takes `toMs` already is left alone, its times off the 10 ms step included. A transition that takes no time, and one a lane or the fade would outgrow, is a problem |
| `transitionShape {cueId, shape, entryId?, fromEntryId?}` | Puts a ready-made set of lanes in place of all the cue's (`TransitionShape`, `models/cueTiming.kt`): `LEAD_WITH_POSITION`, `OUT_THEN_IN`, `COLOUR_LAST` or `ROLL_ACROSS_HEADS`. Each lane's times are shares of the cue's fade. On a cue that snaps they are shares of 5 s and every lane gets a time, so what the shape names fades and the rest still snaps. The fade is left alone. A fade too long for the shape is a problem |
| `transitionCopy {fromCueId, cueIds}` | Gives each of `cueIds` the lanes, fade and curve of `fromCueId`. All may be any cue of the project, in another stack or none. A lane for a group a cue does not use is copied all the same. Several cues are one History entry |
| `restore {cueId, layers, adHocFx, scenery, attributeAssignments?, transition?, fadeDurationMs?, fadeCurve?}` | The cue, any of the project's as a `transitionCopy` may have changed it, put back exactly as an answer's `before` holds it — `writeCueChildren(restore = true)` pairs layers and FX by uuid rather than key, so a row an edit deleted comes back with its uuid, and an FX with its run key, as does one of the cue's own rows; scenery by `replaceCueScenery`'s uuids; absent rows, lanes, fade or curve are left as they are, and a `null` fade is a snap. Stored orders are kept where they order the rows on their own, else renumbered by place |

The answer is `{changed, released: [{cueId, source, targets}], before: [{cueId, layers, adHocFx,
scenery, attributeAssignments, transition, fadeDurationMs, fadeCurve}], edited, states}`: the cues whose layers, FX, scenery, own rows,
transition lanes, fade or curve changed (compared whole, uuids included), each press's knock-on — another record's layers it narrowed or dropped, named on the
pressed targets — each changed cue as the batch found it (what a `restore` puts back), and
the held cues whose `stageContent` changed, which are marked edited since GO (`CueHolds.markEdited`),
and each `stateCopy`'s outcome in op order.

**Each request is a show-history entry of its own** (timeline-rig plan D23): the route calls
`historyOwnEntry()`, so D8's 1.5 s merge folds it into no other entry and nothing later into it
(`HistoryEntry.alone`). Only requests that name one `X-Change-Gesture` share an entry, as the Transition tab's
arrow taps do (`docs/undo-engineering.md`, *One gesture saved as it goes*). The Timeline's *Undo* is the History's undo of that entry, which the client
finds by the answer's `X-History-Entry`, and ⌘Z is the History's; the client sends no `restore`. An
entry undo that moves a held cue's stage content marks it edited since GO, as any cue write does, and
never clears the mark: an edit made and undone while its cue is held leaves the cue edited until *Update
stage* or its next GO. `CueStackTimelineHistoryTest` holds both.
`cueListChanged` and `cueStackListChanged` fire once per batch, and `records.changed` names what it wrote. `dryRun` runs the batch and rolls it
back, marking and announcing nothing; it alone answers `transitions: [{cueId, entryId, fromEntryId, lengthMs}]`, how long
each GO the transition ops name would take. Every problem is named at once: 400 `TIMELINE_EDIT_INVALID`
`{error, code, problems: [{op, message}]}`, `op` the op's index — an unknown record or op, a cue
with no entry in the stack (`transitionCopy` and `restore` take any cue of the project), a refused press (a generic palette with no target), a bad field, an FX
row not in the cue, a scenery state its element refuses, a run key two of one cue's FX would share —
and the batch rolls back. A message gives no cue or layer id: the Timeline's toast puts it after the
cue's own name.

**A run key names one FX in a cue** (P3): after each op, every cue it wrote is checked, and an op
that would leave two of a cue's FX sharing a key is a problem, `restore` included. That is what lets
a GO hand a run's instance to exactly one row. **A run key is not stage content** (P4):
`stageContent` leaves it out, so `breakRun` and `joinRun` on a held cue change it (`changed`,
`before`) without marking it edited since GO — neither moves anything on stage now. `fxOn` and
`fxOff` on a held cue do mark it. A key two of a cue's FX already shared as the batch found it (an
older archive's; the importer does not check) is not refused: P3 refuses a write that *makes* one.

**A held cue's running FX take the keys written** once the batch commits (`restampRunKeys`): a GO
hands a run on by the instance's `runUuid` (§3.3 of the plan, `CueHolds.handsRunTo`), which is stamped
at spawn, so without this a run made, broken or joined on the live cue would play at its next GO as
it was drawn before. Each live ad-hoc instance of a changed held cue takes the key of the row its
`layerFxUuid` names; nothing on stage moves.

The press's palette snapshots are read inside the batch's transaction, so `loadPaletteSnapshot`
queries a palette's rows rather than ordering `template.rows`, which throws on a referrer collection
the transaction has already loaded.

The layer and FX ops name a cue, not an entry. `breakRun` and `joinRun` take an optional `entryId`,
since a cue placed twice has a cell at each place and the cells above and below them differ; the
Timeline always sends it. An entry that is not a place of the cue is a problem.

### The transition read

`GET …/cue-stacks/{sid}/transition?entryId=&fromEntryId=` (`routes/cueStackTransition.kt`) is what a GO to one entry does
and when, for the cue editor's Transition tab. With no `fromEntryId` it goes from the entry above, from the last where
the stack loops, and from nothing for a first cue; the choice is the caller's and is not stored. 404 for an unknown stack, or an
entry that is a marker or in another stack. It writes nothing, so it reads on any project and in either role, on the
screens' lane (`ScreenReadLane`).

Both cues are cooked alone on the running rig (`CookedCues`, the Timeline's rig read's cook) and timed by
`TransitionPlan.read`, the resolver and compiler a GO uses, and their effects are matched by the rule a GO hands them on by
(`CueHolds.fxChange`), so the tab and the stage agree on what the cues store. It leaves out what only the stage knows, and one thing the cues do store:

- What else is on: a held cue, a busked level, a fade the GO cuts short.
- What was done to an effect since its GO: one paused or bypassed, or that the programmer took over, does not run on, and an N-shot
  that has run out has nothing left to fade.
- An ad-hoc run whose settings change is read as running on, and changes at the GO. If the desk refuses that edit, one goes and one comes.
- A row's own fade. On a cue with no fade, and no lane that gives anything time, `lengthMs` is 0 and every change lands at the GO,
  though a row that has a fade of its own takes it on stage.

- **`lengthMs`, `fadeMs`, `curve`, `followMs`**: the whole length, the cue's own fade and curve, and the entry's follow, from the GO.
- **`kinds`**: all seven, each with its `times` and `own`, whether the cue has a lane for the whole kind. `times` carries a source
  per field (`startFrom`, `timeFrom`, `curveFrom`, `settingsFrom`, `perHeadFrom`, `orderFrom`, `pathFrom`): the lane's target, a null target for the kind's lane, and no
  source for the cue's own. `FX_IN` and `FX_OUT` have a row for each target whose lanes an effect goes by, with those effects by name in `fx`.
  In neither is an effect that both cues share and the GO hands on, which is in the top-level `runsOn`, or one that is fired on a delay or an
  interval, one the cue stomps as it comes, or one whose target the rig lacks. A cue gone to from itself moves none.
- **`rows`** of a kind: what changes, and every target with a lane of its own (`missing` where the rig has no such target). A group is
  one row while its heads agree on their times and on what they go from and to, as a person reads it, so a
  palette that puts each head in its own place is still one row. Where more than half agree the others are listed under it in `rows`;
  where they do not, it reads *Mixed* or a range with every head under it. The groups tried are those the lanes name, then those the
  cues' rows name, then any whole group that agrees. A cell is a row only where a lane times it apart from its fixture, and is under
  the fixture's row where that has a lane of its own. `heads` and `of` count fixtures. A group's `times` are those its heads take,
  which another group's lane can fill.
- **`steps`** of a row or a kind, where its `times.perHeadMs` is not 0: the place of each head it speaks for that moves, in the group's
  order, or a fixture's elements' where they differ, or for a kind in patch order. A head starts `step × perHeadMs` after `times.startMs`, which,
  like a change's `atMs`, is the first head's. The kind's are only the heads that take its start and time too.
- **`changes`** of a row, one per attribute: `from`, `to` (null where that cue does not set it) and `how`: `FADE` over the lane; `STEP`, `AT_GO` or
  `AT_END` at `atMs`; `IN_PLACE`, set in the dark already (after a chosen *from*, only what Move in dark would set after that cue).
  What Move in dark moves on a head that is dark in *from*, lit by this cue and not in place is `AT_GO`, since the desk's catch-up lands it as the GO
  comes (`MoveInDarkPlanner.catchUpRows`): after a chosen *from*, or a follow from the entry above too quick for the move.
  A head the cue keeps live, or a cue set *Off*, moves over its lane.
  A strobe is read off `StrobeStep`: a `STEP` at the lane's start or end where one side is lit, half way where both or neither
  are, whatever `settingsAt` says, and a `FADE` between two speeds of one band. A colour's `paths` are 17 samples each along its colour path, evenly over the fade's *progress*
  and not its time, so the reader applies the curve; at most four, for heads that go different ways.
- **`scenery`** moves on its own time, and **`dark`** is the heads that move in the dark after this GO for a later cue. `tooQuick`
  on a move says a follow fires that cue before its heads are there, so its GO lands them. It is worked out for the entry the
  move is for, from the static plan of the stack's list as stored, whatever this GO comes from.

Off the current project it answers `rigLoaded: false`: the stored lanes as rows with their times, nothing they move, and no `lengthMs` where the
cue has lanes.

### Rig columns

A stack's Timeline may carry **rig columns** (timeline-rig plan §3.1, §3.2, D4–D10;
`routes/cueStackTimelineRig.kt`): a fixture or group each, stored on the stack in the operator's order,
one cell per cue showing the state that cue lands the target in.

**The stored list** is `cue_stack_rig_columns` (`models/cueStackRigColumns.kt`): `uuid`, the stack,
exactly one of a patch or a group, `show_heads`, `sort_order`. It is portable, embedded in the stack's
record as `rigColumns` (`docs/sync-engineering.md` §"Version 59"), so History and an import keep each
column's uuid. `GET/PUT …/timeline/rig-columns` read and write the whole list, in order, on any project,
either role: a column the request names by an `id` it holds is kept, one with none is new and its id
minted and answered, one left out goes. Targets are a fixture's key or a group's name, resolved through
the project's `RigScope`. A target twice, an unknown kind, an id named twice or a target the rig lacks
refuses the write as a whole, 400 `TIMELINE_RIG_INVALID` `{error, code, problems}`, every problem at
once; nothing is written. A write that changed the list fires `cueStackListChanged`.

**A column is an enrichment, never a guard** (P7). A patch, group or stack delete sweeps its columns in
the same transaction (`deleteOwnPatch`, `deleteFixtureGroupRows`, `deleteCueStackRows`, the project delete
and the importer's two delete paths), as a busk rig tile is swept. A column naming a venue's patch or
group in a show is one of `VenueLinks`, so Update, Detach, Attach and Extract carry it: Update drops a
column whose target the new version removes, and Detach one on a record the show hides. `ShowHides`
skips these links, so a column never stops a hide: a column on a record the show has since hidden is
kept, answered `hidden: true`, draws no cells, and is kept by a write that names it by id, while a new
column on it is refused as a target the rig lacks.

**The read**, `GET …/timeline/rig`, answers each stored column's target, name, fixture type and heads —
a multi-head fixture's cells, a single-head fixture itself, a group's members in the show's order
(`RigScope.members`) — and per cue entry a cell per column the cue lands something on or an FX
reaches. Each cue is cooked alone (D6) by the GO's cook, `buildCombinedCueLayerCook` with no live
priority and no timed layers (`rigCueCook`), so no other cue, no programmer and no park enter it:
`CueStackTimelineRigRouteTest` holds its values, written to channels, to `previewLooseCue`'s for a cue
with nothing else on stage (P3). A cell carries, per family it sets (Intensity, Colour, Position, Beam),
a signature, whether every head lands the same, whether every value is the target's own, the source
most of it comes from (`OWN`; `GROUP`, another group's row; `MEMBER`, a member's own row on a group's
column; `LOOK` or `PALETTE`, a layer, named), the palette every value is a `pal:` reference to, the level
`0..255` (the lowest head's, and the highest where they differ: a head's own dimmer, else its parent's
or cells' highest, and on a dimmerless head its colour mix's highest emitter), each head's colour (a
mixed colour, or a wheel slot's preview and name) and a label (the slot, a position's palette or `set`,
the beam attributes by name). Beam also lists its `controls`, the channels `AttributeCategory.isControl`
or a timing role says are no part of a look: each by its name with its value in words — a percentage, a
range where the heads differ, a step's option or *Mixed* — fog first, so a column on a fog machine reads
*Fog 100%*, *Fog 0%* down the stack. The cell adds `own` (the cue holds a row for exactly this target, a fixture's
cells counted as the fixture), `dark` (a level is set and every head's is 0), every FX reaching a head,
marked exact-target or not with its settings as the FX column compares them (`comparableFxSettingsOf`),
a `signature` over all of it, and with `show_heads` a cell per head. Two cells are equal exactly when
their signatures are (D8), so one FX at two speeds, sizes or steps is a change; the browser compares
them and works out no state. Off the current project the read answers `rigLoaded: false`, each column
with its stored target alone, and no cells. The project is checked against the show the read cooks on,
taken once.

### Copying a state

`stateCopy` (timeline-rig plan §3.3, D11–D13; `routes/cueStackTimelineState.kt`, written by the batch)
makes the state one cue lands a target in another's. **The two must be the same fixture type**
(`copyMapOf`): a fixture onto a fixture of its type key, a head onto a head of its class, a group onto a
group whose members are the same types in the same order; anything else, a target the running rig
lacks, a source cue that has gone or is another project's, and a destination cue outside the stack are
`TIMELINE_EDIT_INVALID` problems naming both targets. The copy maps heads pairwise: the fixture and each
of its cells, or each member and its cells.

Both cues are cooked as the rig read cooks them (`rigCueCook`, a cue alone), in memory, so a paste
lands exactly what the cell drew. For the families named (all by default):

1. The destination's own rows for those families on the target and what it contains — a group's row,
   its members' and their cells' rows, or a fixture's and its cells' — are dropped, and the destination
   cooked without them.
2. Each head and attribute where that differs from the source gets an own row: the source's `pal:`
   reference where its value is one (on a group's row too), else the literal. A literal the destination
   already lands writes nothing, so two cues layering one Look paste to no rows. A group destination
   gets one row on the group where the members that have the attribute all want one value (for a
   reference, every member); cells always get a row each. The result is cooked again, and any head it
   does not land gets a row of its own, a literal on the second pass (a reference resolving to another
   property per head, a group row another group's beats).
3. A head **dark** in the source — a level of 0 as `HeadIntensity` reads a head (its dimmers, else its
   parent's, else a dimmerless head's colour mix), a level nothing sets counting as 0 in a cue composed
   alone — and lit in the destination is written dark: its dimmers at 0, else each lit emitter at
   black. Only under an Intensity mask or none. A cell lit only by its parent's dimmer is darkened by
   the parent's own pair, where the copy carries the parent; a head-only copy leaves it, since its
   parent's dimmer would darken its siblings.
4. The ad-hoc FX on **exactly** the target, in the mask, are made the source's: paired by `CueFxKey`
   after retargeting, one already equal with the same run key left, the rest updated in place, created
   or deleted. Onto the same target a copy takes the source's run key, a keyless source in this stack
   being keyed as `fxOn` keys it; a keyless source outside the stack gives a fresh key and is not
   written. Onto another target it takes a fresh key, since two FX of one cue may not share one,
   unless the destination already has it with the same settings, which keeps its own key.

A family the source sets nothing for that still lands from a Look, a palette layer or another group is
left and answered in `kept`; an FX reaching the source any other way (a group, a selection, a Look) and
not the destination is answered in `notCopied` (D12). A copy onto itself, same cue and target, writes
nothing. Each op answers `states: [{op, written, removed, kept, notCopied}]`, counting rows and FX.
`dryRun` is the drag's ghosts and the paste's check. `CueStackTimelineStateCopyTest` holds each row of
the design page's paste table; it also runs two copies in one batch, Q1 onto Q2 and Q2 onto Q3, and
Q3 gets Q2's rows as the batch found them, not the ones the first copy wrote.

### Copy and paste for the other kinds

A Look, palette, FX or scenery cell copies and pastes by reference (timeline-rig plan §3.5, D16, P4):
the client sends the ops above naming the source cue, and the desk resolves them when they land.
Into its own column a Look or palette cell is `layerOn` with `settingsFrom` its layer, or, where the cue
already has it, `layerSettings` by `cell` with `settingsFrom` (none for a value palette); into another
column of its kind, `layerSettings` by `cell` with `settingsFrom`, after a `layerOn` where the cell is
empty (a value palette's empty cell takes the `layerOn` alone). An FX cell is `fxOn`, joining its run only in a neighbouring cue of its own stack (`newRun`
otherwise), and onto the same FX and attribute on another target `fxOn` with `target`; onto a cue that
already fills the column, `fxOn` writes the source's settings over that row, which keeps its place,
uuid and run key. A scenery cell
is `scenerySet` with `from`. A `stateCopy`'s and a `scenerySet`'s source is read as the batch found
it, as `settingsFrom` and `fromFxUuid` are, so a block pasted over its own sources copies what was
copied. A cut is the same batch followed by the off of each source cell it pasted somewhere — `layerOff`,
`fxOff`, `sceneryClear` or `stateClear` — so one Undo takes the move back; since that writes the source
cue, a cut pastes only within its own stack; a source cell the paste also writes, an FX's included, is
left on. `CueStackTimelineStateEditTest` holds the desk's half.

The MCP `copy_to_project` copies a stack's rig columns with it, a patch by uuid on one venue else by
key, a group by uuid else by name, and reports a column whose target the other rig lacks. An import keeps
the first column on a target or with a uuid and drops a repeat with a warning, since a write refuses
both. The browser sends no rig write until the stored list is in, and lands each write in its cache at
once, so a second gesture builds on the first.

## Preview compose

`GET /{stackId}/preview?entryId=` answers "what would this cue look like?" — the channel values a cue
*would* produce, with nothing published. It backs the Next GO stage view (lighting-react
`docs/stage-vis-engineering.md` §"The fourth source: Next GO"): composing a cue in the browser
would otherwise mean reimplementing specificity, HTP/LTP, palette resolution and move-in-dark
arming client-side.

`routes/cuePreview.kt`, and it is reuse end to end:

1. **Retained rows** — `rowsStaying(show, holds.cuesHeldOnlyBy(stackId) + cueId)`: every held cue
   but the ones only this stack holds, because a GO releases this
   stack's hold and nothing else. A cue another stack or a loose press also holds stays on stage
   through the GO (D3), so it is retained — and so is a cue held loose with no stack at all. A cue
   nothing holds is only fading out, so it is left out. The
   previewed cue's own published rows go too: its incoming rows stand in for them. The rows carry
   their *stored* weight (always 1.0 — live crossfade progress lives in `CueFades`), so a cue
   caught mid-crossfade is previewed settled, which is what a preview wants. The incoming cue
   composes at the priority the GO would give it — this entry's, or the cue's live priority when
   another hold already ranks it higher.
2. **Incoming rows** — `buildCombinedCueLayerRows`, the same builder `republishCueLayer` uses,
   which is what makes the preview and the GO agree by construction rather than by inspection.
3. **Compose** — a *fresh* `CueAssignmentResolver`. `resolve` is a pure function of its rows, so
   this cannot disturb `layerResolver`'s live state (`CuePreviewRouteTest` asserts that).
4. **To channels** — `AttributeChannelWriter.resolve` per composed attribute, subnet 0 only,
   keyed so two attributes backing one channel resolve last-write-wins as a transaction would.

Three deliberate limits, all worth knowing before building UI on it:

- **Tier 4 only.** FX in the cue band have no static value to report, and timed preset
  applications don't contribute (matching a GO's first publish). A cue whose look is carried by an FX
  previews as whatever its assignments say — possibly nothing.
- **Assertions only.** Channels no cue asserts are *absent* rather than reported as 0; the caller
  falls back to the live output the way the "Output + Programmer" vis source already overlays.
  Reporting 0 would black out every unaddressed fixture in the preview.
- **No programmer, no park.** A preview of playback, not of the stage.

**Scenery is the exception to all three** (stage-view plan session 8): the response's `scenery` is
the whole stage's scenery as it would resolve with this cue live — its stack's set and its cues
tracked down to it, beside every other live stack and every live Look, programmer included (its
Looks and its own scenery, unless it is blind) — each
element with `from` (where it is drawn now) and the `durationMs` the GO would move it over. Unlike
`channels` it is whole: an element absent shows its base. It comes from the same resolver the GO
runs (`SceneryService.preview`), so a preview and the GO that follows cannot disagree.

**A cue with no entry has its own preview**, `GET /cues/{id}/preview` (`previewLooseCue`, beside
`previewCueLook` in `routes/cuePreview.kt`, show-cue-editing plan §3.7). The Stage view's *Cue in
edit* draws a loose cue, or a cue opened from none of its places, through it. It composes the cue as
stored, as a loose press would land it on its first hold: at `CueHolds.nextLoosePriority()`, above
every stack and every earlier press, and over every held cue but its own rows, since a press
releases nothing. `SceneryService.previewLoose` adds the cue as its own one-cue track. Both routes
share one composition (`composePreview`), so neither can drift from the other or from the GO or first
press that brings the cue on (`CuePreviewRouteTest`). A press of a cue already held only restamps it
and keeps its published rows (§"Edited since GO and Update stage"), while the preview draws the stored
edit, which is what *Cue in edit* wants. 404 for a cue the project lacks.

### Transition frames

`GET …/cue-stacks/{sid}/transition/frames?entryId=&fromEntryId=` (`routes/cueTransitionFrames.kt`) is the preview at up to 121
moments of the GO the transition read describes, for the Transition tab to draw on the Stage view with no request a frame. It
composes the rows the GO would publish through the crossfade's own `CueFades` and `TransitionPlan`, so a frame is what the stage
shows at that instant (`CueTransitionFramesRouteTest` holds one against the other).

`{lengthMs, frameCount, still, moving, levels, scenery}`: the frames are evenly spaced, the first at the GO and the last with
the cue it leaves gone, never closer than 16 ms; a snap has one. `still` is the channels that hold one level throughout, `moving`
the rest, and `levels` base64 of `frameCount × moving` bytes, frame after frame. `scenery` is the preview's, each move `from` the cue it
goes from and over its own `durationMs`, which may outlast the frames.

- **It starts from the cue it goes from, settled**, whatever the stack is on: from another cue than the one live, that is not
  what a GO now would do.
- **An attribute only the cue it leaves sets falls to its rest in the last frame**, where the preview would leave it out.
- **It lasts as long as the GO would beside what else is on stage**, which can be longer or shorter than the transition read's
  `lengthMs`: a colour both the cue and another stack set crosses, where from nothing it lands at once.
- **A cue something else holds** is up throughout, one on its way out is not drawn, and a head Move in dark has in place is there from the first frame.
- No FX is drawn, in or out, as in the preview. A strobe level an FX lends a lane is counted, as on a GO.

### Play on the rig

`POST …/cue-stacks/{sid}/transition/play` `{entryId, fromEntryId?, confirm?}` tries a transition out on stage, outside the show
(`CueStackManager.playTransition`, `routes/cueTransitionPlay.kt`): a snap GO to the entry it goes from, half a second there, then a GO to
the entry on its lanes. A stack's first cue goes from the stack stopped. Both GOs run the cues' scripts and set their tempo, as any
GO does, and neither fires an event or arms a follow, nor does a reload arm one for the entry it left live
(`ShowCarry.followsWithheld`); the stack's next GO does. The snap puts scenery in place at once too. The show's playhead does not move, and no run hears of it.

- **Refused** with 409 `RUN_UNDER_WAY` while the project's show is started, looked at again before the second GO, and with 409
  `WOULD_TAKE_OFF`, naming the cue, while the stack is live on neither of the two, until `confirm`.
- **One a stack.** Another press starts it again from the snap. Any GO, GO BACK, stop, release or removal of the stack ends it, and so
  does the show closing: each play is a token, and its second GO runs only while its own is still the stack's.
- An operator's, as a GO is, and as a GO is it has no remote switch: it fires nothing.

## Scenery

A cue, a stack and a Look can each carry **scenery changes** — an element of the scene document and
the states it takes (`visible`, a drawn drape's `open`, a flown piece's `trimM`) — in
`cue_scenery`, `cue_stack_scenery` and `look_scenery` (`models/scenery.kt`; stage-view plan session 8,
D11–D13). Scenery sits **beside** the composition model, not in it: nothing here is a DMX channel,
Record captures only what the programmer **holds** (the scenery-programmer plan's D7, its session 3;
below), and a palette never carries it. Above the three owners sits the **programmer's own scenery** — what the operator's
hands hold now (scenery-programmer plan D1). See `docs/lighting-composition-model.md`
§"Scenery — beside the tiers".

**Scenery tracks; lighting does not.** A cue is a complete lighting state, but a tab closed at Q14
stays closed at Q15. `show/SceneryResolver.kt` resolves each element, per state, highest last:

1. the element's base (its own `params.states`);
2. each live stack's **set**, then its **cues from the top of the list down to the live cue**
   (cue entries only), the last change winning — computed from the list, not from history, so
   GO TO Q20 lands the set as if the list had been run. With two stacks live they fold in GO order,
   so the most recently GO'd wins — not the lighting resolver's database-id order;
3. the Looks the live cues **layer** (enabled, `amount > 0`, not timed), in layer order, each leaving
   alone the states its own live cue's changes still hold after 2 — a cue's own row beats the Looks
   it layers, as its local rows beat its layers on DMX; a row it only tracks, and a row another
   stack's Look sets over, do not;
4. the Looks **live in the programmer** — pressed, or on a busk pad — in layer order;
5. the **programmer's own scenery** (`state/ProgrammerScenery.kt`, scenery-programmer plan D1, D2):
   a sparse overlay, element → the states held and the fade they were moved on, one per desk,
   runtime only. Written by `programmer.setScenery` / `programmer.clearScenery` on the programmer's
   socket and by the AI's `move_scenery`; each write is checked against the element's kind with
   `parseSceneryState` (`open` only on a DRAW drape, `trimM` only on a flown piece) and merged over
   what the element already holds. Clear (`clearProgrammerCompletely`) lets it all go on the Clear's
   fade, and State's project collector drops it on a switch.

A state the element's kind no longer takes (a drape switched from DRAW) is ignored.

**Blind** takes the two programmer ranks off stage: the live resolve leaves them out, and a second resolve that
includes them is published as `staged` — only the elements whose state differs from live, and only
while there is one (D12). Each staged entry moves from where live (or an earlier staged move) has the
piece, on the clock leaving Blind will give it, so the Stage view's Output + Programmer and
Programmer sources can draw the move the operator is rehearsing. Leaving Blind lands it.

**Each entry names what holds it** (`source`, D4): the source of its highest-ranked state —
`base`, `set` (with the stack and its name), `cue` (stack, cue, label), `cueLook` (stack, Look and its
name), `programmerLook` (Look and name) or `programmer` (`SceneryResolver.holderOf`).

**The hook.** `state/SceneryService.kt` holds the result as a `StateFlow`, `scenery.state` on the
socket. It recomputes on every activation (`onEntryLive(stackId, entryId, cueId)`) and
every stop (`onStackStopped`, from `afterStop`), so every GO path reports — REST, MIDI, auto-advance — and on
every loose hold (`onLooseHeld` / `onLooseReleased`): a busk pad, a cue slot, `/cues/{id}/apply`
and the AI's `apply_cue`. A loose cue is a **track of its own** beside the stacks' (keyed `-cueId`
so it never meets a stack id), its scenery the cue's own changes over its tracked state, ranked by
press order like any other track; letting it go lets its pieces go. It also follows the
programmer's layer stack (`layersFlow`), the programmer's scenery (`ProgrammerScenery.flow`), blind,
and every cue, stack, Look and element list change, so an edit anywhere moves the stage. The elements
resolved are those a stored change names, those the programmer holds, and those the last frame
carried — so a piece only the programmer held flies home before it leaves the frame, which it does
once landed on its base.

A hook only queues: the recompute runs on the service's one worker thread, never inside the
caller's transaction (a stack delete calls `deactivateStack` inside its own, and the pool is one
SQLite connection), and reads holding no lock. Two rules ride on that queue. **A recompute not yet
started answers every later one**, so a fader riding a layer's amount queues one read, not one per
move. And **a GO's moves start on the first recompute that reads it**, whatever queued that run: the
hook records the GO beside the live table, and the run takes both at once. So an edit's recompute
still queued when a GO lands moves the GO's changes on their clocks, two stacks going in one burst
each move on their own cue's, and a second GO on a stack before the first's was read leaves the
first cue's changes to land. The live table is the service's own, written by the hooks — not the
manager's, which changes a stack's entry before activation reaches `onEntryLive`. A stack's track
is tracked down to its live **entry**, so a stack naming one cue twice resolves the state at the
entry it is on.

**Clocks** (`SceneryService.durationFor`, scenery-programmer plan D6). Per state that moved, the
longest wins, each on the first clock that applies:

1. a change of **the cue just GO'd** keeps its own `transition` (a cue's only; null follows the cue's
   fade);
2. a **programmer move** takes the operator's fade when it is above 0;
3. a piece the programmer **let go on a fade** (Clear's, or a release that carried one) flies home on
   it;
4. **everything else** — a programmer move with no fade, a Look pressed, a set edit, a stack stopping,
   GO TO landing a change an earlier cue made — runs at the element's own `travelS`, the seconds for
   its whole travel (`docs/fixtures-engineering.md` §"The scene document"), scaled by the share of
   it moved: `|Δopen|` for a drawn drape, `|ΔtrimM| / |out − in|` for a flown piece (in its Z, out
   its base trim; a full travel when they are equal). `visible` never travels, and a piece with no
   `travelS` snaps, as every such move did before.

A move's `from` is where the piece is drawn at that moment, so a retarget mid-move starts there.

**REST.** Whole-list `PUT` on `cues/{id}/scenery`, `cue-stacks/{id}/scenery` and
`looks/{id}/scenery` (`routes/projectScenery.kt`), body `{scenery: [{elementUuid, state,
transitionMs?}]}`, every problem at once (a state its element's kind cannot take, an element named
twice, a `transitionMs` off a cue, or a separator). The owners' read DTOs carry the lists:
`CueDetails.scenery` (plus `trackedScenery`, what the cue shows without moving it and where from),
`CueStackDetails.scenery`, `LookDetails.scenery` — the stack list carries every cue's **own**
changes too, `CueStackDetails.cues[].scenery` (scenery-programmer plan D13, D14: the cue table's
Scenery column and the Prompt Book read every cue at once; `@EncodeDefault(ALWAYS)`, one batched query
per stack, `cueSceneryByCue`), so every cue scenery write — the `PUT`, the AI's `set_scenery` on a
cue, a Record or an Update that wrote scenery — fires `cueStackListChanged` beside `cueListChanged`, and an
element delete that swept scenery (REST or `set_scene`'s `removeElements`) announces the cue, stack
and Look lists (`sceneryOwnersChanged`) —
and the Look list's and busk pads' `LookDto`
carries a summary, `scenery: [{elementUuid, elementName, state}]` (`@EncodeDefault(ALWAYS)`, one
batched query per list, `lookScenerySummariesFor`), for the Looks sheet's Scenery column. Deleting an element sweeps its changes; deleting a
cue, stack or Look sweeps its own; a cue or Look copy carries them — one into another project those whose element
resolves there (`docs/cues-engineering.md` §"Copying").

**Record, Include and Update** (scenery-programmer plan session 3, D7, D8;
`routes/programmerSceneryRecord.kt`). Record (`POST /programmer/record`, `record-look`, the AI's
`record_cue` and `record_look`) writes the programmer's held scenery into the owner's rows unless its request says
`scenery: false`; no mask, source or fixture scope narrows it.

- **Into a cue**, a held piece the cue has no row for is written only where it differs from what the
  cue shows without it — `sceneryBeneathCue`: the base, the stack's set, then every earlier cue entry
  of the list, the resolver's own fold with the cue's own rows left out. Equal, it is counted as
  `sceneryAlreadyTracked` and not written. A row the cue already has is replaced, whatever it says —
  its clock kept unless the held piece carries one from Include — and a row already saying exactly
  that is left alone and not counted. MERGE and UPDATE_EXISTING are that; REMOVE deletes the cue's
  rows for the held pieces. A marker is no cue and is refused by Record outright. A new cue is read at its own place in
  the list, after it is created.
- **Into a Look**, every held state is written, merged per element over the Look's rows; REMOVE
  deletes them. A Look recorded with only scenery held is a scenery Look.
- **Include** (`programmer/include`, `include_into_programmer`) holds the source's own rows in the
  overlay (`ProgrammerScenery.include`), each replacing what it held on that element — never merged,
  never the tracked state, never masked — on the Include's fade, a cue row's `transitionMs` kept on
  the held entry (a later move keeps it). A cue with only scenery sets the include target.
- **Update** writes the held scenery back in Mode A only — into the cue by the MERGE rule above, into
  a Look as its scenery. Mode B writes none.
- **The baseline.** Include sets one (the source's rows) when it moves the include target — an Include that stages nothing leaves both where they were — a Record that retargets the include target
  (into a cue or a Look) resets it to what the source now says (all held, or none when the Record left scenery out or removed
  it), and a Mode A Update to everything held. `programmer.sceneryState` carries
  `changedSinceInclude` — the held pieces that differ from it — which the source strip adds to its
  value dirty count, because the include target and the overlay are two flows and a client cannot
  order them. A project switch drops it.

**Read by element, the other way round** (scenery-programmer plan D11, session 4): `GET
…/stage-elements/{id}/scenery` answers every owner that moves one element — its cues in show order
with their clocks, the stacks whose set holds it, the Looks that show it — each owner's own row and
never what a cue only tracks (`elementSceneryOf`, `routes/projectScenery.kt`). It is the Stage
view's *Moves with*: the popover a click on a piece opens, and the element form, whose entries open
each owner's editor. The popover itself writes the programmer's overlay (the top rank), as the programmer's
Scenery table does; in Blind the Stage view's programmer sources draw `staged` (D12).

## Events

A cue's **events** fire one-shot triggers — a confetti cannon's tubes — at their offsets after GO
into the cue, only while the desk is armed (stage-view plan session 9; `cues-engineering.md`
§"Cue events" is the contract). Two facts are the stack manager's:

- **The hook is the hold registry's.** Activation builds the cue with `buildCueGoData` (the one
  builder that carries events, so no republish or preview can fire one) inside its own read, and
  `CueHolds.acquire` calls `state.effectsService.onCueGo(cueId, label, events)` on the cue's
  **first** hold only (D15) — so every path that brings a cue on fires them once: a GO from REST,
  MIDI or auto-advance, and a loose press (a busk pad, a cue slot, `/cues/{id}/apply`, the AI's
  `apply_cue`). A GO onto a cue another stack or a press already holds fires none, and neither does
  a reload re-taking its holds. `advanceStack` passes `fireEvents = false` for BACKWARD: stepping
  back into a cue fires nothing. **The hook only schedules** — it judges the arm and blind
  at that instant and launches one coroutine per event on the effects service's scope; nothing
  blocks the GO and nothing runs inside a caller's transaction (the pool is one SQLite connection).
  A fire touches memory and the trigger output, and the fired time is written by the service's own
  worker thread, scenery's arrangement.
- **A stack stop drops the arm.** Every stop (`stopStack` and `deactivateStack`, through `afterStop`) calls `effectsService.onStackStopped`, which
  disarms the desk — any stack stopping is a stop, and the pending events of an armed GO find the
  arm gone when their offset comes and are announced as skipped.

## WebSocket

### Messages

```json
{"type": "cueStackListChanged"}
```

Broadcast on stack CRUD operations, for the desk's own listeners. The frontend's caches follow
`records.changed` ([websocket-engineering.md](websocket-engineering.md) §"Changed records").

```json
{"type": "cueRunStateChanged", "projectId": 1, "stackId": 4, "activeCueId": 12,
 "nextCueId": 13, "activeEntryId": 31, "nextEntryId": 32, "standbyEntryId": null,
 "nextIsArmed": false, "transition": true, "fadeDurationMs": 2000, "transitionDurationMs": 6000,
 "fadeElapsedMs": 0, "autoAdvance": false, "autoAdvanceDelayMs": null}
```

A stack's run state: what is live, what the next GO fires, and how far through a fade the desk
is. **One frame per change, not a per-tick stream** — the client animates the fade locally
from `fadeElapsedMs` + `transitionDurationMs`, the way the session that pressed GO always did.
`fadeDurationMs` is the cue's own fade, which its lanes may outlast or finish inside. The
crossfade itself still ticks at 60 fps inside `FxEngine`; that never goes on the wire.

The entry ids are the run state's identity (cue model plan P2): a stack that names one cue twice
is on one of its two entries, and only `activeEntryId` says which. The cue ids beside them are what
the entry names, kept for every reader that only asks which cue.

Fired from `CueStackManager`, not from the routes, so *every* path reports: REST, the MIDI
surface's GO binding, a cue-edit live apply, and the auto-advance timer (which previously moved
the rig with no client ever being told). The stack-list writes are the exception, because they can
change an active stack's next entry without a transition: every handler that places, reorders or
sorts a cue entry ends in `announceEntriesPlaced` (`routes/projectCueStacks.kt`), a move in
`announceEntryMoved` and a removal in `afterEntriesRemoved`, and each publishes the stack's run
state when it is active, as the stack's PUT does, since its loop decides what follows the last
entry. A marker is never a stack's next, so adding or removing one publishes nothing. `setupBroadcastSubscriptions` also sends one frame per
stack in `stacksWithRunState()` on connect, so a session that opens mid-fade animates the
remainder instead of nothing. The snapshot is read *after* the listener is registered, so a GO
landing in between is never missed — but that GO can then reach the socket twice, and every frame
is its own launch, so the two can arrive in either order. Each frame therefore carries a
server-side `CueRunState.seq` (one process-wide counter, taken *before* the state is read, so a
frame stamped `n` is no older than any publish stamped `n` or below), and a per-socket
`CueRunStateGate` sends only frames newer than the last it sent for that stack. A snapshot that
ties a change already sent is dropped; a change that ties a snapshot still goes, because only it
carries `transition`. `seq` is not on the wire.

`fadeElapsedMs` is an elapsed duration, deliberately not a start timestamp: a tablet with a
skewed clock would otherwise animate a fade that is already over. Null means no fade is running
— which is also how a client tells a standby-only change (leave the animation alone) from a cue
transition.

`autoAdvance` reports whether the stack **will** roll forward — a live `autoAdvanceJob`, not
merely a cue configured for one. `pauseAutoAdvance` / `resumeAutoAdvance` publish a frame for
exactly this reason: a cue-edit Live session cancels the timer on a cue still flagged
`autoAdvance`, and since the client draws the countdown but no longer *drives* it (see below), a
config-shaped answer leaves every session with a bar completing into nothing.

```json
{"type": "cueHolds.state", "projectId": 1, "cues": [
  {"cueId": 12, "priority": 1003, "holds": [{"kind": "STACK", "stackId": 4, "entryId": 31}]},
  {"cueId": 20, "priority": 2000000007, "holds": [
    {"kind": "STACK", "stackId": 5, "entryId": 40}, {"kind": "LOOSE", "seq": 7}]}]}
```

What holds every live cue (§"Holds"): a `StateFlow` (`State.cueHoldsFrame`), so the subscription is
the connect snapshot and every change is the whole frame. Outbound only. It is what the busk pad's
and the cue slot's ring read (D11: solid while a `LOOSE` hold is among them, outline while only
stacks hold it) and what "is this cue on stage" means everywhere (`useCueRings`, which replaced `useActiveCueIds`).

### The client no longer drives auto-advance

lighting-react used to run its own auto-advance timer and call the server when it finished. With
the transition broadcast in place that would step the stack once per open session, so
`scheduleAutoAdvance` here is the only timer and the client's countdown is a display of it. Any
change to who owns that timer has to move both halves together.

### FxState Integration

The `fxState` WebSocket message includes `cueStackId` on each FX in `activeFx`:

```json
{
  "type": "fxState",
  "activeFx": [
    { "id": 1, "fxType": "Wave", "targetKey": "front-wash", "cueId": 10, "cueStackId": 1, ... }
  ]
}
```

## Frontend Integration

### API Layer
- `src/api/cueStacksApi.ts` — Type definitions for CueStack, CueStackInput, CueStackCueEntry, etc. A `CueStackCueEntry` is a union keyed by `cueType`: a `CueStackCueRow` (`id` the cue's) or a `CueStackMarkerRow` (`id: null`), both carrying `entryId`; rows are keyed, sorted, reordered, armed and gone to by `entryId`, and `isCueRow` / `cueRowById` narrow to cue rows
- `src/api/cueStacksWsApi.ts` — WebSocket subscriptions for `showChanged` and `cueRunStateChanged`
- `src/api/lightingApi.ts` — Registers `cueStacks` WS API
- `src/api/fxApi.ts` — `ActiveFxState` includes `cueStackId`
- `src/api/cuesApi.ts` — `Cue` interface includes `cueStackId`, `cueStackName`, `entryId`, `sortOrder` (the context entry's), `entries` (every place) and, on the project list only, `usedBy`

### State Management
- `src/store/cueStacks.ts` — RTK Query endpoints with `CueStackList` tag, the control mutations and the Prompt Book's reorder
- `src/store/showEdits.ts` — the one `showEdit` mutation behind every edit of a stack, its entries and its markers, sent through `sendShowEdit` (`frontend/docs/ui-saving.md`)
- `src/store/cues.ts` — `useActiveCueStackIds()` hook derives active stack IDs from FxState
- `src/store/restApi.ts` — `CueStackList` added to tag types

## MCP tools

Nine tools (`ai/AiTools.kt`, offered over MCP — `docs/mcp-engineering.md`). Each names a cue by id
and a **place** by entry (cue model plan §3.10): `entryId`, or the stack's `number` — the one the
Show view shows, unique in its stack — resolved by `ai/CueEntryRefs.kt`. A cue id alone never names
a place, since a cue may be in a stack twice (D7); `activate_cue_stack` and `set_standby` refuse one
by name.
- `create_cue_stack` — Create with name, loop
- `activate_cue_stack` — Activate, or GO to one entry (`entryId` or `number`). With no entry named
  it routes to `activateAtFirstCue`, so it honours an armed standby exactly as the REST route and
  the surface do
- `deactivate_cue_stack` — Stop, fading over the stack's release time (`stopStack`)
- `go_cue_stack` — GO: fire whatever is on deck, starting the stack if it is stopped. It calls
  `CueStackManager.go`, which is also what `SurfaceActions.cueStackGo` calls — the active-or-not
  branch is GO's whole meaning, so the model, the tablet and the physical GO button press one
  button rather than three implementations of it. A named entry (`entryId` or `number`) fires that
  entry instead. On a running-order stack that is neither live nor the playhead's, while the show
  runs, or with `mode: STANDBY` on any running-order stack, it is the show's go-to
  (`performShowGoTo`): the playhead moves there, `FIRE` (the default) fires and `STANDBY` arms the
  named entry, and the stack the playhead left stays on stage until the next GO. `STANDBY` on a busk
  stack is refused, pointing at `set_standby`
- `advance_cue_stack` — Advance forward/backward; the model is pointed at `go_cue_stack` for FORWARD
  and this for BACKWARD
- `set_standby` — Arm an entry (or, naming none, disarm) as what the next GO fires, without moving a
  light; answers `standbyEntryId`, the effective `nextEntryId` and the live `activeEntryId`
- `add_cue_to_stack` — `{stackId, cueId, number?, after?}`: a new entry, sharing the cue with any
  stack it is already in, after the entry `after` names (`{entryId}` — a marker's too — or
  `{number}`), else at the end; answers the entry. `sortOrder` is refused by name
- `remove_cue_from_stack` — `{stackId, entryId | number}`: the REST entry delete (`removeEntries`,
  `announceEntriesRemoved`), never the cue, which is loose once its last entry goes
  (`cueLeftLoose`); a live entry leaves the stage alone until the next GO (D16)
- `move_cue_to_stack` — `{stackId, entryId | number, toStackId}`: *Move to stack…*
  (`moveEntryChecked`, `announceEntryMoved`, shared with the REST move), the entry whole — explicit
  number, follow and prompt-book anchor — to the end of the other stack; answers the moved entry

`create_cue` takes `stackId` with `number` and `after` to place the new cue as `add_cue_to_stack`
does, and the setup tool `build_cue_stack` (`ai/SetupTools.kt`) a row naming `cueId` to share one;
a row that does may carry only the entry's own `number`, `followSeconds` and `at` (an empty list, blank
text or `false` beside them is ignored). `create_cue`, `add_cue_to_stack`, `remove_cue_from_stack` and
`move_cue_to_stack` end in the REST route's announcement (`announceEntriesPlaced`,
`announceEntriesRemoved`, `announceEntryMoved`), and `build_cue_stack` and `copy_cues` into a stack
end in `announceEntriesPlaced` when they write the current project, so a busk pad's numbers and a
live stack's next follow.

The `get_current_state` tool includes `cue_stacks` in its default include set, returning stack names, cue counts, and the live cue and entry, `cue_run` alongside it for the run state of every stack that has one — `activeEntryId`, the armed-or-positional `nextEntryId` / `nextCueId`, `standbyEntryId`, `nextIsArmed`, and the live fade (`fadeElapsedMs` of `transitionDurationMs`, beside the cue's own `fadeDurationMs`) — and `cue_holds`, what holds each live cue (a stack's entry or a loose hold), from `cueHolds.state`'s frame. `cue_stacks` cannot answer what the next GO fires: "next" is server-owned (see §"Standby"), so a model that armed a standby has no other way to read its own arming back. Its `cues` list each cue's `entries`. Active FX include `cueStackId`. Auto-advance is an entry's and the crossfade a cue's, set on the entry and the cue editor's Cue tab or by `build_cue_stack`.

The MCP `instructions` (`RigBriefing.keyConcepts`) describe cue stack concepts and workflow.
