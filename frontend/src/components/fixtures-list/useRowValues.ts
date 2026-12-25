import { useCallback, useMemo, useRef, useSyncExternalStore } from 'react'
import {
  channelKey,
  getChannelValue,
  resolveSettingOption,
  subscribeToChannels,
} from '../../hooks/useAttributeValues'
import { computeCombinedCss } from '../../lib/colourMath'
import { resolutionChannels, resolutionAttributeNames, resolveCell } from './columns'
import { resolveTargetCells, rowWriteTargets } from './rowModel'
import type { CellResolution, ColumnKey } from './columns'
import type { Row } from './rowModel'
import type { ChannelRef, SettingOption } from '../../store/fixtures'
import { whiteMixColour } from '../../lib/whiteMix'
import type { ControlAttributeDescriptor } from '../../lib/controlAttributes'

/**
 * Aggregated live value for one cell. For a fixture row there's exactly one
 * backing resolution and `isUniform` is always true; for a group row the value
 * aggregates every member that has the property.
 *
 * This is also what the group cards and the stage views display —
 * `useGroupAttributeValues.ts` projects its group descriptors into
 * [CellResolution]s and reads through [aggregateCellValue]. There used to be a
 * second implementation there, and the two had already diverged over extended
 * emitters (see [aggregateCellValue]).
 */
export type CellValue =
  | { kind: 'slider'; min: number; max: number; isUniform: boolean }
  | {
      kind: 'colour'
      isUniform: boolean
      r: number
      g: number
      b: number
      w?: number
      a?: number
      uv?: number
      combinedCss: string
    }
  | {
      kind: 'position'
      isUniform: boolean
      pan: number
      tilt: number
      panNormalized: number
      tiltNormalized: number
    }
  | {
      kind: 'setting'
      isUniform: boolean
      level: number
      option?: SettingOption
    }
  | {
      kind: 'controls'
      isUniform: boolean
      /** The controls every head in the cell has, in the first head's descriptor order. */
      controls: ControlValue[]
    }

/**
 * One control of a Controls cell. [level] is absent where no head holds it: in a scope, nobody set
 * it there; on the wire, which always has a value, every head sits at 0 and, for a setting, 0
 * selects no option.
 */
export interface ControlValue {
  attribute: ControlAttributeDescriptor
  level?: { min: number; max: number; isUniform: boolean; option?: SettingOption }
}

/**
 * One programmer/provenance lookup key behind a cell. Not parallel to `resolutions` — a
 * position cell built from separate pan/tilt sliders is a single resolution backed by two
 * independent properties.
 */
export interface CellAttributeKey {
  targetKey: string
  attribute: string
}

export interface RowCell {
  col: ColumnKey
  /** Non-null resolutions: one for a plain fixture or element row, one per
   *  element for a multi-head fixture row whose parent lacks the property,
   *  one per member-with-the-property for a group row. */
  resolutions: NonNullable<CellResolution>[]
  /**
   * **Index-parallel to [resolutions]**: the target each one resolved against.
   *
   * Not derivable from [keys], which is flat and deliberately so — one resolution can
   * contribute two keys (a position paired from pan/tilt sliders), so for a twelve-member group
   * row the two arrays have neither the same length nor any index correspondence. Ownership
   * never noticed, because it collapses every key to a single verdict; a value built from
   * programmer entries or Look rows *does* care, because it needs one value per resolution to
   * compute uniformity and the colour average.
   */
  targetKeys: string[]
  /** Every (target, property) the cell covers — the programmer's key space. */
  keys: CellAttributeKey[]
}

export type RowValues = Partial<Record<ColumnKey, CellValue>>

/**
 * Resolve a row's cells for the visible columns, through the same
 * rowWriteTargets + resolveTargetCells pair the write path uses — what a cell
 * displays is by construction what an edit on it writes (parent-first
 * precedence, element fallback, group members expanded). A column no target
 * supports resolves to no cell (renders empty).
 */
export function buildRowCells(row: Row, visibleColumns: readonly ColumnKey[]): RowCell[] {
  const targets = rowWriteTargets(row)
  const cells: RowCell[] = []
  for (const col of visibleColumns) {
    const resolutions: NonNullable<CellResolution>[] = []
    const targetKeys: string[] = []
    const keys: CellAttributeKey[] = []
    for (const target of targets) {
      for (const { target: resolved, resolution } of resolveTargetCells(target, col)) {
        resolutions.push(resolution)
        // `resolved` is the element for a multi-head fallback, the target itself otherwise —
        // exactly the key the backend stores the programmer entry under.
        targetKeys.push(resolved.key)
        for (const attribute of resolutionAttributeNames(resolution)) {
          keys.push({ targetKey: resolved.key, attribute })
        }
      }
    }
    if (resolutions.length > 0) cells.push({ col, resolutions, targetKeys, keys })
  }
  return cells
}

