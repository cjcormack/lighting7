import { useCallback, useMemo, useSyncExternalStore, type ReactNode } from 'react'
import {
  findColourSource,
  findDimmerAttribute,
  findGroupColourSource,
  findStrobeAttributes,
  resolveFixtureKind,
  type ColourAttributeDescriptor,
  type Fixture,
  type FixtureTypeInfo,
  type SettingAttributeDescriptor,
  type SliderAttributeDescriptor,
} from '../../store/fixtures'
import type { GroupColourAttributeDescriptor } from '../../api/groupsApi'
import type { FixturePatch } from '../../api/patchApi'
import { findGel } from '../../lib/gels'
import { colourFilters, filterColour, fittedAttributes } from '../../lib/fittedMedia'
import { useGelIndex } from '../../hooks/useGelIndex'
import { useLanternIndex } from '../../hooks/useLanternIndex'
import { lampHex, unitLamp, type Lamp } from '../../lib/lamp'
import {
  getChannelValue,
  subscribeToChannels,
  useColourValue,
  useSettingValue,
} from '../../hooks/useAttributeValues'
import { useChannelSource } from '../../hooks/useChannelSource'
import { strobeAnimates, strobeFactor } from '../../lib/strobeBands'
import {
  isAnimatedBand,
  isTwoColourSplit,
  settingColourAt,
  settingSplitAt,
  sourceBandColour,
  type SettingSplit,
  sourceBandLevel,
  useColourBandTime,
} from '../../lib/colourBands'
import { useGroupColourValues } from '../../hooks/useGroupAttributeValues'
import { colourFactor, useNormalizedIntensity } from '../../hooks/useNormalizedIntensity'
import { computeNormalizedHueCss } from '../../lib/colourMath'

/**
 * How lit a fixture is and in what colour, independent of how any one surface draws it.
 *
 * Both numbers are raw, not display-ready: `color` is the hue at **full** brightness and
 * `intensity` is the **linear** 0..1 level. Each medium applies its own curve — the DOM marker
 * folds `perceptualBrightness` into a box-shadow and an opacity, the 3D scene splits it (`level^0.6`
 * on the lens, linear on the cone so it can double as the beam cull), and the busk rig's tiles draw
 * a live bar from it. A pre-baked CSS string would take that choice away, which is why `useColourAppearance`
 * is not the shape this needs: it returns only the baked string and drops the level.
 */
export interface FixtureAppearance {
  /** Full-brightness hue, either `#rrggbb` or `rgb(r, g, b)`. */
  color: string
  /** Linear 0..1 — dimmer × colour magnitude. */
  intensity: number
  /** Per-element colours for a multi-element fixture (pixel bars); absent otherwise. */
  segments?: PixelSegment[]
  /**
   * A colour wheel held between two slots (wheel-colour-chase plan D9): each half's colour through
   * the head's filter wheels, [color] being their mix. Absent while the wheel shows one slot whole.
   */
  split?: { a: string; b: string; share: number }
}

export interface PixelSegment {
  css: string
  intensity: number
}

/** The white every surface falls back to for a colourless fixture not hung with a lantern (a lantern draws its lamp, `lib/lamp.ts`). */
export const DEFAULT_FIXTURE_COLOUR = '#fff8d5'

/** The violet a UV-only unit draws: UV alone through `foldChannels`, the tint UV gives an RGB head. */
export const UV_FIXTURE_COLOUR = '#8b00ff'

/** Whether a unit's only light is UV: a UV cannon, whose UV channel is its dimmer. */
export function isUvOnly(fixture: Fixture | undefined): boolean {
  const caps = fixture?.capabilities
  return caps != null && caps.includes('uv') && !caps.includes('colour')
}

/**
 * What a unit with no colour channel, lamp or gel draws: violet for a UV-only unit, else
 * [DEFAULT_FIXTURE_COLOUR]. Shared with the 3D scene.
 */
export function fixedFixtureColour(fixture: Fixture | undefined): string {
  return isUvOnly(fixture) ? UV_FIXTURE_COLOUR : DEFAULT_FIXTURE_COLOUR
}

/** Grey and barely lit — how every surface draws a patch with no matching fixture, so it reads
 *  as visibly *not* a live light rather than as a lamp at full. Shared with the 3D scene, which
 *  has its own dispatch over the same colour sources and must agree with the plot and markers. */
export const PLACEHOLDER_FIXTURE_COLOUR = '#666'
export const PLACEHOLDER_FIXTURE_INTENSITY = 0.2

interface FixtureAppearanceProps {
  patch: FixturePatch
  fixture: Fixture | undefined
  fixtureType: FixtureTypeInfo | undefined
  children: (appearance: FixtureAppearance) => ReactNode
}

