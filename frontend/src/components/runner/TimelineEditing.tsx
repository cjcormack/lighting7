import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore, type ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'
import { ArrowDownToLine, CircleOff, ClipboardPaste, Copy, Eraser, Plus, Replace, Settings2, Sparkles, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { EditorSurface } from '@/components/editor/EditorSurface'
import { cn } from '@/lib/utils'
import type { CueTarget } from '@/api/cuesApi'
import type { SceneryState } from '@/api/sceneryApi'
import type { StageElementDto } from '@/api/stageElementApi'
import type {
  StackTimeline,
  TimelineCellRef,
  TimelineEditOp,
  TimelineEditRefusal,
  TimelineEditResponse,
  TimelineLayer,
  TimelineLayerFields,
} from '@/api/stackTimelineApi'
import type { TimelineEditAnswer } from '@/store/cueStacks'
import { readCueStackTimeline, useCheckCueStackTimelineEditMutation, useEditCueStackTimelineMutation } from '@/store/cueStacks'
import { changeStateIn, isNoAnswer, saveQueue, saveWords, sendOutcome, type QueuedSave, type SaveTicket } from '@/lib/saveQueue'
import { afterPaint } from '@/lib/afterPaint'
import { ownChanges } from '@/lib/saveQueue/ownChanges'
import { isUnsavedId } from '@/lib/showEdits/showEdits'
import { landStackCues, openCuesOf } from '@/store/stackCues'
import { formatError } from '@/lib/formatError'
import { useEditDrawn, type DrawnTest } from '@/hooks/useEditDrawn'
import { sayNotSaved, sayNotSentAgain, wentWith } from '@/components/saves/notSaved'
import { entryUndoAction, sayNoEntry, sayNotRun, undoSavedRequests } from '@/components/history/historyActions'
import { useLookListQuery } from '@/store/looks'
import { usePaletteListQuery } from '@/store/palettes'
import { useSpeedMasterListQuery } from '@/store/speedMasters'
import { useFxLibraryQuery } from '@/store/fixtureFx'
import { attributeFamilyForFxFamily, parseAttributeMask, serializeAttributeMask } from '@/lib/attributeFamily'
import { MaskToggles, maskIsEmpty, maskToWire, useMaskDraft, type MaskValue } from '@/components/programmer/maskPicker'
import { shownSceneryState } from '@/lib/scenery'
import { useCycleSeconds } from '@/components/fx/useCycleSeconds'
import {
  timelineLedger,
  type PendingEdit,
  type TimelineLedger,
  type TimelineReads,
  type TimelineView,
} from '@/lib/stackTimeline/pendingEdits'
import type { PredictContext } from '@/lib/stackTimeline/predict'
import { cellTargetOf, fxCycleWords, movesScenery, timelineClipboard, type TimelineCellAddress, type TimelineClip, replacePlan, settingsChangeLabel, sharedValue, type FxRunCell, type FxRunVerb, type TimelineColumn } from '@/lib/stackTimeline'
import { fxDynamicsParts } from '@/lib/fxDynamics'
import { runsWord } from '@/components/fx/fxEditorModel'
import type { FxDirection } from '@/api/fxApi'
import type { StoredExtraColumn } from '@/lib/stackTimeline/columnOrder'
import { EditorLabel } from '@/components/editor/EditorLabel'
import { SceneryControl } from '@/components/scenery/SceneryControl'
import { TIMELINE_LAST_FOLD_CLASS } from './timelineFolds'

/** What the Timeline's cells are drawn from, as `edit.drawn` watches them. */
export type TimelineShown = Pick<TimelineView, 'timeline' | 'rig'>

/** Whether an edit's result is in the read its cells draw from: an entry of a cue it names has changed there. */
export function timelineEditDrawn(ops: readonly TimelineEditOp[]): DrawnTest<TimelineShown> {
  const rig = new Set<number>()
  const layers = new Set<number>()
  for (const op of ops) {
    if (op.op === 'stateCopy') rig.add(op.to.cueId)
    else if (op.op === 'stateSet' || op.op === 'stateClear') rig.add(op.cueId)
    else if (op.op === 'replace') op.cueIds.forEach((id) => layers.add(id))
    else layers.add(op.cueId)
  }
  return (now, before) =>
    entryChanged(now.timeline?.entries, before.timeline?.entries, layers) || entryChanged(now.rig?.entries, before.rig?.entries, rig)
}

/** The store keeps the object of an entry a re-read brings back the same, so a new one has new content. */
function entryChanged<E extends { cueId?: number | null }>(now: readonly E[] | undefined, before: readonly E[] | undefined, cueIds: ReadonlySet<number>): boolean {
  if (now == null || before == null || now === before || cueIds.size === 0) return false
  const known = new Set<E>(before)
  return now.some((entry) => entry.cueId != null && cueIds.has(entry.cueId) && !known.has(entry))
}

/** Whether [ops] name a cue made here that the desk has not saved, which it has no cells for. */
function onUnsavedCue(ops: readonly TimelineEditOp[]): boolean {
  let found = false
  JSON.stringify(ops, (key, value: unknown) => {
    if (key === 'cueId' && typeof value === 'number') found ||= isUnsavedId(value)
    if (key === 'cueIds' && Array.isArray(value)) found ||= value.some(isUnsavedId)
    return value
  })
  return found
}

/** What each stack's toast last spoke for, so an answer to an older gesture does not take its place. */
const lastSaid = new Map<string, PendingEdit>()

/** One recovery's read of a stack, shared by every change of it held. */
const rereads = new WeakMap<TimelineLedger, () => Promise<void>>()

function rereadOf(ledger: TimelineLedger, projectId: number, stackId: number): () => Promise<void> {
  let reread = rereads.get(ledger)
  if (reread == null) {
    // A stack that is gone is an answer: its edits are refused by name when they are sent.
    reread = () =>
      readCueStackTimeline(projectId, stackId).then(
        (reads) => ledger.saw(reads),
        (error: unknown) => (isNoAnswer(error) ? Promise.reject(error) : undefined),
      )
    rereads.set(ledger, reread)
  }
  return reread
}

/** Why the desk refused a batch: its problems' words, without the ops they number. */
function editRefusal(error: unknown): string {
  const problems = (error as { data?: Partial<TimelineEditRefusal> } | null)?.data?.problems
  return problems?.length ? problems.map((p) => p.message).join('; ') : formatError(error)
}

/** What a stack's Timeline draws, and its one write door. */
export interface TimelineEdits {
  view: TimelineView
  /** Moves whenever the view would, for a dry run to be asked again. */
  version: number
  /** Every change is saved, so the desk can be asked about what is drawn. */
  settled: boolean
  /** Ops with the desk's ids for rows made here; null where one is not saved yet. */
  resolve: TimelineLedger['resolve']
  /** Puts a copy on the clipboard: a row made here is on it under the desk's id once it has one, for other stacks and windows to paste. */
  copy: (clip: TimelineClip) => void
  /** Answers the desk's reply, or null where it was refused, taken back, or not taken at all. */
  send: TimelineSend
}

/** [held] is an edit made before the desk fell behind, such as a value still being typed: a pause does not refuse it. */
type TimelineSend = (
  ops: TimelineEditOp[],
  words: (answer: TimelineEditResponse) => string,
  options?: { held?: boolean },
) => Promise<TimelineEditAnswer | null>

/**
 * The Timeline's one write door (`docs/ui-saving.md`): each gesture is **one** request to
 * `timeline/edit`, drawn as it is made by the desk's own rules ([TimelineLedger]) and sent in order
 * through the window's save queue. Its toast names what it did with *Undo* on it, which takes it back
 * from the queue while it waits there and afterwards undoes its History entry (timeline-rig plan D23),
 * found by the request's id. [reads] are the desk's; [ctx] is what a prediction reads besides them.
 */
export function useTimelineEdits(projectId: number, stackId: number, reads: TimelineReads, ctx: PredictContext): TimelineEdits {
  const ledger = timelineLedger(projectId, stackId)
  const version = useSyncExternalStore(ledger.subscribe, ledger.getVersion)
  const { timeline, rig, dark } = reads
  // A stack just switched to is drawn from the last one's reads until its own arrive, which its ledger must not take for them.
  const own = useMemo<TimelineReads>(() => {
    const of = <R extends { stackId: number }>(read: R | undefined) => (read?.stackId === stackId ? read : undefined)
    return { timeline: of(timeline), rig: of(rig), dark: of(dark) }
  }, [dark, rig, stackId, timeline])
  const view = useMemo<TimelineView>(() => {
    void version
    const drawn = ledger.view(own, ctx)
    if (own.timeline === timeline && own.rig === rig && own.dark === dark) return drawn
    return { ...drawn, timeline: drawn.timeline ?? timeline, rig: drawn.rig ?? rig, dark: drawn.dark ?? dark }
  }, [ctx, dark, ledger, own, rig, timeline, version])
  useLayoutEffect(() => ledger.saw(own, ctx), [ctx, ledger, own])

  const timed = useEditDrawn('timeline', view)
  const [edit] = useEditCueStackTimelineMutation()

  const send = useCallback<TimelineSend>(
    (ops, words, { held = false } = {}) => {
      if (ops.length === 0) return Promise.resolve(null)
      const { paused } = saveQueue.getSnapshot()
      if (paused && !held) {
        toast.error(saveWords(saveQueue.getSnapshot()), { id: 'saves-paused' })
        return Promise.resolve(null)
      }
      if (onUnsavedCue(ops)) {
        toast.error('The cue is not saved yet', { id: 'not-saved-yet' })
        return Promise.resolve(null)
      }
      const forget = timed(timelineEditDrawn(ops))
      const pending = ledger.add(ops)
      const key = `${projectId}:${stackId}`
      const toastId = `timeline-edit-${stackId}`
      const predicted = pending.prediction?.answer
      let said: string | null = null
      let undo = () => void (ticket?.undo() === false && sayNotRun('undo'))
      const say = (text: string, undoable: boolean) => {
        if (text === said && undoable) return
        said = text
        toast(text, { id: toastId, action: undoable ? { label: 'Undo', onClick: () => undo() } : undefined })
      }
      /** Takes the edit out of what is drawn, and its toast with it. */
      const takeBack = () => {
        if (changeId != null) ownChanges.settled(changeId, false)
        ledger.drop(pending)
        forget()
        if (lastSaid.get(key) === pending) toast.dismiss(toastId)
      }

      /** The edit by what was asked: no outcome is claimed for one not known to have happened. */
      const asked = () => words({ before: [], edited: [], released: [], changed: [...pending.cues] })

      let ticket: SaveTicket | null = null
      let changeId: string | null = null
      const landed = new Promise<TimelineEditAnswer | null>((resolve) => {
        const save: QueuedSave<TimelineEditAnswer> = {
          send: async (id, signal) => {
            // The desk is asked once the edit is on screen: starting a request costs a slow browser part of that frame.
            await afterPaint()
            if (signal.aborted) return { kind: 'silent' }
            const known = ledger.resolve(ops)
            if (known == null) return { kind: 'refused', reason: 'What it was made on was not saved' }
            ledger.sending(pending)
            changeId = id
            ownChanges.awaits(id)
            return sendOutcome(edit({ projectId, stackId, ops: known, open: openCuesOf(pending.cues), changeId: id }), signal, editRefusal)
          },
          onSaved: (answer) => {
            ledger.saved(pending, answer)
            if (answer?.after != null) {
              const { after, revision, writesHeld, changed } = answer
              landStackCues(projectId, stackId, { ...after, revision, writesHeld }, { scenery: movesScenery(ops), changed })
            }
            if (changeId != null) ownChanges.settled(changeId, answer?.after != null)
            // Saved with no answer, or only the desk's state to say so: what was predicted speaks for it.
            const unanswered = answer == null || answer.lost === true
            const known: TimelineEditAnswer =
              unanswered
                ? { before: [], edited: [], released: [], changed: [...pending.cues], ...predicted, requestId: answer?.requestId ?? null }
                : answer
            const entry = known.requestId == null ? undefined : entryUndoAction(projectId, [known.requestId])
            undo = entry == null ? () => void sayNoEntry() : () => entry.onClick()
            if (known.changed.length === 0) forget()
            if (lastSaid.get(key) === pending) {
              say(unanswered && predicted == null ? 'Saved' : words(known), known.changed.length > 0 && known.requestId != null)
            }
            resolve(known)
          },
          onRefused: (reason, taken) => {
            takeBack()
            sayNotSaved(asked(), reason, ...wentWith(taken))
            resolve(null)
          },
          onDropped: (reason, taken = 0) => {
            takeBack()
            if (reason === 'unsure') sayNotSentAgain(asked(), taken)
            if (reason === 'undone') toast(said == null ? 'Undone' : `Undone · ${said}`, { id: `timeline-undone-${stackId}` })
            resolve(null)
          },
          undoSaved: async (answer) => (answer?.requestId == null ? sayNoEntry() : undoSavedRequests(projectId, [answer.requestId])),
          stateOf: changeStateIn(projectId),
          dependsOn: (earlier) => {
            const made = editOf.get(earlier)
            return made != null && ledger.dependsOn(pending, made)
          },
          reread: rereadOf(ledger, projectId, stackId),
          compare: () => ledger.compare(pending),
          unfit: () => ledger.unfit(pending),
          repeatable: () => pending.repeatable,
        }
        editOf.set(save as QueuedSave<unknown>, pending)
        lastSaid.set(key, pending)
        // Said before it is sent, so a refusal answered at once is not said first.
        if (predicted != null && predicted.changed.length > 0) say(words({ before: [], edited: [], ...predicted }), true)
        ticket = saveQueue.add(save, held)
      })
      return landed
    },
    [edit, ledger, projectId, stackId, timed],
  )

  const copy = useCallback<TimelineEdits['copy']>(
    (clip) => {
      const known = ledger.resolve(clip)
      timelineClipboard.set(known ?? clip)
      if (known != null) return
      const copied = timelineClipboard.getSnapshot()
      const stop = ledger.subscribe(() => {
        if (timelineClipboard.getSnapshot() !== copied) return stop()
        const saved = ledger.resolve(clip)
        if (saved == null) return
        stop()
        timelineClipboard.set(saved)
      })
    },
    [ledger],
  )

  return { view, version, settled: !ledger.hasUnsaved, resolve: ledger.resolve, copy, send }
}

/** The edit each queued save is of, for one to know another it was built on. */
const editOf = new WeakMap<QueuedSave<unknown>, PendingEdit>()

/** A gesture's dry run (timeline-rig plan §3.3): what the desk would do, or why it would refuse. */
export interface TimelineCheck {
  /** The ops it ran and the version it ran over, so a stale answer is never read for newer ones. */
  key: string
  answer: TimelineEditResponse | null
  /** Each problem the desk named; empty when it would take the batch. */
  problems: string[]
}

/**
 * [ops] run as a dry run whenever they change, and its answer — none while it is on its way, or
 * while [ops] is empty. Nothing is written and nothing is toasted: the caller draws the answer.
 * [version] stands for the stack's cues as last read or answered: a check is a mutation, which no cue
 * edit invalidates, so a new version asks again.
 */
export function useTimelineCheck(projectId: number, stackId: number, ops: readonly TimelineEditOp[], version?: number | string): TimelineCheck | null {
  const [check] = useCheckCueStackTimelineEditMutation()
  const key = useMemo(() => JSON.stringify([ops, version ?? null]), [ops, version])
  const [result, setResult] = useState<TimelineCheck | null>(null)
  useEffect(() => {
    if (ops.length === 0) return
    let live = true
    check({ projectId, stackId, ops: [...ops] })
      .unwrap()
      .then((answer) => live && setResult({ key, answer, problems: [] }))
      .catch((error: { data?: Partial<TimelineEditRefusal> } | null) => {
        if (!live) return
        const problems = error?.data?.problems?.map((p) => p.message) ?? [error?.data?.error ?? 'The desk could not check this']
        setResult({ key, answer: null, problems })
      })
    return () => {
      live = false
    }
    // `key` stands for `ops` and `version`: a new list with the same ops is the same check.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [check, key, projectId, stackId])
  return result?.key === key && ops.length > 0 ? result : null
}

/** What a gesture did, as its toast says it: *Amber on LX1 Orbits in Q5. Lavender released there.* */
export function describeEdit(
  ops: readonly TimelineEditOp[],
  answer: TimelineEditResponse,
  columnOf: (op: TimelineEditOp) => TimelineColumn | undefined,
  cues: (cueIds: readonly number[]) => string,
  label?: string,
): string {
  const groups = new Map<string, { column: TimelineColumn | undefined; verb: string; cueIds: number[] }>()
  for (const op of ops) {
    if (op.op === 'restore' || op.op === 'replace' || op.op === 'layerSettings' || op.op === 'layerPress' || op.op === 'stateCopy' || op.op === 'stateSet' || op.op === 'stateClear') continue
    const column = columnOf(op)
    const verb = VERB[op.op]
    const key = `${column?.id ?? '?'}|${verb}`
    const group = groups.get(key) ?? { column, verb, cueIds: [] }
    group.cueIds.push(op.cueId)
    groups.set(key, group)
  }
  const sentences = [...groups.values()].map(({ column, verb, cueIds }) => {
    if (verb === 'break' || verb === 'join') {
      const name = column == null ? 'The FX' : `${column.name} · ${column.sub}`
      return verb === 'break' ? `${name}'s run broken at ${cues(cueIds)}.` : `${name} joined to the run above at ${cues(cueIds)}.`
    }
    const name = column == null ? 'Cell' : column.kind === 'scenery' ? column.name : `${column.name} ${verb === 'on' ? 'on' : 'off'} ${column.sub}`
    const action = column?.kind === 'scenery' ? ` ${verb}` : ''
    return `${name}${action} in ${cues(cueIds)}.`
  })
  const released = [...new Set(answer.released.map((r) => r.source.name))]
  if (released.length > 0) sentences.push(`${released.join(', ')} released there.`)
  if (sentences.length === 0) {
    if (answer.changed.length === 0) return 'Nothing changed'
    return label ? `${label} in ${cues(answer.changed)}.` : `${cues(answer.changed)} changed.`
  }
  if (answer.changed.length === 0) return 'Nothing changed'
  return sentences.join(' ')
}

/** Each op's verb as the toast groups it. */
const VERB: Record<Exclude<TimelineEditOp['op'], 'restore' | 'replace' | 'layerSettings' | 'layerPress' | 'stateCopy' | 'stateSet' | 'stateClear'>, string> = {
  layerOn: 'on',
  layerOff: 'off',
  fxOn: 'on',
  fxOff: 'off',
  breakRun: 'break',
  joinRun: 'join',
  scenerySet: 'set',
  sceneryClear: 'cleared',
}

// ── The selection bar's verbs ─────────────────────────────────────────────────────────────────────

export interface TimelineVerbState {
  /** Whether ⌘C has cells to copy. */
  copy: boolean
  /** The paste of the clipboard into the selected cells, and its dry run. */
  paste: TimelineEditOp[]
  /** Why the clipboard cannot be pasted here at all, or null. */
  pasteRefusal: string | null
  /** The clipboard is a cut: its paste moves the cells. */
  pasteCut: boolean
  pasteCheck: TimelineCheck | null
  /** *Clear own rows* over the selected rig cells. */
  clearOwn: TimelineEditOp[]
  on: TimelineEditOp[]
  off: TimelineEditOp[]
  fillDown: TimelineEditOp[]
  /** The one Look or palette column the selection is in, with the cues whose cell is filled. */
  replace: { column: TimelineColumn; cueIds: number[] } | null
  layers: { cueId: number; layer: TimelineLayer }[]
  /** A selected cell *On* has nothing to fill from, which opens its picker instead (D19). */
  picker: TimelineCellAddress | null
}

/** One verb of the bar, as the bar's button and the context menu's item both draw it (timeline-rig plan D17). */
export interface TimelineVerbItem {
  /** `data-timeline-verb` on the bar, `data-timeline-menu-verb` in the menu. */
  key: string
  label: string
  icon: ReactNode
  disabled: boolean
  title: string
  /** The press — locked, it asks to unlock. Absent for *Replace with…* and *Settings…*, which open their popover. */
  run?: () => void
  popover?: 'replace' | 'settings'
}

export interface TimelineVerbHandlers {
  locked: boolean
  lockedReason: string
  onRefused?: () => void
  onSend: (ops: TimelineEditOp[], label: string) => void
  onCopy: () => void
  onPaste: () => void
  /** *On* where no neighbour lends a cell its effect or state: the picker for that cell (D19). */
  onPicker: (address: TimelineCellAddress) => void
}

/** One element each, so a verb that changes does not redraw its glyph. */
const VERB_ICONS = {
  arrowDownToLine: <ArrowDownToLine className="size-3.5" />,
  circleOff: <CircleOff className="size-3.5" />,
  clipboardPaste: <ClipboardPaste className="size-3.5" />,
  copy: <Copy className="size-3.5" />,
  eraser: <Eraser className="size-3.5" />,
  replace: <Replace className="size-3.5" />,
  settings2: <Settings2 className="size-3.5" />,
  sparkles: <Sparkles className="size-3.5" />,
}

/**
 * *Copy · Paste · On · Off · Fill ↓ · Clear own rows · Replace with… · Settings…* (§4.4, timeline-rig
 * plan §4), each **disabled when it would change nothing**. Locked, a press asks to unlock
 * ([TimelineVerbHandlers.onRefused]), or the verbs are disabled with the reason where the lock is not
 * the operator's to lift. One list, so the bar and the context menu cannot drift (D17).
 */
export function timelineVerbItems(state: TimelineVerbState, h: TimelineVerbHandlers): TimelineVerbItem[] {
  const refused = h.locked && h.onRefused == null
  const guard = (run: () => void) => () => (h.locked ? h.onRefused?.() : run())
  const ops = (key: string, label: string, icon: ReactNode, list: TimelineEditOp[], hint: string, shortcut?: string): TimelineVerbItem => ({
    key,
    label,
    icon,
    disabled: refused || list.length === 0,
    title: refused ? h.lockedReason : list.length === 0 ? `${label} would change nothing` : `${hint}${shortcut ? ` (${shortcut})` : ''}`,
    run: guard(() => h.onSend(list, label)),
  })
  const check = state.pasteCheck
  const pasteRefused = check != null && check.problems.length > 0
  const pasteIdle = check?.answer != null && check.answer.changed.length === 0
  const pasteTitle = refused
    ? h.lockedReason
    : state.pasteRefusal != null
      ? state.pasteRefusal
      : state.paste.length === 0
        ? 'Copy cells, then select cells to paste them into'
        : pasteRefused
          ? check.problems.join('\n')
          : pasteIdle
            ? 'Paste would change nothing'
            : state.pasteCut
              ? 'Move the cut cells here (⌘V)'
              : 'Paste the copied cells into the selected cells (⌘V)'
  const picker = state.on.length === 0 ? state.picker : null
  const on: TimelineVerbItem =
    picker != null
      ? {
          key: 'On',
          label: 'On',
          icon: VERB_ICONS.sparkles,
          disabled: refused,
          title: refused ? h.lockedReason : 'Nothing above or below to copy: pick what this cell starts with',
          run: guard(() => h.onPicker(picker)),
        }
      : ops('On', 'On', VERB_ICONS.sparkles, state.on, 'Fill each empty cell from its nearest filled cell', '⏎')
  return [
    {
      key: 'Copy',
      label: 'Copy',
      icon: VERB_ICONS.copy,
      disabled: !state.copy,
      title: state.copy ? 'Copy the selected cells (⌘C) — ⌘X cuts them' : 'Select filled cells, or rig cells, to copy',
      run: h.onCopy,
    },
    {
      key: 'Paste',
      label: 'Paste',
      icon: VERB_ICONS.clipboardPaste,
      disabled: refused || state.paste.length === 0 || pasteRefused || pasteIdle,
      title: pasteTitle,
      run: guard(h.onPaste),
    },
    on,
    ops('Off', 'Off', VERB_ICONS.circleOff, state.off, 'Take the selected cells off', '⌫'),
    ops('Fill ↓', 'Fill ↓', VERB_ICONS.arrowDownToLine, state.fillDown, "Copy each column's top row down", '⌘D'),
    ops('Clear own rows', 'Clear own rows', VERB_ICONS.eraser, state.clearOwn, "Hand each rig cell back to its group and the cue's Looks"),
    {
      key: 'Replace',
      label: 'Replace with…',
      icon: VERB_ICONS.replace,
      disabled: refused || state.replace == null,
      title: refused ? h.lockedReason : state.replace == null ? 'Select filled cells in one Look or palette column' : 'Replace this record over the selected cues',
      popover: 'replace',
    },
    {
      key: 'Settings',
      label: 'Settings…',
      icon: VERB_ICONS.settings2,
      disabled: refused || state.layers.length === 0,
      title: refused ? h.lockedReason : state.layers.length === 0 ? 'Select a filled Look or palette cell' : "The selected layers' settings",
      popover: 'settings',
    },
  ]
}

/** The bar's verbs ([timelineVerbItems]); *Replace with…* and *Settings…* are triggers of their popovers. */
export function TimelineVerbs({
  state,
  handlers,
  replacePopover,
  settingsPopover,
}: {
  state: TimelineVerbState
  handlers: TimelineVerbHandlers
  replacePopover: (trigger: ReactNode) => ReactNode
  settingsPopover: (trigger: ReactNode) => ReactNode
}) {
  return (
    <>
      {timelineVerbItems(state, handlers).map((item) => {
        const button = (
          <Button
            key={item.key}
            variant="outline"
            size="sm"
            disabled={item.disabled}
            title={item.title}
            onClick={
              item.run ?? (handlers.locked ? (e: React.MouseEvent) => (e.preventDefault(), handlers.onRefused?.()) : undefined)
            }
            aria-label={item.label}
            data-timeline-verb={item.key}
          >
            {item.icon}
            <span className={TIMELINE_LAST_FOLD_CLASS}>{item.label}</span>
          </Button>
        )
        if (item.popover == null || handlers.locked) return button
        return <span key={item.key} className="contents">{item.popover === 'replace' ? replacePopover(button) : settingsPopover(button)}</span>
      })}
    </>
  )
}

// ── Replace with… ─────────────────────────────────────────────────────────────────────────────────

type RecordChoice = { kind: 'LOOK' | 'PALETTE'; id: number; name: string; generic: boolean }

/** *Replace with…* (D11): the selected column's record swapped for another over the selected cues. */
export function TimelineReplacePopover({
  trigger,
  projectId,
  column,
  cueIds,
  timeline,
  deskTargets,
  targetName,
  cues,
  onReplace,
  open: openProp,
  onOpenChange,
}: {
  trigger: ReactNode
  projectId: number
  column: TimelineColumn
  cueIds: number[]
  timeline: StackTimeline
  deskTargets: readonly CueTarget[]
  targetName: (target: CueTarget) => string
  cues: (cueIds: readonly number[]) => string
  onReplace: (op: TimelineEditOp, label: string) => void
  /** Given, the popover is the host's to open — the context menu opens it too (D17). */
  open?: boolean
  onOpenChange?: (open: boolean) => void
}) {
  const [ownOpen, setOwnOpen] = useState(false)
  const open = openProp ?? ownOpen
  const setOpen = onOpenChange ?? setOwnOpen
  const { data: looks } = useLookListQuery({ projectId }, { skip: !open })
  const { data: palettes } = usePaletteListQuery({ projectId }, { skip: !open })
  const records = useMemo<RecordChoice[]>(
    () => [
      ...(palettes ?? []).map((p) => ({ kind: 'PALETTE' as const, id: p.id, name: p.name, generic: p.isGeneric })),
      ...(looks ?? []).map((l) => ({ kind: 'LOOK' as const, id: l.id, name: l.name, generic: false })),
    ],
    [looks, palettes],
  )
  const [record, setRecord] = useState<string>('')
  const [targetKey, setTargetKey] = useState<string | null>(null)
  const [keepSettings, setKeepSettings] = useState(true)
  // The host keeps this mounted between uses, so each opening, and each column, starts afresh.
  const subject = open ? column.id : null
  const [chosenFor, setChosenFor] = useState(subject)
  if (subject !== chosenFor) {
    setChosenFor(subject)
    setRecord('')
    setTargetKey(null)
    setKeepSettings(true)
  }
  const targets = useMemo(() => {
    const out = new Map<string, CueTarget | null>([['*', null]])
    if (column.target) out.set(`${column.target.type}:${column.target.key}`, column.target)
    for (const t of deskTargets) out.set(`${t.type}:${t.key}`, t)
    return out
  }, [column.target, deskTargets])
  const chosen = records.find((r) => `${r.kind}:${r.id}` === record)
  /** A generic palette has no heads of its own, so it needs a target — the desk refuses it on none. */
  const needsTarget = chosen?.generic === true
  const defaultTarget = deskTargets[0] ?? column.target
  const keyed = targetKey ?? (defaultTarget ? `${defaultTarget.type}:${defaultTarget.key}` : '*')
  const chosenTargetKey = needsTarget && keyed === '*' ? ([...targets.keys()].find((k) => k !== '*') ?? '*') : keyed
  const from: TimelineCellRef = { source: { kind: column.kind === 'look' ? 'LOOK' : 'PALETTE', id: column.sourceId! }, target: cellTargetOf(column) }
  // A Look names no target: it lands whole (absolute-looks plan D1).
  const toLook = chosen?.kind === 'LOOK'
  const to: TimelineCellRef | null = chosen
    ? { source: { kind: chosen.kind, id: chosen.id }, target: toLook ? null : (targets.get(chosenTargetKey) ?? null) }
    : null
  const plan = to ? replacePlan(timeline.entries, cueIds, from, to) : null
  const same = to != null && to.source.kind === from.source.kind && to.source.id === from.source.id && (to.target?.key ?? null) === (from.target?.key ?? null)
  const count = plan == null ? 0 : plan.swaps.length + plan.holds.length
  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>{trigger}</PopoverTrigger>
      <PopoverContent className="w-80 space-y-3 p-3" data-timeline-replace>
        <div className="flex items-baseline justify-between">
          <b className="text-sm">Replace in {cues(cueIds)}</b>
          <span className="text-[11px] text-muted-foreground">{cueIds.length} cell{cueIds.length === 1 ? '' : 's'}</span>
        </div>
        <div className="text-xs text-muted-foreground">
          {column.name} · {column.sub} with
        </div>
        <div className="flex gap-2">
          <select
            aria-label="Replacement"
            className="h-8 min-w-0 flex-1 rounded-md border bg-background px-2 text-sm"
            value={record}
            onChange={(e) => setRecord(e.target.value)}
          >
            <option value="">Choose…</option>
            <optgroup label="Palettes">
              {records.filter((r) => r.kind === 'PALETTE').map((r) => (
                <option key={`PALETTE:${r.id}`} value={`PALETTE:${r.id}`}>{r.name}</option>
              ))}
            </optgroup>
            <optgroup label="Looks">
              {records.filter((r) => r.kind === 'LOOK').map((r) => (
                <option key={`LOOK:${r.id}`} value={`LOOK:${r.id}`}>{r.name}</option>
              ))}
            </optgroup>
          </select>
          {!toLook && (
            <select
              aria-label="Target"
              className="h-8 w-28 rounded-md border bg-background px-2 text-sm"
              value={chosenTargetKey}
              onChange={(e) => setTargetKey(e.target.value)}
            >
              {[...targets].filter(([key]) => !(needsTarget && key === '*')).map(([key, t]) => (
                <option key={key} value={key}>{t == null ? 'Own heads' : targetName(t)}</option>
              ))}
            </select>
          )}
        </div>
        <label className="flex items-center gap-2 text-xs">
          <input type="checkbox" checked={keepSettings} onChange={(e) => setKeepSettings(e.target.checked)} />
          Keep each layer&apos;s rank and settings
        </label>
        {plan != null && !same && (
          <p className="text-[11px] leading-snug text-muted-foreground" data-replace-readout>
            {plan.swaps.length > 0 && `${cues(plan.swaps)} swap ${column.name} for ${chosen?.name}${keepSettings ? ' in place' : ''}. `}
            {plan.holds.length > 0 && `${cues(plan.holds)} already hold${plan.holds.length === 1 ? 's' : ''} ${chosen?.name}, so ${column.name} comes off there. `}
            Nothing is sent to the stage.
          </p>
        )}
        <div className="flex justify-end gap-2">
          <Button variant="outline" size="sm" onClick={() => setOpen(false)}>Cancel</Button>
          <Button
            size="sm"
            disabled={to == null || same || count === 0 || (needsTarget && to.target == null)}
            title={needsTarget && to?.target == null ? `${chosen?.name} needs a target — select one on the desk` : undefined}
            onClick={() => {
              if (to == null) return
              onReplace({ op: 'replace', cueIds: [...new Set(cueIds)], from, to, keepSettings }, `${chosen?.name} for ${column.name}`)
              setOpen(false)
            }}
          >
            Replace {count > 0 ? count : ''}
          </Button>
        </div>
      </PopoverContent>
    </Popover>
  )
}

// ── Settings… ─────────────────────────────────────────────────────────────────────────────────────

const BLENDS: { value: string; label: string }[] = [
  { value: 'OVERRIDE', label: 'Replace' },
  { value: 'ADDITIVE', label: 'Add' },
  { value: 'MAX', label: 'Max' },
  { value: 'MIN', label: 'Min' },
  { value: 'MULTIPLY', label: 'Multiply' },
]

/**
 * *Settings…* (D11): the selected layers' own fields, as the cue editor's Looks tab draws them —
 * every change one request over every layer, and a field the layers disagree on reading *mixed*
 * until it is set.
 */
export function TimelineSettingsPopover({
  trigger,
  projectId,
  layers,
  cues,
  onWrite,
  open: openProp,
  onOpenChange,
}: {
  trigger: ReactNode
  projectId: number
  layers: { cueId: number; layer: TimelineLayer }[]
  cues: (cueIds: readonly number[]) => string
  onWrite: (ops: TimelineEditOp[], label: string) => void
  /** Given, the popover is the host's to open — the context menu opens it too (D17). */
  open?: boolean
  onOpenChange?: (open: boolean) => void
}) {
  const [ownOpen, setOwnOpen] = useState(false)
  const open = openProp ?? ownOpen
  const setOpen = onOpenChange ?? setOwnOpen
  const { data: masters } = useSpeedMasterListQuery({ projectId }, { skip: !open })
  const write = (fields: TimelineLayerFields, label: string) =>
    onWrite(layers.map(({ cueId, layer }) => ({ op: 'layerSettings' as const, cueId, layerId: layer.id, fields })), label)
  const value = <T,>(read: (l: TimelineLayer) => T) => sharedValue(layers.map(({ layer }) => read(layer)))
  const amount = value((l) => l.amount)
  const blend = value((l) => l.blendMode.toUpperCase())
  const mask = value((l) => l.attributeMask ?? null)
  const stomp = value((l) => l.stomp)
  const enabled = value((l) => l.enabled)
  const delay = value((l) => l.delayMs ?? null)
  const interval = value((l) => l.intervalMs ?? null)
  const random = value((l) => l.randomWindowMs ?? null)
  const speed = value((l) => l.speedMasterUuid)
  const rate = value((l) => l.rateSpeedMasterUuid)
  const first = layers[0]?.layer
  const sources = new Set(layers.map(({ layer }) => `${layer.source.kind}:${layer.source.id}`))
  const wide = layers.find(({ layer }) => layer.targets.length > 1)
  const title =
    layers.length === 1 && first ? `${cues([layers[0].cueId])} · ${first.source.name}` : `${layers.length} layers · ${cues(layers.map((l) => l.cueId))}`
  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>{trigger}</PopoverTrigger>
      <PopoverContent className="w-80 space-y-3 p-3" data-timeline-settings>
        <div className="flex items-baseline justify-between gap-2">
          <b className="truncate text-sm">{title}</b>
          {layers.length === 1 && first?.rank != null && <span className="shrink-0 text-[11px] text-muted-foreground">rank {first.rank}</span>}
        </div>
        <SettingRow label="Enabled">
          <SegmentButtons
            value={enabled === 'mixed' ? null : enabled ? 'on' : 'off'}
            options={[{ value: 'on', label: 'On' }, { value: 'off', label: 'Off' }]}
            onChange={(v) => write({ enabled: v === 'on' }, v === 'on' ? 'Enabled' : 'Disabled')}
          />
        </SettingRow>
        <SettingRow label="Amount">
          <CommitNumber
            label="Amount"
            unit="%"
            value={amount === 'mixed' || amount == null ? null : Math.round(amount * 100)}
            mixed={amount === 'mixed'}
            min={0}
            max={100}
            onCommit={(n) => n != null && write({ amount: n / 100 }, `Amount ${n}%`)}
          />
        </SettingRow>
        <SettingRow label="Blend">
          <SegmentButtons
            value={blend === 'mixed' || blend == null ? null : blend}
            options={BLENDS}
            onChange={(v) => write({ blendMode: v }, `Blend ${BLENDS.find((b) => b.value === v)?.label}`)}
          />
        </SettingRow>
        <SettingRow label="Mask">
          <TimelineMaskField key={mask === 'mixed' ? 'mixed' : 'shared'} mask={mask ?? null} onWrite={(attributeMask) => write({ attributeMask }, 'Mask')} />
        </SettingRow>
        <SettingRow label="Stomp">
          <SegmentButtons
            value={stomp === 'mixed' ? null : stomp ? 'on' : 'off'}
            options={[{ value: 'off', label: 'Off' }, { value: 'on', label: 'Stomp' }]}
            onChange={(v) => write({ stomp: v === 'on' }, v === 'on' ? 'Stomp on' : 'Stomp off')}
          />
        </SettingRow>
        <SettingRow label="Timing">
          <div className="grid grid-cols-3 gap-1">
            <CommitNumber label="Delay" unit="ms" value={delay === 'mixed' ? null : (delay ?? null)} mixed={delay === 'mixed'} min={0} nullable onCommit={(n) => write({ delayMs: n }, 'Delay')} />
            <CommitNumber label="Every" unit="ms" value={interval === 'mixed' ? null : (interval ?? null)} mixed={interval === 'mixed'} min={0} nullable onCommit={(n) => write({ intervalMs: n }, 'Interval')} />
            <CommitNumber label="Random" unit="ms" value={random === 'mixed' ? null : (random ?? null)} mixed={random === 'mixed'} min={0} nullable onCommit={(n) => write({ randomWindowMs: n }, 'Random window')} />
          </div>
        </SettingRow>
        <SettingRow label="Masters">
          <div className="grid grid-cols-2 gap-1">
            {(
              [
                ['Speed', speed, 'speedMasterUuid'],
                ['Rate', rate, 'rateSpeedMasterUuid'],
              ] as const
            ).map(([label, current, field]) => (
              <select
                key={field}
                aria-label={`${label} master`}
                className="h-7 rounded-md border bg-background px-1 text-xs"
                value={current === 'mixed' ? 'mixed' : (current ?? '')}
                onChange={(e) => e.target.value !== 'mixed' && write({ [field]: e.target.value || null }, `${label} master`)}
              >
                {current === 'mixed' && <option value="mixed">{label} · mixed</option>}
                <option value="">{label} · none</option>
                {(masters ?? []).map((m) => (
                  <option key={m.uuid} value={m.uuid}>{label} · M{m.masterIndex}</option>
                ))}
              </select>
            ))}
          </div>
        </SettingRow>
        {wide && (
          <p className="text-[11px] text-muted-foreground">
            {wide.layer.source.name}&apos;s layer covers {wide.layer.targets.length} targets — one write changes every cell it covers.
          </p>
        )}
        <p className="text-[11px] text-muted-foreground">Writes the cue and sends nothing to the stage.</p>
        {sources.size === 1 && first && <OpenSourceButton projectId={projectId} source={first.source} />}
      </PopoverContent>
    </Popover>
  )
}

/**
 * The layers' mask in the shared picker. Where they agree it is the layer popover's
 * `LayerMaskPicker`, through `useMaskDraft`. Where they differ it says so and starts on *All
 * attributes*: the first choice that is a mask — every attribute, or a narrowing — is written to
 * every layer, and the picker then reads as one mask.
 */
function TimelineMaskField({ mask, onWrite }: { mask: string | null | 'mixed'; onWrite: (attributeMask: string | null) => void }) {
  return mask === 'mixed' ? <MixedMask onWrite={onWrite} /> : <SharedMask mask={mask} onWrite={onWrite} />
}

function SharedMask({ mask, onWrite }: { mask: string | null; onWrite: (attributeMask: string | null) => void }) {
  const stored = parseAttributeMask(mask)
  const [draft, setDraft] = useMaskDraft(stored.length > 0 ? stored : null, (families) => onWrite(serializeAttributeMask(families ?? [])))
  return <MaskToggles value={draft} onChange={setDraft} />
}

function MixedMask({ onWrite }: { onWrite: (attributeMask: string | null) => void }) {
  const [draft, setDraft] = useState<MaskValue>(null)
  return (
    <div className="space-y-1">
      <p className="text-[11px] text-muted-foreground">The layers&apos; masks differ — a choice here sets every one.</p>
      <MaskToggles
        value={draft}
        onChange={(next) => {
          setDraft(next)
          if (maskIsEmpty(next) || (next != null && maskToWire(next) == null)) return
          onWrite(serializeAttributeMask(next ?? []))
        }}
      />
    </div>
  )
}

/** *Open Look* / *Open palette*: the library, on the record's editor. Mounted only in the open popover. */
function OpenSourceButton({ projectId, source }: { projectId: number; source: TimelineLayer['source'] }) {
  const navigate = useNavigate()
  const look = source.kind === 'LOOK'
  return (
    <div className="flex justify-end">
      <Button variant="ghost" size="sm" onClick={() => navigate(`/projects/${projectId}/${look ? 'looks' : 'palettes'}?edit=${source.id}`)}>
        Open {look ? 'Look' : 'palette'}
      </Button>
    </div>
  )
}

function SettingRow({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="grid grid-cols-[64px_1fr] items-center gap-2">
      <EditorLabel>{label}</EditorLabel>
      <div className="min-w-0">{children}</div>
    </div>
  )
}

function SegmentButtons({
  value,
  options,
  onChange,
}: {
  value: string | null
  options: readonly { value: string; label: string }[]
  onChange: (value: string) => void
}) {
  return (
    <div className="flex flex-wrap gap-1">
      {options.map((option) => (
        <button
          key={option.value}
          type="button"
          aria-pressed={value === option.value}
          className={cn(
            'rounded border px-1.5 py-0.5 text-[11px]',
            value === option.value ? 'bg-muted font-semibold' : 'text-muted-foreground',
            value == null && 'border-dashed',
          )}
          onClick={() => value !== option.value && onChange(option.value)}
        >
          {option.label}
        </button>
      ))}
    </div>
  )
}

/** A number committed on Enter or blur — never per keystroke, so a typed value is one request. */
function CommitNumber({
  label,
  unit,
  value,
  mixed,
  min,
  max,
  nullable,
  onCommit,
}: {
  label: string
  unit: string
  value: number | null
  mixed: boolean
  min?: number
  max?: number
  nullable?: boolean
  onCommit: (value: number | null) => void
}) {
  const [draft, setDraft] = useState<string | null>(null)
  const commit = () => {
    if (draft == null) return
    const text = draft.trim()
    setDraft(null)
    if (text === '') {
      if (nullable && value != null) onCommit(null)
      return
    }
    const n = Number(text)
    if (!Number.isFinite(n) || (min != null && n < min) || (max != null && n > max)) return
    if (n !== value) onCommit(Math.round(n))
  }
  return (
    <span className="relative block">
      <Input
        aria-label={label}
        className="h-7 pr-6 text-xs"
        inputMode="numeric"
        placeholder={mixed ? 'mixed' : nullable ? label : ''}
        value={draft ?? (value == null ? '' : String(value))}
        onChange={(e) => setDraft(e.target.value)}
        onBlur={commit}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            e.preventDefault()
            commit()
          }
          if (e.key === 'Escape') setDraft(null)
        }}
      />
      <span className="pointer-events-none absolute inset-y-0 right-1.5 flex items-center text-[10px] text-muted-foreground">{unit}</span>
    </span>
  )
}

