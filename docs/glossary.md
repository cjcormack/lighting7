# Glossary

The desk's words, one row per idea: the word the screen, the wire, the code and the archive use for
it once its row is `done`, what it was called before, and MagicQ's word where the plan names one.
The words were agreed in [`plans/completed/terminology-plan.md`](plans/completed/terminology-plan.md); the D-numbers in
the Idea column are its decisions.

Write a `done` row's word everywhere. Write a `screen` row's word on screen, in docs and in commit
messages; in code its *Was* stands until the session that renames it there. Write a `planned` row's
word in docs and commit messages that describe the plan; in code, and to an operator looking at the
screen, its *Was* stands until the session that renames it lands.

**Status.** `done`: the code already uses the word wherever it shows. `screen`: the screen says the
word, and *In code* and the other layers still say *Was*; a later session moves those and flips the
row to `done`. `planned`: a rename still to land, and *Was* is what the code says today. The session
that lands a rename flips its rows to `screen` or `done` and gives them a key.

**In code.** The identifier each layer uses for the idea: the one §4.3 and §4.4 agree where a rename
moves it, and what the code already says where nothing does. Empty where the idea has no identifier of
its own.

**Key.** Where a `done` or `screen` row's word lives, as one or more locators; a `planned` row has
none. `GlossaryVocabularyTest` (backend) and `glossary.test.ts` (frontend) read every `done` and
`screen` row and check that each of its locators gives the row's word. Each locator's prefix says
which test reads it, and both tests refuse a prefix neither knows. An FX renamed before its id is
keyed by its old id, `fx:<old id>`, whose `name:` is the new word.

| Locator | Read by | Gives |
|---|---|---|
| `fx:<id>` | backend | the `name:` of the built-in FX `<id>` in `src/main/resources/fx/` |
| `family:<f>` | backend | `<f>`, a `family:` the built-in FX declare, compared without case |
| `masterFamily:<f>` | backend | `<f>`, one of `SPEED_MASTER_FAMILIES`, compared without case |
| `ORDER_LABELS.<KEY>` | frontend | the label in `lib/orderLabels.ts` |
| `FX_FAMILY_INFO.<key>`, `BLEND_MODE_OPTIONS.<VALUE>`, `ELEMENT_MODE_OPTIONS.<VALUE>` | frontend | the entry's `label` in `components/fx/fxConstants.ts` |
| `doc:<path>` | backend | `<path>`, a file from the repository root, says the word, ignoring case |
| `src:<path>` | frontend | a string literal or JSX text in `frontend/src/<path>` that is the word, or the word with an *s*; a segment's word, `Label: A \| B`, is checked as each of its parts |

