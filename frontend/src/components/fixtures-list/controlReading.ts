import { toPct } from '../editor/cellPercent'
import type { ControlValue } from './useRowValues'

/** One control's value as the Controls cell writes it. */
export function controlReading({ attribute, level }: ControlValue): string {
  if (!level) return '—'
  if (attribute.type === 'slider') {
    return level.min === level.max ? `${toPct(level.min)}%` : `${toPct(level.min)}–${toPct(level.max)}%`
  }
  return level.isUniform ? (level.option?.displayName ?? String(level.min)) : 'Mixed'
}
