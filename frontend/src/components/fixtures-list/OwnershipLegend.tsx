import { AudioWaveform, Layers } from 'lucide-react'
import { cn } from '@/lib/utils'
import { LegendSwatch, SheetPage } from '@/components/sheet/SheetPage'
import { LENS_CHIP_FACE, lensChipTone } from './lensChip'
import { CoveredCorner } from './CellMarkPill'
import { OWNERSHIP_LABELS, cellSourceClass, layerCellClass, lookLayerCellClass, ownershipCellClass, referenceCellClass } from './ownership'
import {
  LAYER_LEGEND_GLOSS,
  LAYER_LEGEND_ORDER,
  LEGEND_GLOSS,
  LEGEND_ORDER,
  LEGEND_SHORT,
  LENS_HELD_GLOSS,
  LENS_HELD_SHORT,
  LOOK_LAYER_LEGEND_GLOSS,
  LOOK_LAYER_LEGEND_SHORT,
  REFERENCE_LEGEND_GLOSS,
  REFERENCE_LEGEND_SHORT,
  VALUES_LEGEND_GLOSS,
  VALUES_LEGEND_MARKS,
  VALUES_LEGEND_ORDER,
  VALUES_LEGEND_SHORT,
} from './ownershipLegendModel'
import type { LayerLegendKey, ValuesLegendKey } from './ownershipLegendModel'
import type { CellState } from './scopedCellValue'
import type { CellOwnership, CellOwnershipSource } from './useRowOwnership'

/**
 * The key beneath the value grid — **a 22px footer** since the space plan's session 1.
 *
 * Each swatch is styled by the **real** `ownershipCellClass`, not a hand-copied colour, so
 * retuning a ring moves the legend with it. The tints are navigational — clicking a tinted cell
 * jumps the grid's scope to whatever won it — which is exactly why they have to be learnable.
 *
 * It used to wrap onto as many lines as it needed, below a grid that had no height to spare. Now
 * it is one line that never wraps, it carries the row and selection counts at its left, and the
 * long glosses appear only at `@[1100px]` — below that the swatches carry them on their `title`,
 * which is the plan's rule for every sentence this session moved: on hover, not gone.
 *
 * Narrower still, it **drops whole items rather than letting the row clip them**: the header word
 * at `@[760px]`, the held-back chip at `@[620px]`, the trailing layer badge at `@[520px]`. The row is `overflow-hidden` with every
 * item `shrink-0`, so anything that does not fit is otherwise sliced off mid-word with no ellipsis
 * and nothing to say it existed — and the counts, which are leftmost and the only thing here that
 * changes minute to minute, are what has to survive to the last.
 */
export function OwnershipSwatch({ source }: { source: CellOwnershipSource }) {
  return (
    <LegendSwatch
      className={cn(
        source === 'baseline' ? 'bg-muted' : ownershipCellClass(swatchOwnership(source)),
        // The badge the cell wears, so the legend teaches the mark and not only the ring.
        source === 'fx' && 'bg-violet-500/90 text-white',
      )}
    >
      {source === 'fx' && <AudioWaveform className="size-2.5" />}
    </LegendSwatch>
  )
}

export function OwnershipLegend({
  className,
  fixtureCount,
  selectedCount,
}: LegendCountProps & { className?: string }) {
  return (
    <LegendFooter className={className} fixtureCount={fixtureCount} selectedCount={selectedCount}>
      <span className="hidden font-medium @[760px]:inline">Owned by</span>
      {LEGEND_ORDER.map((source) => (
        <FooterSource key={source} source={source} />
      ))}
      {/* Hidden below `@[520px]` rather than left to be clipped: the row is `overflow-hidden` and
          every item is `shrink-0`, so the alternative is these sliced off mid-word with nothing
          saying they were there. They are the items furthest from the counts, and the cells carry
          their pills, so they are the right ones to drop first. */}
      <FooterReference />
      <span className="hidden shrink-0 items-center gap-1.5 @[520px]:flex" title={LOOK_LAYER_LEGEND_GLOSS}>
        <LookLayerSwatch />
        <span className="@[1100px]:hidden">{LOOK_LAYER_LEGEND_SHORT}</span>
        <span className="hidden @[1100px]:inline">{LOOK_LAYER_LEGEND_GLOSS}</span>
      </span>
    </LegendFooter>
  )
}

/** One ownership source in the footer; an effect's brings its held-back twin. */
function FooterSource({ source, className }: { source: CellOwnershipSource; className?: string }) {
  return (
    <>
      <span
        title={OWNERSHIP_LABELS[source]}
        className={cn('flex shrink-0 items-center gap-1.5', source === 'baseline' && 'opacity-62', className)}
      >
        {source === 'fx' ? <LensChipSample held={false} /> : <OwnershipSwatch source={source} />}
        <span className="@[1100px]:hidden">{LEGEND_SHORT[source]}</span>
        <span className="hidden @[1100px]:inline">{LEGEND_GLOSS[source]}</span>
      </span>
      {source === 'fx' && (
        <span title={LENS_HELD_GLOSS} className="hidden shrink-0 items-center gap-1.5 @[620px]:flex">
          <LensChipSample held />
          <span className="@[1100px]:hidden">{LENS_HELD_SHORT}</span>
          <span className="hidden @[1100px]:inline">{LENS_HELD_GLOSS}</span>
        </span>
      )}
    </>
  )
}

