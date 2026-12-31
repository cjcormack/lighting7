import { memo, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent, type PointerEvent } from 'react'
import { useSelector } from 'react-redux'
import { Loader2 } from 'lucide-react'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { CurveGlyph } from '@/components/CurveGlyph'
import { useAnimatedProgress } from '@/hooks/useAnimatedProgress'
import { cn } from '@/lib/utils'
import { CUE_CURVE_OPTIONS } from '@/lib/cueUtils'
import type { EasingCurve } from '@/lib/easing'
import { changesInFull, laneRowsOf, sourceWords, type LaneRow } from '@/lib/transition/rows'
import {
  barOf,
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
  storedTimes,
  ticksOf,
  valueAt,
  type TimeScale,
} from '@/lib/transition/transition'
import { isCueRow } from '@/api/cueStacksApi'
import type { Cue } from '@/api/cuesApi'
import type { CueTransition, TransitionChange } from '@/api/transitionApi'
import { useCueTransitionQuery, useProjectCueStackListQuery } from '@/store/cueStacks'
import { selectStackRunner, type runnerSlice } from '@/store/runnerSlice'
import { useStageElementListQuery } from '@/store/stageElements'

/**
 * The cue editor's *Transition* tab: what a GO to this cue does and when, time across and lanes down,
 * from the cue above or any other of the stack. It reads the desk's own plan of the GO, so it agrees with
 * the stage; it writes nothing.
 *
 * A bar is solid where a lane of exactly that sets its times, and dashed where it takes a wider lane's or the
 * cue's. The playhead reads each lane at a time, and follows a GO while this transition is the one running.
 */
export function CueTransitionTab({ cue, projectId }: { cue: Cue; projectId: number }) {
  const stackId = cue.cueStackId
  const entryId = cue.entryId
  if (stackId == null || entryId == null) return <StoredLanes cue={cue} />
  return <StackTransition key={entryId} projectId={projectId} stackId={stackId} entryId={entryId} cueId={cue.id} />
}

const ABOVE = 'above'

