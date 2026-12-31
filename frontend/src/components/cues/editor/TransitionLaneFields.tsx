import { type ReactNode } from 'react'
import { InlineEditField } from '@/components/InlineEditField'
import { CurveGlyph } from '@/components/CurveGlyph'
import { Button } from '@/components/ui/button'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { parseExtendedColour } from '@/components/fx/colourUtils'
import { CUE_CURVE_OPTIONS } from '@/lib/cueUtils'
import type { EasingCurve } from '@/lib/easing'
import type { TransitionSource, TransitionTimes } from '@/api/transitionApi'
import { ORDER_OPTIONS, orderLabel } from '@/lib/orderLabels'
import { COLOUR_PATH_WORDS, COLOUR_PATHS, pathGradient, type ColourPath } from '@/lib/transition/colourPath'
import { sourceWords, type LaneRow } from '@/lib/transition/rows'
import { parseLaneTime, parsePerHead, type LaneFields } from '@/lib/transition/edit'
import { KIND_LABEL, secondsOf } from '@/lib/transition/transition'

/** The Transition tab's fields for the selected lanes, typed or read. */

type SettingsAt = TransitionTimes['settingsAt']
const SETTINGS_WORDS: Record<SettingsAt, string> = { START: 'At the start', HALF: 'Half way', END: 'At the end' }
const SETTINGS = Object.keys(SETTINGS_WORDS) as SettingsAt[]

/** Those that give each head one start of its own. */
const ORDERS = ORDER_OPTIONS.filter((order) => order !== 'PING_PONG' && order !== 'UNIFIED')

const curveLabel = (curve: EasingCurve): string => CUE_CURVE_OPTIONS.find((o) => o.value === curve)?.label ?? curve
const hasSettings = (row: LaneRow) => row.kind === 'COLOUR' || row.kind === 'BEAM'
const hasHeads = (row: LaneRow) => row.kind !== 'FX_IN' && row.kind !== 'FX_OUT'

/** A lane by its full name: *Colour*, *Intensity up · Front*. */
export const laneName = (row: LaneRow): string => (row.kind == null || row.target == null ? row.label : `${KIND_LABEL[row.kind]} · ${row.label}`)

const BOX = 'flex flex-wrap items-end gap-x-4 gap-y-1 rounded-md border px-3 py-2 text-xs'

/** What [rows] all hold, or null where they differ. */
function shared<T>(rows: readonly LaneRow[], valueOf: (row: LaneRow) => T): T | null {
  const first = valueOf(rows[0])
  return rows.every((row) => valueOf(row) === first) ? first : null
}

/** The two colours a path is drawn between: the first [rows] have, else two it takes a long way round from. */
function endsOfPath(rows: readonly LaneRow[]): readonly [string, string] {
  for (const { changes } of rows) {
    const path = changes.find((change) => change.paths?.length)?.paths?.[0]
    if (path != null) return [parseExtendedColour(path[0]).hex, parseExtendedColour(path[path.length - 1]).hex]
  }
  return ['#0000ff', '#ff8000']
}

function PathPicture({ path, ends: [from, to] }: { path: ColourPath; ends: readonly [string, string] }) {
  return <i aria-hidden data-colour-path={path} className="h-3 w-12 shrink-0 rounded-[2px] border border-black/20 dark:border-white/20" style={{ background: pathGradient(from, to, path) }} />
}

const secondsTyped = (text: string, parse: typeof parseLaneTime): string => {
  const ms = parse(text)
  return ms == null ? text : secondsOf(ms)
}

