import { memo, useCallback, useMemo, useRef, useState, type ReactNode } from 'react'
import { ChevronDown, ChevronRight, Crosshair, X } from 'lucide-react'
import { Slider } from '@/components/ui/slider'
import { Button } from '@/components/ui/button'
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover'
import { cn } from '@/lib/utils'
import { SWATCH_FLOOR } from '@/lib/colourMath'
import { whiteMixColour, type Rgb } from '@/lib/whiteMix'
import { CENTRE_MAX, CENTRE_MIN, clampCentre, dmxToCentre, formatCentre } from '@/lib/positionScale'
import { getProgrammerFadeMs } from '@/lib/programmerFade'
import { useChannelValue, useSettingValue, useSliderValue } from '@/hooks/useAttributeValues'
import { useColourAppearance } from '@/hooks/useColourAppearance'
import { useVirtualDimmer } from '@/hooks/useVirtualDimmer'
import { useAttributeParkStatus } from '@/hooks/useAttributeParkStatus'
import { EditorLabel } from '../editor/EditorLabel'
import { LiveJogPad, PadModeSwitch } from '../editor/StageJog'
import { usePositionPadMode } from '@/lib/positionPadMode'
import { ColourEditor } from '../editor/ColourEditor'
import { WarmthEditor, warmthReading } from '../editor/WarmthEditor'
import { SettingCell } from '../fixtures-list/cells/SettingCell'
import { fromPct, toPct } from '../editor/cellPercent'
import { RecentValues } from '../editor/RecentValues'
import {
  parseRecentPercent,
  parseRecentPosition,
  RECENT_POSITION,
  recentLevelKeyFor,
  serializeRecentPercent,
} from '../editor/recentValueSpelling'
import { useSlideEnd } from '../editor/useSlideEnd'
import { useRecordRecent } from '@/store/recentValues'
import { sheetPositionRecent } from './sheetRecents'

const noop = () => {}
import type { CellCommit } from '../fixtures-list/rowModel'
import { SheetField } from './SheetField'
import { SourceChip, sourceEdgeClass } from './SourceChip'
import { FINGER_BUTTON_CLASS, FINGER_HEIGHT_CLASS, FINGER_ROW_HEAD_CLASS, ROW_HEAD_CLASS, useFingerSized, useFixtureSheet } from './sheetContext'
import { useRowSource } from './useRowSource'
import { clearSheetRow, writePickColour, writePickVirtualDimmer, writePickWhiteMix, writeSheetLevel, writeSheetPosition } from './sheetWrites'
import { useChannelValues } from './useChannelValues'
import type { RowSource } from './rowSource'
import type { SheetRow } from './sheetRows'

/**
 * One property of the sheet (D4–D8): its name, its source chip, an × while the programmer holds it,
 * and an editor-kit control in the row's unit. A row is live while the desk is connected and is
 * read-only only offline, or while one of its channels is parked (D2).
 */
export const AttributeRow = memo(function AttributeRow({
  row,
  headKey,
  headName,
  sourceGroup,
}: {
  row: SheetRow
  headKey: string
  /** The head's name, for the stack's section line. */
  headName?: string
  /** A group sheet's one picked member: its writes carry the group (D13). */
  sourceGroup?: string
}) {
  const head = { headKey, headName: headName ?? headKey, sourceGroup }
  switch (row.kind) {
    case 'slider':
      return <SliderRow row={row} {...head} />
    case 'virtual-dimmer':
      return <VirtualDimmerRow row={row} {...head} />
    case 'setting':
      return <SettingRow row={row} {...head} />
    case 'colour':
      return <ColourRow row={row} {...head} />
    case 'white-mix':
      return <WhiteMixRow row={row} {...head} />
    case 'position':
      return <PositionRow row={row} {...head} />
  }
})

/** Which head a row is on, and the group a member's write carries. */
interface RowHead {
  headKey: string
  headName: string
  sourceGroup?: string
}

