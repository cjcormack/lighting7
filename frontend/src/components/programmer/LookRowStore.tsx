import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import { lightingApi } from '@/api/lightingApi'
import { DEFERRED_TARGET_TYPE } from '@/api/looksApi'
import { useHeldLookEdit, type CueEditedIn, type OpenedLook } from '@/components/looks/useHeldLookEdit'
import { historyStepKey, inHistoryStep } from '@/lib/historyStep'
import { describeIncludedTarget } from '@/lib/includedTarget'
import { parseProgrammerValue } from '@/lib/programmerValue'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { useFixtureListQuery } from '@/store/fixtures'
import {
  useAbsorbLookFxImpactMutation,
  useAbsorbLookFxMutation,
  useLookImpactMutation,
  useLookQuery,
  useLookSceneryImpactMutation,
  usePressLookImpactMutation,
  usePressLookMutation,
  useSaveLookMutation,
} from '@/store/looks'
import { useProgrammerLayersQuery, useProgrammerSummaryQuery } from '@/store/programmer'
import { LookRowDraft } from './lookRowDraft'
import { lookRowKey, splitLookRowKey } from './lookRowKey'
import { focusedLayerId, useProgrammerScope, useProgrammerScopeActions } from './ProgrammerScope'
import type { ReactNode } from 'react'
import type { LookDetails, LookPressRequest, LookPressResponse, LookRow } from '@/api/looksApi'
import type { StagedValue } from '@/components/fixtures-list/useRowOwnership'
import type { PaletteReference } from '@/api/paletteReference'
import type { HeldEditAnswer } from '@/components/looks/HeldLookEditDialog'
import type { SceneryWriteItem } from '@/api/sceneryApi'

export { lookRowKey } from './lookRowKey'

/**
 * The focused layer's Look, in the shape the grid reads and writes it.
 *
 * Provided **once** above the grid rather than fetched per row. One `useLookQuery` for hundreds of
 * rows is the same request either way — RTK Query dedupes — but not the same number of store
 * subscriptions or re-render paths, and the grid is virtualized precisely because per-row cost
 * matters here.
 *
 * The value's identity is stable across edits, deliberately: `draft` is one long-lived object with
 * its own per-key notification, so a 30 Hz cell drag wakes one cell rather than repainting the
 * grid. Only a *server* change — new rows landing, or the focus moving — mints a new value. The
 * save state lives in its own context for the same reason.
 */
