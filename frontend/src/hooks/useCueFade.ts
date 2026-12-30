import { useSelector } from 'react-redux'
import { runnerSlice, selectStackRunner, type ServerAutoAnim, type ServerFadeAnim } from '../store/runnerSlice'
import { useAnimatedProgress } from './useAnimatedProgress'

type RunnerRoot = { runner: ReturnType<typeof runnerSlice.getInitialState> }
type StackRunnerState = ReturnType<typeof selectStackRunner>

/**
 * A single cue row's fade state, read straight from the runner rather than passed down.
 *
 * The fade is the only value on a cue row that changes at frame rate, and prop-drilling it would
 * defeat the reason `ShowView` is memoized in the first place — "so memo keeps the whole editor
 * subtree from reconciling ~60x/sec while a cue fades". A stack is several hundred rows; re-rendering
 * all of them to animate one is the cost that memo was put there to avoid, and threading
 * `fadeProgress` through would reintroduce it with the memo still in place, looking effective.
 *
 * So each row asks for its own. The store only carries the fade's *descriptor* (written once per
 * transition — see the runner slice), so the selectors below return stable references for every row
 * that is not fading and those rows never re-render. The row that is fading animates itself from
 * the descriptor via `useAnimatedProgress` — the frame-rate work stays inside this one component.
 *
 * `stackId` is null for a stack whose rows draw no fade (one stopped, or merely being read).
 *
 * `source` says who times the fade. `'playhead'` reads the descriptor `useRunnerAnimation` writes,
 * whose optimistic GO is drawn before the server answers. `'server'` is for any other running stack,
 * which no local animator drives: it reads the slice's `serverFade`, anchored on the frame's
 * `fadeElapsedMs` (see `useStackRun`).
 */
export function useCueFade(
  stackId: number | null | undefined,
  cueId: number,
  /** The cue's own fade, for the time left until the running one's length is known. */
  fadeDurationMs: number | null,
  /** The row's entry: of a cue twice in one stack, only the place being faded into draws it. */
  entryId?: number,
  source: FadeSource = 'playhead',
) {
  // `activeCueId` is the optimistic cursor: set the instant GO is pressed, cleared when the fade
  // completes. That is exactly the window a fade should be drawn in. A server-timed fade is live
  // for as long as its descriptor matches the row.
  const isLive = useSelector((state: RunnerRoot) => {
    if (stackId == null) return false
    const runner = selectStackRunner(state, stackId)
    return source === 'server' ? serverFadeOf(runner, cueId, entryId) != null : isFadingRow(runner, cueId, entryId)
  })
  const fade = useSelector((state: RunnerRoot) => {
    if (stackId == null) return null
    const runner = selectStackRunner(state, stackId)
    if (source === 'server') return serverFadeOf(runner, cueId, entryId)
    if (!isFadingRow(runner, cueId, entryId)) return null
    return runner.fade?.cueId === cueId ? runner.fade : null
  })

  const animated = useAnimatedProgress(fade)
  // Live but no descriptor yet (GO landed, the animation effect hasn't) reads as 0, exactly as the
  // old reset-to-0-on-go did; a computed 1 reads as "not fading", as the old `< 1` gate did.
  const fadeProgress = !isLive ? null : animated == null ? 0 : animated < 1 ? animated : null

  const lengthMs = fade?.durationMs ?? fadeDurationMs
  const fadeRemainMs =
    fadeProgress == null || lengthMs == null || lengthMs <= 0 ? null : Math.max(0, lengthMs * (1 - fadeProgress))

  return { fadeProgress, fadeRemainMs }
}

/** Who times a row's fade: this session's animator (the playhead) or the server's frames (any other stack). */
export type FadeSource = 'playhead' | 'server'

function serverFadeOf(runner: StackRunnerState, cueId: number, entryId: number | undefined): ServerFadeAnim | null {
  const f = runner.serverFade
  if (f == null || f.cueId !== cueId || runner.serverActiveCueId !== cueId) return null
  return entryId == null || f.entryId == null || f.entryId === entryId ? f : null
}

function serverAutoOf(runner: StackRunnerState, cueId: number, entryId: number | undefined): ServerAutoAnim | null {
  const a = runner.serverAuto
  if (a == null || a.cueId !== cueId || runner.serverActiveCueId !== cueId) return null
  return entryId == null || a.entryId == null || a.entryId === entryId ? a : null
}

function isFadingRow(
  runner: { activeCueId: number | null; activeEntryId: number | null },
  cueId: number,
  entryId: number | undefined,
): boolean {
  if (runner.activeCueId !== cueId) return false
  return entryId == null || runner.activeEntryId == null || runner.activeEntryId === entryId
}

/**
 * A single cue row's auto-advance countdown, read straight from the runner — the auto-advance
 * sibling of `useCueFade` above, for the same reason: a row that reads its own descriptor doesn't
 * force whatever memo sits above it to reconcile at frame rate for a countdown only one row draws.
 *
 * The playhead's `auto` carries no `cueId` of its own (only one cue per stack can be counting down),
 * so its gate is `runner.activeCueId === cueId`; a server-timed countdown names its place, and only
 * that row (of a cue twice in one stack, that entry) draws it.
 */
export function useCueAutoProgress(
  stackId: number | null | undefined,
  cueId: number,
  source: FadeSource = 'playhead',
  entryId?: number,
) {
  return useAnimatedProgress(useCueAutoSpan(stackId, cueId, source, entryId))
}

/** The row's auto-advance span itself, for a host that draws its time left (`useFadeRemainMs`). */
export function useCueAutoSpan(
  stackId: number | null | undefined,
  cueId: number,
  source: FadeSource = 'playhead',
  entryId?: number,
) {
  return useSelector((state: RunnerRoot) => {
    if (stackId == null) return null
    const runner = selectStackRunner(state, stackId)
    if (source === 'server') return serverAutoOf(runner, cueId, entryId)
    return runner.activeCueId === cueId ? runner.auto : null
  })
}