/** The frame every row shares: the edge, the name line, and the control beneath it. */
function RowFrame({
  row,
  headKey,
  headName,
  source,
  readOnly,
  parked,
  trailing,
  children,
}: {
  row: SheetRow
  headKey: string
  headName: string
  source: RowSource
  readOnly: boolean
  parked: boolean
  trailing?: ReactNode
  children: ReactNode
}) {
  const { openRowId, connected, setRecentRowId } = useFixtureSheet()
  const finger = useFingerSized()
  const name = row.label
  const engage = () => setRecentRowId?.(openKey(headKey, row))
  return (
    <div
      onPointerDownCapture={engage}
      onFocusCapture={engage}
      data-row={row.id}
      data-kind={row.kind}
      data-source={source.kind}
      data-read-only={readOnly || undefined}
      data-parked={parked || undefined}
      className={cn(
        'relative flex flex-col gap-1.5 py-[7px] pr-3 pl-4',
        "before:absolute before:top-[7px] before:bottom-[7px] before:left-0 before:w-[3px] before:rounded-r-sm before:content-['']",
        sourceEdgeClass(source),
        openRowId === openKey(headKey, row) && 'bg-primary/[0.07]',
      )}
    >
      <div className={cn('flex min-w-0 items-center gap-1.5', finger ? FINGER_ROW_HEAD_CLASS : ROW_HEAD_CLASS)}>
        <span title={name} className={cn('min-w-0 truncate text-[12.5px] font-medium', source.kind === 'base' && 'opacity-60')}>
          {name}
        </span>
        <SourceChip source={source} heads={[{ key: headKey, name: headName }]} attribute={row.keys[0]} label={name} />
        <span className="flex-1" />
        {trailing}
        {source.holds && (
          <button
            type="button"
            data-row-clear
            aria-label={`Clear your ${name.toLowerCase()}`}
            title={`Clear your ${name.toLowerCase()} — it falls to what is underneath`}
            disabled={!connected}
            onClick={() => clearSheetRow(headKey, row.keys, getProgrammerFadeMs())}
            className={cn(
              'grid size-[22px] shrink-0 place-items-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground disabled:opacity-50',
              finger && FINGER_BUTTON_CLASS,
            )}
          >
            <X className={finger ? 'size-4' : 'size-3'} />
          </button>
        )}
      </div>
      <div className={cn('flex min-w-0 items-center gap-2', source.kind === 'base' && 'opacity-60 focus-within:opacity-100 hover:opacity-100')}>
        {children}
      </div>
    </div>
  )
}

function useRowReadOnly(parked: boolean): boolean {
  const { connected } = useFixtureSheet()
  return !connected || parked
}

// ─── Slider ────────────────────────────────────────────────────────────────

function SliderRow({ row, headKey, headName, sourceGroup }: { row: Extract<SheetRow, { kind: 'slider' }> } & RowHead) {
  const { attribute } = row
  const source = useRowSource(headKey, row.keys)
  const { isAnyParked } = useAttributeParkStatus(attribute)
  const readOnly = useRowReadOnly(isAnyParked)
  const value = useSliderValue(attribute)
  const { recentRowId } = useFixtureSheet()
  return (
    <RowFrame row={row} headKey={headKey} headName={headName} source={source} readOnly={readOnly} parked={isAnyParked}>
      <LevelControl
        label={row.label}
        value={value}
        min={attribute.min}
        max={attribute.max}
        readOnly={readOnly}
        recentKey={recentLevelKeyFor(attribute)}
        showRecents={recentRowId === openKey(headKey, row)}
        // A drag follows the hand; a typed value takes the programmer fade.
        onDrag={(v) => writeSheetLevel(headKey, attribute.name, v, undefined, sourceGroup)}
        onTyped={(v) => writeSheetLevel(headKey, attribute.name, v, getProgrammerFadeMs(), sourceGroup)}
      />
    </RowFrame>
  )
}

