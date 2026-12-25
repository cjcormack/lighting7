import { Fragment, useState, useCallback, useEffect, useMemo, useRef } from 'react'
import type { SceneryChange } from '@/api/sceneryApi'
import {
  ArrowRight,
  GripVertical,
  RotateCcw,
  X,
  Plus,
  SeparatorHorizontal,
  MoreVertical,
  Pencil,
  ArrowDownAZ,
  Trash2,
} from 'lucide-react'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { cn } from '@/lib/utils'
import { reorderWithinGroup, splitBuskStacks } from '@/lib/runningOrder'
import { stackPadView } from '@/components/busking/stackPad'
import { MarkerRow } from '@/components/runner/MarkerRow'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import {
  DndContext,
  closestCenter,
  KeyboardSensor,
  PointerSensor,
  useSensor,
  useSensors,
  type DragEndEvent,
} from '@dnd-kit/core'
import {
  SortableContext,
  verticalListSortingStrategy,
  useSortable,
} from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import { useSaveState } from '@/hooks/useSaveState'
import { UNSAVED_EDGE_CLASS } from '@/hooks/useShowStacks'
import { saveQueue, saveWords } from '@/lib/saveQueue'
import { drawnId } from '@/lib/showEdits/ledger'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { SaveBanner } from '@/components/saves/SaveBanner'
import { sendShowEdit } from './sendShowEdit'
import { useStackSave } from './useStackSave'
import { useTypedName } from './useTypedName'
import { CueStackForm } from '@/components/cues/CueStackForm'
import { DeleteStackDialog } from './DeleteStackDialog'
import { StackFxAmountControl } from './StackFxAmountControl'
import { StackMovingChip } from '@/components/cues/StackMovingChip'
import { InlineEditField } from '@/components/InlineEditField'
import { UNLOCKED_WARNING_CLASS } from '@/lib/lockChrome'
import { isCueRow, type CueStack, type CueStackInput } from '@/api/cueStacksApi'
import { isUnsavedId } from '@/lib/showEdits/showEdits'
import { CopyOscAddressMenu } from '@/components/osc/CopyOscAddressMenu'
import { AssignToSurfaceMenuItem, type AssignTarget } from '@/components/surfaces/AssignToSurface'
import { BoundOnChip } from '@/components/surfaces/BoundOnChip'

/** An empty set, stable, so the form's set editor does not re-seed on every render. */
const NO_SCENERY: SceneryChange[] = []

// ── Sortable STACK entry row ────────────────────────────────────────────────

interface SortableStackEntryProps {
  stack: CueStack
  projectId: number
  /** The row's number in the show's list; null for a busk stack, which is no step of the show. */
  index: number | null
  isActive: boolean
  /** A running busk stack's live cue number, drawn `Q{n}` beside its Live badge. */
  liveCueNumber?: string | null
  onDrill: (stackId: number) => void
  onEdit: (stack: CueStack) => void
  onRename: (stack: CueStack, name: string) => void
  onSort: (stackId: number) => void
  onRemove: (stack: CueStack) => void
  locked: boolean
  /** Why nothing can be edited just now, though the show is unlocked: the desk has fallen behind. */
  pausedReason: string | null
  /** A change to it is not saved yet, and saves have fallen behind. */
  unsaved: boolean
}

