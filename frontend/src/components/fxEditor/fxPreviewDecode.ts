import type { AttributeFamily } from '@/lib/attributeFamily'
import type { FxPreviewAnswer, FxPreviewSeries, FxPreviewWheel } from '@/store/fxPreview'

/**
 * **The preview's planes, decoded** (FX editor plan §3.2): the desk sends each series as base64, a
 * byte a sample per plane — `level`; `red`, `green`, `blue` and any bundled `white`, `amber`, `uv`;
 * `pan`, `tilt` and any `panFine`, `tiltFine` the head has — and a Steps FX's own output adds the
 * step each sample shows beside the steps' labels. Decoded once per answer into typed arrays, per
 * row, per attribute and per FX, so a redraw reads bytes and never parses. Pure.
 */

export const PREVIEW_PLANES = ['level', 'red', 'green', 'blue', 'white', 'amber', 'uv', 'pan', 'tilt', 'panFine', 'tiltFine'] as const
export type PreviewPlane = (typeof PREVIEW_PLANES)[number]

export interface DecodedSeries {
  planes: Partial<Record<PreviewPlane, Uint8Array>>
  /** Per sample, the step shown — an index into [stepLabels]. Only a Steps FX's own output. */
  steps: Int32Array | null
  stepLabels: readonly string[] | null
}

export interface DecodedFxOutput {
  /** An index into the answer's `fx`. */
  fx: number
  output: DecodedSeries
  heldBackReason: 'STOMP' | 'PROGRAMMER' | 'LATER_PAD' | 'BLIND' | 'REPLACED' | null
}

/** A wheel at one level: the slot in the beam, the slot a split shares it with, and the beam's colour. */
export interface DecodedWheelState {
  slot: string
  splitWith: string | null
  colour: { r: number; g: number; b: number } | null
}

/** A colour wheel's [DecodedAttributeRow.result] as the wheel shows it: per sample an index into [states]. */
export interface DecodedWheel {
  states: DecodedWheelState[]
  samples: Int32Array
}

export interface DecodedAttributeRow {
  /** An index into the answer's `rows`. */
  row: number
  parked: boolean
  /** One sample: what the attribute holds before the lane's FX, held across the window. */
  underneath: DecodedSeries
  result: DecodedSeries
  fx: DecodedFxOutput[]
  /** On a colour-wheel head, [result] read as slots and the beam's colour (wheel-colour-chase plan D8). */
  wheel?: DecodedWheel | null
}

export interface DecodedAttribute {
  attribute: string
  kind: string
  rows: DecodedAttributeRow[]
  /** [rows] by the answer's row index. */
  byRow: ReadonlyMap<number, DecodedAttributeRow>
  /**
   * A level's or a colour's mixed row for each fixture whose elements carry the attribute and which
   * does not, by fixture key: built once per answer ([mixRow]).
   */
  mixed: ReadonlyMap<string, DecodedAttributeRow>
}

export interface DecodedLane {
  family: AttributeFamily | null
  attributes: DecodedAttribute[]
}

export interface DecodedPreview {
  samples: number
  /** The answer's rows, which say whose element each row is. */
  rows: FxPreviewAnswer['rows']
  lanes: DecodedLane[]
}

const FAMILIES: readonly string[] = ['INTENSITY', 'COLOUR', 'POSITION', 'BEAM']

export function decodePlane(base64: string): Uint8Array {
  const binary = atob(base64)
  const bytes = new Uint8Array(binary.length)
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i)
  return bytes
}

export function decodeSeries(series: FxPreviewSeries): DecodedSeries {
  const planes: Partial<Record<PreviewPlane, Uint8Array>> = {}
  for (const name of PREVIEW_PLANES) {
    const encoded = series.planes[name]
    if (encoded != null) planes[name] = decodePlane(encoded)
  }
  return {
    planes,
    steps: series.steps != null ? Int32Array.from(series.steps) : null,
    stepLabels: series.stepLabels ?? null,
  }
}

const NO_SERIES: DecodedSeries = { planes: {}, steps: null, stepLabels: null }

/**
 * [series]' pan or tilt per sample in coarse DMX, the fine byte folded in as 1/256 of a step where the
 * head sends one: the axis as the head moves it. Undefined where the series has no such plane.
 */