function VirtualDimmerRow({ row, headKey, headName, sourceGroup }: { row: Extract<SheetRow, { kind: 'virtual-dimmer' }> } & RowHead) {
  const source = useRowSource(headKey, row.keys)
  const { isAnyParked } = useAttributeParkStatus(row.attribute)
  const readOnly = useRowReadOnly(isAnyParked)
  const { value, setValue } = useVirtualDimmer(row.attribute, headKey)
  // A group's member carries the group, which `useVirtualDimmer` cannot say: the pick's write is the
  // same scaling with `sourceGroup` on it.
  const write = (v: number, fadeMs?: number) =>
    sourceGroup == null
      ? setValue(v, fadeMs)
      : writePickVirtualDimmer({ kind: 'heads', keys: [headKey], sourceGroup }, [{ key: headKey, attribute: row.attribute }], v, fadeMs)
  return (
    <RowFrame row={row} headKey={headKey} headName={headName} source={source} readOnly={readOnly} parked={isAnyParked}>
      <LevelControl
        label={row.label}
        value={value}
        min={0}
        max={255}
        readOnly={readOnly}
        onDrag={(v) => write(v)}
        onTyped={(v) => write(v, getProgrammerFadeMs())}
      />
    </RowFrame>
  )
}

/**
 * A slider in bytes beside a **percent** field — the programmer grid's unit (editor-kit D13), so
 * the sheet and the grid read one number. Enter commits the field; the slider writes as it moves.
 */
export function LevelControl({
  label,
  value,
  min,
  max,
  readOnly,
  onDrag,
  onTyped,
  lowest,
  recentKey,
  showRecents = false,
  seed,
}: {
  label: string
  /** The value — over a pick of heads (D13), the highest, where the thumb sits. */
  value: number
  min: number
  max: number
  readOnly: boolean
  onDrag: (v: number) => void
  onTyped: (v: number) => void
  /**
   * Over a pick whose heads differ: the lowest, so the track draws the range between the two (the
   * group visualisers' reading) and the field says `40–80`.
   */
  lowest?: number
  /**
   * The `level:` list it records into (D17: a drag on its commit, Enter at once) — the percent the
   * grid reads for the byte. Absent or null, nothing is recorded and no band drawn.
   */
  recentKey?: string | null
  /** Draw the Recent band under the control: the row is the one last engaged. */
  showRecents?: boolean
  /** The character typed at the grid that opened the editor, for the percent field (`SheetField`). */
  seed?: string | null
}) {
  const mixed = lowest != null && lowest !== value
  const span = Math.max(1, max - min)
  const recent = useRecordRecent(recentKey ?? '')
  const slideEnd = useSlideEnd(recent.slideEnd)
  const spelling = (byte: number) => (recentKey != null ? serializeRecentPercent(toPct(byte)) : null)
  const typed = (byte: number) => {
    onTyped(byte)
    const recorded = spelling(byte)
    if (recorded != null) recent.now(recorded)
  }
  const pickRecent = (recorded: string) => {
    const pct = parseRecentPercent(recorded)
    if (pct == null) return
    onTyped(Math.max(min, Math.min(max, fromPct(pct))))
    recent.now(recorded)
  }
  const controls = (
    <>
      <Slider
        aria-label={label}
        value={[value]}
        min={min}
        max={max}
        step={1}
        disabled={readOnly}
        onValueChange={([v]) => {
          if (v === undefined) return
          onDrag(v)
          const staged = spelling(v)
          if (staged != null) recent.stage(staged)
        }}
        {...slideEnd}
        className={cn(
          'min-w-[60px] flex-1',
          // The range: the fill runs to the highest head, and the track's own colour masks it below
          // the lowest, so what is drawn is the band between the two with the thumb at its top —
          // the group visualisers' reading (HeadsGroups board, note 4).
          mixed &&
            "after:pointer-events-none after:absolute after:top-1/2 after:left-0 after:h-1.5 after:w-[var(--range-from)] after:-translate-y-1/2 after:rounded-l-full after:bg-muted after:content-[''] [&_[data-slot=slider-thumb]]:z-10",
        )}
        style={mixed ? ({ '--range-from': `${((lowest - min) / span) * 100}%` } as React.CSSProperties) : undefined}
        data-range={mixed ? `${lowest}-${value}` : undefined}
      />
      <SheetField
        label={`${label} percent`}
        unit="%"
        mixed={mixed ? `${toPct(lowest)}–${toPct(value)}` : undefined}
        // Room for `100–100` and its unit while the heads differ.
        className={mixed ? 'w-[96px]' : undefined}
        value={toPct(value)}
        min={0}
        max={100}
        disabled={readOnly}
        seed={seed}
        onEnter={(pct) => typed(Math.max(min, Math.min(max, fromPct(Math.max(0, Math.min(100, pct))))))}
      />
    </>
  )
  if (recentKey == null) return controls
  // One tree whether or not the band shows: the band appears in the press that engages the row, and
  // a changed parent would remount the slider and the field under that press.
  return (
    <div className="flex min-w-0 flex-1 flex-col gap-1.5">
      <div className="flex min-w-0 items-center gap-2">{controls}</div>
      {showRecents && <RecentValues listKey={recentKey} onPick={pickRecent} readOnly={readOnly} />}
    </div>
  )
}

