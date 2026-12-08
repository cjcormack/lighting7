import { useCallback, useMemo, useState, type ReactNode } from 'react'
import { ArrowUpToLine, EyeOff, Layers, LayoutGrid, ListOrdered, MoreHorizontal, Pause, Pencil, Play, Plus, Square } from 'lucide-react'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { cn } from '@/lib/utils'
import { LibraryVerb, oneRecordReason } from '@/components/sheet/LibraryVerb'
import { PartitionChips } from '@/components/sheet/LibraryRow'
import type { SheetColumn, SheetRow } from '@/components/sheet/sheetModel'
import { bringFxToFront, useActiveFxQuery, useFxLibraryQuery, type ActiveFx } from '@/store/fixtureFx'
import { useProgrammerLayersQuery } from '@/store/programmer'
import { usePaletteListQuery } from '@/store/palettes'
import { useSpeedMasterLiveQuery } from '@/store/speedMasters'
import type { PaletteSummary } from '@/api/palettesApi'
import { useProgrammerBlind } from '@/hooks/useProgrammerBlind'
import { useCoarsePointer } from '@/hooks/useCoarsePointer'
import { isHeldByBlind } from '@/lib/heldBack'
import { fxTargetLabel, selectionItems } from '@/lib/fxTargets'
import { bpmLabel, isOnNatural, isWallClock } from '@/lib/fxTiming'
import { isPaletteSteps, isSlotSteps, parseStepList, slotLabel } from '@/lib/stepFx'
import { countsPerHead, cycleChip, ownTempoLabel, perHeadChip, perStepChip, resolvedCycle } from '@/lib/fxSpeed'
import { stepCountOf } from '@/lib/spreadShape'
import { findFxEntry } from '@/components/busking/buskingTypes'
import { useCycleSeconds } from '@/components/fx/useCycleSeconds'
import { parsePaletteRefUuid } from '@/components/fx/colourUtils'
import { HeldBlindMark } from '@/components/fx/HeldBlindMark'
import { BRING_TO_FRONT_TITLE, LaterValueMark, laterValueHeads, laterValueWords } from '@/components/fx/LaterValueMark'
import { useStopFx, useToggleFxBypass, useToggleFxPause } from '@/components/fx/useFxControls'
import { NewPaletteFromFxSheet } from '@/components/programmer/NewPaletteFromFxSheet'
import { useCueLabel } from '@/components/fixtureSheet/fxLabels'
import { homeOf, layerHomesOf, saveAsPaletteOffer } from './fxRows'
import { ProgrammerAddFxSheet, useProgrammerAddFx } from '@/components/programmer/ProgrammerAddFx'
import {
  FX_HOMES,
  FX_HOME_LABELS,
  FX_STATE_LABELS,
  fxHomeOf,
  fxStateOf,
  matchesFilter,
  parseFxHome,
  sortRows,
  type FxHome,
  type FxState,
  type SortValue,
  type TableView,
} from '@/lib/programmerTables'
import { useFxSelectionStore } from '@/components/fixtures-list/fxSelection'
import { AppliedTableShell, PROGRAMMER_CHIPS_CLASS, type AppliedBand } from './AppliedTableShell'
import { FxBelowRule } from './FxBelowRule'

type FxColumnKey = 'attribute' | 'target' | 'timing' | 'speed' | 'timingSpeed' | 'amount' | 'direction' | 'runs' | 'dynamics' | 'home' | 'state'

interface FxSheetRow extends SheetRow {
  effect: ActiveFx
  home: ReturnType<typeof homeOf>
  homeKind: FxHome
  state: FxState
  heldByBlind: boolean
  /** How many heads a later programmer value holds it back on (hall-notes D5): the desk's `heldBackHeads`. */
  laterValue: number
  target: string
  /** A step effect's palettes or slots, in order (effects plan §3.6), or null. */
  steps: string | null
  /** The cycle it runs, beats or seconds: `cycle` times its steps under `STEP` (beat-timing plan D8). */
  wholeCycle: number
}