## FX

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| A lighting7 FX, anywhere (D19) | FX | the `Fx` prefix: `Fx`, `FxRegistration`, `FxSpawner`, `FxEnvelope`, `FxSpecCoercion`, `FxDto`, `fxType`, `fxMode`, `fxId`, a list's `fx`; columns `fx_type`, `fx_id`, `fx_mode`; tables `look_fx`, `cue_ad_hoc_fx`, `palette_fx`; archive `fx`, `fxType`, `cueAdHocFx/`; MCP `clear_fx`, `active_fx`; REST `/fx/*` already. A field or local holding one FX may keep the plain word (`FxInstance.effect`), as a `template` local holding a palette may. Plain English keeps *effect* ("has no effect", "a side effect"), and special-effects hardware keeps it (Rules) | effect; `Effect`, `EffectRegistration`, `EffectSpawner`, `EffectEnvelope`, `EffectSpecCoercion`, `EffectDto`, `effectType`, `effectMode`, `effect_type`, `effect_id`, `effect_mode`, tables `look_effects`, `cue_ad_hoc_effects`, `template_effects`, archive `effects`, `effectType`, `cueAdHocEffects/`, MCP `clear_effects`, `active_effects` |  | screen, wire, code, storage, MCP | done | `src:components/applied/AppliedFxTable.tsx` |
| A palette that holds one FX (D19) | FX palette | a palette's `kind` `fx` (beside `value`) | Effect palette | FX palette | screen, wire | done | `src:components/looks/LookNameBadge.tsx` |
| Length of one cycle (D1), read on screen in beats (*One cycle*, *4 beats a cycle · 1.82 s at 132 BPM*, a chip's `4 beats/cycle`; beat-timing plan D14), seconds on a wall-clock FX | Cycle | `cycle`, `CycleLength` (constants in beats, `FOUR_BEATS` and `EIGHT_BEATS` with `ONE_BAR` and `TWO_BARS` kept as aliases, beats-everywhere plan D9; `WHOLE` dropped as a duplicate of `ONE_BAR`); column `cycle`; frontmatter and library `defaultCycle`. The FX table's `speed` column keeps the old word | Speed; `beatDivision`, `BeatDivision`, `beat_division`, `defaultBeatDivision` | | screen, wire, code, storage, archive | done | `doc:docs/fx-engineering.md` |
| How fast an FX runs against its tempo, a view of `cycle` (fx-speed plan D1): the editor's section, read in beats (beat-timing plan D14; beats-everywhere plan D1) — *One cycle: 4 beats* with chips ¼ to 16 and a typed value in beats, on a step FX *Each colour: 1 beat*, or under *Count by: Head* *Each head: 1 beat* — seconds on a wall-clock FX. No ×, no bars and no time signature: × is only the step an arrow key and a surface's encoder detent move, a quarter of an octave (D3); a surface's *FX speed* says beats in each FX's own count (*4 beats*, *1 beat a step*; D8) | Speed | `speedOf`, `cycleOf`, `wholeCycleOf`, `parseLength`, `fxSpeedLabel`, `cycleChip`, `surfaceSpeedWords` (`lib/fxSpeed.ts`) | Cycle (the eight-step chip); `SPEED_STEPS`, `getCycleLabel`, `CycleChip`; ×1 one cycle a bar, `1 bar`; the slider's ×¼ to ×4 and a typed ×, `parseSpeed`; the surface's ×-words | | screen | done | `src:components/fx/FxFields.tsx` |
| A speed master's rate (D1; fx-speed plan D7, so Speed is the FX's) | Tempo | `bpm` | Speed | | screen, wire | done | `src:components/busking/SideSheet.tsx` |
| Mix of an FX over what is underneath (D2) | Amount | `amount`; column `amount` | Size; `size` | not Size | screen, wire, code, storage, archive | done | `src:components/fx/FxFields.tsx` |
| An FX running on its clock and painting nothing, so what is underneath shows: the programmer's alone, never stored, and written running by a Record, which says so | Bypass | `bypassed` (`FxDynamics`, `FxDto`); REST `/fx/{id}/bypass` | | | screen, wire | done | `src:components/fx/FxEditor.tsx` `src:components/applied/AppliedFxTable.tsx` |
| A cue stack's weight on its FX (D2) | FX amount | `/fx-amount`, `stackFxAmount.*`, surface function `fxAmount` | FX size; `/cue-stacks/{id}/effect-size`, `stackEffectSize.*`, MIDI `stackEffectSize` | Fader Controls FX Size | screen, REST, WebSocket, MIDI | done | `src:components/runner/StackFxAmountControl.tsx` `doc:src/main/kotlin/uk/me/cormack/lighting7/midi/SurfaceCatalogue.kt` |
| How each head runs its cycle (D3) | Direction | `direction` | | | screen, wire | done | `src:components/fx/FxFields.tsx` |
| Direction: forwards | Forward | `FORWARD` | | | screen, wire | done | `src:components/fx/FxFields.tsx` |
| Direction: backwards | Backward | `BACKWARD` | | | screen, wire | done | `src:components/fx/FxFields.tsx` |
| Direction: there and back | Bounce | `BOUNCE` | | | screen, wire | done | `src:components/fx/FxFields.tsx` |
| The bounce of Colour Fade, Wave's *Focus Pull* and Path's sweeps, by Direction rather than a parameter (D24) | Bounce | Direction `BOUNCE`; frontmatter and library `defaultDirection` | `pingPong` | | FX parameters, FX frontmatter | done | `src:components/fx/FxFields.tsx` |
| Cycles to run before handing back (D28) | Runs | `runs`, `anchorTick`…; column `runs` | `nShot`, `nShotStartTick`, `n_shot` | One Shot | screen, wire, code, storage | done | `src:components/fx/FxFields.tsx` |
| Runs with no count | Forever | `runForever` | | | screen | done | `src:components/fx/FxFields.tsx` |
| Where an FX is in its cycle when it is pressed (moving-head-fx plan D13); *Next 4th beat* is every fourth of the master's beats, counted from its last Resync (beat-timing plan D14) | Starts: In step \| From the top \| Next beat \| Next 4th beat | `start`, `FxStart` `FREE` / `RESTART` / `NEXT_BEAT` / `NEXT_BAR` (the stored name kept); column `start_mode`; archive `start` | Next bar | | screen, wire, code, storage, archive | done | `src:lib/fxStart.ts` |
| Cycle per head or for the whole FX (D22): asked as *Count by* on an FX over heads with no steps of its own, *Each head: 1 beat* under Head (beats-everywhere plan D4, D5); a preset may name it (D7) | Count by: Head \| Whole cycle | `timing` `HEAD` / `CYCLE`, `defaultTiming`, a preset's `timing`; columns `timing`, `default_timing` (the wire's values unchanged, fx-settings plan D9) | One cycle for: Each head \| All heads; Timing: Per cycle \| Per head; Step timing; `stepTiming`, `defaultStepTiming`, `step_timing`, `default_step_timing` | Per Step \| Per Head | screen, wire, code, storage, FX frontmatter | done | `src:components/fx/FxFields.tsx` `src:components/fxLibrary/EditFxDefinitionSheet.tsx` |
| What a step FX's speed counts (beat-timing plan D8): one of its steps, *Each colour: 1 beat* in the FX's own word, or the whole cycle; never Head (beat-timing plan D12) | Count by: Step \| Whole cycle | `cycleUnit`, `CycleUnit` `STEP` / `CYCLE`; column `cycle_unit`; archive and preset `cycleUnit` | | | screen, wire, storage, archive, FX frontmatter | done | `src:components/fx/FxFields.tsx` |
| Blend: take the FX's value | Override | `OVERRIDE` | | | screen, wire | done | `BLEND_MODE_OPTIONS.OVERRIDE` |
| Blend: add to what is underneath | Add | `ADDITIVE` | | | screen | done | `BLEND_MODE_OPTIONS.ADDITIVE` |
| Blend: scale what is underneath | Multiply | `MULTIPLY` | | | screen, wire | done | `BLEND_MODE_OPTIONS.MULTIPLY` |
| Blend: the higher of the two | Max | `MAX` | | | screen, wire | done | `BLEND_MODE_OPTIONS.MAX` |
| Blend: the lower of the two | Min | `MIN` | | | screen, wire | done | `BLEND_MODE_OPTIONS.MIN` |
| A movement about the position underneath | Around current position | `ADDITIVE`, centre at 128 | | | screen | done | `src:components/fx/FxFields.tsx` |
| A movement at its own pan and tilt | Absolute | `OVERRIDE` | | | screen | done | `src:components/fx/FxFields.tsx` |
| A level FX that ignores the level underneath | Replace it | `OVERRIDE` | | | screen | done | `src:components/fx/FxFields.tsx` |
| A level FX scaled by the level underneath | Within it | `MULTIPLY` | | | screen | done | `src:components/fx/FxFields.tsx` |
| What an FX's spread counts where it lands on fixtures' elements | Over | `elementMode`; column `element_mode` | Element mode | Dup · Include · Use Elements | screen | done | `src:components/fx/FxFields.tsx` |
| Each fixture is one unit, its elements alike; a new FX's default | Fixtures | `WHOLE` | | Dup Elements | screen, wire, storage, archive | done | `ELEMENT_MODE_OPTIONS.WHOLE` |
| Every element in one strip | Elements | `FLAT` | Flat | Include Elements | screen, wire | done | `ELEMENT_MODE_OPTIONS.FLAT` |
| Each fixture runs the FX for itself; a stored FX's default | Each fixture | `PER_FIXTURE` | Per Fixture | Use Elements | screen, wire | done | `ELEMENT_MODE_OPTIONS.PER_FIXTURE` |