function SortableStackEntry({
  stack,
  projectId,
  index,
  isActive,
  liveCueNumber = null,
  onDrill,
  onEdit,
  onRename,
  onSort,
  onRemove,
  locked,
  pausedReason,
  unsaved,
}: SortableStackEntryProps) {
  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({
    id: stack.id,
    disabled: locked || pausedReason != null,
  })

  const style = {
    transform: CSS.Transform.toString(transform),
    transition,
    zIndex: isDragging ? 50 : undefined,
    opacity: isDragging ? 0.5 : undefined,
  }

  const cueCount = stack.cues.filter((c) => c.cueType === 'STANDARD').length
  const surfaceTarget: AssignTarget | null =
    stack.uuid == null ? null : { name: stack.name, subjects: [{ type: 'record', kind: 'STACK', uuid: stack.uuid }], projectId }

  return (
    <div
      ref={setNodeRef}
      style={style}
      {...attributes}
      className={cn(
        'flex items-center w-full gap-3 px-4 py-2.5 bg-muted border rounded border-l-[3px] border-l-transparent transition-colors hover:bg-muted/70 hover:border-muted-foreground/20 text-left cursor-pointer',
        isActive && 'border-l-green-500 bg-green-500/[0.08]',
        unsaved && UNSAVED_EDGE_CLASS,
      )}
      onClick={() => onDrill(stack.id)}
    >
      {locked ? (
        // Keeps the column, drops the affordance — the rows must not shift when the lock changes.
        <div className="size-4" />
      ) : (
        <div
          {...listeners}
          className="flex items-center justify-center text-muted-foreground hover:text-foreground cursor-grab"
          onClick={(e) => e.stopPropagation()}
        >
          <GripVertical className="size-4" />
        </div>
      )}
      <span className="hidden @[560px]:block w-6 text-center font-mono text-xs text-muted-foreground shrink-0">
        {index != null ? index + 1 : null}
      </span>
      {/* The field wraps its text rather than filling the row, so clicking the space beside a
          short stack name drills into the stack instead of opening the rename editor. */}
      <span className="flex flex-1 min-w-0">
        <InlineEditField
          value={stack.name}
          onCommit={(next) => {
            const trimmed = next.trim()
            if (trimmed === '') return false
            onRename(stack, trimmed)
          }}
          ariaLabel="stack name"
          disabled={locked || pausedReason != null || !stack.canEdit}
          title={!locked && stack.canEdit ? (pausedReason ?? 'Click to rename') : undefined}
          className={cn(
            'min-w-0 max-w-full truncate text-sm font-medium text-foreground',
            isActive && 'text-green-300 font-semibold',
          )}
        />
      </span>
      {isActive && (
        <Badge
          variant="outline"
          className="text-xs px-1.5 py-0 gap-1 border-green-500/40 text-green-400 bg-green-500/10 shrink-0"
        >
          <span className="size-1.5 rounded-full bg-green-400 animate-pulse" />
          Live
        </Badge>
      )}
      {isActive && liveCueNumber != null && liveCueNumber !== '' && (
        <span className="font-mono text-xs text-green-400 shrink-0">Q{liveCueNumber}</span>
      )}
      <span className="hidden @[560px]:block text-xs text-muted-foreground shrink-0">
        {cueCount} cues &middot; {stack.loop ? 'Loop' : 'Sequential'}
      </span>
      <StackMovingChip stackId={stack.id} className="hidden @[480px]:inline-flex" />
      {surfaceTarget != null && (
        <BoundOnChip
          subjects={surfaceTarget.subjects}
          projectId={projectId}
          className="hidden @[640px]:inline-flex shrink-0"
        />
      )}
      {!isUnsavedId(stack.id) && (
        <StackFxAmountControl
          stackId={stack.id}
          stackName={stack.name}
          className="hidden @[480px]:flex shrink-0"
        />
      )}
      {stack.loop && (
        <Badge variant="outline" className="hidden @[560px]:inline-flex text-xs px-1.5 py-0 gap-1">
          <RotateCcw className="size-2.5" />
          Loop
        </Badge>
      )}
      {!locked && (
      <DropdownMenu>
        <DropdownMenuTrigger asChild>
          <Button
            variant="ghost"
            size="icon"
            className="size-6 text-muted-foreground shrink-0"
            aria-label="Stack actions"
            disabled={pausedReason != null || isUnsavedId(stack.id)}
            title={pausedReason ?? undefined}
            onClick={(e) => e.stopPropagation()}
          >
            <MoreVertical className="size-3.5" />
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end" onClick={(e) => e.stopPropagation()}>
          <DropdownMenuItem onClick={() => onEdit(stack)}>
            <Pencil className="size-3.5 mr-2" /> Stack settings
          </DropdownMenuItem>
          <DropdownMenuItem onClick={() => onSort(stack.id)}>
            <ArrowDownAZ className="size-3.5 mr-2" /> Sort by cue number
          </DropdownMenuItem>
          <CopyOscAddressMenu projectId={projectId} records={[{ kind: 'STACK', id: stack.id }]} menu="dropdown" />
          {surfaceTarget != null && <AssignToSurfaceMenuItem target={surfaceTarget} menu="dropdown" />}
          <DropdownMenuItem
            className="text-destructive focus:text-destructive"
            onClick={() => onRemove(stack)}
          >
            <Trash2 className="size-3.5 mr-2" /> Delete stack
          </DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>
      )}
      <ArrowRight className="size-4 text-muted-foreground shrink-0" />
    </div>
  )
}