const SORT_KEYS: ReadonlySet<string> = new Set(['name', 'attribute', 'target', 'speed', 'amount', 'runs', 'home', 'state'])

/**
 * **The FX table** (venue-visit plan S14's Applied FX, the programmer's FX tab since tables-colours
 * plan D1): every running effect, one row per instance in the desk's order — an effect over a
 * selection one row with its reach from `lib/fxTargets.ts`, a split edit one row per head copy,
 * a step effect naming its palettes or slots.
 *
 * **It reads what the desk reports and computes nothing**: timing is its Own tempo, Natural or the
 * master the instance names (`ownBpm`, `natural`, `speedMasterUuid`, `rateSpeedMasterUuid`, read against the live bank),
 * amount, direction and runs are the instance's fields, *spent* is its `spent`, *held · Blind* is
 * `isHeldByBlind`, and *held back · N* is the desk's `heldBackHeads` (hall-notes D5), with *Bring to
 * front* in the row's menu and on the bar.
 *
 * **A row's actions** — *Edit…*, *Save as palette…* behind `saveAsPaletteOffer`'s gate, *Stop* —
 * plus *Pause* / *Resume* (`useToggleFxPause`) and *Bypass* / *End bypass* (`useToggleFxBypass`). *Edit…*, ⏎ and the name's double click are the
 * row's press, the host's [onOpenFx]: the FX tab selects its heads and opens it in the FX editor
 * (FX editor plan D1). The selected rows are published (`fxSelection.ts`): the Values grid rings
 * their cells.
 *
 * **`+ Effect` is the library row's create verb** (`useProgrammerAddFx`):
 * the bare effect press over the selection in Local, into the Look a focused Look layer applies,
 * refused with the reason in Output and over a palette — so effects are made where they are listed.
 */
