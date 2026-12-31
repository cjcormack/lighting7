import { computeCombinedCss } from '../../lib/colourMath'
import { resolveSettingOption } from '../../hooks/useAttributeValues'
import type { CellResolution } from './columns'
import { controlReading } from './controlReading'
import { toPct } from '../editor/cellPercent'
import { dmxToCentre, formatCentre } from '../../lib/positionScale'
import type { CellCovers, CellState, CellStateSource } from './scopedCellValue'
import type { CellValue } from './useRowValues'
import type {
  CellLayer,
  CellOwnership,
  CellOwnershipSource,
  CellReference,
  StagedValue,
} from './useRowOwnership'

/**
 * Ownership styling for a programmer-sheet cell.
 *
 * Deliberately ring + text tint only, layered *around* the existing cell renderers rather
 * than inside them: the four cell editors already encode value shape (fill bars, swatches,
 * crosshairs), and re-tinting their internals would fight that. What the operator needs
 * here is "who owns this", not a second value language.
 *
 * The vocabulary follows the console convention the redesign is built on:
 * - **parked** is loud, because it is the one state where the rig ignores every edit;
 * - **programmer** is the accent colour — this is yours, and it is what Record will take;
 * - **effect** and **cue** are informational tints for values you are sitting on top of;
 * - **baseline** is dimmed, signalling "nothing asserts this".
 */
export function ownershipCellClass(ownership?: CellOwnership): string {
  if (!ownership) return ''
  // A destructive ring used to override the ownership colour when a cell's `ref:` no longer
  // resolved — the cell was showing the last literal the palette gave it, indistinguishable from a
  // healthy one until something said so. The `ref:` grammar retired in session 4; a layer naming a
  // deleted Look simply contributes nothing, so there is no stale-but-plausible value to warn about.
  const mixed = ownership.isUniform ? '' : ' border-dashed'
  switch (ownership.source) {
    case 'parked':
      return 'rounded-sm ring-1 ring-inset ring-amber-500 bg-amber-500/15' + mixed
    case 'programmer':
      return ownership.touched
        ? 'rounded-sm ring-1 ring-inset ring-primary bg-primary/10' + mixed
        : 'rounded-sm ring-1 ring-inset ring-primary/40' + mixed
    case 'fx':
      return 'rounded-sm ring-1 ring-inset ring-violet-500/50' + mixed
    case 'cue':
      return 'rounded-sm ring-1 ring-inset ring-sky-500/40' + mixed
    case 'baseline':
      return 'opacity-55'
  }
}

/** True when every head of the cell references one palette. */
export function isWholeReference(reference: CellReference): boolean {
  return !reference.severalPalettes && reference.count === reference.of
}

/**
 * A palette reference's mark (palette-references plan D18, D20), laid over the owner's: a 3px teal
 * left edge and a faint teal wash where every head of the cell references one palette, a dashed teal
 * border where only some do or they name different palettes. The owner's ring stays, so a reference
 * of yours still reads as yours.
 */
export function referenceCellClass(reference: CellReference | undefined): string {
  if (!reference) return ''
  return isWholeReference(reference)
    ? 'rounded-sm shadow-[inset_3px_0_0_var(--color-teal-400)] bg-teal-400/[0.08]'
    : 'rounded-sm border border-dashed border-teal-400/70 bg-teal-400/5'
}

/**
 * A Look layer's mark (D19): a 3px violet edge and wash where one Look layer won the whole cell, so
 * a layer's value is never mistaken for a reference's teal. A cell several layers share keeps only
 * its corner glyph.
 */
export function lookLayerCellClass(layer: CellLayer | undefined): string {
  if (!layer || layer.mixed) return ''
  return 'rounded-sm shadow-[inset_3px_0_0_var(--color-violet-400)] bg-violet-400/[0.06]'
}

/** The reference pill's words: the palette's name, and over part of a row how many heads (*DSR Focus · 2 of 4*). */
export function referencePillText(reference: CellReference, name: string | undefined): string {
  if (reference.severalPalettes) return `Palettes · ${reference.count} of ${reference.of}`
  const label = name ?? 'Palette'
  return reference.count === reference.of ? label : `${label} · ${reference.count} of ${reference.of}`
}

/**
 * The hover naming a reference and whose it is (D18): *Yours: DSR Focus, Spot 3’s row*, over part of
 * a row *Yours: DSR Focus on 2 of 4 heads*. An unresolved reference (D3) adds the desk's sentence.
 */
