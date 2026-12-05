import type { CueAdHocFx, CueTarget } from '@/api/cuesApi'
import type { DraftFxPick, FxTarget } from './FxPicker'
import { NEW_FX_ELEMENT_MODE } from './fxConstants'

/**
 * The stored effect a draft pick makes (show-cue-editing plan D17), on the picker's target: one
 * fixture, one group, or the selection as one effect (effects plan D3). What the cue editor's FX tab
 * and its bands' *+ Effect …* store, running nothing.
 */
export function storedFxOf(pick: DraftFxPick, target: FxTarget): CueAdHocFx {
  const where =
    target.type === 'fixture'
      ? { targetType: 'fixture' as const, targetKey: target.fixture.key, order: 'NORMAL' }
      : target.type === 'group'
        ? { targetType: 'group' as const, targetKey: target.group.name, order: target.group.defaultOrder || 'NORMAL' }
        : { targetType: 'selection' as const, targetKey: selectionKeyOf(target.targets), order: 'NORMAL' }
  return {
    ...where,
    fxType: pick.fxType,
    family: pick.family,
    attribute: pick.attribute,
    cycle: pick.cycle,
    direction: pick.direction,
    blendMode: pick.blendMode,
    phaseOffset: 0,
    elementMode: NEW_FX_ELEMENT_MODE,
    elementFilter: pick.elementFilter ?? null,
    timing: pick.timing ?? null,
    parameters: pick.parameters,
    ...(pick.speedMasterUuid != null ? { speedMasterUuid: pick.speedMasterUuid } : {}),
    ...(pick.spreadUnit != null ? { spread: pick.spread ?? 1, spreadUnit: pick.spreadUnit } : {}),
    ...(pick.cycleUnit != null ? { cycleUnit: pick.cycleUnit } : {}),
  }
}

/** A selection's canonical key, as the desk writes it: `[{"key":…,"type":…}]`, keys alphabetical, in order. */
export function selectionKeyOf(targets: readonly CueTarget[]): string {
  return JSON.stringify(targets.map((t) => ({ key: t.key, type: t.type })))
}

/**
 * Where [effect] sits in [stored], matched by what a draft pick sets — type, property and target —
 * the newest first, since a pick appends; -1 when the cue no longer holds it.
 */
export function lastIndexOfDraft(stored: readonly CueAdHocFx[], effect: CueAdHocFx): number {
  for (let i = stored.length - 1; i >= 0; i--) {
    const e = stored[i]
    if (
      e.fxType === effect.fxType &&
      (e.attribute ?? null) === (effect.attribute ?? null) &&
      e.targetType === effect.targetType &&
      e.targetKey === effect.targetKey
    ) {
      return i
    }
  }
  return -1
}
