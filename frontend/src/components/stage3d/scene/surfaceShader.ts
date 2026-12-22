import {
  AdditiveBlending,
  Color,
  DataArrayTexture,
  DataTexture,
  DoubleSide,
  FloatType,
  FrontSide,
  NearestFilter,
  RGBAFormat,
  ShaderMaterial,
  Texture,
  UnsignedByteType,
  Vector2,
  Vector3,
  Vector4,
} from 'three'
import { BEAM_FOCUS_GLSL, BEAM_MASK_GLSL } from '../beamMask'
import { getGoboTexture } from '../goboAtlas'
import { GOBO_LAYERS_GLSL } from '../goboLayers'
import { FOCUS_LOD_MAX, GOBO_BLUR_TEXELS, UV_GLOW_GAIN } from '../washConfig'
import { LANDING_GLSL, REACH_EPS_M } from './landing'
import { getMaskAtlasTexture } from './maskAtlas'
import { lobeDefines, LOBES_GLSL, lobeUniformValues } from './lobes'
import { BEAM_FRAME_GLSL, LIGHT_TEXELS, MAX_LIGHT_BUDGET, UNPACK_EDGE_IRIS_GLSL, UNPACK_FOCUS_GLSL } from './lightTable'
import { COLLIDER_TEXELS, LIST_TEXELS, makeColliderSet, OCCLUSION_GLSL, type ColliderSet } from './occlusion'
import { PLEAT_GLSL, pleatUniformValues, type PleatShape } from './pleat'
import type { FinishPattern, PartFinish } from './sceneParts'
import { MUSLIN_TRANSMITTANCE, SEE_THROUGH_GLSL, type SurfaceDraw } from './seeThrough'
import { SCRIM_THREAD_SHARE } from './scrimOpen'
import type { WorkLightLevels } from './workLights'

/**
 * The **light-array receiver** (stage-view plan session 3): one shader for every surface a beam
 * lands on — the venue and set elements, the regions, the stage floor and its back wall — looping
 * over the live lights in the canvas's light table ([`lightTable.ts`](./lightTable.ts)) rather than
 * each beam drawing a "cookie" per receiver. Its cost is pixels × lights, which is what the light
 * budget caps; it has no cap on receivers, which the cookie instances had (16 regions, and a floor
 * and one wall).
 *
 * Per light and fragment: inside the cone from the beam's **apex** (behind its aperture — stage-view
 * plan session 6) and facing the light — then the beam's cross-section, `beamMask`
 * (`../beamMask.ts`), the one the haze is shaped by: its field circle or a segment's rectangle, its
 * iris, and an edge softened by the family and spread by how far the surface sits from the focal
 * plane, which is measured along the axis from the aperture — and then **shadowed**, by what the
 * segment from the fragment to the lamp keeps through the colliders in that light's cone
 * (`occlusion.ts`, stage-light plan session 3): nothing past a solid one, so a flat shadows the wall
 * behind it, and a share through a net or a cut cloth's hole (scrim plan D8), so a flat front light
 * lights the set through a gauze. A light whose cone reaches more colliders than its list holds falls
 * back to where its beam lands (`landing.ts`'s two planes, which the haze still reads), times the
 * transmitting colliders its list still names. A pool **falls off with distance from the aperture** — as
 * the square of it out to [FALLOFF_KNEE_M], the prototype's throws, and linearly past it, as an eye
 * adapted to the stage sees a long throw rather than as a meter reads it — and is as bright as its
 * beam is narrow: the light is spread over the footprint, radius `da · tan(half
 * field)`: a beam narrower than 20° lands brighter by the area it does not spread over, so a 15°
 * spot still reaches the back of the stage from the balcony. A wider beam lands as the prototype
 * drew it (`da` at least 0.3 m, the gain capped for a pinspot).
 *
 * **Gobos land too** (fixture-optics plan session 4, D10): a light carrying gobo layers (texel 4,
 * `../goboLayers.ts`) samples the atlas in the same frame the mask cuts in, turned by each layer's
 * angle, multiplied over the mask — so the blades, the iris and an oval cut the gobo as they cut the
 * pool — at the blur level of the focus blur the edge is softened by, or of the pixel's footprint
 * where that is wider. The haze samples it through the same function, so a gobo sharp in the air at
 * a distance is sharp on a wall at that distance. A drape's folds shadow each other (stage-light plan D7, `PLEAT`):
 * the fold is a known sine in the part's own frame — the mesh's model matrix — so `pleat.ts`'s
 * `foldLight` answers whether a crest stands between the point and the lamp, and its troughs see
 * less of the room's ambient.
 *
 * The colour (stage-light plan D6): every light, the room's ambient and the material's own fill
 * summed, times the finish **and nothing else** — a `#111` serge reflects its own 0.6 % — plus, per
 * light, the finish's sheen and specular (`lobes.ts`, session 4: Oren–Nayar shapes the diffuse, the
 * Charlie sheen and GGX add over it, uncoloured by the albedo but for the sheen's own hue), exposed by
 * [SURFACE_LIGHT_GAIN] and rolled off once by `1 − exp(−·)` **on the luminance**, the chroma kept
 * ([rollOff]), and encoded. So two pools overlapping add as the eye sees them, a wall under the whole
 * rig is bright rather than a flat blown-out plate, a white pool on a red drape is red, and a colour
 * too bright to keep runs towards white rather than towards another hue. What makes black serge show
 * a spot is the exposure, not a reflectance floor: the finishes keep their own range.
 *
 * **Work lights** (stage-view menu plan D6, D7; `workLights.ts`) add a lift to the material's
 * directional fill, through the fill's own direction term so faces turned different ways still read
 * differently. Only the lift's share sees a floor albedo — `max(albedo, uLiftAlbedoFloor)` — so
 * black serge shows its folds as a dark grey while every light still sees the finish's own: a spot
 * on it is exactly as bright with work lights on as off. With the lift at 0 the term is an exact
 * 0, and off draws what it drew before there was a switch.
 *
 * **Paint** (scrim plan D4, D5, `PAINT`): a painted cloth or flat samples its images as its albedo,
 * in place of the finish's colour and pattern — the front image on its downstage face, the back on
 * its upstage one — and every light, the fill and the lift then treat it as any albedo. The lobes'
 * uniforms are the material's, built from the finish colour, so a painted velour's faint grazing
 * sheen keeps the finish's tint rather than the picture's (left for the tuning session). A part
 * says which of its faces are painted by a vertex attribute (`aPaintFace`, [PAINT_FACE_ATTRIBUTE]:
 * 1 the downstage face, −1 the upstage, 0 an edge), which a two-sided cloth's back face flips
 * through `gl_FrontFacing`. An image pixel below half opacity is a **hole**, whichever side's image
 * it is in: the fragment is discarded on both faces, so a cut-out reads from the house and from
 * behind. Holes are cut in the surface only; the shadows, beams and haze pass them from session 3.
 * The textures arrive later than the material (`paintTextures.ts`), so they are uniforms beside a
 * flag of which have loaded ([setPaintTextures]); until then, and for good when an image is missing,
 * the face draws its finish.
 *
 * **Seeing through** (scrim plan session 4, D6, D9; `seeThrough.ts` holds the twins). A **scrim**
 * (`SCRIM`, a net) is a premultiplied blend over what is behind it, writing no depth, covering
 * `1 − open(θ_eye)^gather` of the pixel — θ_eye from the cloth's own normal (the fold's normal is
 * not it: a gathered net's folds are its layers) to the eye, or the camera's axis on an orthographic
 * section — so the light that lands behind it shows through by the same `open(θ)` that let it in. Its
 * threads take a light's incidence through `scrimThreadLight`: a front light wraps them, a light
 * behind glows through them. A **translucent** cloth (`TRANSLUCENT`, muslin) stays opaque, and every
 * light behind the face drawn — which every other surface skips — adds its irradiance through
 * `translucentTint`, τ times this face's paint times the other face's (white unpainted), with no
 * lobes and no fold shadow. The occlusion test lets that light through the cloth's own box (the
 * fragment is within its skin of the face it leaves by), and a light beyond any other solid box is
 * still stopped. Velour and canvas carry neither define, so nothing behind them lights them.
 *
 * **UV glow** (UV light plan D7, D8, `GLOW`): a finish that fluoresces sums each light's UV
 * (`uLightExtra`) through the factor its pool lands by, so the mask, gobos, shadows and folds shape
 * the glow as they shape the light, and adds it in the glow's colour before the roll-off. A
 * painted face glows in its paint's colours. It takes no lobes: a glow leaves evenly. A net's
 * threads glow from either side; a muslin glows only on the face the light reaches first. Only
 * lights carry UV, so the ambient, the fill and the work lights raise no glow.
 */

