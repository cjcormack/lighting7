import { BUSK_DESK_FUNCTION_LABELS, type BuskCueEntry, type BuskPad, type BuskPadKind } from '@/api/buskApi'
import type { LookSummary } from '@/api/looksApi'
import type { PaletteSummary } from '@/api/palettesApi'
import { FAMILY_LABELS } from '@/lib/attributeFamily'
import { paletteRowsSwatch } from '@/lib/paletteIntent'
import { fxSpeedLabel } from '@/lib/fxSpeed'
import { isAroundSpelling } from '@/components/fx/centreMode'
import { fxDynamicsParts } from '@/lib/fxDynamics'
import { cn } from '@/lib/utils'
import type { FxPresence } from './buskingTypes'

/**
 * Everything a pad draws, derived from the record the pad embeds.
 *
 * It is a plain object rather than a component's own reading because the **drag overlay needs the
 * same face without any hooks**: the ghost lives for a second, is rendered outside the pad's place
 * in the tree, and must not subscribe to anything. So `detail` here is always a finished string —
 * which is also why an effect template's live speed-master label is *not* in it. The pad itself
 * renders `FxPadDetail` over the top; the ghost shows the frozen line and is none the worse.
 */
export interface PadFace {
  kind: BuskPadKind
  name: string
  /** The second line. Static — see the note above about the effect case. */
  detail: string
  /** A colour, for a generic single-row colour template. Null for everything else. */
  swatch: string | null
  isFx: boolean
  /** Tooltip only: the mock has room for a name and one line, and a third pushed the pad taller. */
  notes: string | null
  cueNumber: string | null
  stackName: string | null
}

/**
 * A generic colour template's colour.
 *
 * Keeps `isOfferable`'s per-fixture exclusion, for its reason: such a template holds one colour
 * *per head*, so there is no single one to show. The row-count exclusion is gone with the rule that
 * made it necessary — [paletteRowsSwatch] reads the *colour* row rather than `rows[0]`, so a
 * template holding a hex plus an explicit amber draws its hex instead of whichever row sorted first.
 * An effect template holds no rows at all and falls out of that function as null.
 */
export function paletteSwatch(template: PaletteSummary): string | null {
  if (!template.isGeneric) return null
  return paletteRowsSwatch(template.rows)
}

/**
 * `2 FX · 3 values (2 follow a palette) · 1 scenery`, or `empty`. A Look that only moves scenery is the busk
 * vehicle for it (scenery-programmer plan D9, D10) — the pad that flies the moon — so its scenery
 * counts as contents.
 */
export function describeLookContents(look: LookSummary): string {
  const parts: string[] = []
  if (look.fxCount > 0) {
    parts.push(`${look.fxCount} FX`)
  }
  if (look.rowCount > 0) {
    const references = look.referenceCount ?? 0
    const following = references > 0 ? ` (${references} ${references === 1 ? 'follows' : 'follow'} a palette)` : ''
    parts.push(`${look.rowCount} ${look.rowCount === 1 ? 'value' : 'values'}${following}`)
  }
  const scenery = look.scenery?.length ?? 0
  if (scenery > 0) parts.push(`${scenery} scenery`)
  return parts.length === 0 ? 'empty' : parts.join(' · ')
}

export function describePalette(template: PaletteSummary): string {
  if (template.kind === 'fx') {
    if (template.fx == null) return 'FX'
    // No master label: that reads a live bank through a hook, and this string has to be renderable
    // by the overlay ghost. The pad draws `FxPadDetail` over it and gains the `· M2`.
    const speed = fxSpeedLabel(template.fx.cycle, template.fx.timingSource, template.fx.ownBpm, template.fx.cycleUnit ?? null, template.fx.timing ?? null)
    return [
      template.fx.fxType,
      speed,
      isAroundSpelling(template.fx) ? 'around' : null,
      ...fxDynamicsParts(template.fx),
    ]
      .filter(Boolean)
      .join(' · ')
  }
  if (!template.isGeneric) {
    const count = template.rows?.length ?? 0
    return `${count} ${count === 1 ? 'head' : 'heads'}`
  }
  return template.family != null ? FAMILY_LABELS[template.family].singular : 'value'
}

const EMPTY_FACE: PadFace = {
  kind: 'PALETTE',
  name: 'Missing',
  detail: 'this record is gone',
  swatch: null,
  isFx: false,
  notes: null,
  cueNumber: null,
  stackName: null,
}

/**
 * A cue pad's numbers, one per entry: `14`, `14 · 3` for two, `14 +2` past that so the pad's one
 * mono line stays legible. Null for a cue whose entries carry no number, or that is in no stack.
 */
export function cueNumbersLabel(entries: readonly BuskCueEntry[]): string | null {
  const numbers = entries.map((e) => e.cueNumber).filter((n): n is string => n != null && n !== '')
  if (numbers.length === 0) return null
  if (numbers.length <= 2) return numbers.join(' · ')
  return `${numbers[0]} +${numbers.length - 1}`
}

/** The stacks a cue pad names: the one, the first `+n` for several, *No stack* for a loose cue. */
export function cueStacksLabel(entries: readonly BuskCueEntry[]): string {
  const names = [...new Set(entries.map((e) => e.stackName))]
  if (names.length === 0) return 'No stack'
  return names.length === 1 ? names[0] : `${names[0]} +${names.length - 1}`
}

