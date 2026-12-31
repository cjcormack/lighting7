import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
import { toast } from 'sonner'
import { HeldLookEditDialog, type HeldEditAnswer, type HeldLookEdit } from './HeldLookEditDialog'
import { reachesCues } from './LookImpactLines'
import type { LookImpact } from '@/api/looksApi'

/** One Look from when it is opened until it is next opened. */
export interface OpenedLook {
  /** The operator has said to change it for every cue using it. */
  agreed: boolean
}

/** The cue the operator is in, which the count leaves out. */
export interface CueEditedIn {
  cueId: number
  name: string
}

export interface HeldLookEdits {
  /**
   * Ask about an edit to [opened], unless it is agreed or [count] says no cue but the one in hand uses
   * it. [cueIn] is read as the question comes up; [keepable] says whether the edit can stay in that cue.
   */
  ask: (
    opened: OpenedLook,
    count: (exceptCueId: number | undefined) => Promise<LookImpact>,
    cueIn?: () => CueEditedIn | null,
    keepable?: boolean,
  ) => Promise<HeldEditAnswer>
  /** Whether a question is on screen. */
  asking: () => boolean
  dialog: ReactNode
}

/** Holds a Look's edits until the operator has said to change the cues using it: one question at a time, in the order they came. */
export function useHeldLookEdit(): HeldLookEdits {
  const [held, setHeld] = useState<HeldLookEdit | null>(null)
  const heldRef = useRef<HeldLookEdit | null>(null)
  const mountedRef = useRef(false)
  const questionsRef = useRef<Promise<unknown>>(Promise.resolve())

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
      const question = heldRef.current
      if (question == null) return
      sayLeftUnsaved(question.impact.lookName)
      question.answer('cancel')
    }
  }, [])

  const ask = useCallback<HeldLookEdits['ask']>((opened, count, cueIn, keepable = true) => {
    const turn = async (): Promise<HeldEditAnswer> => {
      if (opened.agreed) return 'change'
      const cue = cueIn?.() ?? null
      const impact = await count(cue?.cueId)
      if (!reachesCues(impact)) return 'change'
      if (!mountedRef.current) {
        sayLeftUnsaved(impact.lookName)
        return 'cancel'
      }
      const answer = await new Promise<HeldEditAnswer>((resolve) => {
        const question: HeldLookEdit = { impact, inCue: cue != null, keepIn: keepable ? (cue?.name ?? null) : null, answer: resolve }
        heldRef.current = question
        setHeld(question)
      })
      heldRef.current = null
      setHeld(null)
      if (answer === 'change') opened.agreed = true
      return answer
    }
    const asked = questionsRef.current.then(turn, turn)
    questionsRef.current = asked.catch(() => {})
    return asked
  }, [])

  const asking = useCallback(() => heldRef.current != null, [])
  return { ask, asking, dialog: <HeldLookEditDialog held={held} /> }
}

function sayLeftUnsaved(lookName: string) {
  toast.warning(`${lookName} was not changed: cues use it, and you left before saying to change it.`, { id: 'look-left-unsaved' })
}