## Spread

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| How the heads' offsets are ordered (D3) | Order | `order`, `SpreadOrder`; column `spread_order` (`ORDER` is an SQL keyword). The offsets an Order gives keep `distribution` (`DistributionPlan`, `FxContext.distributionOffset`) | Distribution, distribution strategy; `distributionStrategy`, `DistributionStrategy`, `distribution` |  | screen, wire, code, storage, archive | done | `src:components/fx/FxFields.tsx` |
| Order: member order (D8) | Normal | `NORMAL` | Rig; `LINEAR` | Normal | screen, wire, code | done | `ORDER_LABELS.NORMAL` |
| Order: member order backwards | Reverse | `REVERSE` | | | screen, wire | done | `ORDER_LABELS.REVERSE` |
| Order: from the centre outwards (D20) | Centre out | `CENTRE_OUT` | `CENTER_OUT` | | screen, wire, code | done | `ORDER_LABELS.CENTRE_OUT` |
| Order: from the edges inwards (D18) | Centre in | `CENTRE_IN` | Edges in, Split; `EDGES_IN`, `SPLIT` | Centre In | screen, wire, code | done | `ORDER_LABELS.CENTRE_IN` |
| Order: a random offset per head | Random | `RANDOM` | | | screen, wire | done | `ORDER_LABELS.RANDOM` |
| Order: there and back across the heads | Ping-pong | `PING_PONG` | | | screen, wire | done | `ORDER_LABELS.PING_PONG` |
| Order: by where each fixture hangs | Position | `POSITIONAL` | | | screen | done | `ORDER_LABELS.POSITIONAL` |
| Order: every head in step | Unified | `UNIFIED` | | | screen, wire | done | `ORDER_LABELS.UNIFIED` |
| How far apart the heads start, a share of the cycle or the FX's own steps; asked on screen as *Each head later by*, *Spread* naming the slider under *Free* | Spread | `spread` | | | screen, wire | done | `src:components/fx/FxFields.tsx` |
| What Spread counts (fx-settings plan D6): a share of the cycle, or the FX's own steps, each head that many after the one before; on screen *Fit the cycle* · *1 step* · *Free* (D10) | Each head later by | `spreadUnit`, `SpreadUnit` — `CYCLE` \| `STEP`; column `spread_unit` | | | screen, wire, storage, archive | done | `src:components/fx/FxFields.tsx` |
| Mirrored repeats of the spread (D5) | Wings | `wings` | | | screen, wire | done | `src:components/fx/FxFields.tsx` |
| The spread repeats every N heads (D4) | Parts | `parts`; column `spread_parts` | Groups; `groups`, `spread_groups` | Parts | screen, wire, code, storage, archive | done | `src:components/fx/FxFields.tsx` |
| N neighbours share one offset (D4) | Segments | `segments`; column `spread_segments` | Blocks; `blocks`, `spread_blocks` | Segments | screen, wire, code, storage, archive | done | `src:components/fx/FxFields.tsx` |

## Fan

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Laying values across the selection (D6) | Fan | `POST /programmer/fan`; the client's `Spread*` names are `FU-FE-FAN-NAMES` | Spread; `POST /programmer/spread` | Fan | screen, REST, MCP | done | `src:components/editor/SpreadPanel.tsx` |
| Fan from two values, or about each head's own position (D6) | Between two values \| About each position | `mode: BETWEEN` / `ABOUT` | Spread / Fan; `mode: FAN` | | screen, REST | done | `src:components/editor/SpreadPanel.tsx` |
| Fan curve: first to last | Line | `LINE` | | | screen, REST | done | `src:lib/spreadIntent.ts` |
| Fan curve: centre to both ends | Mirror | `MIRROR` | | | screen, REST | done | `src:lib/spreadIntent.ts` |
| Fan curve: both ends to the centre | Arrow | `ARROW` | | | screen, REST | done | `src:lib/spreadIntent.ts` |
| Fan curve: mirrored outwards (D6) | Mirror out | `MIRROR_OUT` | Wings; `WINGS` |  | screen, REST | done | `src:lib/spreadIntent.ts` |
| Contiguous fans across the selection (D6) | Runs | `runs` | Parts; `parts` |  | screen, REST | done | `src:components/editor/SpreadPanel.tsx` |

## Families and attributes

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| The Intensity / Position / Colour / Beam split (D25) | Family | `family`, `families`, `AttributeFamily` (Kotlin and TypeScript), `familyForAttribute`, `attributeFamilyForFxFamily`, `PALETTE_FX_FAMILIES`, `masterFamilyLabel`; column `family`. `AttributeCategory` and its `category` name an attribute's role (Dimmer, Pan, Gobo), finer than its family, and keep the word. *usage* meaning use (memory usage) is a plain word | category, usage, mask group; `category`, `usage`, `PropertyMaskGroup`, `maskGroup`, `maskGroupForProperty`, `maskGroupForFxFamily`, `MASK_GROUPS`, `TEMPLATE_EFFECT_FAMILIES`, `usageLabel`, `usageOptionLabel`, `USAGE_NONE` | | screen, wire, code, storage | done | `src:components/speedMasters/SpeedMasterSheet.tsx` |
| Family: intensity (D25) | Intensity | `intensity` | Dimmer; `dimmer` | Intensity | screen, wire, storage, archive | done | `family:intensity` `masterFamily:intensity` `FX_FAMILY_INFO.intensity` |
| Family: colour | Colour | `colour` | | Colour | screen, wire, storage | done | `family:colour` `masterFamily:colour` `FX_FAMILY_INFO.colour` |
| Family: position | Position | `position` | | Position | screen, wire, storage | done | `family:position` `masterFamily:position` `FX_FAMILY_INFO.position` |
| Family: beam | Beam | `beam` | | Beam | screen, wire, storage | done | `family:beam` `masterFamily:beam` `FX_FAMILY_INFO.beam` |
| Family: FX that step through a list (D23) | Steps | `steps` | Palette steps; `palette`, and Slot Steps under `beam` | | screen, wire, storage | done | `family:steps` `FX_FAMILY_INFO.steps` |
| Family: FX on settings and sliders | Controls | `controls` | | | screen | done | `FX_FAMILY_INFO.controls` |
| Lightning Strike's family, the composite mode removed (D27) | Intensity | Lightning Strike `STANDARD`, family `intensity` | Composite; `composite`, `effectMode: COMPOSITE`, `CompositeEffect`, `FX_CALC_COMPOSITE` | | FX library | done | `FX_FAMILY_INFO.intensity` |
| A controllable part of a fixture (D26) | Attribute | `@FixtureAttribute`, `attribute`, `attributes`, `attributeMask`, `attributeAssignments`, `fixture/attribute/`, `AttributeValue`, `AttributeCategory`, `*AttributeDescriptor`; surface function `level` on a fixture, group or the selection; REST `/groups/{name}/attributes`; columns `attribute`, `attribute_mask`; table `cue_attribute_assignments`. Every name for one says attribute, locals and parameters included. `Slider`, `Colour`, `Position`, `Strobe`, `WhiteMix` and `Aggregate*` are kinds of control and keep their names; Kotlin reflection (`KProperty1`, `classProperty`), JSON Schema's `properties`, CSS properties, JVM system properties and other libraries' words keep theirs | Property; `@FixtureProperty`, `propertyName`, `properties`, `propertyMask`, `propertyAssignments`, `fixture/property/`, `PropertyValue`, `PropertyCategory`, `*PropertyDescriptor`, MIDI `fixtureProperty`, `groupProperty`, `selectionProperty`, `/groups/{name}/properties`, `property_name`, `property_mask`, `cue_property_assignments` | Attribute | screen, wire, code, storage, archive, MCP, MIDI | done | `src:components/applied/AppliedFxTable.tsx` |

