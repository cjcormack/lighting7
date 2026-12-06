import { Check, StickyNote } from 'lucide-react'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { noteLine, openNotesByPatch } from '@/lib/fixtureNotes'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { useFixtureNotes, useUpdateFixtureNoteMutation } from '@/store/fixtureNotes'

/**
 * The fixture sheet's notes badge (phone-views plan D24): the count of the fixture's open notes, which
 * opens them in a popover, each with a tick that marks it done. Nothing while it has none.
 */
export function FixtureNotesBadge({
  patchUuid,
  name,
  connected,
}: {
  patchUuid: string
  name: string
  connected: boolean
}) {
  const notes = openNotesByPatch(useFixtureNotes()).get(patchUuid) ?? []
  const [update, { isLoading }] = useUpdateFixtureNoteMutation()
  if (notes.length === 0) return null
  return (
    <Popover>
      <PopoverTrigger asChild>
        <button
          type="button"
          className="mt-0.5 flex shrink-0 items-center gap-1 rounded-full bg-amber-500/15 px-1.5 py-0.5 text-xs font-semibold text-amber-800 hover:bg-amber-500/25 dark:text-amber-300"
          aria-label={`${notes.length} open note${notes.length === 1 ? '' : 's'}`}
          data-sheet-notes={notes.length}
        >
          <StickyNote className="size-3" aria-hidden />
          {notes.length}
        </button>
      </PopoverTrigger>
      <PopoverContent align="start" className="w-72 p-2" data-sheet-notes-popover="">
        <p className="px-1 pb-1 text-xs font-semibold text-muted-foreground">Open notes on {name}</p>
        {notes.map((note) => (
          <div key={note.id} className="flex items-center gap-2 py-1" data-sheet-note={note.id}>
            <button
              type="button"
              aria-label={`Done: ${noteLine(note)}`}
              title="Mark done"
              disabled={!connected || isLoading}
              onClick={() => void update({ id: note.id, resolved: true }).unwrap().catch(ignoreReportedError)}
              className="flex size-6 shrink-0 items-center justify-center rounded-full border-2 border-muted-foreground/50 text-transparent hover:text-green-600 disabled:opacity-50"
            >
              <Check className="size-3.5" />
            </button>
            <span className="min-w-0 flex-1 text-sm">{noteLine(note)}</span>
            <span className="shrink-0 text-xs text-muted-foreground">{note.createdBy}</span>
          </div>
        ))}
      </PopoverContent>
    </Popover>
  )
}
