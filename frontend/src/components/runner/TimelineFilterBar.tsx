import { memo, useMemo, useSyncExternalStore } from 'react'
import { ChevronDown, Crosshair, Plus } from 'lucide-react'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuCheckboxItem,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { CHROME_ROW_CLASS } from '@/components/sheet/sheetFrame'
import type { CueTarget } from '@/api/cuesApi'
import { FAMILY_LABELS, type AttributeFamily } from '@/lib/attributeFamily'
import { extraColumnId, TIMELINE_KINDS, type TimelineColumn, type TimelineKind } from '@/lib/stackTimeline'
import { timelineExtraColumnsStore, timelineFiltersStore } from '@/lib/stackTimeline/columnOrder'
import { cn } from '@/lib/utils'
import { TimelineAddColumn } from './TimelineEditing'
import { KIND_LABEL, KIND_SWATCH } from './timelineKinds'

const FAMILY_ORDER: readonly AttributeFamily[] = ['INTENSITY', 'COLOUR', 'POSITION', 'BEAM']

/** The Timeline's row B: the filters (§4.3), per window, and + Column. Memoised, so an edit that changes no column redraws none of it. */
export const TimelineFilterBar = memo(function TimelineFilterBar({
  projectId,
  stackId,
  counts,
  sceneryColumns,
  hiddenHere,
  selectionHeads,
  deskSelection,
  targetName,
  rigTargets,
  rigTaken,
  selectionTargets,
  rigWritable,
  onAddRig,
}: {
  projectId: number
  stackId: number
  counts: Record<TimelineKind, number>
  sceneryColumns: readonly TimelineColumn[]
  /** The columns their header hid in this window. */
  hiddenHere: readonly string[]
  /** How many heads the desk selection reaches. */
  selectionHeads: number
  deskSelection: readonly CueTarget[]
  targetName: (target: CueTarget) => string
  rigTargets: CueTarget[]
  rigTaken: ReadonlySet<string>
  selectionTargets: CueTarget[]
  rigWritable: boolean
  onAddRig: (targets: CueTarget[]) => void
}) {
  const filters = useSyncExternalStore(timelineFiltersStore.subscribe, timelineFiltersStore.getSnapshot, timelineFiltersStore.getServerSnapshot)
  const extraStore = timelineExtraColumnsStore(stackId)
  const hiddenScenery = useMemo(() => new Set(filters.hiddenScenery), [filters.hiddenScenery])
  const setFilters = (patch: Partial<typeof filters>) => timelineFiltersStore.set({ ...filters, ...patch })
  const toggleKind = (kind: TimelineKind) =>
    setFilters({ kinds: filters.kinds.includes(kind) ? filters.kinds.filter((k) => k !== kind) : [...filters.kinds, kind] })
  return (
    <div className={cn(CHROME_ROW_CLASS, 'overflow-x-auto')} data-timeline-filters>
      <span className="shrink-0 text-[11px] uppercase tracking-wider text-muted-foreground">Show</span>
      {TIMELINE_KINDS.map((kind) => {
        const chip = (
          <Button
            key={kind}
            variant="outline"
            size="sm"
            aria-pressed={filters.kinds.includes(kind)}
            className={cn(
              'h-7 shrink-0 gap-1.5 px-2 text-xs',
              !filters.kinds.includes(kind) && 'text-muted-foreground opacity-60',
              kind === 'scenery' && 'rounded-r-none',
            )}
            onClick={() => toggleKind(kind)}
          >
            <i aria-hidden className={cn('size-2 rounded-[2px]', KIND_SWATCH[kind])} />
            {KIND_LABEL[kind]}
            <span className="font-mono tabular-nums text-muted-foreground">
              {kind === 'scenery' && counts.scenery < sceneryColumns.length ? `${counts.scenery}/${sceneryColumns.length}` : counts[kind]}
            </span>
          </Button>
        )
        if (kind !== 'scenery') return chip
        return (
          <div key={kind} className="inline-flex shrink-0" data-timeline-scenery-filter>
            {chip}
            <TimelineSceneryPick
              columns={sceneryColumns}
              hidden={hiddenScenery}
              onChange={(next) => setFilters({ hiddenScenery: next })}
            />
          </div>
        )
      })}
      {hiddenHere.length > 0 && (
        <Button
          variant="ghost"
          size="sm"
          className="h-7 shrink-0 px-2 text-xs text-muted-foreground"
          title={`Show the ${hiddenHere.length} column${hiddenHere.length === 1 ? '' : 's'} hidden from their header`}
          onClick={() =>
            setFilters({ hiddenColumns: Object.fromEntries(Object.entries(filters.hiddenColumns).filter(([id]) => id !== String(stackId))) })
          }
          data-timeline-unhide
        >
          {hiddenHere.length} hidden · Show
        </Button>
      )}
      <span aria-hidden className="mx-1 h-5 w-px shrink-0 bg-border" />
      <div role="group" aria-label="Family" className="inline-flex shrink-0 items-center gap-0.5 rounded-md border bg-card p-0.5">
        {[null, ...FAMILY_ORDER].map((family) => (
          <button
            key={family ?? 'all'}
            type="button"
            aria-pressed={filters.family === family}
            onClick={() => setFilters({ family })}
            className={cn(
              'rounded px-2 py-0.5 text-xs',
              filters.family === family ? 'bg-muted font-semibold text-foreground' : 'text-muted-foreground hover:text-foreground',
            )}
          >
            {family == null ? 'All' : FAMILY_LABELS[family].singular}
          </button>
        ))}
      </div>
      <span aria-hidden className="mx-1 h-5 w-px shrink-0 bg-border" />
      <Button
        variant="outline"
        size="sm"
        aria-pressed={filters.selectionOnly}
        disabled={selectionHeads === 0 && !filters.selectionOnly}
        className={cn('h-7 shrink-0 gap-1.5 px-2 text-xs', filters.selectionOnly && 'border-primary text-foreground')}
        onClick={() => setFilters({ selectionOnly: !filters.selectionOnly })}
        title={selectionHeads === 0 ? 'Nothing is selected on the desk' : 'Only the columns that reach the desk selection'}
      >
        <Crosshair className="size-3.5" />
        Selection only
      </Button>
      <span className="shrink-0 truncate text-[11px] text-muted-foreground">
        {selectionHeads === 0 ? 'no desk selection' : `desk selection: ${selectionHeads} head${selectionHeads === 1 ? '' : 's'}`}
      </span>
      <span aria-hidden className="mx-1 h-5 w-px shrink-0 bg-border" />
      <Button
        variant="outline"
        size="sm"
        aria-pressed={filters.changesOnly}
        className={cn('h-7 shrink-0 px-2 text-xs', filters.changesOnly && 'border-primary text-foreground')}
        onClick={() => setFilters({ changesOnly: !filters.changesOnly })}
        title="Dim every cell that is the same as the cue above, so each row reads as what its GO changes"
        data-timeline-changes-only
      >
        Changes only
      </Button>
      <div role="group" aria-label="Density" className="inline-flex shrink-0 items-center gap-0.5 rounded-md border bg-card p-0.5">
        {(['compact', 'wide'] as const).map((density) => (
          <button
            key={density}
            type="button"
            aria-pressed={filters.density === density}
            onClick={() => setFilters({ density })}
            className={cn(
              'rounded px-2 py-0.5 text-xs',
              filters.density === density ? 'bg-muted font-semibold text-foreground' : 'text-muted-foreground hover:text-foreground',
            )}
          >
            {density === 'compact' ? 'Compact' : 'Wide'}
          </button>
        ))}
      </div>
      <span aria-hidden className="mx-1 h-5 w-px shrink-0 bg-border" />
      <TimelineAddColumn
        projectId={projectId}
        deskTargets={deskSelection}
        targetName={targetName}
        onAdd={(column) => extraStore.set([...extraStore.getSnapshot().filter((e) => extraColumnId(e) !== extraColumnId(column)), column])}
        rigTargets={rigTargets}
        rigTaken={rigTaken}
        onAddRig={rigWritable ? (target) => onAddRig([target]) : undefined}
      />
      <Button
        variant="outline"
        size="sm"
        className="h-7 shrink-0 gap-1.5 px-2 text-xs"
        disabled={selectionTargets.length === 0 || !rigWritable}
        title={
          selectionTargets.length === 0
            ? 'Every fixture and group on the desk selection is a column already'
            : `Add ${selectionTargets.map(targetName).join(', ')} as rig columns`
        }
        onClick={() => onAddRig(selectionTargets)}
        data-timeline-add-selection
      >
        <Plus className="size-3.5" />
        Selection
      </Button>
    </div>
  )
})

