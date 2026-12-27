# Fixture System Engineering Documentation

This document describes the fixture abstraction layer that maps physical lighting devices to controllable attributes.

## Overview

The fixture system provides a type-safe, trait-based abstraction over raw DMX channels. Instead of manipulating channel numbers directly, scripts and UI work with named fixtures and semantic attributes like `dimmer`, `rgbColour`, and `strobe`.

## Architecture

```
┌─────────────────────────────────────────────────────────────────────────┐
│                         Scripts / UI / API                              │
│                                                                         │
│   fixture.dimmer.value = 255u                                           │
│   fixture.rgbColour.fadeToColour(Color.RED, 1000)                       │
└─────────────────────────────────┬───────────────────────────────────────┘
                                  │
                                  ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                            Fixtures                                     │
│                     (Registry & Transaction)                            │
│                                                                         │
│   ┌──────────────────────────────────────────────────────────────────┐  │
│   │                  FixturesWithTransaction                         │  │
│   │         Provides fixtures bound to a transaction                 │  │
│   └──────────────────────────────────────────────────────────────────┘  │
└─────────────────────────────────┬───────────────────────────────────────┘
                                  │
                                  ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                          Fixture Classes                                │
│                                                                         │
│   ┌───────────────────────┐                                             │
│   │   Fixture (sealed)    │ ◄── Base class                              │
│   └───────────┬───────────┘                                             │
│               │                                                         │
│               ├─────────────────────┐                                   │
│               ▼                     ▼                                   │
│   ┌───────────────────┐   ┌───────────────────┐                         │
│   │    DmxFixture     │   │    HueFixture     │                         │
│   └─────────┬─────────┘   └───────────────────┘                         │
│             │                                                           │
│             ▼                                                           │
│   ┌────────────────────────────────────────────────────────────────┐    │
│   │  Concrete Fixtures (HexFixture, QuadBarFixture, etc.)          │    │
│   │                                                                │    │
│   │  Implements traits: WithDimmer, WithColour, WithPosition, etc. │    │
│   └────────────────────────────────────────────────────────────────┘    │
└─────────────────────────────────┬───────────────────────────────────────┘
                                  │
                                  ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                         Attribute Types                                 │
│                                                                         │
│   ┌─────────────────┐  ┌─────────────────┐  ┌─────────────────────┐     │
│   │    DmxSlider    │  │    DmxColour    │  │ DmxFixtureSetting   │     │
│   │  (single value) │  │   (RGB group)   │  │  (enum mapping)     │     │
│   └────────┬────────┘  └────────┬────────┘  └──────────┬──────────┘     │
│            │                    │                      │                │
│            └────────────────────┼──────────────────────┘                │
│                                 ▼                                       │
│                    ┌────────────────────────┐                           │
│                    │  ControllerTransaction │                           │
│                    │   (batched updates)    │                           │
│                    └────────────────────────┘                           │
└─────────────────────────────────────────────────────────────────────────┘
```

## Core Types

### Fixture (Base Class)

```kotlin
sealed class Fixture(
    val key: String,           // Unique identifier (e.g., "front-wash-1")
    val fixtureName: String    // Display name (e.g., "Front Wash Left")
)
```

**Key members:**
- `typeKey`: Extracted from `@FixtureType` annotation
- `fixtureAttributes`: List of attributes marked with `@FixtureAttribute`
- `withTransaction()`: Creates a copy bound to a transaction
- `blackout()`: Sets dimmer to 0 and colour to black

### DmxFixture

```kotlin
abstract class DmxFixture(
    val universe: Universe,    // ArtNet subnet + universe
    val firstChannel: Int,     // Starting DMX channel (1-512)
    val channelCount: Int,     // Number of channels used
    key: String,
    fixtureName: String
)
```

Adds DMX-specific addressing. The `channelDescriptions()` method returns a map of channel numbers to human-readable names for debugging and UI.

## Trait Interfaces

Fixtures compose capabilities through trait interfaces (in `fixture/trait/`):

| Trait | Attribute | Purpose |
|-------|-----------|---------|
| `WithDimmer` | `dimmer: Slider` | Master brightness control |
| `WithColour` | `rgbColour: Colour` | RGB color mixing |
| `WithStrobe` | `strobe: Strobe` | Strobe effect control |
| `WithUv` | `uv: Slider` | UV channel control |
| `WithPosition` | `pan: Slider, tilt: Slider` | Pan/tilt control |

## Attribute Interfaces

Attributes (in `fixture/attribute/`) provide a unified interface for fixture and group control:

### Slider

```kotlin
interface Slider {
    var value: UByte?                          // Nullable for groups (null if non-uniform)
    fun fadeToValue(value: UByte, fadeMs: Long)
}

interface AggregateSlider : Slider {
    val memberValues: List<UByte?>   // Values from all members
    val isUniform: Boolean           // True if all same
    val minValue: UByte?             // Min across members
    val maxValue: UByte?             // Max across members
}
```

### Colour

```kotlin
interface Colour {
    val redSlider: Slider
    val greenSlider: Slider
    val blueSlider: Slider
    var value: Color?                          // Nullable for groups
    fun fadeToColour(colour: Color, fadeMs: Long)
}

interface AggregateColour : Colour {
    override val redSlider: AggregateSlider
    val memberValues: List<Color?>
    val isUniform: Boolean
}
```

### Strobe

```kotlin
interface Strobe {
    val fullOnValue: UByte get() = 0u  // What fullOn() writes: the shutter open
    fun fullOn()                       // Disable strobe, full output
    fun strobe(intensity: UByte)       // Enable strobe at speed
}
```

Most library strobes are a `BandedStrobeChannel` (`fixture/dmx/`): a `DmxSlider` that maps
`strobe(0..255)` linearly onto one band `strobeMin..strobeMax` and writes `fullOnValue` for
`fullOn()`; `zeroIntensityIsFullOn` makes `strobe(0)` "no strobe", and `max` clamps the slider
below the bands it must not reach (the Robe's pulses and random strobe; the MAC 250's reset and
lamp, which are its fixture commands, §"@FixtureCommand"). A higher intensity is always a faster strobe: `fastToSlow` runs it down a band whose
fastest end is its first value (the MAC 250's "strobe, fast → slow", where `strobe()` wrote the
slowest rate for 255 until session 6). `strobeLevel(intensity)` is the pure value `strobe` writes. What each range of the channel *does* — closed, open, strobe at a rate — is the
attribute's declared bands, not the class's (§"Beam vocabulary"); `StrobeBandsTest` holds the two to
one answer.

**A strobe rests open.** A type whose strobe is closed at 0 passes its open value as `rest` (Orbit 70 248, MAC 250
35, Robe ColorSpot 575 35, Fusion 100 Spot MKII 246), so a cue need not mention the shutter; the descriptor's `rest` tells the Stage view. `StrobeBandsTest` fails
a new type that rests closed. The Wash 42's strobe shares its dimmer's channel, so it rests at the dimmer's 0. A
fade steps between the bands: [lighting-composition-model.md](lighting-composition-model.md) §"A strobe steps".

### How a slider fades

A slider fades through every level between two values unless its attribute says otherwise. `Fixture.Attribute.step` (`SliderStep`)
is what it says, read by every fade: a cue's, the programmer's, an FX's.

| Kind | Declared by | A fade |
|---|---|---|
| Fades | nothing | runs through every level between |
| List (`Choices`) | `choices = true` | always steps: a control mode, a pattern, a macro, a static colour |
| In a range (`InRange`) | the band the attribute already has: `activeMin` / `activeMax` on an iris or frost, `speedFastest` / `speedSlowest` or `timingFastFrom` on a speed | runs inside the range, and steps where either end is outside it |
| Strobe (`Bands`) | `strobe = […]` | runs inside one band, and steps between two |

A range that starts at 1 takes in 0, where the function is off, open or at its fastest: the Robe's iris runs 0–179. The Revolution's
focus timing runs 0–254, since 255 is not 255 seconds but as fast as it can. The category does not decide: the Orbit's
`staticColour` is `COLOUR` and the Sol Party's `fx` is `OTHER`, and both are lists.

**A new type** reads each slider's channel table in the manual and declares the list, the band or the strobe it finds.
`SliderKindsTest` names every slider in the library with its kind, so it fails until the new ones are placed.

## DMX Attribute Implementations

### DmxSlider

Maps a single DMX channel to a slider (in `fixture/dmx/`):

```kotlin
class DmxSlider(
    val transaction: ControllerTransaction?,
    val universe: Universe,
    val channelNo: Int,
    val min: UByte = 0u,      // Clamp minimum
    val max: UByte = 255u,    // Clamp maximum
    val rest: UByte = 0u,     // What the channel sits at when nothing holds it
) : Slider
```

- Reads/writes through the transaction (not direct to controller)
- Automatically clamps values to min/max range
- `value` always returns non-null for single fixtures
- Throws if used without a transaction
- **`rest`** is the channel's Tier 5 baseline (`SliderTarget.baselineFallback`): what a release, a
  Clear or an FX reset falls through to when no cue or programmer holds the key. `DbFixtureLoader`
  also seeds it into the buffer of a fixture new to the register (or moved or retyped), so a newly
  patched unit starts there; a fixture already registered at the same place keeps its buffer. 0 on
  every channel but the Equinox UV Power Flood's four rows, which rest at 255 so its master alone
  lights it, and a strobe closed at 0, which rests open (§"Strobe").

### DmxColour

Groups three channels as RGB:

```kotlin
class DmxColour(
    transaction: ControllerTransaction?,
    universe: Universe,
    redChannelNo: Int,
    greenChannelNo: Int,
    blueChannelNo: Int
) : Colour
```

Creates three `DmxSlider` instances internally.

### DmxWhiteMixColour — a warm/cold white pair as a colour

A head with a warm and a cold white and no RGB — the 2-cell blinder's elements — takes colour as
the nearest mix of its two whites (venue-visit plan D8). `DmxWhiteMixColour` is a `Colour` over the
head's own two white `DmxSlider`s, named `rgbColour` like any colour so palettes, cues, Looks, the
programmer's `setColour`, Spread and colour FX all reach it; the sliders stay as attributes for
direct control. The mapping is `fixture/attribute/WhiteMix.kt`, a small colour-temperature model built
for reuse by a second WW/CW type:

- **The whites** are each the black body at the type's declared temperature, seen against the
  5000 K white the Stage view draws lamps against, so `#ffffff` lands between them (on the blinder,
  warm 109 / cold 255) rather than on whichever is nearer daylight. The temperatures are declared on
  the type (`China2CellLedBlinderFixture.WHITE_MIX`, `WhiteMix(3000, 6500)`), estimates checked by
  `FU-MANUAL-S9-WHITES`.
- **A colour → levels** projects the colour's chromaticity onto the line between the two whites, so
  a saturated colour lands on the end nearer its hue — red full warm, blue full cold. The level is
  folded in: the brighter white is the colour's brightest channel, so a dark red is a dim warm white
  and black is both off.
- **Levels → a colour** is the inverse, and is what the head's colour *reads back* as, whoever set
  the sliders — `value` reads the two channels. Re-applying a read-back colour lands within two DMX
  steps of where it was (byte rounding moves its chromaticity).
- **Colours are drive levels**, as on an RGB head (`#ff0000` is the red emitter at full), so there is
  no gamma. `kelvinOf` labels a mix by the mired-weighted temperature between the whites; it is a
  label, not a colorimetric CCT, and since it is read from the two bytes it is coarse at a low
  level — a warmth set at full and the level dragged down to a few percent and back can come back
  tens of kelvin off. Nothing remembers the temperature asked for: what the channels hold is the
  answer.

Where it lands:

