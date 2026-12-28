// Percentiles, windows and the desk's histograms, read the way the report gives them.

/** The nearest-rank percentile of `xs` (0–100), or null for none. */
export function percentile(xs, p) {
  if (!xs.length) return null
  const s = [...xs].sort((a, b) => a - b)
  const rank = Math.max(1, Math.ceil((p / 100) * s.length))
  return s[rank - 1]
}

/** p50, p95 and the worst of a list of milliseconds, with how many there were. */
export function summarise(xs) {
  return { n: xs.length, p50: percentile(xs, 50), p95: percentile(xs, 95), worst: xs.length ? Math.max(...xs) : null }
}

/** How many of `xs` are within `limit`, as a fraction. */
export function within(xs, limit) {
  return xs.length ? xs.filter((x) => x <= limit).length / xs.length : null
}

/** Samples `{at, ms}` (at in ms from the run's start) grouped into windows of `windowMs`, each summarised. */
export function windows(samples, windowMs) {
  const byWindow = new Map()
  for (const { at, ms } of samples) {
    const w = Math.floor(at / windowMs)
    if (!byWindow.has(w)) byWindow.set(w, [])
    byWindow.get(w).push(ms)
  }
  return [...byWindow.entries()].sort(([a], [b]) => a - b).map(([w, xs]) => ({ fromMs: w * windowMs, ...summarise(xs) }))
}

/**
 * What a desk histogram (`LatencyHistogramSnapshot`) recorded between two reads, in ms: the count and
 * p50, p95 and p99 read off the bucket deltas (each the upper bound of its log2 bucket, so accurate
 * to the bucket), and the worst. The worst is exact when the histogram's max rose in between, and
 * otherwise the top bucket's bound, marked `worstApprox`.
 */
export function histogramDelta(before, after) {
  if (!after) return null
  const prior = before?.buckets ?? []
  const deltas = after.buckets.map((b, i) => ({ upper: b.upperBoundNanos, n: Math.max(0, b.count - (prior[i]?.count ?? 0)) }))
  const count = deltas.reduce((sum, d) => sum + d.n, 0)
  if (count === 0) return { count: 0 }
  const at = (p) => {
    const rank = Math.max(1, Math.ceil((p / 100) * count))
    let seen = 0
    for (const d of deltas) {
      seen += d.n
      if (seen >= rank) return Math.min(d.upper, after.maxNanos) / 1e6
    }
    return after.maxNanos / 1e6
  }
  const rose = after.maxNanos > (before?.maxNanos ?? 0)
  const top = [...deltas].reverse().find((d) => d.n > 0)
  return {
    count,
    p50: at(50),
    p95: at(95),
    p99: at(99),
    worst: rose ? after.maxNanos / 1e6 : Math.min(top.upper, after.maxNanos) / 1e6,
    worstApprox: !rose,
  }
}

/** Every histogram the two desk reads share, as [histogramDelta]s, leaving out those that recorded nothing. */
export function deskDelta(before, after) {
  const out = {}
  for (const [name, h] of Object.entries(after?.histograms ?? {})) {
    const d = histogramDelta(before?.histograms?.[name], h)
    if (d?.count) out[name] = d
  }
  const counts = {}
  for (const [name, n] of Object.entries(after?.counts ?? {})) counts[name] = n - (before?.counts?.[name] ?? 0)
  if (Object.keys(counts).length) out.counts = counts
  return out
}

/**
 * The light times in a recorded capture. Changes are `{at, key, value}`, in order of arrival: a frame
 * whose value on a watched channel (`key`, `universe:channel`) differs from the one before it on that
 * channel, `at` in ns. For each press `{id, at, key}`, the first change on its channel after it, in ms;
 * `null` when none came within `timeoutMs`.
 */
export function lightTimes(presses, changes, timeoutMs = 3000) {
  return presses.map((press) => {
    const next = changes.find((c) => c.key === press.key && c.at > press.at)
    const ms = next ? (next.at - press.at) / 1e6 : null
    return { id: press.id, ms: ms !== null && ms <= timeoutMs ? ms : null }
  })
}
