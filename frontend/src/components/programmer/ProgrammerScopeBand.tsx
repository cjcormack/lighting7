import { ChevronDown, Eye, Hand, SquareStack, type LucideIcon } from 'lucide-react'
import { cn, labelUnlessCompact } from '@/lib/utils'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { ToggleGroup, ToggleGroupItem } from '@/components/ui/toggle-group'
import { LookNameBadge } from '@/components/looks/LookNameBadge'
import { FAMILY_LABELS, parseAttributeMask } from '@/lib/attributeFamily'
import { useProgrammerLayersQuery } from '@/store/programmer'
import { useLookSaveState } from './LookRowStore'
import { useFocusedPaletteLayer } from './FocusedPaletteLayer'
import { useLocalValueCount } from './useLocalFamilyCounts'
import { useProgrammerScope, useProgrammerScopeActions, type ProgrammerScope } from './ProgrammerScope'
import type { LookSaveState } from './LookRowStore'
import { useCommandDoor } from './commandDoors'

const SAVE_LABELS: Record<Exclude<LookSaveState, 'clean'>, string> = {
  dirty: 'Unsaved',
  saving: 'Saving…',
  error: 'Save failed — the look is unchanged on the desk',
}

/**
 * What the grid below is pointed at, and — in layer scope — what that layer asserts. **Row B's
 * left end.**
 *
 * It sits *inside* `ProgrammerGrid`'s `renderToolbar` slot, above the filter, for two reasons: the
 * scope is a fact about the grid and not about the page; and a band of its own would be one more
 * line above the first fixture row on a page whose grid is the point.
 *
 * **The sentences are not deleted — they are the pills' `title`s**, and the layer arm's three
 * separate spans (`asserts …`, `n targets`, the save state) collapse into one muted line that
 * truncates. The `LookNameBadge` stays, and it is *in the last pill* rather than beside the
 * group: the pill is what says "you are looking at one layer", and the layer's name is the answer
 * to which one.
 *
 * One line does go, and the plan records it as a cut: *"Click a tinted cell to jump to whatever
 * won it"* was the only place that gesture was taught, and a `title` on the Output pill is thinner
 * than a sentence on screen. If a desk pass shows nobody finds it, the answer is a first-visit
 * hint (`FU-PROG-OUTPUT-JUMP-HINT`), not the sentence back.
 *
 * The layer segment appears only while a layer is focused. Focusing happens on the Stack table's
 * row — a picker here would be a second way to say the same thing, and the table is the one that
 * shows order, mask and amount alongside.
 *
 * **Where row B cannot hold the pills they are one menu**, its button the scope that is on. The row's
 * other controls, gaps and inset are 314px with the key and 276 without it, as in layer scope: the
 * three pills (98) fit from `@[414px]`, and with the layer pill (186) from `@[464px]`. The button is
 * the one thing on the row that gives, so a long layer name truncates in it.
 *
 * **Below `@[600px]` the layer pill is capped at 88 and `Unsaved` / `Saving…` are a grey dot** on it
 * or on the menu's button, with the word kept `sr-only`. **`Save failed` keeps its word at every
 * width**, for the reason on `layerDetail` below — a failed write must never be a casualty of
 * width, and a dot cannot say *failed*.
 *
 * `compact` takes the menu whatever the width. It exists for the short-height arm (space plan D8),
 * where this band shares one 40px line with the whole of row A: the row is then short of width for a
 * reason its container's width does not show.
 */
