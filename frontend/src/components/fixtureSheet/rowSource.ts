import { isHeldBack } from '@/lib/heldBack'
import { isReleasableOwner, type ProgrammerKeyState } from '@/api/programmerWsApi'
import type { ActiveFx } from '@/store/fixtureFx'
import { fxNames } from '@/lib/fxTargets'

/**
 * Who is driving a sheet row (fixture-fx-sheets plan D4): the programmer grid's ownership
 * vocabulary — park, programmer, effect, cue, and nothing (*Base*) — with the name of the thing.
 */
export type RowSourceKind = 'parked' | 'programmer' | 'fx' | 'cue' | 'base'

export interface RowSource {
  kind: RowSourceKind
  /** The chip's words: *Programmer*, *Pulse · ¼ · M2*, *Q12 · Night*, *Move in dark · Q12*, *Parked*, *Base*. */
  label: string
  /** The effect on stage, for an `fx` row. */
  effect?: ActiveFx
  /** The programmer holds an entry on one of the row's keys, by an owner `clearEntry` releases — what draws its ×. */
  holds: boolean
  /** That entry is an operator edit (filled chip) rather than only what Include brought (outline). */
  touched: boolean
  /** An effect under the row's winner is running but held back by the programmer — the amber dot. */
  heldBack: boolean
  /** The programmer is blind and holds this row: the value is staged, not on stage. */
  staged: boolean
  /**
   * The winning value is a palette reference (palette-references plan D18): the palette's name, and
   * the desk's sentence where it no longer resolves (D3). The chip names the palette and wears teal.
   */
  reference?: { name: string; unresolved?: string }
}

export interface RowSourceInput {
  /** The row's head — the fixture, or one of its heads. */
  headKey: string
  /** The row's keys and what the programmer says about each, first key first. */
  states: readonly { key: string; state: ProgrammerKeyState }[]
  /** Every effect that can paint this head: on it, or on a group it is in. */
  effects: readonly ActiveFx[]
  blind: boolean
  /** `Q12` for a cue id, when the cue is known. */
  cueLabel: (cueId: number) => string | undefined
  /** `½ · M2` — an effect's speed and master, as the sheet's tray and chips spell it. */
  fxDetail: (effect: ActiveFx) => string
  /** A palette's name by uuid, for a cue's reference, whose provenance names only the uuid. */
  paletteName?: (uuid: string) => string | undefined
}

const RANK: Record<RowSourceKind, number> = { parked: 4, programmer: 3, fx: 2, cue: 1, base: 0 }

function kindOf(source: string | undefined): RowSourceKind {
  switch (source) {
    case 'PARKED':
      return 'parked'
    case 'PROGRAMMER':
      return 'programmer'
    case 'FX':
      return 'fx'
    case 'CUE':
      return 'cue'
    default:
      return 'base'
  }
}

/**
 * One row's source, from the desk's per-key provenance (`provenanceState`, read through
 * `getKeyState`) joined with the active-effect list. Pure, so the five kinds are a table a test
 * can read.
 *
 * Over several keys (Position reads `position` and its two axes) the strongest wins, the way the
 * grid collapses a cell: a parked axis is the thing to know about first.
 */
