import { memo, useEffect, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent, type MouseEvent, type PointerEvent, type RefObject } from 'react'
import { useSelector } from 'react-redux'
import { Loader2, TriangleAlert } from 'lucide-react'
import { toast } from 'sonner'
import { InlineEditField } from '@/components/InlineEditField'
import { useCueActionDialogs } from '@/components/runner/cueActionDialogs'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { useAnimatedProgress } from '@/hooks/useAnimatedProgress'
import { usePhone } from '@/hooks/usePhone'
import { cueField, useSentValue } from '@/hooks/useSentValue'
import { cn } from '@/lib/utils'
import type { EasingCurve } from '@/lib/easing'
import type { TransitionLaneEdit, TransitionShape } from '@/api/stackTimelineApi'
import {
  drawnWith,
  editsOf,
  isEditable,
  isSameLane,
  linesOf,
  movedBy,
  parseStretch,
  snapped,
  withEdits,
  type BarPart,
  type LaneFields,
} from '@/lib/transition/edit'
import { changesInFull, laneRowsOf, type LaneRow } from '@/lib/transition/rows'
import { TRANSITION_SHAPES } from '@/lib/transition/shapes'
import {
  barOf,
  changeAt,
  cssOf,
  endOf,
  endsOf,
  fadeWords,
  gradientOf,
  KIND_COLOUR,
  KIND_LABEL,
  percentOf,
  rampPoints,
  scaleOf,
  secondsOf,
  spanOf,
  storedTimes,
  stepsDrawn,
  ticksOf,
  timesAt,
  valueOver,
  type TimeScale,
} from '@/lib/transition/transition'
import { isCueRow } from '@/api/cueStacksApi'
import type { Cue, TransitionLane } from '@/api/cuesApi'
import type { CueTransition, TransitionChange } from '@/api/transitionApi'
import { useCueTransitionQuery, useProjectCueStackListQuery } from '@/store/cueStacks'
import { selectStackRunner, type runnerSlice } from '@/store/runnerSlice'
import { useStageElementListQuery } from '@/store/stageElements'
import { useRefusedEditKeys } from './editorIsolation'
import { laneName, LaneReadOut, TransitionLaneFields } from './TransitionLaneFields'
import { TransitionPlayback } from './TransitionPlayback'
import { TransitionShapes } from './TransitionShapes'
import { useStageFrames, useStagePlayhead } from './useStagePlayhead'
import { useTransitionEdits } from './useTransitionEdits'

/** Why the tab takes no edit, and what lifts it. */
interface EditGate {
  readOnlyReason: string | null
  /** The editor's root, which the keys pressed in it belong to. */
  region: RefObject<HTMLElement | null>
  /** Lifts the show's lock, where that is what refuses. */
  onRequestUnlock?: () => void
}

/**
 * The cue editor's *Transition* tab: what a GO to this cue does and when, time across and lanes down,
 * from the cue above or any other of the stack. It reads the desk's own plan of the GO, so it agrees with
 * the stage.
 *
 * A bar is solid where a lane of exactly that sets its times, and dashed where it takes a wider lane's or the
 * cue's. Dragging one, or typing under it, gives it times of its own: drawn at once over the desk's read
 * ([drawnWith]) and written once, as the gesture ends. The playhead reads each lane at a time, and follows a GO
 * while this transition is the one running, *Play*, and, where *Show on stage* is lit, the Stage view follows it.
 */
export function CueTransitionTab({ cue, projectId, ...gate }: { cue: Cue; projectId: number } & EditGate) {
  const stackId = cue.cueStackId
  const entryId = cue.entryId
  if (stackId == null || entryId == null) return <StoredLanes cue={cue} />
  return <StackTransition key={entryId} projectId={projectId} stackId={stackId} entryId={entryId} cue={cue} gate={gate} />
}

const ABOVE = 'above'