// ─── Setting ───────────────────────────────────────────────────────────────

function SettingRow({ row, headKey, headName, sourceGroup }: { row: Extract<SheetRow, { kind: 'setting' }> } & RowHead) {
  const { attribute } = row
  const source = useRowSource(headKey, row.keys)
  const { isAnyParked } = useAttributeParkStatus(attribute)
  const readOnly = useRowReadOnly(isAnyParked)
  const { level, option } = useSettingValue(attribute)
  const cellValue = useMemo(() => ({ kind: 'setting' as const, isUniform: true, level, option }), [level, option])
  const resolutions = useMemo(() => [{ kind: 'setting' as const, attribute }], [attribute])
  const index = option ? attribute.options.findIndex((o) => o.name === option.name) : -1
  const onCommit = useCallback(
    (commit: CellCommit) => {
      if (commit.kind === 'setting') writeSheetLevel(headKey, attribute.name, commit.level, getProgrammerFadeMs(), sourceGroup)
    },
    [headKey, attribute.name, sourceGroup],
  )
  const noop = useCallback(() => {}, [])
  const finger = useFingerSized()
  return (
    <RowFrame row={row} headKey={headKey} headName={headName} source={source} readOnly={readOnly} parked={isAnyParked}>
      {/* The programmer grid's setting cell, type-ahead and all (D7): one list for a step on both
          surfaces. Its trigger is the row's field here. */}
      <div className={cn('flex h-7 min-w-0 flex-1 items-center rounded-md border bg-background', finger && FINGER_HEIGHT_CLASS)}>
        <SettingCell value={cellValue} resolutions={resolutions} label={row.label} disabled={readOnly} onCommit={onCommit} onBeginEdit={noop} />
      </div>
      {index >= 0 && attribute.options.length > 1 && (
        <span className="shrink-0 font-mono text-[11px] text-muted-foreground">
          {index + 1} of {attribute.options.length}
        </span>
      )}
    </RowFrame>
  )
}

// ─── Colour ────────────────────────────────────────────────────────────────

/** A row's identity for "the one open row": the row on its head, since every head has a Position. */
export function openKey(headKey: string, row: SheetRow): string {
  return `${headKey}\u0000${row.id}`
}

export function OpenToggle({ row, headKey, label }: { row: SheetRow; headKey: string; label: string }) {
  const { openRowId, setOpenRowId } = useFixtureSheet()
  const finger = useFingerSized()
  const key = openKey(headKey, row)
  const open = openRowId === key
  return (
    <button
      type="button"
      aria-expanded={open}
      aria-label={open ? `Close the ${label.toLowerCase()} editor` : `Open the ${label.toLowerCase()} editor`}
      onClick={() => setOpenRowId(open ? null : key)}
      className={cn(
        'grid size-[22px] shrink-0 place-items-center rounded-md text-muted-foreground hover:bg-accent hover:text-foreground',
        finger && FINGER_BUTTON_CLASS,
      )}
    >
      {open ? <ChevronDown className="size-3.5" /> : <ChevronRight className="size-3.5" />}
    </button>
  )
}

