import { canonicalCueNumber, cueNumberValue } from './cueNumber'

/**
 * Where numbers put cues, and the numbers cues without one take: the desk's working-out
 * (`routes/cueNumbering.kt`), so a stack edit is drawn before the desk answers. The two share
 * `src/test/resources/cueStack/edits.fixture.json`.
 */

type MaybeNumber = string | null | undefined

/** Four decimal places, as whole numbers. */
const UNITS = 10_000
/** The lowest number above every cue number. */
const CEILING = 10_000 * UNITS

function unitsOf(number: MaybeNumber): number | null {
  const value = number ? cueNumberValue(number) : null
  return value == null ? null : Math.round(value * UNITS)
}

function format(units: number): string {
  return canonicalCueNumber(`${Math.floor(units / UNITS)}.${String(units % UNITS).padStart(4, '0')}`)!
}

/** [entries] with the numbered ones sorted among the places numbered ones hold; the rest stay. */
export function numericCueOrder<T>(entries: readonly T[], numberOf: (entry: T) => MaybeNumber): T[] {
  const numbered = entries.flatMap((entry, index) => {
    const value = unitsOf(numberOf(entry))
    return value == null ? [] : [{ index, value }]
  })
  const result = [...entries]
  const sorted = [...numbered].sort((a, b) => a.value - b.value)
  sorted.forEach(({ index }, i) => {
    result[numbered[i].index] = entries[index]
  })
  return result
}

/**
 * Where a cue numbered [number] belongs in [numbers] (its own not among them): after the last one below
 * it, else before the first numbered. Null where none is numbered.
 */
export function positionForNumber(numbers: readonly MaybeNumber[], number: string): number | null {
  const value = unitsOf(number)
  if (value == null) return null
  const values = numbers.map(unitsOf)
  const below = values.findLastIndex((v) => v != null && v < value)
  if (below >= 0) return below + 1
  const first = values.findIndex((v) => v != null)
  return first < 0 ? null : first
}

/** The numbered neighbours a number reads out of order against. */
export interface OutOfOrderNeighbours {
  previous: string | null
  next: string | null
}

/** The nearest numbers either side of [index] in [numbers] that [number], there, reads out of order against, or null. */
export function outOfOrderAt(numbers: readonly MaybeNumber[], index: number, number: string): OutOfOrderNeighbours | null {
  const value = unitsOf(number)
  if (value == null) return null
  const numbered = (n: MaybeNumber) => unitsOf(n) != null
  const before = numbers.slice(0, index).findLast(numbered)
  const after = numbers.slice(index + 1).find(numbered)
  const previous = before != null && unitsOf(before)! >= value ? before : null
  const next = after != null && unitsOf(after)! <= value ? after : null
  return previous == null && next == null ? null : { previous, next }
}

/**
 * The number of each cue without a typed one, null where none fits. [typed] is the stack's cues in
 * order, each its typed number or null; `computeAutoCueNumbers` on the desk says the rules.
 */
export function autoCueNumbers(typed: readonly MaybeNumber[]): (string | null)[] {
  const values = typed.map(unitsOf)
  const taken = new Set(typed.flatMap((n) => (n ? [canonicalCueNumber(n) ?? n.toLowerCase()] : [])))
  const inPlace = typed.map(() => false)
  let leadsFromOne = true
  let last: number | null = null
  values.forEach((value, index) => {
    if (value == null) return
    if (last != null) inPlace[index] = value > last
    else {
      const fits = (from: number) => freeWholes(from, value, taken, index).length === index
      leadsFromOne = fits(1)
      inPlace[index] = leadsFromOne || fits(0)
    }
    if (inPlace[index]) last = value
  })

  const labels: (string | null)[] = typed.map(() => null)
  let index = 0
  let anchor: number | null = null
  while (index < typed.length) {
    if (inPlace[index]) {
      anchor = values[index++]
      continue
    }
    let end = index
    while (end < typed.length && !inPlace[end]) end++
    const boundary = end < typed.length ? values[end] : null
    if (typed.slice(index, end).some((n) => !n)) {
      runLabels(anchor, boundary, end - index, taken, anchor != null || leadsFromOne).forEach((label, i) => {
        if (!typed[index + i]) labels[index + i] = label
      })
    }
    index = end
  }
  return labels
}

/** At most [count] whole numbers below [limit] that [taken] does not hold, from [from] up, or down to 0. */
function freeWholes(from: number, limit: number, taken: ReadonlySet<string>, count: number, down = false): number[] {
  const free: number[] = []
  for (let n = from; free.length < count && (down ? n >= 0 : n * UNITS < limit); n += down ? -1 : 1) {
    if (n * UNITS < limit && !taken.has(String(n))) free.push(n)
  }
  return free
}

function runLabels(anchor: number | null, boundary: number | null, count: number, taken: ReadonlySet<string>, countUp: boolean): string[] {
  const limit = boundary ?? CEILING
  const wholes =
    countUp || boundary == null
      ? freeWholes(anchor == null ? 1 : Math.floor(anchor / UNITS) + 1, limit, taken, count)
      : freeWholes(Math.ceil(boundary / UNITS) - 1, limit, taken, count, true).reverse()
  if (wholes.length === count) return wholes.map(String)
  if (wholes.length > 0) {
    const rest = decimalLabels(wholes.at(-1)! * UNITS, limit, count - wholes.length, taken)
    if (rest.length > 0) return [...wholes.map(String), ...rest]
  }
  return decimalLabels(anchor ?? 0, limit, count, taken)
}

/** [count] free numbers spaced evenly between [low] and [high], in the fewest places that fit; none where four cannot. */
function decimalLabels(low: number, high: number, count: number, taken: ReadonlySet<string>): string[] {
  if (high <= low) return []
  const { step, scale } = divide(high - low, count + 1)
  const one = 10n ** BigInt(scale)
  const ideal = Array.from({ length: count }, (_, i) => BigInt(low) * one + step * BigInt(i + 1))
  for (const exact of [true, false]) {
    for (let places = 1; places <= 4; places++) {
      const unit = 10n ** BigInt(4 - places)
      const rounded = ideal.map((n) => ((n + (unit * one) / 2n) / (unit * one)) * unit)
      if (exact && rounded.some((n, i) => n * one !== ideal[i])) continue
      const units = rounded.map(Number)
      const usable = units[0] > low && units[count - 1] < high && units.every((n, i) => (i === 0 || units[i - 1] < n) && !taken.has(format(n)))
      if (usable) return units.map(format)
    }
  }
  return []
}

/** [value] / [by] to the desk's 16 significant digits, half to even: `step` over 10^`scale`. */
function divide(value: number, by: number): { step: bigint; scale: number } {
  const whole = BigInt(value)
  const divisor = BigInt(by)
  let scale = 0
  while (whole * 10n ** BigInt(scale) < divisor * 10n ** 15n) scale++
  const scaled = whole * 10n ** BigInt(scale)
  const step = scaled / divisor
  const twice = (scaled % divisor) * 2n
  return { step: twice > divisor || (twice === divisor && step % 2n === 1n) ? step + 1n : step, scale }
}
