# Beat timing: a tap lands the beat, and a chase's speed counts in beats per step

> **Document status: DONE, 2026-12-05 — sessions 1–6 merged.** Planned 2026-12-04. Written from the design page Chris and Claude went
> through that day, with his answers to its six questions (five as recommended; existing chases do
> move). Six sessions, each one PR, each stacked on the one before while that one is unmerged, each
> run by `/next-session` (§5). The page and the record are in
> [`beat-timing-design/INDEX.md`](beat-timing-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on
> behaviour and the page on layout and copy.

## 1. Context

Chris's question, 2026-12-04: when does a two-colour Colour Cycle at ×1 on SM1 change colour
relative to his taps? The answer was "on SM1's own grid, which a tap never moves", and four things
came out of it.

1. **A tap sets the tempo and nothing else.** He taps on the beat of a song and expects the beat to
   land there.
2. **Speed counts in bars.** ×1 is one cycle in four beats. A three-colour chase at a colour a beat
   is Speed `4/3`, and a fourth colour means retyping it as ×1.
3. **A paused FX stays paused after Clear.** Include the live cue, pause one of its FX, Clear: it
   goes back to the cue paused.
4. **FX step one tick before the beat lamp.** Read in the code, not reproduced.

What the code says, read at `d066800`. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`, `F/` is
`frontend/src`.

- **The clock.** `K/fx/MasterClock.kt` counts 24 ticks a beat from 0 on a fractional-deadline timer.
  `tap()` is `tapTempo.tap()?.let { setBpm(it) }`: `K/fx/TapTempo.kt` averages the gaps between the
  last four taps inside 2 s. `setBpm` writes the rate; the loop re-reads it each tick and never
  touches `totalTicks`. A stall under `MAX_CATCHUP_MS` (250 ms) is worked off as a burst of ticks.
- **Every tap goes through the bank.** `SpeedMasterBank.tap(uuid)` (`K/fx/SpeedMasterBank.kt`) calls
  `clock.tapEstimate()` and `moveRunning`; `tempoWrite` refuses a follower. The rail and a surface
  send `speedMasters.tap`, the programmer `programmer.tapTempo` (a hold), MCP `set_bpm`, a script
  `tap`. `docs/fx-engineering.md` §"Speed masters" has the table of who moves what, and Blind's rule:
  a tap in Blind waits in `holds` until Blind is left.
- **Followers have no timer.** `MasterClock.driveTo` takes `1 + floor((leaderTick − 1) × num / den)`
  from the leader's tick callback and is monotonic.
- **Phase.** `K/fx/FxPhase.kt`: a beat FX's elapsed ticks are the master's count for a `FREE` FX and
  `ticks − anchorTick` for one with runs or an anchored start; `beatCycleTicks(division)` is
  `24 × cycle`, truncated to whole ticks; phase is `elapsed % ticksPerCycle`.
- **The one-tick lead.** The timer loop and `driveTo` fire `onBeat` when `(tick − 1) % 24 == 0`:
  ticks 1, 25, 49. A `FREE` FX's phase 0 is at ticks 0, 96, and `FxStart.anchorAt` (`K/fx/FxStart.kt`)
  rounds up to a multiple of 24. So an FX steps on tick 48 and the lamp fires on 49.
- **Steps.** A step FX names its list in frontmatter (`stepsFrom: colours` on Colour Cycle,
  `palettes` on Palette Steps, `slots` on Slot Steps); `Fx.stepCount` counts it. `stepsAt` in
  `K/fx/StepList.kt` splits the cycle into equal segments. The spread already counts in steps:
  `SpreadUnit.STEP` stores "each head later by *s* steps" and `FxInstance.planSteps` resolves the
  count at expansion (`docs/fx-engineering.md` §"The spread's shape").
- **Stored speed.** `cycle` (beats, or seconds for a wall-clock FX) on `look_fx`, `cue_ad_hoc_fx`
  and `palette_fx` (`K/models/cues.kt` and beside it), on `LookFxSpec`, `StoredFx`, `LookFxSettings`
  and every FX DTO. The editor shows it as Speed, `4 ÷ cycle` (`F/lib/fxSpeed.ts`, pinned to the
  desk by `src/test/resources/fx/fxSpeed.fixture.json`). `timing` beside it is *One cycle for*:
  `CYCLE`, or `HEAD`, which scales the cycle by the spread's slots.
- **A bar is four beats** in `CycleLength.ONE_BAR`, `FxStart.NEXT_BAR`'s 96 ticks and the editor's
  words. A speed master has no time signature.
- **Pause.** `FxEngine.pauseFx` flips `FxDynamics.isRunning`. Include of a live cue adopts its
  running instances (`adoptCueFxAsLocal`, `adoptIntoProgrammerLayer`), recording `AdoptedCueFx` (cue,
  stack, priority, source, key, settings). `CueHolds.handBackAdopted` is the one way back (Clear, a
  Release of its heads, a programmer layer dropping one): it aligns settings that differ and calls
  `FxEngine.returnAdoptedToCue`, which sheds the programmer's tags. `isRunning` is in neither.
- **Sync** writes `formatVersion` 60. The UV light plan's session 3 takes 61 when it runs, so each
  session here that bumps the format takes **the next free number when it runs**, and this plan
  never names one.

What other desks do is in the design record. In short: MagicQ, grandMA3 and Titan each set tempo
and beat phase on a tap, each with a tempo-only option and a separate resync; chases count per
step, a step a beat; no lighting desk researched has bars.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **A tap lands the beat** (Q1). Every tap that reaches a running clock moves its nearest beat boundary onto the tap, as well as setting the tempo once two taps give one. A single tap aligns on its own. |
| D2 | **The counter never goes back.** If the nearest boundary is ahead of the count, the clock catches up to it at once: at most 12 ticks, the size of burst the stall catch-up already makes. If it is behind, the clock waits: the ticks left in the beat are spread so the next boundary lands one beat after the tap. |
| D3 | **One door.** The alignment is `SpeedMasterBank.tap`'s, so the rail, a surface, MCP and a script all align. A follower takes it through its leader's ticks. A wall-clock FX has no beat and is untouched. |
| D4 | **A tap aligns only where its tempo runs** (Q6). A programmer hold's tap outside Blind moves the running clock and aligns. A tap in Blind waits with its tempo, and leaving Blind lands the tempo alone. |
| D5 | **Tempo only, per master.** `speed_masters.tap_sync`, on by default; off, a tap sets the tempo and keeps the beat where it was. Portable. |
| D6 | **Resync is its own control** (Q2). It restarts every beat FX on the master from the top of its cycle, on the press. A tap never restarts anything. A follower is resynced with its leader. A spent run stays spent. |
| D7 | **A beat event and an FX's phase 0 are one tick.** Session 1 reproduces the lead and removes it, on a leader and on a follower, for `FREE` and for the anchored starts. |
| D8 | **A step FX's speed counts per step.** `cycle_unit`, a `CycleUnit` beside `cycle`: `STEP` means `cycle` is beats a step (seconds a step on a wall-clock FX), and the desk resolves the cycle as `cycle × steps` at expansion, the count `planSteps` already asks for. `CYCLE` is the whole cycle, as today. |
| D9 | **Stored explicitly on a step FX.** A step FX's rows hold `STEP` or `CYCLE`; null there means "written before this plan" and is session 5's to rewrite. An FX with no steps holds null, and `STEP` on one is refused by name, as a `STEP` spread is. |
| D10 | **A new step FX is one beat a step.** Every door that starts or creates a step FX with no cycle named writes `STEP` and 1, as each writes a `STEP` spread of 1 today. A cycle sent with no unit is the whole cycle, as it always was. |
| D11 | **A step added or removed keeps the beat.** The cycle's length changes with the count; the swap keeps the step boundary on the master's grid, not the elapsed share of the old cycle. |
| D12 | **Per step and *One cycle for: Each head* do not combine** (Q5). The editor hides *One cycle for* while the speed counts by step; the write boundary refuses `STEP` with `timing: HEAD`. |
| D13 | **Every existing chase moves** (Q4, against the recommendation). A one-shot data step rewrites each stored step FX whose unit is null to `STEP` with `cycle ÷ steps`; the importer does the same to an archive's. A row on `timing: HEAD`, or whose step count is 0, becomes an explicit `CYCLE`. |
| D14 | **No bars and no time signature** (Q3). The editor and the chips say beats: a step FX "1 beat a colour", any other "4 beats a cycle". The slider, its snaps and the stored `cycle` do not change for an FX with no steps. *Next bar* stays 96 ticks and is renamed for what it is. |
| D15 | **A pause is the programmer's while it holds the FX.** `AdoptedCueFx` records whether the instance was running when Include took it, and `handBackAdopted` returns it to that. |

The plan adds three of its own:

- **P1 — A migrated chase plays as it did.** The resolved cycle of a `STEP` FX is
  `beatCycleTicks(cycle × steps)`, the same truncation as today's, so session 5 changes no tick of
  any stored FX's output. A test holds it for each row shape.
- **P2 — Nothing a tap does repeats a step.** D2's two arms only move forward or wait, so a Cut
  chase steps on the tap or holds; a run count never counts a cycle twice.
- **P3 — Stored data moves late.** Sessions 1 and 2 fix what Chris hit and store nothing. The first
  format bump is session 3's.

## 3. The model

### Where a tap puts the beat (D1, D2, D7)

After session 1 a beat boundary is one tick number `b` for the lamp and the FX alike. On a tap at
wall time `T`, with the clock's count `n` and the time since its last tick, the clock's position in
its beat is a fraction `p` in `[0, 1)`:

- `p < ½`, the boundary just went (the clock is ahead by `p` of a beat). **Wait:** emit no tick
  until the wall clock has made up `p`, by re-basing the loop's deadline so the `24 − ticksInto`
  ticks left in the beat end at `T + interval`.
- `p ≥ ½`, the boundary is coming (the clock is behind by `1 − p`). **Catch up:** emit the ticks to
  the boundary now, through the same path as the stall burst, so `onBeat` fires once and followers
  are driven, then re-base the deadline so the next beat ends at `T + interval`.

`interval` is the tapped tempo's beat where the tap gave one, else the running tempo's. The tap's
own `setBpm` is applied before the re-base. The alignment and the loop share the deadline, so it
moves under the clock's own synchronisation: the session reads how `nextAtMs` is owned today (a
local in the coroutine) and gives the tap a way to hand the loop a new deadline without a second
writer of `totalTicks`.

### Resync (D6)

A per-master **origin tick**, 0 at start, set to the master's count on a Resync. A beat FX's elapsed
ticks count from the later of the origin and its own anchor, so a `FREE` FX restarts on the press
and an anchored one re-anchors there. A follower's origin is set from its leader's Resync at the
mapped tick. A spent run is not woken; a paused FX restarts when resumed. The sampler
(`K/fx/FxSampler.kt`) reads the same origin, so a preview draws what the stage runs.

### Speed per step (D8 to D13)

```
resolvedCycle = cycle × steps      under STEP, steps ≥ 1
resolvedCycle = cycle              under CYCLE, or with no step count
ticksPerCycle = beatCycleTicks(resolvedCycle)
```

`steps` is `Fx.stepCount`, resolved where `planSteps` resolves it, and the plan cache is keyed on
the unit as it is on the spread's. A `STEP` FX with no count (a stored row whose type lost its
`stepsFrom`) runs as `CYCLE`, as a `STEP` spread does. A `STEP` cycle the editor writes is a whole
number of ticks a step, so the cycle is whole ticks for any count; a migrated one may not be, and
P1 keeps the truncation on the product so it plays the same.

The data step, per stored FX row whose type has `stepsFrom` and whose unit is null:

| Row | Becomes |
|---|---|
| `timing` `HEAD` | `CYCLE`, cycle unchanged |
| step count 0 | `CYCLE`, cycle unchanged |
| otherwise | `STEP`, `cycle ÷ steps` |

## 4. UX

On the page (`beat-timing-design/beat-timing.html`, §"Designs"):

- **The FX editor's Speed section on a step FX**: *Each colour* (the FX's own word: *Each palette*,
  *Each slot*) with chips ¼, ½, 1 beat, 2, 4 and a typed value; the readout says the step, the count
  and the cycle it comes to; *Count by: Step · Whole cycle* beneath. Chips elsewhere read
  `1 beat/step · M1`.
- **On any other FX**: *One cycle* in beats, the same slider.
- **The speed master card**: *Resync* beside *Tap*. The master's detail sheet gains *On tap: Tempo
  and beat · Tempo only*.

## 5. Implementation — six sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *Beat timing: session N —
title*. Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Two fixes | merged | `claude/sharp-einstein-g3eg0r` | [#516](https://github.com/cjcormack/lighting7/pull/516) | `e9e7162` |
| 2 | A tap lands the beat | merged | `claude/intelligent-davinci-9q9n23` | [#517](https://github.com/cjcormack/lighting7/pull/517) | `a633e65` |
| 3 | Resync and tempo only | merged | `claude/great-carson-1hq769` | [#518](https://github.com/cjcormack/lighting7/pull/518) | `627dd90` |
| 4 | Speed per step | merged | `claude/gracious-cerf-10vjrq` | [#519](https://github.com/cjcormack/lighting7/pull/519) | `a9d7be4` |
| 5 | Existing chases move | merged | `claude/affectionate-euler-sxsrcu` | [#520](https://github.com/cjcormack/lighting7/pull/520) | `0a11a18` |
| 6 | Beats, not bars | merged | `claude/festive-volta-i134qf` | [#522](https://github.com/cjcormack/lighting7/pull/522) | `1eaf45e` |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Two fixes

- **The pause (D15):** `AdoptedCueFx` gains the running state at adoption (`takeFromCue` in
  `K/fx/FxEngine.kt`); `CueHolds.handBackAdopted` returns the instance to it, through
  `FxEngine.resumeFx`'s path so coverage and the state update follow. `carryFrom` already carries
  `adoptedFrom` through an edit and a programmer restore. An FX paused on the cue before Include
  goes back paused.
- **The lead (D7):** first a failing test: a master's beat event and a Cut Colour Cycle's step on
  the same tick, for a `FREE` FX, for `NEXT_BEAT` and `NEXT_BAR`, and on a ½ follower. If it does not
  fail, the reading in §1 is wrong: say so in the PR, drop D7's fix and keep the test. Otherwise fix
  it in one place, `FxPhase`'s elapsed ticks and `FxStart.anchorAt`, or the clock's beat numbering,
  whichever leaves `driveTo`'s follower mapping and `SpeedMasterBankTest` alone; the sampler and
  `F/lib`'s phase preview follow the desk. *As run:* the lead reproduced (a ½ follower's chase stepped
  two leader ticks early), and the fix is the FX's origin, `FxPhase.ORIGIN_TICK`: the free count and
  `anchorAt` there, plus `FxEngine`'s two places that re-express a free count (`keepCycles`,
  `keepPlaceAcrossStart`) and `MasterClock.phaseForDivision`. The phase preview's beat ruler is
  `F/components/fxEditor/fxGraphModel.ts`'s `startBeatOf`, not `F/lib`.
- **Tests:** an `fx.*` test for Include, pause, then each of Clear, a Release of the heads and a
  programmer layer dropping the FX; the tick test above; `FxSamplerParityTest` still passes.
- **Docs:** `docs/fx-engineering.md` §"Phase Calculation" (the one tick) and the Include paragraph
  that names `adoptedFrom`.
- **Followups gate:** this touches the FX tick's phase arithmetic. Read `docs/plans/followups.md`'s
  index for an item gated on it and flag any that fires.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests
  'uk.me.cormack.lighting7.fx.*'`. No frontend change unless the phase preview moves, then
  `npm run check:quick`.

### Session 2 — A tap lands the beat

- **The clock (D1, D2, §3):** `MasterClock` gains the alignment and a clock it can be tested on
  (the timer reads `System.currentTimeMillis()` today; the tap needs the same source the loop uses).
  `tap()` and `tapEstimate()` take the tap's time.
- **The bank (D3, D4):** `SpeedMasterBank.tap` aligns when the tap moves the running clock, with or
  without an estimate; a hold's tap in Blind does not. A follower is still refused.
- **The lamp:** a catch-up crosses the boundary through the normal path, so `onBeat` fires on the
  tap; nothing new on the wire.
- *As run:* MCP has no tap: `set_bpm` is a typed tempo, so it sets the tempo alone, and D3's doors
  that align are the rail, a surface, a script and the programmer's hold (D4). The clock takes its
  time and timer context in its constructor (`nowSource`, `timerContext`) and the bank a `newClock`
  factory, which is how `TapAlignTest` runs on virtual time.
- **Tests:** `fx.*` on controlled time: a tap ahead waits and a tap behind catches up, to within a
  tick; the count never decreases; a Cut chase never repeats a step and a run count never counts
  twice (P2); a ½ follower's beat still lands on every second leader beat after an alignment; a
  Blind tap moves nothing; `SpeedMasterBankTest`'s long-run ratios still hold.
- **Docs:** `docs/fx-engineering.md` §"Speed masters" and §"Clock Resolution" (its sentence "a tempo
  change never resets the tick counter" stays true; a tap now moves the deadline);
  `docs/api-reference.md` and `docs/websocket-engineering.md` where they describe `speedMasters.tap`.
- **Followups gate:** `FU-SPEED-SURFACE-TAP-LED` and `FU-SPEED-SCRIPT-RAW-CLOCK` are about taps;
  read both and say in the PR whether either fires.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `fx.*` and for the
  packages that call the bank's tap (`routes.*`, `plugins.*`, `ai.*`, `midi.*` as the compile shows).
  `docs/testing-engineering.md` lists the tests that assert real elapsed time; a new one goes on
  controlled time, not that list.

### Session 3 — Resync and tempo only

- **Resync (D6, §3):** the origin tick on the bank's entry, read by `FxPhase`'s elapsed ticks and
  the sampler; `SpeedMasterBank.resync(uuid)`, a follower taking its leader's.
- **Doors:** the WS frame `speedMasters.resync { masterUuid? }`, both roles (a runtime gesture, as a
  tap is), with its row in `TraceSampling.WS_MESSAGES`; a surface binding beside
  `BindingTarget.SpeedMasterTap`; MCP on `set_bpm`; a script call beside `tap`.
- *As run:* the origin lives on the clock (`MasterClock.originTick`), not the bank's entry, and each
  `ClockTick` carries the origin it counts from, so a pass reads the two together. §3's "the master's
  count" became its beat event nearest the press: the count would put a phase 0 between beat lamps
  (D7), and the nearest beat takes a press just ahead of the downbeat as meant for it (the old origin
  runs until the count reaches the new). A follower's origin is its own beat nearest the tick its
  leader's maps onto, for the same reason, and a follower's own Resync is refused naming its leader.
  An unmoved origin never clamps an anchor, so an FX anchored before the clock's first tick counts as
  it did. §3's "re-anchors there" holds for an FX already counting; a `NEXT_` start still waiting
  takes the new grid's next boundary, and an FX moved onto a master resynced since keeps its count. A
  spent run keeps the origin it ran out under. The surface binding is the function `Does.Resync`: bindings are `Does` now, not
  `BindingTarget`.
- **Tempo only (D5):** `speed_masters.tap_sync`, the DTO and `validateSpeedMasterSettings`, the
  exporter and importer, `RichProjectFixture` with it off on one master. Sync takes the next free
  `formatVersion`, with `minReader` beside it as §"Version 60" moved it: an older desk would import
  the master without the field and push it away.
- *As run:* `validateSpeedMasterSettings` has no part in it (it checks family and follow, and any
  boolean is a valid `tapSync`); the PUT refuses a non-boolean `SPEED_MASTER_INVALID` where it parses
  the body. The next free number was 61.
- **Frontend:** *Resync* on the rail card, the master's sheet and the phone runner where *Tap* is;
  *On tap* in the sheet.
- **Tests:** `fx.*` (every beat FX on the master at phase 0 on the press, a spent run not woken, a
  follower resynced); the WS and MIDI doors; `ProjectRoundTripTest` and the clone test; the format
  guard; the card's and the sheet's tests.
- **Docs:** `docs/fx-engineering.md` §"Speed masters"; `docs/sync-engineering.md` §"Version N";
  `docs/api-reference.md`, `docs/websocket-engineering.md`, `docs/mcp-engineering.md`,
  `docs/midi-control-surface-engineering.md`; a `docs/glossary.md` row for *Resync*.
- **Followups gate:** a new WS command; the index's auth and WS items.
- **Checks:** the full `./gradlew test` locally, since `formatVersion` moves; `npm run check:quick`
  in `frontend/`.

### Session 4 — Speed per step

- **The field (D8, D9):** `CycleUnit` and `cycle_unit` on `look_fx`, `cue_ad_hoc_fx` and
  `palette_fx`, nullable; on `FxDynamics` or beside `cycle` on the instance, whichever `updateFx`'s
  swap needs; `LookFxSpec`, `StoredFx`, `LookFxSettings` (so Record, Include, Update and the
  Timeline's `comparableFxSettings` keep it); every home `spread_unit` has, found by reading its.
- **The engine (§3):** the resolved cycle in `FxPhase`, the plan cache's key, `FxSampler`.
- **The swap (D11):** a colour-list edit under `STEP` keeps the step boundary on the grid;
  `keepCycles` and `glideGridCycles` are the code to read.
- **The wire:** every FX DTO, `POST /fx/add`, `PUT /fx/{id}`, `updateFx`, `POST /programmer/fx`, the
  group route, MCP's FX schemas and reads; the default (D10) at each creating door, beside
  `requestedSpreadShape`; the refusals (D9, D12) in `FxSpecCoercion.Strict`, lenient on spawn.
- **Sync:** the DTOs, exporter and importer, `RichProjectFixture` with a `STEP` chase at a
  non-default step; the next free `formatVersion` and `minReader`.
- **Frontend:** the Speed section for a step FX (§4), *Count by*, the chips and summaries
  (`F/components/fx/FxFields.tsx`, `FxSummary.tsx`, `useCycleSeconds.ts`, the busk pad faces, the
  palette editor); `F/lib/fxSpeed.ts` and the shared fixture gain the per-step words and arithmetic;
  *One cycle for* hidden under `STEP`; the picker, a cue's draft FX and a new FX palette write the
  default.
- **Tests:** `fx.*` (a `STEP` chase steps on the beat at 2, 3, 4 and 5 colours; adding a colour
  keeps the boundary; the refusals); `FxSpeedPhaseTest` and `fxSpeed.test.ts` on the shared fixture;
  the round-trip and clone tests; the editor's tests.
- **Docs:** `docs/fx-engineering.md` §"Cycle Lengths" and a new §"Speed per step";
  `docs/sync-engineering.md` §"Version N"; `docs/api-reference.md`; `docs/mcp-engineering.md`.
- **Checks:** the full `./gradlew test` and `npm run check` locally: a format bump and a change
  across packages.
- *As run:* the unit is on `FxTiming`, beside `cycle`, not `FxDynamics`: `updateFx` already swaps an
  instance whose timing moved, so the plan cache needed no new key (its offsets are shares of the
  cycle, which the unit does not move), and every phase reads `FxInstance.runCycle`. Null stays
  distinct from `CYCLE` at runtime, so Record writes a pre-plan row back null for session 5 to find.
  On `PUT /fx/{id}` a unit sent alone keeps the cycle that runs, and a cycle sent alone is the whole
  cycle (D10's rule), so the editor sends the unit with every cycle; a surface's *FX speed* reads and sets
  the whole cycle that runs (`runCycle`), writing a `STEP` FX's step as that cycle ÷ its steps and
  keeping the unit, so a new chase reads ×1 and a mixed selection moves together over ×¼–×4; a busk or AI press's cycle override is a whole cycle's beats and moves a
  step FX to `CYCLE`. Scripts' `FxTiming()` keeps `CYCLE`: a script names its own cycle. The next free
  number was 62. D10's "no cycle named" is the request's: no door reads a step type's `defaultCycle`
  (no built-in step FX declares one, so it is the one-bar default), and the picker's `newFxSpeed`
  follows `requestedCycle` and MCP's `parseFxTiming`; a picker preset's cycle is named, so it starts as
  `CYCLE` until session 5 gives presets their unit. A unit moved without a cycle across a type swap
  that also moves the clock (Own tempo ↔ Natural) is converted as a kept cycle is
  (`FxEdit.newTimingKeepsCycle`). Null and `CYCLE` are distinct at runtime but compare as one
  (`CycleUnit.comparable`: a GO's reconcile, `CueHolds` and the Timeline), and a GO sends `STEP` with
  its cycle and `CYCLE` as a cycle alone, so a null row stays null. *One cycle for: Each head* is
  skipped only where `STEP` resolves (`CycleUnit.perStep`: at least one step). "Every FX DTO" took in
  the Layers board's `KeyStackLayerDto`.

### Session 5 — Existing chases move

Read `docs/database-engineering.md` before anything else: this is a numbered one-shot data step.

- **The step (D13, §3):** a new one-shot step in `PRAGMA user_version` (`SCHEMA_USER_VERSION` moves
  in `K/state/MigrationSupport.kt`), over the three FX homes in every project. The step count is the
  FX's own (`FxRegistry.steps` over the stored parameters), not a count of commas.
- **Venue versions.** A published `VENUE_VERSION` is read-only. Read how `TerminologyMigration.kt`
  treated frozen rows and do the same; say which in the PR.
- **The importer:** an archive's step FX with no unit takes the same rewrite on read, whatever its
  format, so a restore of an old snapshot and a pull from an older desk land migrated.
  `sync/LegacyNames.kt` is where old spellings are read.
- **The presets:** each built-in step FX's frontmatter presets say their unit (Colour Fade's two
  colours over four beats is two beats a step); a project's FX definition declares no `stepsFrom`
  and is untouched.
- **The fixture:** a new frozen `src/test/resources/db/pre-*.sql`, written once, as the earlier
  steps'. Never regenerate an existing one.
- **Tests (P1):** for each row shape (2 to 5 steps, a cycle that does not divide into whole ticks, a
  `HEAD` row, an empty list, Palette Steps and Slot Steps), the FX's phase at every tick of two
  cycles is the same before and after; the step runs once; an old archive imports migrated; a
  snapshot restore's review compares in today's format.
- **Docs:** `docs/database-engineering.md` (the step's row); `docs/sync-engineering.md` (the
  importer's rewrite); `docs/fx-engineering.md` §"Speed per step".
- **Checks:** the full `./gradlew test` locally: a schema migration.
- *As run:* step 19 (`K/state/CycleUnitMigration.kt`). The step runs in `State.openDatabase`, before
  the show builds its `FxRegistry`, and `FxRegistry.steps` is a yes/no, so the count is
  `K/fx/StoredSteps.kt`'s: the built-in's frontmatter (`stepsFrom`, the schema, `attributeDefaults`,
  no compile) over the stored parameters through `TypedParams.stepCount`, Palette Steps counting the
  palettes `PaletteSource` would take, from every palette in the database; `StoredStepsTest` holds it to
  `Fx.stepCount`. The rewrite is `K/state/CycleUnitConversion.kt`, which the step and the importer share
  (the rule itself `LegacyNames.perStepCycle`); the importer runs it over the project once every record
  is written, as `convertPaletteLayers` runs, not per record in `LegacyNames`: looks import before the
  palettes a Palette Steps FX names. An FX a project's definitions take, or one a script registers, has
  no `stepsFrom` the step can see and keeps its null. Venue versions: `TerminologyMigration` (and steps
  7, 8 and 12) rewrote frozen rows in place, so step 19 does too. P1 holds tick for tick on the master;
  on Own tempo the cycle is a double and the phase can differ by its rounding (within 1e-9 in the
  test). The presets: the loader refuses a step FX's preset cycle with no `cycleUnit`, and a unit on an
  FX with no steps or with no cycle; Colour Fade is `cycle: 2.0, cycleUnit: STEP`, and the picker's
  `newFxSpeed` takes the preset's unit, as does its type swap (`presetDefaults` and `swappedTiming` carry
  it, and the swap sends it with the cycle). The v52 and v54 frozen archives now re-export with their
  chases per step. Three corrections. A project's FX definition *can* declare `stepsFrom`
  (`fxDefinitionScriptDef`'s `registerFx` takes it); its steps are counted only by compiling it, so its
  rows keep their null, which runs as the whole cycle. Session 4's "Scripts' `FxTiming()` keeps `CYCLE`"
  was wrong: `FxTiming`'s unit defaults to null, so a script's step FX ran with none and Record wrote it
  back null, which the ungated importer rewrite would then have moved on a restore review or pull of an
  unchanged project; `CycleUnit.toStored` now stores a step FX's null as `CYCLE`, which it runs as, so the
  desk writes no new null. Palettes share a uuid (kept-uuid copies), so a Palette Steps count reads the
  first by id, the copy `loadPaletteSnapshot` finds.

### Session 6 — Beats, not bars

- **Words (D14):** an FX with no steps reads *One cycle: 4 beats* in the editor, its chips and
  summaries; `×` leaves the labels and stays the slider's scale. *Next bar* is renamed (*Next 4th
  beat*, or the word the glossary settles on); the readout's "1 bar" goes. `F/lib/fxSpeed.ts`'s words
  and the shared fixture move together.
- **MCP:** the FX tools' descriptions and `describe_rig`'s FX lines say beats.
- **The glossary:** rows for *Speed* and the new start's name; `GlossaryVocabularyTest` and
  `glossary.test.ts` hold the label tables to them.
- **No stored or wire change.** `NEXT_BAR` keeps its stored name.
- **Tests:** `fxSpeed.test.ts`, `FxSpeedPhaseTest`, the glossary tests, the editor's label tests.
- **Docs:** `docs/fx-engineering.md` §"Cycle Lengths", `docs/glossary.md`, `docs/mcp-engineering.md`.
- **Checks:** `npm run check:quick` in `frontend/`; `./gradlew test --tests` for `fx.*`, `ai.*` and
  the glossary test's package.
- *As run:* a chip says `4 beats/cycle`, beside session 4's `1 beat/step`, and the readout
  `4 beats a cycle · 2 s at 120 BPM` on every cycle, not only a power of two (beats can say ×5's 19
  ticks, `0.79 beat`; bars could not). A wall-clock FX has no beat (D3), so its readout says seconds
  alone, and its chip `4 s/cycle at 120 BPM` (`0.5 s/step at 120 BPM` per step): a rate master scales
  the stored seconds by `bpm ÷ 120`, most chips' callers do not know its tempo, and one rule for all of
  them is that a wall-clock chip names the tempo its seconds hold at and never scales; the readout and
  a chip's hover give the seconds that run. The slider's row is labelled *One cycle*, as the per-step
  row is *Each colour*; its snaps, its typed value and a surface's *FX speed* keep × as the scale. The graph's window
  chips are *8 beats* and *32 beats*; its beat ruler still numbers groups of four (`2.3`), which is a
  ruler and not a speed. *Next bar* is *Next 4th beat*. `describe_rig`'s running FX already said
  `beat=`; its key concepts and the FX tools' descriptions were what said bars. The glossary needed no
  new row: the Speed and Starts rows took the words, *Next bar* under *Was*. `CycleUnit.kt`'s KDoc
  said a step FX's null unit was written before the unit existed; database step 19 gave those a unit,
  and the null left is a project's definition's, whose steps only a compile counts, or a script's
  `FxTiming` (which names no unit, and `toStored` writes as `CYCLE`).

## 6. Migration

- **Session 3:** one additive column, created by `createMissingTablesAndColumns`; an older archive
  reads with `tap_sync` on.
- **Session 4:** one additive column on three tables. Until session 5, a step FX's null unit runs
  as the whole cycle, which is what it was.
- **Session 5:** the one-shot step and the importer's rewrite, both exact (P1). A desk that has not
  taken session 5 and pulls a migrated show is refused by `minReader`, session 4's.

## 7. Explicitly out of scope

- A time signature or beats-per-bar on a speed master (Q3). Nothing here prevents adding one.
- The first tap of a run restarting cycles (Q2's alternative).
- A nudge control, as Titan's Edge Sync.
- A multiplier kept or reset on tap; ×½ and ×2 stay tempo writes with no factor kept.
- Audio beat detection, Ableton Link and MIDI clock in.
- Aligning a wall-clock FX, Own tempo included, to a tap.
- An LED on a surface's tap button (`FU-SPEED-SURFACE-TAP-LED`).

## 8. Follow-ups

Sessions 1 to 4 touch the FX tick's phase arithmetic and session 3 adds a WS command; each names its
followups gate. File a follow-up for a nudge control only if Chris asks for one after using D1 on
the rig. Add `docs/plans/manual-validation.md` rows in sessions 2 and 3: tapping along to a track on
SM1 with a Cut chase, and Resync on the downbeat.

## 9. Verification

- **Session 1:** Include the live cue, pause an FX, Clear: it runs. A Cut chase and SM1's beat lamp
  change together.
- **Session 2:** Chris taps SM1 along to a song and a two-colour Cut chase changes on his taps from
  the first one. A single tap with the tempo right moves the beat onto it.
- **Session 3:** Resync on the downbeat puts a four-beat chase's first colour on beat 1. With *Tempo
  only*, a tap changes the rate and the chase keeps its place.
- **Session 4:** a new Colour Cycle with three colours changes every beat; a fourth colour added
  live still changes every beat.
- **Session 5:** every chase in the pantomime's show file plays as it did the day before, and its
  editor reads in beats a step.
- **Session 6:** no label in the FX editor, the chips or MCP's reads says "bar" or "×".
