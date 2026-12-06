import { useEffect, useMemo, useState } from 'react'
import {
  Sheet,
  SheetBody,
  SheetClose,
  SheetContent,
  SheetFooter,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Alert, AlertDescription } from '@/components/ui/alert'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Loader2 } from 'lucide-react'
import { FAMILY_LABELS, type AttributeFamily } from '@/lib/attributeFamily'
import { usePaletteListQuery, useUpdatePaletteFromProgrammerMutation } from '@/store/palettes'
import { trackHistoryWrites } from '@/store/restApi'
import { entryUndoAction } from '@/components/history/historyActions'
import { formatError } from '@/lib/formatError'
import type { PaletteSummary, PaletteTarget } from '@/api/palettesApi'
import { referenceSentence } from './referenceSentence'
import { announceWrite, plural } from './writeToasts'

/**
 * Record the selection into a palette that exists — Record ▾'s *An existing palette*, and how a
 * position is fixed: nudge the heads, then record over it.
 *
 * The desk merges (`POST …/palettes/{id}/from-programmer`): a generic palette stays one value where
 * the heads agree, otherwise each head gets its own row, and rows the selection does not speak for are
 * kept. Only value palettes are offered — an FX palette is retuned in the FX editor.
 */
export function UpdatePaletteFromSelectionSheet({
  open,
  onOpenChange,
  projectId,
  families,
  targets,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  projectId: number
  /** The families the selection is asking about, or null when the gesture named none. */
  families: readonly AttributeFamily[] | null
  /** The heads to record from — the press's own targets, as *A new palette* takes them. */
  targets: readonly PaletteTarget[]
}) {
  const { data: palettes } = usePaletteListQuery({ projectId }, { skip: !open })
  const [update, { isLoading, error, reset }] = useUpdatePaletteFromProgrammerMutation()

  const [filter, setFilter] = useState('')
  const [paletteId, setPaletteId] = useState<number | null>(null)
  const [asReference, setAsReference] = useState(true)

  useEffect(() => {
    if (!open) return
    setFilter('')
    setPaletteId(null)
    setAsReference(true)
    reset()
  }, [open, reset])

  const offered = useMemo(() => offeredPalettes(palettes ?? [], families, filter), [palettes, families, filter])
  const chosen = offered.find((p) => p.id === paletteId) ?? null

  const canSubmit = chosen != null && targets.length > 0 && !isLoading

  const submit = async () => {
    if (chosen == null) return
    const writes = trackHistoryWrites(['updatePaletteFromProgrammer'])
    try {
      const result = await update({ projectId, paletteId: chosen.id, targets: [...targets], asReference }).unwrap()
      const referenced = result.referenced ?? 0
      announceWrite(
        {
          title: result.changed
            ? `Updated “${result.palette.name}” from ${plural(result.heads, 'head')}`
            : `“${result.palette.name}” already holds what ${result.heads === 1 ? 'that head holds' : 'those heads hold'}`,
          description:
            referenced > 0
              ? `${plural(referenced, 'value')} ${referenced === 1 ? 'is a reference' : 'are references'} to it now`
              : undefined,
          warn: result.skipped.length > 0,
        },
        entryUndoAction(projectId, writes.stop()),
      )
      onOpenChange(false)
    } catch {
      // Rendered inline below; `updatePaletteFromProgrammer` is in SILENT_ENDPOINTS.
    } finally {
      writes.stop()
    }
  }

  return (
    <Sheet open={open} onOpenChange={onOpenChange}>
      <SheetContent className="flex flex-col sm:max-w-md">
        <SheetHeader>
          <SheetTitle>Update a palette from selection</SheetTitle>
        </SheetHeader>
        <SheetBody>
          {error != null && (
            <Alert variant="destructive">
              <AlertDescription>{formatError(error)}</AlertDescription>
            </Alert>
          )}

          <p className="text-[11px] text-muted-foreground">
            Records what {plural(targets.length, 'selected fixture')} {targets.length === 1 ? 'is' : 'are'} holding
            into the palette. Its other heads keep their values, and every cue, Look and value using it moves with it.
          </p>

          <div className="space-y-1.5">
            <Label htmlFor="update-palette-filter">Palette</Label>
            <Input
              id="update-palette-filter"
              value={filter}
              onChange={(e) => setFilter(e.target.value)}
              placeholder="Find a palette"
              autoFocus
            />
            <div role="listbox" aria-label="Palettes" className="max-h-72 space-y-1 overflow-y-auto overscroll-contain">
              {offered.map((palette) => (
                <button
                  key={palette.id}
                  type="button"
                  role="option"
                  aria-selected={palette.id === paletteId}
                  onClick={() => setPaletteId(palette.id)}
                  className={`flex w-full items-baseline justify-between gap-2 rounded-md border px-2.5 py-1.5 text-left text-sm transition-colors hover:bg-accent ${
                    palette.id === paletteId ? 'border-primary bg-primary/10' : ''
                  }`}
                >
                  <span className="truncate font-medium">{palette.name}</span>
                  <span className="shrink-0 text-[10.5px] text-muted-foreground">{paletteShape(palette)}</span>
                </button>
              ))}
              {palettes != null && offered.length === 0 && (
                <p className="text-[11px] text-muted-foreground">
                  {filter.trim() !== '' ? 'No palette matches.' : 'No value palette fits the selection.'}
                </p>
              )}
            </div>
          </div>

          <label className="flex items-start gap-2.5 rounded-lg border border-teal-400/45 bg-teal-400/[0.06] p-3">
            <input
              type="checkbox"
              checked={asReference}
              onChange={(e) => setAsReference(e.target.checked)}
              className="mt-0.5 size-4 shrink-0 accent-teal-400"
            />
            <span className="space-y-1">
              <span className="block text-sm font-medium">Use it on these heads</span>
              <span className="block text-[11px] leading-snug text-muted-foreground">
                {referenceSentence(targets, chosen?.family ?? null, chosen?.name ?? '')}
              </span>
            </span>
          </label>

          {targets.length === 0 && (
            <p className="text-[11px] text-destructive">Nothing selected — there is nothing to record.</p>
          )}
        </SheetBody>
        <SheetFooter className="flex-row justify-end gap-2">
          <SheetClose asChild>
            <Button variant="outline">Cancel</Button>
          </SheetClose>
          <Button onClick={submit} disabled={!canSubmit}>
            {isLoading && <Loader2 className="size-4 animate-spin" />}
            Update palette
          </Button>
        </SheetFooter>
      </SheetContent>
    </Sheet>
  )
}

/** The value palettes in the selection's families (every family when it named none), by name. */
export function offeredPalettes(
  palettes: readonly PaletteSummary[],
  families: readonly AttributeFamily[] | null,
  filter: string,
): PaletteSummary[] {
  const needle = filter.trim().toLowerCase()
  return palettes
    .filter((p) => p.kind === 'value' && p.family != null)
    .filter((p) => families == null || families.length === 0 || families.includes(p.family as AttributeFamily))
    .filter((p) => needle === '' || p.name.toLowerCase().includes(needle))
    .sort((a, b) => a.name.localeCompare(b.name))
}

function paletteShape(palette: PaletteSummary): string {
  const family = palette.family != null ? FAMILY_LABELS[palette.family].singular : ''
  return palette.isGeneric ? family : `${family} · per fixture`
}