function StackTransition({ projectId, stackId, entryId, cue, gate }: { projectId: number; stackId: number; entryId: number; cue: Cue; gate: EditGate }) {
  const { data: stacks } = useProjectCueStackListQuery(projectId)
  const stack = stacks?.find((s) => s.id === stackId)
  const cues = useMemo(() => (stack?.cues ?? []).filter(isCueRow), [stack])
  const [chosen, setChosen] = useState<number | null>(null)
  const fromEntryId = cues.some((c) => c.entryId === chosen) ? chosen : null
  const { currentData: read, isError } = useCueTransitionQuery({ projectId, stackId, entryId, fromEntryId })

  const at = cues.findIndex((c) => c.entryId === entryId)
  const above = at > 0 ? cues[at - 1] : stack?.loop && cues.length > 1 ? cues.at(-1) : undefined
  const nameOf = (c: (typeof cues)[number]) => (c.cueNumber ? `Q${c.cueNumber} ${c.name}` : c.name)

  return (
    <div className="space-y-2" data-cue-transition={entryId}>
      <div className="flex items-center gap-2 text-xs">
        <span className="text-muted-foreground">From</span>
        <Select value={fromEntryId == null ? ABOVE : String(fromEntryId)} onValueChange={(v) => setChosen(v === ABOVE ? null : Number(v))}>
          <SelectTrigger size="sm" aria-label="From cue" className="h-7 max-w-[20rem] text-xs data-[size=sm]:h-7">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value={ABOVE}>{above == null ? 'Nothing, as the first cue' : `${nameOf(above)} · ${at > 0 ? 'the cue above' : 'the last cue'}`}</SelectItem>
            {cues
              .filter((c) => c.entryId !== entryId)
              .map((c) => (
                <SelectItem key={c.entryId} value={String(c.entryId)}>
                  {nameOf(c)}
                </SelectItem>
              ))}
          </SelectContent>
        </Select>
      </div>
      {read != null ? (
        <Lanes read={read} projectId={projectId} stackId={stackId} fromEntryId={fromEntryId} cue={cue} gate={gate} />
      ) : isError ? (
        <p className="text-xs text-muted-foreground">The desk could not read this transition.</p>
      ) : (
        <Loader2 className="size-4 animate-spin text-muted-foreground" aria-label="Loading the transition" />
      )}
    </div>
  )
}

/** How far into this transition the desk is, null while it is not the one running, and whether it has run to its end. */
function useRunning(stackId: number, { cueId, entryId, lengthMs }: { cueId: number; entryId: number; lengthMs?: number | null }): { ms: number | null; finished: boolean } {
  const fade = useSelector((state: { runner: ReturnType<typeof runnerSlice.getInitialState> }) => {
    const runner = selectStackRunner(state, stackId)
    const fade = runner.serverFade
    if (fade == null || fade.cueId !== cueId || runner.serverActiveCueId !== cueId) return null
    // A GO from another cue than the one drawn takes another time, unless its lanes do the same.
    return (fade.entryId == null || fade.entryId === entryId) && fade.durationMs === lengthMs ? fade : null
  })
  const progress = useAnimatedProgress(fade)
  if (fade == null || progress == null) return { ms: null, finished: false }
  return progress >= 1 ? { ms: null, finished: true } : { ms: progress * fade.durationMs, finished: false }
}

const TRACK = 'relative min-w-0 self-stretch overflow-hidden rounded-[3px] bg-black/[0.06] dark:bg-white/[0.04]'
const ROW = 'grid min-h-7 grid-cols-[var(--lane-label)_minmax(0,1fr)_var(--lane-value)] items-center gap-x-2'
/** Over the tracks' column and no other. */
const OVER_TRACKS = 'pointer-events-none absolute inset-y-0 left-[calc(var(--lane-label)+0.5rem)] right-[calc(var(--lane-value)+0.5rem)]'

/** A drag or a held key, from its start to its one write. The read it began over is drawn until then, so no other window's edit moves a bar under it. */
interface Gesture {
  by: 'drag' | 'keys'
  part: BarPart
  read: CueTransition
  rows: readonly LaneRow[]
  lanes: readonly TransitionLane[]
  scale: TimeScale
  selected: ReadonlySet<string>
  /** How far a held key has gone. */
  byMs: number
  edits: TransitionLaneEdit[]
}

/** A press on a bar, not yet a drag. */
interface Hold {
  pointerId: number
  row: LaneRow
  part: BarPart
  x: number
  width: number
  /** One of several was pressed, so a press that drags nothing leaves it alone selected. */
  oneOfMany: boolean
}

const DRAG_STARTS_PX = 3
const SNAP_PX = 6

/** [selected], or [id] alone where it is not one of them. */
const selectionWith = (selected: ReadonlySet<string>, id: string): ReadonlySet<string> => (selected.has(id) ? selected : new Set([id]))

