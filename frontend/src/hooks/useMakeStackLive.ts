import { useCallback } from 'react'
import type { CueStack, GoToMode } from '../api/cueStacksApi'
import { useGoToStackMutation } from '../store/cueStacks'
import type { ShowBarState } from './useShowBarProps'
import { isInRunningOrder } from '../lib/runningOrder'

export interface MakeStackLiveOptions {
  /** The entry to stand by on, or to fire; absent, the stack's armed standby or first cue. */
  entryId?: number
  /** `STANDBY` (the default) arms and fires nothing; `FIRE` goes there at once. */
  mode?: GoToMode
}

/**
 * Move the playhead to a stack the operator is reading — `OffPlayheadBanner`'s *Make live*, and a
 * row's *Next: Act 2 Q8* and *Go to this cue now*.
 *
 * Shared by the Show view, its phone layout, the busk view's Show tab and the Prompt Book's rail, so
 * that no two surfaces arm a stack two different ways. `POST /show/go-to` does the whole move: under
 * `STANDBY` the stack being left keeps the stage until the next GO, which lets it go as the new cue
 * lands; under `FIRE` the GO happens at once. So the client deactivates nothing.
 *
 * Making the playhead's own stack live is a no-op; arming a cue in it is `transport.setStandby`.
 */
export function useMakeStackLive(
  projectId: number,
  activeStackId: number | null,
  transport: Pick<ShowBarState['transport'], 'cancelAnimations'>,
): (target: CueStack, options?: MakeStackLiveOptions) => void {
  const [goToStack] = useGoToStackMutation()
  const { cancelAnimations } = transport
  return useCallback(
    (target: CueStack, options: MakeStackLiveOptions = {}) => {
      if (!isInRunningOrder(target) || target.id === activeStackId) return
      cancelAnimations()
      const { entryId, mode = 'STANDBY' } = options
      goToStack({ projectId, stackId: target.id, ...(entryId != null ? { entryId } : {}), mode })
        .unwrap()
        .catch(() => {
          // Reported by errorToastMiddleware; caught here only to stop the unhandled rejection.
        })
    },
    [activeStackId, projectId, cancelAnimations, goToStack],
  )
}
