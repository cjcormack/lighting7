import { GripVertical, X } from 'lucide-react'
import { useSortable } from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import { Input } from '@/components/ui/input'
import { MarkerRow } from '@/components/runner/MarkerRow'
import { ActStartCaption } from './ActDivider'
import { useTypedName } from './useTypedName'
import { UNSAVED_EDGE_CLASS } from '@/hooks/useShowStacks'
import { cn } from '@/lib/utils'

interface ShowMarkerRowProps {
  id: number
  name: string
  /** Every save of one bout of typing shares its [gesture]. */
  onRename: (name: string, gesture: string) => void
  onDelete: () => void
  /** Show-safe mode: no dragging, no renaming, no deleting. */
  locked?: boolean
  /** The marker names the act that starts after it, so it carries the act's caption (show-time plan §4). */
  actStart?: boolean
  /** Why nothing can be edited just now, though the show is unlocked: the desk has fallen behind. */
  pausedReason?: string | null
  /** A change to it is not saved yet, and saves have fallen behind. */
  unsaved?: boolean
}

export function ShowMarkerRow({
  id,
  name,
  onRename,
  onDelete,
  locked = false,
  actStart = false,
  pausedReason = null,
  unsaved = false,
}: ShowMarkerRowProps) {
  const { text, change, forget } = useTypedName(name, onRename)

  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({
    id,
    disabled: locked || pausedReason != null,
  })

  const style = {
    transform: CSS.Transform.toString(transform),
    transition,
    zIndex: isDragging ? 50 : undefined,
    opacity: isDragging ? 0.5 : undefined,
  }

  // Locked, a separator is just a labelled divider — the same one the phone cue list and the
  // Prompt Book rail draw, so render `MarkerRow` rather than a second spelling of it. The wrapper
  // keeps the unlocked row's padding and grip-column spacer, and suppresses `MarkerRow`'s own
  // horizontal padding, so the divider starts at the same x in both states: nothing shifts
  // sideways as the lock flips.
  if (locked) {
    return (
      <div
        ref={setNodeRef}
        style={style}
        {...attributes}
        className="py-2 px-4 hover:bg-muted/10 transition-colors"
      >
        <div className="flex items-center gap-2.5">
          <div className="size-4 shrink-0" />
          <MarkerRow name={name} className="min-w-0 flex-1 px-0 py-0" />
        </div>
        {actStart && <ActStartCaption />}
      </div>
    )
  }

  return (
    <div
      ref={setNodeRef}
      style={style}
      {...attributes}
      className={cn('py-2 px-4 hover:bg-muted/10 transition-colors', unsaved && UNSAVED_EDGE_CLASS)}
    >
      <div className="flex items-center gap-2.5">
        <div
          {...listeners}
          className="flex items-center justify-center text-muted-foreground hover:text-foreground cursor-grab"
        >
          <GripVertical className="size-4" />
        </div>
        <div className="flex-1 h-px bg-border" />
        <Input
          value={text}
          onChange={(e) => change(e.target.value)}
          readOnly={pausedReason != null}
          title={pausedReason ?? undefined}
          onClick={(e) => e.stopPropagation()}
          className="h-7 w-auto min-w-[120px] max-w-[200px] text-center text-xs font-medium text-muted-foreground bg-card border-border"
        />
        <div className="flex-1 h-px bg-border" />
        <button
          className="size-5 flex items-center justify-center text-muted-foreground hover:text-destructive transition-colors disabled:opacity-50"
          disabled={pausedReason != null}
          title={pausedReason ?? undefined}
          onClick={(e) => {
            e.stopPropagation()
            forget()
            onDelete()
          }}
        >
          <X className="size-3.5" />
        </button>
      </div>
      {actStart && <ActStartCaption />}
    </div>
  )
}