function Lanes({ read: answered, projectId, stackId, fromEntryId, cue, gate }: { read: CueTransition; projectId: number; stackId: number; fromEntryId: number | null; cue: Cue; gate: EditGate }) {
  const { readOnlyReason, region, onRequestUnlock } = gate
  const phone = usePhone()
  const door = useTransitionEdits(projectId, stackId, cue)
  const { value: fadeMs } = useSentValue(cueField(projectId, cue.id, 'fade'), cue.fadeDurationMs ?? null, cue.writesHeld)
  const { value: curve } = useSentValue(cueField(projectId, cue.id, 'curve'), cue.fadeCurve, cue.writesHeld)
  const readOnly = readOnlyReason != null
  const unlock = useRefusedEditKeys({ region, readOnly, onRequestUnlock })
  const { openUnlock, openCopyTiming, local: dialogs } = useCueActionDialogs()
  const refuse = () => {
    if (onRequestUnlock != null) openUnlock(onRequestUnlock)
    else toast.error(readOnlyReason, { id: 'transition-read-only' })
  }

  const [gesture, drawGesture] = useState<Gesture | null>(null)
  // A release can come before the last move of its drag is drawn, so what is held is read from here.
  const held = useRef<Gesture | null>(null)
  const setGesture = (next: Gesture | null) => {
    held.current = next
    drawGesture(next)
  }
  const hold = useRef<Hold | null>(null)
  const { data: elements } = useStageElementListQuery(projectId, { skip: answered.scenery.length === 0 })
  const byUuid = useMemo(() => new Map((elements ?? []).map((e) => [e.uuid, e])), [elements])
  const read = useMemo(() => {
    const over = { fadeMs: fadeMs ?? 0, curve: curve as EasingCurve }
    return gesture == null ? drawnWith(answered, door.lanes, over) : drawnWith(gesture.read, withEdits(gesture.lanes, gesture.edits), gesture.read)
  }, [answered, curve, door.lanes, fadeMs, gesture])
  const rows = useMemo(() => laneRowsOf(read, byUuid), [byUuid, read])
  const frames = useStageFrames({ projectId, stackId, entryId: answered.entryId, fromEntryId, rigLoaded: answered.rigLoaded })
  // What else is on stage can make a GO now, which the frames are of, longer than the read.
  const framesMs = frames?.lengthMs ?? 0
  const drawn = useMemo(() => scaleOf([...endsOf(read), framesMs]), [framesMs, read])
  const scale = gesture != null && drawn.spanMs < gesture.scale.spanMs ? gesture.scale : drawn

  const [picked, setPicked] = useState<ReadonlySet<string>>(new Set())
  const selected = rows.filter((r) => picked.has(r.id))
  const editable = selected.filter(isEditable)
  const canEdit = !readOnly && !door.stretching && !door.shaping

  const nameOf = (chosen: readonly LaneRow[]) => (chosen.length === 1 ? laneName(chosen[0]) : `${chosen.length} lanes`)
  const startGesture = (by: Gesture['by'], part: BarPart, chosen: ReadonlySet<string>): Gesture => ({ by, part, read, rows, lanes: door.lanes, scale, selected: chosen, byMs: 0, edits: [] })
  const ownLanes = (chosen: readonly LaneRow[]) =>
    chosen.filter(isEditable).flatMap(({ kind, target }) => (door.lanes.some((lane) => isSameLane(lane, { kind, target })) ? [{ kind, target }] : []))
  const finish = (write: boolean) => {
    const gesture = held.current
    if (gesture == null) return
    if (gesture.by === 'drag') hold.current = null
    setGesture(null)
    if (!write || !canEdit) return
    const isMoved = gesture.edits.some((edit) => {
      const row = gesture.rows.find((r) => isEditable(r) && isSameLane({ kind: r.kind, target: r.target }, edit))
      return row != null && ((edit.startMs != null && edit.startMs !== row.times.startMs) || (edit.timeMs != null && edit.timeMs !== row.times.timeMs))
    })
    if (!isMoved) return
    const series = gesture.by === 'keys' ? `${gesture.part}|${[...gesture.selected].join()}` : undefined
    door.set(nameOf(gesture.rows.filter((r) => gesture.selected.has(r.id))), gesture.edits, { series })
  }
  // A gesture still held would be written after these, and over them.
  const setFields = (fields: LaneFields) => {
    finish(true)
    door.set(nameOf(editable), editsOf(rows, picked, () => fields), { typed: true })
  }
  const clear = (chosen: readonly LaneRow[]) => {
    finish(false)
    door.clear(nameOf(chosen), ownLanes(chosen))
  }
  const stretch = (toMs: number) => {
    finish(true)
    door.stretch(toMs, answered.fromEntryId ?? null)
  }
  const startFrom = (shape: TransitionShape | null) => {
    finish(false)
    // The show can lock while the confirm is open.
    if (readOnly) return refuse()
    if (!canEdit) return
    if (shape == null) door.clearAll()
    else door.shape(shape, TRANSITION_SHAPES.find((s) => s.shape === shape)!.label)
  }
  const copyTiming = () => {
    finish(true)
    openCopyTiming({ projectId, cues: [{ cueId: cue.id, name: cue.name, cueNumber: cue.cueNumber ?? null, stackId }] })
  }
  // A key held as the tab goes has still moved its lane; a bar held then is let go where it was.
  const leaving = useRef<(() => void) | null>(null)
  useLayoutEffect(() => {
    leaving.current = gesture?.by === 'keys' ? () => finish(true) : null
  })
  useEffect(() => () => leaving.current?.(), [])

  // ─── The pointer ───────────────────────────────────────────────────────────

  const pick = (id: string, add: boolean) =>
    setPicked((was) => {
      if (!add) return new Set([id])
      const next = new Set(was)
      if (!next.delete(id)) next.add(id)
      return next
    })
  const isAdding = (e: MouseEvent) => e.shiftKey || e.metaKey || e.ctrlKey

  const onPointerDown = (e: PointerEvent<HTMLDivElement>) => {
    const target = e.target as Element
    const bar = target.closest<HTMLElement>('[data-lane-bar]')
    const row = rows.find((r) => r.id === bar?.closest<HTMLElement>('[data-lane]')?.dataset.lane)
    if (bar == null || row == null || e.button !== 0 || held.current != null) return
    if (isAdding(e)) return pick(row.id, true)
    const chosen = selectionWith(picked, row.id)
    setPicked(chosen)
    if (phone || !isEditable(row)) return
    bar.setPointerCapture?.(e.pointerId)
    hold.current = {
      pointerId: e.pointerId,
      row,
      part: (target.closest<HTMLElement>('[data-bar-edge]')?.dataset.barEdge as BarPart | undefined) ?? 'move',
      x: e.clientX,
      width: bar.parentElement!.getBoundingClientRect().width,
      oneOfMany: chosen.size > 1,
    }
  }
  const onPointerMove = (e: PointerEvent<HTMLDivElement>) => {
    const press = hold.current
    if (press == null || e.pointerId !== press.pointerId || press.width === 0) return
    const px = e.clientX - press.x
    if (held.current == null) {
      if (Math.abs(px) < DRAG_STARTS_PX) return
      if (!canEdit) {
        hold.current = null
        if (readOnly) refuse()
        return
      }
    }
    const now = held.current ?? startGesture('drag', press.part, picked)
    // By the scale it began on: a track that grows under the pointer would run away with the bar.
    const msPerPx = now.scale.spanMs / press.width
    const byMs = snapped(press.row, now.part, px * msPerPx, linesOf(now.rows, now.selected, now.read), SNAP_PX * msPerPx, e.altKey)
    setGesture({ ...now, edits: editsOf(now.rows, now.selected, (row) => movedBy(row, now.part, byMs)) })
  }
  const onPointerUp = (e: PointerEvent<HTMLDivElement>) => {
    const press = hold.current
    if (press == null || e.pointerId !== press.pointerId) return
    hold.current = null
    if (held.current != null) finish(true)
    else if (press.oneOfMany) pick(press.row.id, false)
  }
  const onPointerCancel = () => {
    hold.current = null
    if (held.current?.by === 'drag') finish(false)
  }
  /** A pressed bar gives its lane the keys. */
  const onMouseDown = (e: MouseEvent<HTMLDivElement>) => {
    const bar = (e.target as Element).closest('[data-lane-bar]')
    if (bar == null) return
    e.preventDefault()
    bar.closest('[data-lane]')?.querySelector('button')?.focus({ preventScroll: true })
  }

  // ─── The keys ──────────────────────────────────────────────────────────────

  const onKeyDown = (e: KeyboardEvent<HTMLDivElement>) => {
    const row = rows.find((r) => r.id === (e.target as Element).closest<HTMLElement>('[data-lane]')?.dataset.lane)
    const clears = e.key === 'Delete' || e.key === 'Backspace'
    const way = { ArrowLeft: -1, ArrowRight: 1 }[e.key]
    if (row == null || (!clears && way == null) || e.metaKey || e.ctrlKey) return
    // Claimed even where it does nothing: the show has ⌫ as BACK.
    e.preventDefault()
    e.stopPropagation()
    if (readOnly) return refuse()
    if (!canEdit || held.current?.by === 'drag') return
    const chosen = selectionWith(picked, row.id)
    setPicked(chosen)
    if (way == null) return clear(rows.filter((r) => chosen.has(r.id)))
    const part = e.altKey ? 'end' : 'move'
    if (held.current != null && held.current.part !== part) return finish(true)
    const now = held.current ?? startGesture('keys', part, chosen)
    const byMs = now.byMs + way * (e.shiftKey ? 1_000 : 100)
    setGesture({ ...now, byMs, edits: editsOf(now.rows, now.selected, (r) => movedBy(r, part, byMs)) })
  }
  const endKeys = () => {
    if (held.current?.by === 'keys') finish(true)
  }

  // ─── The playhead ──────────────────────────────────────────────────────────

  const [placed, setPlaced] = useState(0)
  /** When *Play* would have begun from the GO, on the clock of `performance.now()`; null while it is stopped. */
  const [playedFrom, setPlayedFrom] = useState<number | null>(null)
  const { ms: running, finished } = useRunning(stackId, { cueId: cue.id, entryId: answered.entryId, lengthMs: answered.lengthMs })
  const isRunning = running != null
  // A GO leaves the playhead where it got to: the end, or where something cut it short.
  const lastRunning = useRef<number | null>(null)
  useLayoutEffect(() => {
    if (running == null && lastRunning.current != null) {
      setPlaced(finished ? (answered.lengthMs ?? 0) : lastRunning.current)
      setPlayedFrom(null)
    }
    lastRunning.current = running
  }, [finished, answered.lengthMs, running])
  const at = running ?? Math.min(placed, scale.spanMs)

  const playMs = Math.max(read.lengthMs ?? 0, framesMs, ...read.scenery.map((move) => move.timeMs))
  useEffect(() => {
    if (playedFrom == null || isRunning) return
    let next = requestAnimationFrame(function step(now) {
      const ms = Math.max(0, now - playedFrom)
      setPlaced(Math.min(ms, playMs))
      if (ms < playMs) next = requestAnimationFrame(step)
      else setPlayedFrom(null)
    })
    return () => cancelAnimationFrame(next)
  }, [isRunning, playMs, playedFrom])
  const play = () => setPlayedFrom((from) => (from == null ? performance.now() - (at >= playMs ? 0 : at) : null))
  const movePlayhead = (ms: number) => {
    setPlayedFrom(null)
    setPlaced(ms)
  }
  useStagePlayhead({ entryId: answered.entryId, frames, atMs: at })

  return (
    <div className="space-y-2 [--lane-label:7.5rem] [--lane-value:4.5rem] sm:[--lane-label:14rem] sm:[--lane-value:7rem]">
      {unlock}
      {dialogs}
      {!read.rigLoaded && <p className="text-xs text-muted-foreground">This show is not the one running, so only its stored lanes can be drawn.</p>}
      <div className="relative rounded-md border bg-muted/40 p-2 dark:bg-black/30 text-xs">
        <Axis scale={scale} at={at} onMove={movePlayhead} />
        <div
          className="relative space-y-0.5"
          data-transition-dragging={gesture?.by === 'drag' || undefined}
          onPointerDown={onPointerDown}
          onPointerMove={onPointerMove}
          onPointerUp={onPointerUp}
          onPointerCancel={onPointerCancel}
          onMouseDown={onMouseDown}
          onKeyDown={onKeyDown}
          onKeyUp={(e) => {
            if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') endKeys()
          }}
          onBlur={endKeys}
        >
          {rows.length === 0 && <p className="py-3 text-center text-muted-foreground">Nothing changes between these two cues.</p>}
          {rows.map((row) => (
            <Lane key={row.id} row={row} scale={scale} at={at} selected={picked.has(row.id)} draggable={!phone && !readOnly && isEditable(row)} onSelect={(e) => pick(row.id, isAdding(e))} />
          ))}
          <div className={OVER_TRACKS}>
            {read.followMs != null && (
              <div data-follow-line className="absolute inset-y-0 border-l border-dashed border-(--transition-follow)" style={{ left: `${percentOf(scale, read.followMs)}%` }}>
                <span className="absolute left-1 top-0 rounded-sm bg-background/80 px-0.5 text-[10px] text-(--transition-follow)">Follow</span>
              </div>
            )}
            <div data-playhead={Math.round(at)} data-running={isRunning || undefined} className="absolute inset-y-0 w-px bg-(--transition-playhead)" style={{ left: `${percentOf(scale, at)}%` }} />
          </div>
        </div>
      </div>
      {read.rigLoaded && (
        <TransitionPlayback
          transition={{ projectId, stackId, entryId: answered.entryId, fromEntryId }}
          playing={playedFrom != null && !isRunning}
          canPlay={playMs > 0 && !isRunning}
          onPlay={play}
          disabled={!readOnly && !canEdit}
          onRefused={readOnly ? refuse : undefined}
          onBeforeRig={() => finish(true)}
          note={frames != null ? 'The Stage view is at the playhead. Running FX aren’t drawn there.' : null}
        />
      )}
      {editable.length > 0 && canEdit ? (
        <TransitionLaneFields key={editable.map((r) => r.id).join()} rows={editable} clearable={ownLanes(editable).length > 0} onSet={setFields} onClear={() => clear(editable)} />
      ) : (
        selected.length > 0 && (
          <LaneReadOut row={selected[0]} reason={readOnlyReason ?? undefined} onRefused={readOnly && isEditable(selected[0]) ? refuse : undefined} />
        )
      )}
      <TransitionShapes laneCount={door.lanes.length} disabled={!readOnly && !canEdit} onRefused={readOnly ? refuse : undefined} onShape={startFrom} onCopy={copyTiming} />
      <Length read={read} stretching={door.stretching} canEdit={canEdit} onStretch={stretch} />
      <Warnings read={read} />
    </div>
  )
}