export interface LookRowStoreValue {
  /** Carried so a consumer can address the Look's own routes without re-reading the route param. */
  projectId: number
  /** The focused *stack line*. Two layers may apply one Look, so this is what addresses ops. */
  layerId: number
  lookId: number
  lookName?: string
  /** Committed row values by [lookRowKey], group rows already expanded to their members. */
  serverRows: ReadonlyMap<string, StagedValue>
  /**
   * The committed rows that are palette references, by the same key (palette-references plan D18):
   * what the grid draws teal. Their values in [serverRows] are the desk's resolution on each head.
   */
  serverReferences?: ReadonlyMap<string, PaletteReference>
  /** Uncommitted edits, overlaid on `serverRows` by the read path. */
  draft: LookRowDraft
  /** Set one cell's value and schedule the save. Canonical assignment string. */
  setValue: (targetKey: string, attribute: string, value: string) => void
  /**
   * A value palette tapped into the Look (palette-references plan D23): the draft lands first, then
   * the desk writes the palette's reference rows into the Look's rows, or takes them out — the cue
   * press's rule. Null when the press or the draft's save was refused, which the error toast has said,
   * or the operator cancelled it; `'keep'` when they would rather it went on as their own.
   */
  pressPalette: (press: Omit<LookPressRequest, 'paletteId'> & { paletteId: number }) => Promise<LookPressResponse | 'keep' | null>
  /**
   * Move running programmer FX into the Look. `'keep'` leaves them the programmer's own, and
   * `'cancel'` and `'refused'` leave them for the caller to stop.
   */
  absorbFx: (fxIds: number[]) => Promise<'absorbed' | 'keep' | 'cancel' | 'refused'>
  /**
   * Ask about writing the Look's whole scenery list, as the grid's first edit is asked about: null where
   * the Look is agreed and it can go at once. [keepable] is false for one that cannot be an own value.
   */
  holdScenery: (scenery: readonly SceneryWriteItem[], keepable: boolean) => Promise<HeldEditAnswer> | null
  /** The layer's `attributeMask`, verbatim — callers parse it with `parseAttributeMask`. */
  attributeMask: string | null | undefined
  /**
   * Rows that name no target of their own. They compose against whatever the applying layer
   * targets, so they cannot be drawn as a value on any one fixture's row — the grid lists them
   * separately instead of guessing.
   */
  deferredRows: readonly LookRow[]
  /**
   * Rows addressing one element of a multi-element fixture. **Not composed here**, and that is a
   * known gap rather than an oversight, and the invariant behind it lives here now because the
   * file that used to record it (`syntheticFixture.ts`) was deleted:
   *
   * > **An element key is an element-*local* suffix owned by the backend.** Client code never
   * > parses one, never splits a target key on it, and never synthesises one — the fixture's
   * > element list is the only source of the keys that exist. Composing an element row would
   * > mean deriving "which cell is this" from the string, which is exactly the derivation the
   * > rule forbids.
   *
   * The backend's own `CueComposer.applyLayer` drops element rows too — `FU-LOOK-ELEMENT-ROWS`.
   * Surfaced so the grid can say so rather than render an empty cell.
   */
  elementRows: readonly LookRow[]
  loaded: boolean
}

export type LookSaveState = 'clean' | 'dirty' | 'saving' | 'error'

const LookRowStoreContext = createContext<LookRowStoreValue | null>(null)
const LookSaveStateContext = createContext<LookSaveState>('clean')

/** The focused layer's Look, or `null` in any other scope. */
export function useLookRowStore(): LookRowStoreValue | null {
  return useContext(LookRowStoreContext)
}

/** Whether the focused Look has unsaved edits in flight — for the scope band's read-out. */
export function useLookSaveState(): LookSaveState {
  return useContext(LookSaveStateContext)
}

/** No focused Look layer below here — `NoProgrammerScope`'s twin, for its reason. */
export function NoLookRowStore({ children }: { children: ReactNode }) {
  return <LookRowStoreContext.Provider value={null}>{children}</LookRowStoreContext.Provider>
}

/** Quiet time before a save. */
const SAVE_DEBOUNCE_MS = 400
/** …and the ceiling, so a long drag persists progressively rather than all at the end. */
const SAVE_CEILING_MS = 2000

/** One focused Look's edits, from its focus to the next. */
interface FocusedLook extends OpenedLook {
  lookId: number | undefined
  draft: LookRowDraft
  look: LookDetails | undefined
  /** The save an edit is held for. */
  asking: Promise<Flushed> | null
  /** The last edit made, and the last one a save or its question took, numbered by [writesRef]. */
  edited: number
  taken: number
  timer: number | null
  ceiling: number | null
}

/** What became of the draft: in the Look, the operator's own, or neither. */
type Flushed = 'saved' | 'kept' | 'unsaved'

/**
 * Provides the store while a layer is focused, and `null` otherwise.
 *
 * **The first edit that reaches another cue is held** until the operator says whether to change the
 * Look: the desk counts the cues first, and nothing is written before the answer. Once agreed the
 * Look is not asked about again until it is next focused. An edit no other cue hears is saved unasked.
 *
 * Mounted unconditionally so the tree shape never changes with the scope — the grid beneath it
 * must not remount, ever (`useListSelection` clears its Redux scope on unmount and Record scopes
 * on the fixture selection it throws away).
 */
