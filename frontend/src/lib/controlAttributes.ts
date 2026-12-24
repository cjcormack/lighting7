import type { AttributeDescriptor, SettingAttributeDescriptor, SliderAttributeDescriptor } from '@/store/fixtures'

/**
 * Which of a fixture's attributes are **controls**: the channels that are not a look at all — a
 * macro, a speed, a mode, a fog machine's output, one of the fixture's own timing channels. The
 * fixture sheet files them under Controls, and the grid's Controls column holds those no other
 * column resolves.
 */
export type ControlAttributeDescriptor = SliderAttributeDescriptor | SettingAttributeDescriptor

const CONTROL_CATEGORIES: ReadonlySet<string> = new Set([
  'setting',
  'other',
  'speed',
  'led_macro',
  'movement_macro',
  'ring',
  'ring_speed',
  'atmosphere',
])

export function isControlAttribute(attribute: AttributeDescriptor): boolean {
  if (attribute.type === 'slider') {
    if (attribute.fineOf != null) return false
    return attribute.timing != null || CONTROL_CATEGORIES.has(attribute.category)
  }
  return attribute.type === 'setting' && CONTROL_CATEGORIES.has(attribute.category)
}

/** A set of attributes' controls, in descriptor order. */
export function controlAttributesOf(attributes: readonly AttributeDescriptor[]): ControlAttributeDescriptor[] {
  return attributes.filter((attribute): attribute is ControlAttributeDescriptor => isControlAttribute(attribute))
}
