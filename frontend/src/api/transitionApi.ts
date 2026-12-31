import type { EasingCurve } from '@/lib/easing'
import type { CueTarget, TransitionKind } from './cuesApi'
import type { PreviewScenery, SceneryState } from './sceneryApi'

/** `GET …/cue-stacks/{sid}/transition`: what a GO to one entry does and when, in ms after the GO. */
export interface CueTransition {
  stackId: number
  entryId: number
  cueId: number
  /** The entry it goes from; null from nothing. */
  fromEntryId?: number | null
  /** False off the running project: the stored lanes, and nothing they move. */
  rigLoaded: boolean
  /** The cue's own fade and curve. */
  fadeMs: number
  curve: EasingCurve
  /** When the last lane that moves something ends; null where only the running rig could say. */
  lengthMs?: number | null
  followMs?: number | null
  /** Every kind, in order. */
  kinds: TransitionKindRead[]
  /** Effects both cues have, which run through the GO. */
  runsOn?: TransitionFx[]
  scenery: TransitionSceneryMove[]
  /** Heads that move in the dark after this GO, for a later cue. */
  dark: TransitionDarkMove[]
  revision?: number
}

export interface TransitionKindRead {
  kind: TransitionKind
  /** The cue has a lane for the whole kind. */
  own: boolean
  times: TransitionTimes
  /** The places in its own roll of the heads that run when the kind does. */
  steps?: number[]
  rows?: TransitionRow[]
}

export interface TransitionFx {
  name: string
  on: string
}

/** A lane a field came from: its target's, or the whole kind's with none. */
export interface TransitionSource {
  target?: CueTarget | null
}

/** When a lane's first head runs, and which lane each field came from; no source is the cue's own. */
export interface TransitionTimes {
  startMs: number
  timeMs: number
  curve: EasingCurve
  settingsAt: 'START' | 'HALF' | 'END'
  /** How much later each head starts than the one before it in [order]. */
  perHeadMs: number
  order: string
  colourPath: 'STRAIGHT' | 'SHORT' | 'LONG'
  startFrom?: TransitionSource | null
  timeFrom?: TransitionSource | null
  curveFrom?: TransitionSource | null
  settingsFrom?: TransitionSource | null
  perHeadFrom?: TransitionSource | null
  orderFrom?: TransitionSource | null
  pathFrom?: TransitionSource | null
}

export interface TransitionRow {
  target: CueTarget
  name: string
  /** The rig has no such target. */
  missing?: boolean
  /** The cue has a lane for exactly this. */
  own?: boolean
  times: TransitionTimes
  /** Where its heads start one after another, each one's place: `perHeadMs` later a step. */
  steps?: number[]
  /** On a group, how many of its fixtures change, of how many it has. */
  heads?: number | null
  of?: number | null
  changes?: TransitionChange[]
  /** On a group, the heads that do otherwise; on a fixture with a lane of its own, its cells timed apart from it. */
  rows?: TransitionRow[]
  /** On FX in and FX out, the effects that come or go by this target's lanes. */
  fx?: TransitionFx[]
}

export interface TransitionChange {
  attribute: string
  name: string
  /** Over the lane; at once at `atMs`; or already there, set in the dark. */
  how: 'FADE' | 'STEP' | 'AT_GO' | 'AT_END' | 'IN_PLACE'
  atMs?: number | null
  from?: TransitionValue | null
  to?: TransitionValue | null
  /** Each colour's way across, evenly spaced over the fade's progress. */
  paths?: string[][]
}

export interface TransitionValue {
  text: string
  /** 0 to 255, and the highest head's where they differ. */
  level?: number | null
  levelMax?: number | null
  colour?: string | null
}

export interface TransitionSceneryMove {
  elementUuid: string
  name: string
  from: SceneryState
  to: SceneryState
  timeMs: number
}

export interface TransitionDarkMove {
  heads: string[]
  families: string[]
  startMs: number
  timeMs: number
  forEntryId: number
  forLabel: string
  /** A follow fires that cue before the heads are there, so its GO lands them. */
  tooQuick?: boolean
}

/** `GET …/cue-stacks/{sid}/transition/frames`: the stage through a GO, `frameCount` frames evenly over `lengthMs`, without its effects. */
export interface TransitionFrames {
  stackId: number
  entryId: number
  fromEntryId?: number | null
  lengthMs: number
  frameCount: number
  /** The channels that hold one level throughout. */
  still: { universe: number; channel: number; value: number }[]
  moving: { universe: number; channel: number }[]
  /** Base64: frame after frame, a byte for each of `moving`. */
  levels: string
  /** Each move from the GO, over its own time. */
  scenery: PreviewScenery[]
}

export interface PlayTransitionResponse {
  stackId: number
  entryId: number
  fromEntryId?: number | null
}