export function AppliedFxTable({
  projectId,
  view,
  onViewChange,
  viewSwitch,
  onOpenFx,
}: {
  projectId: number
  view: TableView
  onViewChange: (next: TableView) => void
  /** After the table tabs on row B — the FX tab's *Selection · All*. */
  viewSwitch?: ReactNode
  /** A row's press: *Edit…*, ⏎, the name's double click, or its tap under a finger. */
  onOpenFx: (effect: ActiveFx) => void
}) {
  const { data: effects } = useActiveFxQuery()
  const { data: layers } = useProgrammerLayersQuery()
  const { data: library } = useFxLibraryQuery()
  const { data: templates } = usePaletteListQuery({ projectId }, { skip: !Number.isFinite(projectId) })
  const blind = useProgrammerBlind()
  const togglePause = useToggleFxPause()
  const toggleBypass = useToggleFxBypass()
  const stop = useStopFx()
  const controls = useMemo(() => ({ togglePause, toggleBypass, stop }), [stop, toggleBypass, togglePause])
  const coarse = useCoarsePointer()
  const cueLabel = useCueLabel()

  const [saving, setSaving] = useState<ActiveFx | null>(null)
  // The selection, published for the Values grid's rings (tables-colours plan D3) and taken back
  // from the store on mount: the rings are read after a switch away from this table.
  const fxSelection = useFxSelectionStore()
  const [initialSelection] = useState(() => [...(fxSelection?.get() ?? [])].map(fxRowId))
  // Straight into the store, which ignores an equal set, so a refetch that rebuilt the same
  // selection reaches no ring.
  const onSelectionChange = useCallback(
    (rows: readonly FxSheetRow[]) => fxSelection?.set(new Set(rows.map((row) => row.effect.id))),
    [fxSelection],
  )

  const palettesByUuid = useMemo(() => new Map((templates ?? []).map((t) => [t.uuid, t])), [templates])
  const all = useMemo<FxSheetRow[]>(() => {
    const layerHomes = layerHomesOf(layers ?? [])
    return (effects ?? []).map((effect) => {
      const heldByBlind = isHeldByBlind(effect, blind)
      return {
        id: fxRowId(effect.id),
        effect,
        home: homeOf(effect, layerHomes, cueLabel),
        homeKind: fxHomeOf(effect),
        state: fxStateOf(effect, heldByBlind),
        heldByBlind,
        laterValue: laterValueHeads(effect, blind).length,
        target: fxTargetLabel(effect),
        steps: stepNames(effect, palettesByUuid),
        wholeCycle: resolvedCycle(effect.cycle, effect.cycleUnit, stepCountOf(findFxEntry(library, effect.fxType), effect.parameters)),
      }
    })
  }, [blind, cueLabel, effects, layers, library, palettesByUuid])

  const chip = parseFxHome(view.chip)
  const rows = useMemo(() => {
    const shown = all.filter(
      (row) =>
        (chip == null || row.homeKind === chip) &&
        matchesFilter(view.q, [row.effect.fxType, row.effect.attribute, row.target, row.home.label, row.steps]),
    )
    return sortRows(shown, view.sort, view.dir, sortValue)
  }, [all, chip, view.dir, view.q, view.sort])

  const openEditor = useCallback((row: FxSheetRow) => onOpenFx(row.effect), [onOpenFx])

  const columnsFor = useCallback((band: AppliedBand) => fxColumns(band), [])
  const firstColumnFor = useCallback(
    (band: AppliedBand) => ({
      label: 'FX',
      width: band === 0 ? '210px' : '190px',
      openLabel: (row: FxSheetRow) => `Edit ${row.effect.fxType}`,
      render: (row: FxSheetRow) => (
        <FxNameCell
          row={row}
          showAttribute={band >= 2}
          openOnTap={coarse}
          library={library}
          palettes={templates}
          onOpen={() => openEditor(row)}
          onSave={() => setSaving(row.effect)}
          onTogglePause={() => controls.togglePause(row.effect)}
          onToggleBypass={() => controls.toggleBypass(row.effect)}
          onStop={() => controls.stop(row.effect)}
        />
      ),
    }),
    [coarse, controls, library, openEditor, templates],
  )

  const counts = useMemo(() => {
    const byHome = new Map<FxHome, number>()
    for (const row of all) byHome.set(row.homeKind, (byHome.get(row.homeKind) ?? 0) + 1)
    return byHome
  }, [all])
  const held = all.filter((row) => row.heldByBlind).length
  const heldBack = all.filter((row) => row.laterValue > 0).length
  const spent = all.filter((row) => row.state === 'spent').length

  return (
    <>
      <AppliedTableShell<FxSheetRow, FxColumnKey>
        table="fx"
        rows={rows}
        total={all.length}
        columnsFor={columnsFor}
        firstColumnFor={firstColumnFor}
        sortKeys={SORT_KEYS}
        firstSortKey="name"
        view={view}
        onViewChange={onViewChange}
        filterLabel="Filter by FX, attribute, target or home"
        leading={viewSwitch}
        chips={
          <PartitionChips<FxHome>
            label="Where it lives"
            options={FX_HOMES.map((home) => ({ value: home, label: FX_HOME_LABELS[home], count: counts.get(home) ?? 0 }))}
            value={chip ?? 'ALL'}
            allCount={all.length}
            onChange={(next) => onViewChange({ ...view, chip: next === 'ALL' ? null : next })}
            className={PROGRAMMER_CHIPS_CLASS}
            fold={400}
          />
        }
        create={<AddFxVerb projectId={projectId} />}
        rule={<FxBelowRule />}
        onSelectionChange={onSelectionChange}
        initialSelection={initialSelection}
        noun="FX"
        rowName={(row) => row.effect.fxType}
        onOpenRow={openEditor}
        verbs={(selected) => (
          <FxVerbs
            selected={selected}
            library={library}
            palettes={templates}
            onEdit={openEditor}
            onSave={(row) => setSaving(row.effect)}
            controls={controls}
          />
        )}
        emptyNote="Nothing running. FX arrive from a busking pad, a Look, or the cue on stage."
        footer={
          <span className="tabular-nums">
            {all.length} FX running
            {held > 0 ? ` · ${held} held by Blind` : ''}
            {heldBack > 0 ? ` · ${heldBack} held back by a later value` : ''}
            {spent > 0 ? ` · ${spent} spent` : ''}
          </span>
        }
      />
      <NewPaletteFromFxSheet
        projectId={projectId}
        open={saving != null}
        onOpenChange={(next) => !next && setSaving(null)}
        effect={saving}
      />
    </>
  )
}

