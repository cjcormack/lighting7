import type { CheckAxis, CheckNudge, CheckPad } from '@/api/checkWsApi'

/**
 * Check's pad (phone-views plan D21): a drag nudges the fixture up off its locate. The desk keeps the
 * nudge and moves every pan and tilt unit by it; this only turns a drag into the nudge to send and says
 * where the pad's unit points.
 */

/** How many times finer a drag moves with *Fine* on. */
export const CHECK_PAD_FINE = 16

const NO_NUDGE: CheckNudge = { pan: 0, tilt: 0 }

function within(offset: number, axis: CheckAxis): number {
  return Math.max(axis.min - axis.locate, Math.min(axis.max - axis.locate, offset))
}

/** [nudge] kept so the pad's unit stays inside its range, as the desk keeps it. */
export function keepNudge(pad: CheckPad, nudge: CheckNudge): CheckNudge {
  return { pan: within(nudge.pan, pad.pan), tilt: within(nudge.tilt, pad.tilt) }
}

function along(axis: CheckAxis, offset: number): number {
  const span = axis.max - axis.min
  return span > 0 ? (axis.locate + offset - axis.min) / span : 0.5
}

/** Where the pad's unit points, each axis 0–1 along its range: pan left to right, tilt bottom to top. */
export function padPoint(pad: CheckPad, nudge: CheckNudge | null): { x: number; y: number } {
  const at = nudge ?? NO_NUDGE
  return { x: along(pad.pan, at.pan), y: along(pad.tilt, at.tilt) }
}

/**
 * The nudge a drag of [dx], [dy] pixels makes from [from], on a pad [width] by [height]: a drag across
 * the whole pad is the whole of the axis's travel, [CHECK_PAD_FINE] times less with [fine]. Up the
 * screen is up the tilt.
 */
export function dragNudge(
  pad: CheckPad,
  from: CheckNudge | null,
  dx: number,
  dy: number,
  width: number,
  height: number,
  fine: boolean,
): CheckNudge {
  const start = from ?? NO_NUDGE
  const gain = fine ? 1 / CHECK_PAD_FINE : 1
  const panPerPx = width > 0 ? ((pad.pan.max - pad.pan.min) / width) * gain : 0
  const tiltPerPx = height > 0 ? ((pad.tilt.max - pad.tilt.min) / height) * gain : 0
  return keepNudge(pad, { pan: start.pan + dx * panPerPx, tilt: start.tilt - dy * tiltPerPx })
}

/** The nudge *Centre* sends: the one that lands the pad's unit at the centre of both axes. */
export function centreNudge(pad: CheckPad): CheckNudge {
  return keepNudge(pad, { pan: pad.pan.centre - pad.pan.locate, tilt: pad.tilt.centre - pad.tilt.locate })
}

/** Whether two nudges are the same write, to a fine step. */
export function sameNudge(a: CheckNudge | null, b: CheckNudge | null): boolean {
  const x = a ?? NO_NUDGE
  const y = b ?? NO_NUDGE
  return Math.abs(x.pan - y.pan) < 1 / 512 && Math.abs(x.tilt - y.tilt) < 1 / 512
}
