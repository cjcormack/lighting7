import { createContext, useContext } from 'react'

/**
 * Where *Home* goes while `Layout` draws the route as a phone view: a phone
 * route on any screen, or Show and Busk on a phone. Null otherwise, and outside `Layout`.
 *
 * `Layout` decides it once from `usePhone()` and the path; the `ShowHeader` and the arms of a live
 * route that draw no header read it here, so none of them tests for a phone itself.
 */
export const PhoneChromeContext = createContext<string | null>(null)

/** The Phone home path while the route is drawn as a phone view, else null. */
export function usePhoneHomeLink(): string | null {
  return useContext(PhoneChromeContext)
}
