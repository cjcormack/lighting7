import type { TimelineKind } from '@/lib/stackTimeline'

/** Each kind's swatch and name, as the filter chips and the header bands draw them. */
export const KIND_SWATCH: Record<TimelineKind, string> = {
  look: 'bg-teal-300',
  palette: 'bg-zinc-300',
  fx: 'bg-violet-300',
  scenery: 'bg-amber-300',
  rig: 'bg-sky-300',
}
export const KIND_LABEL: Record<TimelineKind, string> = { look: 'Looks', palette: 'Palettes', fx: 'FX', scenery: 'Scenery', rig: 'Rig' }