## The FX library

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Intensity and beam, the level waves as one FX (fx-settings plan D2) | Wave | `Wave`, family `intensity`, on `dimmer`, `uv`, `zoom`, `iris`, `frost`, `focus` | Sine Wave, Ramp Up, Ramp Down, Ramp, Square Wave, Pulse, Dimmer Strobe, Zoom Wave, Iris Pulse, Frost Pulse, Focus Pull, Zoom Breathe; `SineWave`, `RampUp`, `RampDown`, `Ramp`, `SquareWave`, `Pulse`, `DimmerStrobe`, `ZoomWave`, `IrisPulse`, `FrostPulse`, `FocusPull`, `ZoomBreathe` | | FX library | done | `fx:Wave` |
| Wave's shape | Sine | `shape` `SINE` | Sine Wave, Zoom Wave, Zoom Breathe; `SineWave`, `ZoomWave`, `ZoomBreathe` | | FX editor | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| Wave's shape | Ramp up | `RAMP_UP` | Ramp Up, Focus Pull; `RampUp`, `FocusPull` | Ramp Up | FX editor | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| Wave's shape | Ramp down | `RAMP_DOWN` | Ramp Down; `RampDown` | Ramp Down | FX editor | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| Wave's shape, up and down (D10) | Triangle | `TRIANGLE` | Ramp, Triangle; `Ramp`, `Triangle` | Ramp | FX editor | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| Wave's shape | Square | `SQUARE` | Square Wave, Dimmer Strobe, Strobe; `SquareWave`, `DimmerStrobe`, `Strobe` | | FX editor | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| Wave's shape | Pulse | `PULSE` | Pulse, Iris Pulse, Frost Pulse; `Pulse`, `IrisPulse`, `FrostPulse` | | FX editor | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| The bottom of a level FX (fx-settings plan D2) | Low | `low` | Min, Off value, Off level, Min brightness, Start; `min`, `offValue`, `offLevel`, `minBrightness`, `start` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| The top of a level FX | High | `high` | Max, On value, On level, Max brightness, End; `max`, `onValue`, `onLevel`, `maxBrightness`, `end` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| How much of the cycle a Square, or a Colour Strobe, is on | Width | `width` | Duty cycle, On ratio; `dutyCycle`, `onRatio` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| A Pulse's rise | Attack | `attack` | `attackRatio` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| A Pulse's hold at the top | Hold | `hold` | `holdRatio` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/dimmer/Wave.fx.kts` |
| A familiar name the picker lists for an FX on one attribute (fx-settings plan D4): Wave's *Strobe*, *Zoom Wave*, *Iris Pulse*, *Frost Pulse*, *Focus Pull*; Colour Cycle's *Colour Fade*, *Colour Wave*; Path's *Sweep*, *Pan Sweep*, *Tilt Sweep* | Preset | frontmatter `presets`, `FxPreset`, the library's `presets` | | | FX picker | done | `doc:docs/fx-engineering.md` |
| Intensity | Flicker | `Flicker` | | | FX library | done | `fx:Flicker` |
| Intensity, what Breathe was (D13): a Wave on Sine a quarter-cycle on | Wave | `Wave` `SINE`, phase offset + 0.75 | Breathe; `Breathe` | | FX library | done | `fx:Wave` |
| Intensity | Candle Flicker | `CandleFlicker` | | | FX library | done | `fx:CandleFlicker` |
| The level Candle Flicker drifts about (fx-settings plan §3) | Base | `base` | Base level; `baseLevel` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/dimmer/CandleFlicker.fx.kts` |
| How slowly Candle Flicker drifts | Settle | `settle` | Smoothing; `smoothing` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/dimmer/CandleFlicker.fx.kts` |
| Intensity | Fluorescent Flicker | `FluorescentFlicker` | | | FX library | done | `fx:FluorescentFlicker` |
| How long a Fluorescent Flicker's burst lasts | Burst | `burstMs` | Flicker duration; `flickerDurationMs` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/dimmer/FluorescentFlicker.fx.kts` |
| How fast a Fluorescent Flicker's burst switches (fx-speed plan session 3, so Speed is the FX's) | Burst rate | `speed` | Speed; Flicker speed; `flickerSpeed` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/dimmer/FluorescentFlicker.fx.kts` |
| Intensity (D27) | Lightning Strike | `LightningStrike` | | | FX library | done | `fx:LightningStrike` |
| Colour | Colour Cycle | `ColourCycle` | | | FX library | done | `fx:ColourCycle` |
| How Colour Cycle's colours give way to each other (fx-settings plan D2): Cut · Fade · Smooth | Between | `between` `CUT` / `FADE` / `SMOOTH` | Fade ratio 0 for a cut; `fadeRatio` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/colour/ColourCycle.fx.kts` |
| The share of each colour's step a Fade spends crossing | Fade | `fade` | Fade ratio; `fadeRatio` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/colour/ColourCycle.fx.kts` |
| Colour | Rainbow Cycle | `RainbowCycle` | | | FX library | done | `fx:RainbowCycle` |
| Colour | Colour Strobe | `ColourStrobe` | | | FX library | done | `fx:ColourStrobe` |
| Colour (D11), kept for stored FX only (fx-settings plan D3): one Colour Cycle's Smooth plays is moved onto it (beats-everywhere plan D11), one on Bounce or naming a palette stays, and the picker's *Colour Wave* starts a Colour Cycle | Colour Wave | `ColourWave`, `legacy: true` | Colour Pulse; `ColourPulse` | | FX library | done | `fx:ColourWave` |
| Colour, kept for stored FX only (fx-settings plan D3): one on Bounce that Colour Cycle's Fade plays is moved onto it (beats-everywhere plan D11), the rest stay, and the picker's *Colour Fade* starts a Colour Cycle | Colour Fade | `ColourFade`, `legacy: true` | | | FX library | done | `fx:ColourFade` |
| A built-in kept only for what is stored (fx-settings plan D3): it runs and edits, but no picker or listing offers it | Legacy | frontmatter `legacy: true`, `FxRegistration.legacy`, the library's `legacy` | | | FX library | done | `doc:docs/fx-engineering.md` |
| Colour | Colour Flicker | `ColourFlicker` | | | FX library | done | `fx:ColourFlicker` |
| Position, the movements as one FX (fx-settings plan D2) | Path | `Path`, family `position`, on `position` | Circle, Figure 8, Sweep, Pan Sweep, Tilt Sweep, Random Position; `Circle`, `Figure8`, `Sweep`, `PanSweep`, `TiltSweep`, `RandomPosition` | | FX library | done | `fx:Path` |
| Path's shape | Circle | `shape` `CIRCLE` | `Circle` | | FX editor | done | `doc:src/main/resources/fx/position/Path.fx.kts` |
| Path's shape | Figure 8 | `FIGURE_8` | `Figure8` | | FX editor | done | `doc:src/main/resources/fx/position/Path.fx.kts` |
| Path's shape, from one end to the other | Line | `LINE` | Sweep, Pan Sweep, Tilt Sweep; `Sweep`, `PanSweep`, `TiltSweep` | | FX editor | done | `doc:src/main/resources/fx/position/Path.fx.kts` |
| Path's shape | Random | `RANDOM` | Random Position; `RandomPosition` | | FX editor | done | `doc:src/main/resources/fx/position/Path.fx.kts` |
| How far a Path reaches either side of its centre in pan | Pan size | `panSize` | Pan radius, Pan range; `panRadius`, `panRange` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/position/Path.fx.kts` |
| How far a Path reaches either side of its centre in tilt | Tilt size | `tiltSize` | Tilt radius, Tilt range; `tiltRadius`, `tiltRange` | | FX editor, FX parameters | done | `doc:src/main/resources/fx/position/Path.fx.kts` |
| Every head's beam through the same stage points, each head aiming from where it hangs (moving-head FX plan D12) | Stage Path | `StagePath`, family `position`, on `position` | | | FX library | done | `fx:StagePath` |
| Steps, each palette on each head for itself (D23) | Palette Steps | `PaletteSteps` | | 2col, 3col, 4col | FX library | done | `fx:PaletteSteps` |
| Steps, a setting's named slots (D23) | Slot Steps | `SlotSteps` | | | FX library | done | `fx:SlotSteps` |

## The show

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| A show or a venue, as the desk stores it (D21) | Project | `ProjectKind` `SHOW` / `VENUE` / `VENUE_VERSION`. *Show* stays for a project of kind `SHOW` ("a show on a venue") and for the running show | | | screen, wire, code, docs | done | `src:navigation.ts` |
| A stored state of the rig | Look | | | Look | screen, wire | done | `src:components/looks/LookSheet.tsx` |
| One step of a show | Cue | | | Cue | screen, wire | done | `src:components/cues/editor/CueEditor.tsx` |
| An ordered list of cues run with GO | Cue stack | | | Cue stack | screen, wire | done | `src:components/promptbook/CueStackPanel.tsx` |
| A cue stack out of the running order, run from its own GO, a pad, a binding, MCP or OSC (busk-stack plan D1) | Busk stack | a stack with `inRunningOrder` false; column `cue_stacks.in_running_order` | | | screen, wire, docs | done | `doc:docs/cue-stacks-engineering.md` |
| A busk pad naming a busk stack, whose tap is that stack's GO (busk-stack plan D9) | Stack pad | `BuskPadKind.CUE_STACK`; column `busk_pads.cue_stack_id`; archive `cueStackUuid` | | | screen, wire, docs | done | `doc:docs/lighting-composition-model.md` |
| A bank on a busk page that holds the live stacks' cards rather than pads, leaving out by default the stacks with a pad on its page (running-bank plan D1–D4, D11); it replaced the busk view's Running strip on the chromed desk | Running bank | `BuskBankKind.RUNNING` / `kind: "RUNNING"`; columns `busk_banks.kind`, `busk_banks.off_page_only`; archive `kind`, `offPageOnly`; `RunningBank.tsx` | | | screen, wire, docs | done | `doc:frontend/docs/ui-busk.md` |
| The stacks the show's playhead steps through, separators and busk stacks left out (busk-stack plan D2) | Running order | `orderedStacks` (`routes/projectShow.kt`), `lib/runningOrder.ts`; the stack setting *In the running order* | | | screen, docs | done | `doc:docs/cue-stacks-engineering.md` |
| A stack let go, after its last cue or by a stop, fading over its release time (busk-stack plan D3, D6); not the programmer's *Release* of a target | Release | `releaseAtEnd`, `CueStackManager.stopStack`, `ActivateResult.released`, `releasedAtEnd`; column `release_at_end` | | | screen, wire | done | `src:components/cues/CueStackForm.tsx` |
| How long a stack's stop fades its light (busk-stack plan D6) | Release time | `releaseTimeMs`; column `release_time` | | | screen, wire | done | `src:components/cues/CueStackForm.tsx` |
| A running-order stack's setting by which a GO or a follow past its last cue, on the show's playhead, crosses into the next stack in the running order as the boundary GO does | Continue | `continueAtEnd`, `CueStackManager.continueToNextStack`, `performShowContinue`; column `continue_at_end` | | | screen, wire | done | `src:components/cues/CueStackForm.tsx` |
| How a busk stack's cues sit over the show's (busk-stack plan D7) | Over the show | `overShow`, `CueStackOverShow`; column `cue_stacks.over_show` | | | screen, wire | done | `src:components/cues/CueStackForm.tsx` |
| A busk stack's cues composing with the show's by the usual rules, intensity highest-takes-precedence (D7) | Adds | `CueStackOverShow.ADDS` | | | screen, wire | done | `src:components/cues/CueStackForm.tsx` |
| A busk stack's cues winning every key they set, intensity included, the FX under them held back (D7, D8); not the FX blend's *Replace it* (`OVERRIDE`) | Replaces | `CueStackOverShow.REPLACES`, `replaceGroup`, `heldBackReason: REPLACED` | | | screen, wire | done | `src:components/cues/CueStackForm.tsx` |
| Values being set by hand, above every cue | Programmer | | | Programmer | screen, wire | done | `src:lib/windowViews.ts` |
| A channel held at a level whatever else sends | Park | | | Park | screen, wire | done | `src:components/channels/DmxSheet.tsx` |
| Heads to their known point | Locate | | | Locate | screen, wire | done | `src:components/patches/LocateBox.tsx` |
| One fixture up at a time, stepped by NEXT and LAST, for a focus call or a rig check (phone-views plan D9); the desk's other uses of *focus* keep theirs | Check | `CheckManager`, `CheckState`, the programmer owner `check`, REST `/check`, `check.*` | | | screen, wire | done | `src:routes/PhoneCheck.tsx` |
| Check's setting that holds every other fixture out while one is up (D12) | Alone | `CheckState.alone`; REST `PUT …/check {alone}` | | | screen, wire | done | `src:routes/PhoneCheck.tsx` |
| A fault written against a fixture, from Check, for whoever fixes the rig: a reason and a line, open until ticked off (phone-views plan D22, D23); the desk's, not the show's | Note | `FixtureNoteDto`, `FixtureNoteKind`; table `fixture_notes`; REST `/fixture-notes`; the `fixtureNotes.changed` frame | | | screen, wire | done | `src:routes/PhoneNotes.tsx` |
| The programmer grid's scope that shows what Record would take: your values over the Looks and palettes applied (looks-in-cues plan D1, P11) | All | `ProgrammerScope` `all`; ⌘K `programmer.scope.all` | | | screen | done | `src:components/programmer/ProgrammerScopeBand.tsx` |
| The programmer grid's scope that shows only the values you set yourself (looks-in-cues plan D1, P11); an FX of yours and a surface's *Writes to Local* keep *Local* | Yours | `ProgrammerScope` `yours`; ⌘K `programmer.scope.yours` | Local | | screen | done | `src:components/programmer/ProgrammerScopeBand.tsx` |
| Programming without sending | Blind | | | Blind | screen, wire | done | `src:components/programmer/ProgrammerActionBar.tsx` |
| The programmer into a cue or a Look | Record | | | Record | screen, wire | done | `src:components/programmer/ProgrammerActionBar.tsx` |
| A cue, a Look or a busk pad into the programmer | Include | | | Include | screen, wire | done | `src:components/looks/LookSheet.tsx` |
| The programmer back into what it included | Update | | | Update | screen, wire | done | `src:components/programmer/ProgrammerSourceStrip.tsx` |
| A tempo bus that FX follow | Speed master | | | | screen, wire | done | `src:components/SpeedMasters.tsx` |
| The masters a cue sets as it comes on (fx-speed plan D7) | Tempo on GO | `speedMasters`, `CueApplyData.goSpeedMasters`; column `cues.speed_masters`; archive `speedMasters` | Speed masters | | screen | done | `src:components/cues/editor/CueSpeedMasters.tsx` |
| A tempo the programmer holds over a master's live tempo (fx-speed plan D8) | Held tempo | `ProgrammerTempo`, `programmer.setTempo` / `.tapTempo` / `.holdTempo` / `.clearTempo` / `.tempoState`, `SpeedMasterBank.changeHolds`; the rail card's badge says *Held* | | | screen, wire, docs | done | `doc:docs/fx-engineering.md` |
| Hold a master at the tempo it runs at (fx-speed plan D8; not the glossary's *Hold*, a Pulse's) | Capture | `programmer.holdTempo` | | | screen | done | `src:components/busking/BuskSpeedRail.tsx` |
| Restart every beat FX on a master from the top of its cycle, on the beat nearest the press (beat-timing plan D6) | Resync | `SpeedMasterBank.resync`, `MasterClock.originTick`; the `speedMasters.resync` frame; surface function `resync`; `set_bpm`'s `resync`; script `resync()` | | | screen, wire, MIDI | done | `src:components/busking/BuskSpeedRail.tsx` `doc:docs/fx-engineering.md` |
| A beat FX's own tempo, followed by no master (fx-speed plan D3) | Own tempo | `ownBpm`, `onOwnTempo`, `FxClockMove.OntoOwnTempo`; column `own_bpm`; archive `ownBpm`. A wall-clock FX's own clock is *Natural* (`natural`, `onNatural`) | Seconds; `seconds`, `onSeconds`, column `seconds` | | screen, wire, code, storage, archive | done | `src:components/fx/FxFields.tsx` |
| Dark heads moved ahead of the cue that lights them (move-in-dark plan D14) | Move in dark | `MoveInDark*`, `moveInDark`; columns `move_in_dark`, `move_in_dark_mode` and the rest; the `moveInDark.state` frame | | Move when dark | screen, wire, code, storage | done | `src:components/cues/MoveInDarkStackBlock.tsx` |
| How a GO into a cue crosses from what was on stage: its fade and curve, and its lanes (cue-transitions plan P8) | Transition | `transition`, `TransitionLaneDto`; column `cues.transition`; archive `transition` | | | wire, code, storage, archive | done | `doc:docs/cue-stacks-engineering.md` |
| An exception to a cue's fade and curve for one kind of change, and optionally one group or fixture (cue-transitions plan D2) | Lane | `TransitionLaneDto`, `TransitionKind`; archive `CueTransitionLaneJson` | | | wire, code, storage, archive | done | `doc:docs/cue-stacks-engineering.md` |
| A lane's kind: the heads that come up | Intensity up | `UP` | | | wire, code, storage, archive | done | `doc:docs/cue-stacks-engineering.md` |
| A lane's kind: the heads that go down | Intensity down | `DOWN` | | | wire, code, storage, archive | done | `doc:docs/cue-stacks-engineering.md` |
| A lane's kind: colour | Colour | `COLOUR` | | | wire, code, storage, archive | done | `doc:docs/cue-stacks-engineering.md` |
| A lane's kind: pan and tilt | Position | `POSITION` | | | wire, code, storage, archive | done | `doc:docs/cue-stacks-engineering.md` |
| A lane's kind: the beam, such as zoom, iris and gobo | Beam | `BEAM` | | | wire, code, storage, archive | done | `doc:docs/cue-stacks-engineering.md` |
| A lane's kind: the FX the cue starts | FX in | `FX_IN` | | | wire, code, storage, archive | done | `doc:docs/cue-stacks-engineering.md` |
| A lane's kind: the FX the cue takes off | FX out | `FX_OUT` | | | wire, code, storage, archive | done | `doc:docs/cue-stacks-engineering.md` |
| The way a Colour lane crosses: straight, or round the colour wheel by the shorter way or the longer (cue-transitions plan D7) | Colour path | `colourPath`, `ColourPath` `STRAIGHT` / `SHORT` / `LONG` | | | screen, wire, code, storage, archive | done | `src:components/cues/editor/TransitionLaneFields.tsx` `doc:docs/cue-stacks-engineering.md` |
| How much later each head of a lane starts than the one before it in the lane's Order (cue-transitions plan D6) | Each head later by | `perHeadMs`; a head's place is its *step* | | | screen, wire, code, storage, archive | done | `src:components/cues/editor/TransitionLaneFields.tsx` |
| A stored palette of values or one FX | Palette | `Palette*`, `pal:{uuid}`; tables `palettes`, `palette_rows`, `palette_fx`; column `palette_id`; archive `palettes/`, `paletteUuid`; surface function `palette`. A local, parameter or test helper holding one may keep `template`. *Template* stays for a script's compile template, `set_scene`'s scene `template` and the `components/templates/` folder | template; `Template*`, `tmpl:{uuid}`, tables `templates`, `template_rows`, `template_effects`, `template_id`, archive `templates/`, `templateUuid`, MIDI `pressTemplate` |  | screen, wire, code, storage, archive, MIDI | done | `src:navigation.ts` `src:lib/windowViews.ts` |
| One of the five places the output is composed from (D9) | Tier | | Layer 1–5 | | docs | done | `doc:docs/lighting-composition-model.md` |
| A part of a multi-head fixture; *head* means a fixture and its head number (D7) | Element | element keys `.head-N`, `.pixel-N`, `.cell-N` unchanged (D29); the stored busk rig's `cellMode` and `cellSplit`, the Fan's `over: CELLS`, `list_fixture_types`' `cellAttributes` and `subselect`'s cell counting keep *cell*, since renaming them would move stored or wire names. A table's or the programmer grid's cell is a plain word | Cell, head; the *Cells* chip | Element | screen, docs | done | `src:components/busking/RigBand.tsx` |
| lighting7's own identifiers in UK spelling (D20) | Centre | `CENTRE_*`, `panCentre`, `tiltCentre` | `CENTER_*`, `panCenter`, `tiltCenter` | | wire, code, storage, archive | done | `src:components/fx/FxFields.tsx` |
| The show's timing, from Start through the acts and the interval to Down (show-time plan D2, D14) | Show time | `ShowRunRecorder`; the `showTime.state` frame; REST `show-time`; MCP `get_current_state`'s `show_time` | | | screen, wire, docs | done | `doc:docs/show-time-engineering.md` `doc:docs/mcp-engineering.md` |
| One evening of the show, Start to Down, kept as a record (show-time plan D9) | Run | `DaoShowRun`, `ShowRunDto`; tables `show_runs`, `show_run_marks`; archive `showRuns/`; REST `/show-runs`; the `showRuns.changed` frame; route `/show/runs` | | | screen, wire, docs | done | `src:components/showRuns/ShowRunsView.tsx` |
| What kind of evening a run was: Tech, Dress, Preview, Performance or Other (show-time plan D11) | Run type | `ShowRunKind`; column `show_runs.kind`; archive and wire `kind` | | | screen, wire | done | `src:components/showRuns/RunReport.tsx` `src:components/ShowTimePanel.tsx` |
| One run's timings, act by act and scene by scene, beside the show's averages (show-time plan D11, D14) | Run report | `RunReport` | | | screen, docs | done | `src:components/showRuns/RunReport.tsx` |
| A run the desk times but keeps no record of (show-time plan D17) | Not recorded | `recorded`, `nextRecorded`; REST `show-time/recording` | | | screen, wire | done | `src:components/ShowTimePanel.tsx` |
| The phase from Start until the first act's GO (show-time plan D2) | Pre-show | `ShowPhase.PRE_SHOW` | | | screen, wire | done | `src:lib/showTime.ts` `src:lib/showRuns.ts` |
| The phase between two acts, counted down against the show's interval length (show-time plan D2, D10) | Interval | `ShowPhase.INTERVAL`; column `projects.interval_length`; archive `intervalLengthMs`; REST `show-settings` | | | screen, wire | done | `src:lib/showTime.ts` `src:components/showRuns/RunReport.tsx` |
| The end of a run: the show is over (show-time plan D2, D9) | Down | `ShowPhase.DOWN`, `ShowRunEnd.DOWN` | | | screen, wire | done | `src:lib/showTime.ts` `src:lib/showRuns.ts` |
| A gap in a run, from a stop until the show resumes (show-time plan D9) | Stop | `ShowRunMarkKind.STOP`, `ShowRunEnd.STOPPED` | | | screen, wire | done | `src:lib/showTime.ts` `src:lib/showRuns.ts` |
| The stage manager's notes on one run (show-time plan D14) | Show report | `showReport`; column `show_runs.show_report` | | | screen, wire | done | `src:components/showRuns/RunReport.tsx` |
| The colour a scenery finish gives off under UV, darker for a weaker glow (UV light plan D9, D11); not *Lit from within*, which needs no UV | UV glow | `finishUvGlow`, and `uvGlow` on a model part and a room's floor and ceiling; column `finish_uv_glow`; archive `finishUvGlow` | | | screen, wire, code, storage, archive | done | `src:components/stage/UvGlowField.tsx` |

## Phone views

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Where a phone lands: the show on the rig, its status, and a tile per phone view (phone-views plan D1, D5) | Phone home | `PhoneHome` (`routes/PhoneHome.tsx`), route `projects/:id/phone`; a phone is `usePhone()` | | | screen, docs | done | `src:ProjectSwitcher.tsx` |

## Control surfaces

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| One of a surface's sets of bindings, by the letter the device prints on it (surface-setup plan D17); always with its letter, never a bare *layer* | Layer A / B | `bank`, `activeBank`, `BankDefinition`, `surfaceBank.*`; column `control_surface_bindings.bank`; the slot write's `layer` | bank | | screen | screen | `doc:frontend/docs/midi-surface-engineering.md` |
| What a device's strip encoders drive (D17) | Encoder page | `encoderBank`, `EncoderBankState`, `EncoderBankSelection`, `surfaceEncoderBank.*`; surface function `encoderPage` | encoder bank | | screen | screen | `doc:src/main/kotlin/uk/me/cormack/lighting7/midi/SurfaceCatalogue.kt` |
| Where a surface function writes, in one word (D8) | Writes to Local | `WritesTo` `LOCAL` / `PLAYBACK` / `MASTER` / `TEMPO` / `DESK`, `writesTo` | | | screen | done | `doc:frontend/docs/midi-surface-engineering.md` |

## Lighting7 Cloud

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Make a desk an install of a cloud organisation, by a code an admin approves in the portal (PRD §17) | Adopt | `CloudAdoptionService`, `startAdoption`; REST `/install/cloud/adoption`; `cloud_connection.state` `ADOPTING` / `ADOPTED`. Taking it back is *unadopt* (`unadopt`, `DELETE /install/cloud`) | | | screen, wire, code, docs | done | `doc:docs/cloud-engineering.md` |
| The Ed25519 key a desk proves itself with, made at adoption and never leaving the desk (PRD §17) | Install key | `InstallKeys` (cloud-protocol), `InstallKeyStore`; the credential store's `cloud:install-key:<installs.uuid>` | | | code, docs | done | `doc:docs/cloud-engineering.md` |
| Which cloud account a desk account is (PRD §17) | Link | `cloud_identity_links`, `CloudLinkVia`; the state's `linkedEmail` | | | wire, code, docs | done | `doc:docs/cloud-engineering.md` |

## Pyro

| Idea | Word | In code | Was | MagicQ | Shows | Status | Key |
| --- | --- | --- | --- | --- | --- | --- | --- |
| A tube of a one-shot fixture loaded and able to fire, as the operator says (pyro plan D1, D12); the desk fires nothing else, and a fire leaves it loaded | cartridge | `DaoEffectCartridges`, table `effect_cartridges`, `EffectsService.setCartridge`, `EffectsService.Cartridge`, `CartridgeDto`, `FireOutcome.NoCartridge`, `SkipReason.NO_CARTRIDGE`, `TRIGGER_NO_CARTRIDGE`; REST `PUT …/patches/{id}/cartridges`; `effects.armed`'s `tubes`; `TubeCell`, `cartridgeOf` | spent, *loaded* (a tube's status label), *Reload…*; `effect_tube_state`, `SpentTube`, `spent`, `spentAt`, `SPENT`, `TRIGGER_SPENT`, `POST …/patches/{id}/reload` | | screen, wire, code, storage, docs | done | `src:components/effects/TubeCell.tsx` |
| The desk's confetti cannons in one place, and its overview panel (pyro plan D7, D12) | Pyro | overview panel id `pyro`, `PyroPanel` | | | screen, docs | planned | |

## Rules

- **Palette references in colour FX (D30).** A colour parameter may name a generic colour palette,
  `pal:{uuid}` (`tmpl:{uuid}` before the rename). It resolves to one colour when the FX starts, the same
  for every head. Colour Fade, Colour Wave, Colour Strobe and Colour Flicker keep these references.
  Colour Cycle takes literal colours only (D14), and every write boundary refuses a palette in its
  list; Palette Steps is the FX that lands each palette on each head for itself.
- **Palette references as values (palette-references plan D1).** A cue's row, a Look row and a
  programmer entry may hold `pal:{uuid}` naming a value palette of the same project. Unlike an FX
  parameter's, it resolves **per head**, as a press resolves, and follows the palette's edits; *Copy
  the values* (`harden`) turns one back into the literals it resolves to.
- **Layer is always qualified (D9):** a cue layer or a programmer layer, never one of the five tiers.
- **Element keys stay (D29).** `.head-N`, `.pixel-N`, `.cell-N` and the rest name the physical part;
  *Element* is what the screen calls it.
- **Effect tubes** (`effect_cartridges`, the confetti cannon) are special-effects hardware, not FX,
  and keep their name, as do the names that arm and fire them: `remote_access_settings.allow_effects`
  and its `allowEffects`, `/projects/{id}/effects/*` and the `effects.armed`, `effects.fired` and
  `effects.skipped` frames. So does the fixture kind `EFFECT`, a hazer's or a fogger's.
- **`/fx/*` REST paths** already say FX and stay.
- **No hint text (D16).** No control gains a hint for this plan, and none names another desk.
