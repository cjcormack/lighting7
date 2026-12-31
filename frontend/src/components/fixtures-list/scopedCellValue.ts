import { channelKey } from '../../hooks/useAttributeValues'
import { aggregateCellValue } from './useRowValues'
import type { CellResolution, ColumnKey } from './columns'
import type { ChannelRef } from '../../store/fixtures'
import type { PaletteReference } from '../../api/paletteReference'
import { whiteLevelsFor } from '../../lib/whiteMix'
import { isReleasableOwner, recordedEntry, type ProgrammerEntry, type ProgrammerKeyState } from '../../api/programmerWsApi'
import type { CellValue } from './useRowValues'
import type { CellReference, StagedValue } from './useRowOwnership'

/**
 * Building cell values for a scope the wire cannot answer for.
 *
 * The programmer grid reads four scopes — All, Yours, Output, one layer — and only Output is a
 * channel read. The others are keyed by `(targetKey, attribute)`: All asks "what does the programmer
 * hold here?", Yours "did the *operator* set this?", a layer "does this Look hold a row for it?". Each
 * answers with a canonical assignment string, which `parseProgrammerValue` turns into a [StagedValue].
 *
 * Everything here is pure and has no store dependency, which is deliberate — this is where the
 * scope logic is actually testable, so the hooks above it stay thin subscription wrappers.
 *
 * **Why not a `ChannelSource`.** There is a perfectly good channel-source abstraction next door
 * (`api/channelSource.ts`) and it is the wrong tool three times over:
 *
 * - it cannot express *unset*. Everything a derived source does not hold reads 0, and `holds()`
 *   lives on `DerivedChannelSource` rather than on `ChannelSource`, so it never reaches
 *   `getChannelValue`. "Held at 0" versus "nobody set this" is the entire point of All and Yours —
 *   a zero there would answer "what will Record take?" with a confident lie;
 * - a Look row can name a **group**, which has no universe or channel at all;
 * - `createProgrammerChannelSource` fans a property entry out into channels, so re-aggregating
 *   six channel presences back into one cell verdict re-derives what the entry stated atomically.
 *
 * What it does instead is feed [aggregateCellValue] a lookup built from those entries, so the
 * min/max, the component averaging, the uniformity test, the combined CSS swatch, the normalised
 * pad axes and the wheel-option resolution are all the *same code* the live path runs.
 */

/** How a cell renders and behaves in the current scope. */
export interface CellState {
  /**
   * Absent means **nobody set this in this scope** — render an em-dash, never a zero. Output
   * always has a value (the wire always has an opinion); the other scopes frequently do not, and
   * that absence is the information.
   */
  value?: CellValue
  /** False for Output (a read of the cook), and for inert or untargeted cells in Layer scope. */
  editable: boolean
  /**
   * Why a cell is not editable, when it isn't:
   * - `inert` — the column's family is outside the layer's `attributeMask`;
   * - `untargeted` — the row's fixture is outside the layer's `targets`.
   */
  tone?: 'inert' | 'untargeted'
  /**
   * *All*, *Yours* and the cue editor's Values grid: where the value came from — the operator's or
   * the cue's own, the layer that won it, or several across the row.
   */
  source?: CellStateSource
  /** A focused Look's cell whose stored row is a palette reference (palette-references plan D18). */
  reference?: CellReference
}

/** A layer's value on one head and property, under an own one: *Back to the Look* gives it. */
export interface CoveredLayer {
  layerId: number | null
  name: string | null
  /** The canonical literal. */
  value: string
}

/** Where one head's value came from, as the programmer's entries and a cue's cook both say it. */
export type HeadValueSource =
  | {
      kind: 'own'
      targetType: 'fixture' | 'group'
      targetKey: string
      covers?: CoveredLayer
      /** The group whose own row lies directly beneath, which the head goes back to before any layer's. */
      overGroup?: string
      reference?: PaletteReference
    }
  | { kind: 'layer'; layerId: number | null; name: string | null }

/** One head's value: the canonical literal and what said it. */
export interface HeadValue {
  value: string
  source: HeadValueSource
}