function fxRowId(fxId: number): string {
  return `fx:${fxId}`
}

function sortValue(row: FxSheetRow, key: string): SortValue {
  switch (key) {
    case 'name':
      return row.effect.fxType
    case 'attribute':
      return row.effect.attribute
    case 'target':
      return row.target
    case 'speed':
      return row.wholeCycle
    case 'amount':
      return row.effect.amount ?? 1
    case 'runs':
      // Forever sorts after every count.
      return row.effect.runs ?? Number.MAX_SAFE_INTEGER
    case 'home':
      return FX_HOMES.indexOf(row.homeKind) * 1000 + (row.effect.programmerLayerId ?? 0)
    case 'state':
      return FX_STATE_ORDER.indexOf(row.state)
    default:
      return null
  }
}

const FX_STATE_ORDER: readonly FxState[] = ['running', 'held', 'paused', 'leaving', 'spent']

/** A step effect's steps as an operator names them: its palettes by name, its slots as words. */
function stepNames(effect: ActiveFx, palettesByUuid: ReadonlyMap<string, PaletteSummary>): string | null {
  if (isPaletteSteps(effect.fxType)) {
    const names = parseStepList(effect.parameters.palettes).map((ref) => {
      const uuid = parsePaletteRefUuid(ref)
      return (uuid != null ? palettesByUuid.get(uuid)?.name : undefined) ?? 'a palette'
    })
    return names.length > 0 ? names.join(', ') : null
  }
  if (isSlotSteps(effect.fxType)) {
    const slots = parseStepList(effect.parameters.slots).map(slotLabel)
    return slots.length > 0 ? slots.join(', ') : null
  }
  return null
}

function speedLabel(effect: ActiveFx): string {
  const wallClock = isWallClock(effect, effect.timingSource)
  if (effect.cycleUnit === 'STEP') return perStepChip(effect.cycle, wallClock)
  return countsPerHead(effect.timing, effect.cycleUnit) ? perHeadChip(effect.cycle, wallClock) : cycleChip(effect.cycle, wallClock)
}

/** The Speed, its hover the cycle in seconds at the tempo the FX runs at (fx-speed plan D2). */
function SpeedCell({ effect }: { effect: ActiveFx }) {
  const secondsOf = useCycleSeconds()
  const wallClock = isWallClock(effect, effect.timingSource)
  const title = secondsOf({ cycle: effect.cycle, wallClock, ownBpm: effect.ownBpm, masterUuid: wallClock ? effect.rateSpeedMasterUuid : effect.speedMasterUuid, cycleUnit: effect.cycleUnit, timing: effect.timing })
  return cellText(speedLabel(effect), title, true)
}

function amountLabel(effect: ActiveFx): string {
  return `${Math.round((effect.amount ?? 1) * 100)}%`
}

const DIRECTION_GLYPH = { FORWARD: '→', BACKWARD: '←', BOUNCE: '↔' } as const
const DIRECTION_WORD = { FORWARD: 'Forward', BACKWARD: 'Backward', BOUNCE: 'Bounce' } as const

function runsLabel(effect: ActiveFx): string {
  if (effect.runs == null) return '∞'
  return effect.spent === true ? `${effect.runs}× · spent` : `${effect.runs}×`
}

function cellText(text: string, title?: string, mono = false) {
  return (
    <span className={cn('mx-1.5 truncate text-xs', mono && 'font-mono tabular-nums')} title={title ?? text}>
      {text}
    </span>
  )
}