export function axisSamples(series: DecodedSeries | null | undefined, axis: 'pan' | 'tilt'): ArrayLike<number> | undefined {
  const coarse = series?.planes[axis]
  if (coarse == null) return undefined
  const fine = series?.planes[axis === 'pan' ? 'panFine' : 'tiltFine']
  if (fine == null) return coarse
  const out = new Float32Array(coarse.length)
  for (let s = 0; s < coarse.length; s++) out[s] = coarse[s] + (fine[Math.min(s, fine.length - 1)] ?? 0) / 256
  return out
}

/** [axisSamples] at sample [s], the last one past its samples; null where the series has no such plane. */
export function axisAt(series: DecodedSeries | null | undefined, axis: 'pan' | 'tilt', s: number): number | null {
  const coarse = series?.planes[axis]
  if (coarse == null || coarse.length === 0) return null
  const fine = series?.planes[axis === 'pan' ? 'panFine' : 'tiltFine']
  const i = Math.min(s, coarse.length - 1)
  return coarse[i] + (fine == null || fine.length === 0 ? 0 : fine[Math.min(s, fine.length - 1)] / 256)
}

/**
 * [preview] as [fx] alone paints it — each row's own output as its result, nothing underneath, never
 * parked or held back — where what the stage holds now is not the question: a cue's FX, whose GO
 * lands on whatever is there then, or a palette's on heads the rig lacks. Where the FX holds (its
 * Runs not begun or spent, `holding` per row, inclusive) the desk fills its output with what is
 * underneath now, so those samples keep the FX's own nearest value instead. Rows it does not paint go.
 */
export function ownOutputOnly(
  preview: DecodedPreview,
  fx: number,
  holding: (row: number) => readonly (readonly number[])[] | null | undefined = () => null,
): DecodedPreview {
  const lanes = preview.lanes.flatMap((lane) => {
    const attributes = lane.attributes.flatMap((attribute) => {
      const rows = attribute.rows.flatMap((row): DecodedAttributeRow[] => {
        const own = row.fx.find((o) => o.fx === fx)
        if (own == null) return []
        const output = heldOver(own.output, holding(row.row) ?? [])
        return [{ row: row.row, parked: false, underneath: NO_SERIES, result: output, fx: [{ ...own, output, heldBackReason: null }] }]
      })
      return rows.length === 0 ? [] : [{ ...attribute, rows, byRow: new Map(rows.map((r) => [r.row, r])), mixed: mixedRows(attribute.kind, rows, preview.rows) }]
    })
    return attributes.length === 0 ? [] : [{ ...lane, attributes }]
  })
  return { ...preview, lanes }
}

/** [series] with each [ranges] span (`[from, to]`, inclusive) holding the sample before it, else the one after. */
function heldOver(series: DecodedSeries, ranges: readonly (readonly number[])[]): DecodedSeries {
  if (ranges.length === 0) return series
  const hold = <T extends Uint8Array | Int32Array>(values: T): T => {
    const out = values.slice() as T
    for (const [from, to] of ranges) {
      const source = from > 0 ? from - 1 : to + 1
      if (source < 0 || source >= out.length) continue
      for (let s = Math.max(0, from); s <= Math.min(to, out.length - 1); s++) out[s] = out[source]
    }
    return out
  }
  const planes: DecodedSeries['planes'] = {}
  for (const [name, values] of Object.entries(series.planes) as [PreviewPlane, Uint8Array][]) planes[name] = hold(values)
  return { ...series, planes, steps: series.steps == null ? null : hold(series.steps) }
}

/**
 * [series] averaged per plane and sample, rounded — a fixture's row drawn from its elements (FX
 * editor follow-ups D5). A plane is the mean of the series that carry it. Drawing, as *As seen* is
 * (P2): it reads the desk's samples and works out no FX's output.
 */
