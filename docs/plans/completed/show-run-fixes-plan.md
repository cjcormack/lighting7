# Show run fixes: first GOs fade, the act break hands over, the rail follows, busk stacks show

> **Document status: DONE, 2026-12-03 — sessions 1–5 merged.** Planned 2026-12-02, written from the design page Chris and Claude went
> through that day, with his answers to its four questions (all as recommended).
> Five sessions, each one PR, each stacked on the one before while that one is unmerged, each run by
> `/next-session` (§5). The page and the record are in
> [`show-run-fixes-design/INDEX.md`](show-run-fixes-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on
> behaviour and the page on layout and copy.

## 1. Context

Four notes from running a show, 2026-12-02:

1. The first cue snaps on when a show starts, ignoring its fade.
2. Going from Act 1's last cue to Act 2's first, the house lights flicker.
3. The Prompt Book's cue list should scroll as the Show view's Table does.
4. A busk stack, or a cue it runs, can't be watched anywhere.

What the code says, read at `3be44b3`. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`, `F/` is
`frontend/src`.

- **The fade decision.** Every start of a stack (`/show/activate`, `/cue-stacks/{id}/activate`,
  `go()`, MIDI's `SurfaceActions`, MCP's `go_cue_stack`, `BuskPressService`, go-to's `FIRE`) reaches
  `CueStackManager.activatePlaced` (`K/fx/CueStackManager.kt`), where
  `useCrossfade = fadeDurationMs > 0 && existingState != null && !refire`. A stopped stack has no
  `existingState`, so its cue is acquired `Arrival.SNAP`, no crossfade starts and `fadeStartedAtMs`
  is null. The class KDoc and `docs/cue-stacks-engineering.md` §"Activate Flow" record the snap with
  no reason. The frontend (`F/hooks/useShowTransport.ts`) already animates a fade on a first GO.
- **The crossfade driver** (`K/fx/CueCrossfadeDriver.kt`) takes a nullable outgoing and incoming
  cue, so a fade with nothing going out needs no new mechanism. Its `startRelease` ramps a stopped
  stack's cues from their weight to 0.
- **The resolver blends by weight.** `composeHtp` (`K/fx/CueAssignmentResolver.kt`) takes a
  weighted sum when the contributors' weights sum to at most 1, and a weight-scaled max otherwise.
  Two cues at 40 % crossfading on complementary weights give 40 % throughout.
- **The act break.** At the last cue, `useShowTransport` calls `POST /show/advance`.
  `K/routes/projectShow.kt` moves the playhead in a transaction, then `deactivateStack(previous)`
  (a `Departure.SNAP` release, published by `CascadePublisher` as its own `ControllerTransaction`),
  then `afterStop`'s FX, run-state and scenery work, then `activateAtFirstCue(next)`, a second
  transaction and a second commit. Art-Net sends the buffer every refresh, so frames go out with Act
  1's keys released to what's underneath. Go-to (`performShowGoTo`) does it the other way round:
  `holdUntilPlayheadGo(previous, stackId)`, and `activate` lets the held stack go only after the
  incoming cue is on (`releaseHeldForPlayheadGo`).
- **The Show views' follow** is `F/components/runner/useFollowShow.ts`: entering a stack centres the
  live entry; a later live or standby change centres it only when its row isn't fully in view
  (`rowInView`, `F/components/sheet/revealCell.ts`); a wheel, touch drag, scrollbar grab or
  unhandled scroll key pauses it for `FOLLOW_PAUSE_MS` (10 s). Table and Timeline go through
  `useSheetFollow`; Cards (`StackDetail.tsx`) centre by hand.
- **The Prompt Book rail** (`F/components/promptbook/CueStackPanel.tsx`) is a plain, unvirtualised
  scroller over every stack, with sticky bookmark headings and `[data-rail-entry]` cards. It has no
  follow; `PromptBookPage.tsx`'s `openCueCard` is its only programmatic scroll. It mounts as a side
  rail or a drawer.
- **Run state** for every live stack goes out as `cueRunStateChanged` on each transition, and the
  connect snapshot carries every stack's (`K/plugins/BroadcastSocket.kt`). `F/store/runnerSlice.ts`
  stores it per stack. But `useCueFade` and `useRunnerAnimation` serve the playhead only;
  `ShowView.tsx` passes live, standby, fade and completed only when the drilled stack is the
  playhead; `ShowOverview.tsx` lights Live for the playhead only. The stack pad (`BuskPad.tsx`,
  `stackPad.ts`'s `stackPadView`) is the one place a busk stack's run shows, and its `StackFadeBar`
  draws only a GO heard since it mounted.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **A first GO fades** (Q1). A GO that starts a stopped stack fades its cue in over the cue's fade time and curve, from whatever is on stage, everywhere a stack starts: Start, a GO, MIDI, OSC, MCP, busk pads, go-to's *Fire*. A null or 0 s fade still snaps; so does a re-fire of the live entry. |
| D2 | **A GO on a releasing stack fades too.** The new cue fades in, and the releasing cues go on fading out from where they stand instead of snapping off. |
| D3 | **The act break hands over in one GO.** `/show/advance` takes go-to's order: the stack left is held until the playhead's GO, the incoming stack's first cue goes on, then the stack left is let go. |
| D4 | **Act 1 goes out over Act 2 Q1's fade** (Q2), as a GO inside one stack does: a release whose time and curve are the incoming cue's, started on the same tick as the incoming fade. Act 1's release time is a stop's and is not used. With Act 2 Q1 at 0 s, Act 1 snaps off after Act 2 is on. |
| D5 | **The rail follows as the Table does** (Q3), through `useFollowShow`: centre when the live entry leaves view, a 10 s pause after a hand scroll. |
| D6 | **Any stack's run is readable anywhere.** One client source per stack, fed by the run state already broadcast; no backend change. |
| D7 | **Busk stacks show in three places** (Q4): the Show view's drill and overview, a *Running* strip in the busk view, and the same strip as an overview panel. |

The plan adds three of its own:

- **P1 — Steady stays steady.** A key at the same level either side of any GO, within a stack or
  across the act break, writes no other value to the controller. Session 2's test records every
  write and says so.
- **P2 — The playhead's transport stays on the Show bar.** The strip shows the playhead's stack for
  completeness, but its card links to the Show view rather than carrying a second GO.
- **P3 — No new wire.** Sessions 3–5 read state the backend already sends. A session that finds it
  needs a field stops and records why in the plan before adding one.

## 3. The model

### A first GO (D1, D2)

```kotlin
// CueStackManager.activatePlaced
val useCrossfade = fadeDurationMs > 0 && !refire
...
crossfades.start(
    stackId = stackId,
    outgoingCueId = existingState?.activeCueId?.takeIf { outgoingFades },
    incomingCueId = cueData.cueId.takeIf { incomingFades },
    ...
)
```

With no outgoing cue, an HTP key's only contributor has weight *w*, so it reads value × *w*: it
fades up from 0, or from a lower stack's level where another stack holds it. An LTP key with one
contributor returns its value unchanged (the resolver's rule), so colour and position on a dark unit
land at once, as on a console; Move in dark covers pre-setting. `fadeStartedAtMs` and Move in
dark's `afterGo` timing follow `incomingFades` as they already do.

A GO on a releasing stack: `activatePlaced` cancels the stack's fade first today, which drops a
release's rows. It detaches the release instead (`crossfades.detach`, as `stop` does for a GO fade),
so the releasing cues ramp on to 0 on their own clock while the new cue fades in.

### The act break (D3, D4)

```
/show/advance, FORWARD from Act 1 to Act 2:
  transaction: playhead = Act 2
  held = holdUntilPlayheadGo(Act 1, Act 2)        // Act 1 stays on
  activateAtFirstCue(Act 2)                        // operator GO on the playhead
    activatePlaced: Act 2 Q1 acquired FADE_IN, crossfade starts
    releaseHeldForPlayheadGo(Act 2) → Act 1 released over Q1's fade and curve
```

`releaseHeldForPlayheadGo` today snaps each held stack off (`deactivateStack`), after the incoming
cue is on: right order, but no fade. The playhead's GO passes its incoming fade (`durationMs`,
`curve`) down, and a held stack the GO lets go releases over those (`Departure.RELEASE` through the
driver's `startRelease`); with a 0 s fade it is let go as today. Both ramps start from the same `nowMs`, so the weights sum to 1 and HTP keys blend by
weighted sum. A held stack let go by anything else (Stop, delete, undo, `/show/deactivate`) keeps
its own handling.

`deactivatePrevious = false` and a stack already releasing behave as today. BACKWARD is the same
order. Go-to's hold gets the same fade, since it goes through the same `releaseHeldForPlayheadGo`.

### The rail's follow (D5)

| | Table | Rail |
|---|---|---|
| `stackId` | the stack shown | a constant: the rail is every stack |
| `getScroller` | `[data-sheet-scroller]` | a ref on `CueStackPanel`'s scroller |
| `getRow` | `[data-row-id="entry:N"]` | `[data-rail-entry="N"]` |
| `scrollTo` | virtualiser, centred | `centreInScroller(list, el)` after a frame; top-aligned when the card is taller than the list |
| In view | less the grid header | less the grid header or a sticky heading over it |
| Linked entry | `?cue=` | the card the margin glyph opened |

`centreInScroller` is the Cards view's centring maths (`StackDetail.tsx`) moved beside `rowInView`
and used by both. `rowBand` gains a sticky-offset option.

### Run state per stack (D6, D7)

`useStackRun(stackId)` answers, from the runner slice and the stack list:

| Field | From |
|---|---|
| live, next, at end, back, go | `stackPadView` |
| fade progress, remaining | `fadeDurationMs`, `fadeElapsedMs` at the frame's arrival, `transition` |
| auto-advance remaining | `autoAdvance`, `autoAdvanceDelayMs`, measured from the fade's end |
| position | the live entry's index among the stack's cue entries |
| loop, release at end, adds/replaces | the stack list DTO |

Fade progress is anchored on the frame's `fadeElapsedMs`, so a pad mounted mid-fade, or a client that
reconnects mid-fade, draws the fade from where it stands. The playhead keeps `useRunnerAnimation`
(its optimistic GO is drawn before the server answers); every other stack uses this.

## 4. UX

On the page (`show-run-fixes-design/show-run-fixes.html`):

- **Show view, drilled into a busk stack:** live and next rows lit as the playhead's are, the live
  row's fade fill, *next in 1.2 s* while an auto-advance counts. Standby and *Make next* are
  unchanged: arming stays the playhead's.
- **Show overview:** a running busk stack below the Busk divider gets the Live badge and `Q{n}`.
- **Stack pad:** position (*2 / 4*), the auto-advance countdown, a loop glyph; the fade bar from
  the snapshot.
- **Running strip:** one card per live stack, busk stacks first then the playhead: a live dot and
  name, the live cue and position, *→ next*, a fade bar (green) or countdown (amber), glyphs for
  loop / release at end / stay, adds / replaces, and *Back*, *GO*, *Release*. The playhead's card
  has *Show view* instead (P2). Hidden with nothing running. In the busk view above the pads, and
  as an overview panel, *Running*.
- **Cue pad held by a stack:** a line, *in Chase A · Q2 / 4*; tapping it scrolls the strip to that
  card.
- **Prompt Book rail:** the live card centred on GO when it has left view, its next cue below.

## 5. Implementation — five sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *Show run fixes: session N
— title*. Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | A first GO fades | merged | `claude/youthful-shannon-5ra1h3` | [#508](https://github.com/cjcormack/lighting7/pull/508) | `3ee4ea7` |
| 2 | The act break hands over | merged | `claude/hopeful-planck-q2eevu` | [#509](https://github.com/cjcormack/lighting7/pull/509) | `e1cdc0d` |
| 3 | The Prompt Book rail follows | merged | `claude/fervent-keller-i9t74j` | [#510](https://github.com/cjcormack/lighting7/pull/510) | `38235bc` |
| 4 | Any stack's run, anywhere | merged | `claude/sleepy-johnson-229lit` | [#511](https://github.com/cjcormack/lighting7/pull/511) | `cb2ecbc` |
| 5 | The Running strip | merged | `claude/determined-wright-rqbcrx` | [#512](https://github.com/cjcormack/lighting7/pull/512) | `a74e31a` |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — A first GO fades

- **The decision (D1):** `useCrossfade` without `existingState != null`; the null-safe outgoing id
  in `crossfades.start`. Check every other `existingState` use below it for a first GO.
- **Releasing (D2):** a GO on a releasing stack detaches the release instead of cancelling it; the
  releasing cues ramp on and drop at their end, unless the new cue is one of them: then it leaves the
  release and fades up from where it stands, rows and FX, to full over its own fade and curve, with
  no dip (a null or 0 s fade snaps it to full). Operator's decision, made in review.
- **Tests:** `fx/FxFadeTest.kt`: a first GO on a cue with a 3 s fade ramps its rows and FX from 0
  to 1 (its existing "a first GO snaps" uses a null fade and stays); a null and a 0 s first GO
  snap; `fadeStartedAtMs` is set on a fading first GO. A GO mid-release fades in while the released
  cue goes on down. `MoveInDarkServiceTest`'s first-GO case and any route test asserting
  `fadeStartedAtMs == null` on a first GO (`BuskStackRoutesTest`, `CueStandbyRouteTest`) move with it.
- **Frontend:** read `useShowTransport` and `runnerSlice`'s first-GO path against the new
  `fadeStartedAtMs`; it should now draw what happens. No change expected; fix if it double-counts.
- **Docs:** the `CueStackManager` class KDoc (its "a first GO and a stack stop snap" is wrong on
  both counts); `docs/cue-stacks-engineering.md` §"Activate Flow" step 4 and the release section's
  "A GO or restart mid-release snaps"; `docs/show-engineering.md` if it says a start snaps.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `fx.*`, `routes.*`,
  `midi.*` and `ai.*`.
- **As built:** the driver keeps one fade per stack, so a detached release moves to a set of its own
  (`CueCrossfadeDriver.detachRelease`) that `fadingCuesOf`, `isReleasing` and `forgetOutgoing` still
  read, and `deactivateStack` still cuts short. The mid-release tests are in `CueStackManagerTest`,
  which seeds a release time. No test asserted `fadeStartedAtMs == null` on a first GO, and
  `MoveInDarkServiceTest` passed unchanged; the two that moved were `FxFadeTest`'s "a GO onto a cue
  another stack holds" and `CueUpdateStageRouteTest`'s fade case, both of which started a stack on a
  fading cue. The frontend needed no change. A reload's re-GO, the one first GO that is not an
  operator's, still snaps, so a reload does not move the rig. A GO mid-release takes back the
  effects it shares with the released cues (`CueHolds.acquire`'s `adoptLeavingFrom`), so they run on
  as one instance, and a stop whose release a GO detached keeps the rank until that release ends.
  A GO onto a cue the release is taking out reads its weight once the release lets it go and the
  driver raises it from there (`CueCrossfadeDriver.start`'s `incomingFrom`).
  Until Session 2 lands, an act break (advance or go-to) dips a level the two stacks share over Act 2
  Q1's fade, because the old stack still snaps off: Session 1 should not be released without Session 2.

### Session 2 — The act break hands over

- **The order (D3):** `/show/advance` replaces `deactivateStack(previous)` with
  `holdUntilPlayheadGo(previous, next)`, then `activateAtFirstCue(next)`. Where `activateAtFirstCue`
  throws (a stack with no cues), the held stack is let go as advance did before.
- **The time (D4):** `releaseHeldForPlayheadGo` takes the GO's fade and curve; the playhead GO in
  `activate` passes them; the held stack releases over them (`Departure.RELEASE`) instead of
  `deactivateStack`'s snap, from the same clock reading as the incoming fade. The other ways a held
  stack goes (Stop, delete, undo, `/show/deactivate`) are unchanged.
- **Tests:** a new `routes/ShowAdvanceHandoverTest.kt` with `testsupport/ArtNetTestSupport.kt`'s
  `RecordingTransport` (or the controller writes): Act 1's last cue and Act 2's Q1 both hold a
  dimmer at 40 %, and every write across `POST /show/advance` carries 40 % — with Q1 at 0 s and at
  3 s (P1). A channel that differs crossfades over Q1's fade. `deactivatePrevious = false` leaves
  Act 1 on. `ProgramTransportTest` and `ShowGoToRouteTest` still pass; go-to's hold now releases
  over the GO's fade, and its test says so.
- **Docs:** `docs/show-engineering.md` §"Activate Flow" and the hold paragraph;
  `docs/cue-stacks-engineering.md`'s "the show's advance from an active stack let[s] go at once".
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `fx.*` and
  `routes.*`.
- **As built:** a shared start time was not enough for P1. The GO fade and a release each tick on
  their own coroutine, and every `updateFadeWeights` publishes at once, so between the two updates the
  cues' weights came from different instants; when they summed past 1 the HTP compose switched to its
  weight-scaled max and a shared 40 % dipped (measured unpaced: 102 written as 79 and still falling
  across Q1's 3 s). So the held stack's release is paced by the GO's fade
  (`CueCrossfadeDriver.startRelease`'s `pacedBy`): that fade's loop writes the release's weights in the
  same update as its own, and ends it on its own last tick. If the GO fade is cancelled or detached
  first, the release goes on alone from the clock they shared. The release otherwise stays the held
  stack's, so its rank, `isReleasing` and a GO on it mid-release behave as a stop's. With pacing, the
  HTP weighted sum still wrote 101 for 102 on alternate ticks: 102 × (1 − e) + 102 × e lands a hair
  under 102 and was truncated, so `composeHtp`'s sum now tolerates 1e-6 before truncating, which also
  steadies a level held across a GO within one stack. Pacing alone still dipped a shared level in
  two cases, because per-cue weights cannot keep every bucket's sum at 1 when more than one cue goes
  out: a GO on a playhead stack already live (its own outgoing cue and the held stack's both at
  1 − e beside the incoming e) and a GO bringing back a cue its stack was releasing (the incoming cue
  rising from where it stood, beside the held stack's 1 − e). So a paced GO fade publishes a
  `CueAssignmentResolver.Handover` with its weights: its outgoing cue, the held stacks' cues and the
  part of the incoming cue already up go out as one side, their HTP levels composed as they stood,
  and that side crossfades with the incoming cue, so the sum is 1 again whichever of them a key has.
  If a cut (the held stack deleted or undone) or a GO bringing a cue back takes the last of those
  cues out first, the fade's next tick withdraws the Handover in the same publish as its weights, so
  the incoming cue rises at its own weight rather than holding at the Handover's last progress.
  Colour and the busk *Replaces* blend still compose by weights alone. A live stack's GO onto a cue
  its detached release is taking down now fades it up from where it stands, as a stopped stack's
  does (session 1 read the release only on a stopped stack). An advance whose GO fails still
  broadcasts `showChanged`, and maps `CueStackLimitException` to 409 `CUE_STACK_LIMIT` as go-to
  does. `stopStack`'s release is now
  `CueStackManager.release`, with the time and curve as parameters. The advance still tears down a
  stopped, settled stack it leaves (its standby with it), as the engineering doc says; and when the new
  stack has no cue to start at, the held stack goes at once (`deactivateHeld`). The test uses
  `MockDmxController.writesTo`, since route tests run on the mock controller rather than Art-Net.
  The Activate Flow named for `docs/show-engineering.md` is the Advance Flow there.

### Session 3 — The Prompt Book rail follows

- **The hook (D5, §3):** `CueStackPanel` takes the live and standby entry ids (`PromptBookPage`'s
  `activeEntryId` and `nextEntryId`) and the margin glyph's opened entry, and calls `useFollowShow`
  with a constant `stackId`. `openCueCard`'s own scroll goes, the linked entry doing its job.
- **Shared pieces:** `centreInScroller` beside `rowInView`, used by `StackDetail` and the rail;
  `rowBand`'s sticky offset; the top-align for a card taller than the list; the scroll after a frame,
  so an expanding card is measured expanded.
- **Tests:** `promptbook/CueStackPanel.test.tsx` in `StackDetail.test.tsx`'s pattern (stubbed
  rects and `clientHeight`, then `scrollTop`): a GO out of view centres, one in view doesn't, a
  wheel pauses, a card under a sticky heading counts as out of view, a tall card aligns to the top,
  a stack change is a GO and not an entry. `StackDetail.test.tsx` and `revealCell.test.ts` still pass.
- **Docs:** `frontend/docs/ui-show.md`'s rail section; `frontend/docs/show-mode-engineering.md`'s
  follow section names the rail as a fourth user.
- **Checks:** `npm run check:quick` in `frontend/`. No backend change.
- **As built:** `useFollowShow`'s linked entry only stops a centre in the render the link arrives;
  the scroll to it is the host's own, as `StackDetail`'s `?cue=` effect is. So `openCueCard` hands
  the rail an `openedCard` object, new on each tap so a second tap on the same glyph scrolls again,
  and the rail scrolls it into view as `openCueCard` did (`nearest`, smooth). A rail mounted
  across the narrow breakpoint ignores the object it mounted with, so it centres the live card
  rather than replaying the last tap. The sticky offset is a
  `stickySelector` option on `rowBand`, `rowInView`, `centreInScroller` and `useFollowShow`: a
  heading whose top is at the band's top covers it to its bottom. The rail's next entry is
  `useCueRunStatus`'s `nextEntryId`, which reaches into the next stack at a stack's end. Cards now
  top-align a card taller than the list too, since they share `centreInScroller`.

### Session 4 — Any stack's run, anywhere

- **The source (D6, §3):** `useStackRun(stackId)` and a per-stack fade descriptor anchored on
  `fadeElapsedMs`; `useCueFade` takes a stack that is not the playhead through it.
- **The Show view (D7):** `ShowView` passes a drilled busk stack's own live entry, fade stack and
  completed cues (standby stays the playhead's); `StackDetail`, the Table and the Timeline draw them
  as they do the playhead's, with the countdown. `ShowOverview` gives a running busk stack the Live
  badge and `Q{n}`.
- **The stack pad:** `StackFadeBar` from `useStackRun`, so it draws a fade it didn't hear start;
  position, the countdown and a loop glyph on the face.
- **Tests:** `useStackRun` (a snapshot mid-fade draws from its elapsed time; the countdown from the
  fade's end; position; a stopped stack); `ShowView`/`StackDetail` (a drilled busk stack lights its
  live and next rows; standby stays off); `ShowOverview` (a running busk row is Live); `BuskPad`
  (the bar after a remount mid-fade).
- **Docs:** `frontend/docs/show-mode-engineering.md` (the per-stack run source, and that the fade
  hooks are no longer playhead-only); `frontend/docs/ui-busk.md`'s stack pad.
- **Checks:** `npm run check:quick` in `frontend/`. No backend change (P3).
- **As built:** no new wire. The fade descriptor lives in the runner slice beside the playhead's:
  `applyServerRunState` writes `serverFade` and `serverAuto` once per frame that is a GO or carries
  `fadeElapsedMs`, anchored on the frame's arrival (stamped in the action's `prepare`) less its
  elapsed time; a settled frame keeps them while the live place
  holds, and drops the countdown when the server cancels it. So a remount after the fade ended, mid
  auto-advance, draws no countdown: the frames carry no time for it. `useStackRun` takes the stack
  object rather than its id, since every host holds it and the list query wants a project. Rows tell
  the two timings apart by a `source` on `useCueFade`/`useCueAutoProgress` (`'playhead' | 'server'`),
  threaded as `fadeSource` through `StackDetail` to the Cards and the Timeline: the slice cannot tell
  a busk stack's stale `activeCueId` (no animator ever clears it) from the playhead's mid-GO cursor.
  The drill applies to any running stack off the playhead, a held show stack too, and its next is
  passed as `standbyEntryId`, which draws the accent; *standby stays the playhead's* holds for arming
  (no `onSetStandby`). The Table draws no fade or countdown for the playhead either, so it gets the
  live, next and played rows only; the Cards' live row says *next in 1.2 s* and the Timeline's draws a
  blue countdown bar, for the playhead as well. `ShowOverview` reads `stackPadView` directly for the
  busk row's `Q{n}`; it needs no timing. The stack pad's doc is `ui-shell.md`'s, not `ui-busk.md`'s.
  The countdown runs from the GO, not the fade's end as §3's table says: the backend schedules the
  follow when it starts the crossfade (`CueStackManager.go`'s `scheduleAutoAdvance`), so a follow
  shorter than its fade fires mid-fade. A snapped GO still carries the cue's `fadeDurationMs`, so the
  fade is drawn only when `fadeElapsedMs` is non-null; the countdown then anchors on the frame's
  arrival. `serverAuto` names its cue and entry, so a row of a cue twice in a stack counts down only
  on its own place, and a frame moving the live entry drops it after a snap too. A drilled stack's
  played ticks leave out a cue that is also live or still to come, since rows tick by cue id. The
  playhead's `useRunnerAnimation` still starts its countdown at the fade's end; moving it means
  reworking when its cursor is marked done, so it stays as it was.

### Session 5 — The Running strip

- **The strip (D7, §4):** `components/busking/RunningStrip.tsx`, a card per live stack from
  `useStackRun`, busk stacks first; GO, Back and Release through the actions the stack pad already
  uses; the playhead's card a link to the Show view (P2); hidden when nothing runs.
- **Where:** above the pads in `BuskingView`, and a *Running* entry in `overviewPanels.tsx`.
- **Cue pads:** a stack-held cue pad's *in Stack · Qn / m* line, which scrolls the strip to the
  stack's card.
- **Tests:** the strip (orders busk stacks before the playhead; buttons send the stack's GO, Back,
  Release; the playhead card has no GO; empty hides it); the overview panel registers; the cue pad's
  line.
- **Docs:** `frontend/docs/ui-busk.md` (the strip and the cue pad's line); the overview panel list
  where `frontend/docs/ui-shell.md` keeps it.
- **Checks:** `npm run check:quick` in `frontend/`. No backend change (P3).
- **As built:** no new wire. A stack pad's GO is a pad press, which needs a pad, and a stack on the
  strip may have none (one started from a MIDI cue slot), so a card's GO makes
  `CueStackManager.go`'s branch client-side, as `useShowTransport`'s does: `activate` if the list has
  the stack stopped, else advance forward. With no stack-GO route, a GO sent in the moment between
  the backend releasing a stack and its frame arriving is still refused. Back and Release are the pad
  menu's requests; the playhead card's *Show view* goes to `useShowViewPath`, the stack and cue the
  Show view last had, as the view switcher's Show pill does. A show stack still on off the
  playhead (an advance with `deactivatePrevious = false`) gets a card with transport, between the busk
  stacks and the playhead; adds / replaces shows on busk stacks only, being their setting. The strip
  is one horizontally scrolling row of 230 px cards rather than the page's wrapping grid, so it costs
  the pads one card's height whatever runs. The overview panel says *Nothing running* when opened
  empty, is kept shut on the busk route (which draws the strip itself, so it is drawn once), and the
  busk strip is not drawn in Rig focus or while editing. The cue pad's line reads
  *in Chase A · 2 / 4*, the stack's place, not the page's *Q2 / 4*: the pad already shows its cue
  number, and a cue number need not match its place; the holder is the running stack whose live cue
  it is, a busk stack before a show stack as the strip ranks them (`stackHoldingCue`), and the place
  by the same `liveCueIndex` `useStackRun` now uses. Every cue pad reserves the line's room, so a
  chase moving on changes no pad's height and reflows no bank row. Its doc is `ui-busk.md` §The busk layout; the overview panels are listed in
  `ui-shell.md`, which named five, as did `lib/immersive.ts`.

## 6. Migration

None. No schema, sync format or wire change.

## 7. Explicitly out of scope

- A first GO that fades colour or position from what's underneath on an LTP key with one
  contributor; the resolver's rule is unchanged.
- Act 1 going out over its own release time (Q2's alternative).
- Always centring the rail (Q3's alternative).
- A second GO for the playhead in the strip (P2).
- MIDI surface feedback for busk stacks.

## 8. Follow-ups

Sessions 1 and 2 touch the cue fade path but not the FX tick loop, ArtNet output or a WS command.
Nothing in `followups.md` covers these notes today.

## 9. Verification

- **Session 1:** Start a show whose Q1 has a 5 s fade: the stage fades up over 5 s. A busk pad's
  first press fades its cue in.
- **Session 2:** On the rig, the GO from Act 1's last cue into Act 2 leaves the house lights still;
  a `docs/plans/manual-validation.md` row for it.
- **Session 3:** In the Prompt Book, GO through a scene past the bottom of the rail: the live card
  comes to the middle. Scroll the rail by hand: it stays put for 10 s.
- **Session 4:** Start a busk chase, drill into it in the Show view: the live row moves with the
  chase and fills with its fade.
- **Session 5:** Start a stack from a cue slot on MIDI with its pad on another page: it is on the
  Running strip and in the overview panel, and its Release releases it.
