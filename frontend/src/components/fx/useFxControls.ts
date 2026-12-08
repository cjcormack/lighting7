import { useCallback } from 'react'
import { usePauseFxMutation, useRemoveFxMutation, useResumeFxMutation, useSetFxBypassMutation } from '@/store/fixtureFx'
import type { ActiveFx } from '@/store/fixtureFx'
import { usePauseGroupFxMutation, useRemoveGroupFxMutation, useResumeGroupFxMutation } from '@/store/groups'

/**
 * Pause or resume one running effect — a group's through the group routes, anything else by its
 * target key. The live editor and the applied tables both press it, so a row and the editor beside
 * it cannot send two different requests. A refusal is reported by `errorToastMiddleware`; the
 * `.catch` only stops the unhandled rejection.
 */
export function useToggleFxPause(): (effect: ActiveFx) => void {
  const [pauseFx] = usePauseFxMutation()
  const [resumeFx] = useResumeFxMutation()
  const [pauseGroupFx] = usePauseGroupFxMutation()
  const [resumeGroupFx] = useResumeGroupFxMutation()
  return useCallback(
    (effect: ActiveFx) => {
      const request = effect.isGroupTarget
        ? (effect.isRunning ? pauseGroupFx : resumeGroupFx)({ id: effect.id, groupName: effect.targetKey })
        : (effect.isRunning ? pauseFx : resumeFx)({ id: effect.id, fixtureKey: effect.targetKey })
      request.unwrap().catch(() => {})
    },
    [pauseFx, pauseGroupFx, resumeFx, resumeGroupFx],
  )
}

/** Bypass one effect or end its bypass, flipping what the desk last reported. */
export function useToggleFxBypass(): (effect: Pick<ActiveFx, 'id' | 'bypassed'>) => void {
  const [setFxBypass] = useSetFxBypassMutation()
  return useCallback(
    (effect: Pick<ActiveFx, 'id' | 'bypassed'>) => {
      setFxBypass({ id: effect.id, bypassed: effect.bypassed !== true }).unwrap().catch(() => {})
    },
    [setFxBypass],
  )
}

/** Stop one running effect — the FX table's *Stop*, as `useToggleFxPause` is its pause. */
export function useStopFx(): (effect: ActiveFx) => void {
  const [removeFx] = useRemoveFxMutation()
  const [removeGroupFx] = useRemoveGroupFxMutation()
  return useCallback(
    (effect: ActiveFx) => {
      const request = effect.isGroupTarget
        ? removeGroupFx({ id: effect.id, groupName: effect.targetKey })
        : removeFx({ id: effect.id, fixtureKey: effect.targetKey })
      request.unwrap().catch(() => {})
    },
    [removeFx, removeGroupFx],
  )
}
