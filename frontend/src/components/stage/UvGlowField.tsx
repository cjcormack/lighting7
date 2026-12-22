import { useState } from 'react'
import { Button } from '@/components/ui/button'
import { Slider } from '@/components/ui/slider'
import { cn } from '@/lib/utils'
import { isShadeOf, isUvGlow, NO_UV_GLOW, UV_GLOW_PRESETS, uvGlowAt, uvGlowColour, uvGlowStrength } from './uvGlow'

/**
 * What a finish glows under UV: none, one of the six presets, and a strength that darkens the stored
 * colour. [value] is the stored `#rrggbb`, or empty for none. A surface that takes its element's glow
 * when it has none of its own names that choice in [inherit]; its *None* is then black. A stored
 * colour that is no preset's shade is shown as a swatch of its own, and its strength still moves.
 */
export function UvGlowField({
  id,
  label = 'UV glow',
  value,
  onChange,
  inherit,
}: {
  id: string
  label?: string
  value: string
  onChange: (value: string) => void
  inherit?: string
}) {
  // Kept while the strength moves, since a dark colour rounds its hue away.
  const [picked, setPicked] = useState<string | null>(null)
  const glows = isUvGlow(value)
  const colour = !glows ? null : picked != null && isShadeOf(value, picked) ? picked : uvGlowColour(value)
  const strength = glows ? uvGlowStrength(value) : 100
  const swatches: readonly { label: string; colour: string }[] =
    colour == null || UV_GLOW_PRESETS.some((p) => p.colour === colour)
      ? UV_GLOW_PRESETS
      : [...UV_GLOW_PRESETS, { label: `Custom ${colour}`, colour }]

  const choice = (text: string, on: boolean, next: string) => (
    <Button
      type="button"
      size="sm"
      variant={on ? 'default' : 'outline'}
      aria-pressed={on}
      className="h-7 px-2 text-xs"
      onClick={() => onChange(next)}
    >
      {text}
    </Button>
  )

  return (
    <div className="space-y-2">
      <div id={id} role="group" aria-label={label} className="flex flex-wrap items-center gap-1.5">
        {inherit != null && choice(inherit, !glows && value !== NO_UV_GLOW, '')}
        {choice('None', !glows && (inherit == null || value === NO_UV_GLOW), inherit != null ? NO_UV_GLOW : '')}
        {swatches.map((s) => (
          <button
            key={s.colour}
            type="button"
            aria-label={s.label}
            aria-pressed={s.colour === colour}
            title={s.label}
            className={cn(
              'size-7 rounded-md border outline-none focus-visible:ring-[3px] focus-visible:ring-ring/50',
              s.colour === colour && 'ring-2 ring-primary ring-offset-2 ring-offset-background',
            )}
            style={{ backgroundColor: s.colour }}
            onClick={() => {
              setPicked(s.colour)
              onChange(uvGlowAt(s.colour, strength))
            }}
          />
        ))}
      </div>
      {colour != null && (
        <div className="flex items-center gap-2">
          <Slider
            aria-label={`${label} strength`}
            aria-valuetext={`${strength}%`}
            min={5}
            max={100}
            step={5}
            value={[strength]}
            onValueChange={([next]) => {
              setPicked(colour)
              onChange(uvGlowAt(colour, next))
            }}
          />
          <span className="w-9 shrink-0 text-right text-xs tabular-nums text-muted-foreground">{strength}%</span>
        </div>
      )}
    </div>
  )
}
