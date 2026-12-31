import { ArrowDownToLine } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

/** A selection bar's *Put into the Look…*; a narrow bar leaves it to the cell's editor, which reaches the same selection. */
export function PutIntoLookButton({ onPress, disabled, className }: { onPress: () => void; disabled?: boolean; className?: string }) {
  return (
    <Button
      variant="outline"
      size="sm"
      data-put-into-look-button
      className={cn('hidden shrink-0 @[900px]:inline-flex', className)}
      disabled={disabled}
      onClick={onPress}
      title="Put the selection’s own values into the Look beneath them, for every cue using it…"
      aria-label="Put into the Look"
    >
      <ArrowDownToLine className="size-3.5" />
    </Button>
  )
}
