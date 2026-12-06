import { FAMILY_LABELS, type AttributeFamily } from '@/lib/attributeFamily'
import type { PaletteTarget } from '@/api/palettesApi'

/** *The 4 selected heads’ position values become references to DSR Focus. …* — a group's members, *the selection’s*. */
export function referenceSentence(targets: readonly PaletteTarget[], family: AttributeFamily | null, name: string): string {
  const whose = targets.some((t) => t.type === 'group')
    ? 'The selection’s'
    : targets.length === 1
      ? 'The selected head’s'
      : `The ${targets.length} selected heads’`
  const values = family != null ? `${FAMILY_LABELS[family].singular.toLowerCase()} values` : 'values'
  return `${whose} ${values} become references to ${name !== '' ? name : 'it'}. Nothing moves on stage, and whatever you record from them keeps the reference.`
}
