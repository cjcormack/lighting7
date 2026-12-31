import { createContext, useCallback, useContext, useEffect, useId, useMemo, useRef, useState, type ReactNode } from 'react'
import { toast } from 'sonner'
import { lookRowKey } from '@/components/programmer/lookRowKey'
import type { CoveredLayer, HeadValue } from '@/components/fixtures-list/scopedCellValue'
import { useDispatch } from 'react-redux'
import type { store } from '@/store'
import { cuesApi, fetchLatestCue, useHardenCueMutation, usePatchProjectCueMutation, usePressCueLayerMutation, useProjectCueCookedQuery, useProjectCueQuery } from '@/store/cues'
import { usePutCueIntoLookMutation } from '@/store/looks'
import type { HardenResponse, PutIntoLookRequest, PutIntoLookResponse } from '@/api/looksApi'
import { PressCueContext, type PressCue } from '@/components/press/pressCue'
import type { TimelineEditOp, TimelineEditResponse } from '@/api/stackTimelineApi'
import { useFixtureLookup } from '@/hooks/useFixtureLookup'
import { cueField } from '@/hooks/useSentValue'
import { withoutInfrastructure } from '@/lib/infrastructure'
import { cueFxInput, cueLayerInput } from '@/lib/cueUtils'
import type {
  CookedRow,
  Cue,
  CueAdHocFx,
  CueLayerDetail,
  CueLayerPressResponse,
  CuePatchInput,
  CueAttributeAssignment,
} from '@/api/cuesApi'
import {
  CueRowDraft,
  type CueRowDraftEntry,
  applyCueRowEntries,
  canonicalCueAttribute,
  compareCueRows,
  cueRowKey,
  splitCueRowKey,
  type CueRowTargetType,
} from './cueRowDraft'
import { appendItem, replaceAt } from './cueListEdits'
import { lastIndexOfDraft } from '@/components/fx/draftFx'
import { SaveDropped, saveQueue, saveWords, sendOutcome, type Comparison, type Sent } from '@/lib/saveQueue'
import { sentValues } from '@/lib/saveQueue/sentValues'
import { gestureOf, queueCueSave } from './queuedCueSave'
import type { PaletteReference } from '@/api/paletteReference'
import { onHistoryMoved, undoHistoryRequests } from '@/components/history/historyActions'
import { putNote } from '@/components/looks/PutIntoLookDialog'

/**
 * What one save changed, for its Undo: the rows' keys and the lists it wrote, in the toast's words.
 * The Undo itself is the save's entry in the history, named by its requests (undo plan D11).
 */
interface UndoStep {
  rows?: { keys: readonly string[] }
  layers?: true
  adHocFx?: true
}

/** One save as built from the cue: a PATCH's body, or its own request. */
interface BuiltSave<R> {
  body?: CuePatchInput
  send?: (changeId: string) => Sent<R>
  undo: UndoStep
}

/** What a save came to; `dropped` was undone, discarded or never taken, and so is no failure. */
type SaveResult<R> =
  | { ok: true; undo: UndoStep; answer: R | null; requestIds: string[]; undone: boolean }
  | { ok: false; dropped: boolean }

interface HeldUndo {
  step: UndoStep
  requestIds: string[]
}

/** One of the cue's two other child lists, as the Looks and FX tabs write them. */
export type CueChildList = 'layers' | 'adHocFx'

/**
 * A gesture on one child list: the list as the desk holds it in — a layer with its `id`, an effect
 * with its `uuid`, so a gesture can find the child it was made on — the list to write out (null:
 * nothing to write).
 */
export type CueListEdit<T> = (stored: readonly T[]) => T[] | null

interface ListEdits {
  layers: CueListEdit<CueLayerDetail> | null
  adHocFx: CueListEdit<CueAdHocFx> | null
}

export type CueRowSaveState = 'clean' | 'dirty' | 'saving' | 'error'

/**
 * One cue's own rows, in the shape the Values grid reads and writes them (show-cue-editing plan
 * §3.3) — `LookRowStore`'s shape, over a cue.
 *
 * **Server state** is the cue's details (its `attributeAssignments`) and its cook (`/cooked`); the
 * **draft** holds own values the operator set and own rows they took away, notifying per key.
 * Writes go to the draft and schedule a flush — 400 ms of quiet, 2 s at most (D10) — which builds
 * the whole `attributeAssignments` list from the cue **as the desk holds it at flush time** — read
 * past the cache (`fetchLatestCue`), since another client's edit does not invalidate it — keeping
 * each row's fade and sort order, and PATCHes it. A flush sends only the entries no
 * save has carried, and saves run one after another. The PATCH is a stored write and sends nothing
 * to the stage (P2): a live cue lands it on its next first hold.
 *
 * **Undo** is one step per editor, the exact inverse of the last save that landed: the rows it
 * changed put back as they were, every other row as the desk holds it now — from the toast each
 * save raises, or ⌘Z in the editor. A save that failed leaves the previous Undo standing.
 *
 * Every editor mounts its own, so two editors of one cue (two cards, a cue twice in a stack) keep
 * their own drafts and Undo: what they share is the cue, which each re-reads.
 */
