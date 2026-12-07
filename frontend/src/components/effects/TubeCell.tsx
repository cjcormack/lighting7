import type { Cartridge } from '@/api/effectsApi'
import type { TriggerAttributeDescriptor } from '@/store/fixtures'
import { cn } from '@/lib/utils'
import { HoldToFireButton } from './HoldToFireButton'

/** `21:42` from an ISO instant, in the operator's local time. */
export function clock(iso: string): string {
  const d = new Date(iso)
  return Number.isNaN(d.getTime()) ? '' : d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
}

/**
 * One tube of a cannon (pyro plan D1–D3, `pyro-design/pyro.html` §"Cartridges replace spent"): its
 * label, the cartridge switch, what the desk knows of it, and its hold-to-fire button. Amber while it
 * holds a cartridge, since an armed fire will fire it.
 *
 * The switch takes no confirm and works armed or not: it is the operator's statement of what is in
 * the tube, and the arm is the guard. The fire button waits for the arm, and an empty tube's is inert
 * — except when rehearsing, which needs neither the arm nor a cartridge.
 */
export function TubeCell({
  trigger,
  cartridge,
  armed,
  rehearsing,
  ready,
  switching,
  onSwitch,
  onFire,
  onRelease,
}: {
  trigger: TriggerAttributeDescriptor
  /** The tube's cartridge, per the last `effects.armed` frame; null when it is empty. */
  cartridge: Cartridge | null
  armed: boolean
  /** Blind, or this window's vis source is the programmer: a fire is drawn and never sent. */
  rehearsing: boolean
  /** False on a read-only surface, with the desk unreachable, or before the patch is known. */
  ready: boolean
  /** A switch for this cannon is in flight. */
  switching: boolean
  onSwitch: (fitted: boolean) => void
  /** Resolves to the desk's hold id for a held fire. */
  onFire: () => Promise<number | null | undefined> | void
  onRelease?: (holdId: number) => void
}) {
  const fitted = cartridge != null
  const fired = cartridge?.lastFiredAt ?? null
  const label = rehearsing
    ? `Hold to rehearse ${trigger.label}`
    : !fitted
      ? 'No cartridge'
      : !armed
        ? `Arm to fire ${trigger.label}`
        : fired != null
          ? `Hold to fire ${trigger.label} again`
          : `Hold to fire ${trigger.label}`
  return (
    <div
      className={cn('flex min-w-0 flex-col gap-1.5 rounded-md border p-2', fitted ? 'border-amber-500' : 'border-input')}
      data-testid={`tube-${trigger.name}`}
    >
      <div className="flex items-center gap-2">
        <span className="mr-auto truncate text-sm font-semibold">{trigger.displayName}</span>
        <button
          type="button"
          role="switch"
          aria-checked={fitted}
          aria-label={`Cartridge in ${trigger.displayName}`}
          disabled={!ready || switching}
          onClick={() => onSwitch(!fitted)}
          className={cn(
            'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full border-2 border-transparent transition-colors',
            'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:cursor-not-allowed disabled:opacity-50',
            fitted ? 'bg-amber-500' : 'bg-input',
          )}
        >
          <span
            className={cn(
              'pointer-events-none block size-4 rounded-full bg-background shadow transition-transform',
              fitted ? 'translate-x-4' : 'translate-x-0',
            )}
          />
        </button>
      </div>
      <span className={cn('text-xs', fired != null ? 'text-amber-600 dark:text-amber-400' : 'text-muted-foreground')}>
        {!fitted ? 'empty' : fired != null ? `cartridge · fired ${clock(fired)}` : 'cartridge'}
      </span>
      <HoldToFireButton
        label={label}
        disabled={!ready || (!rehearsing && (!fitted || !armed))}
        armed={armed && !rehearsing && fitted}
        onFire={onFire}
        onRelease={onRelease}
      />
    </div>
  )
}