export function referenceTitle(
  owner: string,
  reference: CellReference,
  name: string | undefined,
  head?: string,
  /** The group whose own row it is: one row, not each head's. */
  group?: string,
): string {
  const label = name ?? 'a palette'
  let words: string
  if (reference.severalPalettes) {
    words = `${owner}: references to more than one palette across this row`
  } else if (reference.count < reference.of) {
    words = `${owner}: ${label} on ${reference.count} of ${reference.of} heads`
  } else if (reference.of === 1) {
    words = `${owner}: ${label}, ${head != null ? `${head}’s` : 'this head’s'} row`
  } else if (group != null) {
    words = `${owner}: ${label}, ${group}’s row`
  } else {
    words = `${owner}: ${label}, each head’s own row`
  }
  return reference.unresolved ? `${words} · ${reference.unresolved} — keeps its last value` : words
}

/** Whose a cell's reference is, in the hover's words: *Yours*, or the source that won it. */
export function referenceOwnerWord(ownership: CellOwnership): string {
  return ownership.source === 'programmer' ? 'Yours' : OWNERSHIP_LABELS[ownership.source].split(' — ')[0]
}

/**
 * Cell styling for **layer scope**, where the ownership vocabulary above does not apply.
 *
 * A sibling function rather than a branch inside `ownershipCellClass`, and rather than a fork of
 * `useRowOwnership`: what changes between scopes is only how a cell is *painted*, so that is the
 * one place the fork belongs. The subscription machinery stays single-implementation.
 *
 * Three states, and none of them is about the rig — they are about this layer:
 * - **inert**: the column's family sits outside the layer's `attributeMask`, so the layer would
 *   never write it whatever the Look holds;
 * - **untargeted**: the fixture sits outside the layer's `targets`. The value still shows when the
 *   Look has one, because "this Look has a value for it, this layer filters it out" is the useful
 *   reading — but the cell is not editable, and widening the targets is an explicit affordance on
 *   the row rather than a side effect of an edit;
 * - **set here**: the accent ring, the same signal `programmer` carries in Output — this value is
 *   the one you are editing.
 *
 * An unset, in-mask, targeted cell gets nothing: the em-dash carries it on its own.
 */
export function layerCellClass(state: CellState | undefined): string {
  if (!state) return ''
  if (state.tone === 'inert') return 'opacity-40'
  if (state.tone === 'untargeted') return 'rounded-sm border border-dashed border-border opacity-55'
  if (state.value) return 'rounded-sm ring-1 ring-inset ring-primary/70 bg-primary/10'
  return ''
}

/**
 * Cell styling where a cell says its **source** — the programmer's *All* and *Yours*, and the cue
 * editor's Values grid: a 3px left edge saying where the value came from — blue for an own value, a
 * layer's violet (teal is a palette reference's), and a muted edge where the row's heads disagree. An
 * own value over a layer's also wears `CoveredCorner`. A cell nothing sets gets nothing.
 */
export function cellSourceClass(source: CellStateSource | undefined): string {
  if (!source) return ''
  switch (source.kind) {
    case 'own':
      return 'rounded-sm shadow-[inset_3px_0_0_var(--color-blue-400)] bg-blue-500/10'
    case 'layer':
      return 'rounded-sm shadow-[inset_3px_0_0_var(--color-violet-400)]'
    case 'mixed':
      return 'rounded-sm shadow-[inset_3px_0_0_var(--color-muted-foreground)]'
    case 'reference':
      // The own value's blue stays as a ring and the edge is the reference's (D18).
      return isWholeReference(source.reference)
        ? 'rounded-sm ring-1 ring-inset ring-blue-400/60 shadow-[inset_3px_0_0_var(--color-teal-400)] bg-teal-400/[0.06]'
        : 'rounded-sm border border-dashed border-teal-400/70 bg-teal-400/5'
  }
}

/** Whose an own value is: the cue's in its editor, the operator's in the programmer. */
export type OwnWord = 'Own' | 'Yours'

/** What a cell's own values cover, or undefined where they cover nothing. */
export function coversOf(source: CellStateSource | undefined): CellCovers | undefined {
  return source == null || source.kind === 'layer' ? undefined : source.covers
}

/** *Whole Stage has 75%*, over part of a row *Whole Stage has 75% on 1 of 4 heads* — what an own value covers. */
export function coversSentence(source: CellStateSource | undefined): string | undefined {
  const covers = coversOf(source)
  if (!covers) return undefined
  const heads = covers.heads ? ` on ${covers.heads.count} of ${covers.heads.of} heads` : ''
  if (covers.name == null) return `More than one Look sets this underneath${heads}`
  return covers.value ? `${covers.name} has ${cellValueText(covers.value)}${heads}` : `${covers.name} sets this too${heads}`
}

