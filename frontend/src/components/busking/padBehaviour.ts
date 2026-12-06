import type { BuskPad } from '@/api/buskApi'
import type { HeldRecord } from '@/api/handApi'
import type { CueRing } from '@/api/cueHoldsApi'
import type { CueStack } from '@/api/cueStacksApi'
import type { FxPresence } from './buskingTypes'
import type { StackHolding } from './stackPad'
import type { RunningControls } from './RunningStrip'

/**
 * What a pad does and how it lights, handed down from the view that owns the selection and the
 * queries.
 *
 * One object rather than four props because it is threaded through two layers of pure layout
 * (`BuskPage` → `BuskBankCluster`) that have no opinion about any of it.
 */
export interface PadBehaviour {
  /** A template or Look pad's ring, from the desk's resolved applied state. */
  presenceOf: (pad: BuskPad) => FxPresence
  /**
   * A cue pad's ring (cue model plan D11): solid while a press holds the cue loose — what the next
   * press lets go of — and outline while only a stack holds it.
   */
  cueRing: (pad: BuskPad) => CueRing
  /**
   * Whether the busk pair names any target. Without one a ring cannot say which way a press goes —
   * a per-fixture palette or a Look lands on its own heads — so the hold menu names both.
   */
  hasSelection?: boolean
  onPress: (pad: BuskPad) => void
  /**
   * *Apply as values* (apply-model plan D8): a palette's or Look's literals and Local effects over
   * the busk selection, with no layer — ⌥click and the hold menu's second item. A cue has none.
   */
  onApplyValues?: (pad: BuskPad) => void
  /** Long press: the pad's hold menu — the tap's verb, *Apply as values*, *Pick up* and *View*. */
  onInspect: (pad: BuskPad) => void
  /** The pad's *Pick up*: this record into the desk's hand (multi-screen plan §3.5). */
  onPickUp: (pad: BuskPad) => void
  /**
   * Place what the hand holds as a new pad on this bank, and let go.
   *
   * Threaded here rather than read from `useBuskEdit` for the reason the other four are: the
   * append needs `projectId` and the page id, which the view owns and the two layers of pure
   * layout between it and a bank do not.
   */
  onHandPlace: (bankId: number, bankName: string, held: HeldRecord) => void
  /** A stack pad's stack as the stack list holds it, for its live face (lighting7 busk-stack plan D9). */
  stackOf?: (pad: BuskPad) => CueStack | undefined
  /** A stack pad's menu *Back*: the stack one cue back. */
  onStackBack?: (pad: BuskPad) => void
  /** A stack pad's menu *Release*: the stack stopped over its release time. */
  onStackRelease?: (pad: BuskPad) => void
  /** The stack holding a cue pad's cue, named under it while only a stack holds it. */
  stackHolding?: (pad: BuskPad) => StackHolding | null
  /**
   * The held-by line's tap: the stack's card on the page, else its pad, highlighted, else the Running
   * overview panel opened at its card (`revealStackOnPage`).
   */
  onRevealStack?: (stackId: number) => void
  /** The live stacks and the card buttons' requests, for a Running bank on the page. */
  running?: RunningControls
}
