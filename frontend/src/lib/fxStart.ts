/**
 * Where an FX is in its cycle when it is pressed (moving-head-fx plan D13). The desk anchors it
 * (`fx/FxStart.kt`); the editor only writes the choice. `NEXT_BAR` is *Next 4th beat*: every fourth
 * of the master's beats, counted from its last Resync.
 */
export type FxStart = 'FREE' | 'RESTART' | 'NEXT_BEAT' | 'NEXT_BAR'

/** The editor's word for the choice. */
export const FX_START_LABEL = 'Starts'

/** *Starts*' options, in the order the editor offers them. */
export const FX_START_OPTIONS: readonly { value: FxStart; label: string }[] = [
  { value: 'FREE', label: 'In step' },
  { value: 'RESTART', label: 'From the top' },
  { value: 'NEXT_BEAT', label: 'Next beat' },
  { value: 'NEXT_BAR', label: 'Next 4th beat' },
]