// ── A scenery cell ────────────────────────────────────────────────────────────────────────────────

/**
 * A scenery cell's popover (D9): the element's states for its kind and the cue's transition, each a
 * write of the cue's change, and *Clear change*, which hands the cue back to tracking.
 */
export function TimelineSceneryPopover({
  anchor,
  element,
  cueLabel,
  state,
  tracked,
  transitionMs,
  onClose,
  onSet,
  onClear,
}: {
  anchor: () => Element | null
  element: StageElementDto
  cueLabel: string
  state: SceneryState | null
  tracked: SceneryState | null
  transitionMs: number | null
  onClose: () => void
  onSet: (state: SceneryState, transitionMs: number | null) => void
  onClear: () => void
}) {
  const anchorRef = useRef<{ getBoundingClientRect(): DOMRect } | null>(null)
  anchorRef.current = { getBoundingClientRect: () => anchor()?.getBoundingClientRect() ?? new DOMRect() }
  const shown = shownSceneryState(element, tracked ?? undefined, state ?? undefined)
  return (
    <EditorSurface
      open
      onOpenChange={(open) => !open && onClose()}
      title={`${element.name} in ${cueLabel}`}
      align="center"
      anchorRef={anchorRef}
      contentClassName="w-72 space-y-3 p-3"
    >
      <div className="space-y-3" data-timeline-scenery>
        <div className="text-sm font-semibold">
          {element.name} in {cueLabel} <span className="font-normal text-muted-foreground">{state ? 'change' : 'tracked'}</span>
        </div>
        <SceneryControl
          element={element}
          state={shown}
          commit="release"
          showLabel={false}
          onWrite={(patch) => onSet({ ...(state ?? {}), ...patch }, transitionMs)}
        />
        <div className="grid grid-cols-[64px_1fr] items-center gap-2">
          <EditorLabel>Over</EditorLabel>
          <CommitNumber
            label="Transition"
            unit="ms"
            value={transitionMs}
            mixed={false}
            min={0}
            nullable
            onCommit={(n) => onSet(state ?? shown, n)}
          />
        </div>
        <div className="flex justify-end">
          <Button variant="outline" size="sm" disabled={state == null} onClick={onClear}>
            <Trash2 className="size-3.5" />
            Clear change
          </Button>
        </div>
      </div>
    </EditorSurface>
  )
}