function fxColumns(band: AppliedBand): { columns: SheetColumn<FxSheetRow, FxColumnKey>[]; minWidth: number } {
  const attribute: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'attribute',
    label: 'Attribute',
    width: band === 0 ? '96px' : '84px',
    value: () => undefined,
    display: (row) => cellText(row.effect.attribute, undefined, true),
  }
  const target: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'target',
    label: 'Target',
    width: band === 0 ? 'minmax(150px, 1fr)' : 'minmax(140px, 1fr)',
    value: () => undefined,
    display: (row) => <TargetCell row={row} />,
  }
  const timing: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'timing',
    label: 'Timing',
    width: '104px',
    value: () => undefined,
    display: (row) => <TimingCell effect={row.effect} />,
  }
  const speed: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'speed',
    label: 'Speed',
    width: '80px',
    value: () => undefined,
    display: (row) => <SpeedCell effect={row.effect} />,
  }
  const timingSpeed: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'timingSpeed',
    label: 'Timing',
    width: '140px',
    value: () => undefined,
    display: (row) => <TimingCell effect={row.effect} speed />,
  }
  const amount: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'amount',
    label: 'Amount',
    width: '76px',
    value: () => undefined,
    display: (row) => cellText(amountLabel(row.effect), undefined, true),
  }
  const direction: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'direction',
    label: 'Dir',
    width: '52px',
    value: () => undefined,
    display: (row) => {
      const d = row.effect.direction ?? 'FORWARD'
      return cellText(DIRECTION_GLYPH[d], DIRECTION_WORD[d])
    },
  }
  const runs: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'runs',
    label: 'Runs',
    width: '92px',
    value: () => undefined,
    display: (row) => cellText(runsLabel(row.effect), row.effect.runs == null ? 'Runs forever' : undefined, true),
  }
  const dynamics: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'dynamics',
    label: 'Dynamics',
    width: '120px',
    value: () => undefined,
    display: (row) => {
      const d = row.effect.direction ?? 'FORWARD'
      const text = [amountLabel(row.effect), DIRECTION_GLYPH[d], runsLabel(row.effect)].join(' · ')
      return cellText(text, `Amount ${amountLabel(row.effect)} · ${DIRECTION_WORD[d]} · runs ${runsLabel(row.effect)}`, true)
    },
  }
  const home: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'home',
    label: 'Home',
    width: 'minmax(140px, 200px)',
    value: () => undefined,
    display: (row) => <HomeCell row={row} />,
  }
  const state: SheetColumn<FxSheetRow, FxColumnKey> = {
    key: 'state',
    label: 'State',
    width: '100px',
    value: () => undefined,
    display: (row) => {
      const bypassed = row.effect.bypassed === true
      if (bypassed && row.state === 'running') {
        return <span className="mx-1.5 truncate text-xs text-amber-600 dark:text-amber-400">Bypassed</span>
      }
      return (
        <span className="mx-1.5 flex min-w-0 items-center gap-1">
          {row.state === 'held' ? (
            <HeldBlindMark />
          ) : (
            <span className={cn('truncate text-xs', row.state !== 'running' && 'text-muted-foreground')}>{FX_STATE_LABELS[row.state]}</span>
          )}
          {bypassed && (
            <span role="img" aria-label="Bypassed" title="Bypassed" className="shrink-0 text-amber-600 dark:text-amber-400">
              <EyeOff className="size-3" />
            </span>
          )}
        </span>
      )
    },
  }

  // Each set's floor — the name column and the tracks' minimums — fits its band: 0 within 1100, 1 within the iPad's 940.
  switch (band) {
    case 0:
      return { columns: [attribute, target, timing, speed, amount, direction, runs, home, state], minWidth: 210 + 96 + 150 + 104 + 80 + 76 + 52 + 92 + 140 + 100 }
    case 1:
      return { columns: [attribute, target, timingSpeed, dynamics, home, state], minWidth: 190 + 84 + 140 + 140 + 120 + 140 + 100 }
    default:
      // The property rides the name column here (`FxNameCell`'s `showAttribute`).
      return { columns: [target, timingSpeed, dynamics, home, state], minWidth: 190 + 140 + 140 + 120 + 140 + 100 }
  }
}