/**
 * The cells a row draws in the cue editor's Values grid: [buildRowCells]'s, less a group row's
 * columns that its members take only on their cells. A group row there edits the group's **own**
 * row, written against a member's own properties (`writeGroupRow`), so a column reached only
 * through the members' elements would draw a cell whose commit lands nowhere. Its Controls cell, which
 * lists every member's controls, drops the elements' for the same reason.
 */
export function buildCueRowCells(row: Row, visibleColumns: readonly ColumnKey[]): RowCell[] {
  const cells = buildRowCells(row, visibleColumns)
  if (row.kind !== 'group') return cells
  const memberKeys = new Set(row.members.map((member) => member.key))
  return cells
    .filter((cell) => row.members.some((member) => resolveCell(member.attributes, cell.col) != null))
    .map((cell) => {
      if (cell.col !== 'controls' || cell.targetKeys.every((key) => memberKeys.has(key))) return cell
      return {
        col: cell.col,
        resolutions: cell.resolutions.filter((_, i) => memberKeys.has(cell.targetKeys[i])),
        targetKeys: cell.targetKeys.filter((key) => memberKeys.has(key)),
        keys: cell.keys.filter((key) => memberKeys.has(key.targetKey)),
      }
    })
}

/**
 * Which members of a group take each control in its Controls cell, by property name, for the
 * controls that not every member takes. Undefined where they all share the same controls.
 *
 * [asGroupRow] is the cue editor's group row, which the desk plays on every member whose own
 * attributes have the name, even one where another column shows it (a hazer's `fanSpeed`, in Speed).
 */
export function controlTakers(row: Row, cell: RowCell, asGroupRow = false): ReadonlyMap<string, readonly string[]> | undefined {
  if (row.kind !== 'group' || cell.col !== 'controls') return undefined
  const takes = row.members.map((member) => {
    if (asGroupRow) return { member: member.name, names: new Set((member.attributes ?? []).map((a) => a.name)) }
    const heads = new Set([member.key, ...(member.elements ?? []).map((element) => element.key)])
    const names = new Set<string>()
    cell.resolutions.forEach((resolution, i) => {
      if (heads.has(cell.targetKeys[i])) for (const name of resolutionAttributeNames(resolution)) names.add(name)
    })
    return { member: member.name, names }
  })
  const out = new Map<string, readonly string[]>()
  for (const { name } of controlsAcross(cell.resolutions)) {
    const takers = takes.filter(({ names }) => names.has(name))
    if (takers.length < takes.length) out.set(name, takers.map(({ member }) => member))
  }
  return out.size > 0 ? out : undefined
}

/**
 * Aggregate one cell's resolutions against the live channel store. When a
 * group's members back the column with different descriptor kinds (say a
 * colour property on some, a colour wheel on others), only members matching
 * the *first* member's kind participate — a single cell can't meaningfully
 * blend RGB values with wheel positions.
 *
 * [readChannel] exists so the *same* aggregation — min/max, component averaging, uniformity,
 * the combined CSS swatch, the normalised pad axes, the resolved wheel option — serves values
 * that never came off the wire at all. `scopedCellValue.ts` feeds it a lookup built from
 * programmer entries or a Look's stored rows; nothing about the maths differs, and duplicating
 * it for each scope is how the four kinds drift apart. It also lets the group cards and stage
 * views pass their `ChannelSource` selection in (`useGroupAttributeValues.ts`).
 *
 * **The extended-emitter averaging rule, stated once because it is the thing the two former
 * implementations disagreed about**: each of white/amber/UV is averaged over the members that
 * actually *have* that emitter, not over every member. A head with no white channel has no
 * opinion about white — it is not a vote for white=0. So two RGBW heads at W=255 beside two
 * RGB heads read W=255, and the swatch shows the white the rig is actually throwing; dividing
 * by four would report a half-white nothing is emitting, and would make the same group's
 * reading depend on how many colour-only heads happened to be patched next to it. R/G/B are
 * present on every colour member by construction, so the two rules coincide there.
 */