- `PaletteResolver.resolveColour` has a third arm, after RGB and before a wheel: the value is the
  colour the nearest mix *makes* (what the element reads back as), reported `Snapped` with the mix's
  temperature and ΔE (the editor's "3000 K · ΔE …" badge) unless the mix reproduces the colour (ΔE under 1, `Exact`).
  An element has colour, so `PaletteFanOut` carries a palette pressed on the blinder's parent to both
  elements unchanged.
- `AttributeChannelWriter` resolves it to the two whites' writes and lists them as its channels.
  Each channel is still covered by its own slider (`coveringKeysByChannel`: single-channel wins), so a
  raw write to one is filed under `warmWhite` or `coldWhite`. A colour and a slider on the same element
  drive one channel through two keys, as `position` and `pan` do: nothing reconciles them, and the
  last to change wins.
- **The grand master** scales a white mix's two channels only on a head with no dimmer (D12), and
  each channel is in its scaled set once however many attributes cover it. The blinder has a master
  dimmer, so its whites are left to it, as they always were.
- Locate leaves a white mix alone; the whites themselves go to full, as before.
- The head's descriptor is `WhiteMixAttributeDescriptor` (`type: "whiteMix"`, its two channels and the
  declared temperatures), and its "all heads" form `GroupWhiteMixAttributeDescriptor` (heads whose
  whites match). That form is what makes a multi-head type with white-mix elements report `colour`
  among its capabilities and list the elements' `rgbColour` in MCP's `list_fixture_types`
  (`whites` names the pair), and what a preset row on an element is checked against. On the client, `lib/whiteMix.ts` mirrors
  the model (`src/test/resources/fixture/whiteMix.fixture.json`, generated by an independent port,
  pins both). The fixtures table resolves it to a `white-mix` cell that reads as a colour and edits a
  **warmth** and a level (`WarmthCell`, with the RGB cell's *Save as palette…* and *Fan…*); the
  fixture sheet gives it a Warmth row beside its two sliders, with the same controls
  (`editor/WarmthEditor`); the busk Colour sheet and the RGB picker write it RGB alone, and Pick
  reads it. The Stage view
  still draws the elements from their two white sliders — the same channels — rather than from the
  declared temperatures.
- A palette cannot yet hold a temperature: `FU-TMPL-KELVIN`.

### DmxFixtureSetting

Maps an enum to DMX levels for mode/program selection:

```kotlin
class DmxFixtureSetting<T : DmxFixtureSettingValue>(
    transaction: ControllerTransaction?,
    universe: Universe,
    channelNo: Int,
    settingValues: Array<T>
)
```

**Usage pattern:**
```kotlin
enum class ProgramMode(override val level: UByte) : DmxFixtureSettingValue {
    NONE(0u),
    SOUND_ACTIVE(201u),
}

@FixtureAttribute
val mode = DmxFixtureSetting(transaction, universe, channelNo, ProgramMode.entries.toTypedArray())

// In script:
fixture.mode.setting = ProgramMode.SOUND_ACTIVE
```

The `valueForLevel()` method finds the appropriate enum value for a raw DMX level (useful when reading back state).

**As an FX's target** (`SettingTarget`, `fx/FxTarget.kt`) a setting takes a byte, discrete: always
written over what is underneath whatever the blend, and only from half weight up (`weighDiscrete`),
since a slot has no halfway. A level FX on one writes raw bytes and lands on whichever option
holds them. **Slot Steps** (effects plan session 7, `docs/fx-engineering.md` §"Step FX") steps
one by **option name** instead: each name is looked up in the head's own options — the enum's name,
ignoring case, spaces, underscores and dashes, so *Gobo 3* is `GOBO_3` — so two models carrying the
slot at different levels each land on their own, and a head without it holds what is underneath on
that step. The name is the one model-independent handle a slot has, which is why the options are
named and why a palette may still not carry a slot (it would be one model's level).

## Annotations

### @FixtureType

```kotlin
@Target(AnnotationTarget.CLASS)
annotation class FixtureType(
    val typeKey: String,
    val manufacturer: String = "",
    val model: String = "",
    val acceptsBeamAngle: Boolean = false,   // a patch may set its own beam angle
    val acceptsGel: Boolean = false,         // a patch may name a gel
    val gelCompactDisplay: CompactDisplayRole = CompactDisplayRole.NONE,
    val kind: FixtureKind = FixtureKind.GENERIC,
    val lengthM: Double = -1.0,              // bounding size; -1.0 = the kind's
    val widthM: Double = -1.0,
    val heightM: Double = -1.0,
    val acceptsLength: Boolean = false,      // cut to its run (§"Variable-length fixtures")
    val beamShape: BeamShape = BeamShape.INHERIT,
    val beamEdge: BeamEdge = BeamEdge.INHERIT,
    val body: FixtureBody = FixtureBody(),   // the 3D body the Stage view draws
    val acceptsLantern: Boolean = false,     // hung with a lantern from the library
    val depthOfField: Double = -1.0,         // how fast focus goes soft; -1.0 = the family's
    val fieldDeg: Double = -1.0,             // a fixed lens's beam angle; -1.0 = none declared
    val travel: Travel = Travel(),           // how fast its mechanics move; drawn, never output
)
```

Marks a fixture class with a unique type identifier. Used for:
- REST API fixture type filtering
- Serialization/deserialization
- UI grouping

`body` (`fixture/FixtureBody.kt`) says what the type *looks like*: an `archetype` (profile, box
profile, fresnel, PAR, flood, downlight, mover, batten, blinder, effect, cannon, tape), a mover's
`head` (spot, wash, profile, bar) and a `lensDiameterM`. Every field defaults to *inherit*, and a
type that declares none answers `body: null` on `GET /fixture-types` — the Stage view then chooses
from the kind, the type's words and its tilt axis, as it did before a type could say. It is
presentational only, like every stage field. `acceptsLantern` is the other half: a type whose body
is **the lantern the operator hangs it with** (§"Lanterns and focus"), which today is the generic
dimmer alone. A type declares one or the other; `LanternLibraryTest` pins that every declared
mover body agrees with the desk's own mover test (`RigBriefing.isMovingHead`).

`depthOfField` (fixture-optics plan D9) says how fast the type's focus goes soft off its focal
plane: the Stage view's blur, in field radii, per unit of **relative** focus error `|f − d| / f` —
larger is softer. `-1.0` (the default, like the dimensions') leaves it to the body's family
(`DEPTH_OF_FIELD` in the frontend's `stage3d/bodies/archetype.ts`, 3 for a profile, tuned by eye
against a Source Four Revolution throwing 24 m — `frontend/docs/stage-vis-engineering.md`
§"Focus"), and reflects as `depthOfField: null` on `GET /fixture-types`. Only a type with a FOCUS
channel is drawn by it, and no type in the library declares one today: the family's value serves
the Revolution. Like `body`, it is presentational; nothing on the desk reads it.

`fieldDeg` (fixture-optics plan D3) is a **fixed lens's** full beam angle in degrees: the Equinox
Fusion 100's 10° and the IMG Wash-42's 10° (each manual's), and the Scantastic's 11° (the product
sheet's), declared as a constant on the family so every mode carries it. It reflects as `fieldDeg`
on `FixtureTypeDetails` (null when unset), and the Stage view's beam angle is one precedence for
every fixture: **the zoom channel, else the patch's `beamAngleDeg`, else the type's `fieldDeg`, else
the family's default** (`resolveBeamDeg` in `frontend/src/components/stage3d/bodies/archetype.ts`).
A type with a ZOOM channel never declares it — `LibraryOpticsTest` refuses both on one type — and a
conventional's field is its lantern's (§"Lanterns and focus").

`travel` (fixture-optics plan D14) is how fast the type's mechanics move — pan and tilt in degrees a
second, the beam and the colour as the time a channel takes across its whole DMX range. The Stage view
eases what it draws toward the DMX at those rates; the desk outputs nothing differently. See
§"Travel and timing channels".

### @FixtureAttribute

```kotlin
@Target(AnnotationTarget.PROPERTY)
annotation class FixtureAttribute(
    val description: String = "",
    val category: AttributeCategory = AttributeCategory.OTHER,
    // … composition, bundleWithColour, compactDisplay, axis …
    val degMin: Double = Double.NaN,
    val degMax: Double = Double.NaN,
    val forwardDeg: Double = Double.NaN,
    val inverted: Boolean = false,
    val focusNearM: Double = Double.NaN,
    val focusFarM: Double = Double.NaN,
    val fineOf: String = "",
    val rpmMax: Double = Double.NaN,
    val indexDegMax: Double = Double.NaN,
    val blade: Blade = Blade.NONE,
    val depthMax: Double = Double.NaN,
    val media: MediaSlot = MediaSlot.NONE,
    val activeMin: Int = -1,
    val activeMax: Int = -1,
    val strobe: Array<StrobeBand> = [],
    val timing: TimingRole = TimingRole.NONE,
    val timingSecondsPerStep: Double = Double.NaN,
    val timingFastFrom: Int = -1,
    val speedFastest: Int = -1,
    val speedSlowest: Int = -1,
    val choices: Boolean = false,
)
```

Marks an attribute as controllable. The `fixtureAttributes` list on `Fixture` collects these via reflection for:
- Channel description generation
- REST API attribute enumeration
- FX engine targeting

`composition` overrides the category's HTP/LTP rule (`CompositionRule.UNSET` inherits it);
`bundleWithColour` folds a white, amber or UV slider into the RGB colour attribute; `compactDisplay`
promotes the attribute to the compact card; `axis` marks a slider as pan or tilt. The rest are the
beam vocabulary, below and in §"Beam vocabulary".

**An attribute may not be named an alias.** Stored rows and FX targets name an attribute by its Kotlin
name, and `canonicalAttributeName` reads `colour` / `color` / `rgbcolour` (any case) as "this head's
RGB colour", rewriting it to `rgbColour` at every lookup. An attribute *named* one of those would never
be reached: its rows would be rewritten to a name the head does not have and silently dropped. So a
colour wheel is `colourWheel`, and `FixtureAttributeNameAliasTest` walks every fixture and element
class and fails on any name the alias would rewrite (`rgbColour` itself is its own canonical form).

**A slider's optics.** The Stage view reads optional fields off the attribute descriptor
(`SliderAttributeDescriptor`). `NaN` means unset, because an annotation cannot default a `Double` to
null, and reflects as null:

- `degMin` / `degMax`: a PAN or TILT slider's travel in degrees (with `axis`), or a ZOOM slider's
  full beam angle, at DMX min / max.
- `forwardDeg`: on a PAN slider, the travel position at which the head faces the body's front — where
  tilt swings the beam towards the body's own +Z, which is upstage and downstage on a mover hung or
  stood with yaw 0. Unset, it is the middle of the range, where most yokes sit at DMX centre. A type
  whose yoke sits elsewhere there declares it: the Shehds LED 19 × 15W, whose mid-pan (270°) faces a
  quarter turn round, so hung it behaved as if yawed −90°, declares 180. It is a fact of the product,
  never of a hang — a unit hung turned is its patch's `baseYawDeg`. Three things read it, and agree:
  the Stage view's signed pan (`axisZeroDeg` in `frontend/src/lib/stageCoords.ts`), the aim solve
  (`AimAxis.zeroDeg`, §"Aiming a head at a point") and Locate's default pan (§"Stored locate").
  A `pos:` position is still a fraction of travel about DMX centre, so `0,0` on such a head is not
  where it locates. `PanFrontTest` holds every declaration to a PAN slider, inside its range.
- `focusNearM` / `focusFarM`: a FOCUS slider's nearest and farthest focal distance, in metres from
  the aperture, at DMX min / max. The Stage view focuses at that fixed distance wherever the head
  points; a slider that declares neither racks over the beam's own throw instead
  (`frontend/docs/stage-vis-engineering.md` §"Light lands through one surface shader"). Declare both
  or neither: `FocusRangeTest` holds every FOCUS slider in the library to a usable range. The
  desk solves the same mapping backwards — *Focus here* (§"Focusing a head on a point") and Locate,
  which parks a declared range at its middle **distance** (21 m on 2–40 m) rather than mid-DMX
  (3.8 m), since DMX is linear in 1 / distance.
- `inverted`: reverses the mapping. On a FOCUS slider DMX min is far focus, as on the MAC 250, whose
  chart runs "Infinity → 2 meters".
- A ZOOM slider's `degMin` / `degMax` may run either way: the Source Four Revolution's DMX 0 is its
  widest, so it declares `degMin = 35.0, degMax = 15.0`. A zoom that declares no angle is silently
  inert, the view keeping the patch's, the type's or the family's fixed angle — so `ZoomAnglesTest`
  holds every zoom in the library, fixture and element, to one of two forms with no exemption: a
  **slider** declaring both ends, or a **stepped zoom** — a ZOOM *setting* whose every option is a
  `DmxFixtureZoomSettingValue` carrying its `zoomDeg` (fixture-optics plan D2). The Robe ColorSpot
  575's is the one stepped zoom: 15°, 18° and 22°, each again with focus correction, which a slider
  would have drawn as a sweep through angles the lens never takes. Its readers make sense of a
  setting: Locate parks it at the step nearest its middle angle (18°, the plain band before its
  focus-corrected twin), a palette's `pct:` runs across its angles from DMX min's (0% → 15°,
  50% → 18°, 100% → 22°), and the programmer's grid and fixture cards draw it as a setting.
- `activeMin` / `activeMax`: the DMX range of a slider's **proportional band**, where the rest of the
  channel is something else — the Robe's iris and frost are 0 open, 1–179 proportional, then
  closed, pulse, ramp and random bands, so both declare `activeMin = 1, activeMax = 179`. `-1`, the
  default, means the slider's own `min` / `max` and reflects as null. The Stage view reads iris and
  frost over the band and **holds the end value** outside it (`proportionalBand` in
  `frontend/src/components/stage3d/beamOptics.ts`): above `activeMax` an effect band is drawn as the
  band's last value, never read as more of the same. A fade across the band's edge steps (§"How a slider fades"). `LibraryOpticsTest` holds every declared band
  inside its slider and running upwards.
- `fineOf`: names the coarse attribute this one is the low byte of, so the pair decodes as one
  value — the 16-bit `coarse × 256 + fine`, rescaled to the coarse range (`combineFinePair`). Empty,
  the default, on every other attribute, and reflected as null.
  It generalises the PAN_FINE / TILT_FINE pairing to any 16-bit pair — pan and tilt keep theirs. A
  fine attribute carries its coarse one's category, and every client finder that picks *the*
  attribute of a category skips it (`findFineAttribute` in `frontend/src/store/fixtures.ts` finds it
  by name).
- `rpmMax` / `indexDegMax`: on a GOBO_ROTATION slider whose wheel has a **GOBO_ROTATION_MODE**
  channel — a setting whose bands are named `INDEX`, `ROTATE_FWD` and `ROTATE_REV` — the speed in
  RPM at DMX max in a rotate band, and the angle in degrees at DMX max in the index band (DMX min is
  0°). The Stage view decodes the rotation through the mode (`resolveGoboRotation` in
  `frontend/src/components/stage3d/beamOptics.ts`): an angle while indexing, a speed while rotating,
  turning the way the band names, and still in any other band. A wheel with no mode channel spins as
  its rotation channel's bands always said. The Source Four Revolution's front wheel is the one
  today.
- `blade` / `depthMax`: on a framing shutter's SHUTTER or SHUTTER_ROTATION slider, which blade it
  drives (`Blade.NONE`, the default, reflects as null) and, on the insertion, its depth at DMX max.
  See §"Framing shutters".

**A setting's media.** `media` (`MediaSlot.NONE`, the default, reflects as null) marks a setting
whose options can be **loaded** — `GEL`, `GOBO` or `GOBO_OR_GEL` — and rides the setting's
descriptor (`SettingAttributeDescriptor.media`, each option's `loadable`). What is loaded is each
unit's, not the type's: see §"Fitted media".

Every value a fixture declares that its manufacturer does not state carries an `// Estimate:`
comment at its source saying what it rests on (fixture optics plan D15); the rig checks that settle
them are listed in `docs/plans/manual-validation.md`.

A focus range carries a comment naming its source: the manufacturer's document, or what an estimate
rests on where the manufacturer publishes nothing. "Infinity" is written as 40 m, the Stage view's
longest throw. A conventional's focus is not here: it is per placement, on the patch (§"Lanterns and
focus").

### Framing shutters

A profile's framing shutters are four blades in its gate, each pushed in and turned. A DMX head that
drives them from its channels (the Source Four Revolution's shutter module, ch 24–31) declares each
blade as two sliders in two categories (fixture optics plan D4):

- **SHUTTER** — the blade's insertion. It names its `blade` and declares `depthMax`, its depth at DMX
  max, in the lantern focus's unit: a **fraction of the field's diameter**, so 0.5 reaches the
  centre and 1 closes the field. DMX min is out, and depth rises linearly to `depthMax`; `inverted`
  puts the blade fully in at DMX min instead.
- **SHUTTER_ROTATION** — the blade's angle. It names its `blade` and declares `degMin` / `degMax`,
  the angle at DMX min and max (the zoom's and pan's fields, honouring `inverted` the same way). The
  blade turns about the middle of its own edge, positive clockwise as seen from behind the head.

`Blade` is `TOP · BOTTOM · LEFT · RIGHT` — the lantern focus's wire order — named for the edge of the
light it cuts, seen from behind the head down its beam. The blades are fixed in the **head**, so they
turn with its pan and tilt, as the metal does. A moving head's are named as a **hung** head tilted out
(positive tilt, which is how `POST /programmer/aim` reaches the stage from a balcony at pan centre)
shows them: there the top blade cuts the top of the pool. The same head swung over the top to reach
the point the other way cuts it at the bottom, and so does a standing head tilted out positive — a
standing head is a hung one turned over. Which side of the real head each frame sits on is an
estimate (`FU-MANUAL-S4REV-OPTICS` step 4).

Both categories are LTP and in the Beam family, and stored and recorded like any other slider;
neither is in the palette grammar or Spread's vocabulary, so neither can be spread. **Locate** takes every blade out
(the DMX for depth 0: DMX min, or max where inverted) and squares every rotation (the DMX for 0°,
solved through its degree range — 128 on the Revolution's ±45°), as ChamSys locates them.

The Stage view draws a DMX head's blades through the same shader path as a lantern's
(`frontend/docs/stage-vis-engineering.md` §"The lantern's focus: the cut, the gate and the oval"):
the director reads the eight channels every frame and packs them where a lantern's focus would be,
and a fixture with DMX blades never draws a lantern's beside them.

`ShutterBladesTest` holds the library to it: every SHUTTER names a blade and declares `depthMax`,
every SHUTTER_ROTATION names a blade and declares a degree range, a fixture (or element) declares at
most one of each per blade, nothing else declares `blade` or `depthMax`, and no type with framing
shutters is `acceptsLantern` — so a unit's blades have one source. The Revolution's blade sides,
depth and rotation sign are estimates (`// Estimate:` at the source; `FU-MANUAL-S4REV-OPTICS`).

### Beam vocabulary

Everything the Stage view can draw of a beam is declared on the type, as annotations and as fields
on a setting's options — no table holds it, and nothing a Look stores names it (fixture-optics plan
D1). It reaches the client on `GET /fixture-types` (`FixtureTypeDetails`, `SliderAttributeDescriptor`,
`SettingOption`) and on `GET /fixtures`, and `frontend/src/store/fixtures.ts` mirrors each field. A
value no manufacturer states carries `// Estimate:` at its source (D15).

**Categories** (`AttributeCategory`). A channel's category is how the view knows what it is:
`DIMMER`, `COLOUR` (an RGB attribute, a colour wheel, a scroller, an RGB head's colour preset),
`WHITE` / `AMBER` / `UV` (emitters, usually `bundleWithColour`), `STROBE`, `PAN` / `TILT` and their
`_FINE` bytes, `SPEED`; the beam roles `GOBO`, `GOBO_ROTATION`, `GOBO_ROTATION_MODE` (a wheel's
function: `INDEX`, `ROTATE_FWD`, `ROTATE_REV` bands), `PRISM`, `PRISM_ROTATION`, `FOCUS`, `ZOOM`,
`IRIS`, `FROST`, `SHUTTER` / `SHUTTER_ROTATION` (§"Framing shutters"); `LED_MACRO` and
`MOVEMENT_MACRO`, which the view draws as canned animations; `RING` and `RING_SPEED`, an LED ring
round the lens — its effect setting and the rate of its chases — which the view draws on the body
beside the beam (the Show-Sound LEDBEAMRING's; `frontend/docs/stage-vis-engineering.md` §"A ring
round the lens"); `ATMOSPHERE`, what a machine puts in the air — the Fog Fury Jett's `fog`, a level held
for as long as fog is wanted and never a trigger — which the view knows and draws nothing for; and
`SETTING` / `OTHER`, which it never reads. A new category is filed under its family and as a control or
not in `fx/AttributeMask.kt` and in the browser's `lib/attributeFamily.ts` and `lib/controlAttributes.ts`;
`src/test/resources/fx/attributeFamilies.fixture.json` holds the two sides together. The LED and movement *programs* most heads carry are still `SETTING` — drawing a guessed
program would be worse than drawing none (`FU-STAGE-PROGRAM-MACROS`).

**On a setting's options** — each an interface the option's enum implements, declared per position
because one channel mixes bands:

| Field | Interface | Means |
|---|---|---|
| `colourPreview` | `DmxFixtureColourSettingValue` | The colour this position puts in the beam, `#RRGGBB`. |
| `noColour` | `DmxFixtureColourSettingValue` | A band with **no single colour** — a scroll, a random or rainbow program, an auto change, a rotation stop, a band handing colour to other channels. Animated through the wheel's own previews (below). |
| `continuousLevel` | `DmxFixtureColourSettingValue` | On a wheel that splits, the level in its continuous band at which this slot is full in the beam (below). |
| `gobo` | `DmxFixtureGoboSettingValue` | The `GoboPattern` at this position; null is deliberately open. |
| `prismFacets` | `DmxFixturePrismSettingValue` | The prism's facet count; null is out. |
| `zoomDeg` | `DmxFixtureZoomSettingValue` | A stepped zoom's full beam angle at this position (D2). |
| `loadable` | `DmxFixtureSettingValue` | On a loadable setting, whether this position takes media (§"Fitted media"). |
| `strobeKind` / `hzMin` / `hzMax` / `strobeInverted` | `DmxFixtureStrobeSettingValue` | On a STROBE setting, what this position's band does to the light, and a flashing band's rate (D12, below). |
| `ringColour` / `ringChase` | `DmxFixtureRingSettingValue` | On a RING setting, the colour the ring shows in this band, or that it chases round the ring; neither is off. |

**Every COLOUR option is a colour or a no-colour band** (D8): `ColourPreviewTest` fails any option of
a COLOUR setting, fixture or element, that carries neither a `#RRGGBB` preview nor `noColour` — or both
— and any preview anywhere that is not six hex digits. An option that said nothing drew its beam
black, which is how every Varytec beam and every scroll band did until session 5. The marker is an
annotation rather than a guess from the option's name because the names are every manufacturer's
own (`SCROLL_CW`, `RAINBOW_EFFECT`, `AUTOMATIC_COLOUR_CHANGE`, `ALL_COL`, `ORIGINAL`), and a name
list that missed one would draw it black again; the test can then close the hole. Where the setting
is the beam's colour — a colour wheel, or the Robe's second wheel as a filter — the Stage view
**animates a no-colour band through the wheel's own previews** on both colour dispatches
(`frontend/src/lib/colourBands.ts`); beside an RGB attribute the setting is a preset on the same
emitters and the view never reads it. A blackout band is a black preview (`#000000`, the Slender
bar's), which the view draws dark and a palette never snaps to.

**Where a colour wheel splits** (wheel-colour-chase plan D5). A wheel parked between two adjacent
slots puts half of each in the beam — the MAC 250's 1–144, the Robe's continual 0–127 on both wheels.
To declare it, give each slot of the wheel the level in that band at which it is full in the beam
(`continuousLevel`, rising in the wheel's order), and leave a no-colour band without one. Two slots
split where both declare one and no declared slot lies between them, at the midpoint of their levels
rounded down (`fixture/dmx/ColourSplits.kt`, which also reads a level in the band as two slots and a
share). Nothing is guessed from names, so a wheel with no continuous band — the LEDBEAMRING, the
Fusion 100 Spot, the Varytec XL60, a scroller — declares none and says so in its KDoc.
`ColourSplitTest` walks every COLOUR setting: declared levels rise, and lie in one band no other
indexed option starts in. The MAC 250's and the Robe's levels are an estimate spread evenly over the
documented band, since neither manual has a table (`FU-MANUAL-WHEEL-SPLITS`). The levels reach the
client as `SettingOption.continuousLevel`, MCP's `list_fixture_types` names a type's `splitWheels`,
and `src/test/resources/fixture/colourSplit.fixture.json` pins a level's reading for both sides.

**On a slider** — `SliderAttributeDescriptor`, each null when unset:

| Field | On | Means |
|---|---|---|
| `degMin` / `degMax` | PAN, TILT, ZOOM, SHUTTER_ROTATION | Degrees at DMX min / max: travel, a zoom's full beam angle, a blade's turn. |
| `forwardDeg` | PAN | The travel position facing the body's front; absent is the middle of the range. |
| `inverted` | any of those, FOCUS, SHUTTER | Reverses the mapping. |
| `focusNearM` / `focusFarM` | FOCUS | The focal range in metres from the aperture (`FocusRangeTest`). |
| `rpmMax` / `indexDegMax` | GOBO_ROTATION with a mode channel | Speed at DMX max in a rotate band; angle at DMX max when indexing. |
| `blade` / `depthMax` | SHUTTER, SHUTTER_ROTATION | Which blade, and an insertion's depth at DMX max (`ShutterBladesTest`). |
| `activeMin` / `activeMax` | any | The proportional band; the view holds its ends outside it. |
| `choices` | a slider that is a list | Every level is its own choice, so every fade steps (§"How a slider fades"). Not on the wire. |
| `fineOf` | a low byte | The coarse attribute it refines, read as one 16-bit value. |
| `strobeBands` | STROBE | What each band of the channel does to the light (below). |
| `timing` / `timingSecondsPerStep` / `timingFastFrom` | SPEED | One of the fixture's own timing channels: which families it stretches, its seconds per DMX step, and the DMX from which it means "fastest" (§"Travel and timing channels"). |
| `speedFastest` / `speedSlowest` | SPEED | A speed channel's band, its fastest and slowest DMX ends, where the manual says which way it runs; nothing is drawn from it (§"Travel and timing channels"). |

**A strobe channel's bands** (fixture-optics plan D12). A STROBE channel mixes bands that do
different things to the light — the MAC 250's runs closed, open, strobe, pulses, random strobes, a
reset and the lamp — and the view drew all of them lit until session 6, so a MAC 250 at strobe 0,
dark on the rig, drew at full. Each band is declared from the manual as a `StrobeBand` in the
slider's `@FixtureAttribute(strobe = […])`:

```kotlin
@FixtureAttribute(
    category = AttributeCategory.STROBE,
    strobe = [
        StrobeBand(0, 19, StrobeKind.CLOSED),
        StrobeBand(20, 49, StrobeKind.OPEN),
        StrobeBand(50, 72, StrobeKind.STROBE, hzMin = 1.0, hzMax = 10.0, inverted = true),
        // …
    ],
)
```

- `StrobeKind` is `CLOSED` (dark whatever the dimmer says), `OPEN` (no effect), `STROBE` (regular
  flashes), `RANDOM` (flashes or pulses at irregular intervals) or `PULSE` (the level ramps rather
  than snaps).
- A **flashing** band (`STROBE`, `RANDOM`, `PULSE`) declares its rate: `hzMin` at `from`, `hzMax` at
  `to`, linear between, with `hzMin <= hzMax` — or the other way round where `inverted` (the MAC
  250's "strobe, fast → slow"). A band with one rate declares it twice. `CLOSED` and `OPEN` declare
  none.
- The bands are in DMX order, never overlap, and **cover the slider's own range** (`min..max`, what
  composition can write). They may reach **past a clamp**, to describe what a raw channel write would
  find there — the MAC 250's pulses and random strobes above its 72 — and a value no band covers
  draws open: the MAC 250's reset and lamp bands are left undeclared — they are its fixture
  commands (§"@FixtureCommand"), and outside a hold the output sends any value in them as 0.
- A **setting-backed** STROBE channel declares the same per option instead:
  `DmxFixtureStrobeSettingValue` (`strobeKind`, `hzMin`, `hzMax`, `strobeInverted`), the band running
  from the option's level to the next option's, on the wire as `SettingOption.strobeKind` and friends.
  The library has none yet; Locate opens one at its first `OPEN` option.

On the wire it is `SliderAttributeDescriptor.strobeBands` (`[{from, to, kind, hzMin?, hzMax?,
inverted?}]`), null on every other slider. `StrobeBandsTest` holds the library to it: every STROBE
slider declares bands, well formed and covering its range; every flashing band a positive rate and no
other band one; nothing but a STROBE attribute declares bands; every STROBE setting's options declare a
kind; and every strobe writer agrees with its bands — `fullOnValue` (what `fullOn()` and Locate
write) lands in an `OPEN` band and every `strobe(1..255)` in a flashing one, never at a lower declared
rate than the intensity below it.

**The rates are mostly estimates** (D15): of the library's manuals only the Robe's states one
("strobe effect (1 - 10 flashes per second)"). The rest are marked `// Estimate:` at each fixture and
listed in `FU-MANUAL-S6-STROBE` — a mechanical shutter at 1–10 Hz, an LED strobe at 1–20 Hz, a pulse
at 0.5–2 Hz. The Stage view draws closed dark and flashes a strobe at its rate up to 3 Hz, faster
reading as a shimmer (WCAG 2.3.1's three-flash limit; `frontend/docs/stage-vis-engineering.md`
§"Strobe and closed shutters"). A palette's strobe is still a percentage of each head's own channel:
the `Hertz` arm is `FU-TMPL-STROBE-HZ`.

**On the type** — `@FixtureType`: `body` (archetype, mover head, lens diameter), `depthOfField`
(D9), `fieldDeg` (a fixed lens, D3), `travel` (D14, below), `acceptsBeamAngle` and `acceptsLantern`.
The beam angle the view draws is the zoom channel's, else the patch's `beamAngleDeg`, else
`fieldDeg`, else the family's.

### Travel and timing channels

A head does not snap to a new pan and a scroller does not jump a frame: they travel. Until the
fixture-optics plan's session 8 the Stage view snapped to every value, so a cue that swung a head
across the stage drew the head already there, and a scroller drew no frame between two gels. **Travel
is drawn, never output** (D14): the view eases what it draws toward the DMX value, and the desk sends
every value exactly as composed — the desk must never second-guess what the fixture does with its own
timing. Nothing the desk sends reads either annotation below; `TravelVocabularyTest`'s last case holds
a timing channel and the move it times to one unramped write each. The one backend reader is the FX
preview's travel check, which compares a position FX's moves with `panDegPerS` / `tiltDegPerS` and
says so (`docs/fx-engineering.md` §"The preview reads a wheel", `POSITION_TOO_FAST`).

**The base speeds** are the type's, `@FixtureType(travel = Travel(…))` (`fixture/FixtureTravel.kt`):

```kotlin
travel = Travel(panDegPerS = 157.27, tiltDegPerS = 108.95, beamMs = 600, colourMs = 800),
```

- `panDegPerS` / `tiltDegPerS` — the head's top speed. A move of `d` degrees takes `d / rate`.
- `beamMs` — the time a **beam** channel takes across its whole DMX range: focus, zoom, iris, frost,
  a gobo wheel and its index (an indexed angle; a spin speed is drawn as sent), the framing shutters. Part of the range takes that part of
  the time, so a wheel passes through the slots between.
- `colourMs` — the same for the **colour** family: a colour wheel, a scroller, and the colour filters
  (a second wheel, a media frame's wing). A scroller passes through the frames between two gels.
- Every family is optional (`-1`, the sentinel) and one left unset snaps, as everything did before:
  an LED head's colour is electronic and declares no `colourMs`. On the wire it is
  `FixtureTypeDetails.travel` (`{panDegPerS?, tiltDegPerS?, beamMs?, colourMs?}`), null when the type
  declares none. The dimmer, the strobe, the prism and the macros never travel.

`TravelVocabularyTest` holds every type whose pan and tilt the view draws in degrees to declaring both
speeds. The library's nine mover models declare them — the Slender bar's pan and tilt are on its
heads, which the view does not draw per head (`FU-STAGE-INDEPENDENT-HEADS`), so it declares none; **only the Robe ColorSpot 575's are stated** — its
technical specifications give "Max. Pan speed 157.27°/sec., Max. Tilt speed 108.95°/sec." Every other
number is an estimate (D15), marked `// Estimate:` at its fixture and listed in
`FU-MANUAL-S8-TRAVEL`: a small spot or wash at 180°/150° a second, a scanner's mirror at 360°, the
Revolution — a quiet theatre unit — at 90°, its beam across its range in 1.5 s and its 14-frame string
in 2.5 s.

**Timing channels** are the fixture's own, and they stretch the base speeds (D14). A SPEED slider
declares one with `@FixtureAttribute(timing = …, timingSecondsPerStep = …)`:

- `timing` (`TimingRole`) names the families it stretches: `POSITION` (pan and tilt), `BEAM`,
  `COLOUR` or `ALL`. `TimingRole.NONE`, the default, reflects as null.
- `timingSecondsPerStep` — a non-zero value `v` gives the **duration** of a move planned while the
  channel holds it: `v × timingSecondsPerStep` seconds, **however far the move goes**. Not a rate: the
  Source Four Revolution's manual says the timing channels "communicate the desired duration of a
  movement at the same time you communicate the destination" (p16 [12]), one second per DMX step to 4 min
  15 s. A 10° move and a 400° move at Focus Timing 5 both take 5 s.
- **0 is no timing**: the move runs at the type's `travel` — the manual's advice is to "restore this
  channel to 0%" for ordinary playback, and the fixture then moves at its own speed.
- `timingFastFrom` — the DMX from which the channel means "as fast as it can" rather than a duration.
  The Revolution's Focus Timing at 100 % is "more responsive manual control" (p16 [12]), not 255 s, so it
  declares `timingFastFrom = 255`; its Colour and Beam Timing at 255 are 4 min 15 s.
- A timing value applies to a move **planned while it holds** — changing it alone moves nothing, and a
  move already in flight keeps its time, as on the fixture.
- **A streamed target keeps the arrival time** (Chris's call, 2026-10-05). A desk fade under a timing
  channel sends a new target every frame, which ETC warns gives "unexpected luminaire behavior"
  (p16 [12]); read literally — a fresh full duration per change — the view would draw the head
  crawling in for ever. So a change within half a second of the last is the same stream: while its
  timed move is in flight the new target lands when the first plan would have, after that the stream
  follows at the type's speed, and a change after a pause is a new move with the whole duration
  (`STREAM_GAP_S` in `frontend/src/lib/travel.ts`). `FU-MANUAL-S8-TRAVEL` step 2 checks it.

`TravelVocabularyTest` holds every timing channel to being a SPEED slider with a positive
`timingSecondsPerStep` and a `timingFastFrom` inside its range. On the wire they are
`SliderAttributeDescriptor.timing` / `timingSecondsPerStep` / `timingFastFrom`, null elsewhere.

**The Revolution** is the one fixture with timing channels: ch 9 Focus Timing, ch 10 Color Timing and
ch 11 Beam Timing. The manual's channel table has a *Timing Channel* column (p14 [10]), and it settles what
the class doc's "Focus timing" times: **ETC's "focus" is where the light points** — the column puts F
on pan, pan fine, tilt and tilt fine, and B on the lens's focus and zoom. So ch 9 is `POSITION`, ch 10
`COLOUR` (the column's C is on the gel scroller alone) and ch 11 `BEAM` (focus, zoom, iris, the front
wheel, the shutters). The **media frame** (ch 6) has no letter in the column: it travels at the type's
colour speed but no timing channel stretches it, which the view honours by stretching only
COLOUR-category channels with a colour timing channel (`colourTimed` in `frontend/src/lib/travel.ts`).

**Speed channels that are not timing channels.** Most movers carry a pan/tilt *speed* channel, and
none of them is drawn. The MAC 250's two run tracking, a vector band "fast → slow" (3–245) and
blackout-while-moving, with no time or rate for the vector band; the Robe's is tracking at 0 and, in
the menu's Speed mode, a speed "from max. to min." with no number — or, in its Time mode, a time "from
0.1 s to 25.5 s", but the mode is a menu setting the desk cannot see. The Varytec, Fusion, Orbit,
Shehds, IMG and Slender channels say only "fast → slow". Drawing any of them would be a guessed curve,
so they stay plain SPEED sliders and the view moves those heads at the type's travel — its fastest —
whatever the channel holds: early, never late. `FU-MANUAL-S8-TRAVEL` times them on the rig, which is
what a curve would be built from.

**A speed channel's direction** is declared all the same (moving-head FX plan D18):
`@FixtureAttribute(speedFastest = …, speedSlowest = …)`, the DMX ends of the channel's speed band, so
which end is fast is in the model and the levels outside the band (tracking, blackout while moving) are
not part of it. Each comes from the manual's channel table as transcribed above: the MAC 250's two
(`panTiltSpeed`, `effectSpeed`) declare 3 → 245, the Robe's 1 → 255 (0 is tracking), and the Varytec,
Fusion, Orbit, Shehds and IMG pan/tilt channels 0 → 255, their manuals' bare "fast → slow". A type whose
manual is not in hand or gives no direction declares none: the Beam Ring's head file says only
"Pan/tilt speed", so it waits for `manual-validation.md`'s row. The Slender's per-head speed is on its
cells, which the type's descriptors do not list, so it is undeclared with them. `TravelVocabularyTest`
holds a band to both ends or neither, on a SPEED slider that is no timing channel, inside its range. On
the wire they are `SliderAttributeDescriptor.speedFastest` / `speedSlowest`, and `list_fixture_types`
lists them per type as `speedChannels`. Nothing is drawn from them (`FU-STAGE-VECTOR-SPEED` holds the
curve).

The client half — the displayed value per channel, what eases from what, and when the view lands
instead — is `frontend/docs/stage-vis-engineering.md` §"Travel time".

### @FixtureTrigger — one-shot triggers

```kotlin
@FixtureTrigger("Tube A", label = "A", armName = "master", armDescription = "Master fire")
val output1: DmxTrigger = DmxTrigger(universe, firstChannel, armChannelNo = firstChannel + 2)
```

A **one-shot trigger** (stage-view plan session 9, D15) is an output that spends something physical
when it fires — a confetti tube — so it is **its own attribute kind, not a `@FixtureAttribute`**. A
`DmxTrigger` is a channel and its **arm** channel, nothing more: it is not a `Slider` and carries no
transaction, so nothing that resolves an attribute by name — the programmer, a cue row, a Look row, a
palette, an FX target, Record, a surface fader — finds one, and nothing composes or crossfades
it. The Equinox Twin Shot MKII is the one fixture with triggers: `output1` (A) and `output2` (B),
fired through their shared `master`, which is no attribute either. The code calls the master the
trigger's *arm* channel (`armChannelNo`, `armName`).

- **The desk owns the channels.** `state/TriggerOutput.kt` (one per show, rebuilt on every register
  change) holds every trigger and master channel at idle outside a fire, **above
  composition and under park**, through the controllers' park source (`dmx/LayeredParkSource.kt`:
  park on top, the command output and then the trigger output under it, every `DbFixtureLoader.loadFixtures` handed
  `Show.outputSource`). A raw `updateChannel` on one of them is dropped (logged) rather than parked
  in the programmer's sideband; a **park at or above the fire threshold (51) is refused** on them —
  a park beats the trigger output, so it would be a held fire — while a park below it is a lock-out
  and allowed. A reload seeds them idle (`DbFixtureLoader` zeroes their buffer after the register
  rebuild), so no value carried across a repatch can raise one.
- **A fire is an event**, `state/EffectsService.kt`, and it **selects, then fires**, in the order
  the Twin Shot's manual gives ("activate channels 1 and 2 and then use the master to fire"): the
  tube's channel goes to `FIRE_LEVEL`, its cannon's master follows `FireTiming.selectLead` (100 ms)
  later, both stay high for `FireTiming.minimumFire` (2 s), then the master drops and the tube
  `FireTiming.releaseLag` (100 ms) after it. The lead and the lag put several Art-Net frames between
  the steps, so a lost frame cannot reorder them. One sequence serves one tube and many: *fire all
  loaded* selects every loaded tube in one frame and raises every master involved together,
  `selectLead` later. A tube fired while its partner's fire holds the master **joins** it — its
  channel rises under the master, which is the manual's order for a single output — and the master
  stays up until the later fire's end; a master never rises again under a tube whose fire has ended
  (that tube is dropped first). Three doors — a cue's **events** (§"Cue events" in
  `cues-engineering.md`), the cannon's hold-to-fire panel (`POST …/patches/{id}/fire`) and a MIDI `FireTrigger` — and **every
  one needs the desk's arm** (`POST …/effects/arm {on, seconds?}`): desk-wide, 60 s by default,
  dropped on a disarm, a lapse, a project switch or any stack stop, and runtime only. The arm is a
  gate, not a channel: armed or not, every channel sits idle outside a fire.
- **The panel holds a fire open.** Its fire (and *fire all loaded*) asks `hold: true` and answers a
  `holdId`; the fire stays open while the button is held and ends on `POST …/effects/release
  {holdId}`, never sooner than the minimum. The desk caps a held fire at `FireTiming.maxHold` (10 s),
  so a lost release ends it anyway, and a disarm, a lapse, a switch or going blind ends it at once.
  A cue event and a surface fire last the minimum. **Blind rehearses**:
  the fire is announced and drawn, nothing is sent, no arm or cartridge is needed and nothing is
  recorded — as is a fire a window asks to rehearse (`rehearse: true`, a window whose vis source is
  the programmer).
- **A real fire needs a cartridge** (pyro plan D1–D3). Which tubes hold one is the physical cannon,
  machine-local and set by the operator (`effect_cartridges`: patch uuid, trigger, `last_fired_at`;
  `PUT …/patches/{id}/cartridges {trigger?, fitted}`). No row is an empty tube: a new cannon, and
  every tube after step 20, fires nothing until switched on. Firing an empty tube warns (409
  `TRIGGER_NO_CARTRIDGE`, `effects.skipped` `NO_CARTRIDGE`) and sends nothing. A fire never clears the
  cartridge: it stamps `last_fired_at` and the tube fires again. Switching off deletes the row;
  switching on writes one with no fired time. The check, the selection and the stamp are one step under
  the service's lock, and until the stored cartridges are read at show start no real fire, and no
  switch, is allowed. A stored row read later, for a cannon patched since, never undoes a switch made
  this show: memory is the truth for a switched tube until the worker has written it.
- **One fire at a time per tube.** A tube fired again inside its last fire would only lengthen it on
  the channel, so the cannon would fire once while the desk said twice. That fire is refused instead: 409
  `TRIGGER_STILL_FIRING`, `effects.skipped` `STILL_FIRING` from a cue event or the surface, no stamp
  and no `effects.fired`.
- **Refused by name at every write boundary** (`fixture/TriggerGuard.kt`'s `TriggerIndex`): a Look
  row or FX, a palette row or FX, a cue row or ad-hoc FX, a programmer value, a live
  FX (`FxTargetFactory`, every door an FX is spawned through) and a surface binding naming a
  trigger or its arm — on a fixture, on a group with a cannon in it, or, for a row with no target
  of its own, by any trigger's name — answer 400 `TRIGGER_NOT_STORABLE` naming every refused row.
  Record and Update capture from the programmer, which can hold none, and a busk pad presses a record
  that can hold none. The sync importer strips such a row from an older archive, and a one-off pass at
  startup stripped the rows stored before this.

On the wire a trigger is a `TriggerAttributeDescriptor` (`type: "trigger"`, its channel, its arm
channel and its label) at the end of a fixture's `attributes` — so the cannon's panel can name its
tubes, and a client drawing controls from the list skips it. The DMX sheet names the channels
`Tube A (trigger)` and `Master fire (arm)`.

### @FixtureCommand — resets and lamp control

```kotlin
@FixtureCommand(
    label = "Reset scroller",
    description = "Recalibrates the gel scroller and the lenses (zoom and focus). …",
    holdMs = 3_000,
)
val resetScroller = DmxCommand(universe, firstChannel + 11, 149u, bandMin = 147u, bandMax = 152u)
```

A **fixture command** (fixture optics plan session 7, D13) is a level the fixture acts on when it is
held on a channel for a while — a reset, a lamp strike, a lamp off. A reset recorded into a Look
re-homes every head on every recall and a lamp off in a cue is a dark head for eight minutes, so a
command is, like a trigger, **its own kind, not a `@FixtureAttribute`**: a `DmxCommand` is a channel,
a level, the manual's band around it, an idle level and the preconditions it holds (`alongside`),
nothing more — not a `Slider`, no transaction — so nothing that resolves an attribute by name finds
one, and nothing composes or crossfades it. `FixtureCommands.of(fixture)` resolves a fixture's
commands (`fixture/FixtureCommand.kt`, cached per class like the triggers).

The library's commands:

| Type | Commands | Channel | Hold |
|---|---|---|---|
| ETC Source 4 Revolution | `reset`, `resetScroller`, `resetPanTilt`, `resetFrontModule`, `resetRearModule` | 12, dedicated | 3.5 s — the manual's 3 s (p15) plus margin |
| Robe ColorSpot 575 AT | `lampOn`, `lampOff`, `reset` and six partial resets | 6 (control), dedicated | 4 s — the chart's "at least 3 s" plus one |
| Martin MAC 250 | `reset`, `lampOn`, `lampOff` | 1 (shutter), shared with `strobe` | 5 s, 5 s, 6 s — lamp off "> 5 seconds"; the others estimates |
| Varytec Easymove XL 60, Shehds LED19 (both modes) | `reset` | dedicated (the old two-option `reset` setting) | 5 s, estimate |
| Equinox Fusion 100 Spot (5 / 15ch), Gear4music Orbit-70, Slender Beam Bar Quad 27ch | `reset` | shared with the setting it was an option of | 5 s, estimate |

- **Dedicated or shared, read from the fixture.** A command channel no attribute covers is
  *dedicated*: the desk owns it outright, holding it at its idle level (0) between commands, and a raw
  `updateChannel` on it is dropped (logged), as on a trigger channel. A channel an attribute drives is
  *shared*: composition owns it between commands, and the **band guard** — `CommandOutput` is also a
  `TransmitModifier` — sends any value inside a command's band as the channel's idle level, whatever
  wrote it (a typed `208` on the MAC's strobe, a programmer level, an FX, a script). That guard is
  the half of "no path can hold a reset" a name check cannot reach: `strobe = 208` is a strobe row by
  name. The five RESET setting options this session removed stay removed: `FixtureCommandsTest` fails
  if a shared channel's setting offers an option inside a command's band.
- **The desk holds it.** `state/CommandOutput.kt` (one per show) is a park-source layer beside the
  trigger output, **above composition and under park** (`Show.outputSource`: park, then the command
  and trigger outputs, which never own the same channel). A command holds its level — and every
  `alongside` channel at its level — for `holdMs`, then gives the channels back: a dedicated one
  straight to idle with no fade (the Revolution's manual: "then set the channel to 0% without timing
  or fading"), a shared one to whatever composition is sending. Held values bypass the transmit
  modifiers as a park does, so **a blackout or the Grand Master does not cut a hold short**.
- **What refuses a command**, each with its own code on the route: another command on the same unit
  (`COMMAND_BUSY` — one at a time per fixture; different fixtures run together), Blind
  (`COMMAND_BLIND` — it would reach the rig), a parked channel among those it holds (`COMMAND_PARKED`
  — a park beats the hold, so it would not reach the fixture), a show behind its venue on output
  (`VENUE_HOLD`, §"Behind, the hold and Update"), and the public listener unless an admin allows it
  (`REMOTE_COMMANDS_DISABLED`). A project switch or shutdown ends a hold as
  *interrupted*, as does a repatch that takes the fixture or its command away, and so does a park
  landing mid-hold on any channel the hold owns (its own or a precondition's — polled every 100 ms):
  the park would hide the rest of the hold from the fixture, so the request answers `completed:
  false` rather than claiming the full hold. The fixture panel greys out a command whose channels are
  parked before it is pressed. Nothing is persisted.
- **Preconditions are set, not refused.** Where the manual says a function needs other channels just
  so, the command declares them in `alongside` and the desk sets them for the hold: the MAC 250's
  reset and lamp off want the CTC filter, a static prism and the open gobo whenever the fixture's menu
  has disabled the DMX versions (its factory default — "a reset command can only be executed if…",
  DMX protocol notes 1 and 2), and the Robe's commands close the shutter. The Robe's chart puts its
  shutter condition on the 50–129 switch functions the desk does not expose, not on the lamp and
  reset bands; closing it anyway costs nothing during a reset or a strike, where a command the fixture
  ignored costs a trip up the ladder. A command whose precondition channel is parked is refused.
- **Parks.** A park that would itself be a command is refused live (`ParkSocket`, `park_channel`),
  passed over at the output and dropped from storage at show start (`Show.dropRefusedParks`): on a
  dedicated channel anything but idle (several manuals say only "Reset", with no bands), on a shared
  one a level inside a command's band. A park at idle on a dedicated channel is a lock-out and
  allowed. A reload seeds every dedicated command channel idle (`DbFixtureLoader`).
- **Refused by name at every write boundary**, beside the trigger refusal and on its three rules
  (`fixture/CommandGuard.kt`'s `CommandIndex`): a Look row or FX, a palette row or FX, a cue
  row or ad-hoc FX, a programmer value, a live FX (`FxTargetFactory`), a group FX and a
  surface binding naming a command — on a fixture, on a group with such a fixture in it, or, for a row
  with no target of its own, by any command's name — answer 400 `COMMAND_NOT_STORABLE` naming every
  refused row. `FixtureCommandsTest` keeps every command name clear of every attribute and trigger name
  in the library, since a generic row is refused by all of them. A **stored** Look or cue row is also
  refused by level, by the strip's own rule below (`CommandIndex.levelRefusal`): an attribute sharing a
  command's channel holding a level inside its band (`strobe = 210` on a MAC 250 is its reset), on the
  fixture by its type, on a group by every member's. So the write boundary and the strip agree, and
  no row is accepted only to vanish on the next import or clone. A Record whose programmer holds such
  a level is refused the same way, naming the row; the programmer itself may hold one, transiently,
  because the band guard sends it as idle.
- **Stored rows** were stripped once at startup and are stripped on every sync import
  (`models/commandRows.kt`'s `stripCommandRows`): by name (the Varytec's and the Shehds' old `reset = 255`), and by level — a
  Look or cue row on an attribute sharing a command's channel holding a level in its band (the Fusion's
  motor mode at 251, the Orbit's program at 200, the Slender's special function at 200, a MAC 250
  strobe row at 208–255), a group row judged by every member's type. Palette rows hold intents and
  FX their own parameters, so neither is judged by level; the band guard covers whatever they
  produce. A removed option is stored as a level, never a name, so nothing failed to load before the
  pass: a level in a band went out as idle.

On the wire a command is a `CommandAttributeDescriptor` (`type: "command"`: label, description,
`holdMs`, `confirm`, its channel, `dedicated`, `alongside`) at the very end of a fixture's
`attributes`, after any trigger — the panel's *Commands* menu reads it and a client drawing controls
from the list skips it. The DMX sheet names a dedicated command channel `Reset (command)` for one
command and `5 commands` for several; a shared one keeps its attribute's name. It runs over REST, `POST
/api/rest/projects/{id}/patches/{pid}/commands/{command}`, which answers when the hold ends
(`completed: false` when it was cut short) — no WS frame, the hold is the request — and from MCP's
`run_fixture_command` (`docs/mcp-engineering.md`). `describe_rig` lists each fixture's commands with
their hold and role. Every hold not in a manual is marked `// Estimate:` and checked on the rig by
`FU-MANUAL-S7-COMMANDS`.

**Roles** (venue-visit plan S6). A command also declares what it is across types, `role =
LAMP_ON | LAMP_OFF | RESET | OTHER` (default), so a bulk run can ask for "every lamp off" whatever
the fixture: each type's lamp strike and lamp off, and its **whole** reset — the Robe's *Total
reset*, the Revolution's *Reset fixture*, every other type's one reset — while partial resets stay
`OTHER`. A `LAMP_OFF` declares its `coolDownMs` (§"Bulk commands and Make rig safe"). A `LAMP_ON` also declares its `restrikeMs` (how long after the lamp went off it can be
struck again reliably) and its `strikeSpacingMs` (how long a bulk strike waits after it before the
next): the MAC 250's 8 minutes and 5 s are its manual's; the Robe's 5 minutes and 5 s are estimates
(`FU-MANUAL-VENUE-VISIT-S6`). `FixtureCommandsTest` holds every type to one command per role but
`OTHER`, a strike to a restrike and a spacing (no other role declares either), a lamp that strikes to
one that douses, a lamp-off to a `coolDownMs` of 1–30 minutes (no other role declares one), and
every type in the library to a whole reset. The descriptor carries `role` and `restrikeMs`, absent
for `OTHER`.

### Bulk commands and Make rig safe

The end of the night (venue-visit plan S6, D9, D14, D18, D19), in `state/RigSafetyService.kt` —
desk-owned, attached to each show as it starts, like the effects service — and
`state/BulkCommandRun.kt`.

- **A bulk run** is one role over the selection or the whole rig (`POST /projects/{id}/commands`
  `{role, targets?}`): the targets' fixtures — a head is its fixture, a group its members' — that have
  a command of that role, each started through the show's `CommandOutput` exactly as a single command
  is, so `COMMAND_BUSY`, a parked channel, Blind and the venue hold are met **per unit** and reported,
  never skipped silently. Blind and the hold also refuse the run whole up front. Lamp-offs and resets
  start together; a **strike is staggered** — one unit at a time, the next a unit's own
  `strikeSpacingMs` after it — and a unit still inside its restrike time is `WAITING` with when it can
  strike, units ready sooner going first; a refused unit spends no spacing. One run at a time on the
  desk (`COMMAND_RUN_BUSY`); *Cancel* stops what has not started and lets a running hold finish. A
  project switch drops the run with the show.
- **The restrike ledger** records when each unit's lamp went off — from every door, a single command
  and MCP's included, through `CommandOutput`'s end hook, a hold that ran its full time only — and a
  strike that runs its time clears it. The hook runs before the hold's `done` completes, so a run
  that waits on its holds, and a single command's answer, already see the ledger they leave. A strike
  also marks its lamp **struck** as it starts, however it ends, and only a lamp-off that runs its time
  clears the mark (and restarts that lamp's off time); a strike cut short keeps its lamp's restrike
  time but leaves it struck. Runtime only: a restart forgets both.
- **Make rig safe** (`POST …/rig-safe` `{targets?}`) is a lamp-off run over every lamped unit, or the
  selection's, then *Make rig safe*'s blackout, then **Ready to switch off** — only when every lamped
  unit **on the rig** is known off: the ledger holds it as off, by this run or an earlier lamp-off,
  and it is not struck — so a strike started during the run, still running at its end or not, keeps
  its lamp from counting. The run's end reads both under the lock a strike's start hook clears ready
  under, so a strike starting at that moment is either counted or clears ready as it starts. So a
  selection's run is ready only if the lamps outside it were already off; otherwise the rig is blacked
  out and not ready, naming the lamps not known off. A park that holds a level stays lit through the
  blackout and does not keep the rig from ready (Chris, 2026-10-15). The blackout is
  `GlobalScalerStateHolder.safeBlackout`, a second blackout ORed into the same transmit modifier as
  the persisted one: per project, **runtime only** (a desk restarted next day must not boot dark with
  nothing on screen saying why) and independent of the MIDI `Blackout` toggle — a surface's Blackout
  LED and `surfaceScaler.state` report the persisted blackout alone, and its button toggles only that.
  Holds and parks bypass it as they bypass the other.
- **Ready waits for the lamps to cool.** A lamp-off declares `coolDownMs`: how long the fixture's fan
  must run after the lamp goes off before its mains can be cut (the MAC 250's and the Robe's 5 minutes
  are estimates, `FU-MANUAL-VENUE-VISIT-S6`). The ledger keeps each lamp's cool time beside its
  restrike, and a rig made safe whose last lamp is still cooling is **cooling**, not ready:
  `coolingUntilMs` on the snapshot, `coolingRemainingMs` on the frame, counted down on every window.
  The service checks the clock again at least every second until the time has passed, then
  republishes. Output resuming ends the rig's cool-down as it ends ready, but each lamp's own
  `coolRemainingMs` stays on `lampsOff`, so the amber *not ready* banner still says when the mains
  may be cut. A lamp-off sent to a lamp the ledger already holds as off keeps the time it went off,
  so making the rig safe again does not restart a cool-down (or a restrike). *Quit desk* is allowed
  while cooling, since quitting cuts no fixture's power, and the window that quit counts the
  cool-down out on its *The desk has quit* screen.
- **Ready lasts only while it is true** (D14). It clears on anything that sends output again: the
  provenance revision moving (`ProvenanceService.programmerRevision` — every programmer write, cue
  layer change, FX start or stop, park and Look republish, never a crossfade tick), any command
  but a lamp-off starting (`CommandOutput`'s start hook), the blackout released, or another show
  attached. The blackout itself stays until *Undo* or *Release*.
- **Undo** (`POST …/rig-safe/undo`, D18) strikes, staggered and restrike-aware, the lamps *Make rig
  safe* turned off — never a lamp that was already off when it ran — then releases the blackout once
  the strikes have run (or been refused). Which units is remembered **per project** while the desk runs, so a switch away and back still offers
  it; a struck unit is forgotten, one that failed stays for another try. Cancelled, it leaves the
  blackout. *Release* (`POST …/rig-safe/release`) lifts the blackout alone and keeps what Undo would
  strike. While a run is in flight — until its end has been acted on — another run, *Undo* and
  *Release* are refused (`COMMAND_RUN_BUSY`). The frame's `run.finished` means the same: it is set
  only once that end has been acted on — the blackout, *Undo*'s lamps, `notOff` — never as soon as
  the last hold ends, so no window sees a finished run without them, and a window that sees one
  finished may send *Undo* or *Release* without meeting `COMMAND_RUN_BUSY`.
- **Quit desk** (`POST /install/quit` `{force?, skipBackup?}`, D13) is separate (D9): admin only, refused on the
  public listener whatever the role (`QUIT_LOCAL_ONLY`), and `RIG_NOT_SAFE` unless the rig is ready,
  made safe and cooling, or the caller sends `force`. It answers 202, backs up first when the desk backs
  up on quit, for at most 15 minutes (`backingUp`, `docs/cloud-engineering.md` §"Backups"; `skipBackup`
  ends the wait) and exits 0 half a second later (2.5 s after a
  backup); the JVM's shutdown hooks stop the server and close the database, pending writes first
  (`docs/database-engineering.md` §"The WAL and a quit"). The Windows launcher exits with a backend that
  exits — 0 for 0 — and never restarts it (`launcherExitCode`). Under `./gradlew run` the build ends `BUILD SUCCESSFUL`: the launcher's own `run` runs only as `./gradlew :launcher:run`,
  so a bare `run` no longer goes on to start a second desk after the first quits.

Every operation is REST and answers the run it started; every window follows it on `rigSafety.state`
(`docs/websocket-engineering.md` §"Rig safety"). Bulk runs, Make rig safe, Undo and Release are held
to `requireCommandsAccess` on the public listener, and are runtime gestures on a venue
(`projectWriteGuard.kt`). The UI is the Grand Master panel's **Rig** row and the banner every window
draws under the app header (`frontend/CLAUDE.md` §"Make rig safe and Quit desk").

## Transaction Pattern

Fixtures require a `ControllerTransaction` to read/write values. This ensures:

1. **Batched updates**: Multiple channel changes apply atomically
2. **Read-after-write consistency**: Reading a value you just set returns the new value
3. **Cross-universe atomicity**: Changes to multiple universes apply together

### Usage

```kotlin
// Create transaction from controllers
val transaction = ControllerTransaction(controllers)

// Get fixtures bound to transaction
val fixturesWithTx = fixtures.withTransaction(transaction)
val hex = fixturesWithTx.fixture<HexFixture>("front-wash")

// Make changes (queued, not sent yet)
hex.dimmer.value = 255u
hex.rgbColour.value = Color.BLUE

// Apply all changes
transaction.apply()
```

### withTransaction() Method

Each fixture class implements:

```kotlin
override fun withTransaction(transaction: ControllerTransaction): HexFixture
```

This creates a new fixture instance with the same configuration but bound to the given transaction. The original fixture remains unchanged.

## Fixtures Registry

The `Fixtures` class manages:
- Controller registration
- Fixture registration with grouping
- Change notification

### Registration

```kotlin
fixtures.register {
    val controller = addController(ArtNetController(Universe(0, 0)))

    addFixture(
        HexFixture(Universe(0, 0), "front-1", "Front Wash 1", 1, 1),
        "front", "wash"  // Group names
    )
    addFixture(
        HexFixture(Universe(0, 0), "front-2", "Front Wash 2", 13, 2),
        "front", "wash"
    )
}
```

### Fixture Groups

Fixtures can belong to multiple groups for batch operations:

```kotlin
val frontFixtures = fixtures.fixtureGroup("front")
frontFixtures.forEach { it.blackout() }
```

## Adding a New DMX Fixture

### Step 1: Create the Class

```kotlin
@FixtureType("my-fixture")
class MyFixture(
    universe: Universe,
    key: String,
    fixtureName: String,
    firstChannel: Int,
    transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, CHANNEL_COUNT, key, fixtureName),
    WithDimmer,           // If it has a dimmer
    WithColour            // If it has RGB
{
    companion object {
        const val CHANNEL_COUNT = 8  // Total DMX channels
    }

    // Copy constructor for withTransaction()
    private constructor(
        fixture: MyFixture,
        transaction: ControllerTransaction,
    ) : this(
        fixture.universe,
        fixture.key,
        fixture.fixtureName,
        fixture.firstChannel,
        transaction,
    )

    override fun withTransaction(transaction: ControllerTransaction) =
        MyFixture(this, transaction)
```

### Step 2: Define Attributes

Map each DMX channel to an attribute:

```kotlin
    // Channel 1: Dimmer
    @FixtureAttribute
    override val dimmer = DmxSlider(transaction, universe, firstChannel)

    // Channels 2-4: RGB
    @FixtureAttribute
    override val rgbColour = DmxColour(
        transaction, universe,
        firstChannel + 1,  // Red
        firstChannel + 2,  // Green
        firstChannel + 3   // Blue
    )

    // Channel 5: Mode selector
    enum class Mode(override val level: UByte) : DmxFixtureSettingValue {
        MANUAL(0u),
        AUTO(128u),
    }

    @FixtureAttribute
    val mode = DmxFixtureSetting(transaction, universe, firstChannel + 4, Mode.entries.toTypedArray())
}
```

### Step 3: Register in Script

```kotlin
fixtures.register {
    addController(ArtNetController(Universe(0, 0)))

    addFixture(MyFixture(Universe(0, 0), "my-1", "My Fixture 1", 1))
}
```

## DMX Channel Layout Reference

When implementing fixtures, refer to the manufacturer's DMX chart. Common patterns:

| Pattern | Channels | Example |
|---------|----------|---------|
| Dimmer only | 1 | Simple dimmer pack |
| RGB | 3 | LED wash |
| RGBW | 4 | LED wash with white |
| RGBAW+UV | 6 | HexFixture style |
| Full feature | 8-16 | Moving heads, complex LEDs |

## Multi-Mode Fixtures

Many professional fixtures support multiple DMX channel modes (personalities), selectable via DIP switches. For example, a fixture might offer:
- **6-channel mode**: Basic control (dimmer, strobe, color presets)
- **14-channel mode**: Per-head control with global dimmer
- **27-channel mode**: Full control with fine positioning

### Infrastructure

Two interfaces support multi-mode fixtures:

#### DmxChannelMode

```kotlin
interface DmxChannelMode {
    val channelCount: Int   // Number of DMX channels
    val modeName: String    // Human-readable name
}
```

#### MultiModeFixtureFamily

```kotlin
interface MultiModeFixtureFamily<M : DmxChannelMode> {
    val mode: M
    val familyName: String  // Auto-derived from class name
}
```

### Implementation Pattern

Use a **sealed class hierarchy** where:
- The sealed base class contains shared enums and common functionality
- Each mode is a distinct subclass with its own `@FixtureType` annotation
- Each subclass implements only the traits available in that mode

```kotlin
sealed class MyBarFixture(
    universe: Universe,
    firstChannel: Int,
    channelCount: Int,  // Passed from subclass
    key: String,
    fixtureName: String,
    protected val transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, channelCount, key, fixtureName),
    MultiModeFixtureFamily<MyBarFixture.Mode>
{
    // Mode enum
    enum class Mode(
        override val channelCount: Int,
        override val modeName: String
    ) : DmxChannelMode {
        MODE_6CH(6, "6-Channel"),
        MODE_14CH(14, "14-Channel")
    }

    // Shared enums for all modes
    enum class Colour(override val level: UByte) : DmxFixtureSettingValue {
        RED(10u), GREEN(20u), BLUE(30u)
    }

    // Mode-specific subclasses
    @FixtureType("my-bar-6ch")
    class Mode6Ch(...) : MyBarFixture(..., 6, ...), WithDimmer {
        override val mode = Mode.MODE_6CH
        // 6-channel attributes...
    }

    @FixtureType("my-bar-14ch")
    class Mode14Ch(...) : MyBarFixture(..., 14, ...),
        WithDimmer, MultiElementFixture<Head>
    {
        override val mode = Mode.MODE_14CH
        // 14-channel attributes + per-head control...
    }
}
```

### Per-Head Control with MultiElementFixture

For fixtures with multiple independently controllable elements (e.g., a bar with 4 heads), combine multi-mode with `MultiElementFixture`:

```kotlin
// Define head classes inside the sealed base
abstract inner class Head(
    override val elementIndex: Int,
    protected val headTransaction: ControllerTransaction?
) : FixtureElement<MyBarFixture> {
    override val parentFixture get() = this@MyBarFixture
    override val elementKey get() = "${key}.head-$elementIndex"
}

// Basic head for simpler modes
inner class BasicHead(
    elementIndex: Int,
    headTransaction: ControllerTransaction?,
    private val headFirstChannel: Int
) : Head(elementIndex, headTransaction), WithPosition {
    override val pan = DmxSlider(headTransaction, universe, headFirstChannel)
    override val tilt = DmxSlider(headTransaction, universe, headFirstChannel + 1)
}

// Full head for advanced modes
inner class FullHead(...) : Head(...), WithPosition {
    // Additional attributes like fine control, speed, etc.
}
```

### Example: SlenderBeamBarQuadFixture

The Equinox Slender Beam Bar Quad demonstrates all these patterns:

| Mode | Channels | Traits | Description |
|------|----------|--------|-------------|
| `Mode1Ch` | 1 | - | Show presets only |
| `Mode6Ch` | 6 | Dimmer, Strobe | Basic global control |
| `Mode12Ch` | 12 | MultiElementFixture<BasicHead> | Per-head control, no global dimmer |
| `Mode14Ch` | 14 | Dimmer, Strobe, MultiElementFixture<BasicHead> | Global + per-head |
| `Mode27Ch` | 27 | Dimmer, Strobe, MultiElementFixture<FullHead> | Full control with fine channels |

**Usage:**
```kotlin
// Register a 14-channel mode fixture
val beamBar = SlenderBeamBarQuadFixture.Mode14Ch(
    universe, "beam-bar-1", "Beam Bar 1", 1, 1
)

// Global control
beamBar.dimmer.value = 255u
beamBar.strobe.fullOn()

// Per-head control
beamBar.head(0).pan.value = 128u
beamBar.head(0).colourWheel.setting = SlenderBeamBarQuadFixture.Colour.RED

// All heads same color
beamBar.setAllHeadsColour(SlenderBeamBarQuadFixture.Colour.BLUE)
```

## File Reference

| File | Purpose |
|------|---------|
| `Fixture.kt` | Sealed base class |
| `DmxFixture.kt` | DMX-specific base with addressing |
| `FixtureType.kt` | Class annotation |
| `FixtureAttribute.kt` | Attribute annotation |
| `attribute/Slider.kt` | Single-value interface, AggregateSlider |
| `attribute/Colour.kt` | RGB colour interface, AggregateColour |
| `attribute/Position.kt` | Position interface |
| `attribute/Strobe.kt` | Strobe interface |
| `trait/WithDimmer.kt` | Dimmer trait |
| `trait/WithColour.kt` | Colour trait |
| `trait/WithStrobe.kt` | Strobe trait |
| `trait/WithUv.kt` | UV trait |
| `trait/WithPosition.kt` | Position trait |
| `dmx/DmxSlider.kt` | DMX slider implementation |
| `dmx/DmxColour.kt` | DMX RGB implementation |
| `dmx/DmxFixtureSetting.kt` | DMX enum mapping |
| `group/attribute/GroupSlider.kt` | AggregateSlider for groups |
| `group/attribute/GroupColour.kt` | AggregateColour for groups |
| `group/GroupExtensions.kt` | Extension properties for groups |
| `DmxChannelMode.kt` | Multi-mode channel configuration interface |
| `MultiModeFixtureFamily.kt` | Multi-mode fixture marker interface |
| `show/Fixtures.kt` | Registry and transaction wrapper |
| `models/RigScope.kt` | The rig scope: every project-scoped rig read (§"The rig scope") |
| `models/VenueLinks.kt` | Every foreign key into a venue-ownable table, and its re-point |
| `venue/VenueVersions.kt`, `venue/VenueDiff.kt` | A venue's versions and the output/drawing diff (§"Venue versions") |

## Existing Fixture Implementations

Every type `FixtureTypeRegistry` serves, as `GET /fixture-types` answered it at the fixture optics
plan's session 5 (2026-10-04). **Capabilities** is the type's `capabilities` list — what a palette
or an FX can find on it — and a type's full beam vocabulary is in its descriptors
(§"Beam vocabulary"). Classes are in `fixture/dmx/`; a multi-mode family is a sealed class with one
`@FixtureType` per mode.

| Class | Type key | Model — mode | Channels | Capabilities |
|---|---|---|---|---|
| `AdjFogFuryJettFixture.Mode7Ch` | `adj-fog-fury-jett-7ch` | ADJ Fog Fury Jett — 7-Channel (Fog + RGBA + Strobe + Dimmer) | 7 | dimmer, colour, amber, strobe |
| `China2CellLedBlinderFixture` | `china-2-cell-led-blinder-8ch` | China 2-Cell LED Blinder | 8 | dimmer, strobe, multi-element, colour |
| `EquinoxTwinShotMkIIFixture` | `equinox-twin-shot-mkii` | Equinox Twin Shot MKII | 3 | — |
| `EquinoxUvPowerFloodFixture` | `equinox-uv-power-flood-8ch` | Equinox UV Power Flood | 8 | dimmer, uv, strobe, multi-element · fixed 60° lens · rows rest at full |
| `Fusion100SpotMkIIFixture.Mode15Ch` | `fusion-100-spot-mkii-15ch` | Equinox Fusion 100 Spot MKII — 15-Channel (Full Control) | 15 | dimmer, position, strobe · fixed 10° lens |
| `Fusion100SpotMkIIFixture.Mode5Ch` | `fusion-100-spot-mkii-5ch` | Equinox Fusion 100 Spot MKII — 5-Channel (Basic) | 5 | position · fixed 10° lens |
| `Fusion100SpotMkIIFixture.Mode8Ch` | `fusion-100-spot-mkii-8ch` | Equinox Fusion 100 Spot MKII — 8-Channel (Standard) | 8 | dimmer, position · fixed 10° lens |
| `Gear4MusicOrbit70Fixture.Mode13Ch` | `gear4music-orbit-70-13ch` | Gear4music Orbit-70 — 13-Channel | 13 | dimmer, colour, position, white, strobe |
| `Gear4MusicSolParty12BFixture` | `gear4music-sol-party-12b-8ch` | Gear4music SOL Party 12B | 8 | dimmer, colour |
| `GenericDimmerFixture` | `generic-dimmer` | Generic Single-channel dimmer | 1 | dimmer |
| `HazerFixture` | `hazer` | — | 2 | — |
| `HexFixture` | `hex` | Chauvet Freedom Par Hex | 12 | dimmer, colour, white, amber, uv, strobe |
| `ImgStageLineWash42LedFixture.Mode13Ch` | `imgstageline-wash-42led-13ch` | IMG Stageline Wash-42LED — 13-Channel | 13 | dimmer, colour, position, white, strobe · fixed 10° lens |
| `KamLiteobar252Fixture` | `kam-liteobar-252-11ch` | Kam Liteobar 252 | 11 | strobe, multi-element, colour |
| `LaserworldCS1000RGBMk3Fixture` | `laserworld-cs1000rgb-mk3` | Laserworld CS-1000RGB MK3 | 13 | — |
| `LedLightbar12PixelFixture.Mode10Ch` | `led-lightbar-12-pixel-10ch` | Showtec LED Lightbar 12 Pixel — 10-Channel (2 Sections) | 10 | dimmer, strobe, multi-element, colour |
| `LedLightbar12PixelFixture.Mode12Ch` | `led-lightbar-12-pixel-12ch` | Showtec LED Lightbar 12 Pixel — 12-Channel (Full Features) | 12 | dimmer, colour, white, strobe |
| `LedLightbar12PixelFixture.Mode18Ch` | `led-lightbar-12-pixel-18ch` | Showtec LED Lightbar 12 Pixel — 18-Channel (4 Sections) | 18 | dimmer, strobe, multi-element, colour |
| `LedLightbar12PixelFixture.Mode48Ch` | `led-lightbar-12-pixel-48ch` | Showtec LED Lightbar 12 Pixel — 48-Channel (Pixel Control) | 48 | multi-element, colour |
| `LedLightbar12PixelFixture.Mode4ChProgram` | `led-lightbar-12-pixel-4ch-program` | Showtec LED Lightbar 12 Pixel — 4-Channel (Programs) | 4 | strobe |
| `LedLightbar12PixelFixture.Mode4ChRgbw` | `led-lightbar-12-pixel-4ch-rgbw` | Showtec LED Lightbar 12 Pixel — 4-Channel (RGBW) | 4 | colour, white |
| `LedLightbar12PixelFixture.Mode6Ch` | `led-lightbar-12-pixel-6ch` | Showtec LED Lightbar 12 Pixel — 6-Channel (Dimmer + RGBW) | 6 | dimmer, colour, white, strobe |
| `LightstripFixture` | `lightstrip` | — | 5 | colour, white |
| `LightstripRgbFixture` | `lightstrip-rgb` | Generic RGB lightstrip | 3 | colour |
| `MartinMac250Fixture.Mode4Ch` | `martin-mac-250-mode-4` | Martin MAC 250 | 13 | dimmer, position, strobe |
| `RobeColorSpot575Fixture.Mode2Ch` | `robe-color-spot-575-mode-2` | Robe ColorSpot 575 AT | 19 | dimmer, position, strobe |
| `Scantastic4Fixture.Mode12Ch` | `scantastic-4-12ch` | Equinox Scantastic 4 — 12-Channel (Per-Head) | 12 | multi-element, position · fixed 11° lens |
| `Scantastic4Fixture.Mode17Ch` | `scantastic-4-17ch` | Equinox Scantastic 4 — 17-Channel (Full Control) | 17 | strobe, multi-element, position · fixed 11° lens |
| `Scantastic4Fixture.Mode8Ch` | `scantastic-4-8ch` | Equinox Scantastic 4 — 8-Channel (Macro/Effect) | 8 | strobe · fixed 11° lens |
| `ShehdsLed19RgbwFixture.Mode16Ch` | `shehds-led19-rgbw-16ch` | Shehds LED 19x15W RGBW Zoom — 16-Channel | 16 | dimmer, colour, position, white, strobe |
| `ShehdsLed19RgbwFixture.Mode24Ch` | `shehds-led19-rgbw-24ch` | Shehds LED 19x15W RGBW Zoom — 24-Channel | 24 | dimmer, position, strobe, multi-element, colour |
| `ShowSoundLedBeamRingFixture.Mode14Ch` | `show-sound-ledbeamring-14ch` | Show-Sound LEDBEAMRING — 14-Channel | 14 | dimmer, position, strobe · fixed 3° lens · LED ring |
| `SlenderBeamBarQuadFixture.Mode12Ch` | `slender-beam-bar-quad-12ch` | Equinox Slender Beam Bar Quad — 12-Channel (Per-Head) | 12 | multi-element, position |
| `SlenderBeamBarQuadFixture.Mode14Ch` | `slender-beam-bar-quad-14ch` | Equinox Slender Beam Bar Quad — 14-Channel (Global + Per-Head) | 14 | dimmer, strobe, multi-element, position |
| `SlenderBeamBarQuadFixture.Mode1Ch` | `slender-beam-bar-quad-1ch` | Equinox Slender Beam Bar Quad — 1-Channel (Show Presets) | 1 | — |
| `SlenderBeamBarQuadFixture.Mode27Ch` | `slender-beam-bar-quad-27ch` | Equinox Slender Beam Bar Quad — 27-Channel (Full Control) | 27 | dimmer, strobe, multi-element, position |
| `SlenderBeamBarQuadFixture.Mode6Ch` | `slender-beam-bar-quad-6ch` | Equinox Slender Beam Bar Quad — 6-Channel (Basic Control) | 6 | dimmer, strobe |
| `Source4RevolutionFixture.BaseFrame31Ch` | `etc-source4-revolution-base-frame` | ETC Source 4 Revolution | 31 | dimmer, position |
| `StarClusterFixture` | `starcluster` | — | 5 | — |
| `UVFixture` | `uv` | — | 1 | dimmer, uv |
| `VarytecEasymoveXl60SpotFixture.Mode11Ch` | `varytec-easymove-xl-60-spot-11ch` | Varytec Easymove XL 60 Spot — 11-Channel | 11 | dimmer, position, strobe |
| `WhexFixture` | `whex` | — | 12 | dimmer, colour, white, amber, uv, strobe |

## Infrastructure fixtures

Some patches are real DMX but not lighting: a dimmer channel switching a hazer's hard power, a
relay, a fan. `DaoFixturePatches.infrastructure` (boolean, default false) marks one. An
infrastructure fixture is **hidden from every operator surface except the Patches view** (where the
flag is set, as a checkbox in the edit form and the patch sheet's *Role* column) **and the Channels
view** (where its raw channels are driven). It is never offered as a target.

It is presentational, like `stageHidden`, and deliberately so:

- It still patches, outputs and takes part in anything that already names it — a group, a cue, a
  Look row, an FX, a surface binding. Hiding is about what the operator is *offered*, not what
  the desk *does*. Nothing sweeps references when the flag is set.
- It implies `stageHidden` on the Stage without writing it: the Stage never shows infrastructure
  under any flag, not even as the selected patch the picker keeps drawn.

Where the rule lives:

| Layer | What |
|---|---|
| `FixturePatchDto` / `CreatePatchRequest` / patch `PUT` | The field. The PUT applies it **without a rebuild** (`PUT_KEYS_WITHOUT_REBUILD`) — the loader builds nothing from it — and, when it flips, calls `Fixtures.announceFixturesChanged()` so every window refetches `GET /fixtures` and drops (or regains) the fixture, without tearing down every controller of a live rig for a view flag. It is **not** in `METADATA_ONLY_PUT_KEYS`, because that set is also the bulk placement route's allowlist, and that route announces nothing: the bulk route refuses it. |
| `Fixtures.FixturePatchMetadata.infrastructure` / `isInfrastructure` / `operatorFixtures` / `infrastructureKeys()` | The running show's copy, set by `DbFixtureLoader`. Every `setPatchMetadata` caller passes the flag through, or a metadata-only edit (a gel) would reset it. `operatorFixtures` is the register minus infrastructure under one read lock — what a server-side "every fixture" that *offers* reads. |
| `DmxFixtureDetails.infrastructure` (`GET /fixtures`) | What the frontend filters on. The list still **carries** the fixture, so a key a cue or group holds still resolves. |
| `BuskRigOrder` / `DeskSelection` | The empty rig's *steps* leave it out (`operatorFixtures`), mirrored by the client's `effectiveRig`, so *All* / *Next* / *Invert* never reach a power dimmer. A group that contains one still steps as the group; a tile placed before the flag was set stays. `positions()` still ranks it: ordering a head a caller already named (a fan) is not offering one. |
| `POST /palettes/resolve` | Empty `targets` ("the whole patch", the palette editor's *Resolves to* panel) is `operatorFixtures`; a target that names one still resolves it. |
| `RigBriefing` (`describe_rig`), `get_current_state` | The briefing lists it under its own *Infrastructure* heading; `get_current_state`'s fixture list marks it `infrastructure: true`. |
| MCP `patch_fixtures` / `get_patch` | Take and report `infrastructure`; a row that omits it leaves an existing fixture's flag alone. |
| Sync | `FixturePatchJson.infrastructure`, an optional field with a false default — no `formatVersion` bump. |

In lighting-react, views that list or offer fixtures read `useVisibleFixtureListQuery` /
`useVisiblePatchListQuery` (or apply `lib/infrastructure.ts`'s `withoutInfrastructure`); views that
only resolve a key they already hold read the raw lists.

## Head numbers

`DaoFixturePatches.headNumber` is the operator's number for a head — what ChamSys MagicQ calls a
head number, other desks a fixture or channel number. It exists because a show migrated from another
console is keyed on those numbers (the patch export lists them, the operator calls fixtures by them),
and a key like `lx1-spot-3` is not what anyone says on headset. It is optional and presentational: the
loader never reads it, so a write never rebuilds the rig.

- **Storage**: `head_number`, nullable integer, `MIN_HEAD_NUMBER` 1 to `MAX_HEAD_NUMBER` 99999
  (`models/fixturePatches.kt`). Null is unnumbered.
- **Unique within a project, at the write boundary — not by an index.** `POST /patches` and
  `PUT /patches/{id}` answer 409 naming the head that holds the number (`headNumberHolder` /
  `headNumberTaken` in `routes/projectPatches.kt`); a bad value (out of range, a fraction, a string)
  is a 400 from `parseHeadNumber`, never the 500 `nullableInt()` would throw. No unique index, for
  two reasons: a sync import of two peers' merged numbers must import rather than fail, and a
  renumber that swaps two heads has to pass through a state where both hold one number.
- **The bulk route renumbers atomically.** `headNumber` is in `METADATA_ONLY_PUT_KEYS`, so
  `PUT /patches/placements` accepts it, and `headNumberClashes` judges uniqueness against the rig **as
  it will stand** once the batch lands — every stored number, overridden by each entry not refused —
  iterated to a fixpoint, because refusing one entry leaves its head on its old number, which a
  sibling may have been moving onto. Every batch entry sharing a number is refused; a head outside
  the batch keeps its own. It is the one key on that route with a uniqueness rule, and it is why the
  patch list's *Set* over several heads is one request rather than the ordered PUTs the Key
  column needs.
- **Sync**: `FixturePatchJson.headNumber` (formatVersion 16 — `docs/sync-engineering.md`
  §"Version 16 — head numbers"). Imported as stored; the patch list rings a shared number rather than
  anything refusing it.
- **MCP**: `patch_fixtures` takes `headNumber` per row (absent leaves it, `null` clears) and checks
  uniqueness against the patch as it will stand, as it does overlaps; `get_patch` reports it, and
  `describe_rig` lists it beside each key (`head 12, key=…`) — read from the patch, since the live
  registry carries none — so "head 12 at full" is something a model can act on.
- **Not on `GET /fixtures`**, deliberately, yet: nothing outside the patch views reads it. Carrying it
  there means adding it to `Fixtures.FixturePatchMetadata` (every `setPatchMetadata` caller passes it)
  and announcing `fixturesChanged` when it moves, as `infrastructure` does.
- **Frontend**: the patch list's *Head* column (Set over N numbers them consecutively from the typed
  one, in visible-row order, through the bulk route; Clear unnumbers), and a *Head number* field in
  the add and edit forms (`frontend/src/lib/headNumber.ts`).

## Stage geometry & coordinate system

Fixture patches carry physical-world geometry on `DaoFixturePatches` so the
frontend can render an FOH (Front-of-House) 3D view. Per-project stage
dimensions live on `DaoProjects` and bound the rendered scene. Both are
synced — a project travels with the rig layout it was designed for.

### Coordinate system (FOH-relative)

Right-handed, **Z-up**, units = **metres**. Origin = stage centre at deck
level. Z-up matches the convention used by most theatrical lighting CAD tools
(Capture, Wysiwyg) and by stage-design intuition ("the stage is the floor;
height goes up from it"):

| Axis | + direction                  | Notes                                       |
|------|------------------------------|---------------------------------------------|
| X    | audience-right               | "stage left" in actor terms                 |
| Y    | upstage                      | away from the audience (0 = downstage edge) |
| Z    | up                           | height above the deck (0 = deck level)      |

Negative values are valid: `stageX < 0` is audience-left, `stageY < 0` is
in front of the downstage edge (thrust, runway), `stageZ < 0` is below deck
(orchestra pit, traps).

Patch validation accepts any finite value in ±500 m on each axis — generous
enough for any real venue, tight enough to catch unit mistakes (mm, pixels).

`baseYawDeg` rotates about Z (up). `basePitchDeg` rotates about X. Numerically
unchanged from v2 — only the axis labels swapped. `baseRollDeg` (sync v17) is the third turn,
applied first: the body's `YXZ` Euler is `(pitch, yaw, roll)` in three.js space.

### Per-patch fields

Defined on `DaoFixturePatches` and surfaced through `FixturePatchDto`. Every
field is nullable; an unplaced fixture has `null` on all six.

| Column          | Meaning                                                         |
|-----------------|-----------------------------------------------------------------|
| `stage_x`       | X position in metres (FOH-relative — see table above).          |
| `stage_y`       | Y position in metres (depth into the stage).                    |
| `stage_z`       | Z position in metres (height above deck).                       |
| `base_yaw_deg`  | Body rotation around Z. 0° = pointing toward the audience (along −Y); +yaw rotates toward audience-right. Stored ±360°; renderers should reduce mod 360. |
| `base_pitch_deg`| Body rotation around X. 0° = horizontal; +pitch aims the fixture down. |
| `base_roll_deg` | Body rotation around its local Z (three.js), applied before pitch and yaw — it tips the body sideways in its own X–Y plane. For a moving head that lays it on its side; it is not a spin about the beam. ±180°; null is 0. |

Roll was left out until a fixture needed it, and a lightstrip did: its length runs along the body's
own X, which pitch turns *about* and yaw swings *round*, so with yaw and pitch alone a strip is
always level — a ring's upright sides were drawn lying flat at the right height. Roll 90 stands one
on end. It is stored on the patch and on each extra placement (`fixture_patch_placements`), so one
side of a run can stand while another lies along the deck; the placement mirror (`mirroredPlacement`)
negates it with the yaw, as a reflection across x = 0 does. The Stage view's rotate gizmo edits yaw
and pitch only and leaves a stored roll alone; the patch form's *Base orientation* takes all three.
The aim solve composes it too (`aimAt` / `beamDirection` below), so a head hung on its side aims
true.

#### Rigging-relative offsets

When `rigging_id` is set, `stage_x` / `stage_y` / `stage_z` are interpreted as
**offsets in the rigging's local frame** rather than absolute world
coordinates. World position is computed by composing the rigging's pose
(position + yaw/pitch/roll) with the patch offset:

```
world = rigging.position + R(yaw, pitch, roll) · (stage_x, stage_y, stage_z)
```

The REST DTO carries only the raw offsets — `stageX/Y/Z`, rigging-frame or
world depending on `riggingUuid` — and every reader composes the world position
itself, by one rule: `worldPosition` in `show/StageCoords.kt` on the desk (the
aim solve, `describe_rig`), and its mirror `worldPositionLighting` in the
frontend's `lib/stageCoords.ts` (the Stage view, Positions, the cue cards).

`base_yaw_deg` / `base_pitch_deg` / `base_roll_deg` are the fixture body's
orientation **in the world**, not in the rigging's frame: a rigging's pose
**places** a fixture but does not turn it. A fixture clamped square on a truss
yawed 20° is drawn square to the stage until its own `baseYawDeg` is set to 20
too — the rule §"Aiming a head at a point" states and `FixtureAim` solves by.

### Extra placements (paired dimmers)

A paired dimmer drives two lanterns from one DMX address — an SL and an SR unit on one bar, say.
That is **one fixture** to control (one address, one level, one row in every cue, group and FX
target) and **two objects** on the stage. So the patch is made once, keeps its own placement in the
columns above, and lists its other lanterns in `fixture_patch_placements`
(`models/fixturePatchPlacements.kt`): per entry a `rigging_id`, `stage_x/y/z`, `base_yaw_deg`,
`base_pitch_deg`, `base_roll_deg`, a short `label` (e.g. "SR") and a `sort_order`. The geometry follows the patch's
rules exactly, rigging-relative offsets included. A placement carries none of the fixture's own facts
(type, beam angle, gel, kind override, hidden), which a paired lantern shares — except its
**lantern and focus** (§"Lanterns and focus"): a pair can be two different lanterns, and each is
focused on its own.

Why placements and not two patches at one address: two patches would be two fixtures the desk can
set to different values while only one channel exists, the overlap check would have to be relaxed,
and every group, cue and the DMX sheet would count the pair twice. A placement cannot be driven
apart from its fixture, because it is not a fixture.

- **Presentational only**, like every stage field: `DbFixtureLoader` never reads the table, so
  `extraPlacements` is in `METADATA_ONLY_PUT_KEYS` and a write never rebuilds the rig.
- **REST**: `FixturePatchDto.extraPlacements` (always present, usually empty). `PUT
  /patches/{id}` and the bulk `PUT /patches/placements` take `extraPlacements` as the **whole
  list**: an entry whose `uuid` names one of this patch's placements edits it, any other entry is
  created with a fresh uuid, and a stored placement the list omits is deleted. Absent leaves the
  list alone; `null` or `[]` clears it. Every entry is validated (ranges as for the patch, label ≤40
  characters, at most 16 entries, no uuid twice) and its rigging resolved **before** anything is
  written, so a refusal writes nothing. The bulk route adds its past-the-end-of-the-truss warning
  for a placement as for the patch.
- **No cascade**: `PRAGMA foreign_keys` is off, so every patch delete calls `deletePlacementsOf`
  (the patch route, the universe delete, the project delete and the importer's replace path) and
  every rigging delete calls `detachPlacementsFromRigging` (the rigging route and `set_stage`'s
  `removeRiggings`), which leaves the offsets as they were — the patch's own treatment.
- **Sync**: embedded in the patch's document as `extraPlacements` (formatVersion 14 —
  `docs/sync-engineering.md` §"Version 14 — paired placements"); a placement's `baseRollDeg` is
  formatVersion 17 (§"Version 17 — fixture roll").
- **MCP**: `place_fixtures` and `patch_fixtures` take `alsoAt` (a whole list, matched to the
  stored placements by position), and `get_patch` reports it.
- **Frontend**: every stage surface draws each lantern lit from the fixture's channels, and
  clicking one selects the fixture; they are edited in the patch form's *Also hung at* section, not
  dragged on the plot (`frontend/docs/stage-vis-engineering.md`).

### Variable-length fixtures

Most types have a length that is a fact of the model: `@FixtureType(lengthM = …)`, or the
`FixtureKind` default, and a pixel bar is always the bar it is. A **lightstrip** is not — it is cut
to the run it is laid along, so its length is a fact of the install. Such a type sets
`@FixtureType(acceptsLength = true)` (`LightstripFixture` and `LightstripRgbFixture` today), which surfaces as
`FixtureTypeInfo.acceptsLength` / `FixtureTypeDetails.acceptsLength` on `GET /fixture-types`, and
its declared `lengthM` becomes only the **default** drawn until a patch sets its own.

- **Storage**: `fixture_patches.length_m` (metres along the body's long axis, its local +X) and
  `fixture_patch_placements.length_m` — nullable, `MIN_FIXTURE_LENGTH_M` 0.01 to
  `MAX_FIXTURE_LENGTH_M` 100 (`models/fixturePatches.kt`). Null on the patch is the type default;
  null on a placement is the patch's own length.
- **Runs in segments**: a run laid round several sides — the motivating case is a ring round the
  stage edge on one 5-channel controller — is **one patch**, because it is one colour on one
  address. Its own placement is one side; each other side is an **extra placement** carrying its
  own position, yaw and `lengthM`. That is the one fixture fact a placement may override (see the
  KDoc on `DaoFixturePatchPlacements`); everything else about a side — type, colour, groups — is
  the fixture's.
- **Refused for every other type**: `fixedLengthRefusal(typeKey)` in `routes/projectPatches.kt` is
  the one rule, called wherever a **non-null** length would be written — `POST /patches`, `PUT
  /patches/{id}` (its own `lengthM` or any `extraPlacements[].lengthM`; a 400, checked before the
  first write), the bulk `PUT /patches/placements`, and the MCP `patch_fixtures` /
  `place_fixtures`. Clearing one (`null`) is always allowed. The range check is
  `validateStageMetadata`'s `lengthM` argument.
- **Presentational only**: `DbFixtureLoader` never reads it, so `lengthM` is in
  `METADATA_ONLY_PUT_KEYS` and a write never rebuilds the rig.
- **Sync**: `FixturePatchJson.lengthM` and `PatchPlacementJson.lengthM` (formatVersion 15 —
  `docs/sync-engineering.md` §"Version 15 — variable-length fixtures"). The importer takes them as
  stored, with no type check; the stage views ignore a length on a fixed-length type.
- **MCP**: `list_fixture_types` marks such a type `acceptsLength` with its `defaultLengthM`;
  `patch_fixtures` / `place_fixtures` take `lengthM` on the row and on each `alsoAt` entry, and
  `get_patch` reports both.
- **Frontend**: the patch form offers *Length* only for such a type, and per side under *Other
  sides of this run*; the 3D body is drawn at the length, and editing on a Plan, Front or Side
  section takes a press anywhere between its two projected ends (`frontend/src/lib/fixtureLength.ts`,
  which mirrors `FixtureModel`: the long axis swings with `baseYawDeg` and tips up with
  `baseRollDeg`; pitch turns the body about it).

### Static fixtures vs. moving heads

For a static fixture (PAR, wash bar, fresnel), `baseYawDeg` + `basePitchDeg`
(+ `baseRollDeg`, where set) **is** the aim direction — the beam exits along the
body's local −Y axis after applying roll, pitch and yaw.

For a moving head, the base orientation describes only where the **yoke is
bolted**. The live aim is the base orientation composed with runtime
`pan` / `tilt` (already in fixture state and broadcast over the WebSocket
`channelState` updates). The frontend animates moving-head beams by reading
both: base from the patch, current pan/tilt from the live channel feed.

### Lanterns and focus

A conventional's body is not a fact of its type: a generic dimmer is whatever lantern is plugged
into it. So a type that says so (`@FixtureType(acceptsLantern = true)`) is hung with a lantern from
the desk's **lantern library**, and each unit carries how it was focused (stage-view plan session 7,
D9 and D14). A DMX fixture never takes either — its body is its type's `body`, and its zoom, focus,
iris and framing shutters are its channels, which its looks drive.

**The library** is a desk resource, `src/main/resources/lanterns/library.json`, shipped the way the
`.fx.kts` FX are and read once by `fixture/lantern/LanternLibrary.kt`; `GET /lanterns` answers
it whole. About 25 entries — Source Fours at each fixed angle and the two zooms, Silhouette,
Patt 23, Cantata, Prelude, SL, Acclaim, Cantata F, Rama, Patt 743, Quartet, the PCs, the four Par 64
lamps and a Par 16, a Coda flood, an Iris cyc and a house downlight. Each carries an id, a name and
maker, a **family** (`PROFILE · FRESNEL · PC · PAR · FLOOD · CYC · DOWNLIGHT`, whose kind the patch
takes — a PC is a `FRESNEL`, a flood and a cyc a `WASH`, a downlight `GENERIC`), the static
**archetype** it is drawn as, beam and field angles, a zoom range, a PAR lamp's **oval** (wide ×
narrow, the wide being the field), its **lamp** (§"Lamps"), the lens diameter, the frame size, its
dimensions, its accessories (shutters *or* barn doors, an iris, a colour frame) and the kinds it is
the **default for**. The seed is from datasheets as remembered, with each entry's `source` naming the sheet; the
hall's own list and a verification pass are `FU-LANTERN-LIBRARY-HALL` in the follow-ups.

`parse` refuses a library that would draw wrong — an id not `[a-z0-9-]`, a field outside 1–180°, a
beam wider than its field, a zoom range not containing the field, an oval that is not a PAR's or
whose wide angle is not the field or that zooms, a mover archetype, dimensions outside 0–3 m,
shutters *and* barn doors, two defaults for one kind, a repeated id — so a bad edit fails the first
test run, not a render. **The defaults** answer a dimmer that names no lantern: `PROFILE` → Source
Four 19°, `FRESNEL` → Cantata F, `PAR` → Par 64 CP62, `WASH` → Coda 500, `GENERIC` → the downlight
(`LanternLibrary.effective(lanternType, kind)`; an id the library does not hold falls back the same
way, so an archive from a newer desk still draws).

**The focus** is seven nullable fields, on `fixture_patches` and on each `fixture_patch_placements`
row alike (`fixture/lantern/LanternFocus.kt`):

| Field               | Meaning                                                                    |
|---------------------|----------------------------------------------------------------------------|
| `lantern_type`      | A library id; null is the kind's default (the patch's lantern, on a placement). |
| `zoom_deg`          | The field angle a zoom lantern is set to, within its range; null is its own field. |
| `lamp_rotation_deg` | A PAR lamp's turn about the beam, ±180 — which way the oval lies.         |
| `shutters`          | Four blades, top · bottom · left · right, each `{depth, angleDeg}`: depth 0 out to 1 closed as a fraction of the field's diameter (0.5 reaches the centre), angle ±30° turning the blade about the middle of its edge. JSON text in the column. |
| `gate_rotation_deg` | The barrel's turn, ±180: the four blades turn together about the beam.   |
| `iris`              | 0 closed to 1 open; null is open.                                         |
| `focus_softness`    | The focus knob, 0 sharp to 1 soft; null is the family's own edge.         |

The blades are named for the edge of the light each cuts, seen from behind the lantern down the
beam: *top* cuts the top of the pool, *left* its left. They sit in the **head's frame**, so they turn
with the lantern's own roll and with its gate — a level lantern's top blade is up whichever way it is
yawed. `kind_override` is **derived from the lantern** at the write boundary: a patch naming a
lantern takes its family's kind, so the mover test (`effectiveKind`, which `RigBriefing` and the
Stage view both read, lantern first) and the Stage view's archetype agree about what the unit is,
and an explicit, different kind beside a lantern is refused (*kindOverride is derived from the
lantern*). `beam_angle_deg` stays what it was — an override that beats the lantern's field.

The write boundary is `routes/patchFocus.kt`'s `resolvePatchFocus`, which `POST` and `PUT /patches`,
the bulk `PUT /patches/placements` and the MCP tools all call: it overlays the keys a request sends
on what is stored (a key absent is kept, `null` clears), refuses a range problem, a type that takes
no lantern, an unknown id, or a zoom outside the lantern's range, and **drops a stored zoom when the
lantern changes and the request sent none** — a zoom that fitted the old lantern need not fit the new.
A placement is checked against its own lantern, else the patch's (`placementFocusRefusal`). All seven
are in `METADATA_ONLY_PUT_KEYS`: `DbFixtureLoader` never reads them, so a focus write never rebuilds
the rig. They round-trip through sync on `formatVersion` 19 (`docs/sync-engineering.md`
§"Version 19 — lanterns and focus"). The frontend reads the library through `useLanternIndex` and
draws the lantern, the cut and the oval — `frontend/docs/stage-vis-engineering.md` §"Fixture bodies".

### Lamps

Every library lantern carries a **lamp**: `watts`, `kelvin` (its colour temperature at full) and
`lamp`, `TUNGSTEN` (the default when the key is left out) or `LED` — `LampKind` in
`fixture/lantern/LanternLibrary.kt`. Theatre tungsten-halogen lanterns are 3200 K (the Patt 23 and
the Par 16 birdie 3000 K); the house downlight is a 15 W, 3000 K LED with a 40° beam and a 70° field, drawn with no edge at all (`MASK_EDGE_KNEE` in the frontend's `beamMask.ts`).
`parse` refuses a library entry whose watts fall outside 1–10000 or whose kelvin fall outside
1000–10000.

A patch hung with a lantern may name its own lamp: `fixture_patches.lamp_watts` and `.lamp_kelvin`,
each null for the lantern's. They are the **patch's**, not a placement's — one lamp for every lantern a
paired dimmer drives — and the write boundary refuses either on a type that takes no lantern
(`lamplessRefusal` in `routes/projectPatches.kt`, beside `fixedLengthRefusal`; clearing is always
allowed), out of range (`lampWattsError`, `lampKelvinError`) on `POST`/`PUT /patches`, the bulk
placement route, a Focus facet write and the MCP tools. A type change to one with no lantern clears
them with the focus. Both are in `METADATA_ONLY_PUT_KEYS`: the loader never reads them. A venue
patch's lamp is part of its **Focus** facet (`FocusFacet.lampWatts` / `.lampKelvin`), and `VenueDiff`
classes a change to it as drawing only. They sync on `formatVersion` 26 (`docs/sync-engineering.md`
§"Version 26 — lamps").

The desk only stores and checks a lamp; the Stage view draws it — its colour from the colour
temperature, warming as a tungsten lamp dims, filtered by the gel, and its brightness from its watts
and kind (`frontend/src/lib/lamp.ts`, `frontend/docs/stage-vis-engineering.md` §"A lantern's lamp").

### Stored locate

**A unit's stored locate is where Locate points it** (venue-visit plan D6, D17): pan and tilt, coarse
and fine, in place of its default — the centre of travel, or a pan's declared front. Every other attribute Locate writes keeps its category
default — full, open, white, the zoom at its middle — stored locate or not. It is
`fixture_patches.locate`, canonical JSON `[{head?, pan, tilt, panFine?, tiltFine?}]`
(`fixture/locate/StoredLocate.kt`, `DaoFixturePatch.storedLocate`), one entry per **unit** that pans
and tilts: `head` absent for the fixture's own axes, a head's zero-based `elementIndex` otherwise — so a
bar whose heads each move (the Slender Beam Bar Quad, the Scantastic) holds one per head. **Bytes, not
the centre scale**: a locate is a literal for one unit, like a cue row's `"pan,tilt"`, and the
frontend shows and reads it on the centre-relative scale through `positionScale.ts` (D3). The fine
bytes are kept because a stored aim is only as good as its fine channel; a unit with fine channels and
no fine byte stored locates with fine 0, as the default does.

- **The resolver.** `LocateValueResolver.resolve(fixture, media, locate)` takes the patch's entries —
  the parent's for a head (`Fixtures.storedLocateFor`, the patch metadata the loader fills) — and a
  unit with an entry gets its `position` and fine sliders from it, clamped into each slider's range; a
  unit without one centres — but for a pan that declares its front (`forwardDeg`), which locates
  there, fine included, so tilt runs up and downstage as on any other mover. `LocateValueResolver.axesOf` is the one statement of a unit's axes (its
  `WithPosition` sliders and its `PAN_FINE` / `TILT_FINE` attributes), which the store reads and
  `StoredLocate.unitsOf` checks against. Locate over a group resolves per member, as it always has,
  so each member takes its own patch's entry.
- **Set locate from current** — `POST /projects/{id}/locate/store {targets}` (`routes/locateStore.kt`):
  each unit the targets reach that pans and tilts takes the pan and tilt **the desk is sending it
  now** — `DmxController.getValue`, the composed frame with park overlaid, whatever put it there — so
  an operator focuses the head with the programmer, a cue or an aim and stores it. A fixture stores
  its own unit and every head's; a head (its element key) stores its own and keeps its siblings'. A
  target that does not move is skipped by name, and so is a unit whose channels have no controller in
  the live rig — never stored as 0, a corner of travel. **Clear locate** — `…/locate/clear {targets}` — takes
  those units' entries away. Both answer `{stored: [{patchId, key, locate}], skipped}`, refuse an empty
  target list (400 `LOCATE_NEEDS_SELECTION`), are current-project only (the store reads the live
  output) and are stored writes, so an operator's on a venue is 403 `VENUE_ADMIN_ONLY` and a version's
  409 `VENUE_VERSION_READ_ONLY` (`projectWriteGuard.kt`). A unit located while its stored locate
  changes — `patch_fixtures` or the patch sheet's Locate box while it sits located, untouched — is
  re-asserted at once (`LocateManager.reassert`). A head the operator nudged to focus it is no longer
  located (an edit ends a Locate, `docs/fx-engineering.md` §"Locate as a starting point"), so the nudge
  holds it where it was set as the operator's own value. The live rig's patch
  metadata is refreshed in place (`refreshStoredLocate`); a locate change never rebuilds a fixture.
- **On a venue it is the venue's, and a show overrides it as Focus** (D6). It is a field of the Focus
  facet (`FocusFacet.locate`, the patch's alone — no placement carries one), so `RigScope.effective`
  lays a show's Focus override over the venue's, and a store or clear on a venue patch **in a show**
  writes the show's Focus override — the Focus the show sees now (its override, else the venue's) with
  the new entries — and never the venue's row. *Clear locate* there leaves the show with none; the
  venue's comes back only through *Take venue's* on Focus. A hidden venue patch is skipped. A Focus
  facet write (`PUT …/facets/FOCUS`) takes `locate` like any other Focus field, checked against the
  type's units (`StoredLocate.parse`: a head the type has, a unit that pans and tilts, a fine byte only
  where it has a fine channel), and refreshes the live metadata, as `override_venue_fixtures` does.
- **It is drawing, not output, for the hold.** `VenueDiff` files `locate` under Focus, drawing only:
  the desk sends a stored locate only while an operator holds Locate, never on a show's own, so a
  publish that moves one reaches a show as a banner, not a hold — Media's case for the same reason.
- **Sync** at `formatVersion` 31 (`FixturePatchJson.locate`, `docs/sync-engineering.md` §"Version 31 —
  stored locate"); a show's override of it travels in `showOverrides/` under the same number. A
  retype through `patch_fixtures` keeps only the units the new type has (`StoredLocate.fitTo`). Detach
  copies the effective locate onto the show's own rows, and Extract and clone carry it with the patch.
- **MCP** reads and writes it as bytes: `get_patch` lists a fixture's `locate`, and `patch_fixtures`
  and `place_fixtures` take a `locate` list (null or `[]` clears it), checked against the type's units
  (`StoredLocate.typeProblems`) with every other row problem. For a venue fixture in a show it is a
  Focus field like the lantern's, so `place_fixtures` writes it into the show's Focus override once
  `override_venue_fixtures` has made Focus the show's. Each write refreshes the live rig's patch
  metadata and re-asserts a unit located now.
- **The UI**: row C's Locate has a menu with *Set locate from current* and *Clear locate* over the
  selection, and the patch sheet's **Locate** box (`frontend/src/components/patches/LocateBox.tsx`)
  shows each unit's stored locate on the centre scale with *Set from current* and *Clear*, for the
  patch and for a venue patch in a show alike.

### Fitted media

What is loaded into a unit — the gel string in its scroller, the gobos or dichroics in its module
wheel's slots, the gel in its media frame — is that **unit's**, not its type's (fixture optics plan
D1, D6): the manual settles the bands, the venue settles what is in the slots, and two units in one
rig can carry different strings. The type declares which settings are loadable and their stock
contents; each unit overrides them slot by slot.

**The vocabulary.** `@FixtureAttribute(media = …)` on a setting: `GEL` (a slot takes a gel — a
scroller's frame, a media frame's wing), `GOBO` (a pattern) or `GOBO_OR_GEL` (either — a module
wheel holds a gobo or a dichroic). Each option's **stock** content is what it already declares: its
`colourPreview` (`DmxFixtureColourSettingValue`) or its `gobo` (`DmxFixtureGoboSettingValue`). An
option whose `loadable` is false — an open hole, an out position — takes nothing
(`DmxFixtureSettingValue.loadable`, true by default). The Source Four Revolution is the one loadable
type: its gel scroller is `GEL` (every frame, the open leader and trailer included — they are frames
of the string), its front wheel position `GOBO_OR_GEL` (OPEN takes nothing; the three slots ship
empty) and its media frame `GEL` (IN takes the wing's gel, OUT nothing; the wings ship empty).

**The rules**, which `MediaSlotsTest` holds every library type to:

1. `media` only on a **setting-backed** attribute, and only on the fixture itself — never a slider,
   never an element, since an element is no unit.
2. `GEL` and `GOBO_OR_GEL` only where the options can carry a colour (the option type implements
   `DmxFixtureColourSettingValue`); `GOBO` and `GOBO_OR_GEL` only where they can carry a pattern
   (`DmxFixtureGoboSettingValue`). A stock with nowhere to live has nothing to be replaced.
3. At least one option is a slot.
4. **Nothing else declares it**: the test lists the library's loadable settings by name, so a new
   one is a recorded decision rather than an annotation nobody noticed.

**The JSON shape** — one nullable `media` text column on `fixture_patches` **and** on
`fixture_patch_placements`, canonical JSON with keys sorted (`fixture/media/FittedMedia.kt`):

```json
{"slots": {"gelScroller": {"L201_FULL_CT_BLUE": {"gel": "R26"}, "OPEN_LEADER": {}},
           "fbWheelPos": {"SLOT_1": {"gobo": "breakup"}}}}
```

keyed by the setting's attribute name, then the option's name, naming only the options that differ
from the stock. A slot holds `{gel: code}` (a code from the desk's gel library, `GET /gels`),
`{gobo: pattern}` (one of the 16 `GoboPattern` names, lowercase) or `{}` — **an empty slot**, fitted
with nothing, so the frame is open; that is not the same as no entry, which leaves the stock. Null,
or nothing fitted, is the stock everywhere. Custom gobo artwork is `FU-GOBO-CUSTOM-IMAGES`.

**The write boundary** is `routes/patchMedia.kt`'s `patchMediaRefusal`, which `POST` and
`PUT /patches`, the bulk `PUT /patches/placements` and the MCP `patch_fixtures` / `place_fixtures`
all call, following `resolvePatchFocus`: on a patch a `media` key absent is **kept** and `null`
**clears**; within an `extraPlacements` entry it is plain, as every placement field is (the entry is
a whole placement), so a client that re-sends the list carries each placement's media. It refuses,
**every problem at once** and each by its path: a type with no loadable settings, an unknown
attribute, one that is not loadable, an unknown option, an option that is no slot, an unknown gel
code or gobo pattern, a gel where the slot takes none, a gobo where it takes none, and a slot holding
both. `FittedMedia.parse` refuses the shape first (a wrong JSON type is a problem named, never a 500).
An MCP re-patch to another type drops stored media the new type cannot hold. Import is **not**
checked (`docs/sync-engineering.md` §"Version 22 — fitted media"), so a gel a newer desk's library
holds survives a round trip; such a slot draws as its stock.

`media` is in **`METADATA_ONLY_PUT_KEYS`**: `DbFixtureLoader` never builds a fixture from it, so a
media write never rebuilds the rig — but the runtime patch metadata (`Fixtures.FixturePatchMetadata`)
carries the patch's media for the palette resolver, and the metadata-only path refreshes it there
as it refreshes `gelCode`. That is also what lets the Stage view's Focus tab and the bulk route
write it. **It recomposes nothing**: a live cue, or a programmer layer, whose colour palette snapped
a scroller or wheel frame keeps that frame until it is next composed (its next GO, or a recook), as
with every metadata edit — a loaded-media change is a between-shows job, and a scroller moving under
a live cue unasked is a visible jump. Re-snapping live consumers on a media write is
`FU-MEDIA-LIVE-RESNAP`.

**The resolution order** is *the placement's slot, else the patch's, else the type's stock*,
option by option (`FittedMedia.over`). A fitted gel resolves to its library colour, a fitted gobo to
its pattern and no colour, an empty slot to open white and no pattern
(`FittedMedia.colourOf` / `goboOf`). Where it happens:

- **The client overlays it, per unit**, on the type's descriptor (`frontend/src/lib/fittedMedia.ts`'s
  `fittedAttributes`). A descriptor is per fixture, and a fixture with extra placements is several
  units — two scrollers on one address, each its own string — so only the surface drawing a
  placement knows which unit it is drawing; a backend-resolved descriptor could answer for the
  patch alone. The Stage view, the 2D appearance and the patch sheet all overlay the same way
  (`frontend/docs/stage-vis-engineering.md` §"Fitted media").
- **The desk resolves it for what it answers alone**: `PaletteResolver.nearestColourSlot` snaps a
  colour against the unit's fitted colours (the patch's own: a placement's DMX is the patch's, so a
  snap can answer for one unit, and the note names the fitted gel, *L201_FULL_CT_BLUE (R26)*);
  Locate's white frame is the one open on this unit; `describe_rig` lists each unit's fitted media.
  The resolver takes the media as a **required** argument (`Fixtures.fittedMediaFor`), so no caller
  can snap against the stock string by forgetting it.

**The gel library** is `src/main/resources/gels.json`, read once by `fixture/media/GelLibrary.kt`
and served whole at `GET /gels` (fixture optics plan D7); it moved from the frontend so the desk can
turn a fitted gel into a colour. `parse` refuses a bad code, a bad hex, a duplicate code or an unknown
brand, every problem at once. Eight gels of the Revolution's stock string were added with the
string's swatches and are marked `estimate` (D15). A patch's `gelCode` is not checked against it: a
gel the plot names and the library lacks is still the plot's.

### Per-project fields (stage dimensions)

`DaoProjects` carries the stage bounding box so the renderer has scene
extents to draw the deck and walls. All three are nullable metres; if absent,
the renderer should fall back to a default stage size.

| Column           | Meaning                                                       |
|------------------|---------------------------------------------------------------|
| `stage_width_m`  | Total width along X (audience-left to audience-right).        |
| `stage_depth_m`  | Total depth along Y (downstage to upstage).                   |
| `stage_height_m` | Trim height along Z (typical fixture hang above the deck).    |

These are venue-shaped, not fixture-shaped: don't try to derive them from
patch positions, and don't gate rendering on them being set.

The bounding box is a **coarse** description of the venue. For irregular
floor plans (thrusts, raised platforms, multi-level stages), see the
`stage_regions` table below.

### Riggings (`DaoRiggings`)

A first-class entity for trusses, bars, booms, pipes, and floor stands. Each
rigging carries a 3D pose and groups the fixtures hung off it. Fixture
patches reference a rigging via the optional `rigging_id` FK; when set, the
patch's `stage_x` / `stage_y` / `stage_z` are interpreted in the rigging's
local frame.

| Column        | Meaning                                                                     |
|---------------|-----------------------------------------------------------------------------|
| `name`        | Operator-facing label, unique per project (e.g. `"FOH"`, `"LX1"`, `"Boom-SL"`). |
| `kind`        | Optional advisory label (`TRUSS`, `BAR`, `BOOM`, `PIPE`, `FLOOR_STAND`, `LEDGE`, `OTHER`). Renderers may use this to pick a default mesh; not enforced on REST, checked by `set_stage`. `FLOOR_STAND` and `LEDGE` are **stood on** rather than hung from — a ledge is a balcony front or a shelf the units sit on (stage-view plan session 2). Since session 6 the Stage view draws a body on one base down with no hanger, and a hung one with a hanger up to its bar; the list is `STANDING_RIGGING_KINDS` (`ai/SetupToolSchemas.kt`) — see §"Aiming a head at a point" for why it never turns an aim. |
| `position_x/y/z` | Origin in world coordinates (metres). Nullable; null = treat as 0.       |
| `yaw_deg`     | Rotation about Z (up). Stored ±360°.                                        |
| `pitch_deg`   | Rotation about X (audience-right). Stored ±180°.                            |
| `roll_deg`    | Rotation about Y (upstage). Stored ±180°.                                   |
| `sort_order`  | Display order in operator UI.                                               |

Composition order is yaw → pitch → roll (intrinsic Tait-Bryan). For a typical
flown truss with only `yawDeg` set, this collapses to a single 2D rotation
in the X/Y plane. CRUD: `GET`/`POST`/`PUT`/`DELETE` under
`/api/rest/projects/{projectId}/riggings`. Deleting a rigging detaches any
patches that reference it (`rigging_id` is set to NULL; the fixtures are not
deleted).

### Stage regions (`DaoStageRegions`)

Rectangular platforms describing the actual playable surface. Multiple
regions handle thrusts, raised platforms, pits, and multi-level stages.

| Column        | Meaning                                                                     |
|---------------|-----------------------------------------------------------------------------|
| `name`        | Operator-facing label, unique per project.                                  |
| `center_x/y`  | Centre of the rectangle in the deck plane (metres).                         |
| `center_z`    | Z (height) of the platform's top surface. 0 = deck level; >0 raised.        |
| `width_m`     | Extent along X (after rotation).                                            |
| `depth_m`     | Extent along Y (after rotation).                                            |
| `height_m`    | Vertical extent — total platform thickness, including the bit below `center_z`. |
| `yaw_deg`     | Rotation about Z relative to the rectangle's centre.                        |
| `sort_order`  | Display / draw order.                                                       |

Regions are additive — the union of all regions is the playable surface. A
plain rectangular stage is a single region whose `width_m`/`depth_m` match
the project's bounding box. CRUD endpoints mirror riggings under
`/api/rest/projects/{projectId}/stage-regions`.

### The scene document (`DaoStageElements`, `DaoStageViewpoints`)

The venue and the set, as named elements the Stage view draws (stage-view plan session 2, D2): the
room, the proscenium, masking, platforms, seating, furniture. Nothing composes them and nothing
here reaches DMX — they are what the light lands on. Regions stay separate (D5): a region is the
playing surface, an aim target and a beam receiver, and a platform may **link** to one rather than
duplicate it. The design record is `docs/plans/completed/stage-view-design/INDEX.md` §"2. A scene document".

| Column | Meaning |
|---|---|
| `name` | Unique per project: `Hall`, `Proscenium`, `Stalls`, `SR wall`. |
| `kind` | `ROOM`, `PROSCENIUM`, `FLAT`, `DRAPE`, `PLATFORM`, `SEATING`, `OBJECT` — the RP-2 minimum. |
| `layer` | `VENUE` outlives a production; `SET` is this show's. |
| `position_x/y/z` | The origin (metres, the frame above): the centre of the footprint; for `SEATING`, the centre of the first row. **Z is the base**, except a **`PLATFORM`'s, which is its top surface** with the deck hanging below — as a region's `center_z` is. A hall floor under a raised stage is negative. |
| `yaw_deg` | Rotation about Z at the origin, anticlockwise from above — the desk's yaw everywhere. |
| `width_m` / `depth_m` / `height_m` | Size along the element's own axes; all three > 0 for every kind but `SEATING`, whose size comes from its rows and seats (all three 0). |
| `finish_colour` / `finish_pattern` / `emissive` | `#rrggbb`, `PLAIN · PANELS · TILES · BOARDS`, and whether it is lit from within (an exit sign). |
| `finish_uv_glow` | What it glows under UV, `#rrggbb`: a darker colour is a weaker glow; null or black is none. |
| `params` | What only one kind means — a sealed `ElementParams` per kind, canonical JSON. |
| `hidden`, `sort_order` | Stored but not drawn; display order. |

**`params` is validated per kind at the write boundary** (`models/stageScene.kt`'s
`parseElementParams`, used by REST and `set_scene` alike through `validateStageElement`): every
problem at once, unknown keys refused, enumerations read case-insensitively and stored upper-case.

| Kind | Params |
|---|---|
| `ROOM` | `omit` (sides not drawn: `DOWNSTAGE · UPSTAGE · STAGE_LEFT · STAGE_RIGHT · FLOOR · CEILING`), `floor` and `ceiling` finishes (`colour`, `pattern`, `uvGlow`), each field else the room's; a `uvGlow` of `#000000` is none. |
| `PROSCENIUM` | `openingWidthM`, `openingHeightM` (required), `openingSillM`, `surroundM` — the opening must fit the wall. |
| `FLAT` | `openings[]` of `{kind: DOOR · WINDOW · FRENCH_WINDOW · ARCH, fromM, widthM, heightM, sillM}`, `fromM` from the stage-right end — each must fit the flat. `paint` (below). |
| `DRAPE` | `role` (`LEG · BORDER · TABS · CYC · BACKCLOTH`, required), `operation` (`DEAD · DRAW · FLY`), `travelS` (a `DRAW` or `FLY` drape's), `drawFrom` (`STAGE_LEFT · STAGE_RIGHT`, a `DRAW` drape's: a one-way traveller stacking at that side, its local +X end being stage left; absent is a bi-parting pair meeting in the middle), `fabric` (`CANVAS · MUSLIN · SHARKSTOOTH · BOBBINET`; absent is velour), `paint` (below). |
| `PLATFORM` | `railHeightM` and `railEdge` together, `regionUuid` (a region of this project). |
| `SEATING` | `rows` (1–26), `seatsPerRow`, `rowPitchM`, `seatPitchM`, `firstRow` (a letter), `rakeM` (rise per row), `aisles` (`[{afterSeat, widthM}]`), `chair` (`THEATRE` default, `BANQUET`), `frameColour`, `block` (`FIXED · PRESET`, absent `PRESET`: whose a venue's block is, venue plan D6 — a show's own seating ignores it). |
| `OBJECT` | `shape` (`BOX · CYLINDER · SHADE · DISC · MODEL`), `flies`, `travelS` (a flown piece's), `parts` (a `MODEL`'s, below). |

Every kind may carry `states`, the base values session 8's scenery tracks from: `visible` on any,
`open` (0–1) on a `DRAW` drape, `trimM` (replacing Z while set) on a flown piece.

**`travelS`** (0.1–600 s; scenery-programmer plan D6) is how long a piece that moves takes over its
**whole** travel — a drawn drape closed to drawn, a flown piece *in* (its Z) to *out* (its base
`trimM`). It is a `DRAW` or `FLY` drape's and a flown `OBJECT`'s only, refused **by name** on
anything else (`params.travelS is a moving piece's …; this FLAT does not travel`), with every other
problem in the document reported beside it. Every scenery move that is not on a cue's own clock —
a Look pressed, a stack's set edited, a stack stopping, GO TO landing an earlier cue's change, a
programmer move with no fade — runs at it, scaled by the share of the travel moved
(`SceneryService.durationFor`; `docs/cue-stacks-engineering.md` §"Scenery"). Unset, those moves
snap, as they did before the field existed. The Stage view's Edit form has no field for it yet
(scenery-programmer plan session 4) and sends `params` whole; it drops the key with the travel
(`withKindParam`, `frontend/src/components/stage/elementDraft.ts`), as it drops a stale `open` or
`trimM`, so a piece given a `travelS` through `set_scene` can still be switched to `DEAD` (or
unflown) from the form.
`elementTravelS` reads it, and ignores a stored value the
piece no longer has (a drape switched to `DEAD`). Like every key here it needs no `formatVersion`:
`params` travel verbatim, and an older desk keeps a field it does not read.

**Fabric and paint** (scrim plan session 1, D1 and D4; `docs/plans/completed/scrim-plan.md`). A drape's
`fabric` is the cloth's, not its role's: a flown gauze is `BACKCLOTH` + `FLY` + `SHARKSTOOTH`, a
traveller scrim `TABS` + `DRAW`. Absent is velour, the only fabric that pleats; canvas is the flat
painted cloth, muslin is translucent, and the two nets are scrims. A drape's or a flat's `paint` is
`{front?, back?}`, each the SHA-256 of an image in this project's **scene-image store** (below),
stretched over the face — `front` is the downstage one, and a flat's openings still cut through its
paint. Both are refused **by name** on any other kind (`params.fabric is a drape's …`,
`params.paint is a drape's or a flat's …`), a hash that is not 64 hex characters is refused as one,
and a hash the store does not hold is `params.paint.front names no stored image` — except one the
element already carries, which is let stand as a dangling region is: a partial import leaves an
element whose image is missing on this machine, and a rename must not be refused for it. Hashes are
stored lower-case, and an empty `paint` (`{}`, or both sides null) is written as absent. The Stage
view draws both since scrim session 2: every fabric but velour hangs flat, a drawn one folding only
as it gathers, and the images lie on the cloth's two sides or the flat's two faces, alpha below half
cutting a hole (`frontend/docs/stage-vis-engineering.md` §"Painted cloths"). Since scrim session 3
light passes a net (by its `open(θ)`) and a hole in the shadows, beam reach and sight lines; since
session 4 a net is drawn see-through (a blend by `open(θ_eye)`) and a muslin is lit from behind through
both its paints; since session 5 the haze splits at a net or a cut cloth (neither is where a beam lands; the
march keeps the eye's and the beam's share of each, from one list of eight). Session 6 judged the
light model's estimates by eye in three harness scenes and kept them — the nets' thread share
(sharkstooth 0.30, bobbinet 0.15), the threads' wrap of a grazing light (0.45) and glow from behind
(0.18), and muslin's τ (0.45) — and a seat view now says when it sees a gauze at below half its
head-on open. The keys travel inside `params`; the images travel beside them at `formatVersion` 23
(`docs/sync-engineering.md` §"Version 23 — painted cloths").

**The scene-image store** (`state/SceneImageStore.kt`, `State.sceneImages`) holds the originals
content-addressed at `<appDataDir>/scene-images/{projectUuid}/{sha256}.{png|jpg}` (overridable as
`stage.sceneImageStoreRoot`), written crash-atomically (a temp file, then an atomic move), PNG and
JPEG only, at most 25 MB and 8192 px a side. The size is read from the image's **header before it is
decoded**, so an image claiming more is refused without the gigabytes a decode would take; then it
must decode, and `hasAlpha` is whether any pixel is not fully opaque. Beside the originals, under
`derived/`, are per-machine copies made on first request and never synced: `{sha}-2048.png` (every
cloth's), `{sha}-4096.png` (a cloth with *Full detail*) — both by successive halving with bicubic
filtering, premultiplied so a hole's edge does not darken, alpha kept — and `{sha}-mask.png`, the
alpha at exactly 256 px on the longest side, one byte a pixel, opaque white for a JPEG. A
`{sha}-info.json` records what the image is, so the list never decodes an original twice. All of it
is plain Kotlin over `ImageIO` and the pixel arrays: no `Graphics2D`, which on macOS starts the AWT
toolkit and puts a Java icon in the Dock, and one full decode at a time (an 8192 px frame is 256 MB).
**At project load** the store prunes any image no element has referenced for a week — an image's
mtime is moved by every element write that names *or drops* it and by every load that finds it
referenced — so an upload whose element was never saved does not pile up, and one taken off a cloth
survives a week for an undo. An image any change in the project's show history names is kept as
referenced while that history lasts. A deleted project's store goes with it.

**Model objects** (`models/sceneModel.kt`). An `OBJECT` whose `shape` is `MODEL` is built from
`parts` — 1–200 of them, at most 4000 outline and profile points in all — each a `BOX {widthM, depthM,
heightM}`, a `SPHERE {widthM, depthM?, heightM?}` (an ellipsoid, the two defaulting to its width), a
`CYLINDER {widthM, heightM, topWidthM?}` (0 at the top a cone), an `EXTRUDE {outline, holes?, depthM}`
(`[x, z]` polygons in the part's x–z plane, extruded along y) or a `LATHE {profile, segments?}` (`[radius,
z]` pairs revolved about z, 3–96 sides, default 32). Every part takes `x`/`y`/`z` (a box, sphere or
cylinder is centred there; an outline or profile is drawn about it), a turn — `rollDeg` about y, then
`pitchDeg` about x, then `yawDeg` about z, `Rz · Rx · Ry` — and optionally `name`, `colour` (else the
element's finish colour), `pattern`, `emissive`, `uvGlow` (else the element's; `#000000` none), `shadow: false` and a `texture {image, mode?, tileM?}`:
a scene image's hash, checked against the store as paint is, `STRETCH` (default) putting the whole image
on each face and `TILE` repeating it every `tileM` (0.01–100, default 1) of the model's units. The parts
are in the model's own frame and units (within ±100); **the model is fitted to the element's box** — its
bounds scaled to `widthM × depthM × heightM`, the footprint centred on the origin, the lowest point on
the base — so one model is applied at any size. `modelBounds` is the union of each part's own box
(`localBounds`) turned by its rotation, and the Stage view's `builders/model.ts` sums exactly the same:
`src/test/resources/stage/modelBounds.fixture.json` pins both. A model flat along an axis is refused,
since it cannot be fitted. `parts` on any other kind or shape is refused by name, and a `MODEL` without
them is refused. Every part problem names its part (`params.parts[2] (LATHE).profile: …`), which the
element form files under its one JSON box.

`set_scene` adds two conveniences (`ai/SceneSetupTools.kt`): a row that sends a model's parts and
leaves a size out takes that size from the parts' bounds (`naturalModelSize`), so parts written in
metres are drawn at their size; and `modelFrom: "<element>"` copies a stored model, or one an earlier
row of the call sets, into the row — its parts, and its size and finish where the row leaves them out.
A copy is independent of its source. `get_scene` answers a model's `modelSize`, read-only.

Nothing on the desk reads a part beyond that: the Stage view draws it (`frontend/docs/stage-vis-engineering.md`
§"Model objects"). Each colliding part's shadow is the box round it, so a model's shadow is blocky
and an outline's holes still stop light; `shadow: false` drops a small detail's box. A part's texture is
a scene image like a cloth's paint — `sceneImageHashesOf` reads both, so the prune, sync (v25),
`copy_to_project`, extract and detach all carry it.

**Full detail** (D12) is per element and per machine: a `machine_overrides` row,
`Overrides.setString(projectId, "stage_elements", elementUuid, "displayDetail", "4096")`, set by
`PUT stage-elements/{id}/display-detail {full}` and answered as `StageElementDto.fullDetail`, never in
a sync DTO. Deleting the element deletes it; a clone carries it, as it carries every override.

**Seats** are derived, never stored: row `firstRow` is nearest the stage at the origin, each later row
a `rowPitchM` further from the stage (local −Y) and `rakeM` higher, seat 1 at the stage-right end,
the block turned by the element's yaw. An aisle puts `widthM` more between seat `afterSeat` and the
next in every row and renumbers nothing, so a seat view's `F6` is the same chair with or without
one; the row, aisles included, is centred on the origin. A seated eye is 1.15 m above the seat, 5 cm
towards its back.

**Chairs** are drawn, not modelled: `chair` picks the shape (`scene/chairs.ts`). `THEATRE` is a
fixed seat on a post, sized to the pitch; `BANQUET` is a stacking banquet chair at its real size —
0.44 m across, its cushion 0.48 m up, a round-topped back to about 0.93 m — drawn narrower only
where the pitch is tighter than that. The element's finish is the upholstery and `frameColour` the
frame's colour; absent, a banquet chair's frame is gold and a theatre seat's post the finish's
colour. A frame is always plain, and is emissive when the element is; it takes the element's UV glow
only with the element's colour. Neither changes a
seat's place. The keys need no `formatVersion`: `params` travel verbatim through every importer and
exporter, so an older desk keeps them, though it draws its own seat with no aisle.
`SeatingParams.seat` in Kotlin and `lib/stageSeats.ts` in the frontend are the same maths, and
`StageSceneTest` and `stageSeats.test.ts` pin the same seats.

**Viewpoints** (D6) are saved places to look from, portable because "Row F" is the venue's:

| Kind | Carries |
|---|---|
| `ORBIT` | `eye_*` and `target_*`: the orbit camera placed at the eye, circling the target. No lens — the orbit camera's is fixed. |
| `EYE` | `eye_*`, `target_*` and `fov_deg` (15–90, default 50): a person standing there. |
| `SEAT` | `seat_element_uuid` and `seat_id` (`F6`), optionally `target_*` and `fov_deg` (default 52): sitting in a seat. No eye — it is the seat's, so a moved seating moves the view. With no target it looks at the stage's centre line, 2.4 m upstage and 0.9 m up. |

Plan, Front and Side are built in and never rows. The seat reference is a uuid, not an FK: deleting
or reshaping a seating that a seat view still sits in is **409 `STAGE_ELEMENT_IN_USE`**, naming the
views, and `?force=true` goes ahead and leaves them dangling (`docs/api-conventions.md`
§"Guard overrides"); a reader treats a dangling one as no seat. A `PUT` on such a view — or a
`set_scene` row naming it — still succeeds while it leaves the seat as it was — a rename, a new
target or lens — because the merged row's seat is the stored one, unchanged
(`validateStageViewpoint`'s `storedSeat`, as `validateStageElement` tolerates a platform's unchanged
region); naming a different seat, or the same seating with another seat id, is checked as a new
one. `set_scene` passes the stored seat only when it already dangled before the call, so a call
that removes or reshapes the seating cannot keep a view in it by restating the view.

CRUD: `GET`/`POST` `/api/rest/projects/{projectId}/stage-elements` and `/stage-viewpoints`, and
`GET`/`PUT`/`DELETE` on `…/{id}`. Stored data only, so ungated by the current project, like regions.
A `PUT` is partial and the merged element is checked whole. Each write fires
`stageElementListChanged` or `stageViewpointListChanged`. The MCP surface is `set_scene` and
`get_scene` (`docs/mcp-engineering.md` §"Show-setup tools"); sync is v18
(`docs/sync-engineering.md`).

`GET …/stage-elements/{id}/scenery` (scenery-programmer plan D11, session 4;
`routes/projectScenery.kt`'s `elementSceneryOf`) is the other way into the scenery tables: every
owner that moves one element, `{cues: [{stackId, cueId, label, state, transitionMs}], sets:
[{stackId, name, state}], looks: [{lookId, name, state}]}` — each owner's **own** stored row, never
what a cue only tracks; cues in show order (their stack's place, then theirs), sets in stack order,
Looks by name. A cue's `label` is its number, else its name (`trackedSceneryAt`'s), and a null
`transitionMs` moves with the cue's fade. Stored data, so ungated by the current project like the
CRUD; an element of another project, or none, is 404. It is the Stage popover's and the element
form's *Moves with* (`docs/cue-stacks-engineering.md` §"Scenery").

On the desk (stage-view plan session 5) the Stage view's Edit mode places an element with
`+ Scenery` and edits it in its element form, both over these routes: a 400 lists every problem
`validateStageElement` found, joined with `"; "`, each leading with the field it is about as the
REST body spells it (`widthM`, `params.openings[1]`, `params.states.open`), and the form draws each
beside that field. Keep that spelling if a message is reworded — it is how a refusal finds its
field (`frontend/src/components/stage/elementProblems.ts`).

### Aiming a head at a point

`POST /api/rest/projects/{projectId}/programmer/aim` `{targets, x, y, z, fadeMs?, write?, near?, tiltSide?}` points moving
heads at a stage coordinate (metres, the frame above), and the `aim_fixtures` MCP tool (with
a `dryRun`) is the same call; `write: false` answers without writing. `show/FixtureAim.kt`'s `aimAt` solves each head's pan and tilt;
`routes/programmerAim.kt` reads the placements, converts to DMX and writes the programmer as owner
`WEB`, like a fan — so Record captures an aim, Blind previews it and Clear releases it. The
Stage view's fixture sheet (its *Aim…* popover), its docked aim panel and a click on its Plan
(venue-visit plan S13), and the programmer's position popup (*Aim…*), are the UI, all one call
with a typed or clicked point.

The solve is the **inverse of the Stage view's drawing**, not of a model of real yokes, so a head
the desk aims is drawn with its beam through the point. The view places the body at the patch's
world position (composed through its rigging by `worldPosition`) and rotates it by `baseYawDeg` /
`basePitchDeg` / `baseRollDeg` only — **a rigging's pose moves a fixture but does not turn it** in the view, so the
solve does not turn it either. At DMX mid-travel a head's beam runs up the body's own axis, so a
hung mover is `basePitchDeg = 180` and a floor-standing one 0; pan turns about that axis and tilt
leans away from it. `beamDirection` is the forward half, pinned against the view's `panTiltToDir`
vectors in `FixtureAimTest`.

**Standing mounts** (stage-view plan session 6). A rigging of kind `LEDGE` or `FLOOR_STAND` is stood
on — `STANDING_RIGGING_KINDS` — and the Stage view draws its units base down with no hanger. That is
how a body is *carried*, and nothing more: a moving head's mount is its own `basePitchDeg`, 0
standing and 180 hung, which is what the view draws and what this solve reads, so the rigging's kind
never turns an aim. A moving head stood on a ledge at 180 is therefore drawn and aimed upside down
under it — the Commemoration Hall's balcony Revolutions until the plan's P5 sets them to 0 — and
`describe_rig` names every head whose `basePitchDeg` disagrees with its rigging's kind, one way
(180 on a ledge: hung under it) or the other (0 on a bar: standing on top of it), on a *Mounts:*
line in its stage summary. Which way a body faces is read as the view reads it — its own axis
through yaw, pitch and roll (`beamDirection` at pan and tilt 0), up or down past 60° — so a head
rolled over hangs, and a head on its side is neither and is not flagged. A static lantern's
`basePitchDeg` is its focus, not its mount, so it is never flagged.

- **Travel degrees come from the annotation.** A head aims only where both its pan and tilt carry
  `@FixtureAttribute(degMin =, degMax =)`; signed angles are about the axis's zero — a pan's
  declared `forwardDeg`, else the middle of the range — as the view's `axisZeroDeg` reads them. Pan repeats every 360°, and tilting either way off the axis
  reaches the same direction with pan half a turn apart, so every candidate inside the travel is
  tried and the one nearest both zeros wins — never the long way round, the same answer for the same
  rig each time, and on a declared front never a flip between the two families as a point crosses it.
  A caller may choose otherwise (moving-head-fx D9): `near` scores the candidates against the head's
  pan and tilt now (`"current"`) or a given pan and tilt, and `tiltSide` keeps one family first
  (`aimSolutions`, which also answers every candidate in reach). Pan turns about the body axis, so it never changes how far off that
  axis a direction is: a 0–270° tilt misses only the 45° cone behind the base, a 0–180° one the whole
  hemisphere behind it.
- **Fine channels are written.** A head with `PAN_FINE` / `TILT_FINE` sliders gets 16 bits
  (`coarse + fine / 256`, as the view combines them); one step of an 8-bit 540° pan is about 2°,
  some 37 cm at a 10 m throw. The degree→DMX mapping is `PaletteResolver`'s (range, inversion,
  the coarse slider's own `min..max`).
- **Everything else is skipped by name**, never guessed at: a fixed head, an axis with no degree
  range, an unplaced fixture, an element (it has no placement of its own), a point at the fixture or
  outside its travel (the reason says how far out).
- **It aims from the placement point.** The drawn head pivots a few centimetres along the body axis
  from it, so the drawn beam passes that close to the point; a real head is as close as its
  placement and mount were measured.
- **An aim can be kept as a position palette.** The programmer is scratch — Clear releases an aim
  like any other entry — so `aim_fixtures` takes `saveAsPalette`: a new palette with one
  fixture-specific `position` row per aimed head, centre-relative (`pos:pan,tilt`, the palette
  grammar since venue-visit plan D3: each head's own bytes about DMX 128, its fine as a fraction of a
  step to three places, moving-head-fx D8), which `PaletteResolver` turns back into exactly the aim's
  16-bit value, fine channels included. (It held travel degrees, `deg:`, until D3; those rows still resolve.) It is a focus
  palette cues, Looks and busk pads can reference, and it outlives the programmer. The palette is
  created before the programmer is written, so a taken name refuses the call with no head moved;
  `dryRun` creates nothing.

#### Jogging heads across the stage

`mode: "JOG"` on the same route is the relative arm: `{targets, mode: "JOG", dx, dy, planeZ?, base?,
near?, groups?, write?, fadeMs?}`, answered `{written, skipped, base}`. It is what a position pad's **Stage**
mode sends (the pads' *Pan/Tilt | Stage* switch): a drag towards SL moves every selected head's beam
the same distance towards SL, whatever each head's mount, yaw or declared front, so the operator
never translates "move SR" into a pan and tilt mix per head. It is an input method only: the result
is ordinary pan and tilt bytes per head, written as an aim writes them (coarse and fine through
`travelToDmx`), and no stage point is stored.

For each head, `show/FixtureAim.kt`'s `jogAim`:

1. takes the head's starting pan and tilt — its `base` — and turns it into a beam with
   `beamDirection`, signed about each axis's zero (`dmxToTravel`, `travelToDmx` backwards, reads the
   bytes);
2. lands that beam on a horizontal working plane (`jogLanding`): `planeZ`, else head height
   (`JOG_DEFAULT_PLANE_Z`, 1.7 m, what aiming at a region on the Plan uses). A beam that does not go
   down onto the plane — a head below it, or one at or above the horizon — takes the point
   `JOG_FAR_M` (12 m) along the beam instead, and one just below level, which would land so far off
   that a drag barely turned it, the point `JOG_MAX_LANDING_M` (40 m) along it;
3. moves that point by `dx` (+x audience-right, which is stage left) and `dy` (+y upstage) metres,
   keeping its height;
4. solves the head for the moved point with `aimAt`, scoring the candidates against `near` rather
   than each axis's zero. Scored against the zero, a drag across a hung head's front swaps families
   half a turn apart as the point crosses it; scored against where the head is, it stays continuous.
   `near` is the previous step's answer (travel degrees, `AimWriteDto`'s `panDeg` / `tiltDeg`), else
   the base itself.

So every landing point on the plane moves by exactly `(dx, dy)`, and the spread between heads is
kept. A head's start is the request's `base` where it names one, else Local's position (with Local's
fine entries) unless `write` is false, else what the desk is sending on the coarse and fine channels.
The answer's `base` says where each head started, **fine bytes included** (`panFine`, `tiltFine`), and
a client sends it back for the rest of the gesture, so every frame of a drag is measured from its
start: errors never build up, and a zero offset returns each head's exact 16-bit position (a Local
coarse value with no fine of its own takes the fine being sent, while the coarse being sent is it). A head
with no fine channel starts from its coarse byte, so a new gesture on one starts up to half a coarse
step from where the last left it. `write: false` answers without writing, for a host holding a draft
(a focused Look layer, the cue editor's Values), whose rows it sends as `base`. Skips are aim's —
by name — and `out of reach` for a moved point outside the travel. `groups` names the groups a pick
was made from (a group sheet, the busk Position tab), so each head writes with its group as its
`sourceGroup`, as the pad's own writes do; it names no head of its own. `aim_fixtures` does not offer
the arm.

One head's step is `routes/programmerAim.kt`'s `jogHead`, which the Fan route's **stage fan**
(`mode: ABOUT` with `fan: {x?, y?}`, `docs/lighting-composition-model.md` §"A fan about each head's
own position") shares: there each head's `(dx, dy)` is the fan's amount times its weight, so
the heads' landing points spread apart across the plane rather than move together.

### Focusing a head on a point

`POST /api/rest/projects/{projectId}/programmer/focus` `{targets, point: {x, y, z}, fadeMs?, write?}`
is *Focus here* (fixture-optics plan D11): it focuses each head's FOCUS channel on a stage coordinate
and writes the level into the programmer as owner `WEB`, as an aim does. It answers
`{written: [{target, value, distanceM}], skipped: [{target, reason}]}` — `value` the focus slider's
DMX literal, `distanceM` the distance it was solved for, to the centimetre. `write: false` (default
true) answers without writing, as Spread's does. The Stage view's Focus tab sends the point its beam
lands on (`frontend/docs/stage-vis-engineering.md` §"Focus"), and `aim_fixtures`' `focus: true`
sends its aim point through the same `focusIntoProgrammer`, for the heads aim aimed only — a head
aim skipped is not pointing there, and is listed as not focused.

- **The solve is the view's mapping backwards.** `show/FixtureFocus.kt`'s `FocusRange` is the
  declared range over the slider's own `min..max`: `distanceAt` is the Stage view's
  `resolveDeclaredFocusDistance` (linear in 1 / distance, `inverted` putting the far end at DMX min)
  and `levelFor` its inverse, rounded to the slider's step by `dmxFor`. One test vector,
  `src/test/resources/stage/focusInverse.fixture.json`, pins both sides — `FixtureFocusTest` here and
  `beamOptics.test.ts` in the view — so a head the desk focuses at a distance is the head the view
  draws sharp at it. Change the rule, the vector and both pins in one commit.
- **The distance is from the lens, as the view draws it.** The head's placement composed through its
  rigging (`worldPosition`, `routes/programmerAim.kt`'s `aimPlacements`, aim's own maths), then up the
  body's axis to the head's pivot and along the beam to its lens: `MoverLens` and `lensDistance` in
  `show/FixtureFocus.kt`, the Stage view's mover proportions (the pivot 0.6 of the unit's height up
  the body, the lens half the head's length beyond it — 0.51 m and 0.22 m on a Revolution). The
  point is on the beam's axis — *Focus here* sends where the axis lands, and an aimed head points
  at its aim — so the distance is the pivot's less the lens's offset. That 0.22 m is under 1 % of a
  24 m throw but 7 % of a 3 m one, about a DMX step's softness, which is why it is measured. The
  vector's `heads` pins the proportions on both sides (`FixtureFocusTest`, `archetype.test.ts`), and
  `FixtureFocusTest` holds every focus type to a declared mover body and head, so the desk never
  has to guess the view's words; a type without one would be measured from its placement point.
- **Everything else is skipped by name**: a head with no focus channel, a focus that declares no
  range, an unplaced fixture, an element (it has no placement of its own), a point outside the head's
  range (the reason gives the distance and the range). An empty selection is 400
  `FOCUS_NEEDS_SELECTION`; a missing point or one off any stage (`checkStageCoord`'s ±500 m) is 400
  `FOCUS_INVALID` — aim's two refusals, the selection checked first.
- **A focus is not saved as a palette by aim.** The palette grammar holds focus (`pct:`), but a
  palette is one family, and focus is beam where an aim is position, so `aim_fixtures`'
  `saveAsPalette` stays position-only; `record_cue` keeps a focus.


## Fixture colours

A patch or a group carries **one colour** (tables-colours plan D7): `fixture_patches.colour` and
`fixture_groups.colour`, a nullable `varchar(16)` holding one of ten keys — `red`, `orange`,
`yellow`, `lime`, `green`, `cyan`, `pink`, `brown`, `white`, `grey` (`models/fixtureColours.kt`). Five
hues are **reserved** because the desk already draws something in them — blue (your values), amber (a
park), violet (an FX), sky (a cue), teal (a Look and the venue) — and are never a colour. The
stored value is the key; each key's light and dark values are the frontend's. It is **identity
only**: it marks which fixture a name, a tile or a label is, and nothing builds output from it.

- **Writes.** The patch create and `PUT` (`colour`), the bulk placement route (`colour` is in
  `METADATA_ONLY_PUT_KEYS`, so a marquee of patches is one request and no rebuild) and the group `PUT`.
  A key is matched trimmed and in any case, and blank is a clear; anything else is **400
  `COLOUR_UNKNOWN`**, a reserved hue saying what the desk draws in it, and every bad entry of a bulk
  request named at once. A colour-only group `PUT` announces `fixturesChanged` rather than reloading
  the rig.
- **Reads.** `FixturePatchDto.colour`, `PatchGroupDto.colour` (and the detail's) and the live
  `GroupSummaryDto.colour` (`GET /groups`, a busk rig tile's embedded group) — the last read from the
  stored group through `RigScope`, since the loader builds nothing from it. A stored key this desk does
  not know (an older or newer desk's) reads as none (`FixtureColours.read`) rather than failing, and
  sync carries it as stored (`docs/sync-engineering.md` §"Version 36 — fixture colours").
- **No inheritance** (D9). A group's colour marks the group; its members keep their own.

**On a venue** (D10), a venue's patches and groups carry their own colour, versioned with the venue,
and `VenueDiff` classes a change to one as drawing only (facet `OTHER`), so a show is never held for
it. A show **recolours** them through `show_colours` (`models/showColours.kt`: project, the record's
uuid, the colour and a uuid of its own; unique on project and record), and `RigScope.colourOf(patch |
group)` lays the recolour over the pinned snapshot's row — the scope's `colours` map, read only for a
show on a venue; `RigScope.own` is untouched. `FixturePatchDto.colourOwner` and
`PatchGroupDto.colourOwner` say `SHOW` or `VENUE` on a venue record in a show (`colourOwnerOf`).
Unlike a facet override there is **no base and no drift**: a colour is identity, so the show's stands
whatever the venue does to its own. The write is the ordinary one — a patch `PUT` naming only
`colour` (beside the group-membership keys), a bulk entry of only `patchId` and `colour`, a group
`PUT` of only `colour` — and lands as a `show_colours` row rather than 409 `VENUE_OWNED`; `null`
deletes it, taking the venue's back, so a show cannot recolour a venue record to none. Any other key
beside it is still `VENUE_OWNED`. **Hiding the record leaves its recolour dormant**: the record is out
of the rig, the row stays, and both are back with the record; a hidden record takes no colour write.

- **Extract** moves the rows, so their colours go into the venue with them.
- **Detach** writes each copy's colour as the show drew it — its recolour, else the venue's, which
  the copied row already holds — and deletes the recolours (`DetachResultDto.coloursApplied`).
- **Attach** compares a replaced patch's or group's colour with the target's, and the origin's where
  there is one: a show colour that differs becomes a `show_colours` row (`AttachWrites.colours`)
  unless the venue changed it since the origin and the show did not, or the show has none — then the
  venue's stands, and that change is listed under `drawing`; a colour the show keeps changes nothing
  drawn and is not listed. A row the show keeps (*Keep mine*) keeps its own colour.
- **Update** drops a recolour of a record the target version lacks, listed in `dropped` as `COLOUR`.
- **MCP**: `patch_fixtures` and `place_fixtures` take `colour` (on a venue fixture, `place_fixtures`'
  colour is the show's recolour and needs no facet), `override_venue_fixtures` takes it per venue
  fixture, and `edit_groups` per group (a row of only `colour` recolours a venue's group);
  `get_patch` and `describe_rig` list it. Their problems name `COLOUR_UNKNOWN`, answered as the
  result's `code`.

`venue/FixtureColoursTest.kt` covers the writes, the venue cases and the sync, clone, Extract, Detach,
Attach and Update paths; `VenueDiffTest` pins the drawing-only rule; `mcp/McpFixtureColoursTest.kt`
the tools.

## The rig scope

`models/RigScope.kt` is the one answer to "which rows make up this project's rig" (venue plan P4).
Every project-wide query of a rig table goes through it — patches and their extra placements,
riggings, universe configs, scene elements, stage regions, viewpoints, and groups and their members —
rather than filtering on `project_id` itself (no `Dao…s.project eq` is left outside the scope): the loader (`DbFixtureLoader.loadFixtures`), the patch,
rigging, region, scene and group routes, the trigger and command guards, scenery and cue-event
validation, aim and focus, the AI's `describe_rig`, `get_patch`, `get_scene` and the setup tools.
A method per kind, each taking an optional extra condition and answering a `SizedIterable`, so a
caller still orders and maps as before:

```kotlin
val rig = RigScope.of(project)
rig.patches().orderBy(DaoFixturePatches.sortOrder to SortOrder.ASC)
rig.riggings(DaoRiggings.uuid eq uuid).firstOrNull()
rig.placementsByPatch(patches); rig.members(group)
rig.own.riggings().maxOfOrNull { it.sortOrder }   // the next sort order for a row this project adds
```

**Why.** For a standalone show, a venue and a version the rig is exactly the project's own rows, so
every method is the query its callers used to write — `RigScopeEquivalenceTest` pins each to that
query across `RichProjectFixture` and a second copy of it that keeps every record uuid. For a show
**on a venue** (venue plan session 3) it is its own rows plus the pinned version's, less its hides
and the version's Preset seating, with the show's **facet overrides** laid over the version's patches
(session 5, `RigScope.effective`) — and that changed in one place, `RigScope`, not at the ~80 sites
that read the rig. §"Shows on a venue" below has the rules, and §"Facet overrides" the overlay.

**Effective and own.** The scope is the **effective** rig: what is loaded, drawn, listed, linked to,
and checked for a clash (a patch key, a head number, a rigging, region, element, viewpoint or group
name). `RigScope.own` is the rows the project itself **owns**: what a write may find to change or
delete, the next `sortOrder` of a row it adds, and what its own sync export carries (the scene images
`SceneImageRepoSync.referencedHashes` keeps). Writes stay project-specific — a show never edits a
venue's row in place — so a find-or-create, a delete by name and an update by key or id read `own`,
while the clash checks around them read the effective rig. One find is effective on purpose: the
**universe** a new patch lands on (the patch route, `patch_fixtures`), since a show may patch a fixture
onto a venue's universe; a missing one is still created as the project's own. Without a pin the two
views are the same rows; the distinction was recorded at each call site in session 1 so that session
3 changed only the scope.

**What stays outside it, and why.** Three kinds of rig access do not go through the scope, and are
always the project's own rows: sync export and import, project clone (which is export → import) and
project delete walk the project's own collections (`project.fixturePatches` and the like), because a
show's repo, copy or deletion is of what it owns; and a route that takes a record's id (the
patch, element, viewpoint and group routes, among others) looks it up by id and asks the scope whose
it is — a read answers any row of the effective rig, a write only the project's own (§"Shows on a
venue": `VENUE_OWNED`).

**No uuid lookup is global.** A record uuid is not unique across projects — an import keeps them,
and a venue's versions will share them — so a lookup by uuid goes through the scope too
(`resolveRiggingForProject`, the programmer's scenery names in `get_current_state`). A global lookup
finds whichever project's row comes first.

**Links into the rig: `VenueLinks`.** `models/VenueLinks.kt` registers every foreign key that points
into a table a venue can own — the twelve in eight tables: a patch's universe and rigging, a
placement's patch and rigging, a group member's group and patch, a busk rig tile's group and patch,
a cue event's patch, and the cue, stack and Look scenery rows' element. Each entry names how its row
belongs to a project (its own `project_id`, or its parent's) and can **re-point** one project's links
from the rows of one project to the same-uuid rows of another, reporting any uuid the target project
lacks and leaving that row as it was. Extract (session 3), Update (session 6) and Detach (session 7)
re-point through it, rather than turning the links into uuid columns, which would be a
non-additive change to eight tables with no migrations (venue plan P3); `VenueLinksRepointTest`
exercises every link.

`VenueLinksCoverageTest` reads every table in `ALL_TABLES` through Exposed's foreign-key metadata and
fails, naming the column, on a foreign key into a venue-ownable table with no entry — as
`SyncCoverageTest` does for sync. Adding a `reference` to a patch, rigging, universe, element, region,
viewpoint or group means adding its `VenueLinks` entry and a row in the re-point test's show.

## Venue versions

A **venue** is a project of kind `VENUE` (venue plan D1): a hall's rig, which the shows on it share
(§"Shows on a venue"). Its own rows are its **draft**. Publishing (`POST /venues/{id}/publish`, admin only)
freezes the draft as the next **version** — `venue/VenueVersions.kt`, venue plan P2.

**A version is a frozen project.** `sync/KeptUuidCopy.kt` exports the venue with `ProjectExporter`,
gives the archive a fresh project uuid, and imports it with `ProjectImporter` as a project of kind
`VENUE_VERSION`: every record keeps its uuid, so a version and its draft are the same records in two
projects (record uuids are not unique across projects — §"The rig scope"). Its `venue_versions` row
(`number`, `note`, `published_at`, `published_by`, `snapshot_project_id`, unique on venue and number)
is written inside the import's own transaction, so a version is never half there. The row is
machine-local (`SyncCoverageTest`), rebuilt from the venue repo's tags (below). A snapshot's
project name is `venue-version:<its uuid>` — `projects.name` is unique, and no one sees it: History
names a version by its venue and number. It was the test helper `importWithKeptRecordUuids`, which
now calls the production mechanism.

A snapshot is **never listed** (`GET /projects`, MCP's `list_projects`, the project switcher, the
startup fallback in `ProjectManager.initialize`), **never current** (`ProjectManager.switchProject`
refuses one, and so does MCP's `switch_project`), and **refuses every write**: the guard at the head
of the `/projects/{id}/…` subtree (`routes/projectWriteGuard.kt`) answers any request but `GET`,
`HEAD` and `OPTIONS` to one with 409 `VENUE_VERSION_READ_ONLY` — every `withProject` route, and the
few that resolve their project another way (a project's `PUT` and `DELETE`, `set-current`, clone,
export). A copy names its target in the body (`POST /projects/{source}/{looks|palettes|scripts}/{id}/copy`),
so the three copy routes judge the target by the same rule (`refusedCopyTarget`); `POST /cues/copy-from`
names its target in the path, so the guard judges it there. Its reads answer, so a client draws a removed patch from the installed version's patch list.
Deleting a venue deletes its versions with it, and is refused 409 `VENUE_IN_USE` while a show pins
it.

**Sync** (session 4, `docs/sync-engineering.md` §"Venue repos"). A venue syncs as its **own repo**,
attached through the same Sync tab as a show's: the branch holds the latest published version plus
`venueVersion.json`, and each version is a commit `vN: note` tagged `vN`. The draft never syncs (a
snapshot of a venue is 409 `VENUE_DRAFT_NOT_SYNCED`). *Sync now* exchanges versions — every tag this
desk lacks is **materialised** as a snapshot with its index row (so `venue_versions` is rebuilt from
the tags, only ever gaining rows), and every version the remote lacks is pushed — and a draft with no
changes of its own follows the newest version in. With a repo attached, **Publish pulls first** and
refuses 409 `VENUE_VERSION_TAKEN` when the remote already has the number, then commits, tags, pushes
and only then makes the version here, from the tagged tree; a pull-only desk refuses it
(`VENUE_PUBLISH_PULL_ONLY`). A version has no repo of its own: its sync subtree is 409
`VENUE_VERSION_READ_ONLY`, and the auto-sync tick skips it. Adding a venue's repo as a remote
project makes a venue whose draft is the latest version, with every version beside it.

**What a snapshot carries, and what it does not.** Exactly what an import carries:

- **Scene images and prompt-book PDFs: its own copy.** The export puts the images the draft's cloths
  name into the archive and the import hydrates them into the snapshot's own store,
  `<appDataDir>/scene-images/{snapshot uuid}/`. A version must not depend on the draft's store, which
  prunes an image no draft element has named for a week (at project load — and a snapshot never
  loads, so its own copy is never pruned). The cost is a copy of each painted cloth per version;
  `FU-VENUE-VERSION-PRUNE` is where that is paid back.
- **Machine overrides: none.** A universe's controller IP (and every other `machine_overrides` row) is
  keyed by project id and record uuid, and stays with the **venue** project's id. A version keeps
  every record uuid, so session 3 resolves a venue record's override against the venue's id (P4) and
  a universe's address is the same in every version; copying them per snapshot would let two
  versions disagree about where a node is. Discarding the draft keeps them for the same reason.

**Discard** (`DELETE /venues/{id}/draft`) runs the other way: the installed version is exported,
remapped to the venue's own project uuid and written over the venue with
`ProjectImporter.replaceFromWorkingTree` (the sync pull's path), which keeps the project row and so
every machine-local row keyed by it. The venue's name and description are its own, not versioned, and
stay. A live venue reloads.

### The diff rule: output or drawing

`venue/VenueDiff.kt` compares two states of a venue — two versions, or a version and the draft — by
exporting each in memory (`ProjectExporter.exportKinds` into a `MapSink`; a snapshot's is read once and cached) and
matching records by uuid, field by field. It reads **every table the export carries**, so whatever a
publish would freeze and a discard would undo is counted: the rig — universes, patches and their
extra placements, groups, riggings, regions, scene elements, viewpoints, and the stage's size from
`project.json` — is classified and named, and so are its **parked channels** (§"Venue parks"), matched
by channel rather than row uuid; any other table a venue project holds (a Look made through the API,
since the views that make one are hidden in a venue) is `OTHER`, drawing only, named by its table. The one table left out is the **speed masters** every
project is made with: an empty venue holds them before anything is drawn. A row's `sortOrder` alone
is not a change; a controller IP is machine-local, never exported, and never one either.

**Its cost.** A History read and a diff against the draft export the draft on every request (a
version's export is cached), on the single pooled connection, and the client refetches both on any
rig edit. Measured on this desk's cloud container: a venue of 300 patches, 8 groups and 12 riggings
exports and compares in about 100 ms (220 the first time), the History read and the draft diff alike (2026-10-11). If venues grow ten times
larger than that, cache the draft's records by a revision the rig writes bump rather than exporting
per read.

Each change is classified the way a show's update will be (venue plan §3.1, D7):

| Changes output | Drawing only |
|---|---|
| a universe added or removed, or re-addressed — its `subnet`, `universe` or `controllerType` | everything else: a patch's position, focus (its stored locate included — §"Stored locate"), media, name, key or head number |
| a patch added or removed | groups and their members, riggings, regions, scene elements, viewpoints |
| a patch re-addressed — its universe or start channel, read as `1-005` through each side's universes | the stage's size |
| a patch re-typed — its `fixtureTypeKey`, which names the mode | |
| a park added, removed or changed in value (`PARK`, by channel: `1-005`) | |

A patch change also names its **facets** (§3.2's Address, Position, Focus, Media, plus Type, Identity
and Other), which is what the Patch list's Draft column says (`Media · L201 → L202`). A renumbered
universe is an output change on the universe and on every patch on it, each of which really has a new
address. A show's hold and its Update review read the same classification (§"Behind, the hold and
Update"), so what Publish says will reach a show is what the show will see — less what the show's own
layer stands between.

**Files.** `models/venueVersions.kt` (the index), `sync/KeptUuidCopy.kt` (the copy),
`venue/VenueVersions.kt` (publish, history, diff, discard), `venue/VenueDiff.kt` (the rule),
`routes/venues.kt` (the admin routes), `routes/projectWriteGuard.kt` (the guards).
`VenueVersionsTest` pins a snapshot to its draft record for record and the guards; `VenueDiffTest`
pins the rule over each kind of change.

## Shows on a venue

A show **on a venue** (venue plan session 3, D1, D2, D5) pins a venue and a version —
`projects.venue_uuid` + `.venue_version`, both null for a standalone show — and its rig is the
venue's at that version plus the show's own layer. `models/RigScope.kt` resolves the pin to the
version's snapshot project (`VenueLayer.resolve`, once per scope, inside the caller's transaction)
and every method reads:

```
rows(kind) = the show's own rows(kind)
           ∪ the snapshot's rows(kind) − the show's hides(kind) − (kind = ELEMENT ? the snapshot's Preset seating : ∅)
members(group) = merge(group.members − the hidden patches, the show's order of it)
```

A pin whose snapshot this desk does not hold resolves to nothing, and the scope is the show's own
rows — but nothing loads such a show (`VENUE_MISSING`, below). `RigScope.own` is never widened: a
write, a sort order and an export are still the show's.

**Hides** (`show_hides`: project, `record_kind` — `PATCH | RIGGING | ELEMENT | REGION | GROUP |
VIEWPOINT` — and `record_uuid`, unique on the three, with a uuid of its own, exported as
`showHides/{uuid}.json` from `formatVersion` 24)
are one of the changes a show makes to a venue's row (`venue/ShowHides.kt`); the others are a
patch's facet overrides (§"Facet overrides"), a patch's or group's recolour (§"Fixture colours") and a
group's member order (`show_group_orders`, `docs/groups-engineering.md` §"Member order"). A uuid is a
record's identity across versions, so a hide outlives an Update to a version that still holds it.
Only a venue record hides (409 `NOT_A_VENUE_RECORD` for a standalone show or a show's own row — delete
that instead), and **nothing the rig still uses hides** (409 `VENUE_HIDE_IN_USE`, naming what holds
it): a show row that links to it by id — read through `VenueLinks`, so a busk rig tile, a cue event,
a scenery change, a show patch or lantern hung on the rigging — and, from the venue's side, a rigging
a visible venue fixture or lantern hangs on and seating a visible seat view sits in. A show group's
membership of a hidden patch is the one exception: `RigScope.members` filters it out, and it is back
when the patch is. Rows that name a hidden patch by **key** — cue, Look and palette rows — stay, and
read as *Missing fixture* as any dead key does. The routes are `PUT /projects/{id}/patches/{pid}/hidden
{hidden}` (the Patch list's), `GET …/patches/hidden` (the hidden ones as Patch list rows), and for all
six kinds `GET /projects/{id}/hides` and `PUT /projects/{id}/hides/{KIND}/{uuid} {hidden}`.

**Keys are one namespace.** A show's own record may not take the key — or, wherever the rig checks a
clash today, the name (rigging, region, element, viewpoint, group) or head number — of a visible
venue record: 409 `KEY_TAKEN_BY_VENUE` (`venue/VenueRigGuard.kt`; one code for every identity, the
message naming which). The clash checks already read the effective rig, so the rule is the code they
answer with. A hidden venue record is not in the rig, so its key and its channels are free — *to
replace a house unit, hide it and patch your own* — and bringing it back while the show's own holds
the key, the head number or any of its channels is 409 `KEY_TAKEN_BY_SHOW`. The patch route's channel-overlap check reads the rig too, so a
hidden head's channels are free for the show's own unit (it read every row on the universe, a hidden
one and another show's included, before).

**Writes to a venue's rows are refused by name.** Every route that takes a rig row by id answers a
**read** for any row of the effective rig (by a scoped id query, so a hidden row or another show's is
404), and a **write** only for the show's own: a write through a show to the venue's row is 409
`VENUE_OWNED`, not a 404 — the row is in the rig, it is not the show's to change
(`VenueRigGuard.ownForWrite`, thrown inside the write's transaction; `VenueException` is mapped in
`plugins/ErrorHandling.kt`); its message names the facet route, which is how a show changes a venue
patch's address, position, focus or media for itself (§"Facet overrides"). That is the patch PUT, DELETE and bulk placements (atomic: the whole
request; non-atomic: that entry), the rigging, region, element, viewpoint and group PUT and DELETE,
the universe DELETE and a controller-type change, and the project's stage size. Four writes are
deliberately not refused, each because it does not change the venue's row:

- **A show group's membership** of a venue patch (D12): a patch PUT carrying only `addToGroup` /
  `removeFromGroupId` goes ahead on a venue patch — into a group the show owns; a venue group's name
  is refused (`findOrCreateGroup`), since a venue group never holds a show's patch.
- **A universe's address and transmit interval**: machine-local, keyed by the **venue** project's id
  (P4), so setting them through a show sets them for the venue and every show on it — which is what a
  node's IP on this desk is. Its controller type is the venue's.
- **An element's *Full detail*** (`PUT …/display-detail`): this machine's switch, keyed by the venue's
  id for a venue element.
- **A venue patch's or group's recolour, and a venue group's order**: the show's own rows
  (`show_colours`, `show_group_orders`), written by a body naming only `colour` (and, on a group,
  `memberOrder`); §"Fixture colours" and `docs/groups-engineering.md` §"Member order".

A show's reads by id and the live gestures act on the whole rig — a fixture command or a fire on a
venue patch, a busk rig tile naming a venue group or patch, *Moves with* on a venue element. The MCP
setup tools refuse the same writes (`docs/mcp-engineering.md` §"Tools on a show on a venue").

**Groups (D12).** A show group may hold venue patches; a venue group holds the venue's alone — the
venue is published from its own rows, so nothing a show does can put its patch in one. A show may
chase a venue group in its own order, the group PUT's `memberOrder` writing it rather than 409
`VENUE_OWNED`; `PatchGroupDto` carries `orderOwner` beside `colourOwner` (`docs/groups-engineering.md`
§"Member order"). `PatchGroupDto`
and `FixturePatchDto` carry `owner` (`SHOW | VENUE`), and a patch's `groups` list only the groups of
the rig it was read in (a snapshot patch is in every show's groups that hold it).

**Seating, stage bounds and overrides.** A **Fixed** seating block (`SeatingParams.block`, the
balcony) loads into a show from the version, with its seat views; a **Preset** block (absent is
Preset) never does — a show seats its own copy (D6). The stage's size is the version's columns
(`RigScope.stageBounds`: `ProjectDetailDto`, `describe_rig`, `get_patch`), and a show on a venue
refuses a write to it. A machine override of a venue record resolves against the **venue** project's
id (`RigScope.overrideProjectId`, P4) — the loader's universe address and interval, the universe
DTO, an element's *Full detail* — so a universe's address is the same in the draft, every version
and every show; a snapshot read directly resolves against its venue too. Scene images: a show reads
its own store, then the pinned version's (`sceneImageStoresOf`), where the version's import put the
venue's paint.

**Projects.** `POST /projects {venueId}` pins a new show to the venue's installed version (409
`VENUE_NOTHING_PUBLISHED` before v1; `NOT_A_VENUE` for any other project); its stage size is the
venue's, so the request's is not stored. `ProjectDto` carries `venue: {uuid, id, name, version,
installed, behind, drawingChanges}` (`behind` below, §"Behind, the hold and Update"); the list's
venue rows carry `venueSummary: {version, publishedAt, patches, universes, riggings, fixedSeating,
shows, behind}`, the Projects page's venue card and the venue's home (`/projects/:id`, navigation
plan §5.2), which reads its version line from it for an operator and lists the shows on the venue
from the list's `venue` pins. **A venue a show pins cannot be deleted** (409
`VENUE_IN_USE`, naming the shows): a show's rows link into its version's rows by id, and the venue's
delete takes its versions; Detach (§"Detach") is the way off. A new show may also take a copy of
one of the version's Preset seating blocks (`seatingPresetUuid`, §"Seating presets"). History answers `shows` — every show
on the venue with its version — which the Publish sheet and History name. A venue's home names them
from the project list instead, which says how far behind each is, with *Open* and *Make current*;
beside the Projects page it is where a venue's version, draft and sync are read, and History and
*Publish vN…* have a door there as well as on the band.

**Copying cues between shows on one venue** (cue model plan §3.8, D18; `docs/cues-engineering.md`
§"Copying"). A cue's events and scenery name the pinned version's rows, so a cue copied from a show
on another version names rows the target cannot reach. The cue copier matches a **venue record by
uuid** whenever both projects are on the same venue: a published version keeps every record's uuid,
so the cannon or the house tabs resolve to the target's own pinned version's row even when the two
shows pin different versions, and even when that version re-keyed or renamed them. A show's own
patch or element, a record the target hides, and anything copied from a project on another venue or
none, fall back to a patch's key and fixture type and an element's name.

### Facet overrides

A show can make five parts of a venue patch its own (venue plan session 5, D4, D5; Name, venue-rig-fixes
plan D24): its **facets**. Each is **whole** — every field it covers, the patch's and each extra
placement's — because shutters without the position they were cut against mean nothing; a patch's
**identity** (key, type, head number) and its placements' count, order and labels stay the venue's.

| Facet | Fields |
|---|---|
| `ADDRESS` | `universeConfigUuid`, `startChannel` |
| `POSITION` | `riggingUuid`, `stageX/Y/Z`, `baseYaw/Pitch/RollDeg`, `lengthM`, and each placement's |
| `FOCUS` | `lanternType`, `beamAngleDeg`, `lampWatts`, `lampKelvin`, `zoomDeg`, `lampRotationDeg`, `shutters`, `gateRotationDeg`, `iris`, `focusSoftness`, `locate` (the patch's alone), and each placement's lantern fields |
| `MEDIA` | `gelCode`, `media`, and each placement's |
| `NAME` | `displayName`, the show's name for the unit |

**Stored** as `show_overrides` (`models/showOverrides.kt`): `project_id`, `record_uuid` (the venue
patch — a uuid is its identity across versions, as a hide's is), `facet`, `value` and `base`, both
the facet's fields as compact canonical JSON (`models/patchFacets.kt`: keys sorted, nulls and
defaults omitted, compared decoded), and a uuid of its own; unique on project, record and facet.
**Placements are carried by the venue placement's uuid** — `placements: [{placementUuid, …fields}]`
— never by position: an entry naming a placement the pinned version lacks contributes nothing, and a
placement the value does not name keeps the venue's fields, which is also how a placement a later
version adds arrives. Universes and riggings are named by uuid, as every link is; an override may put
a unit on the show's own universe or rigging or on the venue's. A Focus override's lantern derives
the patch's kind exactly as a patch write does (`kindUnderLantern`, `resolvePatchFocus`'s rule).

**The rig scope applies them** (§3.3's *patch = S's patch with each facet's fields replaced*):
`RigScope.effective(patch)` answers an `EffectivePatch` — the row with each overridden facet laid
over it — and `effectivePlacements` its placements likewise; only a row of the pinned snapshot takes
one, so a venue, a version and a standalone show read their rows unchanged. Every reader of a facet
field reads through it: the loader (an Address override is where the fixture is built and outputs; a
Media override is the patch metadata it carries), the patch DTO the Patch list and the Stage view
draw, the patch create's overlap check, a universe's patch count, aim and focus, the hides' checks,
and `describe_rig` / `get_patch` / `patch_fixtures`. **An override that names a universe or rigging
the rig no longer has is dormant**: it contributes nothing and the venue's whole facet stands (the
DTO's facet state says `dormant`), rather than half a facet.

**The hide interaction: dormant, kept.** Hiding a patch with overrides keeps them, dormant — a hidden
patch is out of the rig — and they come back with it (unhiding checks its channels where its Address
override puts it). A hidden patch takes no override write but a revert — a new one or an edit is 409
`FACET_PATCH_HIDDEN`, since the unit is not in the rig to see the change on — and its overrides can
still be reverted. A venue rigging a Position override hangs a unit on is in use and
refuses its hide (`VENUE_HIDE_IN_USE`, naming the unit); one an override moved every unit off can be
hidden. A show's own rigging delete detaches an override hung on it, offsets kept (as it detaches a
patch); a show's own universe delete reverts an Address override onto it, so the unit takes the
venue's address again.

**The route** — `PUT /projects/{id}/patches/{pid}/facets/{facet}` `{value | null}`
(`routes/patchFacets.kt`, `venue/ShowOverrides.kt`). `value` overrides the facet, whole, and a new
override records **`base`**: the pinned version's value of the facet at that moment. `null` reverts
it to the venue's. The value is checked like the patch write it stands for, **every problem at once**
(400 `FACET_INVALID`; a field outside the facet is one): Address a universe of the effective rig — by
`universeConfigUuid`, or by `universe` (and `subnet`) number, stored as the uuid — and a start channel
the type fits from; Position the stage ranges, a rigging of the rig and a length only on a type that
takes one; Focus the lantern library and the type's focus rules (a type with no lantern takes none);
Media the type's loadable settings; a placement entry must name one of the patch's, and a placement
the Focus value does not name that inherits the override's lantern must still fit it (its venue zoom
is not cleared, as a patch write would: name it). **An address
overlap is a decision** (P8): allowed, and answered in `warnings`, as the Patch list rings one; a key
clash cannot arise, since a facet never touches a key. Refused: a show's own patch, a standalone
show's and a venue's own — 409 `NOT_A_VENUE_RECORD` (edit the patch); a version —
`VENUE_VERSION_READ_ONLY` from the write guard; an unknown facet — 400 `FACET_UNKNOWN`. It is a stored
show write like a patch edit, so **an operator may make one** (the write guard still refuses an
operator's write to a venue). An Address, Media or Name write to the live show reloads the rig, since
the loader builds a fixture at its address, names it and carries its media. Answers
`{patch, changed, warnings}`.

**The Name facet** (venue-rig-fixes plan D24–D27) is the show's name for a venue fixture; its key, type
and head stay the venue's, so every key a cue, Look, binding or script names still resolves. A blank
name is `FACET_INVALID`; there is no uniqueness check, as for a show's own patch (only `(project, key)`
is unique). **Every reader of a patch's name in a show reads the show's**: `EffectivePatch.displayName`,
and `RigScope.nameOf(patch)` where a reader holds the row — the patch DTO, the loader, the busk rig's
tiles, a group's members, a cue event's fixture, the trigger and command guards' refusals, the surface
labels, the dead-reference names, `get_patch`'s hidden fixtures and the Update review's names. The
patch PUT still refuses a venue row's name (`VENUE_OWNED`); the Patch sheet's name cell on a venue row
and the fixture sheet's Name card write the facet instead, and so does `override_venue_fixtures`' `name`.
`VenueDiff` files a venue's rename under `VenueFacet.NAME`, not Identity: under a show's Name override
it is drift, else it reaches the show as before. Detach writes the effective name into the copy, and
Attach pairs a show patch that differs from a venue patch only by name as that patch with a Name
override (`venueFacetOf` reads the name as a facet, so the pairing's facet loop takes it).

**Drift** is the pinned version's current value of a facet differing from the override's `base`: the
venue changed something the show had overridden. An Update moves the pin and leaves the base, so the
drift appears then (§"Behind, the hold and Update"). **Editing an override keeps its base**, so the drift stays drawn until the show
answers it: ***Keep mine*** — `POST …/facets/{facet}/keep-mine`, the override stays and `base` becomes
the venue's current value (409 `FACET_NOT_OVERRIDDEN` with none) — or ***Take venue's***, which is a
revert (`{value: null}`). `FixturePatchDto.facets` lists a venue patch's overridden facets, each
`{facet, value, venue, drifted, base?, dormant}` (`base` only when drifted), the patch's own fields
already the overridden ones; `universeConfigUuid` beside them names the universe an Address facet
does. **The drift read is `ShowOverrides.drift(project, snapshotId?)`** — every override against the
pinned version, or against any version's snapshot, each `{recordUuid, patchKey, facet, value, base,
current, missing, dormant}` with `drifted` (`dormant` judged against the pinned version only) — which is what the Update review calls with the target
version's snapshot (`missing` is an override whose patch that version lacks; §"Behind, the hold and Update").

**Not a drag.** The Stage editor's drag of a venue patch is still `VENUE_OWNED` (the bulk placement
route): a Position override is a decision taken whole, in the fixture sheet's *This show*, with a base
recorded — not the side effect of a drag. The fixture sheet (`VenuePatchPanel`, the Patch list's and
the Stage editor's) draws a *Venue | This show* switch per facet, the drift note with *Keep mine* and
*Take venue's*, and the Patch list's *This show* column five chips, lit where overridden and amber
where drifted. The Name card sits in the sheet's Identity block. A venue rigging, element, region, group or viewpoint is still only hidden
(`FU-VENUE-ELEMENT-OVERRIDES`) — but for a group's colour, which a show recolours (§"Fixture
colours").

### Undoing a patch, hide or facet

The show history (`docs/undo-engineering.md` §"Restore") puts the rig back like any other record: a
patch with its placements, a group with its members, a universe, a hide, a facet override, a recolour,
a group order, a park and a park release, each with its row id. On the live project each reaches the
fixtures as its own route's write does: what rebuilds them (a patch's address, type or key, a group's
members, a universe, an Address, Media or Name override, a patch or group hide) reloads them, a drawn field or
a Focus override refreshes the patch metadata, a recolour announces the fixture list, and a Position
override or a hide of a rigging, element, region or viewpoint is drawn only; the parks reload. While a
cue is held an undo that rebuilds or moves a park asks first (409 `HISTORY_CONFIRM`, *The fixtures
reload: Fixture “spot-3”*), since the rig moves under the running show; a drawn-only one does not.

A show on a venue's undo is held to the one namespace (§"Shows on a venue"): one that would leave a
show record sharing a key, head number or name with a venue record it did not share before — a patch
put back on a key whose venue fixture was unhidden since, or a hide taken away from under a key the
show reused — is refused whole (409 `HISTORY_UNDO_BLOCKED`, *It would clash with the venue*). An
operator's undo onto a venue is 403 `VENUE_ADMIN_ONLY`, as its stored writes are. A universe's address
is machine-local and never undone (D4): a universe an undo takes away keeps its override row, so a redo
finds its address again.

### Behind, the hold and Update

A show is **behind** when its pin is older than the installed version (venue plan §3.1, D2, D7;
session 6). `venue/ShowBehind.kt` judges how far, reading the gap through `VenueVersions.diff` — the
same diff History draws, through its snapshot cache — and §"The diff rule" above:

- **`OUTPUT`** when an output-affecting change **reaches the show**. Two kinds do not, and count as
  drawing: a change to a patch the show **hides** (removed, re-addressed or re-typed, it drives that
  unit at neither version), and a **re-address** of a patch whose Address the show **overrides**,
  where the override applies at both versions (its universe is in both rigs) — the show sends that unit
  to its own address either way, and the venue's move is drift, said by the review and the Patch
  list's chip. A re-type, a universe change and an added patch always reach it. The reasoning: the
  hold is for what an Update would change on the wire, and a hold over a change the update itself
  would not make only darkens the rig until someone presses a button that sends the same thing. A gap
  that cannot be read fails closed, as `OUTPUT`.
- A change to a **park** on a channel the show **parks itself or has released** counts as drawing too
  (§"Venue parks"): the show's own word on the channel stands at both versions, so the venue's park
  never reaches it. Any other park change is output — a park holds a channel above everything the
  show sends.
- **`DRAWING`** otherwise; **`NONE`** on the installed version, for a standalone show, a venue, and a
  pin this desk lacks (it loads no rig, `VENUE_MISSING`).

`ProjectDto.venue.behind` carries it. A show behind on output **opens held**: `DbFixtureLoader` asks
`state/VenueHoldService.kt` before it builds a controller, and every controller sends zero on every
channel but a parked one (a park gets through the hold), while the show composes and draws (`docs/dmx-engineering.md` §"The hold"). *Run against vN* (`POST
/projects/{id}/venue/run-against {on}`, the current project, both roles, 409 `VENUE_NOT_BEHIND` when
there is no hold) lifts it for this pin pair on this desk run — a reload keeps it, another project, a
moved pin, a newer version or a restart drops it — and keeps the installed version's trigger, arm and
command channels reserved idle. Arm, fire and fixture command are 409 `VENUE_HOLD` while the show is
behind on output, held or running against. A publish and a venue pull re-judge the live show, but a
show the hall moves under **mid-run** is never blacked out: it carries on as if run against its pin —
output live, the new version's trigger and command channels reserved, arming refused — and opens held
the next time it is opened (`VenueHoldService.refreshCurrent`; decided with Chris, 2026-10-11, since an
unattended venue sync could otherwise black out a performance). An Attach behind on output and a
snapshot restore whose restored pin is behind on output do the same for the live show they reload
(`VenueHoldService.runAgainstOnLoad`, recorded before the reload; `docs/sync-engineering.md`
§"Restoring a snapshot"). `venue.hold`, `docs/websocket-engineering.md`.

**Update** (`venue/VenueUpdate.kt`, P3, P8): `GET /projects/{id}/venue/update?to=n` is the review,
`POST …/venue/update {to?, decisions, dryRun?}` the update, both roles (a stored show write, as a hide
or a facet override is). One transaction:

1. The pin moves; every `VenueLinks` link the show's own rows hold into the pinned snapshot is
   re-pointed to the target's row of the same uuid, link by link through `VenueLinks.ALL` in its
   order (as `repointAll` does), so each link's unmatched rows can be dropped as step 2 says.
2. A link to a record the target lacks is **dropped**: a show patch or placement hung on a removed
   rigging comes off it and keeps its position; a group member, a busk tile, a cue event or a cue's,
   stack's or Look's scenery row is deleted. A show patch on a removed universe cannot be dropped and
   is a **blocker** (`UNIVERSE_REMOVED`) — re-patch it first.
3. Hides and overrides follow by uuid. A hide or an override of a record the target lacks is dropped
   too; a drifted override is **kept** (its base untouched, so the Patch list lights the drift after),
   unless answered `TAKE_VENUES`, a revert. An override naming a universe or rigging the target rig
   lacks stays, dormant, and the review lists it.
4. The target rig is checked: a **key clash** with the show's own records — a patch key or head
   number, any other kind's name, the namespace §"Shows on a venue" keeps — is a blocker
   (`VENUE_UPDATE_BLOCKED`); an **address overlap** the update introduces between something the show
   owns (its own patch, or a venue patch it re-addresses) and a venue patch is a **decision** (P8):
   `KEEP_BOTH`, `READDRESS_MINE` (the nearest free start on its universe, or `startChannel`),
   `HIDE_VENUES` or `REMOVE_MINE` (deletes an own patch; reverts an Address override). An open one is
   `VENUE_UPDATE_UNDECIDED`, an unknown or unfitting answer 400 `VENUE_UPDATE_INVALID`.
5. **Dead references**: every fixture key and group name the update takes out of the rig that the
   show still names, with who names them — wherever a key is stored, as `RigKeyReferences` walks it:
   cue rows, layer targets and ad-hoc FX (a selection's items too), Look rows (an element's key
   too) and FX, palette rows, surface bindings and scripts (`VenueRigChecks.deadReferences`, shared
   with Attach). The rows stay and read as *Missing fixture*, as a deleted fixture's do.
6. **Parks** follow by themselves: the show's own parks and its releases are keyed by channel, so the
   pin moving is all an Update does to them. The review's `carryOver` lists each as `PARK` or
   `RELEASE`, saying what the venue does on its channel from the pin to the target (*Your park of
   1-007 at 200 stays: the venue's park moves from 255 to 10 in v4*; a release on a channel the target
   no longer parks is kept, dormant). There is no drift for a park and no *Keep mine* / *Take
   venue's*: a re-park records no base (decided with Chris, 2026-10-13).

The review is the same run **rolled back**, so it cannot disagree with the update; it answers
`{from, to, output, drawing, carryOver, drift, dropped, decisions, blockers, deadReferences}`. `to` is
the installed version when absent and must be newer than the pin (`VENUE_UP_TO_DATE`). A live show
reloads (`switchProject`), which judges its hold afresh. A pulled pin move (a peer's Update, through
the show's sync) reloads the live show the same way, so the hold follows it with no `formatVersion`
change: the pin already travels in `project.json` (session 4). `VenueUpdateTest` pins each link kind,
the drops, the dead keys, drift before and after, P8 and the operator's reach; `VenueHoldTest` the
classification, the hold and *Run against*.

### Extract

`POST /projects/{id}/venue/extract {name, include?, dryRun?}` — admin only — moves a show's room and
house rig into a new venue, publishes v1 and pins the show to it (`venue/VenueExtract.kt`), so the
show loads **the same fixtures at the same addresses**, now through its pin (`ShowsOnVenueTest`
compares the loaded rig — every channel's fixture and attribute, every group's members — and the
scope's uuids before and after, on `RichProjectFixture`).

- **What moves** — `include`, absent for all: `UNIVERSES`, `PATCHES` (with their placements),
  `RIGGINGS`, `REGIONS`, `ELEMENTS` (every `VENUE`-layer element but seating), `SEATING`, `GROUPS`,
  `VIEWPOINTS` (camera views; a seat view moves with its Fixed seating), `PARKS` (the show's parked
  channels, which link to nothing and so move whatever else does — §"Venue parks"). Each row changes project,
  uuid kept. The parts are checked against each other first (400 `VENUE_EXTRACT_INCOMPLETE`, every
  problem named, nothing moved): a patch on a universe or hung on a rigging that stays, a group
  holding a patch that stays, a platform decking a region that stays. A show already on a venue is
  409 `VENUE_EXTRACT_REFUSED`; nothing to move, 409 `VENUE_EXTRACT_EMPTY`.
- **Seating per block (D6).** Fixed seating moves. Preset seating is **copied** into the venue with
  its uuid and **stays the show's**: a preset is the venue's to offer, and a show seats its own copy
  (the scope leaves the version's out, so the effective rig has it once).
- **Machine overrides follow their records**: every `machine_overrides` row of the show keyed by a
  moved record's uuid — a universe's address and interval, an element's *Full detail* — moves to the
  venue's id, which is what a venue record resolves against. Nothing is copied, so the show keeps no
  stale twin.
- **Scene images**: the images a moved or copied element is painted with are copied from the show's
  store into the venue's (`hydrate`); publishing v1 copies them on into the version's own store, which
  is where the show reads them from now. The show's copies are left for its prune.
- **Links** are re-pointed after v1 exists: `VenueLinks.repointAll(show, venue, v1)` moves every link
  the show's remaining rows hold into the moved rows — busk rig tiles, cue events, scenery, a show
  group's members when `GROUPS` was left out — onto v1's row of the same uuid. A link that finds
  none fails the extract.
- **One transaction.** The move, the venue, v1 — `KeptUuidCopy`'s export and import, whose own
  `transaction` blocks join the outer one, Exposed's default without nested transactions — and the
  pin commit together or not at all. File IO is outside it: the images copied into the venue's store
  and hydrated into v1's (and v1's prompt-book PDFs) are written as it runs and removed, best effort,
  when it rolls back. **A dry run is the same run rolled back**, so it answers exactly what the move
  would do — the rows, the copied seating, the links per `table.column`, the overrides and images —
  and leaves the database and both stores as they were.
- A live show reloads (`switchProject`), onto the same rig.

The Projects page's *Extract a venue from a project…* (the Venues row) and a standalone show's
*Extract a venue…* (its card's menu) open a sheet whose preview **is the dry run**, read again as the
name, the show or the parts change (session 7).

### Detach

`POST /projects/{id}/detach {dryRun?}` — both roles — flattens a show on a venue into a standalone
show (venue plan D9, session 7; `venue/VenueDetach.kt`): the archive, and the rare show that leaves
its hall. Moving a show to another venue by its keys is `FU-VENUE-TOURING`, not this. It is Extract's
mirror, and `VenueDetachTest` checks it the way `ShowsOnVenueTest` checks Extract: the loaded rig —
every channel's fixture and attribute, every group's members — and the scope's uuids are the same
before and after, on `seedShowOnVenue`, whose three overrides must come over applied.

- **What is copied** is the effective rig at the **pinned** version, less what the show owns: every
  universe, and every patch (with its placements), rigging, region, scene element, group and viewpoint
  of the snapshot the show does not hide. A patch is written with `RigScope.effective`'s fields and a
  placement with `effectivePlacements`' — the overrides **applied**, never the snapshot row's, and a
  dormant override contributing nothing, as it does to the load. A venue group comes over with its
  members as the rig sees them. **Preset seating is left out** (the show already seats its own copy,
  which the rig reads in its place); Fixed seating comes over with its seat views.
- **Parks are flattened too** (§"Venue parks"): every park of the snapshot the show neither re-parks
  nor releases becomes the show's own row, the venue park's uuid kept, so every parked channel holds
  its level; the show's releases are dropped (`parkReleasesDropped`) and its own parks stay.
- **Uuids are kept.** Everything the show holds that names a venue record names it by uuid — a seat
  view's seating, a platform's region, a scenery row once re-pointed, a peer's importer maps — so the
  copy is the same record under the show, as Extract's move is the other way. uuid columns are not
  unique; the venue's draft and versions keep theirs. The tables' own unique names cannot clash
  (§"Shows on a venue"'s one namespace), and a row that came in by a door that never checked is
  refused by name (409 `VENUE_DETACH_BLOCKED`) rather than as a constraint error.
- **Machine overrides are copied, never moved** (P4): a venue record's resolve against the venue's id,
  which the venue and every other show on it still use, so each `machine_overrides` row of the venue
  keyed by a copied uuid is copied to the show's id — the universe address resolves for the show, and
  still for the venue. The scene images a copied element is painted with are copied from the version's
  store (else the venue's) into the show's.
- **Links** are re-pointed link by link through `VenueLinks.ALL`, from the snapshot onto the show's
  row of the same uuid. One that finds none named a record the show hides — only a show group's member
  can, since a hide is refused while anything else uses its record — and goes, as Update drops a link
  to a removed record; the answer lists it. Nothing may be left pointing into a snapshot (checked).
- **Colours**: each copy takes the colour the show drew it in — its recolour, else the venue's — and
  the recolours go (§"Fixture colours").
- **Then** the show's hides and overrides are deleted, and the pin, `venue_repo` and the stage size —
  read from the version until now — are written onto the show.
- **The pin becomes the show's origin** (venue-attach plan D1): `projects.detached_from_venue_uuid` +
  `.detached_from_version`, written in the transaction that clears the pin and answered as
  `detachedFrom` `{venueUuid, version, venueId?, venueName?}` — as the project list and detail carry it
  too. A clone keeps it, Extract clears it (a show that extracts a venue is on it, not detached from
  another), so does Attach (§"Attach"), and it is portable: `project.json`'s `detachedFromVenueUuid` and `detachedFromVersion`, so a
  show detached on one desk and pulled on another can still be attached with its origin. A show detached
  before this was recorded has none.
- **A show that is behind detaches at its pin** — what it runs — not at the installed version: an
  update has decisions only Update can ask. The answer carries `behind` and `installed`, and the
  confirm says the hall's later changes stay behind. A live show reloads, which lifts a hold: a
  standalone show is never behind.
- **Who.** Either role: a detach changes only the show — its own rows and its pin — like Update, a hide
  and a facet override, and an operator may already delete a show. The venue (`VENUE_ADMIN_ONLY` for an
  operator) and a version (`VENUE_VERSION_READ_ONLY`) are refused by the write guard; an admin's on a
  venue, or a standalone show, is 409 `NOT_A_VENUE_SHOW`; a pin this desk lacks is `VENUE_MISSING`.
- **One transaction, and the dry run is the same run rolled back** — the confirm's preview. The images
  are the step outside it: a dry run copies none (it counts them), and a real run that fails removes
  the ones it copied (`SceneImageStore.delete`).
- **Sync.** A detached show exports as a standalone show — no pin in `project.json`, no `showHides/`
  or `showOverrides/` — and needs no `formatVersion` change: a peer's pull replaces its rows and clears
  its pin through the importer that already does (`mergeProjectPin` takes the remote's when the local
  pin is the base's), and a desk with no copy of the venue imports it as any standalone show
  (`VenueRepoSyncTest`).

### Attach

`GET /projects/{id}/venue/attach?venue=&to=` is the review and `POST …/venue/attach {venueId, to?,
decisions, dryRun?}` the attach — both roles — putting a standalone show onto a venue version
(venue-attach plan; `venue/VenueAttach.kt`): Detach in reverse. The show's rows that are the venue's
records go, its differences become what a show on a venue already holds (facet overrides, hides,
releases and its own additions), and the pin comes back. `to` defaults to the installed version.

**The pairing** is `venue/VenueAttachPairing.kt`: a pure function over three row sets — the show's own
rows, the version it was detached from (its origin) when this desk holds it, and the target version,
read by `VenueAttachRows` — answering an `AttachPlan` and writing nothing. Each show record pairs with at
most one target record of its kind, by uuid first (a version keeps its records' uuids, so a detached
show's rows still share them) and then by key: a patch's key, a universe's `subnet:universe`, any other
kind's name; a scene element only on the VENUE layer and never as Preset seating. Each pair compares the
show's value with the target's, and with the origin's where there is one, so a change the venue made is
told from one the show made: equal is inherited (the show's row goes and its links are re-pointed onto
the venue's); a patch facet only the show changed becomes an override based on the target, one both
changed an override based on the origin (drift); a differing identity (key, type, head number, placement
count) keeps the show's by default, *Take venue's* renaming its references; differing hall structure
takes the venue's and a differing group keeps the show's. Whatever the show keeps while a venue record
matches it hides that record and takes a fresh uuid — a function of the show and the row, so the review
and the attach mint the same one — and no uuid is held by both a show row and a visible venue row. A
venue record with no pair is hidden when the origin held it (the show removed it) and comes in
otherwise, unless the in-use rule refuses the hide; universes always come in; parks and machine
overrides follow the plan's §3.5, parks three ways too (a show park still at the origin's value takes the
venue's re-park or unpark since, as an output change). A park names its universe by number, so a show
park on a universe paired with a venue universe of another number is compared, and kept, at the venue's
number — its row moved (`AttachWrites.parksMoved`) — and so follows the fixtures on that universe. A key, head number or name the show keeps that a
venue record it cannot hide holds is a blocker — the check Detach's own lacks for head numbers — and so
is a show universe whose number a venue universe holds. Each choice is a decision answered by id
(`identity:`, `hall:`, `group:`, `drift:`, and without an origin each incoming record's `hide:`), with a
default applied when unanswered.

**The attach writes the plan as given**, in one transaction, in the plan's §4.2 order:

- **Links** from each replaced show row move onto the target row it pairs with, through
  `AttachWrites.replaced` — by row id, not uuid, since a pair made by key has two
  (`VenueLinks.Link.repointByIds`). A placement's patch and a member's group are ownership, not links:
  a replaced patch's placements and a replaced group's members go with their rows.
- **Uuid-keyed references** to a paired record are rewritten (a seat view's seating, a platform's
  region), the show's machine overrides of replaced records dropped (they resolve against the venue's id
  now) and of kept ones re-keyed to the fresh uuid.
- **The pin** is written — `venueUuid`, `venueVersion` and the repo hint from the venue's sync config —
  and the origin cleared. The stage is read from the version from then on.
- **The replaced rows** are deleted, children first, and the show's parks the venue's now hold.
- **Then** the overrides with their base, the recolours (§"Fixture colours"), the hides, the releases and every kept row's fresh uuid (its
  placements' too), and the *Take venue's* renames through `RigKeyReferences.rewrite` — cue rows, layer
  targets and ad-hoc FX, Look rows and FX, palette rows, bindings, busk rig element tiles and
  each item of a selection FX. Scripts are never rewritten.
- **The venue's guards** run on a fresh `RigScope`, the ones Update runs (`venue/VenueRigChecks.kt`): a
  key, head number or name a show record shares with a visible venue record is a blocker; an address
  overlap the attach introduces — two units that did not overlap before, named by their uuids after —
  is P8's decision (`KEEP_BOTH | READDRESS_MINE | HIDE_VENUES | REMOVE_MINE`), listed as `overlaps` and
  answered with the decisions. *Remove mine* on a patch kept by *Keep mine* takes that hide of the
  venue's patch with it, so the unit is the venue's again rather than gone from the show (the overlap's
  message says so). The dead references are Update's: keys and group names leaving the rig that the show
  still names anywhere `RigKeyReferences` reads — rows, layer targets, selection items, element keys,
  bindings and scripts. A renamed key's old name is one of them only where a script still names it,
  since scripts are never rewritten.
- **Commit or roll back.** A dry run, a blocker (409 `ATTACH_BLOCKED`) or an unanswered overlap (409
  `ATTACH_UNDECIDED`) rolls back, so **the review is the attach rolled back** and cannot promise what the
  attach won't do. An answer to no decision, or one its decision does not take, is 400 `ATTACH_INVALID`.

`AttachReviewDto` is the plan's lists (`output`, `drawing`, `inherited` counts, `overrides`, `kept`,
`hides`, `additions`, `incoming`, `renames`, `decisions`, `blockers`) plus `overlaps`, `deadReferences`,
each rename's reach (`usedBy`: who names the key, read before writing), `behind`, `installed` and
`runAgainst`, and `notes`: for a live show, the renamed fixtures whose programmer values, Locate and
hand-run FX the reload drops, since the carry names them by their old key (as a `rename_fixtures`
or a sync pull leaves them). **A live show reloads** (the carry), and one attached behind on output keeps running
against its pin rather than going dark (`VenueHoldService.runAgainstOnLoad`, recorded before the reload,
as a publish does for a running show); one not live opens held next time, as any behind show. **Who.**
Either role, as Detach; a venue and a version are refused by the write guard, and an admin's on a venue,
or a show already on one, is 409 `NOT_A_STANDALONE_SHOW`. **Sync.** No `formatVersion` change: the attach
writes hides, overrides, releases and the pin, which sync already carries, and clears the origin.
**The sheet** is the frontend's `AttachVenueSheet` (frontend CLAUDE.md §"The app bar and the switcher"):
it reads the review again with the answers so far after every answer, because an answer can retire
another decision — an identity taken as the venue's retires the group decisions its members made — or
take an answer off one, and drops an answer the desk refuses on either count (`No decision '…' in this
attach`, `'…' does not answer '…'`, both sentences pinned here). A dry run sends *Re-address mine*
without a start, so the desk picks the free one it suggests; the attach sends that suggestion.
`VenueAttachTest` checks P2's round trip — detach, then attach at the same version: the effective rig,
the parks, the hides, overrides and releases, and the output from one programmer state, all as before —
and each blocker, overlap, rename and refusal; `VenueAttachPairingTest` pins the pairing's cases.

### Venue parks

**Parks can be made on a venue, and they reach its shows with a version** (decided with Chris,
2026-10-13). A venue's `parked_channels` rows are its draft's, like its patch; publishing freezes them
into the version (they were already portable, so `KeptUuidCopy` copies them and the venue repo carries
them), and a show takes them only when it is on, or updates to, a version that holds them. Parks stay
**channel-level** — a universe number and a channel, never following a fixture — so a venue park is on
a channel of the hall whatever the show patches there.

**A show on a venue runs its pinned version's parks, overlaid by its own and less its releases**
(`models/VenueParks.kt`, the `RigScope` of parks):

```
effective(c) = show's own park(c) ?: (c ∈ show's releases ? unparked : version's park(c))
```

- **Re-park.** Parking a channel in the show writes the **show's own row**, whatever the venue parks
  there — a version is read-only (`VENUE_VERSION_READ_ONLY`), and a show never writes its venue's rows.
  Its value replaces the venue's for this show. Unparking it brings the venue's park back
  (`UnparkOutcome.VENUE_RESTORED`) — park to park, so nothing is handed down.
- **Release.** Unparking a **venue** park in a show stores a release (`show_park_releases`: project,
  universe, channel, its own uuid; unique on the three) and hands the venue's value down as any unpark
  does, so the output does not move (`RELEASED`). It is keyed by **channel**, not by the venue park's
  uuid, so it survives the venue unparking the channel and parking it again; one with no venue park
  under it at the pin is **dormant** — it releases nothing, is kept, and an Update to a version that
  parks the channel honours it.
- **One word per channel.** Parking a released channel deletes the release, so unparking that park
  brings the venue's back rather than the release. *Restore* (`restoreChannelPark` over the socket,
  `ParkManager.restoreVenuePark`) drops a release, and the show's own park over a venue park, taking
  the venue's back.
- **Who.** In a venue a park is the venue's rig, so an operator's park or unpark is refused —
  `parkError VENUE_ADMIN_ONLY` over the socket, the tools' *Only an admin can change a venue.* over
  MCP; in a show either role parks, as before.
- **Where it is read.** The loader (`ParkManager.loadFromDatabase`), a switch's hand-over
  (`ParkManager.storedParks` — so a channel two shows on one venue both inherit keeps its level across
  the switch), the reload carry (`ShowCarry`, through the live `ParkManager`) and the hold (a held
  show's venue parks get through it, as its own do) all read the effective parks. A refused park
  `Show.dropRefusedParks` forgets that is the venue's is left out for the show's life rather than
  deleted from the version.
- **Behind and Update.** A venue park added, removed or changed between the pin and the installed
  version is an **output** change (§"The diff rule"), so it holds the show — unless the show parks or
  releases that channel itself (§"Behind, the hold and Update"). The Update review lists the show's
  parks and releases as carry-over (step 6 there).
- **Wire.** `parkState` carries each park's `owner` (`SHOW | VENUE`), a re-park's `venueValue` and the
  `released` list (`docs/websocket-engineering.md`); `park_channel`, `unpark_channel`,
  `get_current_state` and `describe_rig` say whose each park is (`docs/mcp-engineering.md`). The
  Channels cards draw a venue park as *V*, the DMX sheet names it on the cell's hover and offers
  *Restore*, and every unpark confirm names the venue parks it would release.
- **Sync.** `formatVersion` 27 — `docs/sync-engineering.md` §"Version 27 — venue parks". Extract moves
  a show's parks into the venue (`PARKS`), Detach flattens the ones it runs (§"Detach").

`VenueParksTest` pins the layering, release, restore and re-park, the hold, a switch between two shows
on one venue and a pin-moving reload without a frame at zero, Detach and the diff classification;
`ParkSocketTest` the wire and the operator refusal; `McpParkToolsTest` the tools' owners.

### Seating presets

A venue's **Preset** seating (D6) is a stalls layout a show **copies**, never references: *Create*
copies one, and *Replace from preset* swaps the show's for a fresh copy (`venue/SeatingPresets.kt`).

- `GET /projects/{id}/seating/presets` answers a venue's presets at its **installed** version (what
  Create offers) or a show's at its **pinned** one, with the version, its date and note, and — for a
  show — its own seating, each block marked `fromPreset` when it keeps a preset's uuid. 409
  `NOT_A_VENUE` for a standalone show. Both roles.
- `POST /projects` `{…, venueId, seatingPresetUuid}` copies that preset into the new show in the same
  transaction (400 `SEATING_PRESET_UNKNOWN` for one the version lacks, or without a `venueId`).
- **The copy is the show's own row with no `block`** (a show's seating ignores it), every other stored
  field the version froze, and the **preset's uuid kept**, as Extract's copy keeps it: a venue seat view
  sitting in that preset finds the show's copy, and the copy reads as that preset.
- `POST /projects/{id}/seating/from-preset {elementUuid, force?}` replaces **every** seating block the
  show owns. The show's seat views in them move to the copy; one whose seat the copy lacks (a seat id
  names the same row and number) is 409 `STAGE_ELEMENT_IN_USE` naming it, and `force` goes ahead and
  leaves it without a seat — the element delete's and reshape's rule. A venue's seat view is the
  venue's and is not moved. Scenery naming the stalls follows the copy when the show had one block;
  with several, each owner might hold a row for each, so they are swept, as an element delete sweeps
  them. Both roles, a stored show write. Project Settings' Regions tab carries it for a show on a venue.
- **Names.** A Preset is out of the show's rig, so another of the show's own elements may hold its name;
  a copy that would take it — on Create or a replace — is 409 `SEATING_PRESET_NAME_TAKEN`, named, not a
  constraint error. A replace steps the show's old blocks aside first, so they never clash, and a re-copy
  of the **same** preset keeps this machine's *Full detail* for it: the override is keyed by the uuid the
  copy keeps.

**Sync, export and clone** (session 4, `docs/sync-engineering.md` §"Version 24"). A show's archive
holds its **own rows only**, its hides (`showHides/{uuid}.json`) and its pin in `project.json`
(`venueUuid`, `venueVersion`, and `venueRepo`, a hint naming where the venue syncs); its links into
the venue are the venue records' uuids. The importer seeds its uuid maps from the pinned snapshot
before a row lands, so those links resolve to the venue's rows. **A show whose pinned version this
desk does not hold is 409 `VENUE_MISSING`** — on an import, an add-remote-project, a clone and a pull
(checked before the working tree moves) — naming the venue (by name, when an older version is here)
and the repo it syncs from: import the venue's repo first, then the show. A **clone** keeps the pin:
only the show's own rows are re-identified, so it is a show on the same version, loading the same rig.
A show with a missing version that is somehow on the desk (a hand-edited database — a venue a show
pins refuses delete) is refused by the switch with `VENUE_MISSING`, and if it is current when the desk
starts it loads **no rig** — no fixture, no controller — so the desk comes up outputting nothing and
can switch away (`venue/VenuePins.kt`, `DbFixtureLoader`).

**Where it shipped.** Facet overrides in session 5 (§"Facet overrides"); a show that is behind, the
hold and Update in session 6 (§"Behind, the hold and Update"); the Projects page, Create's stalls
preset, *Replace from preset* and Detach in session 7 (§"Detach", §"Seating presets"). Moving a show to
another venue is `FU-VENUE-TOURING`.

**Files.** `models/RigScope.kt` (the effective rig, `VenueLayer`), `models/showHides.kt`,
`venue/ShowHides.kt`, `venue/VenueRigGuard.kt` (`VENUE_OWNED`, the key namespace),
`venue/VenueExtract.kt`, `venue/VenuePins.kt` (`VENUE_MISSING`, the repo hint), `venue/ShowBehind.kt`,
`venue/VenueUpdate.kt`, `venue/VenueRigChecks.kt` (Update's and Attach's guards), `venue/VenueDetach.kt`,
`venue/VenueAttachPairing.kt`, `venue/VenueAttachRows.kt`, `venue/VenueAttach.kt`, `venue/SeatingPresets.kt`,
`state/VenueHoldService.kt`, `dmx/OutputHold.kt`, `routes/showHides.kt`, `routes/venueExtract.kt`,
`routes/venueDetach.kt`, `routes/venueAttach.kt`. `ShowsOnVenueTest`, `VenueDetachTest`,
`VenueAttachPairingTest`, `VenueAttachTest`, `SeatingPresetTest` and `McpVenueToolsTest` pin it;
`ProjectRoundTripTest` and `VenueRepoSyncTest` the sync.