/** What a cell's own values cover: the layer's name, null where they cover several, and its value there. */
export interface CellCovers {
  name: string | null
  value?: CellValue
  /** How many of the heads with an own value it is, where not all of them. */
  heads?: { count: number; of: number }
}

/**
 * See [CellState.source]. `covers` is the layer's value under the cell's own ones, where a layer sets
 * any of them, `group` the group whose own row it is and `overGroup` one whose own row lies beneath (null:
 * several); a `reference` is own values some or all of whose heads are palette references. A `mixed` cell
 * carries the reference its own values hold, and `layersOnly` where it has no own value.
 */
export type CellStateSource =
  | { kind: 'own'; covers?: CellCovers; group?: string; overGroup?: string | null }
  | { kind: 'layer'; name: string | null }
  | { kind: 'mixed'; covers?: CellCovers; reference?: CellReference; layersOnly?: true }
  | { kind: 'reference'; reference: CellReference; covers?: CellCovers; group?: string }

export type RowCellStates = Partial<Record<ColumnKey, CellState>>

/**
 * One resolution's worth of scoped value.
 *
 * [complete] is false when the value had to be assembled from more than one property and only
 * some of them were set — a position paired from separate pan and tilt sliders where the Look
 * holds a row for `pan` alone. The axis that is missing reads 0, and the cell is reported
 * non-uniform, so the crosshair is drawn but never claims to be a single trustworthy value.
 */
export type StagedPart =
  | { staged: StagedValue; complete: boolean }
  /** A Controls cell's: the controls the scope holds, by property name, each as a byte. */
  | { controls: ReadonlyMap<string, number>; complete: true }

/**
 * This key's entry where the **operator** set it, rather than a Look layer or the check; under a check,
 * the operator's value it holds the head over.
 *
 * `owner` is the winning slot's owner, and `layers` and `check` are the ones the layer stack and the
 * check write under, so this is what tells *Yours* from a Look's in the programmer's grid.
 *
 * Provenance (`source === 'PROGRAMMER' && layerId == null`) says the same thing most of the time
 * and **must not** be the primary test, for two reasons that both bite in normal use: while
 * blind, provenance reports whatever is *underneath* the programmer (the same trap
 * `useRowOwnership.sourceFor` documents), and a parked property reports `PARKED` while still
 * holding the operator's entry that Record would take.
 */
export function localEntry(state: ProgrammerKeyState | undefined): ProgrammerEntry | undefined {
  const entry = recordedEntry(state?.entry)
  return entry != null && isReleasableOwner(entry.owner) ? entry : undefined
}

/**
 * Assemble one resolution's [StagedPart] from a `(targetKey, attribute)` lookup.
 *
 * This is where the position-pairing knowledge lives, so callers can walk resolutions without
 * knowing that a fixture with separate pan and tilt sliders has two properties behind one cell.
 * A staged value whose kind doesn't match the resolution's is treated as **unset** rather than
 * coerced — the same "a mismatch falls through" contract `applyStagedValue` keeps.
 */
export function stagedPartFor(
  res: NonNullable<CellResolution>,
  targetKey: string,
  lookup: (targetKey: string, attribute: string) => StagedValue | undefined,
): StagedPart | undefined {
  switch (res.kind) {
    case 'slider':
    case 'setting':
    case 'colour-setting': {
      const staged = lookup(targetKey, res.attribute.name)
      return staged?.kind === 'level' ? { staged, complete: true } : undefined
    }
    case 'colour':
    case 'white-mix': {
      const staged = lookup(targetKey, res.attribute.name)
      return staged?.kind === 'colour' ? { staged, complete: true } : undefined
    }
    case 'position': {
      if (res.attribute) {
        const staged = lookup(targetKey, res.attribute.name)
        return staged?.kind === 'position' ? { staged, complete: true } : undefined
      }
      const pan = res.panAttribute ? lookup(targetKey, res.panAttribute.name) : undefined
      const tilt = res.tiltAttribute ? lookup(targetKey, res.tiltAttribute.name) : undefined
      const panLevel = pan?.kind === 'level' ? pan.value : undefined
      const tiltLevel = tilt?.kind === 'level' ? tilt.value : undefined
      if (panLevel === undefined && tiltLevel === undefined) return undefined
      return {
        staged: { kind: 'position', pan: panLevel ?? 0, tilt: tiltLevel ?? 0 },
        complete: panLevel !== undefined && tiltLevel !== undefined,
      }
    }
    case 'controls': {
      const controls = new Map<string, number>()
      for (const attribute of res.attributes) {
        const staged = lookup(targetKey, attribute.name)
        if (staged?.kind === 'level') controls.set(attribute.name, staged.value)
      }
      return controls.size > 0 ? { controls, complete: true } : undefined
    }
  }
}

