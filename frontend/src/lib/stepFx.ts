import type { PaletteSummary } from '@/api/palettesApi'
import type { SettingAttributeDescriptor } from '@/store/fixtures'
import type { AttributeFamily } from './attributeFamily'
import { paletteAttributesForFamily, paletteAttributeFor } from './paletteIntent'

/**
 * Palette Steps and Slot Steps on this side (effects plan D8, §3.6, §4.4): which palettes a step
 * list may name, what a list of them steps, and how the two lists are spelled in an effect's
 * parameters. The desk resolves every step per head (`fx/StepList.kt`); this file never resolves.
 */

/** Palette Steps' library name. */
export const PALETTE_STEPS = 'PaletteSteps'

/** Slot Steps' library name. */
export const SLOT_STEPS = 'SlotSteps'

/**
 * The category the Steps FX, Palette Steps and Slot Steps, register under (terminology plan D23),
 * which names no attribute family: each is offered, and stored, in the family of what it steps.
 */
export const STEPS_CATEGORY = 'steps'

/**
 * The category an FX is offered and stored under for the family it drives: Slot Steps' is Beam, a
 * setting's; every other FX's is its own. Palette Steps' is its palettes' family, which only the
 * caller knows ([categoryForFamily]).
 */
export function drivenCategoryOf(entry: { name: string; family: string }): string {
  return isSlotSteps(entry.name) ? 'beam' : entry.family
}

export function isPaletteSteps(fxType: string | null | undefined): boolean {
  return fxType != null && fxType.replace(/[\s_]/g, '').toLowerCase() === PALETTE_STEPS.toLowerCase()
}

export function isSlotSteps(fxType: string | null | undefined): boolean {
  return fxType != null && fxType.replace(/[\s_]/g, '').toLowerCase() === SLOT_STEPS.toLowerCase()
}

/** The effect category a family is offered under — the desk's `fxFamilyForAttributeFamily`. */
export function categoryForFamily(family: AttributeFamily): string {
  switch (family) {
    case 'INTENSITY':
      return 'intensity'
    case 'COLOUR':
      return 'colour'
    case 'POSITION':
      return 'position'
    case 'BEAM':
      return 'beam'
  }
}

/**
 * A palette a step list may name: holding a value, in a family. A palette bound to fixtures may step
 * too: each head takes its own row, else the palette's generic one.
 */
export function isSteppablePalette(template: PaletteSummary): boolean {
  return template.kind === 'value' && template.family != null && (template.rows?.length ?? 0) > 0
}

/** Whether [template]'s rows name [attribute] — for colour, any colour palette does. */
function palettesNames(template: PaletteSummary, attribute: string): boolean {
  const known = paletteAttributeFor(attribute)
  if (known?.family === 'COLOUR') return template.family === 'COLOUR'
  return (template.rows ?? []).some((row) => paletteAttributeFor(row.attribute)?.attribute === known?.attribute)
}

/**
 * The palettes of [family] a Palette Steps on [attribute] may step, in library order (by name):
 * steppable, of the family, and naming the property — any colour palette, for colour.
 */
export function stepPalettesFor(
  templates: readonly PaletteSummary[],
  family: AttributeFamily,
  attribute: string,
): PaletteSummary[] {
  return templates.filter((t) => isSteppablePalette(t) && t.family === family && palettesNames(t, attribute))
}

/** The palettes a Palette Steps `palettes` parameter names, found in [templates]; a name not found is left out. */
function namedPalettes(parameter: string | undefined, templates: readonly PaletteSummary[]): PaletteSummary[] {
  const byUuid = new Map(templates.map((t) => [t.uuid, t] as const))
  return parseStepList(parameter).flatMap((entry) => {
    const palette = entry.startsWith('pal:') ? byUuid.get(entry.slice('pal:'.length)) : undefined
    return palette != null ? [palette] : []
  })
}

/**
 * What a running step effect is as a palette's effect (effects plan §3.6) — the family and category
 * it is banked under and the property it names — or why it cannot be one; null for any other effect,
 * whose library category answers. Palette Steps is its palettes' family and names no property (the
 * desk reads it off the palettes); Slot Steps is Beam and names the setting it steps.
 */
export type StepPaletteShape =
  | { family: AttributeFamily; fxFamily: string; attribute: string | null; reason?: undefined }
  | { reason: string }

export function stepFxPaletteShape(
  effect: { fxType: string; parameters?: Record<string, string>; attribute?: string | null },
  templates: readonly PaletteSummary[] | undefined,
): StepPaletteShape | null {
  if (isSlotSteps(effect.fxType)) {
    return effect.attribute
      ? { family: 'BEAM', fxFamily: categoryForFamily('BEAM'), attribute: effect.attribute }
      : { reason: 'This Slot Steps names no setting, so a palette of it would not know which to step.' }
  }
  if (!isPaletteSteps(effect.fxType)) return null
  if (templates == null) return { reason: 'Reading the palette library…' }
  const palettes = namedPalettes(effect.parameters?.palettes, templates)
  const families = new Set(palettes.map((p) => p.family))
  const family = families.size === 1 ? palettes[0].family : null
  if (family == null || palettes.length < 2) {
    return { reason: 'Its palettes are not two or more of one family any more, so its family cannot be read.' }
  }
  return { family, fxFamily: categoryForFamily(family), attribute: null }
}

