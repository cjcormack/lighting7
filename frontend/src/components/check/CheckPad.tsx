import { useCallback, useEffect, useRef, useState } from 'react'
import { Crosshair, MapPin } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { FADER_HOLD_MS } from '@/components/editor/useLiveFader'
import { useLivePush } from '@/components/editor/useLivePush'
import type { CheckNudge, CheckPad } from '@/api/checkWsApi'
import { centreNudge, dragNudge, padPoint, sameNudge } from '@/lib/checkPad'
import { cn } from '@/lib/utils'
import { setCheckNudge } from '@/store/check'
import { useStoreLocateMutation } from '@/store/locate'

/**
 * Check's pan and tilt pad for a moving head (phone-views plan D21, §4): a relative drag nudges the
 * fixture up off its locate, *Fine* makes the drag finer, *Centre* lands it at the centre of both axes,
 * and *Set locate from here* stores where it points as the fixture's locate. The desk holds the nudge
 * and drops it on a step, so the dot is the desk's except while a finger holds it, and for a moment
 * after, as a fader's is. Each frame names the locate its drag was drawn from, so one still in flight
 * when the locate moves lands nowhere.
 */
/** A frame on the wire: the drag's nudge and the locate it was drawn from. */
interface Frame {
  nudge: CheckNudge
  locate: CheckNudge
}

const sameFrame = (a: Frame, b: Frame) => sameNudge(a.nudge, b.nudge) && sameNudge(a.locate, b.locate)

/**
 * A running drag: where it started, the nudge it started from at that [fine], and the latest nudge it
 * made, which the release sends. A Fine toggled mid-drag starts it afresh from the last move.
 */
interface Drag {
  id: number
  x: number
  y: number
  lastX: number
  lastY: number
  from: CheckNudge | null
  fine: boolean
  width: number
  height: number
  locate: CheckNudge
  latest: CheckNudge | null
}

export function CheckPadPanel({
  projectId,
  fixtureKey,
  pad,
  nudge,
  connected,
}: {
  projectId: number
  fixtureKey: string
  pad: CheckPad
  nudge: CheckNudge | null
  connected: boolean
}) {
  const [fine, setFine] = useState(false)
  const [held, setHeld] = useState<{ value: CheckNudge; settling: boolean } | null>(null)
  const drag = useRef<Drag | null>(null)
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const [storeLocate, { isLoading: storing }] = useStoreLocateMutation()
  const { push, flush, reset } = useLivePush<Frame>((frame) => setCheckNudge(projectId, fixtureKey, frame.nudge, frame.locate), {
    equals: sameFrame,
  })
  const locatePan = pad.pan.locate
  const locateTilt = pad.tilt.locate

  useEffect(() => {
    if (held?.settling && sameNudge(held.value, nudge)) setHeld(null)
  }, [held, nudge])
  const drop = useCallback(() => {
    if (timer.current) clearTimeout(timer.current)
    timer.current = null
    drag.current = null
    reset()
    setHeld(null)
  }, [reset])
  // A moved locate, like an unmount, lets go of the drag and the held dot drawn off the old one.
  useEffect(() => drop, [locatePan, locateTilt, drop])

  const settle = (value: CheckNudge) => {
    setHeld({ value, settling: true })
    if (timer.current) clearTimeout(timer.current)
    timer.current = setTimeout(() => setHeld(null), FADER_HOLD_MS)
  }
  const jump = (value: CheckNudge) => {
    reset()
    setCheckNudge(projectId, fixtureKey, value, { pan: locatePan, tilt: locateTilt })
    settle(value)
  }
  const end = (e: React.PointerEvent) => {
    const was = drag.current
    if (was?.id !== e.pointerId) return
    drag.current = null
    if (was.latest != null) {
      flush({ nudge: was.latest, locate: was.locate })
      reset()
      settle(was.latest)
    }
  }

  const shown = held?.value ?? nudge
  const point = padPoint(pad, shown)

  return (
    <div className="flex flex-col gap-2" data-check-pad="">
      <div
        role="group"
        aria-label="Pan and tilt — drag to nudge"
        aria-disabled={!connected || undefined}
        className={cn(
          'relative aspect-[4/3] w-full touch-none rounded-lg border bg-muted/30 select-none',
          connected ? 'cursor-grab' : 'cursor-not-allowed opacity-50',
        )}
        style={{
          backgroundImage:
            'linear-gradient(var(--border) 1px, transparent 1px), linear-gradient(90deg, var(--border) 1px, transparent 1px)',
          backgroundSize: '25% 25%',
        }}
        data-check-pad-area=""
        onPointerDown={(e) => {
          if (!connected || e.button !== 0) return
          e.preventDefault()
          e.currentTarget.setPointerCapture?.(e.pointerId)
          if (timer.current) clearTimeout(timer.current)
          const rect = e.currentTarget.getBoundingClientRect()
          drag.current = {
            id: e.pointerId,
            x: e.clientX,
            y: e.clientY,
            lastX: e.clientX,
            lastY: e.clientY,
            from: shown,
            fine,
            width: rect.width,
            height: rect.height,
            locate: { pan: locatePan, tilt: locateTilt },
            latest: null,
          }
          reset()
        }}
        onPointerMove={(e) => {
          let start = drag.current
          if (start?.id !== e.pointerId) return
          if (start.fine !== fine) {
            start = { ...start, x: start.lastX, y: start.lastY, from: start.latest ?? start.from, fine }
          }
          const next = dragNudge(pad, start.from, e.clientX - start.x, e.clientY - start.y, start.width, start.height, fine)
          drag.current = { ...start, lastX: e.clientX, lastY: e.clientY, latest: next }
          setHeld({ value: next, settling: false })
          push({ nudge: next, locate: start.locate })
        }}
        onPointerUp={end}
        onPointerCancel={end}
        onLostPointerCapture={end}
      >
        <span
          className="pointer-events-none absolute size-4 -translate-x-1/2 -translate-y-1/2 rounded-full bg-primary shadow-[0_0_0_2px_var(--background)]"
          style={{ left: `${point.x * 100}%`, top: `${(1 - point.y) * 100}%` }}
          data-check-pad-dot=""
        />
      </div>
      <div className="flex gap-2">
        <Button
          variant={fine ? 'default' : 'outline'}
          size="sm"
          aria-pressed={fine}
          onClick={() => setFine((on) => !on)}
          data-check-pad-fine=""
        >
          Fine
        </Button>
        <Button variant="outline" size="sm" disabled={!connected} onClick={() => jump(centreNudge(pad))}>
          <Crosshair className="size-4" /> Centre
        </Button>
        <Button
          variant="outline"
          size="sm"
          className="ml-auto"
          disabled={!connected || storing}
          onClick={() => {
            drop()
            void storeLocate({ projectId, targets: [{ type: 'fixture', key: fixtureKey }] })
          }}
        >
          <MapPin className="size-4" /> Set locate from here
        </Button>
      </div>
    </div>
  )
}
