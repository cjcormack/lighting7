import type { TransitionShape } from '@/api/stackTimelineApi'

/** The ready-made sets of lanes, as the desk's `TransitionShape` names them, which works each out over the cue's fade. */
export const TRANSITION_SHAPES: readonly { shape: TransitionShape; label: string; does: string }[] = [
  { shape: 'LEAD_WITH_POSITION', label: 'Lead with position', does: 'Heads move first, then colour and intensity' },
  { shape: 'OUT_THEN_IN', label: 'Out then in', does: 'The old look goes out before the new one comes up' },
  { shape: 'COLOUR_LAST', label: 'Colour last', does: 'Colour changes as the rest finishes' },
  { shape: 'ROLL_ACROSS_HEADS', label: 'Roll across the heads', does: 'Heads start one after another' },
]
