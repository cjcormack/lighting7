import { useEffect, useRef, useSyncExternalStore } from 'react'
import { cn } from '@/lib/utils'
import { useMaster1Uuid, useSpeedMasterBpm } from '../store/speedMasters'
import { beatClockFor } from './beatClock'

/** Which master this dot beats for. Omitted → master 1. */
export interface BeatIndicatorMaster {
  /** May be null for master 1 — callers that only hold the write-side convention. */
  uuid: string | null
  index: number
}

/**
 * A dot that pulses on its master's beat. The beat itself is the master's shared clock
 * ([beatClockFor]); until its first server frame the dot is an empty ring — "not synced" is shown
 * rather than guessed.
 *
 * A flash is written straight to the DOM, never through React state, and only while the dot is on
 * screen: the speed-master block keeps every layout arm mounted, and a hidden arm's dot should cost
 * nothing per beat.
 *
 * Always follows the keyed `speedMasters.beat` stream, so a dot beside a master-2 effect beats at
 * master 2's tempo. Omitting [master], or passing master 1 with a null uuid, resolves to master 1's
 * real uuid via [useMaster1Uuid] — see there for why null cannot be used directly.
 */
export function BeatIndicator({
  className,
  master,
}: {
  className?: string
  master?: BeatIndicatorMaster | null
}) {
  const master1Uuid = useMaster1Uuid()
  const target = master?.uuid ?? master1Uuid
  const liveBpm = useSpeedMasterBpm(target)
  const clock = beatClockFor(target)
  const synced = useSyncExternalStore(clock.subscribeSync, clock.isSynced)
  const dotRef = useRef<HTMLDivElement>(null)
  const flashRef = useRef<HTMLSpanElement>(null)

  useEffect(() => {
    clock.retune(liveBpm)
  }, [clock, liveBpm])

  useEffect(() => {
    const dot = dotRef.current
    if (!synced || !dot) return
    const show = (lit: boolean) => {
      dot.toggleAttribute('data-beat', lit)
      flashRef.current?.classList.toggle('opacity-100', lit)
      flashRef.current?.classList.toggle('opacity-0', !lit)
    }
    let unsubscribe: (() => void) | null = null
    const attach = () => {
      unsubscribe ??= clock.subscribeBeat(show)
    }
    const detach = () => {
      unsubscribe?.()
      unsubscribe = null
      show(false)
    }
    if (typeof IntersectionObserver === 'undefined') {
      attach()
      return detach
    }
    const observer = new IntersectionObserver((entries) => (entries.at(-1)?.isIntersecting ? attach() : detach()))
    observer.observe(dot)
    return () => {
      observer.disconnect()
      detach()
    }
  }, [clock, synced])

  return (
    <div
      ref={dotRef}
      className={cn(
        'relative size-3 rounded-full',
        synced ? 'bg-muted-foreground/25' : 'border border-muted-foreground/40',
        className
      )}
    >
      {synced && (
        <span
          ref={flashRef}
          className="absolute inset-0 rounded-full bg-primary opacity-0 transition-opacity duration-75 will-change-[opacity]"
        />
      )}
    </div>
  )
}