/**
 * Resolve a fixture's colour source and hand the resulting [FixtureAppearance] to `children`.
 *
 * A render prop rather than a hook, and that is forced rather than chosen. Each colour source needs
 * a *different* set of value hooks — `useColourValue` wants a `ColourAttributeDescriptor`,
 * `useGroupColourValues` subscribes to a variable-length channel list, and a gel fixture needs
 * neither — so they cannot be collapsed behind one hook without breaking hook order. Splitting them
 * across leaf components gives each a fixed hook set, which is the trick the old `StageMarker` already used
 * internally and the reason the 2D plot went without live colour for so long.
 */
export function FixtureAppearanceSource({
  patch,
  fixture,
  fixtureType,
  children,
}: FixtureAppearanceProps) {
  // The type's descriptors as this unit holds them: a loadable setting's options overlaid with the
  // patch's fitted media (`lib/fittedMedia.ts`), so a scroller draws the unit's own string. The 3D
  // scene makes the same overlay, per placement.
  const gels = useGelIndex()
  const attributes = useMemo(
    () => fittedAttributes(fixture?.attributes, patch.media, gels),
    [fixture?.attributes, patch.media, gels],
  )
  // The discriminator is pure, so it resolves here rather than through hooks.
  const colourSource = useMemo(
    () => (attributes ? findColourSource(attributes) : undefined),
    [attributes],
  )
  const groupColour = useMemo(() => findGroupColourSource(fixture), [fixture])
  const dimmerProp = useMemo(
    () => findDimmerAttribute(attributes),
    [attributes],
  )
  // `acceptsGel` matters: a gel code on a fixture whose type doesn't take gel is stale data, and
  // colouring by it would contradict both other surfaces.
  const gel =
    !colourSource && fixtureType?.acceptsGel && patch.gelCode ? findGel(gels, patch.gelCode) : null
  // A lantern's lamp (`lib/lamp.ts`): its colour temperature, its amber drift, a gel filtering it.
  // The 3D scene's `LampBeamSync` is the other copy.
  const lanterns = useLanternIndex()
  const lamp = useMemo(
    () =>
      colourSource
        ? null
        : unitLamp(patch, fixtureType?.acceptsLantern === true, resolveFixtureKind(patch.kindOverride, fixtureType?.kind), lanterns),
    [colourSource, patch, fixtureType, lanterns],
  )
  // The unit's colour filters — a second colour wheel, a media frame's gel, a dichroic in a wheel
  // (`colourFilters`). The 3D scene's `filteredHex` is the other copy of this step.
  const filters = useMemo(
    () => colourFilters(attributes, colourSource),
    [attributes, colourSource],
  )
  // The strobe channels (fixture-optics plan D12): a level factor on every leaf's answer — a closed
  // band dark, a strobe flashing under the three-flash rule (`lib/strobeBands.ts`). The 3D scene's
  // `liveStrobeFactor` is the other copy.
  const strobes = useMemo(() => findStrobeAttributes(attributes), [attributes])

  if (!fixture) return <PlaceholderAppearance>{children}</PlaceholderAppearance>
  const emit =
    strobes.length === 0
      ? children
      : (appearance: FixtureAppearance) => (
          <StrobeGate strobes={strobes} appearance={appearance}>
            {children}
          </StrobeGate>
        )

  if (groupColour && groupColour.memberColourChannels.length > 1) {
    return (
      <MultiPixelAppearance groupColourProp={groupColour} dimmerProp={dimmerProp}>
        {emit}
      </MultiPixelAppearance>
    )
  }

  if (colourSource?.type === 'colour') {
    return (
      <ColourAppearance colourProp={colourSource.attribute} dimmerProp={dimmerProp} filters={filters}>
        {emit}
      </ColourAppearance>
    )
  }

  if (colourSource?.type === 'setting') {
    return (
      <SettingColourAppearance settingProp={colourSource.attribute} dimmerProp={dimmerProp} filters={filters}>
        {emit}
      </SettingColourAppearance>
    )
  }

  if (lamp) {
    return (
      <LampAppearance lamp={lamp} gelHex={gel?.color ?? null} dimmerProp={dimmerProp} filters={filters}>
        {emit}
      </LampAppearance>
    )
  }

  if (gel) {
    return (
      <FixedColourAppearance hex={gel.color} dimmerProp={dimmerProp} filters={filters}>
        {emit}
      </FixedColourAppearance>
    )
  }

  return (
    <FixedColourAppearance hex={fixedFixtureColour(fixture)} dimmerProp={dimmerProp} filters={filters}>
      {emit}
    </FixedColourAppearance>
  )
}