/** How long the whole transition takes, and *Stretch all*. */
function Length({ read, stretching, canEdit, onStretch }: { read: CueTransition; stretching: boolean; canEdit: boolean; onStretch: (toMs: number) => void }) {
  const { lengthMs } = read
  const stretch = (text: string) => {
    const ms = parseStretch(text)
    if (ms == null) return false
    if (ms !== lengthMs) onStretch(ms)
  }
  return (
    <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-muted-foreground">
      <p data-transition-length>
        {lengthMs != null && <strong className="font-semibold text-foreground">{secondsOf(lengthMs)} in all</strong>}
        {lengthMs != null && ', '}
        {read.fadeMs > 0 ? `from a ${fadeWords(read.fadeMs, null)} fade` : 'from a snap'}
        {read.followMs != null && ` · follow at ${secondsOf(read.followMs)}`}
      </p>
      {read.rigLoaded && lengthMs != null && lengthMs > 0 && (canEdit || stretching) && (
        <span className="ml-auto flex items-center gap-1" title="Scales every lane and the cue’s fade together">
          Stretch all to
          <InlineEditField
            value={secondsOf(lengthMs)}
            onCommit={stretch}
            ariaLabel="Stretch all to"
            disabled={stretching}
            className="w-16 tabular-nums"
            formatDisplay={() => secondsOf(lengthMs)}
          />
          {stretching && <Loader2 className="size-3.5 animate-spin" aria-label="Stretching" />}
        </span>
      )}
    </div>
  )
}