/**
 * The room's light on every surface, and the exposure the summed light is rolled off at. The
 * exposure is what makes black serge show a spot; the ambient and the materials' fills are set
 * against it, so what no beam reaches — the house, a housing — stays near black.
 */
export const SURFACE_AMBIENT = 0.003
export const SURFACE_LIGHT_GAIN = 4.4

/**
 * The albedo the work lights' lift reflects at least (D7): about 4 %, judged in
 * `?profileHarness=cyc` with black serge beside the white cyc until the serge's folds read. Lights
 * never see it.
 */
export const LIFT_ALBEDO_FLOOR = 0.04

/** The weights a colour's luminance is read with: Rec. 709, the canvas's linear working space. */
export const LUMA: readonly [number, number, number] = [0.2126, 0.7152, 0.0722]

/**
 * The roll-off ([ROLL_OFF_GLSL]'s twin): `1 − exp(−Y)` on the luminance `Y`, the colour scaled by
 * as much, so it keeps its chroma. Where that would push a channel past 1, the colour moves towards
 * the grey of its own luminance until it fits — a bright saturated colour runs to white, never to
 * another hue.
 */
export function rollOff(r: number, g: number, b: number, out = new Color()): Color {
  const y = r * LUMA[0] + g * LUMA[1] + b * LUMA[2]
  const t = 1 - Math.exp(-y)
  const k = y > 1e-6 ? t / y : 1
  let cr = r * k
  let cg = g * k
  let cb = b * k
  const m = Math.max(cr, cg, cb)
  if (m > 1) {
    const f = (1 - t) / (m - t)
    cr = t + (cr - t) * f
    cg = t + (cg - t) * f
    cb = t + (cb - t) * f
  }
  return out.setRGB(cr, cg, cb)
}

export const ROLL_OFF_GLSL = /* glsl */ `
  vec3 rollOff(vec3 e) {
    float y = dot(e, vec3(${LUMA.map((w) => w.toFixed(4)).join(', ')}));
    float t = 1.0 - exp(-y);
    vec3 c = e * (y > 1e-6 ? t / y : 1.0);
    float m = max(c.r, max(c.g, c.b));
    return m > 1.0 ? mix(vec3(t), c, (1.0 - t) / (m - t)) : c;
  }
`

/** The room with work lights off: the shader's own ambient and no lift. */
const ROOM_OFF: Pick<WorkLightLevels, 'ambient' | 'lift'> = { ambient: SURFACE_AMBIENT, lift: 0 }

/**
 * A finish as the surface shader draws it lit by its ambient and fill alone, with [facing] the
 * normal's dot with the fill's direction — the billboard's stand-in for an unlit housing. [room] is
 * the work lights' ambient and lift (`workLights.ts`); the lift reflects off at least
 * [LIFT_ALBEDO_FLOOR], as the shader's does. Off by default, which is exactly the curve it was.
 */
