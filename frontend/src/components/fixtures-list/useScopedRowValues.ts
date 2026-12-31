import { useCallback, useMemo, useRef, useSyncExternalStore } from 'react'
import { lightingApi } from '../../api/lightingApi'
import { familyForCategory, parseAttributeMask } from '../../lib/attributeFamily'
import { columnFamily, resolutionAttributeNames } from './columns'
import { cellValueFromParts, localEntry, stagedPartFor } from './scopedCellValue'
import { parseProgrammerValue } from '../../lib/programmerValue'
import { recordedEntry } from '../../api/programmerWsApi'
import { useProgrammerScope } from '../programmer/ProgrammerScope'
import { lookRowKey, useLookRowStore } from '../programmer/LookRowStore'
import { useFocusedPaletteLayer } from '../programmer/FocusedPaletteLayer'
import { useProgrammerRowSnapshot } from './useProgrammerRowSnapshot'
import { useEditorContext } from '../programmer/EditorContext'
import { useCueRowStore, type CueRowStoreValue } from '../cues/editor/CueRowStore'
import { useRowValues } from './useRowValues'
import type { AttributeFamily } from '../../lib/attributeFamily'
import type {
  CellCovers,
  CellState,
  CellStateSource,
  CoveredLayer,
  HeadValue,
  HeadValueSource,
  RowCellStates,
  StagedPart,
} from './scopedCellValue'
import { referenceAcross } from './cellReference'
import type { RowCell } from './useRowValues'
import type { LookRowStoreValue } from '../programmer/LookRowStore'
import type { FocusedPaletteLayerValue } from '../programmer/FocusedPaletteLayer'
import type { StagedValue } from './useRowOwnership'

/**
 * One row's cells, read through whatever the programmer's grid is currently pointed at.
 *
 * Every source's hook is called on **every** row unconditionally — those that are off are handed an
 * empty cell list, which the existing "empty cells = off" contract turns into no subscriptions and a
 * frozen empty result. Cheap no-ops per row beat one
 * polymorphic value-source interface: each scope stays independently testable, and there is no
 * per-row `deps` memo to get wrong and churn subscriptions with.
 *
 * `null` scope — the plain `/fixtures` and `/groups` lists — is Output, exactly as before.
 */
export function useScopedRowValues(
  cells: readonly RowCell[],
  /**
   * The row's live wire read, which the caller already holds — it is what the cell editor opens at
   * whatever the scope. Passed in rather than read again here: Output *is* that read, and a second
   * `useRowValues(cells)` would register a duplicate channel subscription per cell on the one scope
   * where the grid is at its widest.
   */
  live: ReturnType<typeof useRowValues>,
  /** The row's group, where the row is a group row — the cue arm draws the group's own row there. */
  group?: string,
): RowCellStates {
  const scope = useProgrammerScope()
  const store = useLookRowStore()
  const focusedPalette = useFocusedPaletteLayer()
  // The cue editor's Values grid (show-cue-editing plan §3.3): the draft over the cook. A fourth
  // source, called on every row like the other three and handed no cells when it is off.
  const editor = useEditorContext()
  const cueStore = useCueRowStore()
  const inCue = editor.kind === 'cue' && cueStore != null
  const cue = useCueRowValues(inCue ? cells : EMPTY_CELLS, inCue ? cueStore : null, group, editor.kind === 'cue' && editor.readOnly === true)

  // **`null` is not `output`.** No scope at all means the plain `/fixtures` and `/groups` lists,
  // which have no scope concept and must behave exactly as they did before this existed: live
  // values, editable cells, no em-dashes. Only an *explicit* Output scope is a read of the cook.
  const kind = scope?.kind
  const allCells = kind === 'all' ? cells : EMPTY_CELLS
  const yoursCells = kind === 'yours' ? cells : EMPTY_CELLS
  const layerCells = kind === 'layer' ? cells : EMPTY_CELLS

  const all = useProgrammerRowSnapshot(allCells, EMPTY_STATES, computeAllRowStates)
  const yours = useProgrammerRowSnapshot(yoursCells, EMPTY_STATES, computeYoursRowStates)
  const layer = useLayerRowValues(layerCells, store)
  const template = usePaletteRowValues(layerCells, focusedPalette, live)

  return useMemo(() => {
    if (inCue) return cue
    if (kind === undefined) return EMPTY_STATES
    if (kind === 'all') return all
    if (kind === 'yours') return yours
    // A focused template layer is a **read**, and neither store answers for it: `LookRowStore`
    // engages only for a LOOK, so before this arm existed the layer scope fell through to no states
    // at all — which the grid renders as live, editable cells writing the operator's own values while the
    // band overhead says "One layer". `LayerRowNotices` had been claiming the opposite since it
    // shipped.
    if (kind === 'layer') return focusedPalette != null ? template : layer
    // Output is a read of the cook: every cell has a value and none of them is editable here.
    // Editing "the output" would have to pick a destination, and the point of the scope switcher
    // is that the operator says which.
    const states: RowCellStates = {}
    for (const cell of cells) {
      const value = live[cell.col]
      if (value) states[cell.col] = { value, editable: false }
    }
    return states
  }, [inCue, cue, kind, cells, live, all, yours, layer, template, focusedPalette])
}