export function TransitionLaneFields({
  rows,
  clearable,
  onSet,
  onClear,
}: {
  /** The selected lanes that can be edited, at least one. */
  rows: readonly LaneRow[]
  /** One of them has a lane of its own to take away. */
  clearable: boolean
  onSet: (fields: LaneFields) => void
  onClear: () => void
}) {
  const from = (source: 'startFrom' | 'timeFrom' | 'curveFrom' | 'settingsFrom' | 'perHeadFrom' | 'orderFrom' | 'pathFrom') => shared(rows, (row) => sourceWords(row.times[source], row))
  const time = (field: 'startMs' | 'timeMs' | 'perHeadMs', label: string, parse = parseLaneTime) => {
    const value = shared(rows, (row) => row.times[field])
    return (
      <InlineEditField
        value={value == null ? '' : secondsOf(value)}
        placeholder="Mixed"
        formatDisplay={(text) => (text === '' ? 'Mixed' : secondsTyped(text, parse))}
        ariaLabel={label}
        title={value == null ? 'Seconds. A dash takes the wider lanes’.' : 'Seconds. Empty takes the wider lane’s.'}
        className="w-16 tabular-nums"
        commitOnUnmount
        holdCommit={false}
        onCommit={(text) => {
          const ms = parse(text)
          if (ms === undefined) return false
          onSet({ [field]: ms })
        }}
      />
    )
  }
  const settingsRows = rows.filter(hasSettings)
  const rolls = rows.some((row) => row.times.perHeadMs > 0)
  const ends = endsOfPath(rows)
  return (
    <div className={BOX} data-lane-fields={rows.length === 1 ? rows[0].id : rows.length}>
      <Field label="Lane" from={null}>
        <span className="py-1">{rows.length === 1 ? laneName(rows[0]) : `${rows.length} lanes`}</span>
      </Field>
      <Field label="Start" from={from('startFrom')}>
        {time('startMs', 'Lane start')}
      </Field>
      <Field label="Time" from={from('timeFrom')}>
        {time('timeMs', 'Lane time')}
      </Field>
      <Field label="Curve" from={from('curveFrom')}>
        <Select value={shared(rows, (row) => row.times.curve) ?? ''} onValueChange={(curve) => onSet({ curve: curve as EasingCurve })}>
          <SelectTrigger size="sm" aria-label="Lane curve" className="h-7 w-[9.25rem] text-xs data-[size=sm]:h-7">
            <SelectValue placeholder="Mixed" />
          </SelectTrigger>
          <SelectContent>
            {CUE_CURVE_OPTIONS.map((o) => (
              <SelectItem key={o.value} value={o.value}>
                <CurveGlyph curve={o.value} />
                {o.label}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      {settingsRows.length === rows.length && (
        <Field label="Settings change" from={from('settingsFrom')}>
          <Select value={shared(rows, (row) => row.times.settingsAt) ?? ''} onValueChange={(at) => onSet({ settingsAt: at as SettingsAt })}>
            <SelectTrigger size="sm" aria-label="Lane settings change" className="h-7 text-xs data-[size=sm]:h-7">
              <SelectValue placeholder="Mixed" />
            </SelectTrigger>
            <SelectContent>
              {SETTINGS.map((at) => (
                <SelectItem key={at} value={at}>
                  {SETTINGS_WORDS[at]}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
      )}
      {rows.every(hasHeads) && (
        <>
          <Field label="Each head later by" from={from('perHeadFrom')}>
            {time('perHeadMs', 'Each head later by', parsePerHead)}
          </Field>
          <Field label="Order" from={from('orderFrom')}>
            <Select value={shared(rows, (row) => row.times.order) ?? ''} onValueChange={(order) => onSet({ order })} disabled={!rolls}>
              <SelectTrigger size="sm" aria-label="Lane order" title={rolls ? undefined : 'Every head starts together: say how much later each one is first'} className="h-7 text-xs data-[size=sm]:h-7">
                <SelectValue placeholder="Mixed" />
              </SelectTrigger>
              <SelectContent>
                {ORDERS.map((order) => (
                  <SelectItem key={order} value={order}>
                    {orderLabel(order)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
        </>
      )}
      {rows.every((row) => row.kind === 'COLOUR') && (
        <Field label="Colour path" from={from('pathFrom')}>
          <Select value={shared(rows, (row) => row.times.colourPath) ?? ''} onValueChange={(path) => onSet({ colourPath: path as ColourPath })}>
            <SelectTrigger size="sm" aria-label="Lane colour path" className="h-7 text-xs data-[size=sm]:h-7">
              <SelectValue placeholder="Mixed" />
            </SelectTrigger>
            <SelectContent>
              {COLOUR_PATHS.map((path) => (
                <SelectItem key={path} value={path}>
                  <PathPicture path={path} ends={ends} />
                  {COLOUR_PATH_WORDS[path]}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
      )}
      <Button
        type="button"
        variant="outline"
        size="sm"
        className="ml-auto h-7 text-xs"
        disabled={!clearable}
        title={clearable ? 'Take this timing away, so the lane goes by the wider one, else the cue (Delete)' : 'Nothing is set here: it goes by a wider lane, or by the cue'}
        onClick={onClear}
      >
        Use the cue’s
      </Button>
    </div>
  )
}

/** A lane's times to read, and where each comes from. [onRefused] is a press on one that may not be edited. */
export function LaneReadOut({ row, reason, onRefused }: { row: LaneRow; reason?: string; onRefused?: () => void }) {
  const { times } = row
  const from = (source: TransitionSource | null | undefined) => (row.throughout ? 'the whole transition' : row.kind == null ? 'its own' : sourceWords(source, row))
  const value = (children: ReactNode) =>
    onRefused == null ? (
      children
    ) : (
      <button type="button" title={reason} onClick={onRefused} className="flex items-center gap-1 rounded-sm outline-none focus-visible:ring-1 focus-visible:ring-ring">
        {children}
      </button>
    )
  return (
    <div className={BOX} data-lane-readout={row.id}>
      <Field label="Lane" from={null}>
        {laneName(row)}
      </Field>
      <Field label="Start" from={from(times.startFrom)}>
        {value(secondsOf(times.startMs))}
      </Field>
      <Field label="Time" from={from(times.timeFrom)}>
        {value(secondsOf(times.timeMs))}
      </Field>
      {row.kind != null && (
        <Field label="Curve" from={from(times.curveFrom)}>
          {value(
            <>
              <CurveGlyph curve={times.curve} />
              {curveLabel(times.curve)}
            </>,
          )}
        </Field>
      )}
      {hasSettings(row) && (
        <Field label="Settings change" from={from(times.settingsFrom)}>
          {value(SETTINGS_WORDS[times.settingsAt])}
        </Field>
      )}
      {row.kind != null && times.perHeadMs > 0 && (
        <>
          <Field label="Each head later by" from={from(times.perHeadFrom)}>
            {value(secondsOf(times.perHeadMs))}
          </Field>
          <Field label="Order" from={from(times.orderFrom)}>
            {value(orderLabel(times.order))}
          </Field>
        </>
      )}
      {row.kind === 'COLOUR' && (
        <Field label="Colour path" from={from(times.pathFrom)}>
          {value(
            <>
              <PathPicture path={times.colourPath} ends={endsOfPath([row])} />
              {COLOUR_PATH_WORDS[times.colourPath]}
            </>,
          )}
        </Field>
      )}
    </div>
  )
}

function Field({ label, from, children }: { label: string; from: string | null; children: ReactNode }) {
  return (
    <div>
      <div className="text-[10px] text-muted-foreground">
        {label}
        {from != null && ` · ${from}`}
      </div>
      <div className="flex items-center gap-1 font-medium">{children}</div>
    </div>
  )
}