/**
 * The master an effect follows, read off the live bank by uuid, or its Own tempo or Natural: a beat
 * effect's null is master 1, a wall-clock effect's rate master is its only master and none is Natural.
 */
function TimingCell({ effect, speed = false }: { effect: ActiveFx; speed?: boolean }) {
  const wallClock = isWallClock(effect, effect.timingSource)
  const ownBpm = effect.ownBpm ?? null
  const natural = isOnNatural(effect, effect.timingSource)
  const uuid = wallClock ? effect.rateSpeedMasterUuid : effect.speedMasterUuid
  const { label, title } = useSpeedMasterLiveQuery(undefined, {
    selectFromResult: ({ data }) => {
      if (ownBpm != null) return { label: ownTempoLabel(ownBpm), title: `Its own tempo, ${bpmLabel(ownBpm)} BPM — follows no master` }
      if (natural) return { label: 'Natural', title: 'Its own cycle in seconds at 120 BPM — follows no master' }
      const master = data?.find((m) => (uuid == null ? m.index === 1 : m.uuid === uuid))
      if (master == null) return { label: uuid == null ? 'M1' : 'M?', title: undefined }
      const prefix = wallClock ? 'Rate ' : ''
      return {
        label: `${prefix}M${master.index} · ${Math.round(master.bpm)}`,
        title: `${wallClock ? 'Cycle rate scaled by' : 'Runs on'} speed master ${master.index} — ${master.name}`,
      }
    },
  })
  return (
    <span className="mx-1.5 flex min-w-0 items-center gap-1.5">
      <Badge variant="outline" className="shrink-0 px-1 py-0 font-mono text-[10px]" title={title}>
        {label}
      </Badge>
      {speed && <span className="truncate font-mono text-xs tabular-nums">{speedLabel(effect)}</span>}
    </span>
  )
}

function TargetCell({ row }: { row: FxSheetRow }) {
  const { effect } = row
  const selection = selectionItems(effect)
  const Glyph = selection != null ? ListOrdered : effect.isGroupTarget ? Layers : LayoutGrid
  const title =
    selection != null
      ? `Over ${selection.map((t) => t.key).join(', ')}, in that order`
      : effect.isGroupTarget
        ? `Group ${effect.targetKey}`
        : `Fixture ${effect.targetKey}`
  return (
    <span className="mx-1.5 flex min-w-0 items-center gap-1 text-xs" title={row.steps != null ? `${title} · steps ${row.steps}` : title}>
      <Glyph className="size-3 shrink-0 text-muted-foreground" />
      <span className="truncate font-mono">{row.target}</span>
      {row.steps != null && <span className="truncate text-muted-foreground">· {row.steps}</span>}
    </span>
  )
}

function HomeCell({ row }: { row: FxSheetRow }) {
  const { home, effect } = row
  return (
    <span className="mx-1.5 flex min-w-0 items-center gap-1.5 text-xs" title={[home.label, home.detail].filter(Boolean).join(' · ')}>
      <Badge variant={effect.programmerOwned ? 'default' : 'secondary'} className="min-w-0 shrink text-[10px]">
        <span className="truncate">{home.label}</span>
      </Badge>
      {effect.programmerLayerId != null && home.detail && (
        <span className="shrink-0 text-muted-foreground">{home.detail}</span>
      )}
    </span>
  )
}