export function rowSourceOf({ headKey, states, effects, blind, cueLabel, fxDetail, paletteName }: RowSourceInput): RowSource {
  let best: { kind: RowSourceKind; state: ProgrammerKeyState } | null = null
  let holds = false
  let touched = false
  for (const { state } of states) {
    // A slot only a pressed layer or the check holds is not the operator's to clear — `clearEntry`
    // leaves them, so the × would do nothing (a layer is released from the Stack table or the pad,
    // a check by its End).
    const owners = state.entry ? (state.entry.owners?.length ? state.entry.owners : [state.entry.owner]) : []
    if (owners.some(isReleasableOwner)) {
      holds = true
      if (state.entry?.touched) touched = true
    }
    const kind = kindOf(state.provenance?.source)
    if (best == null || RANK[kind] > RANK[best.kind]) best = { kind, state }
  }

  const keys = new Set(states.map((s) => s.key))
  const held = (head: string, attribute: string) =>
    head === headKey && keys.has(attribute) && states.some((s) => s.key === attribute && s.state.entry != null)
  const heldBack = effects.some((e) => isHeldBack(e, headKey, held, blind, keys))

  const kind = best?.kind ?? 'base'
  const provenance = best?.state.provenance
  let label: string
  let effect: ActiveFx | undefined
  let reference: RowSource['reference']
  switch (kind) {
    case 'parked':
      label = 'Parked'
      break
    case 'programmer': {
      const entry = best?.state.entry
      const layerName = provenance?.layerSource?.name
      // A Look or template pressed in the programmer names itself; the operator's own hand is
      // *Programmer* (Layers board, the vocabulary).
      label = entry?.owner === 'layers' && layerName ? `${layerName} · pressed` : 'Programmer'
      if (entry?.reference) {
        reference = { name: entry.reference.name, unresolved: entry.reference.unresolved }
        label = entry.reference.name
      }
      break
    }
    case 'fx': {
      effect = provenance?.fxId != null ? effects.find((e) => e.id === provenance.fxId) : undefined
      label = effect ? [effect.fxType, fxDetail(effect)].filter(Boolean).join(' · ') : 'FX'
      break
    }
    case 'cue': {
      if (provenance?.moveInDark) {
        label = `Move in dark · ${provenance.moveInDark.label || cueLabel(provenance.moveInDark.targetCueId) || 'Cue'}`
        break
      }
      const cue = provenance?.cueId != null ? cueLabel(provenance.cueId) : undefined
      const layer = provenance?.layerSource?.name
      label = [cue, layer].filter(Boolean).join(' · ') || 'Cue'
      if (provenance?.reference) {
        const name = paletteName?.(provenance.reference) ?? 'Palette'
        reference = { name }
        label = [cue, name].filter(Boolean).join(' · ')
      }
      break
    }
    default:
      label = 'Base'
  }

  return { kind, label, effect, holds, touched, heldBack, staged: blind && holds, ...(reference ? { reference } : {}) }
}

/**
 * Every effect targeted at one of [targetKeys], or at a group the fixture is in — itself, or as one
 * of a selection's items (effects plan D3) — the one filter the rows and the tray share.
 *
 * A row passes its head and, for a head of a multi-head fixture, the fixture too: the desk expands
 * an effect on the fixture onto its heads (`FxEngine`'s element coverage) while the effect keeps the
 * fixture's key, so a head row must see it. The tray passes the fixture and every head. Groups list
 * fixtures, not heads, so pass the fixture's own groups.
 */
export function fxReaching(
  effects: readonly ActiveFx[] | undefined,
  targetKeys: readonly string[],
  groups: readonly string[],
): ActiveFx[] {
  if (!effects) return []
  const keys = new Set(targetKeys)
  const inGroup = new Set(groups)
  return effects.filter((e) => fxNames(e, keys, inGroup))
}

/**
 * A row's source over several heads (D13; HeadsGroups board, note 4): the strongest head's source
 * — the grid's collapse, so a parked head is the thing to know about first — on the chip, with how
 * many heads share it (*Programmer · 2 of 4*), and [mixed] where they do not all say the same, which
 * the row draws as a dashed edge. The × and the dot are any head's: a × clears every head that holds.
 */
export interface PickSource extends RowSource {
  /** Heads whose own source is the one shown. */
  count: number
  /** Heads in the pick. */
  of: number
  /** The heads disagree on their source. */
  mixed: boolean
  /** Each head's own, in pick order. */
  perHead: { key: string; source: RowSource }[]
}

const sameSource = (a: RowSource, b: RowSource) => a.kind === b.kind && a.label === b.label

/** Pure, so the merge reads as a table a test can check. [perHead] is never empty. */
export function mergeRowSources(perHead: { key: string; source: RowSource }[]): PickSource {
  let shown = perHead[0].source
  for (const { source } of perHead) if (RANK[source.kind] > RANK[shown.kind]) shown = source
  const count = perHead.filter((h) => sameSource(h.source, shown)).length
  return {
    ...shown,
    holds: perHead.some((h) => h.source.holds),
    touched: perHead.some((h) => h.source.holds && h.source.touched),
    heldBack: perHead.some((h) => h.source.heldBack),
    staged: perHead.some((h) => h.source.staged),
    count,
    of: perHead.length,
    mixed: count < perHead.length,
    perHead,
  }
}