// ── An FX cell ────────────────────────────────────────────────────────────────────────────────────

/** A cue's FX's cycle in seconds at the tempo it runs at, its hover (fx-speed plan D2); undefined with no cycle. */
function cycleTimingOf(settings: Record<string, unknown>, secondsOf: ReturnType<typeof useCycleSeconds>): string | undefined {
  if (typeof settings.cycle !== 'number') return undefined
  const ownBpm = typeof settings.ownBpm === 'number' ? settings.ownBpm : null
  const beatMaster = typeof settings.speedMasterUuid === 'string' ? settings.speedMasterUuid : null
  const rateMaster = typeof settings.rateSpeedMasterUuid === 'string' ? settings.rateSpeedMasterUuid : null
  // As `fxCycleWords` reads them: a beat FX names its master or its Own tempo, a wall-clock one neither.
  const wallClock = ownBpm == null && beatMaster == null
  const cycleUnit = settings.cycleUnit === 'STEP' ? 'STEP' : null
  const timing = settings.timing === 'HEAD' ? 'HEAD' : null
  return secondsOf({ cycle: settings.cycle, wallClock, ownBpm, masterUuid: wallClock ? rateMaster : beatMaster, cycleUnit, timing })
}

/** One cue's FX settings as the run popover lists them, in the pad face's words: `½ beat · ↔ · 60 % · ADDITIVE`. */
export function fxSettingsWords(settings: Record<string, unknown>): string {
  const parts: string[] = []
  const cycle = fxCycleWords(settings)
  if (cycle != null) parts.push(cycle)
  parts.push(
    ...fxDynamicsParts({
      amount: typeof settings.amount === 'number' ? settings.amount : undefined,
      direction: typeof settings.direction === 'string' ? (settings.direction as FxDirection) : undefined,
    }),
  )
  if (typeof settings.blendMode === 'string' && settings.blendMode !== 'OVERRIDE') parts.push(settings.blendMode)
  if (typeof settings.runs === 'number') parts.push(runsWord(settings.runs))
  return parts.join(' · ')
}

