import type { CheckState } from '@/api/checkWsApi'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import type { LanternIndex } from './lanterns'
import { formatPatchAddress } from './patchAddress'
import { worldPositionLighting } from './stageCoords'

/** The card for the fixture up: the bar and its place on it, the name, then type, address, lantern and gel. */
export interface CheckCard {
  key: string
  place: string
  name: string
  details: string[]
}

export function checkCardOf(
  check: Pick<CheckState, 'current' | 'list'>,
  patches: readonly FixturePatch[] | undefined,
  riggings: readonly RiggingDto[] | undefined,
  lanterns: LanternIndex,
): CheckCard | null {
  if (check.current == null) return null
  const byKey = new Map((patches ?? []).map((p) => [p.key, p]))
  const patch = byKey.get(check.current)
  if (patch == null) return { key: check.current, place: '', name: check.current, details: [] }

  const rigging = patch.riggingUuid != null ? riggings?.find((r) => r.uuid === patch.riggingUuid) : undefined
  let place: string
  if (rigging != null) {
    const along = check.list.filter((key) => byKey.get(key)?.riggingUuid === rigging.uuid)
    place = `${rigging.name} · ${along.indexOf(patch.key) + 1} of ${along.length} ${barStartOf(rigging)}`
  } else {
    place = 'On no bar'
  }
  const lantern = patch.lanternType != null ? lanterns.byId.get(patch.lanternType)?.name : undefined
  const details = [
    patch.model ?? patch.fixtureTypeKey,
    formatPatchAddress(patch.universe, patch.startChannel),
    lantern,
    patch.gelCode ?? undefined,
  ].filter((d): d is string => d != null && d !== '')
  return { key: patch.key, place, name: patch.displayName, details }
}

const AXIS_EPSILON = 1e-6

/**
 * Which way the desk's *By bar* order reads [rigging], as `show/CheckList.kt` reads it off the
 * rigging's local x: from stage left on a bar across the stage, from downstage on one running up and
 * down it, and from the bottom on one standing on end. [descending] is whether that is from the end
 * of greater offset.
 */
export function barDirectionOf(rigging: RiggingDto): { from: string; descending: boolean } {
  const origin = worldPositionLighting({ stageX: 0, stageY: 0, stageZ: 0, riggingUuid: rigging.uuid }, [rigging])
  const end = worldPositionLighting({ stageX: 1, stageY: 0, stageZ: 0, riggingUuid: rigging.uuid }, [rigging])
  if (origin == null || end == null) return { from: 'from SL', descending: false }
  const x = end.x - origin.x
  const y = end.y - origin.y
  const z = end.z - origin.z
  if (Math.abs(x) > AXIS_EPSILON) return { from: 'from SL', descending: x > 0 }
  if (Math.abs(y) > AXIS_EPSILON) return { from: 'from downstage', descending: y < 0 }
  return { from: 'from the bottom', descending: z < 0 }
}

/** The end of [rigging] the desk's *By bar* order starts from (`barDirectionOf`). */
export function barStartOf(rigging: RiggingDto): string {
  return barDirectionOf(rigging).from
}
