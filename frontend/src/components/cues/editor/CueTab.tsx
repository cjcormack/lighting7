import { useCallback, useRef, useState } from 'react'
import { Plus } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Textarea } from '@/components/ui/textarea'
import { Sheet, SheetContent, SheetHeader, SheetTitle } from '@/components/ui/sheet'
import { useFieldAutosave } from '@/hooks/useFieldAutosave'
import { useFieldDraft } from '@/hooks/useFieldDraft'
import { cueField, useSentValue } from '@/hooks/useSentValue'
import { CueTriggerEditor } from '@/components/cues/CueTriggerEditor'
import { TriggerSummary } from '@/components/cues/TriggerSummary'
import { AddToBuskPageMenu } from '@/components/busking/AddToBuskPageMenu'
import { EditorLabel } from '@/components/editor/EditorLabel'
import { CueSpeedMasters } from './CueSpeedMasters'
import { CueMoveInDarkSection } from './CueMoveInDarkSection'
import { usePatchProjectCueMutation } from '@/store/cues'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import type { Sent } from '@/lib/saveQueue'
import { savedCue, saveCueWrite } from './queuedCueSave'
import type { Cue, CueTrigger, CueTriggerDetail } from '@/api/cuesApi'

/**
 * The editor's **Cue** tab: the cue's notes, its Move in dark, the speed masters it sets on GO, its
 * script hooks and the busk-page append — what the header's name, number, fade, curve and follow leave
 * (show-cue-editing plan D15). Every field writes the cue as it is left; locked, the tab is a
 * read-out (§4.6). Paused, its controls are closed and what was typed in them before still saves.
 */
