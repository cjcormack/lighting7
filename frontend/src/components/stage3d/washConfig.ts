import { GOBO_BLUR_LEVELS, GOBO_TILE_PX } from './goboAtlas'

// Stage-3D atmosphere tuning. These are code-level knobs, not UI settings — tweak the values here.
// Read by the beam volumes (`beamShaders.ts`, through `StageEmitters`) and the surface shader.
// How much of a UV source shows, `UV_VISIBLE_SHARE`, is in `lib/colourMath.ts`: the 2D surfaces import
// that module, and must not load three.js through this one.

/** How dense the haze is: the prototype's haze slider at its default. 0 = surfaces only (no haze
 *  in the air); higher is a smokier room. Surface pools are unaffected. */
export const HAZE_LEVEL = 0.5

// — axial profile ——————————————————————————————————————————————————
// The prototype's (see `scene/surfaceShader.ts`). A beam is densest by its lamp and thins along its
// throw (VOL_AXIAL_FADE) and as it spreads (VOL_SPREAD); a pool falls off with distance from the
// aperture. Both roll off by `1 − exp(−light)` and are encoded before they blend, so overlapping
// beams and pools add as the eye sees them.

// — focal model ————————————————————————————————————————————————————
// Focus maps the fixture's focus channel to a focal *distance* from the
// aperture (resolveDeclaredFocusDistance / resolveFocusDistance in beamOptics);
// the edge's penumbra and the in-air gobo's blur both grow with the blur a point
// sees, the relative focus error |f − d| / f along the axis times the type's
// depth of field (focusBlur in beamMask, fixture-optics plan D9). Only the edge
// was tuned to it (DEPTH_OF_FIELD in bodies/archetype.ts, and beamMask's
// FOCUS_SPREAD_MAX); the gobo follows the edge: each of its blur levels is a
// Gaussian as wide as the edge at the blur that reads it (goboAtlas.ts's
// goboLevelSigma, stage-light plan session 4).

/** A gobo tile's texels across the field's radius. A blur `b` field radii wide
 *  spans `b ×` this many texels, and the gobo is read at level log2(1 + b × this),
 *  whose Gaussian (`goboLevelSigma`) makes its edge as wide as the pool's. The blur
 *  is the relative-error one since fixture-optics session 1 (a 24 m Revolution one
 *  DMX step off focus is about level 3). */
export const GOBO_BLUR_TEXELS = GOBO_TILE_PX / 2

/** The blurriest gobo level (`goboAtlas.ts`'s [GOBO_BLUR_LEVELS], 0 sharp): about a field radius, mush. */
export const FOCUS_LOD_MAX = GOBO_BLUR_LEVELS - 1

// — volumetric beam ————————————————————————————————————————————————
// Every beam in the air is a raymarched volume since stage-view plan session 6 (the silhouette
// shell an open beam used to be could not show a soft edge, an iris or a segment's rectangle), and
// a gobo breaks it into sub-beams through the haze.

/** March samples per fragment at dpr ≤ 1.5; high-dpr displays drop a third
 *  (fill quadruples at dpr 2, so trade depth for area). Compile-time max 16. */
export const VOLUMETRIC_STEPS = 12

/** The air's gain: the marched density integral, times the beam's colour × level and the haze,
 *  goes through `1 − exp(−gain × …)` — the prototype's 0.11. */
export const VOL_GAIN = 0.11

/** How fast the air thins as a beam spreads, per metre of beam radius: density falls as
 *  1 / (VOL_SPREAD_NEAR + VOL_SPREAD · r). */
export const VOL_SPREAD = 2.5

/** The spread divisor at the apex: what keeps a beam finite where its radius is zero. */
export const VOL_SPREAD_NEAR = 0.15

/** How much of the air's density is gone by the end of the beam: density falls as
 *  1 − fade · (axial / length) along the throw. */
export const VOL_AXIAL_FADE = 0.55

/** Base blur level for in-air gobo samples; the defocus level adds on top. 0
 *  keeps the pattern crisp for the full throw — the stylised "consistent cone"
 *  look. The march reads no pixel footprint, so raise this if fine gobos
 *  (dots/stars) shimmer or alias at long throw, or if march banding shows
 *  through the jitter. */
export const VOL_LOD_BASE = 0.0

// — UV glow ————————————————————————————————————————————————————————

/**
 * How brightly a finish that glows answers UV, against white light of the same level on white.
 * Judged in `?profileHarness=uv` with `UV_VISIBLE_SHARE` at 0.06. Under a full flood 5 m away a white
 * glow comes out at 92% of the wash's encoded white, and orange, pink and green paint keep their
 * hue; from 0.4 up the roll-off bleaches them. The flood's own violet on a white cyc stays far darker
 * than any glow.
 */
export const UV_GLOW_GAIN = 0.3