// ── Sortable SEPARATOR entry row ────────────────────────────────────────────

interface SortableSeparatorEntryProps {
  stack: CueStack
  projectId: number
  onRemove: (stack: CueStack) => void
  locked: boolean
  /** As [SortableStackEntryProps] has them. */
  pausedReason: string | null
  unsaved: boolean
}

function SortableSeparatorEntry({
  stack,
  projectId,
  onRemove,
  locked,
  pausedReason,
  unsaved,
}: SortableSeparatorEntryProps) {
  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({
    id: stack.id,
    disabled: locked || pausedReason != null,
  })
  const { text, change, forget } = useTypedName(stack.label ?? stack.name, (label, gesture) => {
    // Typed before any pause, so none refuses it.
    sendShowEdit(
      projectId,
      { op: 'saveStack', stackId: stack.id, input: { name: label, loop: false, type: 'SEPARATOR', label } },
      { held: true, gesture },
    ).catch(ignoreReportedError)
  })

  const style = {
    transform: CSS.Transform.toString(transform),
    transition,
    zIndex: isDragging ? 50 : undefined,
    opacity: isDragging ? 0.5 : undefined,
  }

  // Locked, a separator is just a labelled divider — the same one every other surface draws, so
  // render `MarkerRow` rather than a third spelling of it. The wrapper keeps the unlocked row's
  // padding and grip-column spacer and suppresses `MarkerRow`'s own, so nothing shifts sideways as
  // the lock flips. Leaving the field and the delete live made this the one row a stray click could
  // still rename or remove from a running show.
  if (locked) {
    return (
      <div
        ref={setNodeRef}
        style={style}
        {...attributes}
        className="flex items-center gap-2.5 py-1.5 px-4"
      >
        <div className="size-4 shrink-0" />
        <MarkerRow name={text} className="min-w-0 flex-1 px-0 py-0" />
      </div>
    )
  }

  return (
    <div
      ref={setNodeRef}
      style={style}
      {...attributes}
      className={cn('flex items-center gap-2.5 py-1.5 px-4', unsaved && UNSAVED_EDGE_CLASS)}
    >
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
      <Button
        variant="ghost"
        size="icon"
        className="size-5 text-muted-foreground hover:text-destructive shrink-0"
        disabled={pausedReason != null}
        title={pausedReason ?? undefined}
        onClick={() => {
          forget()
          onRemove(stack)
        }}
      >
        <X className="size-3.5" />
      </Button>
    </div>
  )
}

// ── Main ShowOverview ────────────────────────────────────────────────────────

interface ShowOverviewProps {
  projectId: number
  stacks: CueStack[]
  activeStackId: number | null
  onDrillStack: (stackId: number) => void
  /**
   * Show-safe mode: no reordering, no creating, no renaming, no deleting.
   *
   * Dragging is switched off through dnd-kit's own `disabled` on each sortable rather than by
   * unmounting the `DndContext` — `useSortable` needs that ancestor, so removing it to disable
   * dragging breaks every row. The affordances are hidden rather than disabled: a list of
   * greyed-out buttons reads as breakage, absence reads as "not now".
   */
  locked?: boolean
  /**
   * A running show is unlocked. Tints this header with the chrome above it — the overview's header
   * is the same row as the drill-down's navigation row, one level up.
   */
  unlockedWarning?: boolean
  /** Open a stack's cue table on the cues its Move in dark read-out counts. */
  onShowDarkCues?: (stackId: number) => void
  /** The stacks a change not saved yet is on, where saves have fallen behind. */
  unsavedStacks?: ReadonlySet<number>
}

/** Where the running order ends and the busk stacks start. */
function BuskDivider() {
  return (
    <div className="flex items-center gap-2 px-1 pt-3 pb-1" aria-label="Busk stacks">
      <span className="text-xs font-medium uppercase tracking-wide text-muted-foreground">Busk</span>
      <div className="h-px flex-1 bg-border" />
    </div>
  )
}