const EMPTY_CELLS: readonly RowCell[] = []
const EMPTY_STATES: RowCellStates = {}
/** Joins a *list* of row keys, which are themselves NUL-joined — so this must be something else. */
const KEY_LIST_SEP = '\u0001'


/**
 * One cell from what each of its heads holds: the value, and where it came from. The programmer's
 * *All* and *Yours* and the cue editor's grid read through this, so a cell says the same in all three.
 */
function sourcedCellState(
  cell: RowCell,
  read: (targetKey: string, attribute: string) => HeadValue | undefined,
  editable: boolean,
): CellState {
  const sources: { head: string; source: HeadValueSource }[] = []
  const covered = new Map<string, CoveredLayer>()
  const ownHeads = new Set<string>()
  const parts = cell.resolutions.map((res, i) =>
    stagedPartFor(res, cell.targetKeys[i], (targetKey, attribute) => {
      const hit = read(targetKey, attribute)
      const staged = hit && parseProgrammerValue(hit.value)
      if (!staged) return undefined
      sources.push({ head: targetKey, source: hit.source })
      if (hit.source.kind === 'own') {
        ownHeads.add(targetKey)
        if (hit.source.covers) covered.set(lookRowKey(targetKey, attribute), hit.source.covers)
      }
      return staged
    }),
  )
  const value = cellValueFromParts(cell.resolutions, parts)
  const state: CellState = { value, editable }
  if (value) state.source = cellSourceOf(sources, cell.targetKeys, coversAcross(cell, covered, ownHeads))
  return state
}

/** The layers' values under a cell's own ones, over just the heads that cover one. */
function coversAcross(
  cell: RowCell,
  covered: ReadonlyMap<string, CoveredLayer>,
  ownHeads: ReadonlySet<string>,
): CellCovers | undefined {
  if (covered.size === 0) return undefined
  const names = new Set([...covered.values()].map((c) => c.name))
  const coveredHeads = new Set<string>()
  const resolutions: RowCell['resolutions'] = []
  const parts: StagedPart[] = []
  cell.resolutions.forEach((res, i) => {
    const part = stagedPartFor(res, cell.targetKeys[i], (targetKey, attribute) => {
      const under = covered.get(lookRowKey(targetKey, attribute))
      if (under) coveredHeads.add(targetKey)
      return under ? (parseProgrammerValue(under.value) ?? undefined) : undefined
    })
    if (!part) return
    resolutions.push(res)
    parts.push(part)
  })
  return {
    name: names.size === 1 ? [...names][0] : null,
    value: resolutions.length > 0 ? cellValueFromParts(resolutions, parts) : undefined,
    ...(coveredHeads.size < ownHeads.size ? { heads: { count: coveredHeads.size, of: ownHeads.size } } : {}),
  }
}

