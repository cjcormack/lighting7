import { useMemo } from 'react'
import { useSelector } from 'react-redux'
import { isCueRow, type CueStack, type StackOverShow } from '@/api/cueStacksApi'
import { liveCueIndex, stackPadView, type StackPadView } from '@/components/busking/stackPad'
import { selectStackRunner, type RunnerState, type ServerAutoAnim, type ServerFadeAnim } from '@/store/runnerSlice'

/**
 * One stack's run, readable anywhere (show-run-fixes plan D6, §3 "Run state per stack"): what the
 * stack pad, a drilled busk stack in the Show view and the overview draw, for any stack, from the
 * run state the backend already broadcasts — the stack list (patched by `cueRunStateChanged`) and the
 * runner slice's server anchors.
 *
 * Nothing here changes at frame rate: the fade and the countdown are write-once spans, and whoever
 * draws them animates from them (`useAnimatedProgress`, `useFadeRemainMs`). The playhead keeps
 * `useRunnerAnimation`, whose optimistic GO is drawn before the server answers.
 */
export interface StackRun extends StackPadView {
  /** The live cue's fade, anchored on the frame's `fadeElapsedMs`; null when it snaps or is unknown. */
  fade: ServerFadeAnim | null
  /** The auto-advance countdown, from the GO; null when the server will not roll the stack on. */
  auto: ServerAutoAnim | null
  /** The live entry's place among the stack's cue entries: `{ index: 1, count: 4 }` reads *2 / 4*. */
  position: { index: number; count: number } | null
  /**
   * Cue ids before the live entry, the "played" tick a playhead's rows get. A cue that is also live
   * or still to come is left out: rows tick by cue id, so it would tick those rows too.
   */
  completedCueIds: number[]
  loop: boolean
  releaseAtEnd: boolean
  continueAtEnd: boolean
  overShow: StackOverShow
}

type RunnerRoot = { runner: RunnerState }

const NO_CUES: number[] = []

export function useStackRun(stack: CueStack | null | undefined): StackRun | null {
  const stackId = stack?.id ?? null
  const fade = useSelector((state: RunnerRoot) => (stackId == null ? null : selectStackRunner(state, stackId).serverFade))
  const auto = useSelector((state: RunnerRoot) => (stackId == null ? null : selectStackRunner(state, stackId).serverAuto))

  return useMemo(() => {
    const view = stackPadView(stack ?? undefined)
    if (stack == null || view == null) return null
    const rows = stack.cues.filter(isCueRow)
    const liveIdx = liveCueIndex(stack)
    const live = liveIdx >= 0 ? rows[liveIdx] : null
    const matchesLive = (f: { cueId: number; entryId: number | null }) =>
      live != null && f.cueId === live.id && (f.entryId == null || f.entryId === live.entryId)
    const liveFade = fade != null && matchesLive(fade) ? fade : null
    const liveAuto = auto != null && matchesLive(auto) ? auto : null
    const notPlayed = new Set(liveIdx >= 0 ? rows.slice(liveIdx).map((r) => r.id) : [])
    const played = liveIdx > 0 ? [...new Set(rows.slice(0, liveIdx).map((r) => r.id))].filter((id) => !notPlayed.has(id)) : []
    return {
      ...view,
      fade: liveFade,
      auto: liveAuto,
      position: liveIdx >= 0 ? { index: liveIdx, count: rows.length } : null,
      completedCueIds: played.length > 0 ? played : NO_CUES,
      loop: stack.loop,
      releaseAtEnd: stack.releaseAtEnd ?? false,
      continueAtEnd: stack.continueAtEnd ?? false,
      overShow: stack.overShow ?? 'ADDS',
    }
  }, [stack, fade, auto])
}

/** `2 / 4`, or null while the stack is stopped. */
export function stackRunPositionLabel(position: StackRun['position']): string | null {
  return position == null ? null : `${position.index + 1} / ${position.count}`
}

/** A time left: `1.2 s` under ten seconds, `12 s` under a minute, `1:05` from there. */
export function remainLabel(remainMs: number): string {
  const tenths = Math.round(remainMs / 100)
  if (tenths < 100) return `${(tenths / 10).toFixed(1)} s`
  const s = Math.round(remainMs / 1000)
  if (s < 60) return `${s} s`
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

/** `next in 1.2 s` for an auto-advance with [remainMs] left. */
export function nextInLabel(remainMs: number): string {
  return `next in ${remainLabel(remainMs)}`
}

/** `next 1.2 s`, the short form a Running card's time slot has room for. */
export function nextShortLabel(remainMs: number): string {
  return `next ${remainLabel(remainMs)}`
}
