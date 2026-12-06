import { pathHasSegment } from './navMatch'

/**
 * The phone views' paths. `projects/:id/phone` is Phone home, and the views
 * it opens sit under it. A phone view draws without the app's chrome on any screen; Show and Busk
 * draw that way only on a phone.
 */

export function phoneHomePath(projectId: number): string {
  return `/projects/${projectId}/phone`
}

export function phoneCheckPath(projectId: number): string {
  return `${phoneHomePath(projectId)}/check`
}

export function phoneNotesPath(projectId: number): string {
  return `${phoneHomePath(projectId)}/notes`
}

export function phoneControlPath(projectId: number): string {
  return `${phoneHomePath(projectId)}/control`
}

/** A phone view, or the bare `/phone` redirect. */
export function isPhoneViewPath(pathname: string): boolean {
  return pathHasSegment(pathname, '/phone')
}

/** Show or Busk, which a phone draws as a phone view. */
export function isPhoneLivePath(pathname: string): boolean {
  return pathHasSegment(pathname, '/show') || pathHasSegment(pathname, '/busk')
}

/** Where *Home* goes from [pathname]: the Phone home of the project the path names, else the current one's. */
export function phoneHomePathOf(pathname: string): string {
  const match = /^\/projects\/(\d+)(?:\/|$)/.exec(pathname)
  return match ? phoneHomePath(Number(match[1])) : '/phone'
}