/**
 * What Record would take (*All*), or the operator's own values alone (*Yours*).
 *
 * Keyed by `(target, property)` and not by channel, so the subscription mechanics —
 * per-key subscriptions, a version counter in place of a numeric channel signature, the
 * blind-transition filter — are `useProgrammerRowSnapshot`'s, shared with `useRowOwnership`.
 *
 * The values come from the programmer's own entries rather than from the wire. That is not an
 * optimisation — under blind the programmer is gated out of the merge, so the wire shows what is
 * *underneath* while the entries are still what the operator is editing and what Record will take.
 */
const computeAllRowStates = (cells: readonly RowCell[]) => programmerRowStates(cells, readAll)
const computeYoursRowStates = (cells: readonly RowCell[]) => programmerRowStates(cells, readYours)

function programmerRowStates(
  cells: readonly RowCell[],
  read: (targetKey: string, attribute: string) => HeadValue | undefined,
): RowCellStates {
  const states: RowCellStates = {}
  // Every cell is editable, set or not — an em-dash is where you *start* a value.
  for (const cell of cells) states[cell.col] = sourcedCellState(cell, read, true)
  return states
}

function readYours(targetKey: string, attribute: string): HeadValue | undefined {
  const entry = localEntry(lightingApi.programmer.getKeyState(targetKey, attribute))
  if (!entry) return undefined
  const { value, layer, reference, sourceGroup } = entry
  return {
    value,
    source: {
      kind: 'own',
      targetType: sourceGroup != null ? 'group' : 'fixture',
      targetKey: sourceGroup ?? targetKey,
      covers: layer && { layerId: layer.layerId, name: layer.layerSource.name, value: layer.value },
      reference,
    },
  }
}

function readAll(targetKey: string, attribute: string): HeadValue | undefined {
  const own = readYours(targetKey, attribute)
  if (own) return own
  const entry = recordedEntry(lightingApi.programmer.getKeyState(targetKey, attribute).entry)
  if (entry?.layer) {
    const { layerId, layerSource, value } = entry.layer
    return { value, source: { kind: 'layer', layerId, name: layerSource.name } }
  }
  return entry?.owner === 'layers' ? { value: entry.value, source: { kind: 'layer', layerId: null, name: null } } : undefined
}

/**
 * One layer's Look, read as its stored rows with any pending edit overlaid.
 *
 * Subscribed per key to the draft rather than re-derived from a version counter: a cell drag
 * commits at ~30 Hz, and waking every visible row on each tick is the cost `useRowOwnership`
 * splits its own subscriptions to avoid. Committed rows arrive as a plain context value instead,
 * because they only change when someone saves — and then every row genuinely should re-render.
 */