function ColourRow({ row, headKey, headName, sourceGroup }: { row: Extract<SheetRow, { kind: 'colour' }> } & RowHead) {
  const { attribute } = row
  const { openRowId } = useFixtureSheet()
  const open = openRowId === openKey(headKey, row)
  const source = useRowSource(headKey, row.keys)
  const { isAnyParked } = useAttributeParkStatus(attribute)
  const readOnly = useRowReadOnly(isAnyParked)
  // The swatch is how the head looks — colour × its dimmer, the old visualiser's reading — and the
  // text beside it is the value (Chris's call, session 2 review).
  const colour = useColourAppearance(attribute, row.dimmer, SWATCH_FLOOR)
  const uvLit = colour.uv !== undefined && colour.uv > 0
  // One entry for the whole colour, only the extended components the head has a channel for.
  const update = useCallback(
    (r: number, g: number, b: number, w?: number, a?: number, uv?: number) =>
      writePickColour({ kind: 'heads', keys: [headKey], sourceGroup }, [{ key: headKey, attribute }], { r, g, b, w, a, uv }),
    [headKey, attribute, sourceGroup],
  )
  const extended = [
    colour.w !== undefined && `W ${colour.w}`,
    colour.a !== undefined && `A ${colour.a}`,
    colour.uv !== undefined && `UV ${colour.uv}`,
  ].filter(Boolean)
  return (
    <RowFrame row={row} headKey={headKey} headName={headName} source={source} readOnly={readOnly} parked={isAnyParked} trailing={<OpenToggle row={row} headKey={headKey} label={row.label} />}>
      <div className="flex min-w-0 flex-1 flex-col gap-2">
        <div className="flex h-7 min-w-0 items-center gap-2 rounded-md border bg-background px-2 text-xs">
          <span
            data-testid="colour-swatch"
            className={cn('relative size-3.5 shrink-0 rounded border border-white/15', uvLit && 'ring-2 ring-purple-500/50')}
            style={{ backgroundColor: colour.appearanceCss }}
          >
            {uvLit && (
              <span
                data-testid="uv-dot"
                title={`UV: ${colour.uv}`}
                className="absolute -top-1 -right-1 size-2 rounded-full border border-background bg-purple-500"
              />
            )}
          </span>
          <span className="truncate font-mono">{colour.combinedCss}</span>
          <span className="flex-1" />
          <span className="truncate font-mono text-[11px] text-muted-foreground">
            R {colour.r} · G {colour.g} · B {colour.b}
            {extended.length > 0 && ` · ${extended.join(' · ')}`}
          </span>
        </div>
        {open && (
          // The editor kit's ColourEditor, docked in the row (D7, call 5): the picker and the typed
          // channels, no Spread or Palettes band — the sheet is one fixture.
          <fieldset disabled={readOnly} className="min-w-0" data-testid="colour-editor">
            <ColourEditor
              r={colour.r}
              g={colour.g}
              b={colour.b}
              w={colour.w}
              a={colour.a}
              uv={colour.uv}
              combinedCss={colour.combinedCss}
              hasWhiteChannel={!!attribute.whiteChannel}
              hasAmberChannel={!!attribute.amberChannel}
              hasUvChannel={!!attribute.uvChannel}
              onColourChange={update}
              channelFields
              footer={false}
              counts={false}
              readOnly={readOnly}
              open
            />
          </fieldset>
        )}
      </div>
    </RowFrame>
  )
}

// ─── Warm/cold white ───────────────────────────────────────────────────────

/**
 * A warm/cold white pair's colour (venue-visit plan D8): the colour its two channels make, read as
 * a warmth and a level, and set through `WarmthEditor` as the colour that mix makes.
 */