/** What the follow does to the transition, and to the heads moved in the dark after it. */
function Warnings({ read: { followMs, lengthMs, dark } }: { read: CueTransition }) {
  const early = followMs != null && lengthMs != null && followMs < lengthMs
  const quick = dark.filter((move) => move.tooQuick === true)
  return (
    <>
      {followMs != null && lengthMs != null && !early && <p className="text-xs text-muted-foreground">Everything lands before the follow at {secondsOf(followMs)}.</p>}
      {early && <Warning>The follow at {secondsOf(followMs)} fires before the last lane ends.</Warning>}
      {quick.map((move) => (
        <Warning key={`${move.forEntryId}|${move.startMs}|${move.heads.join()}`}>
          {move.heads.length > 2 ? `${move.heads.length} heads have` : move.heads.length === 2 ? `${move.heads.join(' and ')} have` : `${move.heads[0]} has`} too little time to move in the dark: the follow
          reaches {move.forLabel} first.
        </Warning>
      ))}
    </>
  )
}

function Warning({ children }: { children: React.ReactNode }) {
  return (
    <p role="status" data-transition-warning className="flex items-center gap-1.5 text-xs text-amber-700 dark:text-amber-400">
      <TriangleAlert aria-hidden className="size-3.5 shrink-0" />
      <span>{children}</span>
    </p>
  )
}

