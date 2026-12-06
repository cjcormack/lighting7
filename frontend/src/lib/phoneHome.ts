import type { ArtNetReachability } from '@/api/artNetWsApi'
import type { RigDot } from './projectSwitch'

/** Phone home's status lines, as words. */

const plural = (n: number, noun: string) => `${n} ${noun}${n === 1 ? '' : 's'}`

const OUTPUT_WORD: Record<RigDot, string> = {
  sending: 'Sending',
  held: 'Held by its venue',
  blackout: 'Blacked out',
  offline: 'Offline',
}

/** How many of the live project's Art-Net controllers answer; null before the desk has said. */
export function controllersLineOf(reachability: ArtNetReachability | null): string | null {
  if (reachability == null) return null
  if (!reachability.polling) return 'Art-Net not polled'
  const { controllers } = reachability
  if (controllers.length === 0) return 'No controllers'
  const answering = controllers.filter((c) => c.state === 'REACHABLE').length
  return `${answering} of ${plural(controllers.length, 'controller')}`
}

/** *Sending · GM 100% · 4 of 4 controllers*: whether the rig sends, the grand master, the controllers. */
export function outputLineOf(dot: RigDot, grandMaster: number, reachability: ArtNetReachability | null): string {
  return [OUTPUT_WORD[dot], `GM ${Math.round(grandMaster)}%`, controllersLineOf(reachability)]
    .filter((part) => part != null)
    .join(' · ')
}

/** What the programmer holds: its value count, and Blind. */
export function programmerLineOf(entryCount: number, blind: boolean): string {
  const held = entryCount === 0 ? 'Empty' : plural(entryCount, 'value')
  return blind ? `${held} · Blind` : held
}

/** The Show tile's face: its stack count, read only while the project is on the rig. */
export function stacksFaceOf(stackCount: number | undefined): string | undefined {
  return stackCount == null ? undefined : plural(stackCount, 'stack')
}

/** The Control tile's face: how many fixtures and groups the rig has to set. */
export function controlFaceOf(fixtureCount: number | undefined, groupCount: number | undefined): string | undefined {
  if (fixtureCount == null || groupCount == null) return undefined
  return `${plural(fixtureCount, 'fixture')} · ${plural(groupCount, 'group')}`
}
