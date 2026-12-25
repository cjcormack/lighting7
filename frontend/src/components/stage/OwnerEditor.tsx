import { useCallback } from 'react'
import { toast } from 'sonner'
import { Sheet, SheetContent, SheetHeader, SheetTitle } from '@/components/ui/sheet'
import { CueEditor } from '@/components/cues/editor/CueEditor'
import { CueStackForm } from '@/components/cues/CueStackForm'
import { LookDetailSheet } from '@/components/looks/LookDetailSheet'
import { duplicateName } from '@/lib/duplicateName'
import { formatError } from '@/lib/formatError'
import type { MovesWithEntry } from '@/lib/scenery'
import { useProjectCueStackListQuery } from '@/store/cueStacks'
import { useStackSave } from '@/components/runner/useStackSave'
import { useShowStacks } from '@/hooks/useShowStacks'
import { useCopyLookMutation, useLookListQuery } from '@/store/looks'
import type { CueStack, CueStackInput } from '@/api/cueStacksApi'
import type { LookSummary } from '@/api/looksApi'

/**
 * The editor a *Moves with* entry opens (scenery-programmer plan D11), in place over the Stage view:
 * a cue's **cue editor** (show-cue-editing plan D15), a stack's **Stack settings** (its set) or the
 * **Look sheet** — the three places a scenery change is edited, since it is never edited on the
 * element. Each is the owner's own editor, mounted here rather than reached by navigating away, so
 * the operator keeps the stage, the camera and the element form they came from. The fixture sheet's
 * *on Q12* opens a cue through it too.
 */
export function OwnerEditor({
  projectId,
  entry,
  onClose,
  onShowDarkCues,
}: {
  projectId: number
  /** What is open, or null for nothing. */
  entry: Pick<MovesWithEntry, 'kind' | 'id'> | null
  onClose: () => void
  /** A stack's Move in dark read-out opens its cue table on the cues it counts — where a host can. */
  onShowDarkCues?: (stackId: number) => void
}) {
  const onOpenChange = useCallback(
    (open: boolean) => {
      if (!open) onClose()
    },
    [onClose],
  )
  return (
    <>
      <CueEditorSheet projectId={projectId} cueId={entry?.kind === 'cue' ? entry.id : null} onOpenChange={onOpenChange} />
      <StackEditor
        projectId={projectId}
        stackId={entry?.kind === 'set' ? entry.id : null}
        onOpenChange={onOpenChange}
        onShowDarkCues={onShowDarkCues}
      />
      <LookEditor projectId={projectId} lookId={entry?.kind === 'look' ? entry.id : null} onOpenChange={onOpenChange} />
    </>
  )
}

/**
 * The cue editor in a right-hand sheet — the host for a cue opened from outside the Show view. It
 * is opened by cue, not by place: a cue in one stack edits that entry's number and follow, one in
 * several says they are each place's, and a loose one that it has neither. The show-editing lock
 * does not reach the Stage view's; the Cues table, which honours it, hands it in.
 */
export function CueEditorSheet({
  projectId,
  cueId,
  onOpenChange,
  locked = false,
  onRequestUnlock,
}: {
  projectId: number
  cueId: number | null
  onOpenChange: (open: boolean) => void
  locked?: boolean
  onRequestUnlock?: () => void
}) {
  return (
    <Sheet open={cueId != null} onOpenChange={onOpenChange}>
      <SheetContent className="flex flex-col gap-0 p-0 sm:max-w-2xl" aria-describedby={undefined}>
        <SheetHeader className="border-b pr-12">
          <SheetTitle>Cue</SheetTitle>
        </SheetHeader>
        {cueId != null && (
          <CueEditor
            projectId={projectId}
            cueId={cueId}
            locked={locked}
            onRequestUnlock={onRequestUnlock}
            host="sheet"
            className="min-h-0 flex-1"
          />
        )}
      </SheetContent>
    </Sheet>
  )
}

const NO_STACKS: CueStack[] = []

function StackEditor({
  projectId,
  stackId,
  onOpenChange,
  onShowDarkCues,
}: {
  projectId: number
  stackId: number | null
  onOpenChange: (open: boolean) => void
  onShowDarkCues?: (stackId: number) => void
}) {
  const { data: read } = useProjectCueStackListQuery(projectId, { skip: stackId == null })
  const { stacks } = useShowStacks(projectId, read ?? NO_STACKS)
  const { save, isSaving } = useStackSave(projectId)
  const stack = stackId == null ? null : (stacks.find((s) => s.id === stackId) ?? null)
  const onSave = useCallback(
    async (input: CueStackInput, options?: { force?: boolean }) => {
      if (stack != null) await save(stack, input, options)
    },
    [save, stack],
  )
  return (
    <CueStackForm
      open={stack != null}
      onOpenChange={onOpenChange}
      projectId={projectId}
      stack={stack}
      // The set from the live list, as `ShowOverview` hands it: it saves itself.
      scenery={stack?.scenery}
      onSave={onSave}
      isSaving={isSaving}
      onShowDarkCues={onShowDarkCues}
    />
  )
}

function LookEditor({ projectId, lookId, onOpenChange }: { projectId: number; lookId: number | null; onOpenChange: (open: boolean) => void }) {
  const { data: looks } = useLookListQuery({ projectId }, { skip: lookId == null })
  const [copyLook] = useCopyLookMutation()
  const look = lookId == null ? null : ((looks ?? []).find((l) => l.id === lookId) ?? null)
  // The sheet's Duplicate, as the Looks route does it: one copy, the library's `(Copy n)` rule.
  const onDuplicate = useCallback(
    (source: LookSummary) => {
      const newName = duplicateName(source.name, new Set((looks ?? []).map((l) => l.name)))
      copyLook({ projectId, lookId: source.id, targetProjectId: projectId, newName })
        .unwrap()
        // `copyLook` is in `SILENT_ENDPOINTS`: a sheet reports its own copies.
        .catch((err) => toast.error(formatError(err), { id: 'sheet-write:looks:duplicate' }))
    },
    [copyLook, looks, projectId],
  )
  return <LookDetailSheet open={look != null} onOpenChange={onOpenChange} projectId={projectId} look={look} onDuplicate={onDuplicate} />
}
