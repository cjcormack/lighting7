import type { CheckState } from '@/api/checkWsApi'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import { formatPatchAddress } from './patchAddress'

/** One fixture in Check's list, as the list draws it. */
export interface CheckListRow {
  key: string
  name: string
  address: string
  ok: boolean
  up: boolean
  /** The fixture has an open note. */
  noted: boolean
}

/** A run of the list under one heading: a bar, or a universe for *By address*. */
export interface CheckListSection {
  title: string
  rows: CheckListRow[]
}

/**
 * Check's list in step order, under its bars (its universes *By address*), the heading changing where
 * the next fixture's does, so a group or a selection that crosses bars reads as it steps. The fixtures
 * Locate can bring nothing up on are returned apart. [noted] is the patches with an open note, by uuid.
 */
export function checkListSections(
  check: Pick<CheckState, 'order' | 'list' | 'apart' | 'current' | 'marks'>,
  patches: readonly FixturePatch[] | undefined,
  riggings: readonly RiggingDto[] | undefined,
  noted?: ReadonlyMap<string, unknown>,
): { sections: CheckListSection[]; apart: CheckListRow[] } {
  const byKey = new Map((patches ?? []).map((p) => [p.key, p]))
  const barName = new Map((riggings ?? []).map((r) => [r.uuid, r.name]))
  const rowOf = (key: string): CheckListRow => {
    const patch = byKey.get(key)
    return {
      key,
      name: patch?.displayName ?? key,
      address: patch != null ? formatPatchAddress(patch.universe, patch.startChannel) : '',
      ok: check.marks[key] === 'OK',
      up: key === check.current,
      noted: patch != null && (noted?.has(patch.uuid) ?? false),
    }
  }
  const headingOf = (key: string): string => {
    const patch = byKey.get(key)
    if (patch == null) return 'Not in the patch'
    if (check.order === 'ADDRESS') {
      return patch.subnet ? `Subnet ${patch.subnet} · Universe ${patch.universe}` : `Universe ${patch.universe}`
    }
    return (patch.riggingUuid != null ? barName.get(patch.riggingUuid) : undefined) ?? 'On no bar'
  }

  const sections: CheckListSection[] = []
  for (const key of check.list) {
    const title = headingOf(key)
    const last = sections.at(-1)
    if (last?.title === title) last.rows.push(rowOf(key))
    else sections.push({ title, rows: [rowOf(key)] })
  }
  return { sections, apart: check.apart.map(rowOf) }
}