function useLayerRowValues(
  cells: readonly RowCell[],
  store: LookRowStoreValue | null,
): RowCellStates {
  const draft = store?.draft
  // Signature first, array derived from it — the same shape `useRowValues` uses for its channel
  // list, and for the same reason: `buildRows` mints fresh Row objects on every filter keystroke,
  // so keying the subscription on the *identity* of a per-render array would re-register every
  // listener for every mounted row and make typing in the filter box quadratic. Going through the
  // string makes `draftKeys` genuinely stable, so it can be an honest dependency below.
  const draftKeysSignature = useMemo(
    () =>
      cells
        .flatMap((cell) =>
          cell.resolutions.flatMap((res, i) =>
            resolutionAttributeNames(res).map((name) => lookRowKey(cell.targetKeys[i], name)),
          ),
        )
        .join(KEY_LIST_SEP),
    [cells],
  )
  const draftKeys = useMemo(
    () => (draftKeysSignature === '' ? [] : draftKeysSignature.split(KEY_LIST_SEP)),
    [draftKeysSignature],
  )

  const versionRef = useRef(0)
  const subscribe = useCallback(
    (callback: () => void) => {
      if (!draft || draftKeys.length === 0) return () => {}
      // The counter moves on *notification*, not on read: `useSyncExternalStore` compares
      // snapshots, and a draft value is not a number it can compare. Same `bump` shape as
      // `useRowOwnership`.
      return draft.subscribe(draftKeys, () => {
        versionRef.current += 1
        callback()
      })
    },
    [draft, draftKeys],
  )
  const getVersion = useCallback(() => versionRef.current, [])
  const draftVersion = useSyncExternalStore(subscribe, getVersion, getVersion)

  return useMemo(() => {
    // A dependency, not a read: the counter is what re-derives the cells after a draft write.
    void draftVersion
    if (cells.length === 0 || !store) return EMPTY_STATES
    const mask = parseAttributeMask(store.attributeMask)
    const lookup = (targetKey: string, attribute: string): StagedValue | undefined => {
      const pending = store.draft.get(targetKey, attribute)
      if (pending !== undefined) return parseProgrammerValue(pending) ?? undefined
      return store.serverRows.get(lookRowKey(targetKey, attribute))
    }

    const states: RowCellStates = {}
    for (const cell of cells) {
      const tone = cellTone(cell, mask, null)
      const parts: (StagedPart | undefined)[] = cell.resolutions.map((res, i) =>
        stagedPartFor(res, cell.targetKeys[i], lookup),
      )
      const state: CellState = {
        value: cellValueFromParts(cell.resolutions, parts),
        // A masked-out column is inert. A Look's layer names no targets, so no row is outside it.
        editable: tone === undefined,
      }
      if (tone) state.tone = tone
      // A committed reference row no pending edit has replaced is drawn as one (D18).
      const references = store.serverReferences
      if (state.value && references != null && references.size > 0) {
        const perHead = cell.keys.map(({ targetKey, attribute }) => ({
          head: targetKey,
          reference:
            store.draft.get(targetKey, attribute) === undefined
              ? references.get(lookRowKey(targetKey, attribute))
              : undefined,
        }))
        const reference = referenceAcross(perHead, cell.targetKeys)
        if (reference) state.reference = reference
      }
      states[cell.col] = state
    }
    return states
  }, [cells, store, draftVersion])
}

/**
 * A focused **template** layer's cells: a read, never an edit.
 *
 * Two shapes under one rule, because a template's two kinds hide different things (fx-templates D1):
 *
 * - a **value** template resolves one intent per head at cook, so there is nothing per-fixture to
 *   show and every cell is unset. Projecting its generic row onto each targeted row would convert it
 *   to a per-fixture template on the first edit — a change to what the template *is*, made by
 *   someone adjusting a value. `LayerRowNotices` says so and links to the editor.
 * - an **effect** template drives every head the layer names with one rule, and what is worth
 *   watching is what it is producing *now*. So the cells it drives carry the live value, which
 *   `layerCellClass` then rings, and `FixturesTable` marks with the wave and the division.
 *
 * Neither is editable. The edit goes through the template, and until this arm existed a template
 * layer's cells silently took one and wrote it as the operator's own.
 *
 * Pure — no subscription of its own. `live` is the row's existing channel read, already the reason
 * this row re-renders.
 */
function usePaletteRowValues(
  cells: readonly RowCell[],
  focused: FocusedPaletteLayerValue | null,
  live: ReturnType<typeof useRowValues>,
): RowCellStates {
  return useMemo(() => {
    if (cells.length === 0 || focused == null) return EMPTY_STATES
    const states: RowCellStates = {}
    for (const cell of cells) {
      const tone = cellTone(cell, focused.mask, focused.targetedKeys)
      const state: CellState = { editable: false }
      if (tone) state.tone = tone
      // `kind` is undefined until the library lands, and that is deliberately not treated as
      // "value": showing an empty grid and then filling it would be the wrong flash of the two.
      if (focused.kind === 'fx' && tone === undefined) {
        const value = live[cell.col]
        if (value) state.value = value
      }
      states[cell.col] = state
    }
    return states
  }, [cells, focused, live])
}

/**
 * Why a cell in layer scope is not editable, if it isn't.
 *
 * `inert` wins over `untargeted`: a column the layer does not assert at all is the more
 * fundamental fact, and saying "outside this layer's targets" about a property it would never
 * write either way sends the operator to fix the wrong thing.
 *
 * Takes the mask and targets rather than a store, because both layer arms ask it: a Look layer's
 * come from `LookRowStore` and a template layer's from `FocusedPaletteLayer`, and the two must not
 * disagree about which cells a layer reaches.
 */
