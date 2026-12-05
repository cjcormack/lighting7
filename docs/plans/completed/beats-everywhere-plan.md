# Beats everywhere: every FX's speed counts in beats, and the last bar-shaped corners go

> **Document status: DONE, 2026-12-05 — sessions 1–4 merged.** Planned 2026-12-05. Written from a survey of what the
> [beat-timing plan](beat-timing-plan.md) left counting in bars, with Chris's answers to ten
> questions put to him that day (§2, "Questions asked"). Four sessions, each one PR, each stacked on the
> one before while that one is unmerged, each run by `/next-session` (§5). There is no design page: the
> questions and answers below are the record.

## 1. Context

The beat-timing plan moved the three step FX (Colour Cycle, Palette Steps, Slot Steps) to beats a step,
with *Count by: Step · Whole cycle*, migrated every stored chase, and made every label say beats. It
kept the × scale underneath every other FX (its D14), so the survey found four places still shaped by a
four-beat bar.

What the code says, read at `6bcd742`. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`, `F/` is
`frontend/src`.

- **The × slider.** Every FX without steps (Wave and its presets, Flicker, Lightning Strike, Colour
  Strobe, Colour Flicker, Rainbow Cycle, Path, Stage Path, and the legacy Colour Fade and Colour Wave)
  sets its speed with the *One cycle* slider in `F/components/fx/FxFields.tsx` (`SpeedSlider`). Its
  scale is `speedOf = 4 ÷ cycle` on a beat FX and `2 ÷ cycle` on a wall-clock one (`F/lib/fxSpeed.ts`,
  `K/fx/FxSpeed.kt`, pinned together by `src/test/resources/fx/fxSpeed.fixture.json`). Its snaps are
  labelled ×¼ to ×4 and its typed value is a ×, so typing `2` gives two beats a cycle, while the step
  FX's `StepSpeed` beside it has chips ¼, ½, 1, 2 and 4 that are beats. The graph's speed handle
  (`F/components/fxEditor/fxGraphHandles.ts`, `snapCycle`) snaps to powers of two of ×.
  Candle Flicker and Fluorescent Flicker are `ownPace` and have no Speed.
- **Head chases.** Wave's *Chase* preset (Square, `widthUnit: HEAD`) is on for one head's share of a
  whole cycle, so a head added makes every head shorter: the step FX's old problem, on heads. Per-head
  counting exists already as `timing: HEAD` (`effectiveCycle = cycle × distinctSlots`,
  `docs/fx-engineering.md` §"Timing"), shown as *One cycle for: All heads · Each head*
  (`FxFields.tsx`, `showTiming`), a second control beside *Count by* that beat-timing's D12 keeps apart
  from `cycleUnit: STEP`. `K/ai/RigBriefing.kt` describes `HEAD` as "each step takes one cycle", which
  is the step count's rule, not the slot count's. Presets cannot name `timing`
  (`FxFileLoader.PRESET_KEYS`). `FU-FX-PER-STEP-TIMING` in `docs/plans/followups.md` is still open
  though beat-timing session 4 delivered its per-step half.
- **Surfaces.** A surface's *FX speed* (`K/midi/SelectionFxSpeed.kt`) works on the Speed of the whole
  cycle that runs. A fader sets ×¼ to ×4 (`FxSpeed.faderSpeed`), 16 to 1 beats a whole cycle, and on a
  step FX writes `whole ÷ steps`, so a three-colour chase lands on per-step values such as ⅔ beat that
  no chip offers. The feedback words (`surfaceSpeedWords`) say ×.
- **Scripts.** `K/fx/CycleLength.kt` names `ONE_BAR` and `TWO_BARS`, which the script guides
  (`K/ai/ProjectScriptGuide.kt`) and the KDoc examples (`K/fx/FxExtensions.kt`,
  `K/fx/group/GroupFxExtensions.kt`, `K/scripts/fxApplicationScriptDef.kt`) teach. The desk's own code
  uses `ONE_BAR` as the default cycle (`FxRegistry`, `FxFileLoader`, `routes/lightFx.kt`,
  `routes/lightGroups.kt`, `ai/AiTools.kt`, `ai/RigBriefing.kt`) and for `FxStart.NEXT_BAR`'s 96 ticks.
  `FxTiming(cycle = CycleLength.ONE_BEAT)` (`K/fx/FxInstance.kt`) is every script apply extension's
  default, so a script's FX with no cycle runs one beat a cycle where the desk's picker starts four,
  and a script's step FX runs one beat for the whole list rather than one beat a step. No guide mentions
  `cycleUnit`.
- **Legacy colour FX.** Colour Wave and Colour Fade stay registered with `legacy: true` because
  fx-settings plan P3 refused their mapping onto Colour Cycle: Colour Cycle draws each a DMX step apart
  at a few phases (`docs/fx-engineering.md` §"Path, Colour Cycle and the renamed parameters",
  `src/test/kotlin/.../fx/LegacyEquivalenceTest.kt`). Colour Fade bounces by default
  (`defaultDirection: BOUNCE`, `defaultCycle: 2.0`). `RichProjectFixture` holds a Colour Wave
  (`testsupport/RichProjectFixture.kt` near line 789) and `ProjectRoundTripTest` asserts it.
- **Kept on purpose.** `FxStart.NEXT_BAR` (shown as *Next 4th beat*) is stored and on the wire, and
  stays.

Sync writes `formatVersion` 62. The UV light plan may take the next number first, so a session here that
bumps the format takes **the next free number when it runs**, and this plan names none.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **Beats only on an FX without steps** (Q1). The editor's *One cycle* row has chips ¼, ½, 1, 2, 4, 8 and 16 beats, a typed value in beats, and the log slider kept for dragging, labelled in beats. × leaves every label in the editor and the graph. |
| D2 | **Seconds the same way on a wall-clock FX.** Chips and the typed value in seconds, as its readout already says. |
| D3 | **× stays as a step, not a word.** An arrow key and an encoder detent still move a quarter of an octave (`stepSpeed`), stopping at each power of two. Nothing shows the multiplier. |
| D4 | **Count by: Head** (Q3, Q7). One *Count by* control on every FX the editor asks *One cycle for* today: *Head · Whole cycle*. A step FX keeps *Each colour · Whole cycle* (its own word) and is never offered Head (beat-timing D12). *Head* writes the stored `timing: HEAD`; `cycleUnit` and `timing` stay two fields, and nothing stored or on the wire changes. *One cycle for* goes. |
| D5 | **Under Head the speed is beats a head**: the step speed's chips and typed value (*Each head: 1 beat*), and a readout that names the head count where the editor knows it. Moving between Head and Whole cycle keeps the cycle that runs. |
| D6 | **New head chases only** (Q2). Wave's *Chase* preset starts at `timing: HEAD`, one beat a head. Stored chases keep their timing: the slot count depends on the selection and the spread, so no step could know it. |
| D7 | **A preset may name `timing`.** The loader refuses `timing` beside `cycleUnit` (D12) and `timing` with no `cycle`. |
| D8 | **A surface fader works in the FX's own count** (Q4). Per step or per head: ¼ to 4 beats a step, sticking at the chips. Otherwise 1 to 16 beats a cycle, sticking at powers of two. Seconds on a wall-clock FX: ¼ to 4 s a step, ½ to 8 s a cycle. An encoder moves each FX's own stored cycle a quarter of an octave a detent. The feedback says beats (or seconds). |
| D9 | **Beat names in the script API** (Q6). `CycleLength.FOUR_BEATS` and `EIGHT_BEATS`; `ONE_BAR` and `TWO_BARS` stay as plain aliases so stored scripts compile. The desk's own code and every guide use the new names. |
| D10 | **A script's FX with no cycle takes the desk's rule** (Q5, Q9). An `FxTiming` that names no cycle resolves where the script applies it, as the add routes do: the FX's `defaultCycle` (four beats unless its frontmatter names one), or one beat a step on a step FX (beat-timing D10). A stored script that names no cycle changes speed: accepted. |
| D11 | **Colour Wave and Colour Fade move onto Colour Cycle** (Q8). Every stored row whose Colour Cycle form is within one DMX step of it, on every channel at every tick, is rewritten to Colour Cycle with Step counting. Fx-settings P3's "equal" is relaxed to "within one DMX step" for these two FX only. |
| D12 | **A row that does not map stays legacy** (Q10): Colour Fade on Forward or Backward (a ramp and a snap back, which Colour Cycle cannot draw), Colour Fade with an odd run count, and any shape D11's test refuses. Both FX stay registered and hidden from the picker. |

The plan adds three of its own:

- **P1 — Nothing stored moves until session 4.** Sessions 1 and 2 change words and controls; session 3
  changes what a script's FX runs at only where the script names no cycle, and what a surface writes.
  No `formatVersion` moves in sessions 1 to 3.
- **P2 — A converted row plays within one DMX step.** Session 4's test runs the legacy script and its
  Colour Cycle form side by side for every row shape it converts; a shape outside one step on any
  channel stays legacy and the test names it.
- **P3 — One rule for a new FX's cycle.** The default the add routes use (`requestedCycle` in
  `routes/lightFx.kt`), MCP's (`AiTools.kt`) and session 3's script default are one function, so the
  three cannot drift.

### Questions asked

Chris answered these on 2026-12-05. *(R)* marks the recommended answer.

| Q | Question | Answer |
|---|---|---|
| Q1 | What should the speed control on an FX without steps become? | Beats only: chips, typed beats, slider labelled in beats *(R)* |
| Q2 | Should head chases count per head? | New ones only: the Chase preset and new FX; stored chases stay *(R)* |
| Q3 | How do `timing: HEAD` and `cycleUnit` come together? | One *Count by* control, two stored fields, no format bump *(R)* |
| Q4 | What should a surface fader do? | Work in the FX's own count *(R)* |
| Q5 | Should a script's `FxTiming` default move from one beat to four? | Yes, change it |
| Q6 | What happens to `ONE_BAR` and `TWO_BARS`? | Add beat names, keep the old ones as aliases *(R)* |
| Q7 | Where is *Count by: Head* offered? | Wherever *One cycle for* is today *(R)* |
| Q8 | Do the legacy Colour Fade and Colour Wave convert to Colour Cycle? | Yes, accepting the one-DMX-step difference |
| Q9 | Does the script default follow the desk's whole rule or a flat four beats? | The desk's whole rule *(R)* |
| Q10 | What happens to legacy rows with no Colour Cycle equivalent? | They stay on the legacy FX *(R)* |

## 3. The model

### The speed rows (D1 to D5)

```
Count by      Speed row         Stored              Runs
Whole cycle   One cycle: 4      cycle               cycle
Each colour   Each colour: 1    cycle, STEP         cycle × steps
Head          Each head: 1      cycle, timing HEAD  cycle × distinctSlots
```

Every row writes whole ticks (24 a beat), as `cycleOf` and `stepCycleOf` do today. The slider's track
keeps its range (64 beats to ¼ beat, right still faster) and the typed value its limits (⅛ to 2048
beats). The fixture keeps pinning the rules both sides compute; labels are the client's alone.

### The fader (D8)

A fader position stands for a cycle in the FX's own count, on a log scale between the ends D8 names, so
mid-travel is one beat a step on a chase and four beats a cycle on a wave. Every FX under the
selection takes the position in its own count. Soft takeover reads the lead FX's position in its own
count, as it reads its Speed today.

### Legacy rows (D11, D12)

Proven by session 4's `LegacyEquivalenceTest` on 1, 3 and 8 heads, every Order, Direction and timing, six
spread, offset and run settings, and Segments, Wings and Parts. `C` is the stored cycle (beats), `f` the stored
phase offset. The rule is `LegacyNames.legacyColourMove`.

| Stored | Becomes |
|---|---|
| Colour Fade, `BOUNCE`, even or no runs | Colour Cycle, `colours: from,to`, `between: FADE`, `fade: 1`, `STEP` at `C`, `FORWARD`; offset `(f mod 2) ÷ 2`; spread and runs ÷ 2 |
| Colour Fade, `BOUNCE`, `timing: HEAD` | as above but `CYCLE` at `2C` (STEP refuses HEAD) |
| Colour Wave, `FORWARD` | Colour Cycle, `colours: A,B`, `between: SMOOTH`, `STEP` at `C ÷ 2` (`CYCLE` at `C` on `HEAD`); offset `f + ¼` mod 1 |
| Colour Wave, `BACKWARD` | as above, offset `f − ¼` mod 1 |
| Colour Fade, `FORWARD` or `BACKWARD`, or odd runs | stays Colour Fade |
| Colour Fade under the Ping-pong Order | stays: the Order's triangle sweeps each cycle, not the doubled one (the test refused it) |
| Colour Fade whose cycle's ticks do not double (`beatCycleTicks(2C) ≠ 2 × beatCycleTicks(C)`, e.g. 1.03) | stays: the doubled cycle runs a tick off |
| Colour Fade, `timing: HEAD`, whose cycle is not whole ticks (`24C` not whole, e.g. 1.01) | stays: Head multiplies the cycle by its heads before the floor, so on three heads the old bounce runs 2 × 72 ticks and `2C` runs 145 |
| Colour Wave, `BOUNCE` | stays: it mirrors the sine every other cycle, which Smooth, symmetric, cannot (the test refused it) |
| Either, a spread counted in steps, or a colour naming a palette (`pal:`), or an unknown Direction or Order | stays: Colour Cycle's list holds literal colours only, and the FX has no steps to count |

Each colour moves as the old FX read it (a blank one at its old default, a name or a malformed hex as the colour it
landed); every other parameter goes. At a tick exactly on a cycle's turn or a run's end the old Bounce reads its phase
and its cycle count either side of the turn and lands the far end for one tick, so the test accepts either FX matching
the other read 1e-9 of a cycle either side there.

A project FX definition that takes the id keeps its rows, as every `LegacyNames` rewrite does. *As built:* a
row also stays where its project's definition takes the `ColourCycle` id, which `registerUserFx` registers over
the built-in, so the moved row would run the show's script.

## 4. UX

- **FX editor, an FX without steps:** *Speed* shows *One cycle* with chips ¼ … 16 beats, a typed cell,
  the slider labelled in beats, and the readout as today (*4 beats a cycle · 2 s at 120 BPM*).
- **FX editor, an FX spread over heads:** *Count by: Head · Whole cycle* beneath the speed row, where
  *One cycle for* was. Under Head: *Each head* with the step chips, readout *1 beat a head · 6 heads,
  6 beats a cycle · …*; where the shape puts heads in shared places it names both, *1 beat a head ·
  8 heads in 4 places, 4 beats a cycle · …*.
- **Chips and summaries:** `1 beat/head · M1` beside today's `1 beat/step` and `4 beats/cycle`.
- **Surface feedback:** *4 beats*, *1 beat a step*, *about 1.2 beats*, *16 beats or slower*.

## 5. Implementation — four sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *Beats everywhere: session N —
title*. Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Beats on the slider | merged | `claude/exciting-heisenberg-lb0mfy` | [#528](https://github.com/cjcormack/lighting7/pull/528) | `1256ffb9` |
| 2 | Count by head | merged | `claude/vigilant-johnson-gx6arw` | [#530](https://github.com/cjcormack/lighting7/pull/530) | `49e815f3` |
| 3 | Surfaces and scripts | merged | `claude/brave-davinci-jsgcle` | [#533](https://github.com/cjcormack/lighting7/pull/533) | `f1eb7a3c` |
| 4 | Legacy colour FX move | merged | `claude/focused-turing-p65hgz` | [#535](https://github.com/cjcormack/lighting7/pull/535) | `bc76d99c` |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Beats on the slider

- **The row (D1, D2):** `SpeedSlider` in `F/components/fx/FxFields.tsx` becomes the beats row: chips
  ¼, ½, 1, 2, 4, 8 and 16 (seconds on a wall-clock FX), a typed cell that reads beats (`2`, `½`, `1/3`,
  `2 beats`) and writes whole ticks, and the slider with its snaps labelled in beats. The step speed's
  `speedLabel(n).slice(1)` becomes the same beats label.
- **`F/lib/fxSpeed.ts`:** a beats label and parser beside `stepCycleOf`; the whole-cycle chips; the
  slider's snaps in beats. `speedLabel` and `parseSpeed` leave the editor (session 3 retires the
  surface's use); `stepSpeed` stays as D3's step. *As shipped:* nothing read `parseSpeed` but the editor,
  so it went here, replaced by `parseLength`.
- **The graph (D1):** `snapCycle` snaps to the chips, and the handle's title says beats.
- **Everywhere else in the editor:** grep `F/` for `speedLabel`, `parseSpeed`, `LABELLED_SNAPS` and
  `×` in FX labels; none may show × after this session (`AppliedFxTable.tsx`'s own `speedLabel` already
  says beats and only needs its name checked).
- **Nothing on the desk changes** unless the shared fixture does; if it does, `FxSpeedPhaseTest` reads
  it.
- **Tests:** `fxSpeed.test.ts` (labels, parser, chips, whole ticks), `FxFields.test.tsx` (the row on a
  beat and a wall-clock FX, a typed triplet), the graph handle's tests, `glossary.test.ts`.
- **Docs:** `docs/fx-engineering.md` §"Cycle Lengths" (the slider paragraph); `frontend/docs/ui-programmer.md`;
  `docs/glossary.md`'s *Speed* row (× is no longer the slider's scale).
- **Checks:** `npm run check:quick` in `frontend/`. If the fixture changes, `./gradlew compileTestKotlin`
  and `./gradlew test --tests 'uk.me.cormack.lighting7.fx.*'`.

### Session 2 — Count by head

- **The control (D4, D5):** in `FxFields.tsx`, *Count by* is shown wherever `showTiming` shows *One
  cycle for* today, as *Head · Whole cycle*, writing `timing`; a step FX keeps its own *Count by* and is
  never offered Head. Under Head the speed row is `StepSpeed` with the word *head*. A move between the
  two keeps the running cycle (`cycle × slots`), as `cycleInUnit` does for steps. Find where the editor
  can learn the distinct slot count after Order, Segments, Wings and Parts (the graph model's rows and
  `spreadShareOf` are the first places to read); where no count is known (a palette, a cue draft with no
  heads) the readout leaves the count out. The *One cycle for* row and its summary words go.
  *As shipped:* a step FX's own *Count by* reads *Step · Whole cycle*, as it did; *Each colour* is its
  speed row's word, not the control's (D4 named the row's). The slot count is `headSlotsOf`
  (`F/lib/spreadShape.ts`), the slots `spreadOffsets` already gives after the Order and the shape; a
  move from a count the editor does not know keeps the cycle as written. A step FX stored on `CYCLE`
  with `timing: HEAD` is offered Head beside its own two, so it can be moved off it. The definition
  sheet's *One cycle for* (`EditFxDefinitionSheet.tsx`) became *Count by* too, so one word names it;
  it is not asked of a definition whose library entry has steps (`stepsFrom`) unless one is stored on
  Head, and a definition not yet compiled, whose steps the sheet cannot know, is asked it. Under Head
  the readout names the heads, and the places they share where the shape makes those fewer
  (`perHeadReadout`: *8 heads in 4 places, 4 beats a cycle*), and every seconds hover says *a head*.
- **Chips and summaries:** `1 beat/head · M1` wherever `1 beat/step` is drawn (`fxLabels.ts`,
  `FxSummary.tsx`, the busk pad faces, `CellFxLens.tsx`); the graph handle under Head.
- **Presets (D6, D7):** `FxFileLoader.PRESET_KEYS` gains `timing`, `parsePreset` reads it, and the
  loader refuses it beside `cycleUnit` or without `cycle`. `FxPreset` and the library's presets carry
  it; every door that applies a preset carries it (`presetDefaults` and `swappedTiming`, read from
  `F/lib/fxTiming.ts`, `F/components/fx/FxPicker.tsx`, `F/components/fx/fxEditorModel.ts` and
  `F/components/templates/PaletteEditor.tsx`; grep `FxPreset` for the desk's).
  Wave's *Chase* becomes `timing: HEAD`, `cycle: 1.0`.
  *As shipped:* only the picker applies a preset. `fxEditorModel.ts` and `PaletteEditor.tsx` swap types
  through `swappedTiming` with library entries, which name no `timing`, so a swap there leaves it
  where it stood. The layer stack's chips say */head* because `KeyStackLayerDto` now carries `timing`.
  The picker remembers the preset it started only while it is open, so a swap from a running FX it
  does not remember reads a head preset off the FX's stored timing, cycle and attribute
  (`headPresetOf`), and a reopened Chase swapped for another type counts the whole cycle again.
- **MCP:** `RigBriefing.kt`'s *Timing* line says `HEAD` is beats a head, the slots after the spread's
  shape, and that it is refused beside `cycleUnit: STEP`; the FX tools' `timing` description in
  `AiToolSchemas.kt` matches.
- **The glossary:** the *One cycle for* row becomes *Count by: Head · Whole cycle* (wire `timing`
  unchanged, *One cycle for* under *Was*), and a *Count by* row covers the step unit too, which the
  screen already shows with no row. Keys as the glossary's rules ask.
- **Follow-ups:** move `FU-FX-PER-STEP-TIMING` to Completed (per step landed in beat-timing session 4,
  per head here, under one control). File `FU-FX-COUNT-BY-ONE-FIELD` (Trigger: a third thing to count
  by is wanted), for folding `timing` into `cycleUnit` with a format bump (Q3's other answer).
- **Tests:** `FxFields.test.tsx` (Count by on a spread Wave, not on a step FX, a move keeping the
  cycle), the chip tests, the loader's preset tests (accepted, and each refusal), the picker's preset
  test, `ai.*`'s briefing test, both glossary tests.
- **Docs:** `docs/fx-engineering.md` §"Timing", §"Speed per step" and §"Wave" (*Chase*);
  `frontend/docs/ui-programmer.md`; `docs/mcp-engineering.md` if the tool text changes.
- **Checks:** `npm run check:quick`; `./gradlew compileTestKotlin`, then `./gradlew test --tests` for
  `fx.*` (which holds `GlossaryVocabularyTest`) and `ai.*`.

### Session 3 — Surfaces and scripts

- **The fader and the encoder (D8, §3):** `K/fx/FxSpeed.kt` gains the own-count positions and the
  fader's cycle per unit; `K/midi/SelectionFxSpeed.kt` writes each FX's own stored cycle in its unit
  (no more `whole ÷ steps`), per step, per head or whole; `SurfaceFunctions.kt`'s ring and fader
  feedback read the lead's own count. `F/lib/fxSpeed.ts`'s surface functions (`surfacePosition`,
  `speedAtSurfacePosition`, `faderSpeed`, `surfaceSpeedWords`) and the shared fixture move with them,
  and the words say beats (seconds on a wall-clock FX). `speedLabel` goes if nothing else reads it;
  session 1 removed `parseSpeed`, which only the editor read. *As shipped:* `SpeedCount` (`CYCLE`,
  `STEP`, `HEAD`, the editor's three) measures each FX's Speed against its own middle length, four beats
  a cycle or one beat a step or head, so the × arithmetic, the ring and the fader's stick stay as they
  were and only the reference moves; a step's or a head's surface range is ⅛ to 32 beats. Nothing keeps
  a stored cycle inside that range, so a detent on one already past an end leaves it where it is rather
  than snap it the other way (`FxSpeed.stepCycle`, `stepSpeed`, both sides). Nothing in
  the client reads the surface functions but their tests (no view shows the feedback words); they take
  the count and the clock and are pinned by the fixture's new `faderCycles`, `countPositions` and
  `countDetents`. `speedLabel` went.
- **Beat names (D9):** `CycleLength.FOUR_BEATS` and `EIGHT_BEATS`, with `ONE_BAR` and `TWO_BARS` kept
  as aliases of them; every use in `K/` and the tests moves to the new names, `FxStart.NEXT_BAR`'s
  ticks included (its stored name stays).
- **The script default (D10, P3):** `FxTiming` names no cycle by default, and the apply extensions
  (`FxExtensions.kt`, `GroupFxExtensions.kt`, `fxApplicationScriptDef.kt`) resolve it through the
  function the add routes and MCP share, extracted from `requestedCycle` (`routes/lightFx.kt`) and
  `AiTools.kt`'s parse. A step FX with no cycle gets `STEP` at one beat. Read how a script's `effect()`
  reaches its registration's `defaultCycle` before choosing where the default resolves; an `FxInstance`
  always holds a resolved cycle. Tests that build `FxTiming()` directly (`LocalFxBandTest`,
  `FxInstanceTest`) name the cycle they mean. *As shipped:* `effect()` built an `Fx` that carried its
  frontmatter's `defaultTiming` and `defaultDirection` but not its `defaultCycle`, which only the
  registration held; it now carries `Fx.defaultCycle` too, so the default resolves where every apply
  extension and builder already goes, `FxInstance`'s constructor (`FxTiming.resolvedFor`), rather than in
  each extension. `FxTiming` became a plain class so stored scripts keep compiling: its constructor and
  `copy` still take `cycle` (now nullable), `namedCycle` holds what was named, and `cycle` throws until
  resolved rather than answer a wrong number. A script's `cycleUnit` meets the write doors' check
  (`FxTiming.checkedFor` in each apply extension), so `STEP` on an FX without steps or beside *Count by:
  Head* is refused. The shared function is `CycleUnit.forNewFx`.
- **Script guides:** `ProjectScriptGuide.kt` teaches `FOUR_BEATS`, the default, and
  `FxTiming(1.0, cycleUnit = CycleUnit.STEP)`; check `CycleUnit` is among a script's default imports and
  add it if not. The KDoc examples move to the new names.
- **Tests:** `fx.*` (`FxSpeed` positions per unit; the fader on a step chase writes chip values; the
  encoder keeps a per-step cycle on the chips), `midi.*` (`SelectionFxSpeed`, feedback), the script
  runner's tests for a default-cycle FX and a step FX, `fxSpeed.test.ts` on the fixture.
- **Docs:** `docs/midi-control-surface-engineering.md` (*FX speed*); `docs/show-scripts-engineering.md`
  (the default and `cycleUnit`); `docs/fx-engineering.md` §"Cycle Lengths" (the constants table);
  `docs/glossary.md`'s *Cycle* row (`CycleLength` in beats, bars as aliases); a row in
  `docs/plans/manual-validation.md` for a fader over a step chase and a wave on a real surface.
- **Followups gate:** read the index's Speed and MIDI rows and say in the PR whether any fires.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `fx.*`, `midi.*`,
  `scripts.*`, `show.*`, `routes.*` and `ai.*` (as the compile shows); `npm run check:quick`.

### Session 4 — Legacy colour FX move

Read `docs/database-engineering.md` before anything else: this is a numbered one-shot data step.

- **The rule (D11, D12, §3):** one rewrite in `K/sync/LegacyNames.kt`, applied by a `K/state/`
  conversion that the step and the importer share, as `CycleUnitConversion.kt` is. It answers the
  Colour Cycle row or "stays legacy". Fix §3's table where the test proves it wrong, and record the
  final table in the plan. *As built:* `LegacyNames.legacyColourMove`, applied by `K/state/LegacyColourConversion.kt`
  for step 20 (`LegacyColourMigration.kt`) and for the importer, which runs it after `convertCycleUnits` in
  `populateProject`, so a restore and its review take it too.
- **Equivalence first (P2):** extend `LegacyEquivalenceTest` before writing the step. For each shape in
  §3, run the legacy script and its rewrite over two of the old cycles at every tick, on 1, 3 and 8
  heads, with spreads, Orders, phase offsets, every direction and run counts; every channel the old FX
  wrote (Colour Fade blends white, amber and UV) within one DMX step. A shape that fails stays legacy
  and is named in the test.
- **The step:** a new one-shot step in `PRAGMA user_version` (`SCHEMA_USER_VERSION` moves in
  `K/state/MigrationSupport.kt`), over the homes step 19 rewrote (`look_fx`, `cue_ad_hoc_fx`,
  `palette_fx`), venue versions included as step 19 did, backed up first as step 19 is. A new frozen
  `src/test/resources/db/pre-*.sql`; never regenerate an existing one.
- **The importer:** every archive's legacy row takes the rewrite on read, whatever its format, so a pull
  from an older desk, a snapshot restore and its review land converted. A sync base from before the
  step differs from the next export, which pushes the rewrite as a local change (as `docs/sync-engineering.md`
  §"Version 62" describes for step 19).
- **The format:** nothing in the JSON layout changes and a v62 desk reads Colour Cycle with Step
  counting, so no `formatVersion` or `minReader` move is expected. Confirm against
  `docs/sync-engineering.md`'s rules and say which in the PR.
- **The fixture:** `RichProjectFixture`'s Colour Wave would convert on import and break the round trip.
  Make its legacy row one that stays legacy (a Colour Fade on Forward) and update
  `ProjectRoundTripTest`; a convertible legacy row belongs in an archive-import test.
  *As built:* its Colour Wave is on Bounce, which stays (§3), so it is unchanged; the convertible row is
  `LegacyFxArchiveImportTest`'s Colour Pulse cue FX and `SnapshotRestoreTest`'s v54 Colour Wave turned Forward.
- **What stays:** both FX stay registered, `legacy: true`; a script's `effect("ColourFade")` still runs.
  Record what a legacy FX on a colour-wheel head did and what Colour Cycle does there (it lands the
  nearest slot), and say it in the PR.
- **Tests:** the equivalence test; the step runs once, converts each mappable shape and leaves each
  unmappable one; an old archive imports converted; a snapshot restore's review compares in today's
  format; the round trip and the clone.
- **Docs:** `docs/database-engineering.md` (the step's row); `docs/sync-engineering.md` (the importer's
  rewrite); `docs/fx-engineering.md` §"Path, Colour Cycle and the renamed parameters" (*Legacy*) and the
  FX table's two rows; `docs/glossary.md`'s Colour Wave and Colour Fade rows.
- **Checks:** the full `./gradlew test` locally: a schema migration. `npm run check:quick` only if
  `frontend/` changes.

## 6. Migration

- **Sessions 1 and 2:** none; `timing` is already stored.
- **Session 3:** none stored. A project script that applies an FX with no cycle runs at the FX's
  default from this session on (D10).
- **Session 4:** the one-shot step and the importer's rewrite, within one DMX step (P2). A desk that has
  not taken session 4 reads a converted show as Colour Cycle, which it already runs.

## 7. Explicitly out of scope

- Folding `timing` into `cycleUnit` (Q3's other answer; `FU-FX-COUNT-BY-ONE-FIELD`).
- Migrating stored head chases to Head (Q2).
- × as an option in the editor (Q1).
- Counting Path or Stage Path per point.
- Retiring Colour Wave or Colour Fade outright (Q10).
- A time signature on a speed master (beat-timing Q3).
- Renaming `FxStart.NEXT_BAR`'s stored value.

## 8. Follow-ups

Session 2 closes `FU-FX-PER-STEP-TIMING` and files `FU-FX-COUNT-BY-ONE-FIELD`. Session 3 reads the
Speed and MIDI rows of the index and adds a `manual-validation.md` row for the fader. Session 4 touches
FX output through stored data only; it names no followups gate.

## 9. Verification

- **Session 1:** no label in the FX editor or its graph says ×; typing `2` on a Wave gives two beats a
  cycle.
- **Session 2:** a Wave *Chase* from the picker over six heads reads *Each head: 1 beat* and lights a
  head a beat; adding two heads keeps a head a beat.
- **Session 3:** the surface's fader at mid-travel is one beat a colour on a three-colour chase and four
  beats a cycle on a wave; a script's `colour(effect("ColourCycle"))` changes colour every beat.
- **Session 4:** a show holding a Colour Fade bounce and a Colour Wave plays as it did the day before,
  and both open in the editor as Colour Cycle in beats a step.
