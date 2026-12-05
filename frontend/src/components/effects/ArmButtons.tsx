import { Flame } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { formatError } from '@/lib/formatError'
import { MAX_ARM_SECONDS } from '@/api/effectsApi'
import { useArmEffectsMutation, useEffectsArm } from '@/store/effects'
import { useArmCountdown } from './useArmCountdown'

/**
 * *Arm · 60 s*, or *Disarm · n s* with **+60 s** beside it: the desk's one arm, on the
 * Pyro panel and each cannon's panel. +60 s arms again for what is left plus a minute (the desk holds
 * 10 min at most), never dropping or shortening the arm.
 */
export function ArmButtons({ projectId, ready }: { projectId: number; ready: boolean }) {
  const arm = useEffectsArm()
  const seconds = useArmCountdown(arm)
  const [setArm, { isLoading: arming }] = useArmEffectsMutation()

  const armFor = (on: boolean, seconds?: number) => {
    if (!ready) return
    setArm(seconds == null ? { projectId, on } : { projectId, on, seconds })
      .unwrap()
      .catch((e: unknown) => toast.error(`Couldn't ${on ? 'arm' : 'disarm'}: ${formatError(e)}`))
  }

  const extend = () => {
    if (arm.armedUntilMs == null) return
    const left = Math.max(0, Math.ceil((arm.armedUntilMs - performance.now()) / 1000))
    armFor(true, Math.min(left + 60, MAX_ARM_SECONDS))
  }

  return (
    <div className="flex gap-2">
      <Button
        type="button"
        variant={arm.armed ? 'destructive' : 'outline'}
        className="h-10 flex-1 font-bold uppercase tracking-wider"
        disabled={!ready || arming}
        onClick={() => armFor(!arm.armed)}
        title={arm.armed ? 'Disarm the desk: every cannon, every window' : 'Arm the desk for 60 s: every cannon, every window'}
      >
        <Flame className="size-4" />
        {arm.armed ? `Disarm · ${seconds ?? 0} s` : 'Arm · 60 s'}
      </Button>
      {arm.armed && (
        <Button
          type="button"
          variant="outline"
          className="h-10 font-bold"
          disabled={!ready || arming}
          onClick={extend}
          title="Add 60 s to the arm, keeping it held"
        >
          +60 s
        </Button>
      )}
    </div>
  )
}
