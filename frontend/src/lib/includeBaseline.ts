import type { ProgrammerEntry } from '@/api/programmerWsApi'

/** What the programmer held at one moment: `programmerKey` → the palette it references, else its value. */
export type ValueSnapshot = ReadonlyMap<string, string>

/**
 * Flatten the programmer's entry map down to just what a diff cares about. A value a layer holds
 * is left out: Update writes the layer, never its values as rows, so the layer is counted once, by
 * the desk ([withLayerChanges]).
 *
 * A palette reference stands for its entry whatever it resolves to, as the desk's Update compares
 * (`RecordEntry.sameAs`): a palette pressed over the literal it resolves to is a change.
 */
export function snapshotEntries(entries: ReadonlyMap<string, ProgrammerEntry>): ValueSnapshot {
  const out = new Map<string, string>()
  for (const [key, entry] of entries) {
    if (entry.owner === 'layers') continue
    out.set(key, entry.reference ? `palette:${entry.reference.paletteUuid}` : entry.value)
  }
  return out
}

/**
 * How many values have moved since Include, or `null` if this tab cannot say.
 *
 * **`null` is not `0`, and the difference is the whole point.** The server owns the real answer —
 * `POST /programmer/update` writes only what changed since Include — and there is no client-side
 * field carrying it: `ProgrammerSummary` has `entryCount` (how much the programmer holds, not how
 * much of it is new), and `ProgrammerEntry.touched` means "an operator set this" rather than
 * "changed since Include", so an Included cue's own values are touched too.
 *
 * So this diffs against a snapshot taken when Include fired. That works for the normal flow and
 * fails honestly outside it: reload the page, or open a second tab, and there is no baseline. The
 * caller must then render **no change badge at all** and leave Update enabled — never "in sync",
 * which would be a claim this cannot support and would cost an operator a cue.
 *
 * Two further limits, both acceptable and neither hideable: another tab's edits count as yours
 * (the programmer is shared — single-author programming is the standing tradeoff), and this counts
 * *entries*, not the properties the server will ultimately write.
 */
export function diffAgainstBaseline(
  baseline: ValueSnapshot | null,
  current: ValueSnapshot,
): number | null {
  if (baseline == null) return null

  let changed = 0
  for (const [key, value] of current) {
    if (baseline.get(key) !== value) changed++
  }
  for (const key of baseline.keys()) {
    if (!current.has(key)) changed++
  }
  return changed
}

/**
 * [values] (from [diffAgainstBaseline]) with the held scenery Update would write added
 * (scenery-programmer plan session 3). The scenery half is the desk's own count —
 * `programmer.sceneryState`'s `changedSinceInclude` — because the include target and the scenery
 * frame arrive on two streams nothing orders, so a snapshot taken here at the include transition
 * could land on either side of the overlay's Include. **`null` stays `null`**: a tab that cannot
 * count the values cannot claim the total either; an absent scenery count (an older desk, or no
 * baseline yet) adds nothing.
 */
export function withSceneryChanges(values: number | null, scenery: number | undefined): number | null {
  if (values == null) return null
  return values + (scenery ?? 0)
}

/**
 * [values] with the held tempos the included cue does not say added (fx-speed plan D10) — the desk's
 * count, `programmer.tempoState`'s `changedSinceInclude`, for [withSceneryChanges]' reason.
 * **`null` stays `null`**; an absent count adds nothing.
 */
export function withTempoChanges(values: number | null, tempo: number | undefined): number | null {
  if (values == null) return null
  return values + (tempo ?? 0)
}

/**
 * [values] with the layers Update would write into the included cue added — the desk's count
 * (`layersChangedSinceInclude` on the programmer's frames), for the reason [withSceneryChanges] takes
 * the desk's: a Look of scenery alone adds a layer and no value.
 * **`null` stays `null`**; an absent count (an older desk) adds nothing.
 */
export function withLayerChanges(values: number | null, layers: number | undefined): number | null {
  if (values == null) return null
  return values + (layers ?? 0)
}
