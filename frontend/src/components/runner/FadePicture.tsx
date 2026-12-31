import type { CueStackCueRow } from '@/api/cueStacksApi'
import { KIND_COLOUR, pictureOf, secondsOf } from '@/lib/transition/transition'

/**
 * A cue's transition in the Fade cell: a bar for each kind it moves, across the cue's whole length.
 * A press opens the Transition tab, and so works on a locked sheet, whose cells take no pointer.
 */
export function FadePicture({ cue, onOpen }: { cue: CueStackCueRow; onOpen: () => void }) {
  const bars = pictureOf(cue.transitionSpans ?? [], cue.transitionDurationMs ?? 0)
  return (
    <button
      type="button"
      data-fade-picture={cue.entryId}
      onClick={onOpen}
      title="Open this cue's transition in the editor below"
      aria-label={`Transition of ${cue.cueNumber ? `Q${cue.cueNumber} ` : ''}${cue.name}, ${secondsOf(cue.transitionDurationMs ?? 0)} in all`}
      className="pointer-events-auto absolute inset-y-1 right-1 z-10 flex w-14 flex-col justify-center gap-px rounded-sm bg-muted px-1 hover:bg-accent"
    >
      {bars.map(({ kind, left, width }) => (
        <i key={kind} aria-hidden data-kind={kind} className="block h-[3px] min-w-0.5 rounded-full" style={{ marginLeft: `${left}%`, width: `${width}%`, background: KIND_COLOUR[kind] }} />
      ))}
    </button>
  )
}