export function CueTab({
  cue,
  projectId,
  locked,
  pausedReason,
  idBase,
  sectionRequest,
}: {
  cue: Cue
  projectId: number
  locked: boolean
  /** Why no new edit is taken just now, or null (`docs/ui-saving.md`). */
  pausedReason: string | null
  idBase: string
  /** A section asked for by a host — the cue sheet's *Dark* cell asks for Move in dark. */
  sectionRequest?: { section?: 'moveInDark'; seq: number } | null
}) {
  const [patchCue] = usePatchProjectCueMutation()
  const paused = pausedReason != null
  const readOnly = locked || paused
  const save = useCallback(
    <A,>(what: string, sent: (changeId: string, gesture?: string) => Sent<A>, field?: string) => saveCueWrite(savedCue(projectId, cue), what, sent, field),
    [cue, projectId],
  )
  const notesId = `${idBase}-notes`
  const notesRef = useRef<HTMLTextAreaElement>(null)
  const sentNotes = useSentValue(cueField(projectId, cue.id, 'notes'), cue.notes ?? null, cue.writesHeld)
  // Follows a change made elsewhere, except over what is being typed; a note refused is kept.
  const [notes, setNotes] = useFieldDraft(sentNotes.value ?? '', notesRef, readNotes, (gone) => sentNotes.refused(readNotes(gone)))

  /** Typed in since the last commit: a note refused stays in the field, and leaving it is no reason to send it again. */
  const notesTyped = useRef(false)
  const commitNotes = useCallback(() => {
    const next = readNotes(notes)
    const typed = notesTyped.current
    notesTyped.current = false
    if (!typed || next === sentNotes.last()) return
    const saving = save('notes', (changeId, gesture) => patchCue({ projectId, cueId: cue.id, changeId, gesture, notes: next }), 'notes')
    sentNotes.sent(next, saving, (saved) => (saved == null ? undefined : (saved.notes ?? null)))
    saving.catch(ignoreReportedError)
  }, [notes, sentNotes, cue.id, patchCue, projectId, save])
  // A beat after typing stops as well as on blur, so a note survives switching tabs or collapsing
  // the card — neither of which fires a blur.
  useFieldAutosave(notes, commitNotes)

  const [editingHook, setEditingHook] = useState<{ kind: 'add' } | { kind: 'edit'; index: number } | null>(null)
  const { value: triggers, last: lastTriggers, sent: sentTriggers } = useSentValue(cueField(projectId, cue.id, 'triggers'), cue.triggers, cue.writesHeld)
  const writeTriggers = (change: (now: readonly CueTriggerDetail[]) => CueTriggerDetail[]) => {
    const next = change(lastTriggers())
    const saving = save('script hooks', (changeId) => patchCue({ projectId, cueId: cue.id, changeId, triggers: next.map(stripScriptName) }))
    sentTriggers(next, saving, (saved) => saved?.triggers)
    saving.catch(ignoreReportedError)
  }

  const handleHookConfirm = (t: CueTriggerDetail) => {
    if (editingHook?.kind === 'add') {
      writeTriggers((now) => [...now, t])
    } else if (editingHook?.kind === 'edit') {
      const { index } = editingHook
      // Past the end, the hook was taken back while it was open.
      writeTriggers((now) => (index < now.length ? now.map((hook, i) => (i === index ? t : hook)) : [...now, t]))
    }
    setEditingHook(null)
  }

  const removeHook = (index: number) => writeTriggers((now) => now.filter((_, i) => i !== index))
  const handleHookRemove = () => {
    if (editingHook?.kind !== 'edit') return
    removeHook(editingHook.index)
    setEditingHook(null)
  }

  return (
    <div className="space-y-4" data-cue-tab={cue.id}>
      <div className="space-y-1.5">
        <EditorLabel>
          <label htmlFor={notesId}>Notes</label>
        </EditorLabel>
        {locked ? (
          <p className="whitespace-pre-wrap text-sm italic text-muted-foreground">{cue.notes || 'None.'}</p>
        ) : (
          <Textarea
            ref={notesRef}
            id={notesId}
            value={notes}
            readOnly={paused}
            onChange={(e) => {
              notesTyped.current = true
              setNotes(e.target.value)
            }}
            onBlur={commitNotes}
            placeholder="Performance note…"
            className="min-h-[60px] resize-y read-only:opacity-50"
          />
        )}
      </div>

      {cue.cueType !== 'MARKER' && (
        <CueMoveInDarkSection
          cue={cue}
          projectId={projectId}
          locked={locked}
          paused={paused}
          idBase={idBase}
          scrollRequest={sectionRequest?.section === 'moveInDark' ? sectionRequest : null}
        />
      )}

      <CueSpeedMasters
        projectId={projectId}
        cue={cue}
        locked={locked}
        paused={paused}
        idBase={idBase}
      />

      <div className="space-y-1.5">
        <div className="flex items-center justify-between gap-2">
          <EditorLabel>Script hooks</EditorLabel>
          {!locked && (
            <Button variant="outline" size="sm" className="h-7 gap-1 text-xs" disabled={paused} onClick={() => setEditingHook({ kind: 'add' })}>
              <Plus className="size-3" />
              Hook
            </Button>
          )}
        </div>
        {triggers.length === 0 ? (
          <p className="text-[11px] text-muted-foreground">None. Hooks run FX Application scripts at cue lifecycle events.</p>
        ) : (
          triggers.map((trigger, index) => (
            <TriggerSummary
              key={`trigger-${index}`}
              trigger={trigger}
              onClick={readOnly ? undefined : () => setEditingHook({ kind: 'edit', index })}
              onRemove={readOnly ? undefined : () => removeHook(index)}
            />
          ))
        )}
      </div>

      {/* Hidden on a MARKER, which `goToCue` refuses server-side: a pad that could only ever fail.
          A busk pad fires its cue with no arming confirm, which is what the hint says. */}
      {cue.cueType !== 'MARKER' && !locked && (
        <div className="flex items-center justify-between gap-3">
          <div className="space-y-0.5">
            <EditorLabel>Busk pages</EditorLabel>
            <p className="text-xs text-muted-foreground">Give this cue a pad in a bank. Pressing it fires the cue immediately.</p>
          </div>
          <AddToBuskPageMenu projectId={projectId} record={{ kind: 'CUE', id: cue.id, name: cue.name }} />
        </div>
      )}

      <Sheet
        open={editingHook != null}
        onOpenChange={(open) => {
          if (!open) setEditingHook(null)
        }}
      >
        <SheetContent side="right" className="flex flex-col p-0 sm:max-w-lg" aria-describedby={undefined}>
          <SheetHeader className="sr-only">
            <SheetTitle>Script hook</SheetTitle>
          </SheetHeader>
          {editingHook && (
            <CueTriggerEditor
              projectId={projectId}
              mode="sheet"
              trigger={editingHook.kind === 'edit' ? triggers[editingHook.index] : null}
              refusedReason={pausedReason}
              onConfirm={handleHookConfirm}
              onCancel={() => setEditingHook(null)}
              onRemove={editingHook.kind === 'edit' ? handleHookRemove : undefined}
            />
          )}
        </SheetContent>
      </Sheet>
    </div>
  )
}

function readNotes(text: string): string | null {
  return text.trim() || null
}

function stripScriptName(t: CueTriggerDetail): CueTrigger {
  const { scriptName: _scriptName, ...rest } = t
  return rest
}
