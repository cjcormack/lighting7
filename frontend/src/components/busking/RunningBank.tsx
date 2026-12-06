import { useMemo } from 'react'
import { cn } from '@/lib/utils'
import type { BuskBank as BuskBankModel } from '@/api/buskApi'
import type { CueStack } from '@/api/cueStacksApi'
import { setBank, type BankAddress } from '@/lib/buskLayout'
import { highlightRunningCards, highlightStackPads, useRunningCardsHighlight } from '@/lib/buskHighlight'
import { requestRunningReveal } from '@/lib/runningPanel'
import { useBuskEdit } from './BuskEditProvider'
import { BankHeaderSwitch, BankMenu, EditingBankHeader, useBankFrame } from './BuskBank'
import { HighlightRing } from './BuskPad'
import { RunningCard, revealRunningCard, runningStacks, type RunningControls } from './RunningStrip'

/**
 * A **Running bank**: a bank of kind `RUNNING`, placed on a page like any bank, holding the live
 * stacks' cards in place of pads. It has one height whatever is running: the cards sit in one row
 * that scrolls sideways, and with none to show a placeholder of the card's height stands in their
 * place, so a GO or a Release never moves the pads around it.
 *
 * With `offPageOnly` it leaves out the stacks that have a stack pad on the page, since the pad
 * already shows the run; the header counts them, and a tap on the count highlights those pads.
 * Editing, it draws the placeholder rather than live cards, so it reads as a place to move and
 * resize, and `solo` and `flow` are neither shown nor read.
 */

const NO_STACKS: readonly CueStack[] = []

export function RunningBank({
  bank,
  at,
  onPageStackIds,
  running,
}: {
  bank: BuskBankModel
  at: BankAddress
  /** The stacks with a stack pad on the page (`stackIdsOnPage`). */
  onPageStackIds: ReadonlySet<number>
  running?: RunningControls
}) {
  const { editing, commit } = useBuskEdit()
  const { setBankRef, isDragging, dragHandle, underStrip } = useBankFrame(bank, at)
  const stacks = running?.stacks ?? NO_STACKS
  const playheadStackId = running?.playheadStackId ?? null
  const { shown, onPage } = useMemo(() => {
    const live = runningStacks(stacks, playheadStackId)
    if (!bank.offPageOnly) return { shown: live, onPage: [] }
    return {
      shown: live.filter((s) => !onPageStackIds.has(s.id)),
      onPage: live.filter((s) => onPageStackIds.has(s.id)),
    }
  }, [stacks, playheadStackId, bank.offPageOnly, onPageStackIds])

  const countButton =
    onPage.length > 0 ? (
      <button
        type="button"
        onClick={() => highlightStackPads(onPage.map((s) => s.id))}
        className="shrink-0 rounded px-1 text-[10px] text-muted-foreground underline-offset-2 hover:text-foreground hover:underline"
      >
        {onPage.length} on this page
      </button>
    ) : null

  return (
    <>
      <div
        ref={setBankRef}
        data-running-bank
        data-running-cards
        role="region"
        aria-label={bank.name || 'Running'}
        className={cn(
          'relative flex min-w-0 flex-col gap-2 rounded-[10px] border bg-muted/15 p-2.5',
          isDragging && 'opacity-40',
        )}
      >
        {editing ? (
          <EditingBankHeader bank={bank} at={at} dragHandle={dragHandle}>
            <BankHeaderSwitch
              label="Only stacks off this page"
              ariaLabel={`Only stacks off this page in ${bank.name || 'Running'}`}
              checked={bank.offPageOnly}
              onToggle={() => commit((page) => setBank(page, at, { offPageOnly: !bank.offPageOnly }))}
            />
            <BankMenu bank={bank} at={at} withFlow={false} />
          </EditingBankHeader>
        ) : (
          <div className="flex min-h-5 items-center gap-2">
            <span className="flex-1 truncate text-[11px] font-semibold">{bank.name}</span>
            {countButton}
          </div>
        )}
        {/* 148px of card plus room for a sideways scrollbar, so one appearing moves nothing. */}
        <div data-running-body className="h-[160px]">
          {editing ? (
            <RunningPlaceholder title={bank.name || 'Running'} line="Live stacks appear here when you finish editing." />
          ) : shown.length === 0 ? (
            onPage.length > 0 ? (
              <RunningPlaceholder title="Nothing else running" count={countButton} />
            ) : (
              <RunningPlaceholder
                title="Nothing running"
                line={bank.offPageOnly ? 'Stacks started from MIDI, the Show view or another page appear here.' : null}
              />
            )
          ) : (
            <div className="flex h-full items-start gap-2 overflow-x-auto overflow-y-hidden overscroll-contain [scrollbar-width:thin]">
              {shown.map((stack) => (
                <RunningCard
                  key={stack.id}
                  stack={stack}
                  playhead={stack.id === playheadStackId}
                  onGo={() => running?.onGo(stack.id)}
                  onBack={() => running?.onBack(stack.id)}
                  onRelease={() => running?.onRelease(stack.id)}
                  onShowView={() => running?.onShowView()}
                />
              ))}
            </div>
          )}
        </div>
        <RunningCardsRing className="rounded-[10px]" />
      </div>
      {underStrip}
    </>
  )
}

function RunningPlaceholder({
  title,
  line = null,
  count = null,
}: {
  title: string
  line?: string | null
  count?: React.ReactNode
}) {
  return (
    <div
      data-running-placeholder
      className="flex h-[148px] flex-col items-center justify-center gap-1 rounded-lg border border-dashed px-3 text-center"
    >
      <span className="flex items-center gap-1 text-[12px] font-medium text-muted-foreground">
        {title}
        {count != null && <span aria-hidden>·</span>}
        {count}
      </span>
      {line != null && <span className="text-[11px] text-muted-foreground/80">{line}</span>}
    </div>
  )
}

/** The ring the line draws round the page's running cards when it finds no card for its stack. */
export function RunningCardsRing({ className }: { className?: string }) {
  return <HighlightRing generation={useRunningCardsHighlight()} className={className} />
}

/** Where a cue pad's *in Chase A* line took the operator. */
export type StackRevealedAt = 'card' | 'pad' | 'panel' | 'cards' | 'nowhere'

/**
 * The cue pad's *in Chase A* line, over the busk column [root]: the stack's card on the page, in a
 * Running bank or the strip drawn in its place; else the stack's own pad on the page, scrolled to and
 * highlighted; else the Running overview panel, opened at the card, where the panel can be drawn and
 * no Running bank keeps it shut; else the page's running cards, scrolled to and highlighted.
 */
export function revealStackOnPage(root: ParentNode | null, stackId: number): StackRevealedAt {
  if (revealRunningCard(root, stackId)) return 'card'
  const pad = root?.querySelector<HTMLElement>(`[data-busk-stack-pad="${stackId}"]`)
  if (pad != null) {
    pad.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' })
    highlightStackPads([stackId])
    return 'pad'
  }
  if (requestRunningReveal(stackId)) return 'panel'
  const cards = root?.querySelector<HTMLElement>('[data-running-cards]')
  if (cards == null) return 'nowhere'
  cards.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' })
  highlightRunningCards()
  return 'cards'
}
