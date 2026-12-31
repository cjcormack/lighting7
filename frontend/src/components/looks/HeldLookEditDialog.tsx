import { useRef } from 'react'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { LookImpactLines } from './LookImpactLines'
import type { LookImpact } from '@/api/looksApi'

export type HeldEditAnswer = 'change' | 'keep' | 'cancel'

/** A Look's edit held back while the operator is asked about the other cues using it. */
export interface HeldLookEdit {
  impact: LookImpact
  /** The operator is in a cue, which the count leaves out. */
  inCue: boolean
  /** The cue the edit can stay in, or null where it can stay in none. */
  keepIn: string | null
  answer: (answer: HeldEditAnswer) => void
}

/** Asked at the first edit to an opened Look that other cues use, before anything is sent. */
export function HeldLookEditDialog({ held }: { held: HeldLookEdit | null }) {
  // Drawn while the dialog animates out.
  const lastRef = useRef(held)
  if (held != null) lastRef.current = held
  const shown = lastRef.current
  const firstRef = useRef<HTMLButtonElement>(null)
  return (
    <Dialog open={held != null} onOpenChange={(open) => !open && held?.answer('cancel')}>
      <DialogContent
        data-held-look-edit
        onOpenAutoFocus={(e) => {
          e.preventDefault()
          firstRef.current?.focus()
        }}
      >
        <DialogHeader>
          <DialogTitle>Change {shown?.impact.lookName} everywhere?</DialogTitle>
          <DialogDescription>
            {shown?.inCue === false ? 'Cues' : 'Other cues'} use this Look. Nothing has been changed yet.
          </DialogDescription>
        </DialogHeader>
        {shown && <LookImpactLines impact={shown.impact} every={!shown.inCue} />}
        <DialogFooter>
          <Button variant="outline" onClick={() => held?.answer('cancel')}>
            Cancel
          </Button>
          <Button
            ref={shown?.keepIn == null ? firstRef : undefined}
            variant={shown?.keepIn == null ? 'default' : 'outline'}
            onClick={() => held?.answer('change')}
          >
            Change the Look
          </Button>
          {shown?.keepIn != null && (
            <Button
              ref={firstRef}
              onClick={() => held?.answer('keep')}
              title={`Set it as your own value over the Look; Update saves it in ${shown.keepIn}`}
            >
              Keep it in this cue
            </Button>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