function FooterReference() {
  return (
    <span
      className="ml-auto hidden shrink-0 items-center gap-1.5 @[520px]:flex"
      title={REFERENCE_LEGEND_GLOSS}
    >
      <ReferenceSwatch />
      <span className="@[1100px]:hidden">{REFERENCE_LEGEND_SHORT}</span>
      <span className="hidden @[1100px]:inline">{REFERENCE_LEGEND_GLOSS}</span>
    </span>
  )
}

/** The marks this longer key drops first where the footer cannot hold every item. */
const VALUES_MARK_CLASS: Partial<Record<CellOwnershipSource, string>> = {
  cue: 'hidden @[700px]:flex',
  baseline: 'hidden @[860px]:flex',
}

/** The footer key under *All* and *Yours*. */
export function ValuesLegend({
  className,
  fixtureCount,
  selectedCount,
}: LegendCountProps & { className?: string }) {
  return (
    <LegendFooter className={className} fixtureCount={fixtureCount} selectedCount={selectedCount}>
      <span className="hidden font-medium @[760px]:inline">Set by</span>
      {VALUES_LEGEND_ORDER.map((key) => (
        <span key={key} title={VALUES_LEGEND_GLOSS[key]} className="flex shrink-0 items-center gap-1.5">
          <ValuesSwatch legendKey={key} />
          <span className="@[1100px]:hidden">{VALUES_LEGEND_SHORT[key]}</span>
          <span className="hidden @[1100px]:inline">{VALUES_LEGEND_GLOSS[key]}</span>
        </span>
      ))}
      {VALUES_LEGEND_MARKS.map((source) => (
        <FooterSource key={source} source={source} className={VALUES_MARK_CLASS[source]} />
      ))}
      <FooterReference />
    </LegendFooter>
  )
}

function ValuesSwatch({ legendKey }: { legendKey: ValuesLegendKey }) {
  return (
    <LegendSwatch className={cn('relative', cellSourceClass(legendKey === 'layer' ? { kind: 'layer', name: null } : { kind: 'own' }))}>
      {legendKey === 'covers' && <CoveredCorner />}
    </LegendSwatch>
  )
}

/** The two counts every legend leads with. Optional so the plain lists can mount one without. */
interface LegendCountProps {
  /** Fixture rows currently in the grid, after the filter. */
  fixtureCount?: number
  /** Visibly selected rows — the same set the selection toolbar gates on. */
  selectedCount?: number
}

/**
 * The shared footer shape: the shell's 22px footer (`SheetPage.Footer`), never wrapping.
 *
 * Both legends use it so they cannot drift into two different footers — they occupy the same slot
 * and swap only on the scope.
 *
 * The footer is the `@container` and every width query is on a descendant, since a query container
 * is the nearest ancestor and never the element itself. It measures **the footer's own column**
 * rather than the page, because fitting inside the grid column is the actual question: measuring
 * the page would show the long glosses at 1180 of viewport, where the column is 712 and they clip
 * mid-word. So at 1440 and at 1180 this draws `LEGEND_SHORT`, which is exactly what the `Main` and
 * `TabletLandscape` artboards draw, and the long glosses arrive on a wider desk.
 */
function LegendFooter({
  className,
  fixtureCount,
  selectedCount,
  children,
}: LegendCountProps & { className?: string; children: React.ReactNode }) {
  return (
    <SheetPage.Footer className={className}>
      {fixtureCount != null && (
        <span className="shrink-0 tabular-nums">
          {fixtureCount} fixture{fixtureCount === 1 ? '' : 's'}
          {selectedCount != null && selectedCount > 0 && ` · ${selectedCount} selected`}
        </span>
      )}
      {children}
    </SheetPage.Footer>
  )
}

/** The FX lens chip as a cell wears it (`CellFxLens`): what the programmer's cells show for an effect. */
function LensChipSample({ held }: { held: boolean }) {
  return (
    <span aria-hidden className={cn(LENS_CHIP_FACE, 'shrink-0', lensChipTone(held))}>
      <AudioWaveform className="size-2" />½
    </span>
  )
}

/** A reference of yours, as a cell draws it: your ring under the reference's teal edge (D18). */
function ReferenceSwatch() {
  return (
    <LegendSwatch
      className={cn(
        ownershipCellClass(swatchOwnership('programmer')),
        referenceCellClass({ count: 1, of: 1, severalPalettes: false }),
      )}
    />
  )
}