function cellTone(
  cell: RowCell,
  mask: readonly AttributeFamily[],
  targeted: ReadonlySet<string> | null,
): 'inert' | 'untargeted' | undefined {
  if (mask.length > 0 && !mask.includes(cellFamily(cell))) return 'inert'
  if (targeted && cell.targetKeys.some((key) => !targeted.has(key))) return 'untargeted'
  return undefined
}

/**
 * The family a cell belongs to.
 *
 * Read from the resolution's own descriptor where there is one, so a column carrying different
 * property kinds across fixture types still classifies per fixture; the column's declared family
 * is the fallback for a cell with nothing to ask.
 */
function cellFamily(cell: RowCell): AttributeFamily {
  const first = cell.resolutions[0]
  if (first) {
    if (first.kind === 'position') return 'POSITION'
    if (first.kind === 'controls') return columnFamily('controls')
    return familyForCategory(first.attribute.category)
  }
  return columnFamily(cell.col)
}

/**
 * One cue's composed cells, read through its `CueRowStore`: the draft over the cook, each cell's
 * value with where it came from — an own row, or the layer that won it.
 *
 * Subscribed to the draft **whole** rather than per key: a group own row's edit reaches every
 * member's row, and a cue grid is tens of rows, not the rig's hundreds. Committed state — the cue
 * and its cook — arrives as the store's context value, which every row already re-renders on.
 */
function useCueRowValues(
  cells: readonly RowCell[],
  store: CueRowStoreValue | null,
  group: string | undefined,
  readOnly: boolean,
): RowCellStates {
  const draft = store?.draft
  const versionRef = useRef(0)
  const subscribe = useCallback(
    (callback: () => void) => {
      if (!draft) return () => {}
      return draft.subscribeAll(() => {
        versionRef.current += 1
        callback()
      })
    },
    [draft],
  )
  const getVersion = useCallback(() => versionRef.current, [])
  const draftVersion = useSyncExternalStore(subscribe, getVersion, getVersion)

  return useMemo(() => {
    void draftVersion
    if (cells.length === 0 || !store) return EMPTY_STATES
    const states: RowCellStates = {}
    for (const cell of cells) {
      states[cell.col] = sourcedCellState(
        cell,
        (targetKey, attribute) => store.lookup(targetKey, attribute, group),
        !store.readOnly && !readOnly,
      )
    }
    return states
  }, [cells, store, group, readOnly, draftVersion])
}

/**
 * One cell's source from its parts': own, own rows that are palette references (some or all of the
 * cell's heads, D18, D20), one Look, or mixed.
 */
export function cellSourceOf(
  perHead: readonly { head: string; source: HeadValueSource }[],
  cellHeads: readonly string[],
  covers?: CellCovers,
): CellStateSource {
  const sources = perHead.map((p) => p.source)
  const first = sources[0]
  const under = covers ? { covers } : {}
  if (first == null) return { kind: 'mixed' }
  const reference = referenceAcross(
    perHead.map(({ head, source }) => ({ head, reference: source.kind === 'own' ? source.reference : undefined })),
    cellHeads,
  )
  if (sources.every((s) => s.kind === 'own')) {
    const overGroups = new Set(sources.flatMap((s) => (s.kind === 'own' && s.overGroup != null ? [s.overGroup] : [])))
    const groupName = first.kind === 'own' && first.targetType === 'group' ? first.targetKey : undefined
    const own = {
      ...under,
      group: sources.every((s) => s.kind === 'own' && s.targetType === 'group' && s.targetKey === groupName) ? groupName : undefined,
    }
    if (reference) return { kind: 'reference', reference, ...own }
    return { kind: 'own', ...own, ...(overGroups.size > 0 ? { overGroup: overGroups.size === 1 ? [...overGroups][0] : null } : {}) }
  }
  if (first.kind === 'layer' && sources.every((s) => s.kind === 'layer' && s.layerId === first.layerId)) {
    return { kind: 'layer', name: first.name }
  }
  return {
    kind: 'mixed',
    ...under,
    ...(reference ? { reference } : {}),
    ...(sources.every((s) => s.kind === 'layer') ? { layersOnly: true as const } : {}),
  }
}