/**
 * An FX cell's popover (§4.4, D7, D8): its run cue by cue with each cue's settings, ◆ where they
 * change, and *Break run at Qn*, *Join run above* and *Edit Qn's FX…* — each verb one request, and
 * one disabled with its reason where it would do nothing.
 */
export function TimelineFxRunPopover({
  anchor,
  column,
  run,
  entryId,
  cueLabel,
  cues,
  breakRun,
  joinRun,
  locked,
  onRefused,
  onClose,
  onSend,
  onEdit,
}: {
  anchor: () => Element | null
  column: TimelineColumn
  run: readonly FxRunCell[]
  entryId: number
  cueLabel: (cueId: number) => string
  cues: (cueIds: readonly number[]) => string
  breakRun: FxRunVerb
  joinRun: FxRunVerb
  locked: boolean
  onRefused?: () => void
  onClose: () => void
  onSend: (op: TimelineEditOp, label: string) => void
  onEdit: () => void
}) {
  const anchorRef = useRef<{ getBoundingClientRect(): DOMRect } | null>(null)
  anchorRef.current = { getBoundingClientRect: () => anchor()?.getBoundingClientRect() ?? new DOMRect() }
  const secondsOf = useCycleSeconds()
  const here = run.find((cell) => cell.entryId === entryId)
  const at = here == null ? '' : cueLabel(here.cueId)
  const keyed = here?.effect.runUuid != null
  const verb = (label: string, state: FxRunVerb, words: string) => (
    <Button
      variant="outline"
      size="sm"
      disabled={state.op == null || (locked && onRefused == null)}
      title={state.reason ?? (locked ? 'The show is locked — unlock to edit' : undefined)}
      data-timeline-run-verb={words}
      onClick={() => {
        if (state.op == null) return
        if (locked) return onRefused?.()
        onSend(state.op, words)
        onClose()
      }}
    >
      {label}
    </Button>
  )
  return (
    <EditorSurface
      open
      onOpenChange={(open) => !open && onClose()}
      title={`${column.name} in ${at}`}
      align="center"
      anchorRef={anchorRef}
      contentClassName="w-80 space-y-3 p-3"
    >
      <div className="space-y-3" data-timeline-fx-run>
        <div className="flex items-baseline gap-2">
          <span aria-hidden className="text-violet-300">∿</span>
          <b className="min-w-0 truncate text-sm">
            {column.name} · {column.sub}
          </b>
          <span className="ml-auto shrink-0 rounded border px-1.5 text-[10.5px] text-muted-foreground">
            {run.length > 1 ? `run ${cues(run.map((c) => c.cueId))}` : keyed ? 'a run of one' : 'in no run'}
          </span>
        </div>
        <ol className="space-y-0.5 text-xs" data-timeline-run-list>
          {run.map((cell, i) => (
            <li
              key={cell.entryId}
              className={cn('grid grid-cols-[44px_1fr_auto] items-baseline gap-2 rounded px-1 py-0.5', cell.entryId === entryId && 'bg-muted')}
            >
              <span className="font-mono">{cueLabel(cell.cueId)}</span>
              <span className="min-w-0 truncate" title={cycleTimingOf(cell.effect.settings, secondsOf)}>
                {i === 0 ? (
                  fxSettingsWords(cell.effect.settings)
                ) : cell.changed ? (
                  <b className="font-semibold text-violet-300">◆ {settingsChangeLabel(run[i - 1].effect.settings, cell.effect.settings) ?? fxSettingsWords(cell.effect.settings)}</b>
                ) : (
                  <span className="text-muted-foreground">same</span>
                )}
              </span>
              <span className="text-[10.5px] text-muted-foreground">{i === 0 ? 'starts' : cell.changed ? 'edited in place' : 'continues'}</span>
            </li>
          ))}
        </ol>
        <p className="text-[11px] leading-snug text-muted-foreground">
          {run.length > 1
            ? 'Each GO inside the run hands the running FX to the next cue with its phase kept; a ◆ is an edit in place at that GO.'
            : keyed
              ? 'A GO into the cue below hands it on only where that cue shares its run.'
              : 'In no run: its GO starts it afresh. Join run above to continue it from the cue above.'}
        </p>
        <div className="flex flex-wrap items-center gap-2">
          {verb(`Break run at ${at}`, breakRun, 'Run broken')}
          {verb('Join run above', joinRun, 'Run joined')}
          <span className="flex-1" />
          <Button
            variant="ghost"
            size="sm"
            onClick={() => {
              onEdit()
              onClose()
            }}
          >
            Edit {at}&apos;s FX…
          </Button>
        </div>
      </div>
    </EditorSurface>
  )
}