export interface CueRowStoreValue {
  projectId: number
  cueId: number
  /** `Q1`, or the cue's name where it has no number — the editors' scope word. */
  cueLabel: string
  /** Locked, or another project's cue: the grid reads and writes nothing. */
  readOnly: boolean
  loaded: boolean
  /** The cook could not be read (another project's cue answers 409): the grid says so rather than waiting. */
  cookFailed: boolean
  draft: CueRowDraft
  /** What the grid draws at one head and property — the draft over the cook. See [lookupCueCell]. */
  lookup: (headKey: string, attribute: string, group?: string) => HeadValue | undefined
  /**
   * The value a single-axis position edit takes its other axis from: the draft, else the composed
   * cell — never the wire (the Look arm's rule).
   */
  composedValue: (targetType: CueRowTargetType, targetKey: string, attribute: string) => string | undefined
  setValue: (targetType: CueRowTargetType, targetKey: string, attribute: string, value: string) => void
  removeValue: (targetType: CueRowTargetType, targetKey: string, attribute: string) => void
  /** Every head the cue holds an own row on, or a layer composes onto — D14's rows. */
  heads: ReadonlySet<string>
  /** Groups holding an own row of the cue's — drawn as a group row. */
  ownGroups: ReadonlySet<string>
  /** Heads and groups with an own row (stored or pending) — *Own only*. */
  ownTargets: ReadonlySet<string>
  /**
   * A gesture on the cue's layers or effects (the Looks and FX tabs, §3.3): [edit] is applied to the
   * list as the desk holds it at flush time, after any gesture still pending on that list, and the
   * whole list is PATCHed — never `attributeAssignments`. Coalesced with the rows' flush (400 ms,
   * 2 s); [now] saves at once, for a discrete gesture (a reorder, a toggle, an add). Answers
   * whether the write that carried it landed.
   */
  editLayers: (edit: CueListEdit<CueLayerDetail>, now?: boolean) => Promise<boolean>
  editFx: (edit: CueListEdit<CueAdHocFx>, now?: boolean) => Promise<boolean>
  undo: () => void
  canUndo: boolean
  /** Save whatever is pending now. */
  flush: () => void
  /** The cue's own rows that are palette references, by uuid — what *Copy the values* names. */
  referenceRows: readonly CueReferenceRow[]
  /**
   * *Copy the values* (palette-references plan D9): what is pending lands first, then the desk makes
   * the named references, else every one, literal — one write in the chain, and its Undo. Null when
   * it was refused or did not land.
   */
  hardenRows: (rowUuids: string[] | undefined) => Promise<HardenResponse | null>
  /**
   * *Put into the Look*: what is pending lands first; then the desk's plan, or, given its token, the
   * Looks and the cue's own rows in one write, which is the editor's Undo. Rejects with why not. Null
   * where the cue holds no Look, or the host has its own write door.
   */
  putIntoLook: ((request: PutIntoLookRequest) => Promise<PutIntoLookResponse>) | null
}

/** One own row of the cue's that follows a palette. */
export interface CueReferenceRow {
  uuid: string
  reference: PaletteReference
  targetType: CueRowTargetType
  targetKey: string
  /** The heads it lands on, as the desk resolved it. */
  heads: readonly string[]
}

const CueRowStoreContext = createContext<CueRowStoreValue | null>(null)
const CueRowSaveStateContext = createContext<CueRowSaveState>('clean')

/** The editor's cue row store, or null outside one. */
export function useCueRowStore(): CueRowStoreValue | null {
  return useContext(CueRowStoreContext)
}

/** Whether the Values grid has edits waiting, in flight, or refused — for the header. */
export function useCueRowSaveState(): CueRowSaveState {
  return useContext(CueRowSaveStateContext)
}

/** Quiet time before a save. */
export const CUE_ROW_SAVE_DEBOUNCE_MS = 400
/** …and the ceiling, so a long drag saves as it goes. */
export const CUE_ROW_SAVE_CEILING_MS = 2000

const EMPTY_ROWS: readonly CookedRow[] = []
const EMPTY_ASSIGNMENTS: readonly CueAttributeAssignment[] = []
const EMPTY_FX: readonly CueAdHocFx[] = []

/**
 * A host with its own write door: the Timeline's rig popover (lighting7 timeline-rig plan §3.4). Every
 * write goes to it as `timeline/edit` ops — the rows as `stateSet`, a band's press as `layerPress`, an
 * FX pick as `fxOn` — one request per gesture, answered by the desk's reply or null. Its toast and Undo
 * are the host's, so none is raised here, and nothing is PATCHed or pressed through the cue.
 */
export type CueTimelineSender = (ops: TimelineEditOp[], gesture: 'values' | 'press' | 'fx') => Promise<TimelineEditResponse | null>