export function ProgrammerScopeBand({ compact = false }: { compact?: boolean }) {
  const scope = useProgrammerScope()
  const actions = useProgrammerScopeActions()
  const { data: layers } = useProgrammerLayersQuery()
  const saveState = useLookSaveState()
  const ownCount = useLocalValueCount()
  const focusedPalette = useFocusedPaletteLayer()

  // ⌘K's half of the pills (programmer-toolbar plan D13): the ones not on.
  useCommandDoor('scope', () =>
    scope == null || actions == null
      ? []
      : [
          {
            id: 'programmer.scope.all',
            group: 'programmer',
            label: 'Show All',
            hint: 'your values and the Looks beneath them',
            keywords: ['all', 'scope', 'looks', 'record'],
            canAct: scope.kind !== 'all',
            run: () => actions.setScope({ kind: 'all' }),
          },
          {
            id: 'programmer.scope.yours',
            group: 'programmer',
            label: 'Show Yours',
            hint: `${ownCount} value${ownCount === 1 ? '' : 's'} you set`,
            keywords: ['yours', 'scope', 'mine', 'own'],
            canAct: scope.kind !== 'yours',
            run: () => actions.setScope({ kind: 'yours' }),
          },
          {
            id: 'programmer.scope.output',
            group: 'programmer',
            label: 'Show Output',
            hint: 'everything composed, read-only',
            keywords: ['output', 'scope', 'composed', 'cook'],
            canAct: scope.kind !== 'output',
            run: () => actions.setScope({ kind: 'output' }),
          },
        ],
  )

  if (!scope || !actions) return null

  // `lookName` rides on the layer frame, so naming the focused Look costs no second query — and
  // the stack this reads is the same broadcast the Stack table draws, so the two cannot disagree.
  const layer = scope.kind === 'layer' ? layers?.find((l) => l.layerId === scope.layerId) : undefined
  const mask = parseAttributeMask(layer?.attributeMask)

  // The two spans the band used to spend a line on, as one. Order is what the operator asks in
  // order: what does this layer assert, and onto what.
  //
  // **The save state is deliberately not in here.** It was, and that was a regression: this line
  // is hidden below `@[900px]`, which row B reaches on any ordinary desk once the sidebar has
  // taken its share — and a `display:none` element is out of the accessibility tree
  // too, so "Save failed" would have been neither shown nor announced, and its `title` could not be
  // hovered either. What a layer asserts is context you can go and look up; a failed write is the
  // one thing on this row that must never be a casualty of width.
  const layerDetail =
    scope.kind === 'layer'
      ? [
          mask.length === 0
            ? 'asserts every attribute'
            : `asserts ${mask.map((f) => FAMILY_LABELS[f].singular).join(' · ')}`,
          layer && layer.targets.length > 0
            ? `${layer.targets.length} target${layer.targets.length === 1 ? '' : 's'}`
            : "the Look's own targets",
        ].join(' · ')
      : null

  const scopes: { kind: Exclude<ProgrammerScope['kind'], 'layer'>; label: string; does: string; title: string; Glyph: LucideIcon }[] = [
    {
      kind: 'all',
      label: 'All',
      does: 'Show your values and the Looks beneath them',
      title: 'Your values over the Looks you apply — what Record will take.',
      Glyph: SquareStack,
    },
    {
      kind: 'yours',
      label: 'Yours',
      does: 'Show only the values you set',
      title: ownCount === 0 ? 'Only what you set. Nothing yet.' : `Only what you set — ${ownCount} value${ownCount === 1 ? '' : 's'}.`,
      Glyph: Hand,
    },
    {
      kind: 'output',
      label: 'Output',
      does: 'Show the composed output',
      title: 'The cook — read-only. Click a tinted cell to jump to whatever won it.',
      Glyph: Eye,
    },
  ]
  const onScope = (next: string) => {
    if (next === 'all' || next === 'yours' || next === 'output') actions.setScope({ kind: next })
    // A click on the already-selected pill clears the value; ignore it rather than
    // dropping the operator into a scope they didn't ask for.
  }
  const inLayer = scope.kind === 'layer'
  const current = scopes.find(({ kind }) => kind === scope.kind)
  const layerBadge = (
    <LookNameBadge
      name={layer?.source.name}
      missing={layers != null && layer == null}
      isPalette={layer?.source.kind === 'PALETTE'}
      // From the provider rather than a query of this band's own: the grid and the notices
      // need the same answer, and asking three times would be three subscriptions to one
      // list.
      isFx={focusedPalette?.kind === 'fx'}
      className="min-w-0 border-none bg-transparent px-0"
    />
  )
  // The phone's save state: the word beside it is hidden below `@[600px]` and this dot stands in. Not
  // for `error` — that one keeps its word.
  const saveDot = inLayer && (saveState === 'dirty' || saveState === 'saving') && (
    <span
      aria-hidden="true"
      className={cn(
        'absolute -top-0.5 -right-0.5 size-2 rounded-full bg-muted-foreground ring-[1.5px] ring-muted',
        !compact && '@[600px]:hidden',
      )}
    />
  )

  return (
    <div className="flex min-w-0 items-center gap-2 text-xs">
      <DropdownMenu>
        <DropdownMenuTrigger asChild>
          <Button
            variant="outline"
            size="sm"
            data-scope-menu
            aria-label={`Scope: ${current?.label ?? layer?.source.name ?? 'layer'}`}
            title={current?.title ?? "One layer's stored rows — not the rig"}
            className={cn(
              'relative min-w-0 shrink gap-0 px-2',
              inLayer && 'max-w-[140px] gap-1',
              !compact && (inLayer ? '@[464px]:hidden' : '@[414px]:hidden'),
            )}
          >
            {current ? (
              <>
                <current.Glyph className="size-3.5" />
                <span className={cn(labelUnlessCompact(true, ''), 'mx-1')}>{current.label}</span>
              </>
            ) : (
              layerBadge
            )}
            <ChevronDown className="size-3 shrink-0 text-muted-foreground" />
            {saveDot}
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="start">
          <DropdownMenuRadioGroup value={scope.kind} onValueChange={onScope}>
            {scopes.map(({ kind, label, title, Glyph }) => (
              <DropdownMenuRadioItem key={kind} value={kind} title={title}>
                <Glyph className="size-3.5" />
                {label}
              </DropdownMenuRadioItem>
            ))}
            {inLayer && <DropdownMenuRadioItem value="layer">{layerBadge}</DropdownMenuRadioItem>}
          </DropdownMenuRadioGroup>
        </DropdownMenuContent>
      </DropdownMenu>
      {!compact && (
        <ToggleGroup
          type="single"
          size="sm"
          className={cn('hidden shrink-0', inLayer ? '@[464px]:inline-flex' : '@[414px]:inline-flex')}
          value={scope.kind}
          onValueChange={onScope}
        >
          {scopes.map(({ kind, label, does, title, Glyph }) => (
            <ToggleGroupItem key={kind} value={kind} aria-label={does} title={title} className="gap-1.5">
              <Glyph className="size-3.5" />
              <span className="hidden @[520px]:inline">{label}</span>
            </ToggleGroupItem>
          ))}
          {inLayer && (
            <ToggleGroupItem
              value="layer"
              aria-label="Show the focused layer"
              title="One layer's stored rows — not the rig"
              className="relative max-w-[88px] gap-1.5 @[600px]:max-w-[220px]"
            >
              {layerBadge}
              {saveDot}
            </ToggleGroupItem>
          )}
        </ToggleGroup>
      )}

      {layerDetail && (
        <span
          title={layerDetail}
          className="hidden min-w-0 truncate text-muted-foreground @[900px]:inline"
        >
          {layerDetail}
        </span>
      )}

      {/* Said out loud at **every** width, because an edit in this scope is a live write that moves
          every cue layering this Look — and because it lands in steps rather than gliding, which an
          operator watching the stage deserves an explanation for. It keeps its own element and its
          own `role="status"` precisely so no width query can take it away; see the note on
          `layerDetail` above for the regression that folding it into that line caused. */}
      {scope.kind === 'layer' && saveState !== 'clean' && (
        <span
          role="status"
          className={cn(
            'shrink-0 truncate',
            saveState === 'error' ? 'text-destructive' : 'text-muted-foreground',
          )}
        >
          {saveState === 'error' ? (
            SAVE_LABELS[saveState]
          ) : (
            <>
              {/* The word from `@[600px]`, and `sr-only` below it so the status is still announced
                  where the dot on the layer pill is what a sighted operator sees. `compact` keeps
                  it off at every width — deliberately without `labelUnlessCompact`, whose
                  `control-label` hook the folded row brings back on a wrapped line: the dot beside
                  it would then say the same thing twice. */}
              <span aria-hidden="true" className={cn('hidden', !compact && '@[600px]:inline')}>
                {SAVE_LABELS[saveState]}
              </span>
              <span className="sr-only">{SAVE_LABELS[saveState]}</span>
            </>
          )}
        </span>
      )}
    </div>
  )
}