function StackTransition({ projectId, stackId, entryId, cueId }: { projectId: number; stackId: number; entryId: number; cueId: number }) {
  const { data: stacks } = useProjectCueStackListQuery(projectId)
  const stack = stacks?.find((s) => s.id === stackId)
  const cues = useMemo(() => (stack?.cues ?? []).filter(isCueRow), [stack])
  const [chosen, setChosen] = useState<number | null>(null)
  const fromEntryId = cues.some((c) => c.entryId === chosen) ? chosen : null
  const { currentData: read, isError } = useCueTransitionQuery({ projectId, stackId, entryId, fromEntryId })

  const at = cues.findIndex((c) => c.entryId === entryId)
  const above = at > 0 ? cues[at - 1] : stack?.loop ? cues.at(-1) : undefined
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
        <Lanes read={read} projectId={projectId} stackId={stackId} cueId={cueId} />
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

function Lanes({ read, projectId, stackId, cueId }: { read: CueTransition; projectId: number; stackId: number; cueId: number }) {
  const { data: elements } = useStageElementListQuery(projectId, { skip: read.scenery.length === 0 })
  const rows = useMemo(() => laneRowsOf(read, new Map((elements ?? []).map((e) => [e.uuid, e]))), [elements, read])
  const scale = useMemo(() => scaleOf(endsOf(read)), [read])
  const [picked, setPicked] = useState<string | null>(null)
  const selected = rows.find((r) => r.id === picked) ?? null

  const [placed, setPlaced] = useState(0)
  const { ms: running, finished } = useRunning(stackId, { cueId, entryId: read.entryId, lengthMs: read.lengthMs })
  const isRunning = running != null
  // A GO leaves the playhead where it got to: the end, or where something cut it short.
  const lastRunning = useRef<number | null>(null)
  useLayoutEffect(() => {
    if (running == null && lastRunning.current != null) setPlaced(finished ? (read.lengthMs ?? 0) : lastRunning.current)
    lastRunning.current = running
  }, [finished, read.lengthMs, running])
  const at = running ?? Math.min(placed, scale.spanMs)

  return (
    <div className="space-y-2 [--lane-label:7.5rem] [--lane-value:4.5rem] sm:[--lane-label:14rem] sm:[--lane-value:7rem]">
      {!read.rigLoaded && <p className="text-xs text-muted-foreground">This show is not the one running, so only its stored lanes can be drawn.</p>}
      <div className="relative rounded-md border bg-muted/40 p-2 dark:bg-black/30 text-xs">
        <Axis scale={scale} at={at} onMove={setPlaced} />
        <div className="relative space-y-0.5">
          {rows.length === 0 && <p className="py-3 text-center text-muted-foreground">Nothing changes between these two cues.</p>}
          {rows.map((row) => (
            <Lane key={row.id} row={row} scale={scale} at={at} selected={row.id === selected?.id} onSelect={setPicked} />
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
      {selected != null && <LaneReadOut row={selected} />}
      <p className="text-xs text-muted-foreground" data-transition-length>
        {read.lengthMs != null && <strong className="font-semibold text-foreground">{secondsOf(read.lengthMs)} in all</strong>}
        {read.lengthMs != null && ', '}
        {read.fadeMs > 0 ? `from a ${fadeWords(read.fadeMs, null)} fade` : 'from a snap'}
        {read.followMs != null && ` · follow at ${secondsOf(read.followMs)}`}
      </p>
    </div>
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

function Lane({ row, scale, at, selected, onSelect }: { row: LaneRow; scale: TimeScale; at: number; selected: boolean; onSelect: (id: string) => void }) {
  const [main] = row.changes
  const value = main == null ? null : valueAt(main, row.times, at)
  return (
    <div className={cn(ROW, 'rounded-sm', selected && 'bg-black/[0.06] dark:bg-white/[0.06]')} data-lane={row.id}>
      <button
        type="button"
        aria-pressed={selected}
        onClick={() => onSelect(row.id)}
        title={changesInFull(row.changes) || undefined}
        className={cn('min-w-0 rounded-sm text-left leading-tight outline-none focus-visible:ring-1 focus-visible:ring-ring', row.depth === 1 && 'pl-3', row.depth === 2 && 'pl-6', row.depth === 3 && 'pl-9')}
      >
        <span className={cn('block truncate', row.depth === 0 && 'font-medium')}>{row.label}</span>
        {row.sub !== '' && <span className="block truncate text-[10px] text-muted-foreground">{row.sub}</span>}
      </button>
      <LaneTrack row={row} scale={scale} />
      <span className="flex min-w-0 items-center gap-1 font-mono text-[11px] tabular-nums" data-lane-value>
        {value?.colour != null && <i aria-hidden className="size-2.5 shrink-0 rounded-[2px] border border-black/20 dark:border-white/20" style={{ background: cssOf(value.colour) }} />}
        <span className="truncate">{main == null ? '' : (value?.text ?? '—')}</span>
      </span>
    </div>
  )
}

const LaneTrack = memo(function LaneTrack({ row, scale }: { row: LaneRow; scale: TimeScale }) {
  const { left, width } = barOf(scale, row.times)
  return (
    <div className={cn(TRACK, row.depth === 0 ? 'h-5' : 'h-6')}>
      {row.changes[0] != null && <LaneArt change={row.changes[0]} row={row} scale={scale} />}
      <span
        data-lane-bar={row.own ? 'own' : 'inherits'}
        className={cn('absolute inset-y-px min-w-0.5 rounded-[3px] border', !row.own && 'border-dashed opacity-70')}
        style={{ left: `${left}%`, width: `${width}%`, borderColor: row.colour, background: `color-mix(in srgb, ${row.colour} ${row.own ? 22 : 8}%, transparent)` }}
      />
    </div>
  )
})

/** What the lane does, drawn under its bar: a colour's way across, a level's ramp, or where a setting changes. */
function LaneArt({ change, row, scale }: { change: TransitionChange; row: LaneRow; scale: TimeScale }) {
  if (change.how === 'IN_PLACE') return <span className="absolute inset-x-0 bottom-0 h-0.5 opacity-60" style={{ background: row.colour }} />
  const paths = change.paths ?? []
  if (paths.length > 0) {
    return (
      <span className="absolute inset-0 flex flex-col opacity-80">
        {paths.map((path, i) => (
          <i key={i} className="flex-1" style={{ background: gradientOf(scale, row.times, path) }} />
        ))}
      </span>
    )
  }
  const steps = change.how !== 'FADE'
  const place = percentOf(scale, change.atMs ?? 0)
  if (steps && (change.from?.colour != null || change.to?.colour != null)) {
    const [from, to] = [change.from, change.to].map((v) => (v?.colour == null ? 'transparent' : cssOf(v.colour)))
    return <span className="absolute inset-0 opacity-80" style={{ background: `linear-gradient(to right, ${from} ${place}%, ${to} ${place}%)` }} />
  }
  const levelOf = (v: TransitionChange['from'], otherwise: number) => (v?.level == null ? otherwise : (v.levelMax ?? v.level) / 255)
  const from = levelOf(change.from, steps && change.from == null ? 0 : 0.15)
  const to = levelOf(change.to, steps && change.to == null ? 0 : 0.85)
  const y = (v: number) => 100 - v * 100
  const points = steps ? `0,${y(from)} ${place},${y(from)} ${place},${y(to)} 100,${y(to)}` : rampPoints(scale, row.times, from, to)
  return (
    <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden className="absolute inset-0 size-full">
      <polygon points={`0,100 ${points} 100,100`} fill={row.colour} opacity={0.25} />
      <polyline points={points} fill="none" stroke={row.colour} strokeWidth={1.25} vectorEffect="non-scaling-stroke" />
    </svg>
  )
}

const curveLabel = (curve: EasingCurve): string => CUE_CURVE_OPTIONS.find((o) => o.value === curve)?.label ?? curve
const SETTINGS_WORDS = { START: 'At the start', HALF: 'Half way', END: 'At the end' }

/** The selected lane's times, and where each comes from. */
function LaneReadOut({ row }: { row: LaneRow }) {
  const { times } = row
  const from = (source: Parameters<typeof sourceWords>[0]) => (row.kind == null ? 'its own' : sourceWords(source, row))
  return (
    <dl className="flex flex-wrap gap-x-5 gap-y-1 rounded-md border px-3 py-2 text-xs" data-lane-readout={row.id}>
      <Field label="Lane" from={null}>
        {row.label}
      </Field>
      <Field label="Start" from={from(times.startFrom)}>
        {secondsOf(times.startMs)}
      </Field>
      <Field label="Time" from={from(times.timeFrom)}>
        {secondsOf(times.timeMs)}
      </Field>
      {row.kind != null && (
        <Field label="Curve" from={from(times.curveFrom)}>
          <CurveGlyph curve={times.curve} />
          {curveLabel(times.curve)}
        </Field>
      )}
      {(row.kind === 'COLOUR' || row.kind === 'BEAM') && (
        <Field label="Settings change" from={from(times.settingsFrom)}>
          {SETTINGS_WORDS[times.settingsAt]}
        </Field>
      )}
    </dl>
  )
}

function Field({ label, from, children }: { label: string; from: string | null; children: React.ReactNode }) {
  return (
    <div>
      <dt className="text-[10px] text-muted-foreground">
        {label}
        {from != null && ` · ${from}`}
      </dt>
      <dd className="flex items-center gap-1 font-medium">{children}</dd>
    </div>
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
