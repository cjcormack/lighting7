/**
 * The desk's fade curves, as the browser draws them: each maps a fade's time, 0 to 1, to how much of
 * it is done. The mirror of `dmx/EasingCurve.kt`, both held to
 * `src/test/resources/dmx/easingCurves.fixture.json`.
 */
const EASING = {
  LINEAR: (t) => t,
  SINE_IN: (t) => 1 - Math.cos((t * Math.PI) / 2),
  SINE_OUT: (t) => Math.sin((t * Math.PI) / 2),
  SINE_IN_OUT: (t) => (1 - Math.cos(Math.PI * t)) / 2,
  QUAD_IN: (t) => t * t,
  QUAD_OUT: (t) => 1 - (1 - t) ** 2,
  QUAD_IN_OUT: (t) => (t < 0.5 ? 2 * t * t : 1 - (2 - 2 * t) ** 2 / 2),
  CUBIC_IN: (t) => t ** 3,
  CUBIC_OUT: (t) => 1 - (1 - t) ** 3,
  CUBIC_IN_OUT: (t) => (t < 0.5 ? 4 * t ** 3 : 1 - (2 - 2 * t) ** 3 / 2),
  STEP: (t) => (t < 1 ? 0 : 1),
  STEP_HALF: (t) => (t < 0.5 ? 0 : 1),
} satisfies Record<string, (t: number) => number>

export type EasingCurve = keyof typeof EASING

/** Every curve, in the desk's order. */
export const EASING_CURVES = Object.keys(EASING) as EasingCurve[]

/** How much of a fade on [curve] is done at [t], both 0 to 1. */
export function ease(curve: EasingCurve, t: number): number {
  return EASING[curve](t)
}
