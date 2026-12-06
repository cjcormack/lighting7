import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import type { GroupSummary } from '@/api/groupsApi'
import { barDirectionOf } from './checkCard'
import { ON_NO_BAR } from './fixtureNotes'

/** A bar's fixtures in Control's list, or those on no bar. [id] is `bar:` and the bar's uuid, or `no-bar`. */
export interface ControlSection {
  id: string
  title: string
  patches: FixturePatch[]
}

/**
 * [patches] under their bars in the desk's *By bar* order (phone-views plan D14, `show/CheckList.kt`):
 * the bars in their order, each one's patches along it from the end Check starts from, a patch with no
 * offset after the rest in patch order; then the patches on no bar, in patch order. Only the patches
 * [matches] keeps are listed, and a bar with none is left out.
 */
export function controlSections(
  patches: readonly FixturePatch[],
  riggings: readonly RiggingDto[],
  matches: (patch: FixturePatch) => boolean = () => true,
): ControlSection[] {
  const inPatchOrder = patches.filter(matches).sort((a, b) => a.sortOrder - b.sortOrder)
  const bars = [...riggings].sort((a, b) => a.sortOrder - b.sortOrder || a.id - b.id)
  const onBar = new Map<string, FixturePatch[]>(bars.map((bar) => [bar.uuid, []]))
  const noBar: FixturePatch[] = []
  for (const patch of inPatchOrder) {
    const list = patch.riggingUuid != null ? onBar.get(patch.riggingUuid) : undefined
    if (list) list.push(patch)
    else noBar.push(patch)
  }
  const sections: ControlSection[] = bars
    .map((bar) => ({ id: `bar:${bar.uuid}`, title: bar.name, patches: alongBar(bar, onBar.get(bar.uuid)!) }))
    .filter((section) => section.patches.length > 0)
  if (noBar.length > 0) sections.push({ id: 'no-bar', title: ON_NO_BAR, patches: noBar })
  return sections
}

function alongBar(bar: RiggingDto, patches: FixturePatch[]): FixturePatch[] {
  const placed = patches.filter((p) => p.stageX != null).sort((a, b) => a.stageX! - b.stageX!)
  const unplaced = patches.filter((p) => p.stageX == null)
  return [...(barDirectionOf(bar).descending ? placed.reverse() : placed), ...unplaced]
}

const ADDRESS_QUERY = /^(\d+)\s*[/.-]\s*(\d*)$/

/**
 * Whether [patch] answers Control's filter: [query] in its name or key, case ignored, or an address,
 * `2/14` (or `2-14`, `2.14`) for a patch in universe 2 whose channels take in 14, and `2/` for any
 * patch in universe 2. An empty query keeps everything. The universe matches in every subnet, since
 * the desk spells an address without one (`formatPatchAddress`).
 */
export function patchMatches(patch: FixturePatch, query: string): boolean {
  const q = query.trim().toLowerCase()
  if (q === '') return true
  if (patch.displayName.toLowerCase().includes(q) || patch.key.toLowerCase().includes(q)) return true
  const address = ADDRESS_QUERY.exec(q)
  if (address == null || Number(address[1]) !== patch.universe) return false
  if (address[2] === '') return true
  const channel = Number(address[2])
  return channel >= patch.startChannel && channel < patch.startChannel + Math.max(1, patch.channelCount ?? 1)
}

/** Whether [group] answers Control's filter: [query] in its name, case ignored. */
export function groupMatches(group: GroupSummary, query: string): boolean {
  return group.name.toLowerCase().includes(query.trim().toLowerCase())
}