/**
 * The attribute a Palette Steps FX drives, read off the palettes its `palettes` parameter names as the
 * desk's `paletteStepsShape` reads them: colour for colour palettes, else the first attribute of their
 * family, in the vocabulary's order, that every one of them names. Null while the library is unread,
 * or where the palettes are not of one family or share no attribute.
 */
export function paletteStepsAttribute(parameter: string | undefined, templates: readonly PaletteSummary[] | undefined): string | null {
  if (templates == null) return null
  const palettes = namedPalettes(parameter, templates)
  const families = new Set(palettes.map((p) => p.family))
  const family = families.size === 1 ? palettes[0].family : null
  if (family == null) return null
  if (family === 'COLOUR') return 'rgbColour'
  return paletteAttributesForFamily(family).find((a) => palettes.every((p) => palettesNames(p, a.attribute)))?.attribute ?? null
}

/**
 * A family Palette Steps can be offered in on a target (§4.4): two generic value palettes or more
 * naming a property the target has, which it starts on. A palette bound to fixtures is left to the
 * list's own picker: started on a target, it would hold every head it binds no row to. [preferred]
 * wins where it qualifies — the row the sheet came from — else the family's vocabulary order decides.
 */
export interface PaletteStepsOffer {
  family: AttributeFamily
  attribute: string
  palettes: PaletteSummary[]
}

export function paletteStepsOffers(
  templates: readonly PaletteSummary[],
  targetHas: (attribute: string) => boolean,
  preferred?: string | null,
): PaletteStepsOffer[] {
  const offers: PaletteStepsOffer[] = []
  for (const family of ['INTENSITY', 'COLOUR', 'POSITION', 'BEAM'] as const) {
    const candidates = family === 'COLOUR' ? ['rgbColour'] : paletteAttributesForFamily(family).map((p) => p.attribute)
    const ordered =
      preferred != null && candidates.includes(paletteAttributeFor(preferred)?.attribute ?? '')
        ? [paletteAttributeFor(preferred)!.attribute, ...candidates]
        : candidates
    for (const attribute of ordered) {
      if (!targetHas(attribute)) continue
      const palettes = stepPalettesFor(templates, family, attribute).filter((t) => t.isGeneric)
      if (palettes.length >= 2) {
        offers.push({ family, attribute, palettes })
        break
      }
    }
  }
  return offers
}

/** A step list parameter's entries, in order — the palettes' `pal:` references, or slot names. */
export function parseStepList(value: string | null | undefined): string[] {
  return (value ?? '')
    .split(',')
    .map((entry) => entry.trim())
    .filter((entry) => entry.length > 0)
}

/** A stored slot name as words: `GOBO_3` reads *Gobo 3*, `Gobo 3` stays as it is. */
export function slotLabel(name: string): string {
  if (!/^[A-Z0-9_]+$/.test(name)) return name
  const words = name.toLowerCase().split('_').filter(Boolean).join(' ')
  return words.charAt(0).toUpperCase() + words.slice(1)
}

export function serializeStepList(entries: readonly string[]): string {
  return entries.join(',')
}

/** A slot name as the desk compares it (`normaliseSlotName`): lower case, no spaces, underscores or dashes. */
export function normaliseSlotName(name: string): string {
  return name.toLowerCase().replace(/[\s_-]/g, '')
}

/** The option a stored slot name means on [setting], or undefined where it has none. */
export function slotOption(setting: SettingAttributeDescriptor | undefined, name: string) {
  const wanted = normaliseSlotName(name)
  return setting?.options.find((o) => normaliseSlotName(o.name) === wanted || normaliseSlotName(o.displayName) === wanted)
}

/**
 * The rig's settings by name for Slot Steps on a palette (effects plan §3.6): one descriptor per
 * setting name, its options every patched head's of that name in the order first met, a name two
 * models share kept once (the desk matches a slot by name on each head, ignoring case, spaces and
 * underscores) — so a name only some heads have is offered, and one no head has reads as missing.
 */
export function rigSettingUnion(fixtures: readonly { attributes?: readonly { type: string; name: string }[] }[]): SettingAttributeDescriptor[] {
  const byName = new Map<string, SettingAttributeDescriptor>()
  for (const fixture of fixtures) {
    for (const p of fixture.attributes ?? []) {
      if (p.type !== 'setting') continue
      const setting = p as SettingAttributeDescriptor
      const known = byName.get(setting.name)
      if (known == null) {
        byName.set(setting.name, { ...setting, options: [...setting.options] })
        continue
      }
      const have = new Set(known.options.map((o) => normaliseSlotName(o.name)))
      for (const option of setting.options) {
        if (!have.has(normaliseSlotName(option.name))) {
          known.options.push(option)
          have.add(normaliseSlotName(option.name))
        }
      }
    }
  }
  return [...byName.values()]
}

/**
 * The slots a new Slot Steps starts on, so a tap shows it stepping: the setting's first two options
 * past its first (its open or white slot) where it has three or more.
 */
export function seedSlots(setting: SettingAttributeDescriptor | undefined): string {
  const options = setting?.options ?? []
  const from = options.length >= 3 ? 1 : 0
  return serializeStepList(options.slice(from, from + 2).map((o) => o.name))
}