export function ShowOverview({
  projectId,
  stacks,
  activeStackId,
  onDrillStack,
  locked = false,
  unlockedWarning = false,
  onShowDarkCues,
  unsavedStacks,
}: ShowOverviewProps) {
  const saves = useSaveState()
  const pausedReason = saves.paused ? saveWords(saves) : null
  const stackRows = stacks.filter((s) => s.type === 'STACK')
  // The running order and its separators, then the busk stacks past a divider (busk-stack plan D4).
  const { show, busk } = useMemo(() => splitBuskStacks(stacks), [stacks])
  const ordered = useMemo(() => [...show, ...busk], [show, busk])
  // Distinct cues: a cue shared by two stacks is one cue in two places.
  const totalCues = new Set(stackRows.flatMap((s) => s.cues.filter(isCueRow).map((c) => c.id))).size

  const { save: saveStack, isSaving } = useStackSave(projectId)

  // Create / edit stack sheet
  const [formOpen, setFormOpen] = useState(false)
  const [editingStack, setEditingStack] = useState<CueStack | null>(null)

  // Delete confirmation
  const [pendingDelete, setPendingDelete] = useState<CueStack | null>(null)

  // Counts what the operator has gone to since: a new stack opens only where that is nothing.
  const wentElsewhere = useRef(0)
  useEffect(
    () => () => {
      wentElsewhere.current += 1
    },
    [projectId],
  )

  const handleCreateStack = useCallback(() => {
    wentElsewhere.current += 1
    setEditingStack(null)
    setFormOpen(true)
  }, [])

  const handleEditStack = useCallback((stack: CueStack) => {
    wentElsewhere.current += 1
    setEditingStack(stack)
    setFormOpen(true)
  }, [])

  const handleSaveStack = useCallback(
    async (input: CueStackInput, options?: { force?: boolean }) => {
      if (editingStack) return saveStack(editingStack, input, options)
      const { paused } = saveQueue.getSnapshot()
      const at = wentElsewhere.current
      // Jump straight into the new stack, once the desk has it to open.
      const creating = sendShowEdit(projectId, { op: 'createStack', input }).then(({ answer }) => {
        if (answer != null && wentElsewhere.current === at) onDrillStack(answer.id)
      })
      // Not taken: the form stays open on what was typed.
      if (paused) return creating
      creating.catch(ignoreReportedError)
    },
    [editingStack, projectId, saveStack, onDrillStack],
  )

  // Inline rename from the table row. PUT is the only stack write route, so echo back the
  // fields it rewrites (`loop`) unchanged; sortOrder and type it leaves alone.
  const handleRenameStack = useCallback(
    (stack: CueStack, name: string) => {
      if (name === stack.name) return
      // Typed before any pause, so none refuses it.
      sendShowEdit(projectId, { op: 'saveStack', stackId: stack.id, input: { name, loop: stack.loop } }, { held: true }).catch(ignoreReportedError)
    },
    [projectId],
  )

  const handleAddSeparator = useCallback(() => {
    const input: CueStackInput = { name: 'New Separator', loop: false, type: 'SEPARATOR', label: 'New Separator' }
    sendShowEdit(projectId, { op: 'createStack', input }).catch(ignoreReportedError)
  }, [projectId])

  const handleRemove = useCallback((stack: CueStack) => {
    if (stack.type === 'SEPARATOR') {
      // Separators carry no cues — delete without a confirmation prompt.
      sendShowEdit(projectId, { op: 'deleteStack', stackId: stack.id }).catch(ignoreReportedError)
    } else {
      wentElsewhere.current += 1
      setPendingDelete(stack)
    }
  }, [projectId])


  // dnd-kit
  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 5 } }),
    useSensor(KeyboardSensor),
  )

  const handleDragEnd = useCallback(
    (event: DragEndEvent) => {
      const { active, over } = event
      if (!over || active.id === over.id) return

      const reordered = reorderWithinGroup(ordered, Number(active.id), Number(over.id))
      if (reordered) sendShowEdit(projectId, { op: 'orderStacks', stackIds: reordered.map((s) => s.id) }).catch(ignoreReportedError)
    },
    [ordered, projectId],
  )


  return (
    <div className="@container flex-1 flex flex-col overflow-hidden">
      <div
        className={cn(
          'flex h-12 shrink-0 items-center gap-4 border-b px-4 transition-colors',
          unlockedWarning && UNLOCKED_WARNING_CLASS,
        )}
      >
        <span className="text-lg font-semibold">Show</span>
        <span className="hidden @[420px]:inline text-sm text-muted-foreground">
          {stackRows.length} stacks &middot; {totalCues} cues
        </span>
        <div className="flex-1" />
        {/* Neither a stack nor a separator is a captured state, so both keep their create buttons
            (D9) — but only where creating is allowed at all. */}
        {!locked && (
          <>
            <Button
              variant="outline"
              size="sm"
              onClick={handleAddSeparator}
              disabled={pausedReason != null}
              title={pausedReason ?? undefined}
              aria-label="Add separator"
            >
              <SeparatorHorizontal className="size-3.5" />
              <span className="ml-1.5 hidden @[600px]:inline">Add Separator</span>
            </Button>
            <Button size="sm" onClick={handleCreateStack} disabled={pausedReason != null} title={pausedReason ?? undefined} aria-label="Create stack">
              <Plus className="size-3.5" />
              <span className="ml-1.5 hidden @[600px]:inline">Create Stack</span>
            </Button>
          </>
        )}
      </div>

      <SaveBanner />
      <div className="flex-1 overflow-y-auto p-4 space-y-1.5">
        <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={handleDragEnd}>
          <SortableContext items={ordered.map((s) => s.id)} strategy={verticalListSortingStrategy}>
            {ordered.map((stack, idx) => {
              if (stack.type === 'SEPARATOR') {
                return (
                  <SortableSeparatorEntry
                    key={drawnId('stack', stack.id)}
                    stack={stack}
                    projectId={projectId}
                    onRemove={handleRemove}
                    locked={locked}
                    pausedReason={pausedReason}
                    unsaved={unsavedStacks?.has(stack.id) ?? false}
                  />
                )
              }
              return (
                <Fragment key={drawnId('stack', stack.id)}>
                  {idx === show.length && <BuskDivider />}
                  <SortableStackEntry
                    stack={stack}
                    projectId={projectId}
                    index={idx < show.length ? idx : null}
                    // A busk stack is never the playhead: it is Live while it runs (D7).
                    isActive={idx < show.length ? activeStackId !== null && stack.id === activeStackId : stack.activeCueId != null}
                    liveCueNumber={idx < show.length ? null : stackPadView(stack)?.live?.number}
                    onDrill={onDrillStack}
                    onEdit={handleEditStack}
                    onRename={handleRenameStack}
                    onSort={(stackId) => void sendShowEdit(projectId, { op: 'sortEntries', stackId }).catch(ignoreReportedError)}
                    onRemove={handleRemove}
                    locked={locked}
                    pausedReason={pausedReason}
                    unsaved={unsavedStacks?.has(stack.id) ?? false}
                  />
                </Fragment>
              )
            })}
          </SortableContext>
        </DndContext>

        {stacks.length === 0 && (
          <div className="flex flex-col items-center justify-center py-16 text-muted-foreground gap-2">
            <p className="text-sm">No cue stacks yet.</p>
            <Button variant="outline" size="sm" onClick={handleCreateStack}>
              <Plus className="size-3.5 mr-1.5" />
              Create your first stack
            </Button>
          </div>
        )}
      </div>

      <CueStackForm
        open={formOpen}
        onOpenChange={setFormOpen}
        projectId={projectId}
        stack={editingStack}
        // The set from the live list, not the snapshot the form opened on: the set saves itself, and
        // re-seeding the form from a fresh `stack` would throw away a name being typed.
        scenery={editingStack == null ? undefined : (stacks.find((s) => s.id === editingStack.id)?.scenery ?? NO_SCENERY)}
        onSave={handleSaveStack}
        isSaving={isSaving}
        onShowDarkCues={onShowDarkCues}
      />

      <DeleteStackDialog
        projectId={projectId}
        stack={pendingDelete}
        stacks={stacks}
        onClose={() => setPendingDelete(null)}
      />
    </div>
  )
}
