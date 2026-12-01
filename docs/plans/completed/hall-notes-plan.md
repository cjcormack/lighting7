# Hall notes: eight changes from The Commemoration Hall

> **Document status: DONE, 2026-12-01 — sessions 1–8 merged.** Planned 2026-11-30. Written from the design page Chris and Claude went
> through that day, with his answers to its questions.
> Eight sessions, each one PR, each stacked on the one before while that one is unmerged, each run by
> `/next-session` (§5). The page and the record are in
> [`hall-notes-design/INDEX.md`](hall-notes-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on
> behaviour and the page on layout and copy.

## 1. Context

Chris's brief, 2026-11-30, from rig testing and pantomime programming at The Commemoration Hall the
day before. Eight notes:

1. In the Programmer, colour does not behave as LTP when a local value and an FX both hold it.
2. Busking should not normally apply into the programmer; that should be a mode, like MagicQ's INC
   followed by an Execute button.
3. In the Show view a cue on a different stack cannot be triggered (Act 1 Q1 is live, Act 2 Q8 is
   wanted).
4. The Show view's Editor button should remember its setting.
5. Loading the current cue into the programmer is treated differently: the FX view shows different
   state.
6. The Programmer's FX view is poor on a phone: the list of current FX could not be found.
7. The prompt book should have a zoom level for the PDF, remembered within a window.
8. A fixture type for the Equinox UV Power Flood.

What the code says, read at `c50e5f2`. `F/` is `frontend/src`, `K/` is
`src/main/kotlin/uk/me/cormack/lighting7`.

- **Note 1.** Values are LTP by write: `ProgrammerStore` stamps each slot's `seq` from `bumpEpoch()`
  and the newest is on top. An FX has no date. `FxSuppression.heldBackByProgrammer`
  (`K/fx/FxSuppression.kt`) returns false for any FX in the programmer priority band
  (`FxEngine.isProgrammerFxPriority`), so a Local FX, a programmer layer's FX and an included FX
  always blend over the programmer value. `docs/lighting-composition-model.md` states it ("they
  modulate *on top of* programmer values"), and `FxEnginePipelineTest` "a programmer-band effect is
  exempt from suppression and composes over the value" pins it. `F/components/applied/FxBelowRule.tsx`
  says *Values above beat FX below* on the programmer's FX table, which is true only of cue FX.
- **Note 2.** `BuskPressService.apply` (`K/routes/BuskPressService.kt`): a `PALETTE` or `LOOK` pad
  calls `programmerLayerStack.toggle`. A value palette writes `pal:` references as `WEB` slots; an FX
  palette or a Look becomes a programmer layer. A `CUE` pad takes a loose hold
  (`holds.takeLooseCue`) and a `CUE_STACK` pad calls `CueStackManager.go`; both are playback.
  Programmer Clear (`clearProgrammerCompletely`) wipes pad layers and their FX.
- **Note 3.** The playhead is `project.activeStackId`; the stack on screen is the URL's.
  `useShowTransport` acts only on the playhead. `ShowView.tsx` withholds `onSetStandby` off the
  playhead, as do `ShowPage.tsx`'s phone arm and `CueStackPanel.tsx`. `POST /show/go-to`
  (`K/routes/projectShow.kt`) takes a stack and no entry and runs `activateAtFirstCue`;
  `useMakeStackLive` follows it with a snap deactivate, so cue 1 fires and is darkened.
  `POST /cue-stacks/{id}/activate {entryId}` fires any entry and leaves the playhead where it was.
- **Note 4.** `cuePaneOpenStore` (`F/components/runner/CueEditorPane.tsx`) is a `createSyncStore` on
  `sessionStorageArea`, fallback `true`. It lasts the tab. Nothing keys storage by `windowName()`
  (`F/lib/windowIdentity.ts`).
- **Note 5.** `includeCueIntoProgrammer` (`K/routes/programmerInclude.kt`) writes the cue's rows as
  `INCLUDE` slots, replaces the layer stack (`installFromCue`), and starts the cue's ad-hoc FX as
  programmer FX through `spawnIncludedFx`, which **skips any the live cue is already running**
  (`duplicate`). So a live cue's FX stay cue FX: read-only cards in the FX view (`cardKindOf` →
  `cue`), and held back by the new `INCLUDE` slots on any key the cue also has a row for. A cue that
  is not live arrives with Local FX. `programmerOrigin` is not on the FX DTO.
  `ProgrammerSourceStrip` counts FX edits as dirty for an included Look only.
- **Note 6.** `FxEditorSelection.tsx` below 760 px (`FX_EDITOR_BAND_FLOORS`) lists only
  `phoneLane`'s cards; `programmer.fx.phoneLane` falls back to `null` (`F/lib/fxEditorView.ts`), so
  with heads selected no card shows. The inspector is under the graph. `AppliedFxTable` opens an FX
  on the name's double-click.
- **Note 7.** `F/components/promptbook/ScriptViewer.tsx` sets `pageWidth = clamp(containerWidth −
  gutters − 48, 280, 1000)`. No zoom state or control. Overlays are fractions of the page.
- **Note 8.** The manual (EQLED029): one 8-channel mode. `UVFixture` (`uv`) is one channel.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **A programmer FX has a date.** `FxInstance` carries `latestSeq`, stamped from `ProgrammerStore.bumpEpoch()` when a programmer-band FX starts, when it is pressed or applied again, and on *Bring to front*. Editing its parameters does not move it. |
| D2 | **On a head and attribute, the later of the top value and an Override FX takes it.** A programmer-band FX whose blend is `OVERRIDE` is held back on `(fixtureKey, attribute)` where the top slot's `seq` is greater than the FX's `latestSeq`. It is held back, not stopped: clearing the value lets it through. A group FX is held back on that member only. |
| D3 | **Add, Multiply, Max and Min FX are never held back by a programmer value.** They ride on it, as today. |
| D4 | **Layer slots are dated by their press.** A `LAYERS` slot sits under every local slot for value-against-value, as today (`LAYER_SEQ_BASE`); against an FX it is read at the seq of the press that made the layer, so a Look pressed after an Override FX takes its attributes. Within one layer or cue the FX is over the value, as the cook has it; `stomp` is unchanged. |
| D5 | **The FX says when it is held back.** The FX list DTO carries `heldBackHeads` for a programmer FX; the card and the *All* table read *held back on N heads by a later value*, with *Bring to front* (`programmer.fxToFront`). This closes `FU-PROG-FX-HELDBACK-COUNT`. `FxBelowRule`'s copy becomes the new rule. |
| D6 | **Every busk pad is playback.** A `PALETTE` or `LOOK` pad takes a **pad hold**: a held layer in the tier of cue pads' loose holds, above the cue stacks and below the programmer. Pads are LTP among themselves by press order, with D2 between a pad's values and a pad's Override FX. A second press releases. Solo banks, palette family replacement and `PALETTE_NEEDS_SELECTION` keep their rules. |
| D7 | **Clear and Record are the programmer's.** Clear leaves pad holds. Record and Update read the programmer only. The busk view gains *Release all pads*. A programmer value beats a pad hold on the same attribute. |
| D8 | **Include, then a pad, loads it into the programmer.** The press route takes `include: true`: a palette or Look pad does what a press does today (`programmerLayerStack.toggle`), a cue pad runs `performProgrammerInclude`, a stack pad is refused (`INCLUDE_NEEDS_CUE`). *Include all pads* loads every held palette and Look pad in press order and releases the holds. |
| D9 | **The Include key is one-shot, and a double press latches it.** Armed state is the window's, not the desk's. A bound controller gets `ArmInclude`; its armed state is the surface's. |
| D10 | **Palette and Look tiles in the Programmer view still go into the programmer.** Only busk pads change. |
| D11 | **The playhead can move to a cue.** `POST /show/go-to` takes `entryId?` and `mode: FIRE \| STANDBY` (default `FIRE`, today's behaviour when `entryId` is absent). `STANDBY` moves the playhead and arms the entry without firing; the previous stack keeps its output until the GO, which releases it as the new cue lands. |
| D12 | **A row in a running-order stack that is not live can be made next.** Its standby action is *Next: {stack} {cue}* (`STANDBY`); its menu has *Go to this cue now* (`FIRE`). Both confirm when a cue is live. *Make this stack live* is `STANDBY` with no entry. The phone layout, the Prompt Book's rail and MCP's `go_cue_stack` take the same. A busk stack is still refused (`CUE_STACK_NOT_IN_SHOW`). |
| D13 | **A named window keeps its settings under its name.** `windowStorageArea` (`F/lib/syncStore.ts`): `localStorage` under `desk.window.{name}.{key}` when `windowName()` is set, else `sessionStorage`. The Editor button, the editor pane's height and the prompt book zoom use it. |
| D14 | **The prompt book zooms.** *Fit* and 50% to 300%, in the toolbar, on ⌘+ / ⌘− / ⌘0, pinch and Ctrl-wheel. Above fit the page scrolls sideways. The reading place is kept. Canvas pixels are capped. Zoom is a `viewOptions` key on the prompt-book view. |
| D15 | **Loading a cue gives one shape, live or not.** A live cue's ad-hoc FX are **adopted**: the running instance becomes programmer-owned in place, keeping its phase, with `programmerOrigin` set; the cue does not respawn it while the programmer holds it and gets it back on Clear. Included FX are dated after included values (D1), so the cue's FX stay over its rows. A live cue's layer FX are adopted the same way, never doubled. |
| D16 | **An included FX says where it came from.** `programmerOrigin` is on the FX DTO; the card and the *All* table show *from Q12*. The source strip counts FX edits as changes for a cue. |
| D17 | **On a phone the FX view is the list.** Below 760 px: every FX on the selection grouped by lane, chips filtering (*All* first), a card's inspector as a bottom sheet with pause and stop, the graph behind a chip and closed, and *Also running* for FX on other heads. A tap on a name in *All* opens it on touch. |
| D18 | **`equinox-uv-power-flood-8ch`.** Master dimmer (the fixture's `dimmer` and `uv`), strobe, a program setting, speed, and four row elements resting at full. |

The plan adds three of its own:

- **P1 — No stored change.** An FX's date, a pad hold, an adoption and a window's settings are runtime
  or browser state. No table, migration, `formatVersion` or sync DTO moves. D11 adds two optional
  request fields.
- **P2 — Same presses, same stage, where nothing was asked to change.** D15's adoption and D6's move
  each land behind a test that compares DMX frames: loading a live cue changes nothing on the wire,
  and a pad pressed alone writes what it wrote from the programmer.
- **P3 — One rule in one place.** D2's comparison lives in `FxSuppression`; the pad tier asks the same
  function. The client draws `heldBackHeads` and never recomputes it.

## 3. The model

### The date (D1–D4)

```kotlin
// FxSuppression.kt
fun heldBackByProgrammer(fx: FxInstance, fixtureKey: String, attribute: String): Boolean {
    if (!FxEngine.isProgrammerFxPriority(fx.priority)) return held(fixtureKey, attribute)
    if (fx.blendMode != BlendMode.OVERRIDE) return false
    val top = store.topSeq(fixtureKey, attribute) ?: return false
    return top > fx.latestSeq
}
```

`topSeq` answers a `LAYERS` slot at its layer's press seq (D4), which `ProgrammerLayerStack` records
per layer. A layer's own FX take that same seq plus one, so inside a layer the FX is over the value.
The key stack (`programmer.keyStack`), provenance and `composeProgrammerOver` read the same answer.

### Pad holds (D6–D8)

Session 6 reads `holds.takeLooseCue` before it writes anything and takes whichever of these the code
supports with less new machinery, recording the choice in its corrections:

- a pad hold as a loose hold of a one-layer synthetic cue, cooked by `CueComposer`; or
- a second `ProgrammerLayerStack` instance and slot owner (`PAD`) that Clear, Record, Update, Include
  and the programmer's tables do not read.

Either way a pad hold's values resolve under the programmer's and over the stacks', its FX run in a
band between the cue band and the programmer band, and D2 applies inside the tier with press seqs.

### Adoption (D15)

`spawnIncludedFx`'s `duplicate` branch becomes `adopt`: `markProgrammerOwned` on the running
instance, `programmerOrigin` set, `latestSeq` stamped after the `INCLUDE` slots. `CueStackManager`
treats an adopted child as present, so a re-fire of the cue does not start a second one. Clear hands
it back (`cueId` restored) where the cue is still live, else stops it.

### The UV Power Flood (D18)

| Ch | Manual | Type |
|---|---|---|
| 1 | Master dimmer | `dimmer` (`DIMMER`), `uv` a getter on it |
| 2 | Strobe slow–fast | `BandedStrobeChannel`: 0–9 open, 10–255 strobe 1–20 Hz, both `// Estimate:` |
| 3 | 0–125 Auto, 126–255 Sound active | `DmxFixtureSetting` (`SETTING`): `AUTO(0u)`, `SOUND_ACTIVE(126u)` |
| 4 | Speed | `DmxSlider` (`SPEED`) |
| 5–8 | UV dimmer rows 1–4 | four elements, each `WithDimmer`, resting at 255 |

`manufacturer = "Equinox"`, `model = "UV Power Flood"`, `kind = WASH`, `body =
FixtureBody(BodyArchetype.FLOOD)`, `fieldDeg = 60`, 0.353 × 0.122 × 0.230 m. The manual's value
column for channels 6–8 (000–009, 010–099, 100–129) is another table's; all four rows are 0–255.

## 4. UX

On the page (`hall-notes-design/hall-notes.html`):

- §"A value and an FX on the same attribute": the four-press timeline, and the held-back line.
- §"Busking outside the programmer": the tiers, the Include key, and what Clear and Record do.
- §"Going to a cue in another stack": *Next: Act 2 Q8* and *Go to this cue now*.
- §"The FX view on a phone": the two phone drawings.
- §"Remembered per window": the zoom control's parts.

## 5. Implementation — eight sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *Hall notes: session N —
title*. Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Equinox UV Power Flood | merged | `claude/quirky-mccarthy-k37xhq` | [#487](https://github.com/cjcormack/lighting7/pull/487) | `505da24` |
| 2 | Remembered per window | merged | `claude/exciting-volta-cdczzg` | [#488](https://github.com/cjcormack/lighting7/pull/488) | `f9160d4` |
| 3 | A cue in another stack | merged | `claude/vibrant-galileo-uo1gci` | [#489](https://github.com/cjcormack/lighting7/pull/489) | `d94dd74` |
| 4 | The FX view on a phone | merged | `claude/exciting-franklin-v5qppa` | [#490](https://github.com/cjcormack/lighting7/pull/490) | `0f4b64b` |
| 5 | Values and FX by latest | merged | `claude/epic-keller-ch6t6k` | [#492](https://github.com/cjcormack/lighting7/pull/492) | `d99badf` |
| 6 | Pads as playback | merged | `claude/ecstatic-keller-gp7qym` | [#496](https://github.com/cjcormack/lighting7/pull/496) | `f5c4359` |
| 7 | Include from a pad | merged | `claude/bold-davinci-ok4pz1` | [#498](https://github.com/cjcormack/lighting7/pull/498) | `3b03bf0` |
| 8 | Loading a cue gives one shape | merged | `claude/wonderful-einstein-nbqjkj` | [#500](https://github.com/cjcormack/lighting7/pull/500) | `ea788ef` |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

Sessions 1 to 4 are independent of each other and of the rest. Session 6 needs 5; 7 needs 6; 8 needs
5 and 6.

### Session 1 — Equinox UV Power Flood

- **The type (D18):** `K/fixture/dmx/EquinoxUvPowerFloodFixture.kt` as §3 has it, registered in
  `FixtureTypeRegistry.fixtureClasses`. The rows follow whichever existing multi-element fixture
  with a master dimmer is nearest (`docs/groups-engineering.md` §"Multi-element fixtures"); resting
  at full is that fixture's mechanism if it has one, else the session adds the smallest one and says
  so in its corrections.
- **Tests:** `EquinoxUvPowerFloodFixtureTest` (each channel's write, the strobe band's ends, the
  rows at full with only the master set); the library-wide tests (`StrobeBandsTest`,
  `LibraryOpticsTest` with its `fieldDeg` line).
- **Docs:** a row in `docs/fixtures-engineering.md` §"Existing Fixture Implementations";
  `docs/plans/manual-validation.md` rows `FU-MANUAL-UVFLOOD-PROGRAM` (does channel 3 at 0 leave the
  unit under DMX), `FU-MANUAL-UVFLOOD-ROWS` (rows 2–4 over 0–255) and the unit under
  `FU-MANUAL-S6-STROBE`.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `fixture.*`,
  `routes.*` and `mcp.*`. No frontend change.
- **Corrections (session 1).** No multi-element fixture had a resting mechanism (the China blinder's
  cells are whites, the Slender bar's heads have no dimmer), so the session added the smallest one:
  `DmxSlider.rest`, read by `SliderTarget.baselineFallback` (the Tier 5 baseline a release, a Clear or
  an FX reset falls to). `DbFixtureLoader` seeds it into the buffer for a fixture new to the
  register, moved or retyped, and the show then republishes those keys through the cascade
  (`FixturesChangeListener.restingChannelsSeeded`), since no in-place reload's caller republishes; a
  fixture that left a place has its resting channels there put back to 0. The 60° field is the manual's, not an estimate; the strobe bands are.
  `--tests` filters need `./gradlew :test`: the root `test` also runs `:launcher:test`, which fails
  on a filter that matches none of its tests.

### Session 2 — Remembered per window

- **The area (D13):** `windowStorageArea` in `F/lib/syncStore.ts`, reading `windowName()` at each
  access so a name set at boot is seen. `cuePaneOpenStore` and `cuePaneHeightStore` move onto it.
- **Zoom (D14):** `F/lib/promptBook/zoom.ts` (`promptBook.zoom`, `'fit'` or a step); `ScriptViewer`
  scales `pageWidth`, lifts the 1000 cap above fit, scrolls sideways, keeps the reading place through
  `readTopPage`, and caps canvas pixels by lowering `devicePixelRatio` for the page. The control in
  `PromptBookToolbar`; the keys, pinch and Ctrl-wheel; the `viewOptions` key in `F/lib/windowViews.ts`.
- **Tests:** the area under a name, under none, and two names apart; `StackDetail.test.tsx`'s Editor
  toggle across a remount under one name; `ScriptViewer` at fit, 50% and 300%, the place kept, the
  pixel cap.
- **Docs:** `docs/desk-screens.md` §"What names a window" (what a name now keeps);
  `docs/prompt-book-engineering.md`.
- **Checks:** `npm run check:quick` in `frontend/`. No backend change.
- **Corrections (session 2).** `windowName()` always answers: a tab opened by hand mints *Window
  3f9a*. So D13's "when `windowName()` is set" is read as "when the name was given", by `?window=` or
  a rename: `givenWindowName()` in `F/lib/windowIdentity.ts`, which marks a minted name in
  `sessionStorage` (`desk.windowNameMinted`). The zoom's percentages are of the fit width, as
  "scales `pageWidth`" has it, so 100% is Fit and not a step: the steps are 50, 67, 80, 90, 110, 125,
  150, 175, 200, 250 and 300. The page's Screens-sheet zoom is a `picker` option
  (`PromptBookZoomRowPicker`): twelve values do not fit a row as a segmented control. The reading
  place is kept from the place `readTopPage` last read, put back in a layout effect on the zoom.
  D13 says nothing of a rename: a rename copies the window's settings under the new name, replacing
  what that name held, so the window looks the same after it and after a reload.

### Session 3 — A cue in another stack

- **The route (D11):** `GoToStackRequest.entryId` and `mode`; `STANDBY` in `CueStackManager` as one
  call (move the playhead, arm, hold the previous stack's output until the GO). An entry not in the
  stack is 404 `CUE_NOT_IN_STACK`. `docs/api-reference.md` §"Cue Stack Run Endpoints".
- **The client (D12):** `useMakeStackLive` takes an entry and a mode and drops its snap deactivate;
  `ShowView`, the phone arm of `ShowPage` and `CueStackPanel` offer the row actions off the playhead,
  with the confirm; MCP's `go_cue_stack` takes a stack and a cue that are not live.
- **Tests:** `STANDBY` on Act 2 Q8 with Act 1 Q1 live leaves every DMX value as it was and the next
  GO lands Q8 and releases Act 1; `FIRE`; a busk stack refused; no entry is today's behaviour without
  the blip; the row actions in `ShowView.test.tsx`.
- **Docs:** `frontend/docs/show-mode-engineering.md` §"Browsing versus arming";
  `docs/show-engineering.md`, whose `show_entries` and `active_entry_id` are stale, corrected to
  `activeStackId` where this session touches it.
- **Checks:** `./gradlew test --tests` for `show.*`, `routes.*` and `mcp.*`; `npm run check:quick`.
- **Corrections (session 3).** The show's GO on a stopped playhead stack is the client's
  `/cue-stacks/{id}/activate`, and a surface's or MCP's GO is `CueStackManager.go`, so "hold the
  previous stack's output until the GO" is not one call in the go-to: the go-to records the stack
  it left (`holdUntilPlayheadGo`), and `CueStackManager.activate` lets the held stacks go after an
  operator's GO on the playhead's stack, once the incoming cue is on; `advanceStack` does the same
  for a GO that stays on the last cue and for a Release at the end. "The GO" is the operator's: a
  follow on either stack and a reload's re-GO release nothing, and an operator's GO on the held
  stack itself takes it out of the hold. `FIRE` goes through the same hold, so it no longer
  darkens the old stack before the new cue fires. The release is `deactivateStack`'s snap, as the
  old go-to's was, not a fade. `/show/deactivate` stops the held stacks with the playhead's, and
  alone once there is no playhead; a stack delete or an undo that clears the playhead stops them
  too, and a same-project reload carries the hold (`ShowCarry`). MCP's `go_cue_stack` moves the
  playhead on a show stack that is neither live nor the playhead's only while the show runs, or
  under `STANDBY`; with no show running it starts the stack as before. The row actions are offered
  only while the show runs, as the Prompt Book rail's were. The busk view's Show tab keeps its
  requeue inert off the playhead: D12 does not name it. `docs/show-engineering.md` is corrected in
  its navigation sections; its data model still describes `show_entries`.

### Session 4 — The FX view on a phone

- **The stacked form (D17):** `FxEditorSelection`'s `stacked` arm: all lanes listed, `phoneLane`
  falling back to all, the inspector in a bottom sheet (`FxChipSheetContext`'s sheet), the graph
  behind a chip, *Also running* from `NothingSelected`'s list. `AppliedFxTable`'s name opens on a tap
  where the pointer is coarse.
- **Tests:** `FxEditorSelection.test.tsx` at 400 px: cards with heads selected and no lane picked,
  the sheet on a tap, the graph closed, *Also running* selecting its heads.
- **Docs:** `frontend/docs/ui-programmer.md`'s phone arm and its graph-below-760 paragraph.
- **Checks:** `npm run check:quick`. No backend change.
- **Corrections (session 4).** `FxChipSheetContext` holds no sheet: it only tells the inspector's
  chips to open bottom sheets. The inspector's sheet is the kit's `Sheet` (`side="bottom"`), with the
  context set inside it. Pause and stop were already in the editor's own first row (`FxEditor`), so
  that row is the sheet's header and the sheet adds only a *Done* (its own × is hidden, as it would sit beside stop's ×); *+ FX*'s picker drops its own × there.
  The graph chip's state is a window store beside `phoneLane` (`programmer.fx.phoneGraph`). *Also
  running* is `runningCards` over the FX that reach no selected head, folded to its count, and
  shares *Nothing selected*'s card.

### Session 5 — Values and FX by latest

- **The date and the rule (D1–D4):** `FxInstance.latestSeq`, stamped by every programmer spawn path
  and by re-press; `ProgrammerStore.topSeq` and the per-layer press seq; `FxSuppression` as §3; the
  key stack, provenance and `composeProgrammerOver` on the same answer.
- **Held back (D5):** `heldBackHeads` on the FX DTO, `programmer.fxToFront` (a row in
  `TraceSampling.WS_MESSAGES`), the card and table line, `FxBelowRule`'s copy.
- **Tests:** the page's four presses on one head, to the DMX value; a group FX held back on one
  member; an Add FX not held back; clearing the value; a Look pressed after an Override FX; a layer's
  own FX over its own value; a parameter edit not re-dating; `fxToFront`. `FxEnginePipelineTest`'s
  "exempt from suppression" case is rewritten to the new rule, with the value written first.
- **Docs:** `docs/lighting-composition-model.md` (the tier paragraph, Worked Example 2);
  `docs/fx-engineering.md` on the programmer band; `docs/websocket-engineering.md`; close
  `FU-PROG-FX-HELDBACK-COUNT`; a manual-validation row for the four presses on the rig.
- **Checks:** the full `./gradlew test`, since suppression's readers span `fx`, `state` and
  `plugins`; `npm run check:quick`. Read `followups.md`'s index for the FX tick-loop gate first.
- **Corrections (session 5).** The date is a `ProgrammerStore` seq (`nextSeq()`), and
  `FxEngine.insert` stamps every programmer-band FX that arrives undated, so one place covers every
  spawn path; a copy standing in for another (a split, an edit's swap, an undo) keeps its date. A
  layer's press seq is not stored by `ProgrammerLayerStack` but by the store (`LayerDates`, keyed by
  layer id), which a same-project reload hands on, and a slot carries its date as `Slot.dateSeq`
  beside its rank-band `seq`. "Press seq plus one" is a second `nextSeq()` minted with the press, so
  it collides with no other write. Detach, which the plan does not name, writes the layer's values at
  the layer's press date, else they would be later than the layer's own FX and the stage would move.
  `composeProgrammerOver` arbitrates a value against a value only (a property entry against the
  sideband), so it reads no FX date and is unchanged; the key stack and provenance read the rule
  through `FxSuppression`. Dates are read live rather than in the suppression snapshot, which stays
  cached on `coverageEpoch`. `heldBackHeads` is a list of heads, each with the attribute the FX landed on there, not a count, so the client's
  per-cell marks (`lib/heldBack.ts`) read it too rather than work out D2; it is what the compose pass
  did, and a pass where it moved re-emits the FX list. No followups gate fired: the index has no FX
  tick-loop item, and `programmer.fxToFront` is an operator gesture. A layer's dates are by key
  (`LayerDates.widened`): a widening press dates only the heads it added, and `StoreSnapshot` carries
  the dates so an undo restores a layer as late as it was.

### Session 6 — Pads as playback

- **Pad holds (D6):** the tier, by whichever route §3 names; `BuskPressService.apply`'s `PALETTE` and
  `LOOK` arms onto it, with solo release and family replacement.
- **Clear and Record (D7):** `clearProgrammerCompletely`, Record and Update leave pad holds;
  `POST …/busk/pads/release-all`; the button in the busk chrome. Pad state in `get_busk_pads` and the
  busk WS frames reads the hold.
- **Tests (P2):** a palette pad and a Look pad each write the DMX they wrote from the programmer; two
  pads on one attribute by press order; a programmer value over a pad; Clear leaving a pad; Record
  not reading one; release-all; a pad's FX against a later pad's value (D2 in the tier).
- **Docs:** `docs/lighting-composition-model.md` §"The busk layout" and the tier list;
  `frontend/docs/ui-busk.md`; `docs/api-reference.md`; `docs/mcp-engineering.md`.
- **Checks:** the full `./gradlew test`; `npm run check:quick`. If the tier needs more than this
  session holds, split the Look arm into a session 6b and add its row.
- **Corrections (session 6).** §3's first route: a pad hold is a loose hold (`CueHolds.acquire` at a
  loose seq) of a one-layer cue no table stores, cooked by `CueComposer` (`fx/PadHolds.kt`). A second
  `ProgrammerLayerStack` would have needed a new composition tier through every reader of
  `ProgrammerStore`'s slots; a loose hold already sits above the stacks and below the programmer, orders
  by press with the cue pads, and is outside Clear, Record and Update. Its cue ids are a band of their
  own (`PadHolds.PAD_CUE_BASE` and down): Move in dark had every negative id as a contributor, the
  `cueHolds.state` frame, provenance and the Update checklist read a pad's as no stored cue, and a reload
  takes pads again in their place (`ShowCarry.padLayers`). The press is `LayerPress` over the tier's own
  layers, so solo, family replacement and per-fixture palettes keep their rules, and a value palette is
  a layer there rather than references; a layer a press narrows keeps its seq and takes its own effects
  over, and one it widens takes a new seq, whole, since one pad is one hold (the programmer dates only
  the widened keys). Layer 4 composes intensity HTP, which would have made pads HTP among themselves and over the
  stacks: a pad's rows are LTP whatever the property (`CueAssignmentLayer.grouped`, and a bucket any of
  whose rows is LTP composes LTP), as pads were from the programmer. Cue pads keep HTP intensity. D2 in
  the tier is `FxSuppression.heldBackByLaterPad` over the cue layer's loose winners
  (`CueLayerSnapshot.looseTop`), for every loose hold's Replace FX, with a `LATER_PAD` reason; a blended
  HTP bucket names no winner there, as it times no fade. A pad hold
  has no fade, as a cue pad's loose hold has none, so the press drops `fadeMs` and the unused `cycle`.
  *Release all pads* lets the cue pads' loose holds go too, a stack pad's stack running on. A Look pad's
  scenery joins the programmer's Looks in `SceneryService`, under them and live under Blind, rather than
  among the loose cues by press, which the service reads only for stored cues.

### Session 7 — Include from a pad

- **The press (D8):** `include` on the press body and `pressByUuid`; *Include all pads*.
- **The key (D9):** the Include key in the busk chrome, one-shot and double-press latch, its state in
  a window store; `ArmInclude` as a surface binding with the surface's own state; MCP's pad press
  takes `include`.
- **Tests:** an included palette pad in the programmer and not held; a cue pad running Include; a
  stack pad refused; one-shot disarming after a press; the latch; *Include all pads* in press order.
- **Docs:** `frontend/docs/ui-busk.md`; `docs/midi-control-surface-engineering.md` for the binding;
  `docs/api-reference.md`; the glossary row for *Include* if its meaning widens.
- **Checks:** `./gradlew test --tests` for `routes.*`, `midi.*` and `mcp.*`; `npm run check:quick`.
- **Corrections (session 7).** There is no MCP pad press: `BuskPadTools` has `get_busk_pads` and
  `set_busk_pads` only, so nothing over MCP takes `include`; MCP's way into the programmer stays
  `include_into_programmer`. An Include press moves nothing playback: a palette or Look pad's solo
  siblings are taken off the programmer's layers (`toggle`'s `releaseSiblings`, as the press did before
  session 6), and no pad hold, cue pad's loose hold or stack is stopped. Including a pad that is held
  leaves its hold, as MagicQ's INC leaves a playback; only *Include all pads* lets holds go. The press
  carries no fade or beat division, as the busk view never sent one. *Include all pads* is the
  programmer's press of each held layer on its own targets and mask, but leaves on a record the
  programmer already holds there (`wouldRelease`) rather than toggling it off; it works layer by layer,
  since one record can be held as several pad layers, and a layer whose press fails keeps its hold. A
  cue pad's Include takes the press's `families` as its mask, the mask the Include sheet starts from.
  "The surface's own state" is per attached device (`SurfaceIncludeArm`, keyed by `displayKey` like the
  encoder page), cleared on a project switch and dropped when the device detaches, with a 400 ms
  double-press window the busk view's key shares. A one-shot arm, on either side, is spent only by a
  press the desk accepts, and only the busk view's latch survives a reload. The binding's id is
  `armInclude`, the catalogue's convention, and its LED is `Signal.INCLUDE_ARM`.

### Session 8 — Loading a cue gives one shape

- **Adoption (D15):** `spawnIncludedFx`'s `adopt`, the same for a live cue's layer FX in
  `installFromCue`, the hand-back on Clear, `CueStackManager` not respawning an adopted child.
- **Origin (D16):** `programmerOrigin` on the FX DTO, the *from Q12* chip on the card and the *All*
  table, `ProgrammerSourceStrip` counting FX edits for a cue.
- **Tests (P2):** loading a live cue with ad-hoc FX, with layer FX under Add, and with a row and an
  FX on one key, each leaving the DMX frame as it was; the same cards live and not live; Clear handing
  an FX back in phase; a re-fire not doubling.
- **Docs:** `docs/lighting-composition-model.md` on Include; `docs/fx-engineering.md`;
  `frontend/docs/ui-programmer.md`; a manual-validation row.
- **Checks:** the full `./gradlew test`; `npm run check:quick`.
- **Corrections (session 8).** A live cue's layer FX are adopted in `ProgrammerLayerStack.syncFx`, not
  in `installFromCue`: a layer standing for a cue layer (`sourceCueLayerId`) takes the live instance
  with that `cueLayerId`, stored effect uuid and target through the existing
  `adoptIntoProgrammerLayer`, so a same-project reload's reinstate takes over the instance the cue's
  re-GO started rather than doubling it. What an adoption keeps for the hand-back is
  `FxInstance.adoptedFrom` (the cue, its stack, priority, source, the child's `CueFxKey` and its
  settings); `cueId` and `cueStackId` go null and the cue's `bringOn` skips that key while the
  programmer holds it. For P2 an adopted instance is weighed as under its cue: `adoptedFrom.priority`
  follows the cue's restamps, and the stack FX amount and a replacing stack read it. Include pairs a
  live ad-hoc instance with its child by the row's uuid first (`spawnIncludedFx` is now
  `planIncludedFx`, which only decides), and adopts it before writing the cue's values, over every
  programmer value until `FxEngine.dateAdopted` dates it after them, so no pass in between paints a
  value over its own effect. Clear hands back as §3 says, with the
  operator's edits aligned back to the cue's settings as last written (a Record or Update into the
  cue moves `adoptedFrom`'s settings), tagged with the stack and priority of the cue's hold now, as
  `CueHolds.giveBack` does a GO's; a programmer layer that drops an adopted FX (the layer removed or
  disabled) and a Release of its heads hand it back too, which the plan did not name. One whose cue
  already runs that key again (an undo of the Clear restores a programmer copy beside the
  handed-back one) is stopped instead. An adopted FX the operator stops from its card or splits per
  head, or one an undo of the Include takes away, is gone until the cue's next GO. The FX DTO's
  `programmerOrigin` is
  `{cueId, childUuid}`, the client naming the cue from its stack list (`useCueLabel`), and
  `editedSinceInclude` covers a cue child against `FxInstance.originBaseline`: the stored child's
  settings at Include, moved by a Record or Update that writes it. An adopted ad-hoc instance whose
  child was edited since the GO keeps running as it was (the stage does not move) and its card reads
  as edited, so an Update then writes what it runs over the child. Adopted FX count in the Include
  answer's `fxSpawned`; `fxAlreadyRunning` now counts only a child the programmer already runs by
  its origin.

## 6. Migration

None (P1). A window's Editor state starts from the fallback once under its new key.

## 7. Explicitly out of scope

- LTP between a value and an FX inside a recorded cue or Look; `stomp` stays the way out.
- A momentary pad (`FU-BUSK-MOMENTARY`).
- A value and the FX over it fading together (`FU-FX-VALUE-FADE-UNDER-EFFECT`).
- Settings that follow a window to another machine.
- Going to a cue in a busk stack from the Show view.
- The UV Power Flood's auto and sound programs drawn in the Stage view.

## 8. Follow-ups

Sessions 5, 6 and 8 change what the FX tick writes, so each reads `followups.md`'s index for a gate
on FX tick loops before it starts, per CLAUDE.md. Session 5 adds a WS command
(`programmer.fxToFront`), which an operator may send; it reads the gate on new WS commands. Session 5
closes `FU-PROG-FX-HELDBACK-COUNT`. Session 1 adds the two `FU-MANUAL-UVFLOOD-*` rows.

## 9. Verification

- **Session 1:** the Hall's UV floods patch as the new type; the master alone lights them, a chase
  runs down the rows, and channel 3 at 0 is settled on the unit.
- **Session 2:** Screen 2 closed and reopened from the tray keeps its Editor state and its zoom.
- **Session 3:** with Act 1 Q1 live, Chris makes Act 2 Q8 next, the stage holds, and GO lands Q8.
- **Session 4:** on his phone, with heads selected, Chris finds a running FX and changes its speed.
- **Session 5:** the page's four presses on the rig: Blue, Rainbow, Red shows, Rainbow again shows.
- **Session 6:** a busked look survives Clear and is not in a recorded cue.
- **Session 7:** Include then a palette pad puts it in the programmer; a double press latches.
- **Session 8:** loading the current cue does not move the stage, and its FX are editable cards
  marked *from Q…*.
