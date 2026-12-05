import { useMediaMatch } from './useMediaMatch'

/**
 * A coarse-pointer viewport under 600 px wide or high. It tests the window, not the device, and
 * matches live: a phone either way up, and an iPad in Split View or Slide Over while that narrow.
 * A full-screen iPad and a narrow window on the desk's own monitor do not match.
 */
export const PHONE_QUERY = '(pointer: coarse) and (max-width: 599px), (pointer: coarse) and (max-height: 599px)'

/** Whether this window is drawn as a phone. The one test for it: nothing else decides it. */
export function usePhone(): boolean {
  return useMediaMatch(PHONE_QUERY)
}
