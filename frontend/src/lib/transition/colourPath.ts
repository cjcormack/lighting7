import { hexToRgb, rgbToHex } from '@/components/fx/colourUtils'
import type { TransitionTimes } from '@/api/transitionApi'

/** The ways a colour crosses to another, drawn before the desk is asked for one. */

export type ColourPath = TransitionTimes['colourPath']

export const COLOUR_PATH_WORDS: Record<ColourPath, string> = { STRAIGHT: 'Straight', SHORT: 'Round the wheel', LONG: 'The other way round' }
export const COLOUR_PATHS = Object.keys(COLOUR_PATH_WORDS) as ColourPath[]

interface Hsl {
  /** Null for a grey. */
  hue: number | null
  /** Null for black and white. */
  saturation: number | null
  lightness: number
}

function hslOf(hex: string): Hsl {
  const { r, g, b } = hexToRgb(hex)
  const [high, low] = [Math.max(r, g, b) / 255, Math.min(r, g, b) / 255]
  const range = high - low
  const lightness = (high + low) / 2
  if (range === 0) return { hue: null, saturation: high === 0 || low === 1 ? null : 0, lightness }
  const [red, green, blue] = [r / 255, g / 255, b / 255]
  const sixth = high === red ? ((green - blue) / range + 6) % 6 : high === green ? (blue - red) / range + 2 : (red - green) / range + 4
  return { hue: sixth * 60, saturation: range / (1 - Math.abs(2 * lightness - 1)), lightness }
}

/** [a] on its way to [b], both `#rrggbb`, by the desk's rule (`fx/ColourPaths.kt`). */
export function crossHex(a: string, b: string, progress: number, path: ColourPath): string {
  if (progress <= 0) return a
  if (progress >= 1) return b
  const part = (from: number, to: number) => from + (to - from) * progress
  if (path === 'STRAIGHT') {
    const [from, to] = [hexToRgb(a), hexToRgb(b)]
    return rgbToHex(Math.trunc(part(from.r, to.r)), Math.trunc(part(from.g, to.g)), Math.trunc(part(from.b, to.b)))
  }
  const [from, to] = [hslOf(a), hslOf(b)]
  const hue = from.hue ?? to.hue ?? 0
  let turn = (to.hue ?? hue) - hue
  if (Math.abs(turn) > 180) turn -= Math.sign(turn) * 360
  if (path === 'LONG') turn -= Math.sign(turn) * 360
  const saturation = part(from.saturation ?? to.saturation ?? 0, to.saturation ?? from.saturation ?? 0)
  const lightness = part(from.lightness, to.lightness)
  const channel = (offset: number) => {
    const k = (offset + (hue + turn * progress) / 30 + 24) % 12
    return Math.round((lightness - saturation * Math.min(lightness, 1 - lightness) * Math.max(-1, Math.min(k - 3, 9 - k, 1))) * 255)
  }
  return rgbToHex(channel(0), channel(8), channel(4))
}

const STOPS = 12

/** The whole of [path] from [a] to [b], as a gradient. */
export const pathGradient = (a: string, b: string, path: ColourPath): string =>
  `linear-gradient(to right, ${Array.from({ length: STOPS + 1 }, (_, i) => crossHex(a, b, i / STOPS, path)).join(', ')})`