type LeafProps = { children: (appearance: FixtureAppearance) => ReactNode }

type StrobeAttribute = SliderAttributeDescriptor | SettingAttributeDescriptor

/**
 * [appearance] with its level — and every pixel's — multiplied by the strobe channels' factor at the
 * band clock's time, which ticks only while a band flashes (`useColourBandTime`). Its own component
 * so its hook set is fixed whatever leaf answered, and so a flashing strobe re-renders only this.
 */
function StrobeGate({
  strobes,
  appearance,
  children,
}: {
  strobes: readonly StrobeAttribute[]
  appearance: FixtureAppearance
  children: (appearance: FixtureAppearance) => ReactNode
}) {
  const levels = useStrobeLevels(strobes)
  const read = useCallback((p: StrobeAttribute) => levels[strobes.indexOf(p)] ?? 0, [levels, strobes])
  const timeS = useColourBandTime(strobeAnimates(strobes, read))
  const factor = strobeFactor(strobes, read, timeS)
  if (factor === 1) return <>{children(appearance)}</>
  return (
    <>
      {children({
        ...appearance,
        intensity: appearance.intensity * factor,
        segments: appearance.segments?.map((s) => ({ ...s, intensity: s.intensity * factor })),
      })}
    </>
  )
}

/**
 * The strobe channels' DMX values, re-rendering when any moves. The snapshot is the values joined
 * into a string, which compares by value, so an unchanged batch is the same snapshot and renders
 * nothing.
 */
function useStrobeLevels(strobes: readonly StrobeAttribute[]): number[] {
  const source = useChannelSource()
  const channels = useMemo(() => strobes.map((p) => p.channel), [strobes])
  const subscribe = useCallback(
    (onChange: () => void) => subscribeToChannels(channels, onChange, source),
    [channels, source],
  )
  const getSnapshot = useCallback(
    () => channels.map((c) => getChannelValue(c, source)).join(','),
    [channels, source],
  )
  const snapshot = useSyncExternalStore(subscribe, getSnapshot, getSnapshot)
  return useMemo(() => snapshot.split(',').map(Number), [snapshot])
}

/**
 * `hex` through each filter's current slot colour, one component per filter so each has a fixed
 * hook set (the render-prop reason above). A filter whose slot holds no colour passes it unchanged.
 */
function Filtered({
  hex,
  split,
  filters,
  children,
}: {
  hex: string
  /** A source wheel's split, its halves filtered beside [hex] so each reaches the leaf as the beam shows it. */
  split?: SettingSplit | null
  filters: readonly SettingAttributeDescriptor[]
  children: (hex: string, split: SettingSplit | null) => ReactNode
}) {
  if (filters.length === 0) return <>{children(hex, split ?? null)}</>
  return (
    <FilterStep hex={hex} split={split ?? null} filter={filters[0]} rest={filters.slice(1)}>
      {children}
    </FilterStep>
  )
}

function FilterStep({
  hex,
  split,
  filter,
  rest,
  children,
}: {
  hex: string
  split: SettingSplit | null
  filter: SettingAttributeDescriptor
  rest: readonly SettingAttributeDescriptor[]
  children: (hex: string, split: SettingSplit | null) => ReactNode
}) {
  // The filter's slot colour, or — on a band with no single colour (the Robe's second wheel
  // scrolling) — its wheel's own colours in turn (`lib/colourBands.ts`); the 3D `filteredHex` twin.
  const colour = useSettingBandColour(filter)
  const filteredSplit =
    split == null ? null : { a: filterColour(split.a, [colour]), b: filterColour(split.b, [colour]), share: split.share }
  return (
    <Filtered hex={filterColour(hex, [colour])} split={filteredSplit} filters={rest}>
      {children}
    </Filtered>
  )
}

/**
 * A colour setting's current band colour, ticking while the band animates (`useColourBandTime`):
 * its preview, its wheel's palette at the time for a scroll or random band, or undefined where the
 * band says nothing. The 3D dispatch reads `settingColourAt` at the scene clock's time instead.
 */
function useSettingBandColour(setting: SettingAttributeDescriptor): string | undefined {
  const { level, option } = useSettingValue(setting)
  const timeS = useColourBandTime(isAnimatedBand(option))
  return settingColourAt(setting.options, level, timeS)
}

const NO_FILTERS: readonly SettingAttributeDescriptor[] = []

