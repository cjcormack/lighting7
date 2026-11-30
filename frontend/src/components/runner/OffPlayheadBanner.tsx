import { useState } from 'react'
import { Radio } from 'lucide-react'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'

/**
 * Shown while the operator is reading a stack that is **not** the playhead.
 *
 * This exists because browsing and arming were split (desk-simplification session 2b). A tab click
 * used to move the server playhead, so "the stack I am looking at" and "the stack GO will fire"
 * could never disagree — at the cost of making a single unconfirmed click take the live cue off
 * stage. Now they can disagree, and when they do the operator has to be told, or the transport
 * appears to act on the wrong stack.
 *
 * So the banner does two jobs, and they are deliberately different weights:
 *
 *  - **Jump to live** is navigation — free, reversible, and the one most people want.
 *  - **Make this stack live** is the old tab-click behaviour, now labelled and confirm-gated. It is
 *    still available while the show is locked, because moving the playhead is *transport*, not
 *    editing; the lock guards the show's contents, not where it is playing from.
 *
 * *Make this stack live* is `POST /show/go-to` under `STANDBY` with no cue: nothing on stage
 * moves, the stack on stage keeps it, and the next GO starts the target and takes that stack down as
 * it lands. It still asks first while another stack has a cue on stage, because it changes what GO
 * fires; with nothing on stage it goes straight through. A busk stack is never the playhead (lighting7 busk-stack plan D4), so its host passes no
 * [onMakeLive] and only *Jump to live* is offered.
 */
export function OffPlayheadBanner({
  liveStackName,
  selectedStackName,
  onStageName,
  onJumpToLive,
  onMakeLive,
}: {
  /** The playhead stack's name, or null when the show is not running. */
  liveStackName: string | null
  selectedStackName: string
  /**
   * The running-order stack with a cue on stage other than the one being read (`stackOnStage`), or
   * null when there is none: the playhead's, or one it left on stage until its next GO.
   */
  onStageName: string | null
  onJumpToLive: () => void
  /** Absent for a stack that cannot be the playhead. */
  onMakeLive?: () => void
}) {
  const [confirming, setConfirming] = useState(false)

  return (
    <div className="flex shrink-0 flex-wrap items-center gap-x-3 gap-y-1.5 border-b border-amber-500/40 bg-amber-500/10 px-3 py-2 text-xs">
      <span className="flex items-center gap-1.5 font-medium text-amber-700 dark:text-amber-300">
        <Radio className="size-3.5" />
        {liveStackName
          ? `You are reading ${selectedStackName}. GO fires ${liveStackName}.`
          : `You are reading ${selectedStackName}. The show is not running.`}
      </span>
      <div className="ml-auto flex items-center gap-2">
        {liveStackName && (
          <Button size="sm" variant="outline" className="h-6 px-2 text-xs" onClick={onJumpToLive}>
            Jump to live
          </Button>
        )}
        {onMakeLive && (
          <Button
            size="sm"
            variant="outline"
            className="h-6 px-2 text-xs"
            onClick={() => (onStageName != null ? setConfirming(true) : onMakeLive())}
          >
            Make this stack live
          </Button>
        )}
      </div>

      <Dialog open={confirming} onOpenChange={setConfirming}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Move the playhead to {selectedStackName}?</DialogTitle>
            <DialogDescription>
              {onStageName} stays on stage. The next GO starts {selectedStackName}{' '}
              and takes it down as {selectedStackName} comes in.
            </DialogDescription>
          </DialogHeader>
          <DialogFooter className="flex-row justify-end gap-2">
            <Button variant="outline" onClick={() => setConfirming(false)}>
              Cancel
            </Button>
            <Button
              onClick={() => {
                setConfirming(false)
                onMakeLive?.()
              }}
            >
              Move the playhead
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  )
}