/** The seconds after the GO, and the playhead's handle: a press or a drag puts it there, ← and → step it. */
function Axis({ scale, at, onMove }: { scale: TimeScale; at: number; onMove: (ms: number) => void }) {
  const moveTo = (e: PointerEvent<HTMLDivElement>) => {
    const box = e.currentTarget.getBoundingClientRect()
    if (box.width === 0) return
    onMove(Math.round((Math.min(Math.max(e.clientX - box.left, 0), box.width) / box.width) * scale.spanMs))
  }
  const onKeyDown = (e: KeyboardEvent) => {
    const step = e.shiftKey ? 1_000 : 100
    const to = { ArrowLeft: at - step, ArrowRight: at + step, Home: 0, End: scale.spanMs }[e.key]
    if (to == null) return
    e.preventDefault()
    onMove(Math.min(Math.max(to, 0), scale.spanMs))
  }
  return (
    <div className={cn(ROW, 'mb-1')}>
      <span className="truncate text-[10px] text-muted-foreground">Seconds after GO</span>
      <div
        role="slider"
        tabIndex={0}
        aria-label="Playhead"
        aria-valuemin={0}
        aria-valuemax={scale.spanMs}
        aria-valuenow={Math.round(at)}
        aria-valuetext={secondsOf(at)}
        className="relative h-6 cursor-ew-resize touch-none select-none self-stretch rounded-sm outline-none focus-visible:ring-1 focus-visible:ring-ring"
        onPointerDown={(e) => {
          e.currentTarget.setPointerCapture?.(e.pointerId)
          moveTo(e)
        }}
        onPointerMove={(e) => {
          if (e.buttons !== 0) moveTo(e)
        }}
        onKeyDown={onKeyDown}
      >
        {ticksOf(scale).map((ms, i, ticks) => (
          <span key={ms} className="absolute bottom-0 h-1.5 border-l border-black/20 dark:border-white/20" style={{ left: `${percentOf(scale, ms)}%` }}>
            <span
              data-tick={ms}
              className={cn(
                'absolute bottom-1.5 left-0 font-mono text-[10px] tabular-nums text-muted-foreground',
                i === ticks.length - 1 ? '-translate-x-full' : i > 0 && '-translate-x-1/2',
              )}
            >
              {ms / 1000}
            </span>
          </span>
        ))}
        <span aria-hidden className="absolute bottom-0 size-2.5 -translate-x-1/2 rounded-full bg-(--transition-playhead)" style={{ left: `${percentOf(scale, at)}%` }} />
      </div>
      <span className="pl-2 font-mono text-[11px] tabular-nums text-(--transition-playhead)">{secondsOf(at)}</span>
    </div>
  )
}