function ColourAppearance({
  colourProp,
  dimmerProp,
  filters = NO_FILTERS,
  children,
}: LeafProps & {
  colourProp: ColourAttributeDescriptor
  dimmerProp?: SliderAttributeDescriptor
  filters?: readonly SettingAttributeDescriptor[]
}) {
  const colour = useColourValue(colourProp)
  // Effective intensity = dimmer × colour, so a colour-only fixture at RGB 0 reads as dark
  // instead of beaming at full. The hue is normalised to full brightness so a dimmerless
  // fixture at r:20 reads as dim orange rather than near-black.
  const intensity =
    useNormalizedIntensity(dimmerProp) *
    colourFactor(colour.r, colour.g, colour.b, colour.w, colour.a, colour.uv)
  const color = computeNormalizedHueCss(
    colour.r,
    colour.g,
    colour.b,
    colour.w,
    colour.a,
    colour.uv,
  )
  return <Filtered hex={color} filters={filters}>{(hex) => children({ color: hex, intensity })}</Filtered>
}

function SettingColourAppearance({
  settingProp,
  dimmerProp,
  filters = NO_FILTERS,
  children,
}: LeafProps & {
  settingProp: SettingAttributeDescriptor
  dimmerProp?: SliderAttributeDescriptor
  filters?: readonly SettingAttributeDescriptor[]
}) {
  // The band's colour — a preview, or a scroll or random band's wheel colours in turn — else open
  // white, never black for want of data; a blackout band is dark (`lib/colourBands.ts`). A dimmer at
  // 0 still wins through the dimmer factor. The 3D `SettingColourBeamSync` is the other copy.
  const colour = useSettingBandColour(settingProp)
  const { level } = useSettingValue(settingProp)
  const source = settingSplitAt(settingProp.options, level)
  const intensity = useNormalizedIntensity(dimmerProp) * sourceBandLevel(colour)
  return (
    <Filtered hex={sourceBandColour(colour)} split={isTwoColourSplit(source) ? source : null} filters={filters}>
      {(hex, split) => children({ color: hex, intensity, ...(split != null ? { split } : {}) })}
    </Filtered>
  )
}

function FixedColourAppearance({
  hex,
  dimmerProp,
  filters = NO_FILTERS,
  children,
}: LeafProps & { hex: string; dimmerProp?: SliderAttributeDescriptor; filters?: readonly SettingAttributeDescriptor[] }) {
  // No colour channels (gel or dimmer-only), so the colour magnitude is implicitly 1 and the
  // dimmer alone is the level. A gel fixture with no dimmer reads full on by design — there is
  // no brightness signal to gate it on.
  const intensity = useNormalizedIntensity(dimmerProp)
  return <Filtered hex={hex} filters={filters}>{(filtered) => children({ color: filtered, intensity })}</Filtered>
}

/** A lantern's lamp at its level: the drifted colour temperature, through its gel, then its filters. */
function LampAppearance({
  lamp,
  gelHex,
  dimmerProp,
  filters = NO_FILTERS,
  children,
}: LeafProps & {
  lamp: Lamp
  gelHex: string | null
  dimmerProp?: SliderAttributeDescriptor
  filters?: readonly SettingAttributeDescriptor[]
}) {
  const intensity = useNormalizedIntensity(dimmerProp)
  const hex = lampHex(lamp, intensity, gelHex)
  return <Filtered hex={hex} filters={filters}>{(filtered) => children({ color: filtered, intensity })}</Filtered>
}

function PlaceholderAppearance({ children }: LeafProps) {
  // Patch with no matching fixture — grey and barely lit, so it is visibly *not* a live light.
  return (
    <>
      {children({
        color: PLACEHOLDER_FIXTURE_COLOUR,
        intensity: PLACEHOLDER_FIXTURE_INTENSITY,
      })}
    </>
  )
}

function MultiPixelAppearance({
  groupColourProp,
  dimmerProp,
  children,
}: LeafProps & {
  groupColourProp: GroupColourAttributeDescriptor
  dimmerProp?: SliderAttributeDescriptor
}) {
  const group = useGroupColourValues(groupColourProp)
  const dimmerFactor = useNormalizedIntensity(dimmerProp)
  const intensity = group.beamIntensity * dimmerFactor
  const color = computeNormalizedHueCss(group.beamR, group.beamG, group.beamB)
  // Per pixel: full-brightness hue plus its own level, so a dim pixel still reads as its colour.
  const segments: PixelSegment[] = group.members.map((m) => ({
    css: computeNormalizedHueCss(m.r, m.g, m.b, m.w, m.a, m.uv),
    intensity: colourFactor(m.r, m.g, m.b, m.w, m.a, m.uv) * dimmerFactor,
  }))
  return <>{children({ color, intensity, segments })}</>
}