export function litByFill(
  albedo: Color,
  fill: number,
  facing = 0.5,
  room: Pick<WorkLightLevels, 'ambient' | 'lift'> = ROOM_OFF,
): Color {
  const direction = 0.3 + 0.7 * Math.max(facing, 0)
  const k = (room.ambient + fill * direction) * SURFACE_LIGHT_GAIN
  const lift = room.lift * direction * SURFACE_LIGHT_GAIN
  return rollOff(
    albedo.r * k + Math.max(albedo.r, LIFT_ALBEDO_FLOOR) * lift,
    albedo.g * k + Math.max(albedo.g, LIFT_ALBEDO_FLOOR) * lift,
    albedo.b * k + Math.max(albedo.b, LIFT_ALBEDO_FLOOR) * lift,
  )
}

/** One light's UV at a point: its level as the table holds it, and the share its pool lands there. */
export interface UvAtPoint {
  uv: number
  k: number
}

/**
 * The glow [lights] raise on a finish that glows [glow] (linear), as `GLOW` draws it with no other
 * light on it. [paint] is the paint's colour at the point, linear; null for an unpainted face. A
 * null glow is exactly black.
 */
export function litByGlow(glow: Color | null, lights: readonly UvAtPoint[], paint: Color | null = null): Color {
  if (glow == null) return new Color(0, 0, 0)
  const uv = lights.reduce((sum, l) => sum + l.uv * l.k, 0)
  const k = uv * UV_GLOW_GAIN * SURFACE_LIGHT_GAIN
  return rollOff(glow.r * (paint?.r ?? 1) * k, glow.g * (paint?.g ?? 1) * k, glow.b * (paint?.b ?? 1) * k)
}

/** What a catch surface reflects — the floor round a stage with no room — as a 25 % finish would. */
const CATCH_REFLECTANCE = 0.25

/** The half field below which a pool brightens with how narrow its beam is: a 20° field. */
const SPREAD_REF_HALF_DEG = 10
/** A pinspot's ceiling on that normalisation, so a 2° beam is a hot spot rather than a white hole. */
const SPREAD_GAIN_MAX = 16
/** Where a pool stops falling off as the square of its throw and starts falling off linearly. */
const FALLOFF_KNEE_M = 6

/** The shared uniforms of one canvas's surfaces: the light table, how many rows are live, the room's fill. */
export interface SurfaceUniforms {
  uLights: { value: DataTexture }
  /** One RGBA texel per row of [uLights]: `.x` its UV, `.yzw` free (`lightTable.ts`). */
  uLightExtra: { value: DataTexture }
  uLightCount: { value: number }
  uAmbient: { value: number }
  /** The work lights' lift on every material's directional fill (`workLights.ts`); 0 with them off. */
  uLift: { value: number }
  /** The albedo the lift reflects at least, [LIFT_ALBEDO_FLOOR]. */
  uLiftAlbedoFloor: { value: number }
  uLightGain: { value: number }
  uCatchLevel: { value: number }
  uGobo: { value: DataArrayTexture }
  uGoboBlurTexels: { value: number }
  uLodMax: { value: number }
  /** The scene's colliders, `occlusion.ts`'s `packColliders`. */
  uColliders: { value: DataTexture }
  /** Each packed light row's colliders, `occlusion.ts`'s `cullLightColliders`. */
  uLightColliders: { value: DataTexture }
  /** The painted cloths' masks (`maskAtlas.ts`), one shared atlas: a mask landing writes a layer, never a define. */
  uMaskAtlas: { value: DataArrayTexture }
}

/** A canvas's light texture: [MAX_LIGHT_BUDGET] rows of [LIGHT_TEXELS] RGBA float texels. */
export function makeLightTexture(): { texture: DataTexture; data: Float32Array } {
  const data = new Float32Array(MAX_LIGHT_BUDGET * LIGHT_TEXELS * 4)
  return { texture: fetchOnly(new DataTexture(data, LIGHT_TEXELS, MAX_LIGHT_BUDGET, RGBAFormat, FloatType)), data }
}

/** A canvas's side texture: one RGBA float texel beside each row of its light texture. */
export function makeLightExtraTexture(): { texture: DataTexture; data: Float32Array } {
  const data = new Float32Array(MAX_LIGHT_BUDGET * 4)
  return { texture: fetchOnly(new DataTexture(data, 1, MAX_LIGHT_BUDGET, RGBAFormat, FloatType)), data }
}

/**
 * A float texture read with `texelFetch` only — never filtered, never mipmapped (float linear
 * filtering is an extension).
 */
function fetchOnly<T extends DataTexture>(texture: T): T {
  texture.magFilter = NearestFilter
  texture.minFilter = NearestFilter
  texture.generateMipmaps = false
  texture.needsUpdate = true
  return texture
}

/**
 * A canvas's occlusion textures (`occlusion.ts`): the colliders, [COLLIDER_TEXELS] RGBA texels a
 * row, and each light row's list, [LIST_TEXELS] RGBA texels a row, one row per light row.
 */
export interface OcclusionTextures {
  colliders: DataTexture
  set: ColliderSet
  lists: DataTexture
  listData: Float32Array
}

export function makeOcclusionTextures(): OcclusionTextures {
  const set = makeColliderSet()
  const colliders = fetchOnly(new DataTexture(set.data, COLLIDER_TEXELS, set.data.length / (COLLIDER_TEXELS * 4), RGBAFormat, FloatType))
  const listData = new Float32Array(LIST_TEXELS * 4 * MAX_LIGHT_BUDGET)
  const lists = fetchOnly(new DataTexture(listData, LIST_TEXELS, MAX_LIGHT_BUDGET, RGBAFormat, FloatType))
  return { colliders, set, lists, listData }
}