/** The name, its dot and marks, and the row's menu. */
function FxNameCell({
  row,
  showAttribute,
  openOnTap,
  library,
  palettes: templates,
  onOpen,
  onSave,
  onTogglePause,
  onToggleBypass,
  onStop,
}: {
  row: FxSheetRow
  /** The narrow bands' fold: the property beside the name, its column gone. */
  showAttribute: boolean
  /** A finger has no double tap: the name opens on one. */
  openOnTap: boolean
  library: Parameters<typeof saveAsPaletteOffer>[1]
  palettes: Parameters<typeof saveAsPaletteOffer>[2]
  onOpen: () => void
  onSave: () => void
  onTogglePause: () => void
  onToggleBypass: () => void
  onStop: () => void
}) {
  const { effect } = row
  const offer = saveAsPaletteOffer(effect, library, templates)
  return (
    <>
      <span
        className={cn(
          'size-1.5 shrink-0 rounded-full',
          row.heldByBlind ? 'bg-amber-500' : row.state === 'running' && effect.bypassed !== true ? 'bg-violet-500' : 'bg-muted-foreground',
        )}
      />
      <span
        className={cn('min-w-0 flex-1 truncate text-sm font-medium', (!effect.isRunning || effect.bypassed === true) && 'opacity-60')}
        title={[effect.fxType, !effect.isRunning && 'paused', effect.bypassed === true && 'bypassed'].filter(Boolean).join(' — ')}
        onDoubleClick={onOpen}
        onClick={
          openOnTap
            ? (e) => {
                e.stopPropagation()
                onOpen()
              }
            : undefined
        }
      >
        {effect.fxType}
      </span>
      {showAttribute && (
        <span className="shrink-0 font-mono text-[10px] text-muted-foreground">{effect.attribute}</span>
      )}
      {row.laterValue > 0 && <LaterValueMark count={row.laterValue} />}
      {effect.bypassed === true && (
        <Badge variant="outline" className="shrink-0 border-amber-500/50 px-1 py-0 text-[10px] text-amber-600 dark:text-amber-400" title="Running, painting nothing: what is underneath shows">
          bypassed
        </Badge>
      )}
      {row.state === 'spent' && (
        <Badge variant="outline" className="shrink-0 border-dashed px-1 py-0 text-[10px] text-muted-foreground" title="Its runs are done">
          spent
        </Badge>
      )}
      <span className="shrink-0" onClick={(e) => e.stopPropagation()}>
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Button variant="ghost" size="icon" className="size-6" aria-label={`Actions for ${effect.fxType}`}>
              <MoreHorizontal className="size-3.5" />
            </Button>
          </DropdownMenuTrigger>
          {/* No focus back to the trigger: *Edit…* opens a popover in the same gesture. */}
          <DropdownMenuContent align="end" onCloseAutoFocus={(e) => e.preventDefault()}>
            <DropdownMenuItem onClick={onOpen}>
              <Pencil className="size-3.5" />
              Edit…
            </DropdownMenuItem>
            <DropdownMenuItem onClick={onTogglePause}>
              {effect.isRunning ? <Pause className="size-3.5" /> : <Play className="size-3.5" />}
              {effect.isRunning ? 'Pause' : 'Resume'}
            </DropdownMenuItem>
            {(effect.programmerOwned || effect.bypassed === true) && (
              <DropdownMenuItem onClick={onToggleBypass}>
                <EyeOff className="size-3.5" />
                {effect.bypassed === true ? 'End bypass' : 'Bypass'}
              </DropdownMenuItem>
            )}
            {row.laterValue > 0 && (
              <DropdownMenuItem onClick={() => bringFxToFront(effect.id)} title={`${laterValueWords(row.laterValue)}. ${BRING_TO_FRONT_TITLE}`}>
                <ArrowUpToLine className="size-3.5" />
                Bring to front
              </DropdownMenuItem>
            )}
            <DropdownMenuItem disabled={!offer.enabled} onClick={onSave} title={offer.reason}>
              <Plus className="size-3.5" />
              Save as palette…
            </DropdownMenuItem>
            <DropdownMenuItem variant="destructive" onClick={onStop}>
              <Square className="size-3.5" />
              Stop
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </span>
    </>
  )
}

