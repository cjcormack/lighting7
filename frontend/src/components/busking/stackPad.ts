import { isCueRow, transitionMsOf, type CueStack, type CueStackCueRow } from '@/api/cueStacksApi'
import { isBuskStack } from '@/lib/runningOrder'

/**
 * What a **stack pad** draws (lighting7 busk-stack plan D9, §4 "Stack pad"), read from the stack as
 * the stack list holds it — which `cueRunStateChanged` patches in place, so the face follows every
 * GO from any door with no subscription of its own.
 *
 * Pure: the busk pad, its tests and the library's row all read it.
 */

/** One cue as a face line names it: `Q2` and `Chorus`. */
export interface StackPadCue {
  number: string | null
  name: string
}

export interface StackPadView {
  /** Solid green: the stack is live. A stack still fading out after a stop reads stopped (D6). */
  running: boolean
  /** No cue entries: a tap answers `empty` and nothing starts. */
  empty: boolean
  /** The live cue, while running. */
  live: StackPadCue | null
  /** Running: the cue the next tap fires. Stopped: the cue a tap starts on (*GO starts Q1 …*). */
  next: StackPadCue | null
  /**
   * Running on the last cue with nothing next: what the next tap does there. `CONTINUE` crosses into the
   * next stack in the running order while the stack is the playhead's, and stays otherwise.
   */
  atEnd: 'RELEASE' | 'CONTINUE' | 'STAY' | null
  /** How long going to the live cue takes, for the bar under the face; null when it snaps. */
  liveFadeMs: number | null
  /** A tap does something: false for an empty stack, and on a Stay stack's last cue (D9's menu). */
  canGo: boolean
  /** One cue back does something: running, and not on the first cue of a stack that does not loop. */
  canBack: boolean
}

const asCue = (row: CueStackCueRow): StackPadCue => ({ number: row.cueNumber, name: row.name })

/** `Q2 Chorus`, or the name alone for an unnumbered cue. */
export function stackPadCueLabel(cue: StackPadCue): string {
  return cue.number != null && cue.number !== '' ? `Q${cue.number} ${cue.name}` : cue.name
}

function atEndOf(stack: CueStack): 'RELEASE' | 'CONTINUE' | 'STAY' {
  if (stack.releaseAtEnd) return 'RELEASE'
  return stack.continueAtEnd && !isBuskStack(stack) ? 'CONTINUE' : 'STAY'
}

/** The face for [stack], or null while the list has not answered for it (or it has gone). */
export function stackPadView(stack: CueStack | undefined): StackPadView | null {
  if (stack == null) return null
  const rows = stack.cues.filter(isCueRow)
  const rowAt = (entryId: number | null | undefined, cueId: number | null | undefined): CueStackCueRow | undefined =>
    (entryId != null ? rows.find((r) => r.entryId === entryId) : undefined) ??
    (cueId != null ? rows.find((r) => r.id === cueId) : undefined)
  const running = stack.activeCueId != null
  const liveRow = running ? rowAt(stack.activeEntryId, stack.activeCueId) : undefined
  const nextRow = rowAt(stack.nextEntryId, stack.nextCueId) ?? (running ? undefined : rows[0])
  const atEnd = running && nextRow == null ? atEndOf(stack) : null
  return {
    running,
    empty: rows.length === 0,
    live: liveRow != null ? asCue(liveRow) : null,
    next: nextRow != null ? asCue(nextRow) : null,
    atEnd,
    liveFadeMs: liveRow != null ? transitionMsOf(liveRow) : null,
    canGo: rows.length > 0 && atEnd !== 'STAY',
    canBack: liveRow != null && (stack.loop || rows.indexOf(liveRow) > 0),
  }
}

/**
 * The index of [stack]'s live entry among its cue entries, or -1 while it is stopped. By entry, since a
 * stack may name one cue twice; by cue where the list has no entry for it.
 */
export function liveCueIndex(stack: CueStack): number {
  if (stack.activeCueId == null) return -1
  const rows = stack.cues.filter(isCueRow)
  const byEntry = stack.activeEntryId != null ? rows.findIndex((r) => r.entryId === stack.activeEntryId) : -1
  return byEntry >= 0 ? byEntry : rows.findIndex((r) => r.id === stack.activeCueId)
}

/** Where a stack holds a cue: the stack, and the live entry's place (`index` 1 of `count` 4 reads *2 / 4*). */
export interface StackHolding {
  stack: CueStack
  index: number
  count: number
}

/**
 * A running stack whose live cue is [cueId], busk stacks before show stacks as the Running strip
 * ranks them; null when none holds it.
 */
export function stackHoldingCue(stacks: readonly CueStack[], cueId: number): StackHolding | null {
  const holders = stacks.filter((s) => s.type === 'STACK' && s.activeCueId === cueId)
  for (const stack of [...holders.filter(isBuskStack), ...holders.filter((s) => !isBuskStack(s))]) {
    const index = liveCueIndex(stack)
    if (index >= 0) return { stack, index, count: stack.cues.filter(isCueRow).length }
  }
  return null
}

/** *in Chase A · 2 / 4*: the stack holding a cue pad's cue, and its live place. */
export function heldByLabel(held: StackHolding): string {
  return `in ${held.stack.name} · ${held.index + 1} / ${held.count}`
}

/** The library row's detail: `4 cues · release`, its count and what it does after the last cue. */
export function stackLibraryDetail(stack: CueStack): string {
  const count = stack.cues.filter(isCueRow).length
  const atEnd = stack.loop ? 'loop' : stack.releaseAtEnd ? 'release' : stack.continueAtEnd ? 'continue' : 'stay'
  return `${count} ${count === 1 ? 'cue' : 'cues'} · ${atEnd}`
}