// ── + Column ──────────────────────────────────────────────────────────────────────────────────────

/**
 * *+ Column* (D11): searches the Looks and palettes; a palette takes the desk selection's first
 * target unless another is picked, and a Look none — it lands whole (absolute-looks plan D1). The
 * column is this window's until one of its cells is filled, after which it is derived like any other.
 */
export function TimelineAddColumn({
  projectId,
  deskTargets,
  targetName,
  onAdd,
  rigTargets = [],
  rigTaken,
  onAddRig,
}: {
  projectId: number
  deskTargets: readonly CueTarget[]
  targetName: (target: CueTarget) => string
  onAdd: (column: StoredExtraColumn) => void
  /** The rig's fixtures and groups, each a rig column it can add (timeline-rig plan D5). */
  rigTargets?: readonly CueTarget[]
  /** `type:key` of the targets that are rig columns already. */
  rigTaken?: ReadonlySet<string>
  onAddRig?: (target: CueTarget) => void
}) {
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [targetKey, setTargetKey] = useState<string | null>(null)
  const { data: looks } = useLookListQuery({ projectId }, { skip: !open })
  const { data: palettes } = usePaletteListQuery({ projectId }, { skip: !open })
  const { data: library } = useFxLibraryQuery(undefined, { skip: !open })
  const targets = useMemo(() => new Map<string, CueTarget>(deskTargets.map((t) => [`${t.type}:${t.key}`, t])), [deskTargets])
  const q = query.trim().toLowerCase()
  const matches = (name: string) => q === '' || name.toLowerCase().includes(q)
  const picked = targetKey == null ? undefined : targetKey === '*' ? null : (targets.get(targetKey) ?? null)
  const paletteTarget = picked === undefined ? (deskTargets[0] ?? null) : picked
  const add = (column: StoredExtraColumn) => {
    onAdd(column)
    setOpen(false)
    setQuery('')
  }
  const addRig = (target: CueTarget) => {
    onAddRig?.(target)
    setOpen(false)
    setQuery('')
  }
  const rigGroup = (type: CueTarget['type']) =>
    rigTargets
      .filter((t) => t.type === type && (matches(targetName(t)) || matches(t.key)))
      .map((t) => {
        const taken = rigTaken?.has(`${t.type}:${t.key}`) ?? false
        return (
          <ListItem
            key={`${t.type}-${t.key}`}
            label={targetName(t)}
            sub={taken ? 'a column already' : type === 'group' ? 'Group' : 'Fixture'}
            disabled={taken}
            disabledTitle={`${targetName(t)} is a column already`}
            onPick={() => addRig(t)}
          />
        )
      })
  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <Button variant="outline" size="sm" className="h-7 shrink-0 gap-1.5 px-2 text-xs" data-timeline-add-column>
          <Plus className="size-3.5" />
          Column
        </Button>
      </PopoverTrigger>
      <PopoverContent className="w-72 space-y-2 p-2">
        <Input
          aria-label={onAddRig ? 'Find a Look, palette, FX, fixture or group' : 'Find a Look, palette or FX'}
          placeholder={onAddRig ? 'Find a Look, palette, FX, fixture or group' : 'Find a Look, palette or FX'}
          className="h-8 text-sm"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          autoFocus
        />
        <select
          aria-label="On"
          className="h-7 w-full rounded-md border bg-background px-2 text-xs"
          value={targetKey ?? (deskTargets[0] ? `${deskTargets[0].type}:${deskTargets[0].key}` : '*')}
          onChange={(e) => setTargetKey(e.target.value)}
        >
          <option value="*">Own heads</option>
          {deskTargets.map((t) => (
            <option key={`${t.type}:${t.key}`} value={`${t.type}:${t.key}`}>{targetName(t)}, the selection</option>
          ))}
        </select>
        <div className="max-h-64 space-y-2 overflow-y-auto">
          <ListGroup label="Looks">
            {(looks ?? []).filter((l) => matches(l.name)).map((l) => (
              <ListItem
                key={`look-${l.id}`}
                label={l.name}
                sub="Look"
                onPick={() => add({ kind: 'look', sourceId: l.id, name: l.name, target: null, families: l.families })}
              />
            ))}
          </ListGroup>
          <ListGroup label="Palettes">
            {(palettes ?? []).filter((p) => matches(p.name)).map((p) => (
              <ListItem
                key={`palette-${p.id}`}
                label={p.name}
                sub={paletteTarget == null ? (p.isGeneric ? 'needs a selection' : 'own heads') : targetName(paletteTarget)}
                disabled={paletteTarget == null && p.isGeneric}
                onPick={() => add({ kind: 'palette', sourceId: p.id, name: p.name, target: paletteTarget, families: p.family ? [p.family] : [] })}
              />
            ))}
          </ListGroup>
          <ListGroup label="FX">
            {(library ?? []).filter((fx) => matches(fx.name)).map((fx) => {
              const family = attributeFamilyForFxFamily(fx.family)
              return (
                <ListItem
                  key={`fx-${fx.name}`}
                  label={fx.name}
                  sub={paletteTarget == null ? 'needs a selection' : targetName(paletteTarget)}
                  disabled={paletteTarget == null}
                  disabledTitle={`${fx.name} needs a fixture or group — select one on the desk`}
                  onPick={() =>
                    paletteTarget != null &&
                    add({ kind: 'fx', sourceId: 0, fxType: fx.name, name: fx.name, target: paletteTarget, families: family ? [family] : [] })
                  }
                />
              )
            })}
          </ListGroup>
          {onAddRig && (
            <>
              <ListGroup label="Fixtures">{rigGroup('fixture')}</ListGroup>
              <ListGroup label="Groups">{rigGroup('group')}</ListGroup>
            </>
          )}
        </div>
      </PopoverContent>
    </Popover>
  )
}