/** The bar's verbs over the selected effects: the row menu's, a one-effect verb refused over several. */
function FxVerbs({
  selected,
  library,
  palettes: templates,
  onEdit,
  onSave,
  controls,
}: {
  selected: readonly FxSheetRow[]
  library: Parameters<typeof saveAsPaletteOffer>[1]
  palettes: Parameters<typeof saveAsPaletteOffer>[2]
  onEdit: (row: FxSheetRow) => void
  onSave: (row: FxSheetRow) => void
  controls: {
    togglePause: (effect: ActiveFx) => void
    toggleBypass: (effect: ActiveFx) => void
    stop: (effect: ActiveFx) => void
  }
}) {
  const count = selected.length
  const first = selected[0]
  const offer = first != null ? saveAsPaletteOffer(first.effect, library, templates) : null
  const running = selected.filter((row) => row.effect.isRunning)
  const paused = selected.filter((row) => !row.effect.isRunning)
  const behind = selected.filter((row) => row.laterValue > 0)
  const bypassed = selected.filter((row) => row.effect.bypassed === true)
  const bypassable = selected.filter((row) => row.effect.programmerOwned && row.effect.bypassed !== true)
  return (
    <>
      <LibraryVerb
        icon={Pencil}
        label="Edit…"
        title={`Edit ${first?.effect.fxType ?? 'this FX'} in the FX editor`}
        disabledReason={oneRecordReason('Edit', 'FX', count)}
        onClick={() => onEdit(first)}
      />
      <LibraryVerb
        icon={Plus}
        label="Save as palette…"
        title="Save this FX as a palette"
        disabledReason={oneRecordReason('Save as palette', 'FX', count) ?? (offer?.enabled === false ? (offer.reason ?? 'Cannot be a palette') : null)}
        onClick={() => onSave(first)}
      />
      {paused.length === count ? (
        <LibraryVerb
          icon={Play}
          label="Resume"
          title={`Resume ${count} FX`}
          onClick={() => paused.forEach((row) => controls.togglePause(row.effect))}
        />
      ) : (
        <LibraryVerb
          icon={Pause}
          label="Pause"
          title={`Pause ${running.length} running FX`}
          onClick={() => running.forEach((row) => controls.togglePause(row.effect))}
        />
      )}
      {bypassable.length > 0 ? (
        <LibraryVerb
          icon={EyeOff}
          label="Bypass"
          title={`Bypass ${bypassable.length} FX: running, painting nothing`}
          onClick={() => bypassable.forEach((row) => controls.toggleBypass(row.effect))}
        />
      ) : bypassed.length > 0 ? (
        <LibraryVerb
          icon={EyeOff}
          label="End bypass"
          title={`End the bypass of ${bypassed.length} FX`}
          onClick={() => bypassed.forEach((row) => controls.toggleBypass(row.effect))}
        />
      ) : null}
      {behind.length > 0 && (
        <LibraryVerb
          icon={ArrowUpToLine}
          label="Bring to front"
          title={`${BRING_TO_FRONT_TITLE} — ${behind.length} FX held back by a later value`}
          onClick={() => behind.forEach((row) => bringFxToFront(row.effect.id))}
        />
      )}
      <LibraryVerb
        icon={Square}
        label="Stop"
        destructive
        title={`Stop ${count} FX`}
        onClick={() => selected.forEach((row) => controls.stop(row.effect))}
      />
    </>
  )
}

/**
 * *+ Effect*, with its own offer: the offer reads the desk selection, which moves at marquee rate,
 * and only this button has to hear it.
 */
function AddFxVerb({ projectId }: { projectId: number }) {
  const offer = useProgrammerAddFx()
  const [open, setOpen] = useState(false)
  return (
    <>
      {/* The title is on a span: a disabled button takes no hover, and the title says why it is shut. */}
      <span className="flex shrink-0" title={offer.reason}>
        <Button variant="outline" size="sm" aria-label="Add an FX" disabled={offer.disabled} onClick={() => setOpen(true)}>
          <Plus className="size-3.5" />
          <span className="hidden @[560px]:inline">FX</span>
        </Button>
      </span>
      <ProgrammerAddFxSheet projectId={projectId} open={open} offer={offer} onClose={() => setOpen(false)} />
    </>
  )
}