export function makeSurfaceUniforms(
  texture: DataTexture,
  occlusion: OcclusionTextures = makeOcclusionTextures(),
  extra: DataTexture = makeLightExtraTexture().texture,
): SurfaceUniforms {
  return {
    uLights: { value: texture },
    uLightExtra: { value: extra },
    uLightCount: { value: 0 },
    uAmbient: { value: SURFACE_AMBIENT },
    uLift: { value: 0 },
    uLiftAlbedoFloor: { value: LIFT_ALBEDO_FLOOR },
    uLightGain: { value: SURFACE_LIGHT_GAIN },
    uCatchLevel: { value: 0.36 },
    uGobo: { value: getGoboTexture() },
    uGoboBlurTexels: { value: GOBO_BLUR_TEXELS },
    uLodMax: { value: FOCUS_LOD_MAX },
    uColliders: { value: occlusion.colliders },
    uLightColliders: { value: occlusion.lists },
    uMaskAtlas: { value: getMaskAtlasTexture() },
  }
}

const PATTERN_INDEX: Record<FinishPattern, number> = { PLAIN: 0, PANELS: 1, TILES: 2, BOARDS: 3 }

/** The vertex attribute a painted part's faces carry: 1 downstage, −1 upstage, 0 unpainted. */
export const PAINT_FACE_ATTRIBUTE = 'aPaintFace'

const SURFACE_VERTEX_SHADER = /* glsl */ `
  varying vec3 vWorldPos;
  varying vec3 vWorldNormal;
  #ifdef USE_INSTANCING_COLOR
  varying vec3 vTint;
  #endif
  #ifdef PAINT
  attribute float ${PAINT_FACE_ATTRIBUTE};
  varying vec2 vPaintUv;
  varying float vPaintFace;
  #endif

  void main() {
    mat4 m = modelMatrix;
    #ifdef USE_INSTANCING
    m = m * instanceMatrix;
    #endif
    vec4 wp = m * vec4(position, 1.0);
    vWorldPos = wp.xyz;
    vWorldNormal = normalize(mat3(m) * normal);
    #ifdef USE_INSTANCING_COLOR
    vTint = instanceColor;
    #endif
    #ifdef PAINT
    vPaintUv = uv;
    vPaintFace = ${PAINT_FACE_ATTRIBUTE};
    #endif
    gl_Position = projectionMatrix * viewMatrix * wp;
  }
`

