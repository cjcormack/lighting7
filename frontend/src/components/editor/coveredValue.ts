import { createContext } from 'react'

/** What the open editor's cell covers, and the way back to it. */
export interface CoveredValue {
  /** *Whole Stage has 75%* */
  sentence: string
  /** Take the own value off, or null where the cell takes no edit. */
  onBack: (() => void) | null
}

/** The covered value of the cell an editor belongs to; null where its own value covers nothing. */
export const CoveredValueContext = createContext<CoveredValue | null>(null)