interface LaneProps {
  row: LaneRow
  scale: TimeScale
  at: number
  selected: boolean
  draggable: boolean
  onSelect: (e: MouseEvent) => void
}

function Lane({ row, scale, at, selected, draggable, onSelect }: LaneProps) {
  const [main] = row.changes
  const value = main == null ? null : valueOver(main, row.times, row.steps ?? [], at)
  return (
    <div className={cn(ROW, 'rounded-sm', selected && 'bg-black/[0.06] dark:bg-white/[0.06]')} data-lane={row.id}>
      <button
        type="button"
        aria-pressed={selected}
        onClick={onSelect}
        title={changesInFull(row.changes) || undefined}
        className={cn('min-w-0 rounded-sm text-left leading-tight outline-none focus-visible:ring-1 focus-visible:ring-ring', row.depth === 1 && 'pl-3', row.depth === 2 && 'pl-6', row.depth === 3 && 'pl-9')}
      >
        <span className={cn('block truncate', row.depth === 0 && 'font-medium')}>{row.label}</span>
        {row.sub !== '' && <span className="block truncate text-[10px] text-muted-foreground">{row.sub}</span>}
      </button>
      <LaneTrack row={row} scale={scale} draggable={draggable} />
      <span className="flex min-w-0 items-center gap-1 font-mono text-[11px] tabular-nums" data-lane-value>
        {value?.colour != null && <i aria-hidden className="size-2.5 shrink-0 rounded-[2px] border border-black/20 dark:border-white/20" style={{ background: cssOf(value.colour) }} />}
        <span className="truncate">{main == null ? '' : (value?.text ?? '—')}</span>
      </span>
    </div>
  )
}

const EDGE = 'absolute inset-y-0 w-2.5 cursor-ew-resize'

const LaneTrack = memo(function LaneTrack({ row, scale, draggable = false }: { row: LaneRow; scale: TimeScale; draggable?: boolean }) {
  const { left, width } = barOf(scale, spanOf(row))
  return (
    <div className={cn(TRACK, row.depth === 0 ? 'h-5' : 'h-6')}>
      {row.changes[0] != null && <LaneArt change={row.changes[0]} row={row} scale={scale} />}
      <span
        data-lane-bar={row.own ? 'own' : 'inherits'}
        className={cn('absolute inset-y-px min-w-0.5 rounded-[3px] border', !row.own && 'border-dashed opacity-70', draggable && 'cursor-grab touch-none select-none active:cursor-grabbing')}
        style={{ left: `${left}%`, width: `${width}%`, borderColor: row.colour, background: `color-mix(in srgb, ${row.colour} ${row.own ? 22 : 8}%, transparent)` }}
      >
        {draggable && (
          <>
            <i aria-hidden data-bar-edge="start" className={cn(EDGE, '-left-1')} />
            <i aria-hidden data-bar-edge="end" className={cn(EDGE, '-right-1')} />
          </>
        )}
      </span>
    </div>
  )
})

/** The most heads a lane draws a line for: more are too thin to tell apart. */
const MOST_LINES = 24