const SURFACE_FRAGMENT_SHADER = /* glsl */ `
  #define REACH_EPS ${REACH_EPS_M.toFixed(3)}
  #define SPREAD_REF_TAN2 ${(Math.tan(SPREAD_REF_HALF_DEG * Math.PI / 180) ** 2).toFixed(6)}
  #define SPREAD_GAIN_MAX ${SPREAD_GAIN_MAX.toFixed(1)}
  #define FALLOFF_KNEE ${FALLOFF_KNEE_M.toFixed(1)}
  #define CATCH_REFLECTANCE ${CATCH_REFLECTANCE.toFixed(4)}
  #define UV_GLOW_GAIN ${UV_GLOW_GAIN.toFixed(4)}
  uniform sampler2D uLights;
  uniform int uLightCount;
  uniform float uAmbient;
  uniform float uLift;
  uniform float uLiftAlbedoFloor;
  uniform float uLightGain;
  uniform float uCatchLevel;
  uniform sampler2DArray uGobo;
  uniform float uGoboBlurTexels;
  uniform float uLodMax;
  uniform vec3 uAlbedo;
  uniform int uPattern;
  uniform float uOpacity;
  uniform float uFill;
  ${LOBES_GLSL}

  varying vec3 vWorldPos;
  varying vec3 vWorldNormal;
  // three defines USE_INSTANCING_COLOR in the vertex stage only; the fragment stage gets USE_COLOR
  // for it (no receiver uses vertex colours, so here the two mean one thing). Testing the vertex
  // stage's name here compiled the tint out, and no instance was ever tinted.
  #if defined(USE_INSTANCING_COLOR) || defined(USE_COLOR)
  varying vec3 vTint;
  #endif

  ${BEAM_MASK_GLSL}
  ${BEAM_FOCUS_GLSL}
  ${UNPACK_EDGE_IRIS_GLSL}
  ${UNPACK_FOCUS_GLSL}
  ${LANDING_GLSL}
  ${OCCLUSION_GLSL}
  ${BEAM_FRAME_GLSL}
  ${GOBO_LAYERS_GLSL}
  ${ROLL_OFF_GLSL}
  ${SEE_THROUGH_GLSL}

  #ifdef PLEAT
  // The part's own frame, x across the cloth and z out of it: the fold is drawn in it.
  uniform mat4 modelMatrix;
  ${PLEAT_GLSL}
  #endif

  #ifdef SCRIM
  // The net: x its thread share, y the layers it is gathered into (1 hanging open).
  uniform vec2 uScrim;
  #endif

  #ifdef GLOW
  uniform sampler2D uLightExtra;
  uniform vec3 uUvGlow;
  #endif

  #ifdef TRANSLUCENT
  // τ: the share of light behind the cloth that reaches the face drawn, through both paints.
  uniform float uTranslucent;
  #endif

  #ifdef PAINT
  uniform sampler2D uPaintFront;
  uniform sampler2D uPaintBack;
  // Which images have loaded: x the front's, y the back's.
  uniform vec2 uPaintOn;
  varying vec2 vPaintUv;
  varying float vPaintFace;
  #endif

  // Towards the eye: the camera's own axis for an orthographic section, where every ray is parallel.
  vec3 towardEye() {
    return isOrthographic
      ? normalize(vec3(viewMatrix[0][2], viewMatrix[1][2], viewMatrix[2][2]))
      : normalize(cameraPosition - vWorldPos);
  }

  float hash21(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }

  float gridLine(vec2 q, vec2 cell, float w) {
    vec2 f = fract(q / cell);
    vec2 e = min(f, 1.0 - f) * cell;
    return smoothstep(w * 0.4, w, min(e.x, e.y));
  }

  // The finish's pattern, in world metres on the face's own plane: panels, tiles or boards.
  float finishPattern(vec3 p, vec3 n) {
    vec2 q = abs(n.y) > 0.5 ? p.xz : (abs(n.x) > 0.5 ? p.zy : p.xy);
    if (uPattern == 1) {
      vec2 c = floor(q / 0.6);
      return mix(0.5, 1.0, gridLine(q, vec2(0.6), 0.03)) * (0.9 + 0.14 * hash21(c));
    }
    if (uPattern == 2) return mix(0.62, 1.0, gridLine(q, vec2(0.6), 0.02));
    if (uPattern == 3) {
      float board = floor(q.x / 0.14);
      float f = fract(q.x / 0.14);
      float e = min(f, 1.0 - f) * 0.14;
      return mix(0.7, 1.0, smoothstep(0.003, 0.009, e)) * (0.85 + 0.2 * hash21(vec2(board, floor(q.y / 2.4 + hash21(vec2(board))))));
    }
    return 1.0;
  }

  void main() {
    vec3 n = normalize(vWorldNormal);
    #ifdef PLEAT
    vec3 pleatX = normalize(modelMatrix[0].xyz);
    vec3 pleatZ = normalize(modelMatrix[2].xyz);
    vec3 pleatO = modelMatrix[3].xyz;
    float across = dot(vWorldPos - pleatO, pleatX) + uPleat.z;
    // The fold's own normal at this point, smoother than the facets' interpolated.
    n = normalize(pleatZ - uPleat.y * pleatRate(across) * cos(pleatPhase(across)) * pleatX);
    #endif
    #ifdef SCRIM
    // How much of the pixel the net covers, seen along this ray: its cloth's own normal, not a
    // fold's — a gathered net's folds are the layers its gather counts, as the shadows read them.
    #ifdef PLEAT
    vec3 clothN = pleatZ;
    #else
    vec3 clothN = normalize(vWorldNormal);
    #endif
    float cover = scrimCover(dot(clothN, towardEye()), uScrim.x, uScrim.y) * uOpacity;
    #endif
    if (!gl_FrontFacing) n = -n;
    vec3 albedo = uAlbedo * finishPattern(vWorldPos, n);
    #if defined(USE_INSTANCING_COLOR) || defined(USE_COLOR)
    albedo *= vTint;
    #endif

    #ifdef GLOW
    // What the glow is multiplied by: the paint at this pixel, white where there is none.
    vec3 glowBase = vec3(1.0);
    #endif

    #ifdef TRANSLUCENT
    // The other face's paint, which light from behind passes through before this face's: white
    // where it is unpainted, or its image has not loaded.
    vec3 otherSide = vec3(1.0);
    #endif

    #ifdef PAINT
    // Which face this is: the downstage (1) or upstage (−1) one, a two-sided cloth's back flipped.
    float paintFace = vPaintFace * (gl_FrontFacing ? 1.0 : -1.0);
    // The images' rows are top first, and the upstage face sees the image from behind. Both are
    // sampled here, in uniform control flow, so their mipmaps' derivatives are defined.
    #ifdef PAINT_TILE
    // A tiled texture repeats by the fractional uv, its mip chosen from the unwrapped uv's own rate
    // so the wrap from 1 back to 0 is not read as a jump across the whole image.
    vec2 tileUv = vec2(vPaintUv.x, 1.0 - vPaintUv.y);
    vec2 tileDx = dFdx(tileUv);
    vec2 tileDy = dFdy(tileUv);
    vec4 paintFront = textureGrad(uPaintFront, fract(tileUv), tileDx, tileDy);
    vec4 paintBack = textureGrad(uPaintBack, fract(vec2(1.0 - tileUv.x, tileUv.y)), tileDx, tileDy);
    #else
    vec4 paintFront = texture(uPaintFront, vec2(vPaintUv.x, 1.0 - vPaintUv.y));
    vec4 paintBack = texture(uPaintBack, vec2(1.0 - vPaintUv.x, 1.0 - vPaintUv.y));
    #endif
    if (abs(paintFace) > 0.5) {
      // A hole in either image is a hole in the cloth, seen from either side (D5).
      if ((uPaintOn.x > 0.5 && paintFront.a < 0.5) || (uPaintOn.y > 0.5 && paintBack.a < 0.5)) discard;
      if (paintFace > 0.0 && uPaintOn.x > 0.5) albedo = paintFront.rgb;
      if (paintFace < 0.0 && uPaintOn.y > 0.5) albedo = paintBack.rgb;
      #ifdef GLOW
      if (paintFace > 0.0 ? uPaintOn.x > 0.5 : uPaintOn.y > 0.5) glowBase = albedo;
      #endif
      #ifdef TRANSLUCENT
      if (paintFace > 0.0 && uPaintOn.y > 0.5) otherSide = paintBack.rgb;
      if (paintFace < 0.0 && uPaintOn.x > 0.5) otherSide = paintFront.rgb;
      #endif
    }
    #endif

    #ifdef EMISSIVE
    #ifdef SCRIM
    gl_FragColor = vec4(linearToOutputTexel(vec4(albedo, 1.0)).rgb * cover, cover);
    #else
    gl_FragColor = linearToOutputTexel(vec4(albedo, uOpacity));
    #endif
    return;
    #endif

    // How wide this pixel is on the surface, in metres — taken here, in uniform control flow, since
    // derivatives inside the light loop (after its continues) are undefined. A gobo is read at the
    // blur level of this footprint where it is wider than the focus blur, so a sharp pattern far
    // away is filtered rather than aliased.
    float footprint = length(fwidth(vWorldPos));

    #if defined(LOBE_OREN_NAYAR) || defined(LOBE_SHEEN) || defined(LOBE_GGX)
    vec3 V = towardEye();
    float NV = max(dot(n, V), 1e-4);
    #endif

    // The diffuse light (times the albedo below) and the gloss the finish adds over it (not).
    vec3 acc = vec3(0.0);
    vec3 gloss = vec3(0.0);
    #ifdef TRANSLUCENT
    // The light that reaches the cloth from behind the face drawn (times its tint below).
    vec3 accBehind = vec3(0.0);
    #endif
    #ifdef GLOW
    float accUv = 0.0;
    #endif
    for (int i = 0; i < uLightCount; i++) {
      vec4 axis = texelFetch(uLights, ivec2(1, i), 0);
      vec4 apex = texelFetch(uLights, ivec2(0, i), 0);
      vec3 v = vWorldPos - apex.xyz;
      float dist = length(v);
      if (dist < 1e-3) continue;
      vec3 L = v / dist;
      float c = dot(L, axis.xyz);
      if (c < axis.w) continue;
      float facing = dot(n, -L);
      #if defined(SCRIM) || defined(TRANSLUCENT)
      // A light behind the face drawn lights it only through a net's threads or a muslin's weave.
      // Which side of the cloth the lamp is on is the cloth's question, not a fold's: a gathered
      // cloth asks its plane (pleatFaceSeesLamp), so a fold's flank turned from a lamp in front
      // stays dark, as it does on any cloth, rather than taking that lamp as one behind.
      #ifdef PLEAT
      bool behind = !pleatFaceSeesLamp(dot(apex.xyz - pleatO, pleatZ), gl_FrontFacing);
      #else
      bool behind = facing <= 0.0;
      #endif
      if (!behind && facing <= 0.0) continue;
      // What the light's incidence passes to the face: its cosine; a light behind meets the cloth at
      // its cosine from the back, whichever way a fold leans. A net's round threads wrap a front light
      // and glow with one behind; a muslin's front takes one behind through its weave.
      float incidence = behind ? abs(facing) : facing;
      #ifdef SCRIM
      incidence = scrimThreadLight(behind ? -incidence : incidence);
      if (incidence <= 0.0) continue;
      #endif
      #else
      if (facing <= 0.0) continue;
      bool behind = false;
      float incidence = facing;
      #endif
      float shade = 1.0;
      #ifdef PLEAT
      // A face's own folds shadow only the light on its own side.
      if (!behind) {
        float lampOut = dot(apex.xyz - pleatO, pleatZ);
        if (!pleatFaceSeesLamp(lampOut, gl_FrontFacing)) continue;
        shade = foldLight(across, dot(apex.xyz - pleatO, pleatX) + uPleat.z, lampOut);
        if (shade <= 0.0) continue;
      }
      #endif
      vec4 aperture = texelFetch(uLights, ivec2(5, i), 0);
      float axial = dist * c;
      // Behind the aperture is inside the lantern: nothing there is lit by it.
      if (axial <= aperture.x) continue;
      vec4 frame = texelFetch(uLights, ivec2(4, i), 0);
      vec4 colour = texelFetch(uLights, ivec2(2, i), 0);
      // Where the point sits in the beam's cross-section, the field edge at 1 — the frame the haze
      // uses, so a soft edge and an iris shape the pool along the same line as the air. Texel 4
      // carries the frame as (cos, sin) in the axis's own basis (lightTable.ts's frameInBasis).
      vec3 bx;
      vec3 by;
      beamFrame(axis.xyz, frame.xy, bx, by);
      float radius = max(1e-4, axial * frame.w);
      vec2 g = vec2(dot(v, bx), dot(v, by)) / radius;
      vec2 uv = g;
      // A segment's rectangle, or an oval's narrow axis: the field edge at 1 on v too.
      if (aperture.z != 0.0) uv.y /= abs(aperture.z);
      vec2 edgeIris = unpackEdgeIris(colour.w);
      // Focus is a distance along the axis from the aperture — the lens — not from the apex behind
      // it; the blur is the relative error from it times the type's depth of field, both in apex.w.
      vec2 focus = unpackFocus(apex.w);
      float blur = beamFocusBlur(v, axis.xyz, aperture.x, focus.x, focus.y);
      float m = beamMask(uv, aperture.z, edgeIris.y, 1.0 - edgeIris.x, blur, aperture.yw);
      if (m <= 0.0) continue;
      // The gobos, in the haze's frame (g, before an oval's division), as the haze reads them: a
      // segment carries none. Blurred by the same blur the edge is softened by.
      if (aperture.z <= 0.0 && frame.z > 0.5) {
        vec4 rotA;
        vec4 rotB;
        goboRots(frame.z, rotA, rotB);
        m *= goboPair(g, rotA, rotB, goboLod(blur, footprint / radius, uGoboBlurTexels, uLodMax));
        if (m <= 0.0) continue;
      }
      // Shadowed: a collider between here and the lamp, or behind where the beam lands for a light
      // with too many colliders in its cone to test — or a share of it, through a net or a hole.
      float through = lightTransmit(i, vWorldPos, -L, dist, c, aperture.x, texelFetch(uLights, ivec2(3, i), 0));
      if (through <= 0.0) continue;
      m *= through;
      // Falls off from the lens, not the apex behind it (nearer than 0.3 m it holds), over the
      // beam's own footprint: a narrow beam puts the same light on less of the surface.
      float da = max(dist - aperture.x, 0.3);
      float spread = clamp(SPREAD_REF_TAN2 / max(frame.w * frame.w, 1e-6), 1.0, SPREAD_GAIN_MAX);
      vec3 irradiance = colour.rgb * m * incidence * shade * spread / (da * min(da, FALLOFF_KNEE) + 0.5);
      #ifdef TRANSLUCENT
      // Through the weave, diffusely: no lobes, tinted by both paints below.
      if (behind) {
        accBehind += irradiance;
        continue;
      }
      #endif
      #ifdef GLOW
      accUv += texelFetch(uLightExtra, ivec2(0, i), 0).x * m * incidence * shade * spread / (da * min(da, FALLOFF_KNEE) + 0.5);
      #endif
      float diffuse = 1.0;
      #if defined(LOBE_OREN_NAYAR) || defined(LOBE_SHEEN) || defined(LOBE_GGX)
      // The lobes shape light on the eye's side only; a net's glow from behind is its threads' own.
      if (!behind) {
        #if defined(LOBE_SHEEN) || defined(LOBE_GGX)
        vec3 H = normalize(V - L);
        float NH = max(dot(n, H), 0.0);
        #endif
        #ifdef LOBE_OREN_NAYAR
        diffuse = orenNayar(facing, NV, dot(-L, V));
        #endif
        #ifdef LOBE_SHEEN
        gloss += irradiance * charlieSheen(facing, NV, NH);
        diffuse *= sheenKeeps(facing);
        #endif
        #ifdef LOBE_GGX
        gloss += irradiance * ggxSpecular(facing, NV, NH, max(dot(V, H), 0.0));
        diffuse *= specularKeeps(facing);
        #endif
      }
      #endif
      acc += irradiance * diffuse;
    }

    #ifdef CATCH
    // A catch surface is the light alone, added over whatever is behind it: the floor round a stage
    // that has no room modelled, where pools landed before there was anything to land on.
    gl_FragColor = linearToOutputTexel(vec4(rollOff(acc * CATCH_REFLECTANCE * uLightGain) * uCatchLevel, 1.0));
    #else
    // The material's own fill (a housing reads against the dark), from above and a little in front.
    float fillDirection = 0.3 + 0.7 * max(dot(n, normalize(vec3(0.25, 0.9, 0.35))), 0.0);
    float fill = uFill * fillDirection;
    // How much of the room a fold's trough sees.
    float ao = 1.0;
    #ifdef PLEAT
    ao = troughAmbient(across, gl_FrontFacing);
    #endif
    // The work lights' lift, along the fill's direction, off at least the floor albedo (D7): an
    // exact 0 with them off.
    vec3 lift = max(albedo, vec3(uLiftAlbedoFloor)) * (uLift * fillDirection * ao);
    vec3 light = albedo * (vec3((uAmbient + fill) * ao) + acc) + lift + gloss;
    #ifdef TRANSLUCENT
    light += translucentTint(uTranslucent, albedo, otherSide) * accBehind;
    #endif
    #ifdef GLOW
    light += uUvGlow * glowBase * (accUv * UV_GLOW_GAIN);
    #endif
    vec3 lit = rollOff(light * uLightGain);
    // The finishes are sRGB hex, held linear by three's colour management: out through the
    // canvas's output transfer, as three's own materials are.
    #ifdef SCRIM
    // Premultiplied: what is behind keeps 1 − cover of itself (the material's premultipliedAlpha).
    gl_FragColor = vec4(linearToOutputTexel(vec4(lit, 1.0)).rgb * cover, cover);
    #else
    gl_FragColor = linearToOutputTexel(vec4(lit, uOpacity));
    #endif
    #endif
  }
`