/**
 * The Scenery chip's menu: which of the stack's scenery elements this window shows. It writes the
 * hidden uuids, keeping those of elements this stack does not move, so another stack's pick stands.
 */
function TimelineSceneryPick({
  columns,
  hidden,
  onChange,
}: {
  columns: readonly TimelineColumn[]
  hidden: ReadonlySet<string>
  onChange: (hidden: string[]) => void
}) {
  const uuids = columns.flatMap((c) => (c.elementUuid == null ? [] : [c.elementUuid]))
  const hiddenHere = uuids.filter((u) => hidden.has(u)).length
  const set = (uuid: string, shown: boolean) =>
    onChange(shown ? [...hidden].filter((u) => u !== uuid) : [...hidden, uuid])
  const others = [...hidden].filter((u) => !uuids.includes(u))
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button
          variant="outline"
          size="sm"
          className="h-7 w-6 shrink-0 rounded-l-none border-l-0 px-0"
          aria-label="Choose the scenery shown"
          disabled={uuids.length === 0}
          title={
            uuids.length === 0
              ? 'This stack moves no scenery'
              : hiddenHere === 0
                ? 'Choose the scenery shown'
                : `${hiddenHere} of ${uuids.length} scenery hidden`
          }
        >
          <ChevronDown className="size-3.5" />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="start" className="max-h-80 overflow-y-auto">
        <DropdownMenuLabel className="text-xs">Scenery shown</DropdownMenuLabel>
        {columns.map((column) =>
          column.elementUuid == null ? null : (
            <DropdownMenuCheckboxItem
              key={column.id}
              checked={!hidden.has(column.elementUuid)}
              onCheckedChange={(checked) => set(column.elementUuid!, checked === true)}
              onSelect={(e) => e.preventDefault()}
            >
              <span className="truncate">{column.name}</span>
              <span className="ml-auto pl-3 text-xs text-muted-foreground">{column.sub}</span>
            </DropdownMenuCheckboxItem>
          ),
        )}
        <DropdownMenuSeparator />
        <DropdownMenuItem disabled={hiddenHere === 0} onSelect={(e) => (e.preventDefault(), onChange(others))}>
          Show all
        </DropdownMenuItem>
        <DropdownMenuItem
          disabled={hiddenHere === uuids.length}
          onSelect={(e) => (e.preventDefault(), onChange([...others, ...uuids]))}
        >
          Hide all
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  )
}