/** What the lane does, drawn under its bar, a line for each head that starts at a time of its own: a colour's way across, a level's ramp, or where a setting changes. */
function LaneArt({ change, row, scale }: { change: TransitionChange; row: LaneRow; scale: TimeScale }) {
  if (change.how === 'IN_PLACE') return <span className="absolute inset-x-0 bottom-0 h-0.5 opacity-60" style={{ background: row.colour }} />
  const heads = (change.how === 'FADE' || change.how === 'STEP') && row.steps?.length ? row.steps : [0]
  const lines = new Set(heads).size === 1 ? [heads[0]] : stepsDrawn(heads, MOST_LINES)

  const paths = change.paths ?? []
  if (paths.length > 1) return <Strips backgrounds={paths.map((path) => gradientOf(scale, { ...spanOf(row), curve: row.times.curve }, path))} />
  if (paths.length === 1) return <Strips backgrounds={lines.map((step) => gradientOf(scale, timesAt(row.times, step), paths[0]))} />

  const steps = change.how !== 'FADE'
  const placeOf = (step: number) => percentOf(scale, changeAt(change, row.times, step).atMs ?? 0)
  if (steps && (change.from?.colour != null || change.to?.colour != null)) {
    const [from, to] = [change.from, change.to].map((v) => (v?.colour == null ? 'transparent' : cssOf(v.colour)))
    return <Strips backgrounds={lines.map((step) => `linear-gradient(to right, ${from} ${placeOf(step)}%, ${to} ${placeOf(step)}%)`)} />
  }
  const levelOf = (v: TransitionChange['from'], otherwise: number) => (v?.level == null ? otherwise : (v.levelMax ?? v.level) / 255)
  const from = levelOf(change.from, steps && change.from == null ? 0 : 0.15)
  const to = levelOf(change.to, steps && change.to == null ? 0 : 0.85)
  const y = (v: number) => 100 - v * 100
  const pointsAt = (step: number) =>
    steps ? `0,${y(from)} ${placeOf(step)},${y(from)} ${placeOf(step)},${y(to)} 100,${y(to)}` : rampPoints(scale, timesAt(row.times, step), from, to)
  const outlines = [...new Set(lines)].map(pointsAt)
  return (
    <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden className="absolute inset-0 size-full">
      {outlines.map((points) => (
        <polygon key={points} points={`0,100 ${points} 100,100`} fill={row.colour} opacity={0.25 / outlines.length} />
      ))}
      {outlines.map((points) => (
        <polyline key={points} data-head-line points={points} fill="none" stroke={row.colour} strokeWidth={1.25} vectorEffect="non-scaling-stroke" />
      ))}
    </svg>
  )
}

function Strips({ backgrounds }: { backgrounds: readonly string[] }) {
  return (
    <span className="absolute inset-0 flex flex-col opacity-80">
      {backgrounds.map((background, i) => (
        <i key={i} data-head-line className="flex-1" style={{ background }} />
      ))}
    </span>
  )
}

/** A cue opened from no stack: its lanes as stored, there being no GO to draw them over. */
function StoredLanes({ cue }: { cue: Cue }) {
  const rows = useMemo(() => {
    const lanes = cue.transition ?? []
    const own = { fadeMs: cue.fadeDurationMs ?? 0, curve: cue.fadeCurve as EasingCurve }
    return lanes.map((lane): LaneRow => ({
      id: `${lane.kind}|${lane.target?.type ?? ''}|${lane.target?.key ?? ''}`,
      label: lane.target == null ? KIND_LABEL[lane.kind] : `${KIND_LABEL[lane.kind]} · ${lane.target.key}`,
      sub: '',
      depth: 0,
      times: storedTimes(lane, lanes, own),
      own: true,
      kind: lane.kind,
      target: lane.target ?? null,
      colour: KIND_COLOUR[lane.kind],
      changes: [],
    }))
  }, [cue.fadeCurve, cue.fadeDurationMs, cue.transition])
  const scale = scaleOf([cue.fadeDurationMs ?? 0, ...rows.map((r) => endOf(r.times))])
  return (
    <div className="space-y-2 text-xs [--lane-label:7.5rem] [--lane-value:7rem] sm:[--lane-label:14rem]" data-cue-transition="none">
      <p className="text-muted-foreground">
        Lanes play on a GO in a stack, and this cue is open from none.{rows.length === 0 && ' It has no lanes, so everything takes its fade.'}
      </p>
      {rows.map((row) => (
        <div key={row.id} className={ROW} data-lane={row.id}>
          <span className="truncate">{row.label}</span>
          <LaneTrack row={row} scale={scale} />
          <span className="truncate font-mono text-[11px] tabular-nums">
            {secondsOf(row.times.startMs)} – {secondsOf(endOf(row.times))}
          </span>
        </div>
      ))}
    </div>
  )
}
