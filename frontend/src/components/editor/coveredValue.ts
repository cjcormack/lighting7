import { createContext } from 'react'

/** What the open editor's cell covers, and where its own value can go. */
export interface CoveredValue {
  /** *Whole Stage has 75%* */
  sentence: string | null
  /** Take the own value off, or null where the cell takes no edit. */
  onBack: (() => void) | null
  /** Put the own value into the Look beneath it, for every cue using that Look; null where there is none to take it. */
  onPut: (() => void) | null
}

/** The covered value of the cell an editor belongs to; null where it covers nothing and has nowhere to go. */
export const CoveredValueContext = createContext<CoveredValue | null>(null)