export function CueRowStoreProvider({
  projectId,
  cueId,
  entryId,
  readOnly,
  timeline,
  children,
}: {
  projectId: number
  cueId: number
  entryId?: number | null
  readOnly: boolean
  timeline?: CueTimelineSender
  children: ReactNode
}) {
  const { data: cue } = useProjectCueQuery({ projectId, cueId, entryId })
  const {
    data: cookedData,
    fulfilledTimeStamp: cookAt,
    isSuccess: cookLoaded,
    isError: cookFailed,
  } = useProjectCueCookedQuery({ projectId, cueId })
  const { fixtures } = useFixtureLookup()
  const [patchCue] = usePatchProjectCueMutation()
  const [pressCueLayer] = usePressCueLayerMutation()
  const [hardenCue] = useHardenCueMutation()
  const [putCue] = usePutCueIntoLookMutation()
  const dispatch = useDispatch<typeof store.dispatch>()
  const [saveState, setSaveState] = useState<CueRowSaveState>('clean')
  const [canUndo, setCanUndo] = useState(false)
  const toastId = `cue-values-${useId()}`

  // One draft per cue, minted on the change — and the cue it belongs to rides beside it, so a flush
  // on the way out (the teardown below) writes to the cue its edits were made on: `LookRowStore`'s
  // pairing, for its reason.
  const entryRef = useRef<{ cueId: number; draft: CueRowDraft; cue: Cue | undefined }>({
    cueId,
    draft: new CueRowDraft(),
    cue: undefined,
  })
  if (entryRef.current.cueId !== cueId) {
    entryRef.current = { cueId, draft: new CueRowDraft(), cue: undefined }
  }
  const entry = entryRef.current
  if (cue && cue.id === cueId) {
    entry.cue = cue
  }
  const draft = entry.draft

  const timerRef = useRef<number | null>(null)
  const ceilingRef = useRef<number | null>(null)
  const writesRef = useRef(0)
  /** When the edits waiting for a flush began, and the last was made. */
  const editedRef = useRef<{ began: number; ended: number } | null>(null)
  /** A host's FX picks, one after another: each reads the cue for the effect it replaces. */
  const picksRef = useRef<Promise<unknown>>(Promise.resolve())
  /** What the last save changed, and the requests that wrote it, for its Undo. */
  const undoRef = useRef<HeldUndo | null>(null)
  /** The layer and effect gestures no flush has carried yet, each list's composed into one edit. */
  const listEditsRef = useRef<ListEdits>({ layers: null, adHocFx: null })
  /** Those gestures' answers, which the flush that takes them settles. */
  const carriedRef = useRef<((landed: boolean) => void)[]>([])
  const cueLabel = cue ? cueLabelOf(cue) : 'Cue'
  const labelRef = useRef(cueLabel)
  labelRef.current = cueLabel
  const readOnlyRef = useRef(readOnly)
  readOnlyRef.current = readOnly
  const argsRef = useRef({ projectId, cueId, entryId })
  argsRef.current = { projectId, cueId, entryId }
  const timelineRef = useRef(timeline)
  timelineRef.current = timeline

  const clearTimers = () => {
    if (timerRef.current != null) window.clearTimeout(timerRef.current)
    if (ceilingRef.current != null) window.clearTimeout(ceilingRef.current)
    timerRef.current = null
    ceilingRef.current = null
  }

  /**
   * One write through the window's queue: once those made before it have settled, read the cue as the
   * desk holds it now (the cache can be behind — `fetchLatestCue` says why), build the PATCH from it with
   * [build] — any of the rows, the layers and the effects, each its whole list — and send it. The cached
   * cue stands in only when the read fails. Answers whether it landed and what [build] said to keep for
   * Undo; null when there was nothing to write.
   *
   * [build] may name its own `send` in place of the PATCH — the layer press, whose answer rides back
   * as `answer`. A refused press is the desk's word on a gesture, not a save that failed, so it leaves
   * the save state as it was — and neither outcome clears a failure before it.
   */
  const enqueue = useCallback(
    async <R = unknown>(
      build: (latest: Cue) => BuiltSave<R> | null,
      options: { what: string; compare?: (cue: Cue, over: Cue) => Comparison; repeatable?: () => boolean; gesture?: boolean; partOf?: string },
    ): Promise<SaveResult<R> | null> => {
      const writesAtStart = writesRef.current
      const settled = (state: CueRowSaveState): CueRowSaveState => (writesRef.current === writesAtStart ? 'clean' : state === 'saving' ? 'dirty' : state)
      const args = { ...argsRef.current, cueId: entry.cueId }
      let built: BuiltSave<R> | null = null
      /** The cue it was first sent over; null until it has been. */
      let over: Cue | null = null
      const gesture = options.gesture === true
      try {
        const saved = await queueCueSave<R>({ ...args, label: entry.cue ? cueLabelOf(entry.cue) : 'Cue' }, {
          ...options,
          compare: (latest) => {
            if (over == null) return 'unsaved'
            return options.compare?.(latest, over) ?? (sameContents(over, latest) ? 'unsaved' : 'unclear')
          },
          send: async (changeId, signal, landed) => {
            // A lost answer is asked for with what was sent: the cue read now already has it.
            if (!landed || built == null) {
              const latest = await fetchLatestCue(args).catch(() => entry.cue)
              // Given up on while it read: undone, discarded or sent again since, it is not this one's to make.
              if (signal.aborted) return { kind: 'silent' }
              if (latest == null) return { kind: 'refused', reason: 'The cue could not be read' }
              over ??= latest
              built = build(latest)
            }
            if (built == null) return { kind: 'saved', answer: null as R }
            setSaveState((state) => (gesture && state === 'error' ? state : 'saving'))
            const sent = built.send?.(changeId) ?? (patchCue({ projectId: args.projectId, cueId: args.cueId, changeId, gesture: options.partOf, ...built.body }) as unknown as Sent<R>)
            return sendOutcome(sent, signal)
          },
        })
        setSaveState((state) => (gesture && state === 'error' ? state : settled(state)))
        if (built == null) return null
        return { ok: true, undo: (built as BuiltSave<R>).undo, answer: saved.answer, requestIds: saved.requestIds, undone: saved.undone }
      } catch (error) {
        const dropped = error instanceof SaveDropped
        if (gesture || dropped) setSaveState((state) => (state === 'error' ? state : settled(state)))
        else setSaveState('error')
        return { ok: false, dropped }
      }
    },
    [entry, patchCue],
  )

  /** Holds a landed save for the editor's Undo; one undone on its way has nothing left to. */
  const holdUndo = useCallback((saved: Extract<SaveResult<unknown>, { ok: true }>): boolean => {
    if (saved.undone || saved.requestIds.length === 0) return false
    undoRef.current = { step: saved.undo, requestIds: saved.requestIds }
    setCanUndo(true)
    return true
  }, [])

  // An undo or redo from anywhere in this window — ⌘Z, the header, the History sheet — may have put
  // this cue back from under a save: its saved rows give way to the desk's, and its Undo is spent.
  useEffect(
    () =>
      onHistoryMoved((movedProjectId) => {
        if (movedProjectId !== argsRef.current.projectId) return
        entry.draft.discardSaved()
        undoRef.current = null
        setCanUndo(false)
      }),
    [entry],
  )

  /** A host's gesture on its way: the save state stands for it until its answer, or null where it was not taken. */
  const viaHost = useCallback(async (sent: ReturnType<CueTimelineSender>) => {
    const writesAtStart = writesRef.current
    setSaveState('saving')
    const answer = await sent
    setSaveState(writesRef.current === writesAtStart ? 'clean' : 'dirty')
    return answer
  }, [])

  const undo = useCallback(() => {
    const held = undoRef.current
    if (held == null || readOnlyRef.current) return
    // The flush timers stay: an edit to another row, or a gesture on a list, still lands — queued
    // behind this, built on what it puts back.
    undoRef.current = null
    setCanUndo(false)
    toast.dismiss(toastId)
    // Pending edits to the rows the save changed go with it; an edit to any other row still lands.
    if (held.step.rows) draft.discard(held.step.rows.keys)
    void undoHistoryRequests(argsRef.current.projectId, held.requestIds, `${labelRef.current} · ${wordsFor(held.step)} put back`)
  }, [draft, toastId])

  const flush = useCallback(() => {
    clearTimers()
    const { began, ended } = editedRef.current ?? {}
    editedRef.current = null
    // Only what no save has carried yet: a sent entry is in the cue, or about to be, and sending it
    // again would re-assert it over a later edit of that row from elsewhere.
    const sent = draft.unsaved()
    const { layers: layerEdit, adHocFx: fxEdit } = listEditsRef.current
    listEditsRef.current = { layers: null, adHocFx: null }
    const carried = carriedRef.current
    carriedRef.current = []
    if (sent.size === 0 && layerEdit == null && fxEdit == null) return
    if (sent.size > 0) draft.markSending(sent)
    const host = timelineRef.current
    if (host != null) {
      const ops = stateSetOps(entry.cueId, sent)
      if (ops.length === 0) return
      // Drawn, sent in its order and refused as the Timeline's own: one not taken goes from here too.
      void viaHost(host(ops, 'values')).then((answer) => (answer == null ? draft.drop(sent) : draft.markSaved(sent, Date.now())))
      return
    }
    const keys = [...sent.keys()]
    /** Whether it writes a whole list, built by its gestures over whatever the cue holds. */
    let listed = false
    // One PATCH for everything pending, so one Undo puts back everything it changed.
    void enqueue((latest) => {
      const body: CuePatchInput = {}
      const step: UndoStep = {}
      if (sent.size > 0) {
        body.attributeAssignments = applyCueRowEntries(latest.attributeAssignments, sent)
        step.rows = { keys }
      }
      const layers = layerEdit?.(latest.layers) ?? null
      if (layers != null) {
        body.layers = layers.map(cueLayerInput)
        step.layers = true
      }
      const effects = fxEdit?.(latest.adHocFx) ?? null
      if (effects != null) {
        body.adHocFx = effects.map(cueFxInput)
        step.adHocFx = true
      }
      listed = layers != null || effects != null
      return Object.keys(body).length === 0 ? null : { body, undo: step }
    }, {
      what: wordsFor({ rows: sent.size > 0 ? { keys } : undefined, layers: layerEdit == null ? undefined : true, adHocFx: fxEdit == null ? undefined : true }),
      // A drag or a typed value, saved as it goes; a list's gestures are each its own.
      partOf:
        layerEdit == null && fxEdit == null
          ? gestureOf({ projectId: argsRef.current.projectId, cueId: entry.cueId }, [...keys].sort().join(), began, ended)
          : undefined,
      compare: (latest, over) => {
        const rows = sent.size === 0 ? null : compareCueRows(over.attributeAssignments, latest.attributeAssignments, sent)
        // One PATCH, so any part of it missing is all of it missing; a list that moved may have been moved by another.
        if (!listed || rows === 'unsaved') return rows ?? 'unclear'
        return sameLists(over, latest) ? 'unsaved' : 'unclear'
      },
      repeatable: () => !listed,
    }).then((result) => {
      for (const answer of carried) answer(result?.ok === true)
      if (result == null) return
      if (!result.ok) {
        if (result.dropped) draft.drop(sent)
        else draft.markFailed(sent)
        return
      }
      if (sent.size > 0) draft.markSaved(sent, Date.now())
      // Undo is set only by a save that landed, and names exactly what it changed.
      if (!holdUndo(result)) return
      toast(`${labelRef.current} · ${wordsFor(result.undo)} saved`, {
        id: toastId,
        action: { label: 'Undo', onClick: () => undo() },
      })
    })
  }, [draft, enqueue, entry, holdUndo, toastId, undo, viaHost])

  // Read through a ref by the timers and the teardown, so neither holds a stale `flush` — and, for
  // the teardown, so a new `flush` identity is not an unmount: an effect keyed on it would run its
  // cleanup, and so save, on every change of the mutation trigger or the toast's Undo.
  const flushRef = useRef(flush)
  flushRef.current = flush
  const schedule = useCallback(() => {
    writesRef.current += 1
    const now = Date.now()
    editedRef.current = { began: editedRef.current?.began ?? now, ended: now }
    setSaveState('dirty')
    if (timerRef.current != null) window.clearTimeout(timerRef.current)
    timerRef.current = window.setTimeout(() => flushRef.current(), CUE_ROW_SAVE_DEBOUNCE_MS)
    if (ceilingRef.current == null) ceilingRef.current = window.setTimeout(() => flushRef.current(), CUE_ROW_SAVE_CEILING_MS)
  }, [])

  const setValue = useCallback(
    (targetType: CueRowTargetType, targetKey: string, attribute: string, value: string) => {
      if (readOnlyRef.current) return
      draft.set(targetType, targetKey, attribute, value)
      schedule()
    },
    [draft, schedule],
  )
  const removeValue = useCallback(
    (targetType: CueRowTargetType, targetKey: string, attribute: string) => {
      if (readOnlyRef.current) return
      const key = cueRowKey(targetType, targetKey, attribute)
      const stored = (entry.cue?.attributeAssignments ?? []).some(
        (row) => cueRowKey(row.targetType, row.targetKey, row.attribute) === key,
      )
      if (!stored && !draft.isSent(key)) {
        // No own row to take away: ⌫ over a Look-won cell, or over a value set here and not yet
        // saved, which is simply forgotten. Nothing to write, and no toast to say it was saved.
        draft.discard([key])
        return
      }
      draft.remove(targetType, targetKey, attribute)
      schedule()
    },
    [draft, entry, schedule],
  )

  const editList = useCallback(
    <T,>(kind: CueChildList, edit: CueListEdit<T>, now: boolean) => {
      // A host's door takes no whole list: its FX pick is an op of its own.
      if (readOnlyRef.current || timelineRef.current != null) return Promise.resolve(false)
      const pending = listEditsRef.current[kind] as CueListEdit<T> | null
      // Composed rather than replaced: two gestures inside one flush window both land, the second
      // applied to the first's answer.
      const composed: CueListEdit<T> =
        pending == null ? edit : (stored) => {
          const first = pending(stored)
          return edit(first ?? [...stored])
        }
      ;(listEditsRef.current as Record<CueChildList, CueListEdit<T> | null>)[kind] = composed
      const landed = new Promise<boolean>((resolve) => carriedRef.current.push(resolve))
      schedule()
      if (now) flushRef.current()
      return landed
    },
    [schedule],
  )
  const editLayers = useCallback(
    (edit: CueListEdit<CueLayerDetail>, now = false) => editList('layers', edit, now),
    [editList],
  )
  const editFx = useCallback(
    (edit: CueListEdit<CueAdHocFx>, now = false) => editList('adHocFx', edit, now),
    [editList],
  )

  /**
   * A palette or a Look pressed into the cue's layers (apply-model plan §3.6): whatever is pending
   * lands first, then the press goes in the same chain and is one Undo — the layers as they stood.
   * The desk's answer is the cue as stored, and its layers land in the cache at once. Through a host
   * the press is `layerPress`, and its Undo is the host's.
   */
  const pressLayer = useCallback<PressCue['pressLayer']>(
    async (source) => {
      if (readOnlyRef.current) return null
      flushRef.current()
      const args = { ...argsRef.current, cueId: entry.cueId }
      const host = timelineRef.current
      if (host != null) {
        const op: TimelineEditOp =
          'lookId' in source
            ? { op: 'layerPress', cueId: args.cueId, source: { kind: 'LOOK', id: source.lookId } }
            : {
                op: 'layerPress',
                cueId: args.cueId,
                source: { kind: 'PALETTE', id: source.paletteId },
                targets: source.targets.map((t) => ({ type: t.type, key: t.key })),
                ...(source.families != null && source.families.length > 0 ? { families: [...source.families] } : {}),
              }
        const landed = await viaHost(host([op], 'press'))
        if (landed == null) return null
        const arm = landed.presses?.[0]
        return { action: arm?.action ?? 'applied', omitted: arm?.omitted, notCovered: arm?.notCovered }
      }
      const pressed =
        'lookId' in source
          ? { lookId: source.lookId }
          : {
              paletteId: source.paletteId,
              targets: source.targets.map((t) => ({ type: t.type, key: t.key })),
              ...(source.families != null && source.families.length > 0 ? { families: [...source.families] } : {}),
            }
      const result = await enqueue<CueLayerPressResponse>(
        () => ({
          send: (changeId) => pressCueLayer({ projectId: args.projectId, cueId: args.cueId, changeId, ...pressed }),
          undo: { layers: true },
        }),
        // A toggle, which sent again takes off what it put on.
        { what: 'lookId' in source ? 'Look press' : 'palette press', gesture: true, repeatable: () => false },
      )
      if (result == null || !result.ok) return null
      const { answer } = result
      if (answer == null) return { action: 'applied' }
      sentValues.landed(cueField(args.projectId, args.cueId, 'layers'), answer.cue.layers)
      dispatch(
        cuesApi.util.updateQueryData('projectCue', args, (draftCue) => {
          draftCue.layers = answer.cue.layers
        }),
      )
      if (holdUndo(result)) toast(`${labelRef.current} · looks saved`, { id: toastId, action: { label: 'Undo', onClick: () => undo() } })
      return answer
    },
    [entry, enqueue, holdUndo, pressCueLayer, dispatch, toastId, undo, viaHost],
  )

  const hardenRows = useCallback<CueRowStoreValue['hardenRows']>(
    async (rowUuids) => {
      if (readOnlyRef.current) return null
      flushRef.current()
      const args = { ...argsRef.current, cueId: entry.cueId }
      const result = await enqueue<HardenResponse>(
        () => ({
          send: (changeId) => hardenCue({ projectId: args.projectId, cueId: args.cueId, changeId, ...(rowUuids ? { rowUuids } : {}) }),
          undo: { rows: { keys: [] } },
        }),
        { what: 'copied values', gesture: true },
      )
      if (result == null || !result.ok) return null
      // Saved without its answer: what was asked for is the best word on what it made.
      const answer = result.answer ?? {
        hardened: rowUuids?.length ?? entry.cue?.attributeAssignments.filter((row) => row.reference != null).length ?? 0,
      }
      if (answer.hardened > 0) holdUndo(result)
      return answer
    },
    [entry, enqueue, hardenCue, holdUndo],
  )

  const putIntoLook = useCallback(
    async (request: PutIntoLookRequest): Promise<PutIntoLookResponse> => {
      flushRef.current()
      const args = { projectId: argsRef.current.projectId, cueId: entry.cueId }
      if (request.token == null) {
        const plan = await saveQueue.after(() => saveQueue.request(() => putCue({ ...args, ...request }).unwrap()))
        if (plan == null) throw new Error(saveWords(saveQueue.getSnapshot()) ?? 'The desk is not answering')
        return plan
      }
      const result = await enqueue<PutIntoLookResponse>(
        () => ({ send: (changeId) => putCue({ ...args, changeId, ...request }), undo: { rows: { keys: [] } } }),
        { what: 'values put into the Look', gesture: true },
      )
      if (result == null || !result.ok) throw new Error('Not put into the Look')
      // Saved without its answer: it was done as it was planned.
      const answer = result.answer ?? { applied: true, stale: false, looks: [], refusals: [] }
      if (answer.applied) {
        entry.draft.discardSaved()
        const undone = `${labelRef.current} · ${wordsFor(result.undo)} put back`
        // By its own requests: a later save has taken the editor's Undo.
        const action = holdUndo(result)
          ? { label: 'Undo', onClick: () => void undoHistoryRequests(args.projectId, result.requestIds, undone) }
          : undefined
        toast(`${labelRef.current} · ${putNote(answer)}`, { id: toastId, action })
      }
      return answer
    },
    [entry, enqueue, holdUndo, putCue, toastId],
  )

  /** *Apply as values* in the cue: each literal an own row, as a cell commit lands one. */
  const landValues = useCallback<PressCue['landValues']>(
    (values) => {
      if (readOnlyRef.current) return 0
      for (const value of values) setValue(value.target.type === 'group' ? 'group' : 'fixture', value.target.key, value.attribute, value.value)
      return values.length
    },
    [setValue],
  )

  /**
   * A bare effect stored in draft — appended, or in place of the one the picker is auditioning. Through
   * a host, what is pending lands first and the pick is `fxOn`, the auditioned effect taken off by
   * `fxOff` where it sits in another column.
   */
  const pickFx = useCallback<PressCue['pickFx']>(
    (effect, replacing) => {
      const host = timelineRef.current
      if (host == null) {
        return editList<CueAdHocFx>(
          'adHocFx',
          (stored) => {
            const at = replacing == null ? -1 : lastIndexOfDraft(stored, replacing)
            return at < 0 ? appendItem(stored, effect) : replaceAt(stored, at, effect)
          },
          true,
        )
      }
      if (readOnlyRef.current) return Promise.resolve(false)
      flushRef.current()
      const args = { ...argsRef.current, cueId: entry.cueId }
      const { cueId } = args
      const pick = async () => {
        const stored = (await fetchLatestCue(args).catch(() => entry.cue))?.adHocFx ?? []
        const at = replacing == null ? -1 : lastIndexOfDraft(stored, replacing)
        const swapped = at < 0 ? null : stored[at]
        const ops: TimelineEditOp[] = []
        if (swapped?.uuid != null && lastIndexOfDraft([swapped], effect) < 0) ops.push({ op: 'fxOff', cueId, fxUuid: swapped.uuid })
        ops.push({ op: 'fxOn', cueId, effect: cueFxInput(effect) })
        return (await viaHost(host(ops, 'fx'))) != null
      }
      const picked = picksRef.current.then(pick, pick)
      picksRef.current = picked
      return picked
    },
    [editList, entry, viaHost],
  )

  // Retire what the server now states, once a cook read after the save has landed.
  useEffect(() => {
    if (!cue || cookAt == null) return
    draft.reconcile(cue.attributeAssignments, cookAt)
  }, [cue, cookAt, draft])

  // A pending edit lands when the editor goes — a card collapsing on a GO from elsewhere, a pane
  // folding, a page left — as the header's fields do with `commitOnUnmount`.
  useEffect(() => {
    const onLeave = () => flushRef.current()
    // Before the window's own listener, which asks about whatever is not saved.
    window.addEventListener('beforeunload', onLeave, { capture: true })
    return () => {
      window.removeEventListener('beforeunload', onLeave, { capture: true })
      flushRef.current()
    }
  }, [])

  const rows = cookedData?.rows ?? EMPTY_ROWS
  const assignments = cue?.attributeAssignments ?? EMPTY_ASSIGNMENTS
  const referenceRows = useMemo<CueReferenceRow[]>(
    () =>
      assignments.flatMap((row) =>
        row.reference != null && row.uuid != null
          ? [
              {
                uuid: row.uuid,
                reference: row.reference,
                targetType: row.targetType,
                targetKey: row.targetKey,
                heads: Object.keys(row.resolvedByHead ?? {}),
              },
            ]
          : [],
      ),
    [assignments],
  )
  const cookedByKey = useMemo(() => {
    const out = new Map<string, CookedRow>()
    for (const row of rows) out.set(lookRowKey(row.targetKey, canonicalCueAttribute(row.attribute)), row)
    return out
  }, [rows])

  const groupsByHead = useMemo(() => {
    const out = new Map<string, readonly string[]>()
    for (const fixture of fixtures ?? []) out.set(fixture.key, fixture.groups)
    return out
  }, [fixtures])

  // A layer's group targets bring the members the rig shows, never an infrastructure fixture (a
  // dimmer on hard power): `useFixtureLookup` is the raw list, kept raw for the keys it resolves.
  const visibleFixtures = useMemo(() => withoutInfrastructure(fixtures), [fixtures])

  // Which targets hold a pending own value — the rows *Own only* and the heads read. A value typed
  // over an existing row changes no shape, so a keystroke re-renders nothing through it.
  const [draftShape, setDraftShape] = useState('')
  useEffect(() => {
    const read = () => {
      const keys: string[] = []
      for (const [key, pending] of draft.snapshot()) if (pending.kind === 'set') keys.push(key)
      const shape = keys.sort().join('\u0001')
      setDraftShape((prev) => (prev === shape ? prev : shape))
    }
    read()
    return draft.subscribeAll(read)
  }, [draft])

  // The cue's stored rows by target and canonical attribute — a group's own row is drawn from here — and
  // each reference row's palette by uuid, which a composed own value's `reference` names.
  const { storedRows, landedGroupRows, referenceByUuid } = useMemo(() => {
    const rowsByKey = new Map<string, CueAttributeAssignment>()
    // A group reference landing under another property on a head (a colour wheel), by group, head and that property.
    const landed = new Map<string, CueAttributeAssignment>()
    const byUuid = new Map<string, PaletteReference>()
    for (const row of assignments) {
      rowsByKey.set(cueRowKey(row.targetType, row.targetKey, canonicalCueAttribute(row.attribute)), row)
      if (row.targetType === 'group') {
        for (const [head, attribute] of Object.entries(row.resolvedAttributeByHead ?? {})) {
          landed.set(landedKey(row.targetKey, head, attribute), row)
        }
      }
      if (row.reference != null) byUuid.set(row.reference.paletteUuid, row.reference)
    }
    return { storedRows: rowsByKey, landedGroupRows: landed, referenceByUuid: byUuid }
  }, [assignments])

  const hasLooks = cue?.layers.some((layer) => layer.source?.kind === 'LOOK') === true
  const viaTimeline = timeline != null
  const value = useMemo<CueRowStoreValue>(() => {
    // The heads and own targets below read the draft's set entries; `draftShape` is what changes
    // when those do, so the memo is rebuilt then and not on every keystroke.
    void draftShape
    const own = (
      targetType: CueRowTargetType,
      targetKey: string,
      v: string,
      cellKey: string,
      reference?: PaletteReference,
      overGroup?: string,
    ): HeadValue => ({
      value: v,
      source: {
        kind: 'own',
        targetType,
        targetKey,
        ...(overGroup == null ? { covers: beneathOf(cellKey) } : { overGroup }),
        ...(reference ? { reference } : {}),
      },
    })
    /** The layer's value on one head and property: the cook's, or what the own row there covers. */
    const beneathOf = (cellKey: string): CoveredLayer | undefined => {
      const cooked = cookedByKey.get(cellKey)
      if (cooked == null) return undefined
      if (cooked.layerId != null) return { layerId: cooked.layerId, name: cooked.layerSource?.name ?? null, value: cooked.value }
      const under = cooked.covers
      return under == null ? undefined : { layerId: under.layerId, name: under.layerSource.name, value: under.value }
    }
    const layerValue = (cellKey: string): HeadValue | undefined => {
      const under = beneathOf(cellKey)
      return under && { value: under.value, source: { kind: 'layer', layerId: under.layerId, name: under.name } }
    }
    /** A stored row's value on one head: a reference's resolution there (the desk's, never ours), else the literal. */
    const storedValueOn = (row: CueAttributeAssignment, headKey: string): string | undefined =>
      row.reference != null ? row.resolvedByHead?.[headKey] : row.value
    /** A group's own row on one head and property: by its own property, else a reference landing there. */
    const storedGroupRow = (group: string, headKey: string, attribute: string): CueAttributeAssignment | undefined =>
      storedRows.get(cueRowKey('group', group, attribute)) ?? landedGroupRows.get(landedKey(group, headKey, attribute))
    /** The stored group row reaching a head, but for one of [except]'s: the last one, as the cook has it. */
    const storedGroupValue = (headKey: string, attribute: string, cellKey: string, except?: string): HeadValue | undefined => {
      let winner: HeadValue | undefined
      const groups = groupsByHead.get(headKey) ?? []
      for (const row of assignments) {
        if (row.targetType !== 'group' || row.targetKey === except || !groups.includes(row.targetKey)) continue
        if (storedGroupRow(row.targetKey, headKey, attribute) !== row) continue
        if (draft.get('group', row.targetKey, attribute)?.kind === 'removed') continue
        const v = storedValueOn(row, headKey)
        if (v != null) winner = own('group', row.targetKey, v, cellKey, row.reference ?? undefined)
      }
      return winner
    }
    /** The group whose own row, stored or typed, reaches a head under the row being read. */
    const groupUnder = (headKey: string, attribute: string, except?: string): string | undefined => {
      const typed = groupsByHead.get(headKey)?.find((name) => name !== except && draft.get('group', name, attribute)?.kind === 'set')
      if (typed != null) return typed
      const source = storedGroupValue(headKey, attribute, lookRowKey(headKey, attribute), except)?.source
      return source?.kind === 'own' ? source.targetKey : undefined
    }
    /** The palette a composed own value came from: the cook names its uuid (palette-references plan D18). */
    const referenceOf = (cooked: CookedRow): PaletteReference | undefined =>
      cooked.reference != null ? referenceByUuid.get(cooked.reference) : undefined
    const lookup = (headKey: string, rawAttribute: string, group?: string): HeadValue | undefined => {
      const attribute = canonicalCueAttribute(rawAttribute)
      const cellKey = lookRowKey(headKey, attribute)
      if (group != null) {
        // A group row draws the group's **own** row and nothing else: what its members compose to is
        // on their own rows.
        const pending = draft.get('group', group, attribute)
        if (pending?.kind === 'removed') return undefined
        const over = groupUnder(headKey, attribute, group)
        if (pending?.kind === 'set') return own('group', group, pending.value, cellKey, undefined, over)
        const stored = storedGroupRow(group, headKey, attribute)
        const storedValue = stored == null ? undefined : storedValueOn(stored, headKey)
        return stored == null || storedValue == null ? undefined : own('group', group, storedValue, cellKey, stored.reference, over)
      }
      const pending = draft.get('fixture', headKey, attribute)
      if (pending?.kind === 'set') return own('fixture', headKey, pending.value, cellKey, undefined, groupUnder(headKey, attribute))
      const cooked = cookedByKey.get(cellKey)
      const sourceType = cooked?.sourceTargetType ?? (cooked ? (cooked.targetType === 'group' ? 'group' : 'fixture') : null)
      const sourceKey = cooked?.sourceTargetKey ?? cooked?.targetKey
      const cookedOwn = cooked != null && cooked.layerId == null
      if (cookedOwn && sourceType === 'fixture' && pending?.kind !== 'removed') {
        return own('fixture', sourceKey ?? headKey, cooked.value, cellKey, referenceOf(cooked), groupUnder(headKey, attribute))
      }
      // A group's own row reaches its members unless a fixture row of their own beats it.
      for (const name of groupsByHead.get(headKey) ?? []) {
        const groupPending = draft.get('group', name, attribute)
        if (groupPending?.kind === 'set') return own('group', name, groupPending.value, cellKey)
      }
      if (cookedOwn && sourceType === 'group' && sourceKey != null) {
        if (draft.get('group', sourceKey, attribute)?.kind !== 'removed') {
          return own('group', sourceKey, cooked.value, cellKey, referenceOf(cooked))
        }
      }
      return (cookedOwn ? storedGroupValue(headKey, attribute, cellKey) : undefined) ?? layerValue(cellKey)
    }
    const composedValue = (targetType: CueRowTargetType, targetKey: string, rawAttribute: string): string | undefined => {
      const attribute = canonicalCueAttribute(rawAttribute)
      const pending = draft.get(targetType, targetKey, attribute)
      if (pending?.kind === 'set') return pending.value
      if (targetType === 'group') {
        // A member without the attribute takes nothing of a group's row, so one with it answers.
        const members = (fixtures ?? []).filter((f) => f.groups.includes(targetKey))
        const member = members.find((f) => f.attributes?.some((a) => canonicalCueAttribute(a.name) === attribute)) ?? members[0]
        const stored = storedRows.get(cueRowKey('group', targetKey, attribute))
        if (stored != null && pending?.kind !== 'removed') return member ? storedValueOn(stored, member.key) : stored.reference == null ? stored.value : undefined
        return member ? lookup(member.key, attribute)?.value : undefined
      }
      return lookup(targetKey, attribute)?.value
    }

    const heads = new Set<string>()
    const ownGroups = new Set<string>()
    const ownTargets = new Set<string>()
    for (const row of rows) {
      heads.add(row.targetKey)
      if (row.layerId == null) ownTargets.add(row.targetKey)
    }
    for (const row of assignments) {
      if (row.targetType === 'group') {
        ownGroups.add(row.targetKey)
        ownTargets.add(row.targetKey)
      } else {
        heads.add(row.targetKey)
        ownTargets.add(row.targetKey)
      }
    }
    for (const [key, entry] of draft.snapshot()) {
      if (entry.kind !== 'set') continue
      const [targetType, targetKey] = key.split('\u0000')
      ownTargets.add(targetKey)
      if (targetType === 'group') ownGroups.add(targetKey)
      else heads.add(targetKey)
    }
    // A layer's own targets bring their fixtures even where the layer composes nothing on them.
    for (const layer of cue?.layers ?? []) {
      for (const target of layer.targets ?? []) {
        if (target.type === 'fixture') heads.add(target.key)
        else for (const fixture of visibleFixtures ?? []) if (fixture.groups.includes(target.key)) heads.add(fixture.key)
      }
    }

    return {
      projectId,
      cueId,
      cueLabel,
      readOnly,
      loaded: cue != null && cookLoaded,
      cookFailed: cookFailed === true,
      draft,
      lookup,
      composedValue,
      setValue,
      removeValue,
      heads,
      ownGroups,
      ownTargets,
      editLayers,
      editFx,
      undo,
      canUndo,
      flush,
      referenceRows,
      hardenRows,
      putIntoLook: hasLooks && !viaTimeline ? putIntoLook : null,
    }
    // `saveState` is not read here: it rides its own context so a keystroke does not re-render
    // every row. `rows`/`assignments` stand for the cook and the cue; the draft is a stable object
    // whose own subscription wakes the cells.
  }, [
    projectId,
    cueId,
    cueLabel,
    readOnly,
    cue,
    cookLoaded,
    cookFailed,
    draftShape,
    visibleFixtures,
    draft,
    rows,
    assignments,
    cookedByKey,
    storedRows,
    landedGroupRows,
    referenceByUuid,
    groupsByHead,
    fixtures,
    setValue,
    removeValue,
    editLayers,
    editFx,
    undo,
    canUndo,
    flush,
    referenceRows,
    hardenRows,
    putIntoLook,
    hasLooks,
    viaTimeline,
  ])

  // Keyed on what the bands read, not on the cue: a value save refetches the cue, and every cell in
  // the grid reads this context.
  // A value palette pressed into the cue is its reference rows, not a layer (lighting7 palette-references plan D13).
  const layeredKey = [
    ...(cue?.layers ?? []).flatMap((layer) => (layer.source ? [`${layer.source.kind}:${layer.source.id}`] : [])),
    ...(cue?.attributeAssignments ?? []).flatMap((row) => (row.reference != null ? [`PALETTE:${row.reference.paletteId}`] : [])),
  ].join('|')
  const effects = cue?.adHocFx ?? EMPTY_FX
  const pressCue = useMemo<PressCue>(
    () => ({
      projectId,
      cueId,
      cueLabel,
      readOnly,
      layered: new Set(layeredKey === '' ? [] : layeredKey.split('|')),
      effects,
      pressLayer,
      landValues,
      pickFx,
    }),
    [projectId, cueId, cueLabel, readOnly, layeredKey, effects, pressLayer, landValues, pickFx],
  )

  return (
    <CueRowStoreContext.Provider value={value}>
      <CueRowSaveStateContext.Provider value={saveState}>
        <PressCueContext.Provider value={pressCue}>{children}</PressCueContext.Provider>
      </CueRowSaveStateContext.Provider>
    </CueRowStoreContext.Provider>
  )
}

