import { Euler, Quaternion, Vector3 } from 'three'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import { worldPositionFor } from '@/lib/stageCoords'
import type { BodySpec } from './bodies/archetype'
import { bodyFrames, cannonTube } from './bodies/bodyGeometry'
import type { Mount } from './bodies/mount'
import { staticHeadQuaternion } from './FixtureModel'

/**
 * Where a cannon's tube [tube] of [tubes] fires from and along, in R3F space: the muzzle of the tube
 * the body draws (`cannonTube`), posed as `FixtureModel` poses the body (placement, mount lift, then
 * mount, yoke and head turns about the head's pivot), so the confetti leaves the tube on screen
 * whichever way the unit is focused. A body that is not a cannon throws from its emitting face. A
 * mover uses its base orientation only, not its live pan and tilt. Null for a patch with no stage
 * position.
 */
export function cannonMuzzle(
  patch: FixturePatch,
  riggings: RiggingDto[],
  spec: BodySpec,
  mount: Mount,
  tube: number,
  tubes: number,
): { at: [number, number, number]; dir: [number, number, number] } | null {
  if (patch.stageX == null || patch.stageY == null) return null
  const yaw = ((patch.baseYawDeg ?? 0) * Math.PI) / 180
  const pitch = ((patch.basePitchDeg ?? 0) * Math.PI) / 180
  const roll = ((patch.baseRollDeg ?? 0) * Math.PI) / 180
  const frames = bodyFrames(spec, mount)

  let root: Vector3
  let axis: Vector3
  if (spec.archetype === 'cannon') {
    const side = tubes > 1 ? (tube / (tubes - 1)) * 2 - 1 : 0
    const t = cannonTube(spec, side)
    axis = new Vector3(...t.dir)
    root = new Vector3(...t.root).addScaledVector(axis, t.length)
  } else {
    axis = new Vector3(0, spec.emitAxis, 0)
    root = axis.clone().multiplyScalar(spec.lengthM / 2)
  }

  const isMover = spec.archetype === 'mover'
  const mountTurn = isMover
    ? new Quaternion().setFromEuler(new Euler(pitch, yaw, roll, 'YXZ'))
    : new Quaternion()
  const yokeTurn = new Quaternion().setFromEuler(new Euler(0, isMover ? 0 : yaw, 0))
  const headTurn = staticHeadQuaternion(pitch, roll, !isMover)
  const turn = mountTurn.multiply(yokeTurn)

  const origin = root
    .applyQuaternion(headTurn)
    .add(new Vector3(0, frames.pivotY, 0))
    .applyQuaternion(turn)
    .add(worldPositionFor(patch, riggings))
    .add(new Vector3(0, frames.standLiftM, 0))
  axis.applyQuaternion(headTurn).applyQuaternion(turn).normalize()
  return { at: [origin.x, origin.y, origin.z], dir: [axis.x, axis.y, axis.z] }
}