/**
 * The hover naming a cell's source: *55% here. Whole Stage has 75%.*, *75%, from Whole Stage.*, a
 * reference's *Yours: DSR Focus, Spot 3’s row* ([head] the row's name).
 */
export function cellSourceTitle(
  source: CellStateSource | undefined,
  { value, head, own }: { value?: CellValue; head?: string; own: OwnWord },
): string | undefined {
  if (!source) return undefined
  const text = value ? cellValueText(value) : 'A value'
  const under = coversSentence(source)
  switch (source.kind) {
    case 'own': {
      const over = source.overGroup === undefined ? undefined : `over ${source.overGroup ?? 'a group'}’s own row`
      const words = under
        ? `${text} here${over ? `, ${over}` : ''}. ${under}.`
        : over
          ? `${text} here, ${over}.`
          : `${text}, ${own === 'Own' ? 'this cue’s' : 'your'} own. No Look sets it.`
      if (source.group == null) return words
      return own === 'Own' ? `${words} ${source.group}’s row.` : `${words} Set through ${source.group}.`
    }
    case 'layer':
      return `${text}, from ${source.name ?? 'a Look layer'}.`
    case 'mixed': {
      const mix = source.layersOnly ? 'more than one Look' : own === 'Own' ? 'own rows and Looks' : 'your values and Looks'
      const words = `Mixed across this row — ${mix}`
      const reference = source.reference && referenceTitle(own, source.reference, source.reference.name, head)
      return [words, reference, under && `${under}.`].filter(Boolean).join('. ')
    }
    case 'reference': {
      const words = referenceTitle(own, source.reference, source.reference.name, head, source.group)
      return under ? `${words}. ${under}.` : words
    }
  }
}

/** Why ⌫ left a selection alone: every value in it is a layer's. [names] are the layers' own. */
export function nothingOwnMessage(names: ReadonlySet<string | null>, own: OwnWord): string {
  const [name] = names
  const setter = names.size === 1 && name != null ? `${name} sets it` : 'the Looks set it'
  return `Nothing of ${own === 'Own' ? 'this cue’s' : 'your'} own to take off here — ${setter}`
}

/** Why ⌫ left a cue's selection alone: its heads draw a group's own row, which only the group's row can take off. */
export function groupRowMessage(groups: ReadonlySet<string>): string {
  const [name] = groups
  return groups.size === 1
    ? `Nothing of these heads’ own to take off here — the value is ${name}’s row`
    : 'Nothing of these heads’ own to take off here — the values are their groups’ rows'
}

/** A cell's value as the cell writes it. */
export function cellValueText(value: CellValue): string {
  switch (value.kind) {
    case 'slider':
      return value.isUniform ? `${toPct(value.min)}%` : `${toPct(value.min)}–${toPct(value.max)}%`
    case 'colour':
      return value.isUniform ? `${value.r},${value.g},${value.b}` : 'mixed colours'
    case 'position':
      return value.isUniform ? `${formatCentre(centre(value.panNormalized))},${formatCentre(centre(value.tiltNormalized))}` : 'mixed positions'
    case 'setting':
      return value.isUniform ? (value.option?.displayName ?? String(value.level)) : 'mixed settings'
    case 'controls': {
      const held = value.controls.filter((control) => control.level != null)
      return held.map((control) => `${control.attribute.displayName} ${controlReading(control)}`).join(' · ')
    }
  }
}

/** A share of an axis's travel on the desk's centre scale. */
function centre(normalized: number): number {
  return dmxToCentre(normalized * 255, { min: 0, max: 255 })
}

/**
 * The one name for each ownership source.
 *
 * `ownershipTitle` below and the on-screen legend (`OwnershipLegend`) both read this table, so a
 * colour can never end up labelled two different ways in the hover text and the key beneath the
 * grid. Bare nouns: the hover appends context (the group, the layer, "mixed across this row") and
 * the legend glosses them for an operator meeting the colours for the first time.
 */
export const OWNERSHIP_LABELS: Record<CellOwnershipSource, string> = {
  parked: 'Parked — the rig ignores everything below it',
  programmer: 'Programmer',
  fx: 'FX',
  cue: 'Cue',
  baseline: 'Baseline — nothing asserts this',
}

/** Hover text naming the owner, so the colours are learnable rather than decorative. */
export function ownershipTitle(ownership?: CellOwnership): string | undefined {
  if (!ownership) return undefined
  const base =
    ownership.source === 'programmer' && ownership.owners.length > 0
      ? `${OWNERSHIP_LABELS.programmer} (${ownership.owners.join(', ')})`
      : OWNERSHIP_LABELS[ownership.source]
  const parts = [base]
  if (ownership.sourceGroup) parts.push(`via group ${ownership.sourceGroup}`)
  if (!ownership.isUniform) parts.push('mixed across this row')
  const layer = ownership.layer
  if (layer) parts.push(describeCellLayer(layer))
  return parts.join(' · ')
}

