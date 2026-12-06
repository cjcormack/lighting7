import { useState, type ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { Check, Loader2, MoreHorizontal, RotateCcw } from 'lucide-react'
import { PhoneShell } from '@/components/phone/PhoneShell'
import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import { checkJump, isOpenNote, noteLine, notesSections, type NotesFixture } from '@/lib/fixtureNotes'
import { phoneCheckPath } from '@/lib/phoneViews'
import { cn } from '@/lib/utils'
import { useCheck, useGoToCheckMutation, useStartCheckMutation } from '@/store/check'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import {
  useDeleteFixtureNoteMutation,
  useFixtureNoteListQuery,
  useUpdateFixtureNoteMutation,
  type FixtureNote,
} from '@/store/fixtureNotes'
import { usePatchListQuery } from '@/store/patches'
import { useCurrentProjectQuery } from '@/store/projects'
import { useRiggingListQuery } from '@/store/riggings'
import { useIsDeskConnected } from '@/store/status'

type Showing = 'open' | 'done'

/**
 * `/projects/:id/phone/notes`, the desk's notes against fixtures (phone-views plan §4, D22 to D24).
 * Notes are the desk's, not the project's, so the view does not need the project on the rig: it groups
 * them by bar through whatever rig is live, with *Not in this rig* last, and with nothing on the rig
 * lists every note under the name it was written against. A tick marks one done and a tap on a done one
 * reopens it; a fixture's name starts Check there.
 */
export function PhoneNotes() {
  const { data: notes, isError } = useFixtureNoteListQuery()
  const { data: current, isLoading: currentLoading } = useCurrentProjectQuery()
  const currentId = current?.id
  const { data: patches } = usePatchListQuery(currentId ?? 0, { skip: currentId == null })
  const { data: riggings } = useRiggingListQuery(currentId ?? 0, { skip: currentId == null })
  const connected = useIsDeskConnected()
  const [showing, setShowing] = useState<Showing>('open')

  const rig = currentId == null ? null : patches != null && riggings != null ? { patches, riggings } : undefined
  const open = (notes ?? []).filter(isOpenNote)
  const done = (notes ?? []).filter((note) => !isOpenNote(note))
  const shown = showing === 'open' ? open : done
  const loading = notes == null || currentLoading || rig === undefined
  const infrastructure = new Set((patches ?? []).filter((p) => p.infrastructure).map((p) => p.key))

  return (
    <PhoneShell title="Notes">
      <div className="flex flex-col gap-3 p-3" data-phone-notes="">
        <div className="flex gap-1.5" role="group" aria-label="Show">
          <Chip on={showing === 'open'} onClick={() => setShowing('open')}>
            Open · {open.length}
          </Chip>
          <Chip on={showing === 'done'} onClick={() => setShowing('done')}>
            Done · {done.length}
          </Chip>
        </div>
        {isError ? (
          <p className="py-8 text-center text-sm text-destructive">Couldn&rsquo;t load the notes</p>
        ) : loading ? (
          <div className="flex justify-center py-8">
            <Loader2 className="size-6 animate-spin text-muted-foreground" />
          </div>
        ) : shown.length === 0 ? (
          <p className="py-8 text-center text-sm text-muted-foreground" data-notes-empty="">
            {showing === 'open' ? 'No open notes. Write one from Check.' : 'No notes are done yet.'}
          </p>
        ) : (
          notesSections(shown, rig ?? null).map((section) => (
            <section key={section.id} className="flex flex-col" data-notes-section={section.title ?? ''}>
              {section.title != null && (
                <h3 className="pb-1 text-xs font-semibold text-muted-foreground">{section.title}</h3>
              )}
              {section.fixtures.map((fixture) => (
                <NotesFixtureRow
                  key={fixture.patchUuid}
                  fixture={fixture}
                  infrastructure={fixture.key != null && infrastructure.has(fixture.key)}
                  currentId={currentId}
                  connected={connected}
                />
              ))}
            </section>
          ))
        )}
      </div>
    </PhoneShell>
  )
}

/** A fixture and its notes. Its name starts Check there when Check can go to it ([checkJump]). */
function NotesFixtureRow({
  fixture,
  infrastructure,
  currentId,
  connected,
}: {
  fixture: NotesFixture
  infrastructure: boolean
  currentId: number | undefined
  connected: boolean
}) {
  const navigate = useNavigate()
  const check = useCheck()
  const [start, { isLoading: starting }] = useStartCheckMutation()
  const [goTo, { isLoading: jumping }] = useGoToCheckMutation()
  const key = fixture.key
  const jump = key != null && currentId != null ? checkJump(check, key, infrastructure) : null

  const checkHere = () => {
    if (key == null || currentId == null || jump == null) return
    const sent =
      jump.kind === 'goTo'
        ? goTo({ projectId: currentId, key })
        : start({ projectId: currentId, at: key, ...(jump.order != null ? { order: jump.order } : {}) })
    sent.unwrap().then(() => navigate(phoneCheckPath(currentId)), ignoreReportedError)
  }

  return (
    <div className="flex flex-col border-b py-1.5" data-notes-fixture={fixture.patchUuid}>
      {jump != null ? (
        <button
          type="button"
          className="self-start rounded px-1 text-left text-sm font-semibold hover:bg-accent disabled:opacity-50"
          disabled={!connected || starting || jumping}
          onClick={checkHere}
          title="Check this fixture"
        >
          {fixture.name}
        </button>
      ) : (
        <span className="px-1 text-sm font-semibold">{fixture.name}</span>
      )}
      {fixture.notes.map((note) => (
        <NoteRow key={note.id} note={note} connected={connected} />
      ))}
    </div>
  )
}

/** One note: a tick to mark it done, or, done, a tap to reopen it; a menu to delete it. */
function NoteRow({ note, connected }: { note: FixtureNote; connected: boolean }) {
  const [update, { isLoading: updating }] = useUpdateFixtureNoteMutation()
  const [remove, { isLoading: removing }] = useDeleteFixtureNoteMutation()
  const open = isOpenNote(note)
  const disabled = !connected || updating || removing
  const resolve = (resolved: boolean) => void update({ id: note.id, resolved }).unwrap().catch(ignoreReportedError)
  const by = open ? note.createdBy : (note.resolvedBy ?? note.createdBy)
  const at = open ? note.createdAt : (note.resolvedAt ?? note.createdAt)

  const body = (
    <span className="flex min-w-0 flex-1 flex-col">
      <span className={cn('text-sm', !open && 'text-muted-foreground line-through')}>{noteLine(note)}</span>
      <span className="text-xs text-muted-foreground">
        {open ? '' : 'Done · '}
        {by} · {shortDate(at)}
      </span>
    </span>
  )

  return (
    <div className="flex min-h-11 items-center gap-2 pl-1" data-note={note.id} data-note-open={open ? '' : undefined}>
      {open ? (
        <>
          <button
            type="button"
            aria-label="Done"
            title="Mark done"
            disabled={disabled}
            onClick={() => resolve(true)}
            className="flex size-7 shrink-0 items-center justify-center rounded-full border-2 border-muted-foreground/50 text-transparent hover:text-green-600 disabled:opacity-50"
          >
            <Check className="size-4" />
          </button>
          {body}
        </>
      ) : (
        <button
          type="button"
          aria-label={`Reopen ${noteLine(note)}`}
          disabled={disabled}
          onClick={() => resolve(false)}
          className="flex min-w-0 flex-1 items-center gap-2 text-left disabled:opacity-50"
        >
          <span className="flex size-7 shrink-0 items-center justify-center rounded-full bg-green-600 text-white">
            <Check className="size-4" />
          </span>
          {body}
          <RotateCcw className="size-3.5 shrink-0 text-muted-foreground" aria-hidden />
        </button>
      )}
      <DropdownMenu>
        <DropdownMenuTrigger asChild>
          <Button variant="ghost" size="icon-sm" aria-label="Note actions" disabled={disabled}>
            <MoreHorizontal className="size-4" />
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end">
          <DropdownMenuItem
            variant="destructive"
            onSelect={() => void remove(note.id).unwrap().catch(ignoreReportedError)}
          >
            Delete note
          </DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>
    </div>
  )
}

function shortDate(iso: string): string {
  const date = new Date(iso)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleDateString(undefined, { day: 'numeric', month: 'short' })
}

function Chip({ on, onClick, children }: { on: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button
      type="button"
      aria-pressed={on}
      onClick={onClick}
      className={cn('h-8 rounded-full border px-3 text-sm', on ? 'border-primary bg-primary text-primary-foreground' : 'bg-background')}
    >
      {children}
    </button>
  )
}