/** Measure [material]'s fold from an edge rather than its centre (`pleat.ts`'s `pleatShift`); no rebuild. */
export function setPleatShift(material: ShaderMaterial, shift: number) {
  const pleat = material.uniforms.uPleat?.value as Vector4 | undefined
  if (pleat != null) pleat.z = shift
}

/**
 * Set [material]'s fold depth — half of it, `pleat.ts`'s `amplitudeM` — without a rebuild: a drawn
 * cloth that hangs flat folds deeper as it gathers (scrim plan D2), every frame of a draw.
 */
export function setPleatAmplitude(material: ShaderMaterial, amplitudeM: number) {
  const pleat = material.uniforms.uPleat?.value as Vector4 | undefined
  if (pleat != null) pleat.y = amplitudeM
}

/**
 * What a painted face samples before its image has loaded: one opaque white texel, never drawn —
 * `uPaintOn` says so — but always a valid texture to bind. Shared by every canvas.
 */
const NO_PAINT = new DataTexture(new Uint8Array([255, 255, 255, 255]), 1, 1, RGBAFormat, UnsignedByteType)
NO_PAINT.needsUpdate = true

/**
 * Set a scrim [material]'s net (scrim plan D3, D9): its thread share [r] and the layers [gather] it is
 * gathered into — 1 hanging open, more as a drawn half gathers, every frame of a draw. A uniform
 * write, not a rebuild: the caller asks for a frame. A material compiled without `SCRIM` ignores it.
 */