/**
 * A cell's whole hover: a reference's sentence where the cell holds one (D18), else the owner's.
 * [name] is the palette's name where the frame did not say it; [head] the row's, for *Spot 3’s row*.
 */
export function cellTitle(
  ownership: CellOwnership | undefined,
  name?: string,
  head?: string,
): string | undefined {
  if (ownership?.reference) {
    return referenceTitle(referenceOwnerWord(ownership), ownership.reference, ownership.reference.name ?? name, head)
  }
  return ownershipTitle(ownership)
}

/**
 * One clause naming the Look layer that won a cell.
 *
 * This is the sentence `source` cannot say. "Cue" answers *which layer of the engine*; an operator
 * asking why a fixture is this colour wants the name of the look they built it from, and the cook
 * step knows it. It used to sit beside a `describePaletteRef` clause, worded to match, so a cell
 * could report both a value-level reference and the layer that won it; the reference half retired
 * with the `ref:` grammar in session 4.
 */
export function describeCellLayer(layer: CellLayer): string {
  if (layer.mixed) {
    return layer.name
      ? `partly from layer “${layer.name}” across this row`
      : 'from more than one look layer across this row'
  }
  return layer.name ? `from layer “${layer.name}”` : 'from a look layer'
}

/**
 * Substitute the programmer's staged value while blind is engaged.
 *
 * Blind gates the programmer out of the merge, so the live DMX the sheet normally shows is
 * whatever the cues and effects underneath are painting — not what the operator is building.
 * Without this, blind busking in the sheet would be invisible, which is the whole point of
 * the gesture.
 *
 * Only shapes that match the cell's own kind are substituted; a mismatch (which would mean
 * the programmer holds something the column doesn't render) falls through to the live value.
 * Derived fields — the combined CSS swatch, the normalised pad axes, the resolved wheel
 * option — are recomputed here rather than carried over, so the staged rendering is a real
 * preview and not the old value wearing new numbers.
 */
export function applyStagedValue(
  value: CellValue,
  staged: StagedValue | undefined,
  resolutions: readonly NonNullable<CellResolution>[],
): CellValue {
  if (!staged) return value
  const first = resolutions[0]
  switch (value.kind) {
    case 'slider':
      return staged.kind === 'level'
        ? { kind: 'slider', min: staged.value, max: staged.value, isUniform: true }
        : value
    case 'setting': {
      if (staged.kind !== 'level') return value
      const options =
        first && (first.kind === 'setting' || first.kind === 'colour-setting')
          ? first.attribute.options
          : []
      return {
        kind: 'setting',
        isUniform: true,
        level: staged.value,
        option: resolveSettingOption(options, staged.value),
      }
    }
    case 'colour': {
      if (staged.kind !== 'colour') return value
      // Keep undefined for components the fixture has no channel for, so the picker still
      // hides the W/A/UV sliders it would hide for the live value.
      const w = value.w !== undefined ? staged.w : undefined
      const a = value.a !== undefined ? staged.a : undefined
      const uv = value.uv !== undefined ? staged.uv : undefined
      return {
        kind: 'colour',
        isUniform: true,
        r: staged.r,
        g: staged.g,
        b: staged.b,
        w,
        a,
        uv,
        combinedCss: computeCombinedCss(staged.r, staged.g, staged.b, w, a, uv),
      }
    }
    case 'position': {
      if (staged.kind !== 'position' || !first || first.kind !== 'position') return value
      const panRange = first.panMax - first.panMin
      const tiltRange = first.tiltMax - first.tiltMin
      return {
        kind: 'position',
        isUniform: true,
        pan: staged.pan,
        tilt: staged.tilt,
        panNormalized: panRange > 0 ? (staged.pan - first.panMin) / panRange : 0.5,
        tiltNormalized: tiltRange > 0 ? (staged.tilt - first.tiltMin) / tiltRange : 0.5,
      }
    }
    // A staged value is one literal for the whole cell, so it names a control only where the cell
    // has one.
    case 'controls': {
      if (staged.kind !== 'level' || value.controls.length !== 1) return value
      const { attribute } = value.controls[0]
      const option = attribute.type === 'setting' ? resolveSettingOption(attribute.options, staged.value) : undefined
      return {
        kind: 'controls',
        isUniform: true,
        controls: [{ attribute, level: { min: staged.value, max: staged.value, isUniform: true, option } }],
      }
    }
  }
}