function ListGroup({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <EditorLabel>{label}</EditorLabel>
      <div className="mt-1 flex flex-col">{children}</div>
    </div>
  )
}

function ListItem({
  label,
  sub,
  disabled,
  disabledTitle,
  onPick,
}: {
  label: string
  sub: string
  disabled?: boolean
  disabledTitle?: string
  onPick: () => void
}) {
  return (
    <button
      type="button"
      disabled={disabled}
      title={disabled ? (disabledTitle ?? `${label} has no heads of its own — select a target on the desk`) : undefined}
      className="flex items-baseline justify-between gap-2 rounded px-1.5 py-1 text-left text-sm hover:bg-muted disabled:opacity-50 disabled:hover:bg-transparent"
      onClick={onPick}
    >
      <span className="truncate">{label}</span>
      <span className="shrink-0 text-[10px] text-muted-foreground">{sub}</span>
    </button>
  )
}

/**
 * The ⌘D, ⌘C, ⌘X and ⌘V keys over the Timeline, and Esc while a cut is waiting ([onEscape]),
 * standing aside for a field, a dialog or a key region.
 */
export function useTimelineCommandKeys({
  onFillDown,
  onCopy,
  onCut,
  onPaste,
  onEscape,
  guarded,
}: {
  onFillDown: () => boolean
  onCopy: () => boolean
  onCut: () => boolean
  onPaste: () => boolean
  /** Esc: answers whether it did anything. It never claims the key, so the selection clears as well. */
  onEscape: () => boolean
  guarded: (e: KeyboardEvent) => boolean
}) {
  const ref = useRef({ onFillDown, onCopy, onCut, onPaste, onEscape, guarded })
  ref.current = { onFillDown, onCopy, onCut, onPaste, onEscape, guarded }
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        if (!e.defaultPrevented && !ref.current.guarded(e)) ref.current.onEscape()
        return
      }
      if (!(e.metaKey || e.ctrlKey) || e.altKey || e.shiftKey) return
      const key = e.key.toLowerCase()
      const handler = { d: ref.current.onFillDown, c: ref.current.onCopy, x: ref.current.onCut, v: ref.current.onPaste }[key]
      if (handler == null) return
      if (e.defaultPrevented || ref.current.guarded(e)) return
      if ((key === 'c' || key === 'x') && window.getSelection()?.isCollapsed === false) return
      const claimed = handler()
      if (claimed) e.preventDefault()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [])
}