export function aggregateCellValue(
  resolutions: readonly NonNullable<CellResolution>[],
  readChannel: (ref: ChannelRef) => number = getChannelValue,
  /**
   * Whether a channel holds a value at all — a scope's question, which only a Controls cell asks,
   * to tell which of its controls are set. Absent, the read is the wire's, where a slider control is
   * set when it is off 0 and a setting control when its level selects an option.
   */
  holds?: (ref: ChannelRef) => boolean,
): CellValue | undefined {
  const first = resolutions[0]
  if (!first) return undefined

  switch (first.kind) {
    case 'slider': {
      const values = resolutions
        .filter((r) => r.kind === 'slider')
        .map((r) => readChannel(r.attribute.channel))
      const min = Math.min(...values)
      const max = Math.max(...values)
      return { kind: 'slider', min, max, isUniform: min === max }
    }
    case 'colour': {
      const members = resolutions
        .filter((r) => r.kind === 'colour')
        .map((r) => ({
          r: readChannel(r.attribute.redChannel),
          g: readChannel(r.attribute.greenChannel),
          b: readChannel(r.attribute.blueChannel),
          w: r.attribute.whiteChannel ? readChannel(r.attribute.whiteChannel) : undefined,
          a: r.attribute.amberChannel ? readChannel(r.attribute.amberChannel) : undefined,
          uv: r.attribute.uvChannel ? readChannel(r.attribute.uvChannel) : undefined,
        }))
      const head = members[0]
      const isUniform = members.every(
        (m) =>
          m.r === head.r &&
          m.g === head.g &&
          m.b === head.b &&
          m.w === head.w &&
          m.a === head.a &&
          m.uv === head.uv,
      )
      const avg = (pick: (m: (typeof members)[number]) => number | undefined) => {
        const defined = members.map(pick).filter((v): v is number => v !== undefined)
        if (defined.length === 0) return undefined
        return Math.round(defined.reduce((sum, v) => sum + v, 0) / defined.length)
      }
      const r = avg((m) => m.r) ?? 0
      const g = avg((m) => m.g) ?? 0
      const b = avg((m) => m.b) ?? 0
      const w = avg((m) => m.w)
      const a = avg((m) => m.a)
      const uv = avg((m) => m.uv)
      return {
        kind: 'colour',
        isUniform,
        r,
        g,
        b,
        w,
        a,
        uv,
        combinedCss: computeCombinedCss(r, g, b, w, a, uv),
      }
    }
    // The colour the two whites make, so a white-mix head reads as any colour head does.
    case 'white-mix': {
      const members = resolutions
        .filter((r) => r.kind === 'white-mix')
        .map((r) =>
          whiteMixColour(r.attribute, readChannel(r.attribute.warmChannel), readChannel(r.attribute.coldChannel)),
        )
      const isUniform = members.every((m) => m[0] === members[0][0] && m[1] === members[0][1] && m[2] === members[0][2])
      const avg = (i: number) => Math.round(members.reduce((sum, m) => sum + m[i], 0) / members.length)
      const r = avg(0)
      const g = avg(1)
      const b = avg(2)
      return { kind: 'colour', isUniform, r, g, b, combinedCss: computeCombinedCss(r, g, b, undefined, undefined, undefined) }
    }
    case 'position': {
      const members = resolutions
        .filter((r) => r.kind === 'position')
        .map((r) => ({ pan: readChannel(r.pan), tilt: readChannel(r.tilt) }))
      const pan = Math.round(members.reduce((sum, m) => sum + m.pan, 0) / members.length)
      const tilt = Math.round(members.reduce((sum, m) => sum + m.tilt, 0) / members.length)
      const isUniform = members.every((m) => m.pan === members[0].pan && m.tilt === members[0].tilt)
      const panRange = first.panMax - first.panMin
      const tiltRange = first.tiltMax - first.tiltMin
      return {
        kind: 'position',
        isUniform,
        pan,
        tilt,
        panNormalized: panRange > 0 ? (pan - first.panMin) / panRange : 0.5,
        tiltNormalized: tiltRange > 0 ? (tilt - first.tiltMin) / tiltRange : 0.5,
      }
    }
    case 'setting':
    case 'colour-setting': {
      const levels = resolutions
        .filter((r) => r.kind === 'setting' || r.kind === 'colour-setting')
        .map((r) => readChannel(r.attribute.channel))
      const isUniform = levels.every((level) => level === levels[0])
      return {
        kind: 'setting',
        isUniform,
        level: levels[0],
        option: isUniform ? resolveSettingOption(first.attribute.options, levels[0]) : undefined,
      }
    }
    case 'controls': {
      const heads = resolutions.filter((r) => r.kind === 'controls')
      const controls = controlsAcross(heads).map((attribute): ControlValue => {
        // A head without the control has no opinion on it, as with an emitter.
        const channels = heads.flatMap((head) => head.attributes.filter((a) => a.name === attribute.name).map((a) => a.channel))
        const levels = (holds ? channels.filter((ref) => holds(ref)) : channels).map((ref) => readChannel(ref))
        if (levels.length === 0 || (!holds && levels.every((level) => level === 0) && !namesOption(attribute, 0))) {
          return { attribute }
        }
        const min = Math.min(...levels)
        const max = Math.max(...levels)
        const isUniform = min === max && levels.length === channels.length
        const option = attribute.type === 'setting' && isUniform ? resolveSettingOption(attribute.options, min) : undefined
        return { attribute, level: { min, max, isUniform, option } }
      })
      return { kind: 'controls', isUniform: controls.every((c) => c.level == null || c.level.isUniform), controls }
    }
  }
}