/** A Look layer's value, as a cell draws it (D19). */
function LookLayerSwatch() {
  return (
    <LegendSwatch className={lookLayerCellClass({ mixed: false })}>
      <Layers aria-hidden="true" className="size-2.5" />
    </LegendSwatch>
  )
}

/** The minimal ownership a swatch needs: uniform, touched, no group and no layer. */
function swatchOwnership(source: CellOwnershipSource): CellOwnership {
  return { source, touched: true, isUniform: true, owners: [] }
}

/**
 * The key beneath the grid while a Look layer is focused.
 *
 * Same construction as its sibling — swatches styled by the real `layerCellClass` — so the two
 * legends cannot drift from the cells they describe.
 */
export function LayerLegend({
  className,
  fixtureCount,
  selectedCount,
}: LegendCountProps & { className?: string }) {
  return (
    <LegendFooter className={className} fixtureCount={fixtureCount} selectedCount={selectedCount}>
      <span className="hidden font-medium @[420px]:inline">In this look</span>
      {LAYER_LEGEND_ORDER.map((key) => (
        <span
          key={key}
          title={LAYER_LEGEND_GLOSS[key]}
          className="flex shrink-0 items-center gap-1.5"
        >
          <LayerSwatch legendKey={key} />
          {/* No short form: these four are already short, and unlike the ownership glosses there
              is no longer sentence to trade against. They stay whole at every width. */}
          {LAYER_LEGEND_GLOSS[key]}
        </span>
      ))}
    </LegendFooter>
  )
}

function swatchState(key: LayerLegendKey): CellState {
  switch (key) {
    case 'set':
      return { value: SWATCH_VALUE, editable: true }
    case 'unset':
      return { editable: true }
    case 'inert':
      return { editable: false, tone: 'inert' }
    case 'untargeted':
      return { editable: false, tone: 'untargeted' }
  }
}

/** Any value at all — `layerCellClass` only asks whether one is present. */
const SWATCH_VALUE = { kind: 'slider', min: 255, max: 255, isUniform: true } as const

function LayerSwatch({ legendKey }: { legendKey: LayerLegendKey }) {
  return (
    <LegendSwatch
      className={layerCellClass(swatchState(legendKey)) || 'bg-muted'}
    />
  )
}

/**
 * The same key, stacked — for the phone, where the 22px footer is not rendered at all and the
 * grid's toolbar offers a key button instead (space plan D8).
 *
 * A separate shape rather than a `vertical` prop on the footer, because the footer's whole
 * construction *is* the horizontal one: one 22px line, `overflow-hidden`, every item `shrink-0`,
 * and three width queries deciding which words survive. None of that means anything in a popover,
 * where there is room for the long gloss and no reason to drop an item. What the two share is the
 * part that must not drift: both style their swatches with the **real** `ownershipCellClass` /
 * `layerCellClass`, through the two components above.
 */
export function OwnershipKey() {
  return (
    <KeyList heading="Owned by">
      {LEGEND_ORDER.map((source) => (
        <KeySource key={source} source={source} />
      ))}
      <li className="flex items-center gap-2">
        <ReferenceSwatch />
        {REFERENCE_LEGEND_GLOSS}
      </li>
      <li className="flex items-center gap-2">
        <LookLayerSwatch />
        {LOOK_LAYER_LEGEND_GLOSS}
      </li>
    </KeyList>
  )
}

function KeySource({ source }: { source: CellOwnershipSource }) {
  return (
    <>
      <li className="flex items-center gap-2">
        {source === 'fx' ? <LensChipSample held={false} /> : <OwnershipSwatch source={source} />}
        <span className={cn(source === 'baseline' && 'opacity-62')}>{LEGEND_GLOSS[source]}</span>
      </li>
      {source === 'fx' && (
        <li className="flex items-center gap-2">
          <LensChipSample held />
          {LENS_HELD_GLOSS}
        </li>
      )}
    </>
  )
}

/** The same key as [ValuesLegend], stacked for the phone. */
export function ValuesKey() {
  return (
    <KeyList heading="Set by">
      {VALUES_LEGEND_ORDER.map((key) => (
        <li key={key} className="flex items-center gap-2">
          <ValuesSwatch legendKey={key} />
          {VALUES_LEGEND_GLOSS[key]}
        </li>
      ))}
      {VALUES_LEGEND_MARKS.map((source) => (
        <KeySource key={source} source={source} />
      ))}
      <li className="flex items-center gap-2">
        <ReferenceSwatch />
        {REFERENCE_LEGEND_GLOSS}
      </li>
    </KeyList>
  )
}

function KeyList({ heading, children }: { heading: string; children: React.ReactNode }) {
  return (
    <div className="flex flex-col gap-1.5 text-[11px] text-muted-foreground">
      <p className="text-[9px] font-bold uppercase tracking-[0.1em]">{heading}</p>
      <ul className="flex flex-col gap-1.5">{children}</ul>
    </div>
  )
}