export function setScrimNet(material: ShaderMaterial, r: number, gather: number) {
  const net = material.uniforms.uScrim?.value as Vector2 | undefined
  if (net != null) net.set(r, gather)
}

/**
 * Set a translucent [material]'s τ (scrim plan D6). A uniform write, not a rebuild: the caller asks
 * for a frame. A material compiled without `TRANSLUCENT` ignores it.
 */
export function setTranslucency(material: ShaderMaterial, tau: number) {
  const u = material.uniforms.uTranslucent
  if (u != null) u.value = tau
}

/**
 * Bind [material]'s loaded images (scrim plan D4): [front] on the downstage face, [back] on the
 * upstage, null for one not loaded or missing, which draws the finish. A uniform write, not a
 * rebuild: the caller asks for a frame. A material compiled without paint ignores it.
 */
export function setPaintTextures(material: ShaderMaterial, front: Texture | null, back: Texture | null) {
  const on = material.uniforms.uPaintOn?.value as Vector2 | undefined
  if (on == null) return
  material.uniforms.uPaintFront.value = front ?? NO_PAINT
  material.uniforms.uPaintBack.value = back ?? NO_PAINT
  on.set(front != null ? 1 : 0, back != null ? 1 : 0)
}

export interface SurfaceMaterialOptions {
  /** Drawn from both faces: cloth, and anything a camera can see the back of. */
  doubleSided?: boolean
  /** Below 1, blended over what is behind. */
  opacity?: number
  /** Light of the material's own, so it reads against a dark room: a housing's. Default 0. */
  fill?: number
  /** The light alone, added: a catch surface ([SURFACE_FRAGMENT_SHADER]'s `CATCH`). */
  catchOnly?: boolean
  /** Pleated cloth: the fold's normal, its shadow on itself and its troughs' ambient (`pleat.ts`). */
  pleat?: PleatShape
  /**
   * Loses every depth tie: a region under a platform that models the same deck. Without it two
   * coincident surfaces are won by whichever material three draws last, which is creation order.
   */
  behind?: boolean
  /**
   * Painted (scrim plan D4): the geometry carries `uv` and [PAINT_FACE_ATTRIBUTE], and the images
   * are bound later by [setPaintTextures]. Whether it is painted, not which image: a new image is
   * a uniform write.
   */
  painted?: boolean
  /**
   * A painted surface whose uvs run past 0…1 and repeat (`PAINT_TILE`): a model part's `TILE`
   * texture. Sampled by the fractional uv with the unwrapped uv's derivatives, so the shared image
   * keeps its own clamped wrapping for the cloths.
   */
  tiled?: boolean
  /**
   * How the surface is seen through (scrim plan session 4, `seeThrough.ts`'s `SurfaceDraw`):
   * `scrim` is the `SCRIM` blend — transparent, premultiplied, no depth write, its net set by
   * [setScrimNet]; `translucent` adds `TRANSLUCENT`'s light from behind, its τ set by
   * [setTranslucency]. Decided when the material is made, from the part's fabric: nothing switches it
   * per frame. Default `opaque`.
   */
  draw?: SurfaceDraw
}

