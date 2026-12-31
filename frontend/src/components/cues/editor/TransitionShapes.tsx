import { useState } from 'react'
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
import type { TransitionShape } from '@/api/stackTimelineApi'
import { TRANSITION_SHAPES } from '@/lib/transition/shapes'

interface TransitionShapesProps {
  laneCount: number
  disabled: boolean
  /** Given, a press says why the transition cannot be edited, or asks to unlock. */
  onRefused?: () => void
  /** Null takes every lane away. */
  onShape: (shape: TransitionShape | null) => void
  onCopy: () => void
}

interface Choice {
  shape: TransitionShape | null
  label: string
  does: string
}

const CHOICES: readonly Choice[] = [...TRANSITION_SHAPES, { shape: null, label: 'No timing of its own', does: 'Everything uses the cue’s fade' }]

/** *Start from*, a ready-made set of lanes in place of the cue's, asked about first where it has some; and *Copy timing to…*. */
export function TransitionShapes({ laneCount, disabled, onRefused, onShape, onCopy }: TransitionShapesProps) {
  const [open, setOpen] = useState(false)
  // Kept once closed, so the confirm animates shut with its words.
  const [asked, setAsked] = useState({ choice: CHOICES[0], lanes: 0 })
  const isClear = asked.choice.shape == null
  const press = (choice: Choice) => {
    if (onRefused != null) onRefused()
    else if (laneCount > 0) {
      setAsked({ choice, lanes: laneCount })
      setOpen(true)
    } else onShape(choice.shape)
  }
  return (
    <div className="flex flex-wrap items-center gap-1.5 text-xs text-muted-foreground">
      Start from
      {CHOICES.map((choice) => (
        <Button key={choice.label} variant="outline" size="sm" className="h-7 px-2 text-xs" title={choice.does} disabled={disabled || (choice.shape == null && laneCount === 0)} onClick={() => press(choice)}>
          {choice.label}
        </Button>
      ))}
      <Button variant="ghost" size="sm" className="ml-auto h-7 px-2 text-xs" title="Give other cues this one’s lanes, fade and curve" disabled={disabled} onClick={onRefused ?? onCopy}>
        Copy timing to…
      </Button>
      <AlertDialog open={open} onOpenChange={setOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{asked.choice.label}?</AlertDialogTitle>
            <AlertDialogDescription>
              This cue has {asked.lanes === 1 ? 'a lane' : `${asked.lanes} lanes`} of its own, which {isClear ? 'this takes away' : 'this replaces'}.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction onClick={() => onShape(asked.choice.shape)}>{isClear ? 'Clear the lanes' : 'Replace the lanes'}</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  )
}
