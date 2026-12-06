import { createContext, useContext } from 'react'
import { TargetFixtureSheet, type SheetTarget } from '@/components/fixtureSheet/TargetFixtureSheet'
import type { RenderTile } from '@/lib/buskRig'

/** What *Fixture sheet…* opens: a fixture's sheet, or a group's. */
export type BuskSheetTarget = SheetTarget

/**
 * The sheet a rig tile opens (D21): a group tile its group's sheet, every other tile its fixture's —
 * a cell or a run is one fixture's heads, and the sheet's head strip is where a head is picked.
 */
export function sheetTargetOfTile(tile: RenderTile): BuskSheetTarget {
  return tile.kind === 'group' ? { type: 'group', name: tile.group.name } : { type: 'fixture', key: tile.patch.key }
}

/**
 * The rig band's door to the sheet: `RigTile` reads it to draw *Fixture sheet…* in its menu, and
 * draws no item where nothing provides it (a tile mounted outside the band).
 */
export const BuskFixtureSheetContext = createContext<((target: BuskSheetTarget) => void) | null>(null)

export function useOpenBuskFixtureSheet(): ((target: BuskSheetTarget) => void) | null {
  return useContext(BuskFixtureSheetContext)
}

/**
 * **The fixture sheet over the busk view** (fixture-fx-sheets plan D21, `BuskProgrammer.dc.html`):
 * D1's sheet — or the group sheet for a group tile — opened from a rig tile's *Fixture sheet…*, to
 * see one head's layers and clear what it holds without leaving the busk view. Modal, since it opens
 * from a menu (`TargetFixtureSheet`).
 */
export function BuskFixtureSheet({ target, onClose }: { target: BuskSheetTarget | null; onClose: () => void }) {
  return (
    <TargetFixtureSheet
      target={target}
      onClose={onClose}
      modal
      description="The values, FX and layers of what this rig tile holds"
      marker="busk-fixture-sheet"
    />
  )
}