function WhiteMixRow({ row, headKey, headName, sourceGroup }: { row: Extract<SheetRow, { kind: 'white-mix' }> } & RowHead) {
  const { attribute } = row
  const { openRowId } = useFixtureSheet()
  const open = openRowId === openKey(headKey, row)
  const source = useRowSource(headKey, row.keys)
  const { isAnyParked } = useAttributeParkStatus(attribute)
  const readOnly = useRowReadOnly(isAnyParked)
  const refs = useMemo(() => [attribute.warmChannel, attribute.coldChannel], [attribute])
  const [warm = 0, cold = 0] = useChannelValues(refs)
  const colour = whiteMixColour(attribute, warm, cold)
  const update = useCallback(
    (next: Rgb) => writePickWhiteMix({ kind: 'heads', keys: [headKey], sourceGroup }, [{ key: headKey, attribute }], next),
    [headKey, attribute, sourceGroup],
  )
  return (
    <RowFrame row={row} headKey={headKey} headName={headName} source={source} readOnly={readOnly} parked={isAnyParked} trailing={<OpenToggle row={row} headKey={headKey} label={row.label} />}>
      <div className="flex min-w-0 flex-1 flex-col gap-2">
        <div className="flex h-7 min-w-0 items-center gap-2 rounded-md border bg-background px-2 text-xs">
          <span
            data-testid="colour-swatch"
            className="size-3.5 shrink-0 rounded border border-white/15"
            style={{ backgroundColor: `rgb(${colour.join(', ')})` }}
          />
          <span className="truncate font-mono">{warmthReading(attribute, colour)}</span>
        </div>
        {open && (
          <fieldset disabled={readOnly} className="min-w-0" data-testid="warmth-editor">
            <WarmthEditor mix={attribute} colour={colour} onColourChange={update} />
          </fieldset>
        )}
      </div>
    </RowFrame>
  )
}

// ─── Position ──────────────────────────────────────────────────────────────

/** An axis's DMX value as the operator reads it: centre-relative, `+12` / `0` / `-12` (D3). */
export function axisText(byte: number, min: number, max: number): string {
  return formatCentre(dmxToCentre(byte, { min, max }))
}