/**
 * Write a staged value onto the channels its resolution occupies, so the aggregation below can
 * read it exactly as it reads the wire.
 *
 * Channels are the intermediate representation only because [aggregateCellValue] already speaks
 * it; nothing here goes near DMX.
 */
function stageOntoChannels(
  res: NonNullable<CellResolution>,
  part: StagedPart,
  into: Map<string, number>,
): void {
  const put = (ref: ChannelRef | undefined, value: number) => {
    if (ref) into.set(channelKey(ref), value)
  }
  if ('controls' in part) {
    if (res.kind !== 'controls') return
    for (const attribute of res.attributes) {
      const level = part.controls.get(attribute.name)
      if (level !== undefined) put(attribute.channel, level)
    }
    return
  }
  const { staged } = part
  switch (res.kind) {
    case 'slider':
    case 'setting':
    case 'colour-setting':
      if (staged.kind === 'level') put(res.attribute.channel, staged.value)
      return
    case 'colour':
      if (staged.kind !== 'colour') return
      put(res.attribute.redChannel, staged.r)
      put(res.attribute.greenChannel, staged.g)
      put(res.attribute.blueChannel, staged.b)
      put(res.attribute.whiteChannel, staged.w)
      put(res.attribute.amberChannel, staged.a)
      put(res.attribute.uvChannel, staged.uv)
      return
    case 'white-mix': {
      if (staged.kind !== 'colour') return
      const levels = whiteLevelsFor(res.attribute, [staged.r, staged.g, staged.b])
      put(res.attribute.warmChannel, levels.warm)
      put(res.attribute.coldChannel, levels.cold)
      return
    }
    case 'position':
      if (staged.kind !== 'position') return
      put(res.pan, staged.pan)
      put(res.tilt, staged.tilt)
      return
    case 'controls':
      return
  }
}

/**
 * Aggregate a cell from per-resolution staged parts, index-parallel to [resolutions].
 *
 * Resolutions with no part are **dropped** rather than read as zero: a group row where three of
 * twelve heads carry a value aggregates those three, and is reported non-uniform so the cell
 * cannot pass itself off as one settled value for the group.
 */
export function cellValueFromParts(
  resolutions: readonly NonNullable<CellResolution>[],
  parts: readonly (StagedPart | undefined)[],
): CellValue | undefined {
  const setResolutions: NonNullable<CellResolution>[] = []
  const channels = new Map<string, number>()
  let anyIncomplete = false
  for (let i = 0; i < resolutions.length; i++) {
    const part = parts[i]
    if (!part) continue
    setResolutions.push(resolutions[i])
    stageOntoChannels(resolutions[i], part, channels)
    if (!part.complete) anyIncomplete = true
  }
  if (setResolutions.length === 0) return undefined

  // A Controls cell lists every head's controls, set here or not, so it aggregates over every head and
  // asks the scope which ones hold a value. Each control judges its own heads, so one that some heads
  // lack still reads as settled.
  const isControls = resolutions[0].kind === 'controls'
  const value = aggregateCellValue(
    isControls ? resolutions : setResolutions,
    (ref) => channels.get(channelKey(ref)) ?? 0,
    (ref) => channels.has(channelKey(ref)),
  )
  if (!value) return undefined
  if (value.kind === 'controls' && value.controls.every((control) => control.level == null)) return undefined
  const partial = !isControls && (anyIncomplete || setResolutions.length !== resolutions.length)
  return partial && value.isUniform ? { ...value, isUniform: false } : value
}
