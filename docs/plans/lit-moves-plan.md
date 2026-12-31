# Lit moves: find, see and fix heads that swing while lit

> **Document status: PLANNED, 2026-12-26.** Written from the design page Chris and Claude went through
> that day, agreed at its last question. Seven sessions, each one PR, each stacked on the one before while
> that one is unmerged, each run by `/next-session` (§5). Sessions 4 to 7 wait for cue transitions. The page
> and the record are in [`lit-moves-design/INDEX.md`](lit-moves-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on behaviour and the
> page on layout and copy.

## 1. Context

On some GOs of the pantomime a mover swung across the stage while lit. *Move in dark* cannot help a head lit on
both sides of a GO. It is `AP-LIT-MOVES` in [`after-panto-plan.md`](after-panto-plan.md), whose session 12
designed this plan.

Measured on *Sleeping Beauty*, with the code at `ad35fc513`. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`,
`F/` is `frontend/src`.

- **The biggest swings are turn-overs.** A head can point most places two ways: pan half a turn round and mirror
  the tilt about its centre, and it points the same way. Nine lit moves passed 100°, in seven GOs. Each had a
  shorter way to the same aim, of 1° to 43°.
- **A movement FX can end faster than it ran.** Its envelope shrinks it to nothing over the cue's fade. Big
  Spender's ran at up to 24° a second and came back at 50 to 57 in a 0.5 s fade.
- **The desk's count is no guide.** The static plan (`MoveInDarkPlanner.staticPlan`) lists every head whose
  rows differ between two cues that light it. That is 358 lines over the two acts, 252 of them only colour, with
  no distance or speed. It does not read movement FX, so Big Spender's end is not in it. It reads only the incoming
  cue's rows, so it misses a head whose position only the outgoing cue sets. It skips a stack with Move in dark off.
- **What exists to build on:** each type's top speeds (`Travel`, `K/fixture/FixtureTravel.kt`, mostly estimates),
  degrees from DMX (`K/show/AxisTravel.kt`), the static plan's route (`K/routes/cueStackMoveInDark.kt`), and the ▲
  its screens draw from it (`F/lib/moveInDark.ts`, `frontend/docs/ui-show.md`).

## 2. Decisions

Agreed with Chris, 2026-12-26.

| # | Decision |
|---|---|
| D1 | **What counts.** A head lit at 5% or more on both sides of the GO, when one of these is true: it turns 15° or more, faster than 20° a second; it turns over, at any speed; a movement FX starts or ends on it; its iris, gobo, colour wheel or scroller travels. Zoom, focus and LED colour do not count. |
| D2 | **The ▲ on each cue takes this count**, and a **Lit moves** list opens from the stack's Move in dark block, worst first, with *Show all* for the rest. A row opens the cue's *Transition* tab on that head. |
| D3 | **A move can be marked *Meant***, for one head or every head of a GO. It is stored with the cue, syncs, leaves the count and stays under *Show all*, where the mark comes off. It counts again if either end changes by more than 15°, or a different cue comes before it. |
| D4 | **Three fixes:** *Go the short way*, *Slow it down* and *Dip it*. *Slow it down* also eases an FX to rest. |
| D5 | **The desk fixes nothing by itself.** Each fix is a button and one undo step, and the stage does what the cues store. |
| D6 | **A path is a line on the floor**, thicker where the beam is fast, with a dot where it starts: every lit mover, or the selected head alone. A movement FX shows the area it covers. |
| D7 | **Nothing prevents a new turn-over.** The list shows it once it is recorded. Aiming stays as it is. |

This plan's own, settled in writing it and not asked:

- **P1. Distance is the larger of the pan and the tilt travel**, in degrees. Speed is that over the time the move has:
  the cue's fade and curve, until session 4 reads the Position lane and session 6 the FX lanes. A move never counts as
  faster than the head's declared top speed, which is what a snap uses. A type that declares none counts as fast on a
  snap.
- **P2. A turn-over is a move of 15° or more with another way to the same aim, inside the head's travel, at least 45°
  shorter.** In *Sleeping Beauty* the nine save 94° or more.
- **P3. A movement FX on both sides that runs on is not a move.** One that starts or ends is measured by how far its
  path reaches from where the head stands without it, since its place in the path at the GO is not known.
- **P4. An iris or a scroller travels when it moves by a tenth of its range; a wheel when its slot changes.**
- **P5. The desk measures every stack**, with Move in dark on or off and whatever families it moves. Where Move in dark
  does not plan a cue (the stack off and the cue on *Stack*), only heads lit on both sides count.
- **P6. A head that comes up as it moves stays in the ▲** only for the plan's *too quick*, *kept live* and *cue off*, by
  D1's distances. D1 speaks of a head lit on both sides, and these three are warnings the ▲ gives today. They are not
  offered a dip. *Sleeping Beauty* has none. Any other head under 5% on either side is not lit and does not count, and
  *Show all* may list it.
- **P7. A head lit only by an Intensity FX is lit**, as it is for Move in dark.
- **P8. A mark names the cue above, the head, and what each end was**: its pan and tilt, its movement FX's reach, its
  beam values. The 15° applies to the reach too, and P4's sizes to the beam. A mark whose head or cue above has gone is
  kept and does nothing.
- **P9. *Go the short way* turns one end of the move**, this cue's or the one before. The desk proposes the end that
  leaves the fewest turn-overs in the project's stacks, and the operator can pick the other.
- **P10. It rewrites the position where it is stored**: the cue's own row, or the Look or palette the cue takes it from.
  Where one row sets several heads, the turned head gets its own row beside it.
- **P11. A dip splits its lane's time:** the head goes out in the first quarter, moves in the middle half and comes back in
  the last quarter.
- **P12. A cue that sets no position, iris, wheel or scroller for a head counts as the head's rest.** When only one of the
  two cues sets it, the desk does not fade it: the head steps at the GO if the incoming cue sets it, and at the end of
  the fade if only the outgoing one does. The step is rated as a snap is, at the declared top speed. No lane can time it,
  so *Slow it down* and *Dip it* are not offered. *Go the short way* turns the stored end, and *Meant* works as for any
  other move.

## 3. The fixes

| Fix | What it writes | What the operator is told first |
|---|---|---|
| Go the short way | The other pan and tilt, at the source (P9, P10) | Every cue that uses that position, how the moves into and out of each change, whether it is on stage now, that a path FX around it will run mirrored in tilt, and to check the aim on the rig |
| Slow it down | A Position lane's time for the head, or an FX in or FX out lane's for the FX's target | The new length of the transition, a follow that would now fire before it ends, and that a turn-over or an FX still counts until it is marked *Meant* |
| Dip it | A dip on the head's Position lane | Whether the middle half is long enough for the head to get there |

Turning a head is exact on paper. A real head's tilt centre can be a degree or two out, which moves the beam by twice
that, so the button never promises the same aim.

A position an FX works out for itself, as `StagePath` does, is not stored, so *Go the short way* is not offered for it.

## 4. Meeting other plans

- **[Cue transitions](completed/cue-transitions-plan.md)** carries sessions 4 to 7. They need its session 4 (the *Transition* tab
  and its read), 5 (editing lanes), 7 (FX in and FX out) and 9 (scrubbing on the Stage view). Session 5 here adds one
  field to its lanes, a dip on a Position lane.
- **[Looks in cues](looks-in-cues-plan.md)** changes how a cue holds a Look. Session 3 here finds where a position is
  stored by whichever rules have landed.
- **[Stepped channels](completed/stepped-channels-plan.md)** decides how an iris outside its range changes. P4 reads the values and
  not the way between them.
- Several plans move the sync format version. Take the next free number.

## 5. Implementation: seven sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the previous
session's branch while that PR is open (on `main` once merged), records the previous session's PR and head
SHA in the table below, and hands the session to `/verified-ship`. A session ends with its checks green
(§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written, and its row marked *in review* with
its branch. A session's PR is titled *Lit moves: session N — title*. Never merge a later session's PR
before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Measuring lit moves | planned | | | |
| 2 | The Lit moves list, and Meant | planned | | | |
| 3 | Go the short way | planned | | | |
| 4 | Distance and speed on the Position lane | planned | | | |
| 5 | Dip it | planned | | | |
| 6 | Slow it down | planned | | | |
| 7 | The path on the Stage view | planned | | | |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Measuring lit moves

- **Reproduce first:** a static-plan test where an LED colour change is listed as a lit move and a movement FX ending
  is not.
- **The measuring:** a pure function beside `MoveInDarkPlanner` that takes two cues' content and answers each lit head's
  moves: the kind (a swing, a turn-over, an FX starting or ending, a beam change), degrees, top speed, the shortest way,
  the levels, and whether it counts (D1, P1 to P7, P12). The planner's cue content gains the movement FX and their reach.
- **The route:** `GET …/cue-stacks/{id}/move-in-dark` carries the moves on each entry, those that do not count included,
  and its summary's lit number becomes the new count. What the desk moves in the dark does not change.
- **The ▲ (D2):** every screen that draws it, and the count Claude's tools report, take the new count. The cue editor's
  Move in dark section says how far and how fast in place of *Lit in Q11* alone.
- **Tests:** a turn-over, and a long move with no shorter way; the ends of a head's pan, where the other way does not
  fit; each threshold from both sides; a snap, with and without a declared speed; FX starting, ending and running on,
  additive and replacing; a head lit by an FX; an element's head; each beam rule; a stack with Move in dark off, a looping
  one and the first cue; P6's three, on a cue Move in dark plans and on one it does not; a head just under 5% before the
  GO, and after it; a position only the incoming cue sets, and one only the outgoing cue sets, and the same for an iris.
- **Measure:** the count on *Sleeping Beauty*. The design's rough version found 21 GOs by position and FX, and three more
  by iris. Record the figure here.
- **Docs:** `docs/cue-stacks-engineering.md` §"Move in dark"; `docs/api-reference.md`; `docs/mcp-engineering.md`;
  `frontend/docs/ui-show.md`; glossary rows for *Lit move* and *Turns over*.
- **Checks:** `fx.*`, `routes.*` and `ai.*`; `npm run check:quick`.

### Session 2 — The Lit moves list, and Meant

- **The list (D2):** opened from the stack's Move in dark block, for the operator and the admin alike. One row a head, or
  one for several heads doing the same thing in one GO, worst first: turn-overs, then by speed and distance. *Show all*
  adds what does not count and what is meant. A row opens the cue's editor at its Move in dark section, and session 4
  sends it to the *Transition* tab.
- **Meant (D3, P8):** stored on the cue as one JSON column, set and cleared for a head or the whole GO, from the list and
  from the cue's section. One undo step. It is not stage content, so it does not mark a held cue *Edited since GO*. Under
  the lock it asks to unlock, as the pane's other edits do.
- **What follows it:** a renamed fixture (`RigKeyReferences`), a copied cue, and a project clone, whose cues have new
  uuids.
- **Sync:** `CueJson`, exporter, importer, `SUPPORTED_FORMAT_VERSION` and `minReader` to the next free number, and
  `RichProjectFixture` with a mark of each kind.
- **Tests:** a mark that holds, one either end has outgrown, a cue moved so another comes before it, and moved back; an FX
  and a beam mark; the round trip and the clone; undo; Vitest for the list's order, grouping, *Show all* and the lock.
- **Docs:** `docs/cue-stacks-engineering.md`; `docs/sync-engineering.md`; `docs/database-engineering.md`;
  `docs/api-reference.md`; `frontend/docs/ui-show.md`; a glossary row for *Meant*.
- **Checks:** a `formatVersion` bump, so the full suites run locally: `./gradlew test` and `npm run check`.

### Session 3 — Go the short way

- **The write (P9, P10):** one request with a dry run. The dry run answers where the position is stored, the pose it would
  become, the cues that use it, their moves before and after, and whether a running cue holds it. The write is one
  transaction and one history entry.
- **The dialog:** §3's first row, both ends to choose from where both are stored (P12), from the list and from the
  cue's Move in dark section. A Look or palette on stage is republished when it changes, so the dialog says when a lit
  head would turn over there and then.
- **Refused, saying why:** no shorter way inside the travel; a position an FX works out itself; a stored position that
  changed since the dry run.
- **Tests:** a position in the cue's own row, a Look, a palette and a cue row that points to a palette; one group row
  setting several heads; a move from rest and one to rest; fine channels; a pose near the end of the travel; a
  neighbour made worse, and the proposal picking the better end; a Look used in two stacks; one on stage; undo; the
  lock. The turned pose is checked against the Stage view's own geometry (`K/show/FixtureAim.kt`).
- **Docs:** `docs/cue-stacks-engineering.md`; `docs/api-reference.md`; `docs/undo-engineering.md` for the label;
  `frontend/docs/ui-show.md`; a `manual-validation.md` row for the Shehds: turn one over on the rig, and see how far the
  beam lands from where it was.
- **Checks:** `fx.*`, `show.*`, `routes.*` and `history.*`; `npm run check:quick`.

### Session 4 — Distance and speed on the Position lane

**Needs:** cjcormack/lighting7 docs/plans/completed/cue-transitions-plan.md session 4 merged

- **One measurement:** the transition's read gives each head's move by session 1's function, over its Position lane's
  time, start and curve. An FX starting or ending is still rated over the cue's own fade until session 6. The ▲ and the
  list read the lanes too, so the three cannot disagree.
- **The tab:** a Position row shows degrees and top speed and marks a turn-over; a head whose move counts is listed on its
  own line under its group. *Go the short way* and *Meant* are here as well.
- **The list's row** opens the tab with that head selected.
- **Another *from* cue** is measured as chosen, and only the cue above can be marked *Meant*.
- **Tests:** a lane that slows a move out of the count; a late start; a curve's top speed against a straight one; the tab,
  the list and the ▲ agreeing on one stack; Vitest for the rows and for opening on a head.
- **Docs:** `docs/cue-stacks-engineering.md`; `docs/api-reference.md`; `frontend/docs/ui-show.md`.
- **Checks:** `fx.*` and `routes.*`; `npm run check:quick`.

### Session 5 — Dip it

**Needs:** cjcormack/lighting7 docs/plans/completed/cue-transitions-plan.md session 5 merged

- **The field:** a dip on a Position lane, for the kind, a group or a fixture, resolved field by field as its others are. In
  the lane's storage, its limits, sync (the next free version) and `timeline/edit`.
- **Playing it (P11):** only on a GO, and only for a head lit on both sides whose position both cues set (P12) and that
  moves. It scales what the two cues give the head's level, a dimmerless head's colour and an Intensity FX included.
  Another running stack, a playback fader or the programmer keeps the head as lit as it holds it.
- **What must not notice:** Move in dark reads a head's darkness from the output, so a dipped head must not start a move. A
  GO during a dip starts from what the stage shows.
- **The tab:** the button, the dip drawn on the head's level, and a warning when the head needs longer than the middle
  half by its declared speed. A snap cue's lane is given a time by the button. A dipped head leaves the count.
- **Tests:** the level and the position through a dip, up to both ends; a head coming up, going out and standing still;
  a head only one cue sets, not offered a dip; a dimmerless head, elements and an Intensity FX; another stack beneath;
  Move in dark idle; a GO and a stop during one; a stack with no dip equal frame by frame to before; the round trip.
- **Docs:** `docs/lighting-composition-model.md`; `docs/cue-stacks-engineering.md` §"Transition lanes";
  `docs/sync-engineering.md`; `docs/api-reference.md`; `frontend/docs/ui-show.md`; a `manual-validation.md` row for one
  dipped head beside three that stay up.
- **Checks:** a `formatVersion` bump, so the full suites run locally; the `[crossfade]` benchmark before and after,
  recorded in `docs/testing-engineering.md`.

### Session 6 — Slow it down

**Needs:** cjcormack/lighting7 docs/plans/completed/cue-transitions-plan.md session 7 merged

- **The button:** pick a top speed, and the desk sets the lane's time so the move stays at or under it, its curve
  included. On a swing or a turn-over that is the head's Position lane, and the speed starts at 20° a second, which D1
  does not count for a swing. On an FX it is the FX in or FX out lane of the target it runs on, and the speed starts as
  the FX's own.
- **For an FX** the time is for the path shrinking or growing alone. The FX runs on as it shrinks, so the head can be faster
  by up to the FX's own speed, and the button's text says so.
- **FX lanes in the measurement:** an FX starting or ending is now rated over its FX in or FX out lane, in the tab, the
  list and the ▲ alike, and the tab's FX rows show their return speed.
- **What still counts:** a turn-over and an FX starting or ending count at any speed (D1), so slowing one does not clear
  it from the ▲. It stays until marked *Meant*, and the button's text says so.
- **What it says first:** the transition's new length and a follow it would overrun (§3). A dipped lane is given the time
  its middle half needs.
- **It writes ordinary lanes**, by the ops cue transitions has, as one undo step for one head or all of a GO's. Nothing new
  is stored.
- **Tests:** after the button a swing's top speed is at or under the one picked, for each curve, and for an FX the
  shrinking or growing alone is; a swing slowed to 20° a second leaves the count, and a slowed turn-over and an eased
  FX stay in it until marked *Meant*; a group's FX lane; a snap cue; a head only one cue sets, not offered; a dipped
  lane; undo; Vitest for the button and its warnings.
- **Docs:** `docs/cue-stacks-engineering.md`; `docs/api-reference.md` if a request is added; `frontend/docs/ui-show.md`.
- **Checks:** `fx.*`, `routes.*` and `history.*`; `npm run check:quick`.

### Session 7 — The path on the Stage view

**Needs:** cjcormack/lighting7 docs/plans/completed/cue-transitions-plan.md session 9 merged

- **The line (D6):** while the *Transition* tab is open and *Show on stage* is lit, where each lit mover's beam lands
  through the transition, from the frames the tab already fetches for scrubbing, so lanes and dips are in it. Thicker where
  fast, a dot at the start. Selecting a head draws its line alone. The line breaks where the beam does not reach the floor.
- **A move that takes no time**, a snap or P12's step, has no frames between its ends. Its line is drawn from the two
  ends with pan and tilt moving together, its thickness from the head's declared top speed, or the thickest where the
  type declares none.
- **A movement FX** that starts or ends shows the area its path covers on that side, drawn from the reach session 1 measures.
- **It follows the playhead** when the tab is scrubbed, and goes when the tab closes or the preview is let go. Nothing is
  sent to the rig.
- **Tests:** the line's ends against the two cues' aims; a turn-over's line and the short way's; a snap cue's line, and
  a head only one cue sets; a beam above the horizontal; one head selected; a head dark on one side, not drawn; the 3D
  view and the plan view.
- **Docs:** `frontend/docs/ui-show.md`, and the Stage view's section where the Move in dark marker is described; the
  Completed row for `AP-LIT-MOVES` in [`followups.md`](followups.md); a `manual-validation.md` row for drawing speed on the
  laptop with every mover lit.
- **Checks:** `npm run check:quick`, and `routes.*` if the desk's answer changes. It is the plan's last session: after its
  PR, `/next-session` §8 closes the plan.

## 6. What changes for an existing show

- **The ▲ numbers change** (session 1): mostly down, and up on a stack with Move in dark off, which shows none today.
- **Nothing on stage changes** until someone presses a fix.
- **An older desk cannot open a show** with the new formats of sessions 2 and 5. Each PR's description says so.

## 7. Explicitly out of scope

- **Other heads covering the wash**, and **suggesting heads for an FX**. Both were declined.
- **Any fix the desk makes by itself**, the short way at every GO included (D5).
- **Aiming the way nearest the head's present position** (D7).
- **Ghost beams** (D6), and marking a whole cue as meant (D3).
- **Zoom, focus and LED colour** in the count (D1).
- **A press or a cue in no stack.** A lit move is between two entries of a stack's list.

## 8. Verification

- **Session 1:** the ▲ on Act 1 Q28 counts the four Shehds, and a cue that only changes colour shows none.
- **Session 2:** mark Blind Date's moves as meant, and the count drops. Move a cue in front of it, and they count again.
- **Session 3:** on the rig, Act 1 Q23 to Q24 leaves LX2 Shehds SL almost still, on the same spot.
- **Session 4:** the tab, the list and the ▲ agree on Act 2 Q42.
- **Session 5:** on the rig, one Shehds dips, moves and comes back while the other three hold the wash.
- **Session 6:** on the rig, at Big Spender's end the FX's path shrinks no faster than the FX ran, so the heads settle
  visibly slower than the 50 to 57° a second measured.
- **Session 7:** the line for Act 1 Q24 loops across the stage and back before the short way, and is a dot after it.