function PositionRow({ row, headKey, headName, sourceGroup }: { row: Extract<SheetRow, { kind: 'position' }> } & RowHead) {
  const { resolution, aimable } = row
  const { openRowId, aim, target } = useFixtureSheet()
  const open = openRowId === openKey(headKey, row)
  const source = useRowSource(headKey, row.keys)
  const panPark = useAttributeParkStatus(resolution.attribute ?? resolution.panAttribute!)
  const tiltPark = useAttributeParkStatus(resolution.attribute ?? resolution.tiltAttribute!)
  const parked = panPark.isAnyParked || tiltPark.isAnyParked
  const readOnly = useRowReadOnly(parked)
  const pan = useChannelValue(resolution.pan)
  const tilt = useChannelValue(resolution.tilt)

  const write = useCallback(
    (commit: Extract<CellCommit, { kind: 'position' }>, typed: boolean) =>
      writeSheetPosition(headKey, resolution, commit, typed ? getProgrammerFadeMs() : undefined, sourceGroup),
    [headKey, resolution, sourceGroup],
  )
  // A gesture's end records the pair the head holds (D17): a drag on its release, Enter at once.
  const recent = useRecordRecent(RECENT_POSITION)
  const recordingWrite = (commit: Extract<CellCommit, { kind: 'position' }>, typed: boolean) => {
    const pair = sheetPositionRecent([{ key: headKey, resolution }], commit)
    write(commit, typed)
    if (pair == null) return
    recent.stage(pair)
    if (typed) recent.flush()
  }
  const pickRecent = (value: string) => {
    const pair = parseRecentPosition(value)
    if (pair == null) return
    write({ kind: 'position', panCentre: pair.pan, tiltCentre: pair.tilt }, true)
    recent.now(value)
  }

  const padMode = usePositionPadMode()
  const jogKeys = useMemo(() => [headKey], [headKey])
  const jogGroups = useMemo(() => (sourceGroup != null ? [sourceGroup] : undefined), [sourceGroup])

  const panNorm = (pan - resolution.panMin) / Math.max(1, resolution.panMax - resolution.panMin)
  const tiltNorm = (tilt - resolution.tiltMin) / Math.max(1, resolution.tiltMax - resolution.tiltMin)

  const aimButton =
    // Aim is the fixture's (`StageAimControls` over its key), so only the fixture's own Position row
    // offers it — a head's row would aim the whole fixture.
    aim != null && aimable && target.type === 'fixture' && headKey === target.fixture.key ? (
      <Popover>
        <PopoverTrigger asChild>
          <Button variant="outline" size="sm" className="h-6 gap-1 px-2 text-[11px]" disabled={readOnly}>
            <Crosshair className="size-3" />
            Aim…
          </Button>
        </PopoverTrigger>
        <PopoverContent align="end" className="w-80" data-testid="aim-popover">
          {aim}
        </PopoverContent>
      </Popover>
    ) : null

  return (
    <RowFrame row={row} headKey={headKey} headName={headName} source={source} readOnly={readOnly} parked={parked} trailing={<OpenToggle row={row} headKey={headKey} label={row.label} />}>
      <div className="flex min-w-0 flex-1 flex-col gap-2">
        {open && (
          <div className="flex justify-end">
            <PadModeSwitch mode={padMode} />
          </div>
        )}
        <div className="flex min-w-0 items-start gap-2">
          {padMode === 'STAGE' ? (
            <LiveJogPad keys={jogKeys} groups={jogGroups} size={open ? JOG_OPEN_SIZE : 64} readOnly={readOnly ? READ_ONLY_JOG : null} />
          ) : (
            <PositionPad
              size={open ? 120 : 64}
              pan={panNorm}
              tilt={tiltNorm}
              readOnly={readOnly}
              onRelease={recent.flush}
              onMove={(x, y) =>
                recordingWrite(
                  {
                    kind: 'position',
                    pan: Math.round(resolution.panMin + x * (resolution.panMax - resolution.panMin)),
                    tilt: Math.round(resolution.tiltMin + y * (resolution.tiltMax - resolution.tiltMin)),
                  },
                  false,
                )
              }
            />
          )}
          {open ? (
            <div className="flex min-w-0 flex-1 flex-col gap-1.5">
              <AxisControl
                label="Pan"
                byte={pan}
                min={resolution.panMin}
                max={resolution.panMax}
                readOnly={readOnly}
                onCommit={recordingWrite}
                onSlideEnd={recent.slideEnd}
                axis="pan"
              />
              <AxisControl
                label="Tilt"
                byte={tilt}
                min={resolution.tiltMin}
                max={resolution.tiltMax}
                readOnly={readOnly}
                onCommit={recordingWrite}
                onSlideEnd={recent.slideEnd}
                axis="tilt"
              />
            </div>
          ) : (
            <div className="flex min-w-0 flex-1 flex-col gap-0.5 pt-1 font-mono text-xs">
              <span>
                <span className="mr-1.5 text-[9px] font-bold tracking-wider text-muted-foreground uppercase">Pan</span>
                {axisText(pan, resolution.panMin, resolution.panMax)}
              </span>
              <span>
                <span className="mr-1.5 text-[9px] font-bold tracking-wider text-muted-foreground uppercase">Tilt</span>
                {axisText(tilt, resolution.tiltMin, resolution.tiltMax)}
              </span>
            </div>
          )}
        </div>
        {open && <RecentValues listKey={RECENT_POSITION} onPick={pickRecent} readOnly={readOnly} />}
        {aimButton && <div className="flex justify-end">{aimButton}</div>}
      </div>
    </RowFrame>
  )
}

