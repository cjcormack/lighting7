import { type ReactNode } from 'react'
import { InlineEditField } from '@/components/InlineEditField'
import { CurveGlyph } from '@/components/CurveGlyph'
import { Button } from '@/components/ui/button'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { CUE_CURVE_OPTIONS } from '@/lib/cueUtils'
import type { EasingCurve } from '@/lib/easing'
import type { TransitionSource, TransitionTimes } from '@/api/transitionApi'
import { sourceWords, type LaneRow } from '@/lib/transition/rows'
import { parseLaneTime, type LaneFields } from '@/lib/transition/edit'
import { KIND_LABEL, secondsOf } from '@/lib/transition/transition'

/** The Transition tab's fields for the selected lanes, typed or read. */

type SettingsAt = TransitionTimes['settingsAt']
const SETTINGS_WORDS: Record<SettingsAt, string> = { START: 'At the start', HALF: 'Half way', END: 'At the end' }
const SETTINGS = Object.keys(SETTINGS_WORDS) as SettingsAt[]

const curveLabel = (curve: EasingCurve): string => CUE_CURVE_OPTIONS.find((o) => o.value === curve)?.label ?? curve
const hasSettings = (row: LaneRow) => row.kind === 'COLOUR' || row.kind === 'BEAM'

/** A lane by its full name: *Colour*, *Intensity up · Front*. */
export const laneName = (row: LaneRow): string => (row.kind == null || row.target == null ? row.label : `${KIND_LABEL[row.kind]} · ${row.label}`)

const BOX = 'flex flex-wrap items-end gap-x-4 gap-y-1 rounded-md border px-3 py-2 text-xs'

/** What [rows] all hold, or null where they differ. */
function shared<T>(rows: readonly LaneRow[], valueOf: (row: LaneRow) => T): T | null {
  const first = valueOf(rows[0])
  return rows.every((row) => valueOf(row) === first) ? first : null
}

const secondsTyped = (text: string): string => {
  const ms = parseLaneTime(text)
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
  const from = (source: 'startFrom' | 'timeFrom' | 'curveFrom' | 'settingsFrom') => shared(rows, (row) => sourceWords(row.times[source], row))
  const time = (field: 'startMs' | 'timeMs', label: string) => {
    const value = shared(rows, (row) => row.times[field])
    return (
      <InlineEditField
        value={value == null ? '' : secondsOf(value)}
        placeholder="Mixed"
        formatDisplay={(text) => (text === '' ? 'Mixed' : secondsTyped(text))}
        ariaLabel={label}
        title={value == null ? 'Seconds. A dash takes the wider lanes’.' : 'Seconds. Empty takes the wider lane’s.'}
        className="w-16 tabular-nums"
        commitOnUnmount
        holdCommit={false}
        onCommit={(text) => {
          const ms = parseLaneTime(text)
          if (ms === undefined) return false
          onSet({ [field]: ms })
        }}
      />
    )
  }
  const settingsRows = rows.filter(hasSettings)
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
  const from = (source: TransitionSource | null | undefined) => (row.kind == null ? 'its own' : sourceWords(source, row))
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
