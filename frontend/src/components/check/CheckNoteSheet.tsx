import { useState, type CSSProperties } from 'react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Sheet, SheetBody, SheetContent, SheetFooter, SheetHeader, SheetTitle } from '@/components/ui/sheet'
import { useKeyboardInset } from '@/components/editor/EditorSurface'
import { NOTE_KINDS, NOTE_KIND_LABEL } from '@/lib/fixtureNotes'
import { cn } from '@/lib/utils'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { useCreateFixtureNoteMutation, type FixtureNoteKind } from '@/store/fixtureNotes'

/** The fixture a note is written against: its patch's uuid, and its name to keep with the note. */
export interface NoteTarget {
  patchUuid: string
  name: string
}

/**
 * *Note…* in Check (phone-views plan D22): a sheet from the foot of the screen with the five reasons, a
 * line of text kept above the keyboard, *Save* and *Save and next*. A reason is required; the text is
 * not. Open while [target] is set; it closes once the desk has the note, and *Save and next* then calls
 * [onSavedAndNext]. [canNext] is false once the check has left [target], when there is no next to go to.
 */
export function CheckNoteSheet({
  target,
  onClose,
  connected,
  canNext,
  onSavedAndNext,
}: {
  target: NoteTarget | null
  onClose: () => void
  connected: boolean
  canNext: boolean
  onSavedAndNext: () => void
}) {
  return (
    <Sheet open={target != null} onOpenChange={(open) => !open && onClose()}>
      {target != null && (
        <NoteForm
          key={target.patchUuid}
          target={target}
          connected={connected}
          canNext={canNext}
          onSaved={(next) => {
            onClose()
            if (next) onSavedAndNext()
          }}
        />
      )}
    </Sheet>
  )
}

function NoteForm({
  target,
  connected,
  canNext,
  onSaved,
}: {
  target: NoteTarget
  connected: boolean
  canNext: boolean
  onSaved: (next: boolean) => void
}) {
  const [kind, setKind] = useState<FixtureNoteKind | null>(null)
  const [text, setText] = useState('')
  const [create, { isLoading }] = useCreateFixtureNoteMutation()
  const keyboardInset = useKeyboardInset(true)
  const canSave = kind != null && connected && !isLoading

  const save = (next: boolean) => {
    if (kind == null) return
    const trimmed = text.trim()
    create({ patchUuid: target.patchUuid, fixtureLabel: target.name, kind, ...(trimmed ? { text: trimmed } : {}) })
      .unwrap()
      .then(() => onSaved(next), ignoreReportedError)
  }

  const style: CSSProperties = {
    bottom: keyboardInset,
    maxHeight: `calc(88svh - ${keyboardInset}px)`,
    paddingBottom: keyboardInset > 0 ? 0 : 'env(safe-area-inset-bottom)',
  }

  return (
    <SheetContent side="bottom" className="flex flex-col gap-0 p-0" style={style} aria-describedby={undefined} data-note-sheet="">
      <SheetHeader className="flex-none border-b py-3 pl-4 pr-10">
        <SheetTitle className="text-base">Note on {target.name}</SheetTitle>
      </SheetHeader>
      <SheetBody className="pt-4">
        <div className="flex flex-wrap gap-1.5" role="group" aria-label="Reason">
          {NOTE_KINDS.map((k) => (
            <button
              key={k}
              type="button"
              aria-pressed={kind === k}
              onClick={() => setKind(k)}
              className={cn(
                'h-9 rounded-full border px-3.5 text-sm',
                kind === k ? 'border-primary bg-primary text-primary-foreground' : 'bg-background',
              )}
            >
              {NOTE_KIND_LABEL[k]}
            </button>
          ))}
        </div>
        <Input
          value={text}
          onChange={(event) => setText(event.target.value)}
          placeholder="What’s wrong (optional)"
          aria-label="Note"
          maxLength={500}
          onKeyDown={(event) => {
            if (event.key === 'Enter' && canSave) save(false)
          }}
        />
      </SheetBody>
      <SheetFooter className="flex-row gap-2">
        <Button variant="outline" className="flex-1" disabled={!canSave} onClick={() => save(false)}>
          Save
        </Button>
        <Button className="flex-1" disabled={!canSave || !canNext} onClick={() => save(true)}>
          Save and next
        </Button>
      </SheetFooter>
    </SheetContent>
  )
}
