// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { Box3, Group, Mesh } from 'three'
import type { FixturePatch } from '@/api/patchApi'
import { bodySpecFor, type BodyInput } from './bodies/archetype'
import { bodyFrames, bodyGeometry } from './bodies/bodyGeometry'
import type { Mount } from './bodies/mount'
import { cannonMuzzle } from './cannonMuzzle'
import { staticHeadQuaternion } from './FixtureModel'

const SPEC = bodySpecFor({
  kind: 'EFFECT',
  typeKey: 'equinox-twin-shot-mkii',
  typeName: 'Equinox Twin Shot MKII',
  hasTilt: false,
  colourElements: [],
  acceptsBeamAngle: false,
  acceptsLength: false,
  beamEdge: undefined,
  lengthM: null,
  widthM: null,
  heightM: null,
} as BodyInput)

function patch(over: Partial<FixturePatch> = {}): FixturePatch {
  return { key: 'cannon', stageX: 1, stageY: 2, stageZ: 3, riggingUuid: null, baseYawDeg: 0, basePitchDeg: 0, ...over } as FixturePatch
}

/** The drawn head's world box, through FixtureModel's nesting: placement, mount, yoke, head. */
function drawnHead(p: FixturePatch, mount: Mount): Box3 {
  const rad = (d: number | null | undefined) => ((d ?? 0) * Math.PI) / 180
  const frames = bodyFrames(SPEC, mount)
  const placement = new Group()
  placement.position.set(p.stageX!, p.stageZ!, -p.stageY!)
  const mountGroup = new Group()
  mountGroup.position.set(0, frames.standLiftM, 0)
  const yoke = new Group()
  yoke.rotation.set(0, rad(p.baseYawDeg), 0)
  const head = new Group()
  head.position.set(0, frames.pivotY, 0)
  head.quaternion.copy(staticHeadQuaternion(rad(p.basePitchDeg), rad(p.baseRollDeg), true))
  head.add(new Mesh(bodyGeometry(SPEC, mount, 'full').head.clone()))
  yoke.add(head)
  mountGroup.add(yoke)
  placement.add(mountGroup)
  placement.updateMatrixWorld(true)
  return new Box3().setFromObject(placement)
}

describe('cannonMuzzle', () => {
  it('fires each tube from its own muzzle, along the way the drawn body points', () => {
    const p = patch({ basePitchDeg: -90 })
    const a = cannonMuzzle(p, [], SPEC, 'stand', 0, 2)!
    const b = cannonMuzzle(p, [], SPEC, 'stand', 1, 2)!
    const box = drawnHead(p, 'stand')
    // Pitched −90 the tubes point up: both muzzles are at the top of the drawn tubes, either side.
    for (const m of [a, b]) {
      expect(m.dir[1]).toBeGreaterThan(0.95)
      expect(m.at[1]).toBeCloseTo(box.max.y, 1)
    }
    expect(a.at[0] - p.stageX!).toBeLessThan(-0.03)
    expect(b.at[0] - p.stageX!).toBeGreaterThan(0.03)
    expect(Math.sign(a.dir[0])).toBe(-Math.sign(b.dir[0]))
  })

  it('follows the body at its base pitch and yaw: level downstage at 0, turned by the yaw', () => {
    const level = cannonMuzzle(patch(), [], SPEC, 'hang', 0, 2)!
    expect(level.dir[2]).toBeGreaterThan(0.95)
    expect(level.at[2]).toBeCloseTo(drawnHead(patch(), 'hang').max.z, 1)

    const turned = patch({ baseYawDeg: 90 })
    const t = cannonMuzzle(turned, [], SPEC, 'hang', 1, 2)!
    expect(Math.abs(t.dir[0])).toBeGreaterThan(0.95)
    const box = drawnHead(turned, 'hang')
    expect(t.at[0]).toBeCloseTo(t.dir[0] > 0 ? box.max.x : box.min.x, 1)
  })

  it('answers nothing for an unplaced patch', () => {
    expect(cannonMuzzle(patch({ stageX: null }), [], SPEC, 'hang', 0, 2)).toBeNull()
  })
})