/** Whether [level] selects one of a setting control's options; a slider's level never does. */
function namesOption(attribute: ControlAttributeDescriptor, level: number): boolean {
  return attribute.type === 'setting' && attribute.options.some((option) => option.level <= level)
}

/** Every control [heads] have between them, once each by property name, in head order: what a Controls cell lists. */
export function controlsAcross(heads: readonly NonNullable<CellResolution>[]): ControlAttributeDescriptor[] {
  const byName = new Map<string, ControlAttributeDescriptor>()
  for (const head of heads) {
    if (head.kind !== 'controls') continue
    for (const attribute of head.attributes) if (!byName.has(attribute.name)) byName.set(attribute.name, attribute)
  }
  return [...byName.values()]
}

/**
 * The controls every one of [heads] has, by property name, in the first head's order: where a typed
 * character may land.
 */
export function sharedControls(
  heads: readonly Extract<NonNullable<CellResolution>, { kind: 'controls' }>[],
): ControlAttributeDescriptor[] {
  const [first, ...rest] = heads
  if (!first) return []
  return first.attributes.filter((attribute) => rest.every((head) => head.attributes.some((a) => a.name === attribute.name)))
}

function signaturesEqual(a: readonly number[], b: readonly number[]): boolean {
  if (a.length !== b.length) return false
  for (let i = 0; i < a.length; i++) {
    if (a[i] !== b[i]) return false
  }
  return true
}

/**
 * Live values for one row: a single subscription set covering every channel
 * the row's visible cells reference, snapshotted as `ColumnKey → CellValue`.
 * The snapshot keeps its object identity while none of the row's channels
 * change, so unrelated channel traffic never re-renders the row. This is the
 * per-row alternative to per-cell value hooks, which at table scale would open
 * thousands of subscriptions.
 */
export function useRowValues(cells: readonly RowCell[]): RowValues {
  // `cells` gets a fresh identity whenever the row list is rebuilt (buildRows
  // mints new Row objects), but the underlying channel set rarely changes.
  // Key the subscription on the channel-key string so a filter keystroke or
  // lit-set change doesn't tear down and re-register every channel
  // subscription for every mounted row.
  const channelsKey = useMemo(
    () =>
      cells
        .flatMap((cell) => cell.resolutions.flatMap(resolutionChannels))
        .map(channelKey)
        .join('|'),
    [cells],
  )

  const channels = useMemo<ChannelRef[]>(
    () =>
      channelsKey === ''
        ? []
        : channelsKey.split('|').map((key) => {
            const [universe, channelNo] = key.split(':')
            return { universe: Number(universe), channelNo: Number(channelNo) }
          }),
    [channelsKey],
  )

  const cachedRef = useRef<{
    cells: readonly RowCell[]
    signature: number[]
    values: RowValues
  } | null>(null)

  const subscribe = useCallback(
    (callback: () => void) => subscribeToChannels(channels, callback),
    [channels],
  )

  const getSnapshot = useCallback((): RowValues => {
    // Every cell value is a pure function of these channel reads AND the
    // resolutions that produced them, so the cache is valid only while both
    // are unchanged — a descriptor change with identical channel values (a
    // repatch while idle) must not serve values computed from old options.
    // Wrapped rather than passed point-free: `getChannelValue` takes an optional channel
    // source second, and `map` would hand it the array index.
    const signature = channels.map((ch) => getChannelValue(ch))
    const cached = cachedRef.current
    if (cached && cached.cells === cells && signaturesEqual(cached.signature, signature)) {
      return cached.values
    }
    const values: RowValues = {}
    for (const cell of cells) {
      const value = aggregateCellValue(cell.resolutions)
      if (value) values[cell.col] = value
    }
    cachedRef.current = { cells, signature, values }
    return values
  }, [cells, channels])

  return useSyncExternalStore(subscribe, getSnapshot, getSnapshot)
}
