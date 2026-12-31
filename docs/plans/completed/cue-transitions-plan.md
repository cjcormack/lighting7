# Cue transitions: lanes for how each part of a cue fades

> **Document status: DONE, 2026-12-31 — sessions 1–9 merged.** Planned 2026-12-22. Written from the design page Chris and Claude went
> through that day, agreed at its last question. Nine sessions, each one PR, each stacked on the one
> before while that one is unmerged, each run by `/next-session` (§5). The page and the record are in
> [`cue-transitions-design/INDEX.md`](cue-transitions-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on
> behaviour and the page on layout and copy.

## 1. Context

A GO moves everything in a cue on one time and one curve. Chris asked for a view of how each part
fades between two cues, and for ways to shape it: start, time, curve, by part.

What the code says, read at `cc82b79`. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`, `F/` is
`frontend/src`.

- **A cue's transition is two columns**, `fade_duration` (null is a snap) and `fade_curve`
  (`K/models/cues.kt`, `DaoCues`), read from the cue being gone to. Cues do not track, so the
  transition is always between two whole states.
- **One weight per cue.** `K/fx/CueCrossfadeDriver.kt` ticks every 16 ms and gives the outgoing cue
  1 − e and the incoming e through `cueLayer.updateFadeWeights`. The resolver reads them in one place,
  `FadeWeights.of(assignment)` (`K/fx/CueAssignmentResolver.kt`), and the cook does not depend on them
  (`LayerResolver.reweightAssignments`).
- **HTP crosses a cue coming in with each one going out** (after-panto session 3). The driver says which cues
  are going out, `CueCrossings` keeps each such pair's shares of a head as their weights move, and
  `crossedLevel` counts their levels together at those shares. Whatever else holds the head joins by the
  highest.
- **LTP crosses only between two contributors** (`composeLtp`). One alone lands at the start of its
  cue's fade and leaves at the end, except a dimmerless head's colour (`colourIsIntensity`), which is
  its level. Settings change at half way; colours cross in straight RGB (`interpolate`).
- **A GO during a fade** goes through `CueCrossfadeDriver.cancel`: the outgoing cue's rows are dropped
  and the incoming cue is pinned at full, so the stage jumps to the end of that fade.
- **FX ramp on their own envelopes** (`K/fx/FxEnvelope.kt`, from `CueHolds.bringOn` and `takeOff`), an
  immutable ramp with a start time, on the GO's time and curve. An FX two cues share runs on.
- **Others read the fade's length:** `ActiveStackState.fadeDurationMs` and `fadeStartedAtMs` (so
  `CueRunStateTracker`, `F/hooks/useCueFade.ts` and every progress bar), `MoveInDarkService.afterGo` and
  the static plan in `K/routes/cueStackMoveInDark.kt`, and `GoFade`, which paces the stacks a GO releases.
- **Three curves on the menu do not exist.** `CUE_CURVE_OPTIONS` (`F/lib/cueUtils.ts`) offers `EASE_IN`,
  `EASE_OUT` and `EASE_IN_OUT`; `EasingCurve` has none of them, and `activatePlaced` and
  `cueUpdateStage.kt` fall back to `LINEAR` without saying so. The cue routes store any string. The MCP
  tools do check the name.
- **The Timeline** (`F/components/runner/StackTimeline.tsx`) draws cues as rows, with Fade and Follow
  as cells, and opens the shared `CueEditor` in the bottom pane (`CueEditorPane.tsx`). Its gestures are
  `POST …/timeline/edit` ops, one transaction and one History entry each
  (`K/routes/cueStackTimelineEdit.kt`). The browser holds no cook: the desk answers what a cue is.
- **A preview that sends nothing exists.** `K/routes/cuePreview.kt` composes a cue's settled Layer 4
  channels; *Show on stage* draws them in this window through the `edit` vis source
  (`F/hooks/useEditCuePreview.ts`).
- **Sync** is at `SUPPORTED_FORMAT_VERSION = 68` (`K/sync/ProjectImporter.kt`; 67 when this plan was
  written), the database at step 23 (`SCHEMA_USER_VERSION`, `K/state/MigrationSupport.kt`). Another plan
  may move either first: take the next free number, and correct this plan where it names one.

## 2. Decisions

Agreed with Chris, 2026-12-22.

| # | Decision |
|---|---|
| D1 | **The cue's fade and curve stay, as the default for everything in it.** A cue with no lanes plays as it did, except D4. |
| D2 | **A lane is an exception to that default**, for one kind, *Intensity up*, *Intensity down*, *Colour*, *Position*, *Beam*, *FX in* or *FX out*, and optionally one group or fixture within it. The closest lane wins, field by field; a field no lane sets comes from the cue. No lane names a single attribute. |
| D3 | **The lanes belong to the cue being gone to**, wherever the stack came from, GO BACK included. A cue in several places has one set, as it has one fade. |
| D4 | **A GO during a running fade starts from what the stage shows**, for every cue, with lanes or without. |
| D5 | **Times are in seconds** and stay put when the cue's fade changes. *Stretch all* scales every lane and the fade together. |
| D6 | **A lane sets** *Start* (after the GO), *Time*, *Curve*, *Each head later by* with an *Order*, on Colour a *Colour path*, and on Colour and Beam when a **stepped setting** (a gobo, a colour wheel, or a Beam slider that steps, such as an iris leaving its normal range) changes: at its start, halfway (the default, as now) or its end. A strobe is on the Up or Down lane and has no such choice: the lit side decides ([`stepped-channels-plan.md`](stepped-channels-plan.md) D2). |
| D7 | **Colour path** is *Straight* (the default, as now), *Round the wheel* (the shorter way) or *The other way round*. |
| D8 | **Lanes play on a GO only**: the button, a follow, a surface, OSC, Claude. A loose press and *Update stage* keep the cue's one fade. |
| D9 | **The view is a *Transition* tab** in the shared cue editor, with time across and lanes down, from the cue above by default, any other by a menu. A button gives the pane its full height. The Timeline's and the Table's Fade cell shows a small picture of the lanes and opens the tab. |
| D10 | **An FX's lane goes by the group or fixture the FX runs on.** |
| D11 | **Scenery and Move in dark are drawn on the tab and keep their own settings.** |
| D12 | **Scrub:** while *Show on stage* is lit, the window's Stage view shows the transition at the tab's playhead. Nothing is sent. |
| D13 | **Play on the rig** snaps to the *from* cue, then runs the real transition. It fires no events and no follow, asks first when it would take another cue off, and is refused under the show's lock or while a run is under way. |
| D14 | **Ready-made shapes** (*Lead with position*, *Out then in*, *Colour last*, *Roll across the heads*) write ordinary lanes. **Copy timing to…** gives a cue's lanes, fade and curve to others as one undo step. |
| D15 | **The three missing curves become real ones**, and an unknown curve is refused. |

This plan's own:

- **P1. One progress per head and family, used by both cues.** For every (head, family) the outgoing
  weight is 1 − p and the incoming p. The two still sum to 1, which are then their shares (`CueCrossings`),
  so a level both cues share stays steady whatever the lanes say.
- **P2. Up or Down is chosen per head at the GO**, by comparing its level in the outgoing and incoming
  sides (a side that sets none is 0). Lower is Down; equal or higher is Up. A dimmerless head's colour is
  on Up or Down when one side is dark or sets none, otherwise on Colour. A colour's bundled white and
  amber go with the colour, and a position's fine channels with the position. A strobe goes with its head's
  level.
- **P3. No lanes means today's path.** A GO whose incoming cue has no lanes compiles no lane plan and
  takes the same code as before. A test compares the two frame by frame.
- **P4. An attribute only one side sets behaves as now**: it lands at the GO, or stands until the fade
  ends. Its lane is drawn as a step there. A strobe is the exception: the side that sets none counts as
  what composes beneath it (another running stack's strobe, else resting), and the lit side decides.
- **P5. The transition's length is its last used lane's end**: the largest start + head offset + time over
  what the two cues change. It replaces the cue's fade wherever a length is read (§1). A follow still
  counts from the GO. A lane nothing uses adds no length.
- **P6. A snap cue may have lanes.** What a lane covers takes the lane's time; the rest snaps.
- **P7. Lanes are one JSON column on the cue**, as `speed_masters` is, so a gesture changes one record in
  the History and in sync.
- **P8. "Lane" and "Transition" are the words** on screen, wire and code. *Follow the cue* is not used
  for clearing a lane, since *Follow* is the auto-advance: the button is *Use the cue's*.

## 3. The model

**Stored**, `cues.transition`, a list, empty by default. On the wire and in the archive:

```
{ kind: UP | DOWN | COLOUR | POSITION | BEAM | FX_IN | FX_OUT,
  target?: { type: "group" | "fixture", key },
  startMs?, timeMs?, curve?,
  perHeadMs?, order?,          // not on FX_IN or FX_OUT
  colourPath?: STRAIGHT | SHORT | LONG,      // COLOUR
  settingsAt?: START | HALF | END }          // COLOUR, BEAM
```

Every field but `kind` is optional, and an absent one is inherited. A lane with no field set is not
stored. At most one lane per (kind, target) and 64 lanes a cue; `startMs` 0 to 600 000, `timeMs` 0 to
600 000 (0 lands at the start), `perHeadMs` 0 to 60 000. `order` is a `SpreadOrder` name, less
`PING_PONG` and `UNIFIED`, which give no order of starting. A write that breaks a rule answers 400
`TRANSITION_INVALID` naming every problem at once, as `parseCueMoveInDark` does. A target the rig lacks is
kept and reported in a read-only `unknownTargets`, as Move in dark's live heads are.

**Resolved**, field by field: the fixture's lane, then a group's holding that fixture, then the kind's,
then the cue. Where two groups with lanes hold one head, the later in the list wins. The closest lane
to set `perHeadMs` or `order` ranks its own heads: one that sets only an `order` rolls them among themselves, at the
`perHeadMs` it inherits, from its own start. A group with neither keeps its place in the kind's whole roll. A
group's heads are in its member order, a kind's in patch order, and a fixture with elements rolls across
its elements.

**Compiled at the GO**, `fx/TransitionPlan.kt`: pure, from the lanes, the cue's fade and curve, and both
sides' levels. It maps each (target key, family) to a **slot** (start with head offset, time, curve), and
answers the slots' progress at a time and the whole length. The map is built once per GO; a tick computes
one double per slot. A key the plan lacks (a cue recomposed during its fade) takes its kind's lane.

## 4. The tab

Layout and copy are the page's. Behaviour the page does not say:

- **Lanes shown** are what the two cues change, with a kind that has a lane of its own even where nothing
  changes. A group is one row while its heads agree; heads that differ are listed under it by fixture.
- **A dashed bar inherits, a solid one is set here.** The header row of a kind is its lane; selecting a
  child and typing makes its own.
- **The from cue** is the entry above, or the last one when the stack loops; the first cue starts from
  nothing. The menu lists the stack's cues, and the choice is this window's, not stored.
- **A cue opened from no stack** says that lanes play on a GO and shows the lanes with no *from*.
- **Keys:** ← and → move a selected bar by 0.1 s, ⇧ by 1 s, ⌥ its end. Delete is *Use the cue's*. Space is
  left alone, being the GO's.
- **Under the lock** the tab reads and asks to unlock on an edit, as the pane's other tabs do.
- **A phone** draws the lanes read-only with the typed fields under them.

## 5. Implementation — nine sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *Cue transitions: session N —
title*. Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Curves and storage | merged | `claude/cue-transitions-s1` | [#653](https://github.com/cjcormack/lighting7/pull/653) | 9d4a201d |
| 2 | GO during a fade | merged | `t3/cue-transitions-session-2-go-during-a` | [#654](https://github.com/cjcormack/lighting7/pull/654) | 02f42a7d |
| 3 | Lanes on stage | merged | `t3/cue-transitions-session-3-lanes-on-stage` | [#655](https://github.com/cjcormack/lighting7/pull/655) | 8fa338b0 |
| 4 | The Transition tab, read-only | merged | `t3/cue-transitions-session-4-the-transition` | [#656](https://github.com/cjcormack/lighting7/pull/656) | a4b7ba36 |
| 5 | Editing lanes | merged | `t3/cue-transitions-session-5-editing-lanes` | [#657](https://github.com/cjcormack/lighting7/pull/657) | dfe90a5d |
| 6 | Order and colour path | merged | `t3/cue-transitions-session-6-order-and` | [#658](https://github.com/cjcormack/lighting7/pull/658) | 8f7a7270 |
| 7 | FX in and FX out | merged | `t3/cue-transitions-session-7-fx-in-and-fx` | [#659](https://github.com/cjcormack/lighting7/pull/659) | 16a3b6b4 |
| 8 | Shapes, copying and Claude's tools | merged | `t3/cue-transitions-session-8-shapes-copying` | [#660](https://github.com/cjcormack/lighting7/pull/660) | 3727d6ea |
| 9 | Scrub and Play on the rig | merged | `t3/cue-transitions-session-9-scrub-and-play` | [#661](https://github.com/cjcormack/lighting7/pull/661) | 6e7079b1 |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Curves and storage

- **Reproduce first (D15):** a test that a cue with `EASE_IN` fades on a straight line.
- **The names:** `EASE_IN`, `EASE_OUT` and `EASE_IN_OUT` become `SINE_IN`, `SINE_OUT` and `SINE_IN_OUT`, in a
  one-shot data step (24) and in `sync/LegacyNames.kt` for an older archive. Any other unknown name
  becomes `LINEAR` with a warning, which is what it plays as.
- **Refusal:** the cue POST, PUT and PATCH answer 400 `FADE_CURVE_UNKNOWN` listing the names.
- **One parse:** `activatePlaced` and `cueUpdateStage.kt` stop each having their own fallback.
- **The menu:** all twelve curves with a small drawn picture, in `CueSheet`, `CueEditor` and wherever
  else `CUE_CURVE_OPTIONS` or `cueUtils`' short names are read. The shapes come from a new
  `F/lib/easing.ts`, held to `EasingCurve` by a fixture both suites read, as
  `promptBook/textSearch.fixture.json` is.
- **Storage (P7, §3):** `models/cueTransition.kt` with the DTO, its parse and its limits; the column;
  `transition` on the cue's read, POST, PUT and PATCH; `cueCopier.kt`; `RigKeyReferences.walk` (a renamed
  fixture or group, both ways it is visited); the Timeline's `restore` image. Not in `stageContent`: a
  lane edit does not mark a held cue *Edited since GO*, as a fade edit does not.
- **Sync:** `CueJson.transition`, exporter, importer (a lane that breaks a rule is dropped with a
  warning), `SUPPORTED_FORMAT_VERSION` and `minReader` to the next free version (69 at the time of
  writing), `RichProjectFixture` with a kind lane and a group lane, every field non-default.
- **Tests:** `routes.*` for the refusals and the round trip, `models.*` for the parse, `sync.*`, the data
  step's own test, `ai.*` for the key rewrite; Vitest for `easing.ts` and the menus.
- **Docs:** `docs/cue-stacks-engineering.md` §"Easing Curves" and a new §"Transition lanes";
  `docs/sync-engineering.md`'s section for that version; `docs/database-engineering.md` step 24;
  `docs/api-reference.md`; glossary rows for *Transition*, *Lane*, *Colour path* and the seven kinds.
- **Checks:** a schema step and a `formatVersion` bump, so the full suites run locally: `./gradlew test`
  and `npm run check`.

### Session 2 — GO during a fade

- **Reproduce first:** A at 0 %, B at 100 %, a GO to C at 0 % half way through a 4 s fade: the head reads 100 %
  on the next frame and should read 50 %.
- **The stage hold (D4).** At a GO with a GO fade in flight, compose what the stack's own rows show for
  each key at that instant, by the resolver's own rules, and publish it as one set of rows under a
  synthetic cue id at the outgoing cue's priority. Those rows are the new fade's outgoing side. The two
  old cues' rows go. A third GO composes the hold and the incoming cue into a new hold, so there is only
  ever one. The rows keep `colourIsIntensity`, `bundleRole` and `replaceGroup`.
- **The id** must collide with no cue, `FLOOR_CUE_ID` or Move in dark's `-stackId`, and no read of holds,
  rows by cue, or `stageContent` may list it.
- **FX:** both old cues' leaving FX, and the abandoned incoming cue's, ramp down from the level they stand
  at (`Fade.fromWhereItStands`, which a release uses) rather than being retired or settled to full. An FX
  the new cue shares is adopted from where it stands. A GO BACK onto the outgoing cue still keeps its
  instances and phase.
- **Corrected in the building:** the stack's own rows alone do not give what the stage shows, so the hold is
  composed from more. An LTP value is taken over the stacks beneath and an HTP level with the other stacks' cues
  it crosses with. In a replacing stack the rows keep the weight the stack had, but for a strobe and the levels
  its shutter can close on. The hold also takes in the stack's detached releases, and has two ids a stack, used in
  turn. A head Move in dark had set for the live cue is held where that cue puts it. A GO onto another entry of the
  live cue goes on from the hold too.
- **Kept as now:** a snap GO; a re-fire of the live entry; a cue another stack or a press also holds, which
  goes to full; a stop during a fade (`startRelease`).
- **Tests:** `CueStackManagerTest`, `FxFadeTest`, `BuskStackOverShowTest`, `CueHoldsTest`, and a new
  `CueFadeInterruptedTest`: levels, colour, position and a dimmerless colour are continuous across the GO,
  twice in a row, and on a GO BACK; the incoming end state equals an uninterrupted GO's; no synthetic row is
  left once the fade ends or the stack stops.
- **Docs:** `docs/cue-stacks-engineering.md` §"Crossfade", `docs/lighting-composition-model.md`
  §"Crossfade behaviour", `docs/fx-engineering.md` where it says what a cut fade does to FX; a
  `manual-validation.md` row for a double GO on the rig.
- **Checks:** `fx.*`, `show.*`, `routes.*`, `midi.*` and `osc.*`; `FxEngineBenchmark` `[crossfade]` before and
  after, recorded in `docs/testing-engineering.md`.

### Session 3 — Lanes on stage

**Needs:** cjcormack/lighting7 docs/plans/completed/stepped-channels-plan.md session 2 merged

That plan makes a strobe, an iris out of its range and a list-type slider step in a fade. This session gives
those steps the lanes' times.

- **`fx/TransitionPlan.kt` (§3, P1, P2, P5, P6)** and the progress it feeds `FadeWeights`: `of(assignment)`
  reads the row's slot for a cue in a lane fade, else the cue's weight. `CueCrossings`
  keeps a pair's shares by its cues' weights, so it needs them per slot too: a stack released by the GO then
  goes out on the same lanes as what replaces it; its FX and any key the incoming cue lacks go out on Down.
- **The outgoing side** of the comparison in P2 is the outgoing cue's rows, or session 2's stage hold.
- **`settingsAt` (D6)** wherever a Colour or Beam attribute steps, a setting or a slider: the change point is the
  slot's, not always half.
- **A strobe on the Up and Down lanes:** a head coming up from dark, or going down to it, keeps the lit side's
  strobe for the whole lane. With both sides lit it changes half way along the lane. Two speeds in one setting
  fade along it.
- **The length (P5)** to `CueCrossfadeDriver`, `ActiveStackState`, the run state, `afterGo`, the static Move
  in dark plan and `GoFade`. The run state keeps the cue's own fade under its present name and adds the
  running length, so a client reads the right one for its progress bar; `useCueFade` and the runner slice
  read it, and the optimistic GO takes it from the stack read.
- **`perHeadMs`, `order`, `colourPath`, `FX_IN` and `FX_OUT`** are stored but not yet played; the plan's code
  leaves room for them. The API reference says so until sessions 6 and 7.
- **Loose presses and *Update stage*** ignore lanes (D8), pinned by a test each.
- **Tests:** `TransitionPlanTest` (resolution field by field, two groups, elements, a snap cue, a lane
  nothing uses); `CueAssignmentResolverTest` (80 % held on both sides stays at 80 % under any lanes; Up and
  Down apart; dimmerless; bundled emitters; 16-bit position; a replacing stack; a strobe on a lane that
  starts late, up, down and with both sides lit; an iris that steps at each `settingsAt`); a no-lanes GO equal frame
  by frame to one on `main` (P3); run state and Move in dark lengths; OSC, surface and follow GOs all play
  lanes.
- **Docs:** `docs/cue-stacks-engineering.md` §"Transition lanes", `docs/lighting-composition-model.md`,
  `docs/websocket-engineering.md` for the new field.
- **Checks:** a refactor across packages, so `./gradlew test` in full and `npm run check:quick`; the
  `[crossfade]` benchmark before and after, with a lanes variant added.
- **Corrected in the building:** a row's weight alone is not enough. The crossings, and which cues have arrived, go by
  lane too, so the rig is divided into fields that every running plan times alike (`fx/CueFades.kt`), and `settingsAt` is
  read off the lane's clock, since a *Step* curve never passes its start. A stack the GO releases has a slot of its own for each
  key, and always joins the GO's fade. Until session 7, FX coming or going count the cue's own fade in the length (P5). The
  length on the stack read compares with the entry above, so the run state's can differ; it is absent for a cue with no lanes.
  P6's *the rest snaps* takes in the rows' own fade times: a snap cue with a timed lane goes by crossfade, which plays none
  of them, on any key.
- **Measured:** `[crossfade]` p50 711 µs before and 728 after, 864 with lanes, on a busy machine
  (`docs/testing-engineering.md`).

### Session 4 — The Transition tab, read-only

- **The desk's read:** `GET /projects/{id}/cue-stacks/{sid}/transition?entryId=&fromEntryId=`, no
  `fromEntryId` being the entry above. It cooks both cues as the Timeline's rig read does and answers the
  length, the follow, each kind's and target's resolved lane with which lane set each field, the from and to
  of each row, colour samples along the path, the scenery moves and the Move in dark spans. It uses
  `TransitionPlan`, so the tab and the stage cannot disagree. `rigLoaded: false` off the current project,
  as the rig read has it.
- **The Timeline and stack reads** carry each cue's length from the entry above and enough of its lanes
  for the small picture.
- **The tab (D9, §4):** `cueEditorTab.ts`, `F/components/cues/editor/CueTransitionTab.tsx` and
  `F/lib/transition/*` for the arithmetic (times to pixels, a bar's ends, the shared follow line); the
  ramps from `easing.ts`; the playhead with each lane's value; the *from* menu; the full-height button on
  `CueEditorPane`. The live GO moves the playhead when this transition is the one running.
- **The Fade cell** in the Timeline and the Table: the picture and *5s · 7s in all*, a press opening the
  tab. Typing in the cell still sets the cue's fade.
- **Follow-up to settle:** `FU-TIMELINE-INLINE-TIMING` looks landed already, since the Timeline draws the
  Table's own fade and follow cells (`cueFieldColumns.tsx`). Confirm it and move it to Completed.
- **Tests:** a route test over stored lanes, a chosen *from*, a looping stack, the first cue, a foreign
  project; Vitest for `lib/transition`, the tab and the Fade cell.
- **Docs:** `docs/api-reference.md`, `docs/cue-stacks-engineering.md` §"Timeline",
  `frontend/docs/ui-show.md`.
- **Checks:** `routes.*` and `fx.*`; `npm run check:quick`.
- **Corrected in the building:** the small picture's length and spans are on the stack list's rows alone. The Timeline draws the
  Table's own Fade cell from those rows, so its read carries neither. A GO's frames do not say which cue it went from, so the
  playhead follows a GO to this entry that takes as long as the transition drawn. `perHeadMs`, `order`, `colourPath` and the FX
  lanes' own times are not in the read until the sessions that play them (6 and 7). An FX both cues share is matched by the GO's own
  rule (`CueHolds.fxChange`): it is in neither FX list and adds nothing to the length. Drawing it as running through is still session 7's.

### Session 5 — Editing lanes

- **Ops on `timeline/edit`:** `transitionSet` `{cueId, lanes}` (each names its kind and target; a field given
  is written, `null` clears it, a lane left empty goes), `transitionClear` `{cueId, kind?, target?}` and
  `transitionStretch` `{cueId, toMs}`. Stretch scales `startMs`, `timeMs` and `perHeadMs` and the cue's
  `fadeDurationMs` by one ratio, taking the length from the *from* cue it names, to the nearest 10 ms.
  `dryRun` answers the length. The problems join `TIMELINE_EDIT_INVALID`.
- **By hand:** drag a bar, or its start or end; type each field; pick a curve; select several lanes and
  move them together; *Use the cue's*; *Stretch all*. A drag draws from a local draft and writes once, on
  release. Bars snap to 0.1 s, to other bars' ends, to the follow and to the cue's fade; ⌥ turns snapping
  off. The scale grows while a bar is dragged past its end.
- **History:** one entry a gesture, labelled *Q13: Colour starts at 1.5s*. A second window's edit refetches
  without moving a bar under the pointer.
- **Warnings in the tab:** a follow that fires before the last lane ends, and Move in dark left with less
  time than a head needs, from the plan it already computes.
- **Tests:** `CueStackTimelineEditRouteTest` and `CueStackTimelineHistoryTest` for the three ops, their
  refusals, undo and a cue in two stacks; Vitest for drag, keys, snapping, multi-select and the lock.
- **Docs:** `docs/api-reference.md`, `docs/cue-stacks-engineering.md`, `docs/undo-engineering.md` for the
  labels, `frontend/docs/ui-show.md`; a `manual-validation.md` row on touch.
- **Checks:** `routes.*`, `history.*`; `npm run check:quick`.
- **Corrected in the building:** the three ops also take `entryId` and `fromEntryId`, since a cue in two places is gone to
  from two. A stretch of a cue with no lanes moves only its fade, so a batch's `before` and `restore` carry `fadeDurationMs`.
  FX lanes are not edited in the tab until session 7 plays them. *Stretch all* waits for the desk, which alone knows the length.

### Session 6 — Order and colour path

- **Each head later by (D6):** head offsets in `TransitionPlan`, ranked by `SpreadOrder` through
  `DistributionPlan` where it serves, so an Order means what it means on an FX. *Random* is drawn once per
  cue from a stable seed, so a transition looks the same each time and the tab draws what plays.
- **Colour path (D7):** `interpolate`'s colour arm takes the slot's path. *Round the wheel* and *The other
  way round* interpolate hue, saturation and lightness of the RGB part; white, amber and UV stay linear. A
  grey or black end takes the other end's hue. Both ends are exact. A colour wheel's slot has no path.
- **The tab:** one line per head within a rolled lane, the fields, and the path's picture in its menu.
- **Tests:** `TransitionPlanTest` for each order, a group inheriting a kind's roll, elements; resolver tests
  for each path, grey and black ends, dimmerless heads and exact ends; Vitest for the fields.
- **Docs:** `docs/lighting-composition-model.md` (the colour rule), `docs/cue-stacks-engineering.md`; the API
  reference's note that these are not played goes.
- **Checks:** `fx.*`, `routes.*`; `npm run check:quick`; the `[crossfade]` benchmark with a rolled lane.
- **Corrected in the building:** a lane ranks only the heads the GO moves, so one that stays as it is, or that Move in dark has in
  place or lands at the GO, leaves no gap and adds no length. A kind's or a
  group's roll moves a fixture's elements together; only the fixture's own lane rolls across them. The rank is `SpreadOrder.steps`, since
  `DistributionPlan` turns it into an FX's phase. *Random*'s seed is the cue's uuid, which another desk has too. A black or white end takes
  the other's saturation as well as its hue, or black to blue would pass through grey. The read's `steps` carry each head's place, so the
  tab ranks nothing; until the desk answers, an edit is drawn with the places and colours it last sent.
- **Measured:** the rolled frame's p50 is 1.5 ms against 1.4 ms for `[crossfade-lanes]` and 0.8 ms with no lanes
  (`docs/testing-engineering.md`).

### Session 7 — FX in and FX out

- **Arriving (D10):** `CueHolds.bringOn` ramps each spawned instance by the `FX_IN` lane of its target, a
  later start being a later `startMs` on `FxEnvelope`. Before it starts the FX runs at 0, so its phase is
  that of an FX started at the GO. One with a fixed number of runs is held until it starts, or it would spend
  them unseen.
- **Leaving:** `takeOff` and `fadeOutFx` by the incoming cue's `FX_OUT` lane of the leaving FX's target. An
  FX both cues share runs on and has no lane.
- **An FX on a selection** takes the lane of its first target that has one.
- **The length (P5)** counts FX lanes in use, and the envelopes and the driver share one start instant.
- **The tab's read** lists arriving and leaving FX by name under their kind, with a shared one drawn as
  running through.
- **Tests:** `FxFadeTest` for a late start, an early leave, a group's own lane, adoption, a GO during a
  late start, a stop, a snap cue with an FX lane; the read; Vitest for the rows.
- **Docs:** `docs/fx-engineering.md` (envelopes), `docs/cue-stacks-engineering.md`; the API reference's last
  *not played yet* note goes.
- **Checks:** `fx.*`, `routes.*`; `npm run check:quick`.
- **Corrected in the building:** a cue whose only lanes are for FX now has a plan, or the length and the run state would miss them. The
  effects of a stack the playhead's GO lets go of take `FX_OUT` field by field and their own target's Down where it sets none, as session 3 has them go
  with their lights. Effects that go by the lanes of one target share one row in the tab, so a lane is drawn, and edited, once. A crossfade
  whose lights are in while an effect has yet to start counts as still crossing, or the next GO would first put that effect on in full.

### Session 8 — Shapes, copying and Claude's tools

- **Shapes (D14)** on the desk, so the tab and Claude write the same lanes: `transitionShape`
  `{cueId, shape}` over `timeline/edit`, each a pure function of the cue's fade. It replaces the cue's
  lanes, and the tab asks first when the cue has some.
- **Copy timing to…** (`transitionCopy` `{fromCueId, cueIds}`): lanes, fade and curve. From the tab, and on
  the selection bar of the Timeline and the Table. A lane for a group the target cue does not use is copied
  all the same. One entry in the History for all of them.
- **Claude's tools:** `get_cue_transition` and `set_cue_transition` (lanes, clear, stretch, shape, copy over
  several cues) in `ai/`, through the same write; `CueReading` reports `transition`; `create_cue_stack` and the
  setup tools' cue rows take it. Seconds on the tools, as `fadeSeconds` is. One sentence in
  `mcp/McpProtocol.kt`'s `instructions()`.
- **Tests:** each shape's lanes, on a snap cue too; copying across stacks and to a shared cue; undo; `ai.*`
  and `mcp.*` for both tools, their refusals and the read.
- **Docs:** `docs/mcp-engineering.md`, `docs/api-reference.md`, `frontend/docs/ui-show.md`.
- **Checks:** `routes.*`, `ai.*`, `mcp.*`, `history.*`; `npm run check:quick`.
- **Corrected in the building:** `create_cue_stack` makes an empty stack, so `create_cue` and `build_cue_stack`'s cue rows take
  `transition` instead. `set_cue_transition` shares the ops' rules (`CueTiming`) but not `timeline/edit` itself, which is held to one
  stack. A copy can change a cue's curve alone, so a batch's `before` and `restore` carry `fadeCurve`. On a snap cue a shape is
  worked out over 5 s and gives every lane a time.

### Session 9 — Scrub and Play on the rig

- **Frames (D12):** `GET …/transition/frames?entryId=&fromEntryId=`: `composePreview`'s composition run at up to 121 instants
  of the transition's length over `TransitionPlan`, answered as the channels that hold, those that change, and one byte per
  changing channel per frame. The tab fetches it once per edit while *Show on stage* is lit, so scrubbing and *Play* in the tab cost no request
  a frame. Scenery is placed by its own time. FX are not drawn, as in the previews now, and the tab says
  so while the source is lit.
- **The `edit` vis source** takes the playhead's frame while the tab is open, through
  `createPushChannelSource`, and the settled cue otherwise.
- **Play on the rig (D13):** `POST …/transition/play` `{entryId, fromEntryId, confirm?}`. A snap GO to the *from*
  entry, half a second's hold, then a GO to the entry on its lanes, both with events and follow off. The
  first cue goes from the stack stopped. The show's playhead does not move. 409 `RUN_UNDER_WAY` while the
  project's show is started, whatever the run's type; 409 `WOULD_TAKE_OFF` naming the cue unless `confirm`,
  when the stack is live on neither cue. A press while one is playing starts it again. A real GO on the stack
  wins and ends it. The tab refuses it under the lock.
- **Security:** the route is an operator's, as a GO is. A GO has no remote policy switch, so neither has this, and it
  fires nothing.
- **Tests:** frames equal the stage at the same instants for a transition with every kind of lane but FX;
  play fires no event (a pyro trigger among them) and no follow, each refusal, the restart, a GO during it,
  a cue deleted during it; Vitest for scrub, source hand-over and the buttons.
- **Docs:** `docs/cue-stacks-engineering.md` §"Preview compose", `docs/api-reference.md`,
  `docs/show-time-engineering.md` (a play records nothing), `frontend/docs/ui-show.md`; `manual-validation.md`
  rows for playing a transition on the rig and for the frames of a long cue on the laptop.
- **Checks:** `routes.*`, `fx.*`, `show.*`; `npm run check:quick`. It is the plan's last session: after its PR,
  `/next-session` §8 closes the plan.

## 6. Migration

One additive column, created by `createMissingTablesAndColumns`, and data step 24, which rewrites
`fade_curve` (session 1). An older archive reads with no lanes. `minReader` moves with `formatVersion`,
because an older desk would drop the lanes and push the loss.

**Two things change on stage for an existing show.** A cue set to *Ease In*, *Ease Out* or *Ease In/Out* has
played as Linear and will play the curve it names (session 1). A GO during a fade no longer jumps (session
2). Each PR's description says its own.

## 7. Explicitly out of scope

- Lanes for a single attribute, or pan apart from tilt.
- A curve the operator draws.
- Naming and saving your own shapes, which needs a synced table.
- Lanes on loose presses and *Update stage* (D8).
- A start time for scenery, and lanes for Move in dark (D11).
- Stretching lanes with the fade (D5).
- Other colour paths: through white, or a perceptual one.
- Drawing running FX while scrubbing (`FU-FX-PREVIEW-FADES` is near it).

## 8. Follow-ups

- **`FU-CUE-ROW-TIMING`** (a fade on a cue's own row): lanes answer most of what it asks. Session 5 reads its
  body and either retires it or narrows its gate to a snap cue's rows.
- **`AP-HTP-LOOSE-DIP`** ([`after-panto-plan.md`](../after-panto-plan.md) session 3): fixed there. P1
  keeps the pair summing to 1, which its blend needs. A GO back onto a stack that is stopping no longer dips or
  jumps either, onto whichever cue, and nor does a GO during its own stack's GO fade (D4, session 2).
- **[Lit moves](../lit-moves-plan.md)** sessions 4 to 7 wait for sessions 4, 5, 7 and 9 here. They put each head's distance and
  speed on the Position lane, write a lane's time to slow a move or ease an FX, and draw the beam's path while scrubbing.
  They add one field to a lane: a dip on `POSITION`, which takes the head out while it moves.
- Sessions 2, 3, 6 and 7 touch the compose path or the FX envelopes, so each checks `followups.md`'s gates on
  the FX tick.
- Filed at the close: `FU-TRANSITION-OWN-CURVE`, `FU-TRANSITION-SAVED-SHAPES` and `FU-TRANSITION-LOOSE-PRESS`.

## 9. Verification

- **Session 1:** a cue set to *Sine in* starts slowly on the rig; a show made before the upgrade opens with no
  unknown curve.
- **Session 2:** GO twice quickly through two 5 s fades: no light jumps.
- **Session 3:** through the API, a cue whose front light goes out in 2 s while the back light comes up over
  6 s does that on the rig, and its progress bar lasts 6 s.
- **Session 4:** the tab for a real cue in the show matches what the eye sees on a GO.
- **Session 5:** drag Colour to start late, GO BACK, GO: it starts late. ⌘Z, and the next GO does not.
- **Session 6:** a wash rolls on from the centre; blue to amber goes round through red with no grey.
- **Session 7:** a shimmer arrives after the light has settled.
- **Session 8:** "make every cue in Act 2 change colour last" works through Claude, and one ⌘Z a call takes
  it back.
- **Session 9:** scrubbing during a run moves this window's Stage view and nothing on the rig; *Play on the
  rig* is refused until the show is stopped, then repeats the transition as pressed.
