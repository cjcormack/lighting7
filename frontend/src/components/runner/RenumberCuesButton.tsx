import { useCallback, useId, useState } from 'react'
import { ListOrdered } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { WORD_CLASS } from '@/components/sheet/toolbarFolds'
import { cueNumberValue } from '@/lib/cueNumber'
import { useRenumberCueStackEntriesMutation } from '@/store/cueStacks'
import { ignoreReportedError } from '@/store/errorToastMiddleware'

/** The highest cue number's whole part: a renumber writes whole numbers only. */
const MAX_WHOLE = 9999

/** A selected cue the renumber writes, in stack order. */
export interface RenumberRow {
  entryId: number
  cueNumber: string | null
}

/** The whole number a field holds, or null for anything else. */
function wholeOf(text: string): number | null {
  const trimmed = text.trim()
  return /^\d+$/.test(trimmed) ? Number(trimmed) : null
}

/**
 * Why a renumber of `count` cues from `start` by `step` cannot be sent, or null. Whole numbers only:
 * the first 0 or more, the step 1 or more, the last at most 9999.
 */
export function renumberProblem(count: number, start: string, step: string): string | null {
  const first = wholeOf(start)
  const by = wholeOf(step)
  if (first == null) return 'The first number is a whole number, 0 or more'
  if (by == null || by < 1) return 'The step is a whole number, 1 or more'
  const last = first + by * (count - 1)
  if (last > MAX_WHOLE) return `The last cue would be Q${last}; cue numbers go up to ${MAX_WHOLE}`
  return null
}

/** The numbers a renumber writes: `start`, `start + step`, … */
export function renumberPreview(count: number, start: number, step: number): string {
  const numbers = Array.from({ length: Math.min(count, 4) }, (_, i) => `Q${start + step * i}`)
  if (count > 4) numbers.splice(3, 1, '…', `Q${start + step * (count - 1)}`)
  return numbers.join(', ')
}

/** Where a renumber starts by default: the first cue's whole number, else 1. */
export function renumberStartOf(cueNumber: string | null | undefined): string {
  const first = cueNumber != null ? cueNumberValue(cueNumber) : null
  return String(first != null ? Math.max(Math.floor(first), 0) : 1)
}

/**
 * The renumber call and its toast, shared by the bar's *Renumber…* and the Cue # column's batch
 * editor. Answers whether the desk took it.
 */
export function useRenumberCues(projectId: number, stackId: number) {
  const [mutate, { isLoading }] = useRenumberCueStackEntriesMutation()
  const renumber = useCallback(
    (entryIds: readonly number[], start: number, step: number): Promise<boolean> =>
      mutate({ projectId, stackId, entryIds: [...entryIds], start, step })
        .unwrap()
        .then(() => {
          toast.success(`Renumbered ${entryIds.length} ${entryIds.length === 1 ? 'cue' : 'cues'} from Q${start}`)
          return true
        })
        .catch(() => {
          ignoreReportedError()
          return false
        }),
    [mutate, projectId, stackId],
  )
  return { renumber, isLoading }
}

/**
 * The start-and-step form: *First*, *Step*, the landing previewed, and *Renumber*. Its state is its
 * own from mount, so a host remounts it to seed it afresh.
 */
export function RenumberForm({
  count,
  initialStart,
  seeded = false,
  busy = false,
  onSubmit,
  onCancel,
}: {
  count: number
  initialStart: string
  /** [initialStart] is the character typed at the grid (`useEditorKeyboard`). */
  seeded?: boolean
  busy?: boolean
  onSubmit: (start: number, step: number) => void
  /** Draws *Cancel* beside *Renumber*. */
  onCancel?: () => void
}) {
  const [start, setStart] = useState(initialStart)
  const [step, setStep] = useState('1')
  const id = useId()
  const problem = renumberProblem(count, start, step)

  return (
    <form
      className="space-y-3"
      onSubmit={(e) => {
        e.preventDefault()
        if (problem == null && !busy) onSubmit(Number(start.trim()), Number(step.trim()))
      }}
    >
      <p className="text-sm font-medium">
        Renumber {count} {count === 1 ? 'cue' : 'cues'}
      </p>
      <div className="flex gap-2">
        <div className="flex-1 space-y-1">
          <Label htmlFor={`${id}-start`} className="text-xs">
            First
          </Label>
          <Input
            id={`${id}-start`}
            type="text"
            inputMode="numeric"
            autoComplete="off"
            data-seeded={seeded ? '' : undefined}
            value={start}
            onChange={(e) => setStart(e.target.value)}
          />
        </div>
        <div className="w-20 space-y-1">
          <Label htmlFor={`${id}-step`} className="text-xs">
            Step
          </Label>
          <Input
            id={`${id}-step`}
            type="text"
            inputMode="numeric"
            autoComplete="off"
            value={step}
            onChange={(e) => setStep(e.target.value)}
          />
        </div>
      </div>
      <p className="text-xs text-muted-foreground" data-renumber-preview>
        {problem ?? renumberPreview(count, Number(start.trim()), Number(step.trim()))}
      </p>
      <div className="flex gap-2">
        {onCancel && (
          <Button type="button" variant="ghost" size="sm" className="flex-1" onClick={onCancel}>
            Cancel
          </Button>
        )}
        <Button type="submit" size="sm" className="flex-1" disabled={problem != null || busy}>
          Renumber
        </Button>
      </div>
    </form>
  )
}

/**
 * *Renumber…* on the cue sheet's selection bar: the selected cues numbered in stack order from a
 * whole number, by a whole step (`POST cue-stacks/{id}/renumber`). Nothing moves; a number that then
 * reads out of order is the banner's *Fix Order* to settle.
 */
export function RenumberCuesButton({
  projectId,
  stackId,
  rows,
  disabledReason,
}: {
  projectId: number
  stackId: number
  rows: readonly RenumberRow[]
  disabledReason?: string | null
}) {
  const [open, setOpen] = useState(false)
  const { renumber, isLoading } = useRenumberCues(projectId, stackId)
  const count = rows.length

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <Button
          variant="outline"
          size="sm"
          disabled={disabledReason != null || count === 0}
          title={disabledReason ?? `Number the ${count === 1 ? 'selected cue' : `${count} selected cues`} in order`}
        >
          <ListOrdered className="size-3.5" />
          <span className={WORD_CLASS}>Renumber…</span>
        </Button>
      </PopoverTrigger>
      <PopoverContent
        className="w-72"
        align="end"
        onOpenAutoFocus={(e) => {
          const first = (e.currentTarget as HTMLElement | null)?.querySelector('input')
          if (first == null) return
          e.preventDefault()
          first.focus()
          first.select()
        }}
      >
        <RenumberForm
          count={count}
          initialStart={renumberStartOf(rows[0]?.cueNumber)}
          busy={isLoading}
          onSubmit={(start, step) => {
            void renumber(
              rows.map((r) => r.entryId),
              start,
              step,
            ).then((ok) => ok && setOpen(false))
          }}
        />
      </PopoverContent>
    </Popover>
  )
}
