import { useEffect, useRef, useState } from 'react'
import { Play, Square } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { formatError } from '@/lib/formatError'
import { NOT_ANSWERED, NOT_ANSWERING, NoAnswer, saveQueue } from '@/lib/saveQueue'
import { errorCode } from '@/lib/venueSyncRefusal'
import { usePlayCueTransitionMutation } from '@/store/cueStacks'

interface TransitionPlaybackProps {
  transition: { projectId: number; stackId: number; entryId: number; fromEntryId: number | null }
  playing: boolean
  canPlay: boolean
  /** Starts the playhead, or stops it. */
  onPlay: () => void
  /** The desk is working out an edit, which a play would miss. */
  disabled: boolean
  /** Given, a press of *Play on the rig* says why it cannot, or asks to unlock. */
  onRefused?: () => void
  /** Ends an edit still being made, so that the play has it. */
  onBeforeRig: () => void
  note: string | null
}

/** *Play*, which moves the playhead alone, and *Play on the rig*, which runs the real transition after everything edited so far is saved. */
export function TransitionPlayback({ transition, playing, canPlay, onPlay, disabled, onRefused, onBeforeRig, note }: TransitionPlaybackProps) {
  const [send] = usePlayCueTransitionMutation()
  const [open, setOpen] = useState(false)
  // Kept once closed, so the confirm animates shut with its words.
  const [asked, setAsked] = useState('')
  const present = useRef(false)
  useEffect(() => {
    present.current = true
    return () => {
      present.current = false
    }
  }, [])

  const playOnRig = async (confirm: boolean) => {
    if (onRefused != null) return onRefused()
    onBeforeRig()
    const say = (why: string) => toast.error('The transition was not played', { id: 'play-transition', description: why })
    try {
      const played = await saveQueue.after(() => saveQueue.request(() => send({ ...transition, confirm }).unwrap()))
      if (played == null) say(NOT_ANSWERING)
    } catch (error) {
      if (error instanceof NoAnswer) return say(NOT_ANSWERED)
      if (errorCode(error) !== 'WOULD_TAKE_OFF') return say(formatError(error))
      if (!present.current) return
      setAsked(formatError(error))
      setOpen(true)
    }
  }

  return (
    <div className="flex flex-wrap items-center gap-1.5 text-xs text-muted-foreground">
      <Button variant="outline" size="sm" className="h-7 gap-1 px-2 text-xs" title="Moves the playhead through the transition; nothing is sent" disabled={!canPlay} onClick={onPlay}>
        {playing ? <Square className="size-3.5" /> : <Play className="size-3.5" />}
        {playing ? 'Stop' : 'Play'}
      </Button>
      <Button
        variant="outline"
        size="sm"
        className="h-7 px-2 text-xs"
        title="Snaps to the cue it goes from, then runs the real transition. It fires no events and no follow"
        disabled={disabled}
        onClick={() => void playOnRig(false)}
      >
        Play on the rig
      </Button>
      {note != null && <span data-stage-note>{note}</span>}
      <AlertDialog open={open} onOpenChange={setOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Play the transition on the rig?</AlertDialogTitle>
            <AlertDialogDescription>{asked}</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction onClick={() => void playOnRig(true)}>Play on the rig</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  )
}
