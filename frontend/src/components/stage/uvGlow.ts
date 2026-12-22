/**
 * A finish's UV glow as the form edits it: one stored `#rrggbb`, read as a colour at full brightness
 * and a strength, which is only how far the stored colour is darkened from it.
 */

/** A surface's own "no glow", where an absent one takes the element's. */
export const NO_UV_GLOW = '#000000'

/** The paints and dyes that glow, each at full strength: its brightest channel is 255. */
export const UV_GLOW_PRESETS = [
  { label: 'Optical white', colour: '#ffffff' },
  { label: 'UV yellow', colour: '#e4ff3a' },
  { label: 'UV green', colour: '#4dff7a' },
  { label: 'UV pink', colour: '#ff4fb8' },
  { label: 'UV orange', colour: '#ff8a2b' },
  { label: 'UV blue', colour: '#8ea0ff' },
] as const

const HEX = /^#[0-9a-fA-F]{6}$/

function channels(colour: string): number[] {
  return [1, 3, 5].map((i) => parseInt(colour.slice(i, i + 2), 16))
}

/** [colour] with each channel multiplied by [factor]. */
function scaled(colour: string, factor: number): string {
  return `#${channels(colour)
    .map((c) => Math.min(255, Math.round(c * factor)).toString(16).padStart(2, '0'))
    .join('')}`
}

/** Whether [value] is a colour that glows: well formed and not black. */
export function isUvGlow(value: string): boolean {
  return HEX.test(value) && value !== NO_UV_GLOW
}

/** How strongly [value] glows, 1–100: its brightest channel's share of 255. */
export function uvGlowStrength(value: string): number {
  return Math.max(1, Math.round((Math.max(...channels(value)) / 255) * 100))
}

/** [colour], a glow at full strength, darkened to [strength] percent. */
export function uvGlowAt(colour: string, strength: number): string {
  return scaled(colour, strength / 100)
}

/** Whether [value] is [colour] darkened, to within the rounding of one step of 255. */
export function isShadeOf(value: string, colour: string): boolean {
  const shade = channels(scaled(colour, Math.max(...channels(value)) / 255))
  return channels(value).every((c, i) => Math.abs(c - shade[i]) <= 1)
}

/** [value]'s colour at full strength: the preset it is a shade of, else itself brightened. */
export function uvGlowColour(value: string): string {
  return UV_GLOW_PRESETS.find((p) => isShadeOf(value, p.colour))?.colour ?? scaled(value, 255 / Math.max(...channels(value)))
}