export function LookRowStoreProvider({
  projectId,
  children,
}: {
  projectId: number
  children: ReactNode
}) {
  const scope = useProgrammerScope()
  const layerId = focusedLayerId(scope)
  const { data: layers } = useProgrammerLayersQuery()
  const layer = layerId == null ? undefined : layers?.find((l) => l.layerId === layerId)
  // **Only a LOOK layer has editable rows here.** A focused *template* layer deliberately shows no
  // rows in the grid: a template is one family of intents edited in its own family-native editor, and
  // projecting its generic row onto every targeted row would silently convert it to a per-fixture one
  // on the first edit — the same argument 2a made for deferred Look rows. `LayerRowNotices` names it
  // and points at `/palettes` instead.
  const lookId = layer?.source.kind === 'LOOK' ? layer.source.id : undefined
  const { data: look, isSuccess } = useLookQuery(
    { projectId, lookId: lookId ?? 0 },
    { skip: lookId == null },
  )
  const { data: fixtures } = useFixtureListQuery()
  const [saveLook] = useSaveLookMutation()
  const [pressLook] = usePressLookMutation()
  const [absorbLookFx] = useAbsorbLookFxMutation()
  const [lookImpact] = useLookImpactMutation()
  const [pressLookImpact] = usePressLookImpactMutation()
  const [absorbLookFxImpact] = useAbsorbLookFxImpactMutation()
  const [lookSceneryImpact] = useLookSceneryImpactMutation()
  const { data: programmer } = useProgrammerSummaryQuery()
  const scopeActions = useProgrammerScopeActions()
  const [saveState, setSaveState] = useState<LookSaveState>('clean')
  // Before the flush below, whose cleanup so finds the asker already gone.
  const { ask, asking, dialog } = useHeldLookEdit()

  // One draft per focused Look, minted on the change rather than through a `useMemo` dependency
  // the factory never reads. Recreated when the focus moves, which is also the moment any
  // still-pending edit must have been flushed — see the teardown effect below.
  //
  // **The Look rides in the same object as its draft, and that pairing is load-bearing.** The
  // teardown flush below runs *after* the render that moved the focus, so a single `lookRef` holding
  // "the latest look" would already be pointing at the next one: the outgoing draft would either
  // find nothing to save against (edits silently lost) or — worse, when the next Look is already
  // cached — be written into a Look the operator never touched. Keeping them together means the
  // closure the cleanup calls sees exactly the pair it was built for.
  const draftRef = useRef<FocusedLook>(null as unknown as FocusedLook)
  if (draftRef.current?.lookId !== lookId || draftRef.current == null) {
    draftRef.current = {
      lookId, draft: new LookRowDraft(), look: undefined, agreed: false, asking: null, edited: 0, taken: 0, timer: null, ceiling: null,
    }
  }
  const entry = draftRef.current
  // Guarded on the id rather than assigned blindly: `useLookQuery` can only hand back the focused
  // Look, but the guard is what documents that this slot never holds another one.
  if (look && look.id === lookId) entry.look = look
  const draft = entry.draft

  /** Monotonic edit count — see the note in `flush`. */
  const writesRef = useRef(0)

  const includedRef = useRef(programmer?.lastIncluded)
  includedRef.current = programmer?.lastIncluded

  const flushRef = useRef<() => Promise<Flushed>>(() => Promise.resolve('saved'))

  // Debounce with a ceiling. Each save republishes the Look's live consumers, so this is also how
  // often the rig moves.
  const schedule = useCallback(() => {
    if (entry.timer != null) window.clearTimeout(entry.timer)
    entry.timer = window.setTimeout(() => void flushRef.current(), SAVE_DEBOUNCE_MS)
    if (entry.ceiling == null) entry.ceiling = window.setTimeout(() => void flushRef.current(), SAVE_CEILING_MS)
  }, [entry])

  /** The included cue, which an edit to the Look can stay in. */
  const cueIn = useCallback((): CueEditedIn | null => {
    const included = includedRef.current
    return included?.kind === 'CUE' && included.cueId != null ? { cueId: included.cueId, name: describeIncludedTarget(included) } : null
  }, [])

  /** Leave [target]'s Look for *All*, where an own value shows — unless the grid has moved on already. */
  const backToAll = useCallback(
    (target: FocusedLook) => {
      if (draftRef.current === target) scopeActions?.setScope({ kind: 'all' })
    },
    [scopeActions],
  )

  /** PUT the draft over the Look's rows, or [counted], the rows the desk was asked about. */
  const save = useCallback((counted?: LookRow[], countedAt?: number): Promise<Flushed> => {
    const current = entry.look
    if (!current) return Promise.resolve('saved')
    entry.taken = countedAt ?? entry.edited
    setSaveState('saving')
    // Not `draft.size` on the way out: the draft is retired against *server* rows, so it is still
    // full for the moment between the PUT resolving and the refetch landing, and reading it there
    // would report a freshly-saved Look as unsaved. What "dirty" really means is "an edit arrived
    // after this save started".
    const writesAtStart = countedAt ?? writesRef.current
    // Built here rather than when the drag began: `PUT /looks/{id}` replaces the whole rows array,
    // so a stale base would resend another operator's rows as we last happened to see them.
    return saveLook({ projectId, lookId: current.id, rows: counted ?? entry.draft.applyTo(current.rows) })
      .unwrap()
      .then((): Flushed => {
        setSaveState(writesRef.current === writesAtStart ? 'clean' : 'dirty')
        return 'saved'
      })
      .catch((): Flushed => {
        setSaveState('error')
        return 'unsaved'
      })
  }, [entry, projectId, saveLook])

  /** The held first edit: ask, then save it, make it the operator's own, or forget it. */
  const saveOnceAsked = useCallback(async (): Promise<Flushed> => {
    const current = entry.look
    if (!current) return 'saved'
    const { edited } = entry
    const rows = entry.draft.applyTo(current.rows)
    let answer: HeldEditAnswer
    try {
      answer = await ask(entry, (exceptCueId) => lookImpact({ projectId, lookId: current.id, exceptCueId, rows }).unwrap(), cueIn)
    } catch {
      entry.taken = edited
      setSaveState('error')
      return 'unsaved'
    }
    // Unagreed, only what was counted goes; an edit made meanwhile is counted in its turn.
    if (answer === 'change') return entry.agreed ? save() : save(rows, edited)
    const values = entry.draft.snapshot()
    entry.draft.clear()
    setSaveState('clean')
    if (answer !== 'keep') return 'unsaved'
    landAsOwn(values)
    backToAll(entry)
    return 'kept'
  }, [ask, backToAll, cueIn, entry, lookImpact, projectId, save])

  /** Save the draft now, answering what became of it (`'saved'` when there was nothing to save). */
  const flush = useCallback(function flushNow(): Promise<Flushed> {
    if (entry.timer != null) window.clearTimeout(entry.timer)
    if (entry.ceiling != null) window.clearTimeout(entry.ceiling)
    entry.timer = null
    entry.ceiling = null
    // An edit made since the one being asked about goes in its turn.
    if (entry.asking != null) {
      return entry.asking.then((before) => (entry.draft.size > 0 && entry.taken !== entry.edited ? flushNow() : before))
    }
    if (!entry.look || entry.draft.size === 0) return Promise.resolve('saved')
    if (entry.agreed) return save()
    entry.asking = saveOnceAsked().finally(() => {
      entry.asking = null
    })
    return entry.asking
  }, [entry, save, saveOnceAsked])

  flushRef.current = flush

  const setValue = useCallback(
    (targetKey: string, attribute: string, value: string) => {
      draft.set(targetKey, attribute, value)
      writesRef.current += 1
      entry.edited = writesRef.current
      setSaveState('dirty')
      schedule()
    },
    [draft, entry, schedule],
  )

  const pressPalette = useCallback<LookRowStoreValue['pressPalette']>(
    async (press) => {
      const lookId = entry.lookId
      if (lookId == null) return null
      // The press reads the Look's stored rows, so a value set a moment ago must be among them; a
      // save that failed stops the press, which would otherwise land under the draft's next save.
      let flushed = await flush()
      while (flushed === 'saved' && entry.draft.size > 0 && entry.taken !== entry.edited) flushed = await flush()
      const sent = entry.draft.snapshot()
      if (flushed === 'unsaved') return null
      if (flushed === 'kept') return 'keep'
      try {
        const answered = await ask(entry, (exceptCueId) => pressLookImpact({ projectId, lookId, exceptCueId, ...press }).unwrap(), cueIn)
        if (answered === 'cancel') return null
        if (answered === 'keep') {
          backToAll(entry)
          return 'keep'
        }
        const answer = await pressLook({ projectId, lookId, ...press }).unwrap()
        // Saved, and the press may have written over them: the answer's rows, which `pressLook`
        // puts in the cache, are what the grid draws now.
        entry.look = answer.look
        entry.draft.retire(sent)
        return answer
      } catch {
        return null
      }
    },
    [ask, backToAll, cueIn, entry, flush, pressLook, pressLookImpact, projectId],
  )

  const absorbFx = useCallback<LookRowStoreValue['absorbFx']>(
    async (fxIds) => {
      const lookId = entry.lookId
      if (lookId == null) return 'refused'
      try {
        const answered = await ask(entry, (exceptCueId) => absorbLookFxImpact({ projectId, lookId, exceptCueId, fxIds }).unwrap(), cueIn)
        if (answered === 'keep') backToAll(entry)
        if (answered !== 'change') return answered
        await absorbLookFx({ projectId, lookId, fxIds }).unwrap()
        return 'absorbed'
      } catch {
        ignoreReportedError()
        return 'refused'
      }
    },
    [absorbLookFx, absorbLookFxImpact, ask, backToAll, cueIn, entry, projectId],
  )

  const holdScenery = useCallback<LookRowStoreValue['holdScenery']>(
    (scenery, keepable) => {
      const lookId = entry.lookId
      if (lookId == null || entry.agreed) return null
      const count = (exceptCueId: number | undefined) => lookSceneryImpact({ projectId, lookId, exceptCueId, scenery }).unwrap()
      return ask(entry, count, cueIn, keepable).then((answered) => {
        if (answered === 'keep') backToAll(entry)
        return answered
      })
    },
    [ask, backToAll, cueIn, entry, lookSceneryImpact, projectId],
  )

  // Retire draft entries the server now states, and flush anything pending when the focus moves or
  // the page goes away. Both halves matter: without the first the overlay would hide another
  // desk's edit, and without the second a value the operator set would be lost by navigating.
  useEffect(() => {
    if (!look) return
    const committed = new Map<string, string>()
    for (const row of look.rows) {
      if (row.targetType === 'fixture' && !row.elementKey) {
        committed.set(lookRowKey(row.targetKey, row.attribute), row.value)
      }
    }
    draft.reconcile(committed)
    if (draft.size === 0) setSaveState((prev) => (prev === 'error' ? prev : 'clean'))
  }, [look, draft])

  useEffect(() => {
    const onLeave = (e: BeforeUnloadEvent) => {
      // A held edit cannot be asked about once the page has gone.
      if (asking() || (!entry.agreed && entry.draft.size > 0)) e.preventDefault()
      void flush()
    }
    window.addEventListener('beforeunload', onLeave)
    return () => {
      window.removeEventListener('beforeunload', onLeave)
      flush()
    }
  }, [asking, entry, flush])

  const value = useMemo<LookRowStoreValue | null>(() => {
    if (layer == null || lookId == null) return null
    return {
      projectId,
      layerId: layer.layerId,
      lookId,
      lookName: layer.source.name,
      ...buildServerRows(look?.rows, fixtures),
      draft,
      setValue,
      pressPalette,
      absorbFx,
      holdScenery,
      attributeMask: layer.attributeMask,
      deferredRows: (look?.rows ?? []).filter((r) => r.targetType === DEFERRED_TARGET_TYPE),
      elementRows: (look?.rows ?? []).filter(
        (r) => r.targetType !== DEFERRED_TARGET_TYPE && !!r.elementKey,
      ),
      loaded: isSuccess,
    }
  }, [projectId, layer, lookId, look, fixtures, draft, setValue, pressPalette, absorbFx, holdScenery, isSuccess])

  return (
    <LookRowStoreContext.Provider value={value}>
      <LookSaveStateContext.Provider value={saveState}>{children}</LookSaveStateContext.Provider>
      {dialog}
    </LookRowStoreContext.Provider>
  )
}

