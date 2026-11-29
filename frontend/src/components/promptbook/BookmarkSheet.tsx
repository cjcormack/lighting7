import { useState } from 'react'
import { ListPlus, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Sheet, SheetBody, SheetClose, SheetContent, SheetFooter, SheetHeader, SheetTitle } from '@/components/ui/sheet'
import { cn } from '@/lib/utils'
import type { BookmarkDto, BookmarkKind } from '../../api/promptBooksApi'
import { BOOKMARK_KINDS, BOOKMARK_KIND_LABEL } from '../../lib/promptBook/bookmarks'
import { BOOKMARK_KIND_CLASS } from './BookmarkFlag'

/** What the sheet is open on: a bookmark to add at a place, or one to change. */
export type BookmarkSheetTarget =
  | { mode: 'create'; page: number; y: number; title: string; kind: BookmarkKind }
  | { mode: 'edit'; bookmark: BookmarkDto }

export interface BookmarkFields {
  kind: BookmarkKind
  title: string
  label: string | null
}

/**
 * A bookmark's sheet (prompt-book navigation plan D3): its title, kind and label, and in edit
 * Delete and *Add as stack marker* (D4), which copies the saved title, so waits on a save. Its place
 * is the flag's, moved by dragging it. Keyed by the caller per target, so a new target starts from
 * its own fields.
 */
export function BookmarkSheet({
  target,
  pageLabel,
  onSave,
  onDelete,
  onAddMarker,
  onClose,
}: {
  target: BookmarkSheetTarget | null
  /** Where it is, as the script numbers its pages: *p.12*. */
  pageLabel: string
  onSave: (fields: BookmarkFields) => void
  onDelete: () => void
  /** *Add as stack marker* (D4), on a bookmark that exists; absent where the show cannot be edited now. */
  onAddMarker?: () => void
  onClose: () => void
}) {
  const initial =
    target == null
      ? { kind: 'OTHER' as BookmarkKind, title: '', label: '' }
      : target.mode === 'create'
        ? { kind: target.kind, title: target.title, label: '' }
        : { kind: target.bookmark.kind, title: target.bookmark.title, label: target.bookmark.label ?? '' }
  const [kind, setKind] = useState<BookmarkKind>(initial.kind)
  const [title, setTitle] = useState(initial.title)
  const [label, setLabel] = useState(initial.label)
  const dirty = kind !== initial.kind || title !== initial.title || label !== initial.label
  const canSave = title.trim() !== '' && (target?.mode === 'create' || dirty)

  const save = () => {
    if (!canSave) return
    onSave({ kind, title: title.trim(), label: label.trim() === '' ? null : label.trim() })
  }

  return (
    <Sheet open={target != null} onOpenChange={(open) => !open && onClose()} unsavedChanges={dirty}>
      <SheetContent className="flex flex-col sm:max-w-md">
        <SheetHeader>
          <SheetTitle>{target?.mode === 'edit' ? 'Bookmark' : 'New bookmark'}</SheetTitle>
        </SheetHeader>
        <SheetBody>
          <form
            id="bookmark-sheet-form"
            className="space-y-4"
            onSubmit={(e) => {
              e.preventDefault()
              save()
            }}
          >
            <div>
              <span className="mb-1.5 block text-[10.5px] font-medium tracking-wide text-muted-foreground uppercase">Kind</span>
              <div className="flex gap-2" role="radiogroup" aria-label="Kind">
                {BOOKMARK_KINDS.map((k) => (
                  <button
                    key={k}
                    type="button"
                    role="radio"
                    aria-checked={kind === k}
                    onClick={() => setKind(k)}
                    className={cn(
                      'flex-1 rounded-md border px-2 py-1.5 text-xs font-semibold',
                      kind === k ? BOOKMARK_KIND_CLASS[k] : 'text-muted-foreground hover:bg-muted/40',
                    )}
                  >
                    {BOOKMARK_KIND_LABEL[k]}
                  </button>
                ))}
              </div>
            </div>
            <label className="block">
              <span className="mb-1.5 block text-[10.5px] font-medium tracking-wide text-muted-foreground uppercase">Title</span>
              <Input value={title} onChange={(e) => setTitle(e.target.value)} placeholder="e.g. The Kitchen" maxLength={200} autoFocus />
            </label>
            <label className="block">
              <span className="mb-1.5 block text-[10.5px] font-medium tracking-wide text-muted-foreground uppercase">Label</span>
              <Input value={label} onChange={(e) => setLabel(e.target.value)} placeholder="e.g. I.2 or #7 (optional)" maxLength={32} />
            </label>
            <p className="text-xs text-muted-foreground">
              At {pageLabel}. Drag its flag in the margin to move it.
            </p>
            {target?.mode === 'edit' && onAddMarker && (
              <div className="space-y-1.5 border-t pt-4">
                <Button type="button" variant="outline" data-add-stack-marker onClick={onAddMarker} disabled={dirty}>
                  <ListPlus className="size-3.5" />
                  Add as stack marker
                </Button>
                <p className="text-xs text-muted-foreground">
                  {dirty
                    ? 'Save your changes first: the marker copies the saved title.'
                    : 'Copies the title into the cue stack as a marker, before the first cue anchored after it. Renaming either later leaves the other as it is.'}
                </p>
              </div>
            )}
          </form>
        </SheetBody>
        {target?.mode === 'edit' ? (
          <SheetFooter className="flex-row justify-between">
            <Button variant="destructive" onClick={onDelete}>
              <Trash2 className="size-3.5" />
              Delete
            </Button>
            <div className="flex gap-2">
              <SheetClose asChild>
                <Button variant="outline">Cancel</Button>
              </SheetClose>
              <Button type="submit" form="bookmark-sheet-form" disabled={!canSave}>
                Save
              </Button>
            </div>
          </SheetFooter>
        ) : (
          <SheetFooter className="flex-row justify-end gap-2">
            <SheetClose asChild>
              <Button variant="outline">Cancel</Button>
            </SheetClose>
            <Button type="submit" form="bookmark-sheet-form" disabled={!canSave}>
              Add bookmark
            </Button>
          </SheetFooter>
        )}
      </SheetContent>
    </Sheet>
  )
}