/** A finish's glow as a linear colour, or null where it has none: absent, or black. */
function uvGlowColour(uvGlow: string | undefined): Color | null {
  if (uvGlow == null) return null
  const colour = new Color(uvGlow)
  return colour.r > 0 || colour.g > 0 || colour.b > 0 ? colour : null
}

/**
 * A receiver material for [finish], sharing [uniforms] with every other surface of its canvas. An
 * emissive finish is drawn at its colour and ignores the lights. The caller disposes it.
 */
export function makeSurfaceMaterial(
  uniforms: SurfaceUniforms,
  finish: PartFinish,
  options: SurfaceMaterialOptions = {},
): ShaderMaterial {
  const defines: Record<string, string> = {}
  if (finish.emissive) defines.EMISSIVE = ''
  if (options.catchOnly) defines.CATCH = ''
  // A catch surface is the light alone, and an emissive one no light at all: neither has lobes.
  const lobes = finish.emissive || options.catchOnly ? null : finish.lobes
  const on = lobes != null ? lobeDefines(lobes) : null
  if (on?.orenNayar) defines.LOBE_OREN_NAYAR = ''
  if (on?.sheen) defines.LOBE_SHEEN = ''
  if (on?.ggx) defines.LOBE_GGX = ''
  const albedo = new Color(finish.colour)
  const lobeValues = lobes != null ? lobeUniformValues(lobes, albedo.r, albedo.g, albedo.b) : null
  const pleat = options.pleat != null ? pleatUniformValues(options.pleat) : null
  if (pleat != null) defines.PLEAT = ''
  // A catch surface is never painted; an emissive one shows its paint at its own colours.
  const painted = options.painted === true && options.catchOnly !== true
  if (painted) defines.PAINT = ''
  if (painted && options.tiled === true) defines.PAINT_TILE = ''
  // A catch surface is never seen through. An emissive net is — it blends at its own colour — but an
  // emissive cloth draws its colour and no light, so it is never lit from behind.
  const draw = options.catchOnly === true ? 'opaque' : (options.draw ?? 'opaque')
  const scrim = draw === 'scrim'
  if (scrim) defines.SCRIM = ''
  if (draw === 'translucent' && !finish.emissive) defines.TRANSLUCENT = ''
  const glow = finish.emissive || options.catchOnly ? null : uvGlowColour(finish.uvGlow)
  if (glow != null) defines.GLOW = ''
  const opacity = options.opacity ?? 1
  const material = new ShaderMaterial({
    defines,
    uniforms: {
      ...uniforms,
      uAlbedo: { value: albedo },
      uPattern: { value: PATTERN_INDEX[finish.pattern] },
      uOpacity: { value: opacity },
      uFill: { value: options.fill ?? 0 },
      ...(lobeValues != null && {
        uOrenNayar: { value: new Vector2(...lobeValues.orenNayar) },
        uSheen: { value: new Vector4(...lobeValues.sheen) },
        uSheenStrength: { value: lobeValues.sheenStrength },
        uSpecular: { value: new Vector2(...lobeValues.specular) },
      }),
      ...(pleat != null && {
        uPleat: { value: new Vector4(...pleat.pleat) },
        uPleatWarp: { value: Array.from({ length: pleat.warp.length / 3 }, (_, i) => new Vector3(...pleat.warp.slice(i * 3, i * 3 + 3))) },
      }),
      ...(painted && {
        uPaintFront: { value: NO_PAINT },
        uPaintBack: { value: NO_PAINT },
        uPaintOn: { value: new Vector2(0, 0) },
      }),
      ...(scrim && { uScrim: { value: new Vector2(SCRIM_THREAD_SHARE.SHARKSTOOTH, 1) } }),
      ...(glow != null && { uUvGlow: { value: glow } }),
      ...(defines.TRANSLUCENT != null && { uTranslucent: { value: MUSLIN_TRANSMITTANCE } }),
    },
    vertexShader: SURFACE_VERTEX_SHADER,
    fragmentShader: SURFACE_FRAGMENT_SHADER,
    side: options.doubleSided ? DoubleSide : FrontSide,
    // A scrim blends over what is behind it and hides nothing: the haze and the set behind it are
    // drawn whole, and it covers them by its share.
    transparent: options.catchOnly === true || scrim || opacity < 1,
    depthWrite: options.catchOnly !== true && !scrim,
    premultipliedAlpha: scrim,
  })
  if (options.catchOnly) material.blending = AdditiveBlending
  if (options.behind) {
    material.polygonOffset = true
    material.polygonOffsetFactor = 1
    material.polygonOffsetUnits = 1
  }
  return material
}