/** A Look's draft [values] as the operator's own, in one step of the programmer's undo. */
function landAsOwn(values: ReadonlyMap<string, string>) {
  const keys = [...values.keys()]
  inHistoryStep({ key: historyStepKey('set', keys), label: keys.length === 1 ? 'Set 1 value' : `Set ${keys.length} values` }, () => {
    for (const [key, value] of values) {
      const parts = splitLookRowKey(key)
      if (parts) lightingApi.programmer.set('fixture', parts.targetKey, parts.attribute, value)
    }
  })
}

/**
 * Committed rows as the grid addresses them.
 *
 * Group rows first, fixture rows second, so a fixture-targeted row overwrites the group one it
 * overlaps. Same specificity the backend applies, and it has to hold here or a cell would display
 * the group's value while an edit wrote the fixture's.
 */
function buildServerRows(
  rows: readonly LookRow[] | undefined,
  fixtures: readonly { key: string; groups: string[] }[] | undefined,
): { serverRows: ReadonlyMap<string, StagedValue>; serverReferences: ReadonlyMap<string, PaletteReference> } {
  const out = new Map<string, StagedValue>()
  const references = new Map<string, PaletteReference>()
  const putLiteral = (row: LookRow, headKey: string) => {
    const staged = parseProgrammerValue(row.value)
    if (!staged) return
    const key = lookRowKey(headKey, row.attribute)
    out.set(key, staged)
    references.delete(key)
  }
  // A reference row is drawn where the desk says it lands: each head of `resolvedByHead` — a
  // parent's cells where the palette reaches only those — under the property it lands on there (a
  // colour wheel). A head it does not resolve on is left unset rather than guessed.
  const putReference = (row: LookRow, reference: PaletteReference) => {
    if (row.targetType === 'fixture') {
      const own = lookRowKey(row.targetKey, row.attribute)
      out.delete(own)
      references.delete(own)
    }
    for (const [headKey, literal] of Object.entries(row.resolvedByHead ?? {})) {
      const staged = parseProgrammerValue(literal)
      if (!staged) continue
      const key = lookRowKey(headKey, row.resolvedAttributeByHead?.[headKey] ?? row.attribute)
      out.set(key, staged)
      references.set(key, reference)
    }
  }
  for (const pass of ['group', 'fixture'] as const) {
    for (const row of rows ?? []) {
      if (row.targetType !== pass || row.elementKey) continue
      if (row.reference != null) {
        putReference(row, row.reference)
        continue
      }
      if (pass === 'fixture') {
        putLiteral(row, row.targetKey)
        continue
      }
      for (const fixture of fixtures ?? []) {
        if (fixture.groups.includes(row.targetKey)) putLiteral(row, fixture.key)
      }
    }
  }
  return { serverRows: out, serverReferences: references }
}
