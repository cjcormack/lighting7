import { useCallback, useMemo, useState, type ReactNode } from 'react'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import type { CueStack } from '../api/cueStacksApi'
import { stackOnStage, type CueGoTo } from '../components/runner/cueGoTo'
import { refuseUnsavedPlace } from '../components/runner/deskPlace'
import { isInRunningOrder } from '../lib/runningOrder'
import { useMakeStackLive } from './useMakeStackLive'
import type { ShowBarState } from './useShowBarProps'

interface Pending {
  mode: 'STANDBY' | 'FIRE'
  stack: CueStack
  entryId: number
  cue: string
  live: string
}

function cueWord(stack: CueStack, entryId: number): string {
  const row = stack.cues.find((c) => c.entryId === entryId)
  if (row == null) return 'this cue'
  return row.cueNumber ? `Q${row.cueNumber}` : row.name
}

/**
 * *Next: Act 2 Q8* and *Go to this cue now* for a page that owns the show transport: the [CueGoTo]
 * its rows read, and the confirm it draws, which asks first whenever another stack in the running
 * order has a cue on stage. Both are `POST /show/go-to` through `useMakeStackLive`.
 */
export function useCueGoTo({
  projectId,
  stacks,
  activeStackId,
  transport,
}: {
  projectId: number
  stacks: CueStack[] | undefined
  activeStackId: number | null
  transport: Pick<ShowBarState['transport'], 'cancelAnimations'>
}): { goTo: CueGoTo; dialog: ReactNode } {
  const makeLive = useMakeStackLive(projectId, activeStackId, transport)
  const [pending, setPending] = useState<Pending | null>(null)

  const reaches = useCallback(
    (stackId: number | null | undefined) => {
      if (activeStackId == null || stackId == null || stackId === activeStackId) return false
      const stack = stacks?.find((s) => s.id === stackId)
      return stack != null && isInRunningOrder(stack)
    },
    [stacks, activeStackId],
  )

  const ask = useCallback(
    (mode: Pending['mode'], stackId: number, entryId: number) => {
      const stack = stacks?.find((s) => s.id === stackId)
      if (stack == null || !reaches(stackId) || refuseUnsavedPlace(stack, entryId)) return
      const live = stackOnStage(stacks, activeStackId, stackId)
      if (live == null) {
        makeLive(stack, { entryId, mode })
        return
      }
      setPending({ mode, stack, entryId, cue: cueWord(stack, entryId), live: live.name })
    },
    [stacks, activeStackId, reaches, makeLive],
  )

  const goTo = useMemo<CueGoTo>(
    () => ({
      reaches,
      nextLabel: (stackId, cue) => {
        const stack = stacks?.find((s) => s.id === stackId)
        return `Next: ${stack?.name ?? 'stack'} ${cue.cueNumber ? `Q${cue.cueNumber}` : cue.name}`
      },
      next: (stackId, entryId) => ask('STANDBY', stackId, entryId),
      goNow: (stackId, entryId) => ask('FIRE', stackId, entryId),
    }),
    [reaches, stacks, ask],
  )

  const confirm = () => {
    if (pending == null) return
    setPending(null)
    makeLive(pending.stack, { entryId: pending.entryId, mode: pending.mode })
  }

  const dialog = (
    <Dialog open={pending != null} onOpenChange={(open) => !open && setPending(null)}>
      {pending && (
        <DialogContent>
          <DialogHeader>
            <DialogTitle>
              {pending.mode === 'STANDBY'
                ? `Make ${pending.stack.name} ${pending.cue} next?`
                : `Go to ${pending.stack.name} ${pending.cue} now?`}
            </DialogTitle>
            <DialogDescription>
              {pending.mode === 'STANDBY'
                ? `${pending.live} stays on stage. The next GO fires ${pending.cue} and takes ${pending.live} down as it lands.`
                : `${pending.live} is on stage. This fires ${pending.cue} at once and takes ${pending.live} down.`}
            </DialogDescription>
          </DialogHeader>
          <DialogFooter className="flex-row justify-end gap-2">
            <Button variant="outline" onClick={() => setPending(null)}>
              Cancel
            </Button>
            <Button onClick={confirm}>{pending.mode === 'STANDBY' ? 'Make it next' : 'Go now'}</Button>
          </DialogFooter>
        </DialogContent>
      )}
    </Dialog>
  )

  return { goTo, dialog }
}