/**
 * The face for a pad.
 *
 * The record is embedded in the pad by the server, so this needs no lookup and no second fetch —
 * and an unresolvable pad (which the server drops rather than serves, but an optimistic local one
 * could be mid-flight) still draws something rather than throwing.
 */
export function padFaceOf(pad: BuskPad): PadFace {
  if (pad.kind === 'PALETTE' && pad.palette != null) {
    return {
      kind: 'PALETTE',
      name: pad.palette.name,
      detail: describePalette(pad.palette),
      swatch: paletteSwatch(pad.palette),
      isFx: pad.palette.kind === 'fx',
      notes: pad.palette.notes,
      cueNumber: null,
      stackName: null,
    }
  }
  if (pad.kind === 'LOOK' && pad.look != null) {
    return {
      kind: 'LOOK',
      name: pad.look.name,
      detail: describeLookContents(pad.look),
      swatch: null,
      isFx: false,
      notes: pad.look.notes,
      cueNumber: null,
      stackName: null,
    }
  }
  if (pad.kind === 'CUE' && pad.cue != null) {
    const stacks = cueStacksLabel(pad.cue.entries ?? [])
    return {
      kind: 'CUE',
      name: pad.cue.name,
      detail: stacks,
      swatch: null,
      isFx: false,
      notes: null,
      cueNumber: cueNumbersLabel(pad.cue.entries ?? []),
      stackName: stacks,
    }
  }
  // The frozen face a stack pad's ghost and the library row draw; the pad itself reads the stack's
  // run state over it (`stackPad.ts`).
  if (pad.kind === 'CUE_STACK' && pad.cueStack != null) {
    return {
      kind: 'CUE_STACK',
      name: pad.cueStack.name,
      detail: 'Stack',
      swatch: null,
      isFx: false,
      notes: null,
      cueNumber: null,
      stackName: null,
    }
  }
  // The arm pad's frozen face; the pad reads the desk's arm over it (`ArmPadFace`).
  if (pad.kind === 'DESK_FUNCTION' && pad.deskFunction != null) {
    return {
      kind: 'DESK_FUNCTION',
      name: BUSK_DESK_FUNCTION_LABELS[pad.deskFunction],
      detail: 'Arm',
      swatch: null,
      isFx: false,
      notes: null,
      cueNumber: null,
      stackName: null,
    }
  }
  return { ...EMPTY_FACE, kind: pad.kind }
}

/** How the arm pad draws: the desk's arm, and whether Blind is rehearsing every fire. */
export type ArmPadTone = 'idle' | 'armed' | 'blind'

/**
 * The arm pad's live tone and second line (pyro plan §4): red with the countdown while armed, amber
 * *Blind: rehearsing* in Blind, the loaded count otherwise.
 */
export function armPadState(armed: boolean, rehearsal: boolean, seconds: number | null, loaded: number): { tone: ArmPadTone; detail: string } {
  if (rehearsal) return { tone: 'blind', detail: armed && seconds != null ? `Blind: rehearsing · ${seconds} s` : 'Blind: rehearsing' }
  if (armed) return { tone: 'armed', detail: seconds != null ? `${seconds} s · tap to disarm` : 'tap to disarm' }
  return { tone: 'idle', detail: `${loaded} loaded` }
}

/**
 * One pad's geometry, so the four surfaces that draw a pad cannot drift apart.
 *
 * Here rather than in `BuskPad.tsx` for [padPresenceClass]'s reason, and with one more caller than
 * it has: the programmer's template picker draws pads too, and must not import the busk pad itself
 * — that component is a draggable with an address on a page, which a picker's pad has neither of.
 * A cue pad keeps its own left-aligned shell in `BuskPad.tsx`; only a picker can be sure it is
 * drawing no cues.
 */
export const PAD_SHELL =
  'relative flex min-h-[56px] rounded-lg border p-2 transition-all select-none touch-manipulation'

/** The face a template or Look pad wears inside [PAD_SHELL] — centred name over a detail line. */
export const PAD_FACE_SHELL = 'flex-col items-center justify-center text-center'

/**
 * How an **effect** is marked where a swatch would otherwise be: `AudioWaveform` at this size.
 *
 * An effect template holds no rows, so there is no value to preview — the glyph the whole desk uses
 * for FX stands in its place. The surfaces that draw it (`BuskPad`, `LibraryPalette` and
 * `ApplyPicker`'s pad) share this class string rather than each keeping a copy to drift; the icon is `AudioWaveform` at every one
 * of them, and that half is stated here rather than enforced, because a lucide import cannot live in
 * a `.ts` file. Other sizes elsewhere (`size-3.5` in a menu, `size-3 text-white` on a coloured tile)
 * are deliberately not this — they are not a pad's swatch slot.
 */
export const FX_GLYPH_CLASS = 'size-3 shrink-0 text-muted-foreground'

/**
 * The presence ladder: how much of the selection a record covers, as a shell.
 *
 * Here rather than in `BuskPad.tsx` because three surfaces draw it and must not drift: the pad, its
 * drag ghost (so a lifted pad looks like itself), and the FX cue-slot overlay's Look tile
 * (`slotLitClass`). A tweak to the ring belongs in this one function.
 */
export function padPresenceClass(presence: FxPresence): string {
  return cn(
    presence === 'none' && 'border-border bg-card',
    presence === 'some' && 'border-primary/40 bg-primary/10',
    presence === 'all' && 'border-primary bg-primary/20 ring-1 ring-primary/50',
  )
}