/** What a save or its Undo changed, in the toast's words: `values`, `looks and FX`. */
function wordsFor(step: UndoStep): string {
  const words = [step.rows && 'values', step.layers && 'looks', step.adHocFx && 'FX'].filter((w): w is string => !!w)
  return words.length <= 1 ? (words[0] ?? 'values') : `${words.slice(0, -1).join(', ')} and ${words[words.length - 1]}`
}

/** The pending rows as `stateSet` ops: a set writes its value, a removal takes the row away. */
function stateSetOps(cueId: number, entries: ReadonlyMap<string, CueRowDraftEntry>): TimelineEditOp[] {
  const ops: TimelineEditOp[] = []
  for (const [key, entry] of entries) {
    const parts = splitCueRowKey(key)
    if (parts == null) continue
    ops.push({
      op: 'stateSet',
      cueId,
      target: { type: parts.targetType, key: parts.targetKey },
      attribute: parts.attribute,
      value: entry.kind === 'set' ? entry.value : null,
    })
  }
  return ops
}

/** Whether two reads of a cue hold the same layers and effects. */
function sameLists(a: Cue, b: Cue): boolean {
  return JSON.stringify([a.layers, a.adHocFx]) === JSON.stringify([b.layers, b.adHocFx])
}

/** [sameLists], and the same own rows: all a press or a copy of palette values can move. */
function sameContents(a: Cue, b: Cue): boolean {
  return sameLists(a, b) && JSON.stringify(a.attributeAssignments) === JSON.stringify(b.attributeAssignments)
}

function cueLabelOf(cue: Cue): string {
  return cue.cueNumber ? `Q${cue.cueNumber}` : cue.name
}

const landedKey = (group: string, head: string, attribute: string) => `${group}\u0000${head}\u0000${attribute}`