export function AxisControl({
  label,
  axis,
  byte,
  min,
  max,
  readOnly,
  onCommit,
  onSlideEnd,
}: {
  label: string
  axis: 'pan' | 'tilt'
  /** The axis's DMX value, and its DMX range. */
  byte: number
  min: number
  max: number
  readOnly: boolean
  onCommit: (commit: Extract<CellCommit, { kind: 'position' }>, typed: boolean) => void
  /** The slider let go (`useSlideEnd`). */
  onSlideEnd?: () => void
}) {
  const slideEnd = useSlideEnd(onSlideEnd ?? noop)
  // Centre-relative on every head (venue-visit plan D3, the grid's PositionCell rule): the slider
  // and the field both run -128..127 with 0 at the centre of travel, and the commit is resolved to
  // this head's own byte by `clampCommitToResolution`.
  const range = { min, max }
  const value = dmxToCentre(byte, range)
  const key = axis === 'pan' ? 'panCentre' : 'tiltCentre'
  return (
    <div className="flex min-w-0 items-center gap-2">
      <EditorLabel className="w-7 shrink-0">{label}</EditorLabel>
      <Slider
        aria-label={label}
        value={[value]}
        min={CENTRE_MIN}
        max={CENTRE_MAX}
        step={1}
        disabled={readOnly}
        onValueChange={([v]) => v !== undefined && onCommit({ kind: 'position', [key]: v }, false)}
        {...slideEnd}
        className="min-w-[40px] flex-1"
      />
      <SheetField
        label={`${label} value`}
        value={value}
        min={CENTRE_MIN}
        max={CENTRE_MAX}
        disabled={readOnly}
        onEnter={(n) => onCommit({ kind: 'position', [key]: clampCentre(n) }, true)}
      />
    </div>
  )
}

/** The jog pad's side in an open row: its edge labels take the rest of the XY pad's room. */
export const JOG_OPEN_SIZE = 100

/** A read-only row's jog refusal: the pad is inert for the reason the row is. */
export const READ_ONLY_JOG = 'Read-only — the desk is offline, or this position is parked'

/** The XY pad: a press or a drag writes both axes in one `setPosition`. */
export function PositionPad({
  size,
  pan,
  tilt,
  readOnly,
  onMove,
  onRelease,
}: {
  size: number
  pan: number
  tilt: number
  readOnly: boolean
  onMove: (x: number, y: number) => void
  /** A press let go. */
  onRelease?: () => void
}) {
  const ref = useRef<HTMLDivElement>(null)
  const [dragging, setDragging] = useState(false)
  const at = (e: React.PointerEvent) => {
    const rect = ref.current?.getBoundingClientRect()
    if (!rect || rect.width === 0) return
    onMove(
      Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width)),
      Math.max(0, Math.min(1, (e.clientY - rect.top) / rect.height)),
    )
  }
  return (
    <div
      ref={ref}
      role="presentation"
      data-testid="position-pad"
      className={cn(
        'relative shrink-0 touch-none rounded-md border bg-background',
        'bg-[linear-gradient(var(--color-border)_1px,transparent_1px),linear-gradient(90deg,var(--color-border)_1px,transparent_1px)] bg-[size:25%_25%]',
        !readOnly && 'cursor-crosshair',
      )}
      style={{ width: size, height: size }}
      onPointerDown={(e) => {
        if (readOnly) return
        e.currentTarget.setPointerCapture?.(e.pointerId)
        setDragging(true)
        at(e)
      }}
      onPointerMove={(e) => dragging && at(e)}
      onPointerUp={() => {
        if (dragging) onRelease?.()
        setDragging(false)
      }}
      onPointerCancel={() => {
        if (dragging) onRelease?.()
        setDragging(false)
      }}
    >
      <span
        className="absolute size-2.5 -translate-x-1/2 -translate-y-1/2 rounded-full bg-white shadow-[0_0_0_2px_var(--color-primary)]"
        // Inset by the dot's radius, so a head at an end of its travel is drawn inside the pad.
        style={{
          left: `calc(5px + (100% - 10px) * ${Math.max(0, Math.min(1, pan))})`,
          top: `calc(5px + (100% - 10px) * ${Math.max(0, Math.min(1, tilt))})`,
        }}
      />
    </div>
  )
}