export function mixSeries(series: readonly DecodedSeries[]): DecodedSeries {
  const planes: DecodedSeries['planes'] = {}
  for (const name of PREVIEW_PLANES) {
    const carried = series.flatMap((s) => (s.planes[name] == null ? [] : [s.planes[name] as Uint8Array]))
    if (carried.length === 0) continue
    const length = Math.max(...carried.map((p) => p.length))
    const out = new Uint8Array(length)
    for (let i = 0; i < length; i++) {
      let sum = 0
      for (const p of carried) sum += p[Math.min(i, p.length - 1)]
      out[i] = Math.round(sum / carried.length)
    }
    planes[name] = out
  }
  return { planes, steps: null, stepLabels: null }
}

/** The mixed rows of an attribute's [rows]: a level or a colour, for each fixture drawn only through its elements. */
export function mixedRows(kind: string, rows: readonly DecodedAttributeRow[], answerRows: FxPreviewAnswer['rows']): ReadonlyMap<string, DecodedAttributeRow> {
  const out = new Map<string, DecodedAttributeRow>()
  // A mean of wheel levels can name a slot no head shows, so a wheel's fixture row is drawn by name only.
  if ((kind !== 'SLIDER' && kind !== 'COLOUR') || rows.some((r) => r.wheel != null)) return out
  const own = new Set<string>()
  const elements = new Map<string, DecodedAttributeRow[]>()
  for (const row of rows) {
    const answerRow = answerRows[row.row]
    if (answerRow == null) continue
    if (answerRow.element == null) own.add(answerRow.fixtureKey)
    else elements.set(answerRow.fixtureKey, [...(elements.get(answerRow.fixtureKey) ?? []), row])
  }
  for (const [fixtureKey, members] of elements) if (!own.has(fixtureKey)) out.set(fixtureKey, mixRow(members))
  return out
}

/** A fixture's mixed row from its elements' rows: each series and each FX's output averaged; no row of the answer's. */
export function mixRow(rows: readonly DecodedAttributeRow[]): DecodedAttributeRow {
  const fxIndices = [...new Set(rows.flatMap((r) => r.fx.map((o) => o.fx)))]
  return {
    row: -1,
    parked: rows.length > 0 && rows.every((r) => r.parked),
    underneath: mixSeries(rows.map((r) => r.underneath)),
    result: mixSeries(rows.map((r) => r.result)),
    fx: fxIndices.map((fx) => {
      const outputs = rows.flatMap((r) => r.fx.filter((o) => o.fx === fx))
      const reasons = new Set(outputs.map((o) => o.heldBackReason))
      return { fx, output: mixSeries(outputs.map((o) => o.output)), heldBackReason: reasons.size === 1 ? outputs[0].heldBackReason : null }
    }),
  }
}

function hexColour(hex: string | null | undefined): DecodedWheelState['colour'] {
  if (hex == null || !/^#[0-9a-f]{6}$/i.test(hex)) return null
  const n = Number.parseInt(hex.slice(1), 16)
  return { r: (n >> 16) & 255, g: (n >> 8) & 255, b: n & 255 }
}

export function decodeWheel(wheel: FxPreviewWheel | null | undefined): DecodedWheel | null {
  if (wheel == null || wheel.states.length === 0) return null
  return {
    states: wheel.states.map((state) => ({ slot: state.slot, splitWith: state.splitWith ?? null, colour: hexColour(state.preview) })),
    samples: Int32Array.from(wheel.samples),
  }
}

export function decodePreview(answer: FxPreviewAnswer): DecodedPreview {
  return {
    samples: answer.window.samples,
    rows: answer.rows,
    lanes: answer.lanes.map((lane) => ({
      family: lane.family != null && FAMILIES.includes(lane.family) ? (lane.family as AttributeFamily) : null,
      attributes: lane.attributes.map((attribute) => {
        const rows = attribute.rows.map(
          (row): DecodedAttributeRow => ({
            row: row.row,
            parked: row.parked === true,
            underneath: decodeSeries(row.underneath),
            result: decodeSeries(row.result),
            fx: row.fx.map((output) => ({
              fx: output.fx,
              output: decodeSeries(output.output),
              heldBackReason: output.heldBackReason ?? null,
            })),
            wheel: decodeWheel(row.wheel),
          }),
        )
        return {
          attribute: attribute.attribute,
          kind: attribute.kind,
          rows,
          byRow: new Map(rows.map((r) => [r.row, r])),
          mixed: mixedRows(attribute.kind, rows, answer.rows),
        }
      }),
    })),
  }
}
