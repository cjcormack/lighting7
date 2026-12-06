import { useState, type ReactNode } from 'react'
import { ChevronDown, Circle, Eraser, EyeOff, Layers, Palette, Plus, Upload } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'
import { useVenueMode } from '@/store/venues'
import { DESK_OFFLINE_LABEL } from '@/api/wsGesture'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { Tooltip, TooltipContent, TooltipTrigger } from '@/components/ui/tooltip'
import { setProgrammerFade, useProgrammerFade } from '@/lib/programmerFade'
import { programmerSetBlind, useProgrammerSummaryQuery } from '@/store/programmer'
import { useIsDeskConnected } from '@/store/status'
import { useProjectCueStackListQuery } from '@/store/cueStacks'
import { includedCueEntry, includedTargetParts } from '@/lib/includedTarget'
import { useProgrammerSheets } from './ProgrammerSheets'
import { useProgrammerContent } from './useProgrammerContent'
import { NewPaletteFromSelectionSheet } from './NewPaletteFromSelectionSheet'
import { UpdatePaletteFromSelectionSheet } from './UpdatePaletteFromSelectionSheet'
import { AddLookAndInclude } from './AddLook'
import { useMarquee } from '@/components/fixtures-list/marqueeContext'
import { useCommandDoor } from './commandDoors'
import { ProgrammerUndoRedo } from './ProgrammerUndoRedo'
import { useProgrammerClear } from './useProgrammerClear'

/** Fade options for Clear and for entering/leaving Blind, in milliseconds. */
const FADE_OPTIONS = [
  { value: '0', label: 'Snap' },
  { value: '500', label: '0.5s' },
  { value: '1000', label: '1s' },
  { value: '2000', label: '2s' },
  { value: '3000', label: '3s' },
]

/** Clear, Blind and Include's words, which go before Look's and Record's (programmer-toolbar plan D12). */
const MINOR_WORD_CLASS = 'hidden @[1100px]:inline'


/**
 * The programmer's verbs — **the right half of row A**.
 *
 * Brief item 2: `Clear`, fade, `Blind`, `Record`, `Record look`, `Include` and `Update` used to sit
 * in one row as seven identical `variant="outline" size="sm"` peers, so nothing distinguished what
 * *stages* from what *writes*, and "Record" and "Record look" read as a pair when they are two
 * destinations for one act. Three zones under `STAGE · LOAD · SAVE` labels fixed that, and cost a
 * whole extra text line across the page to do it.
 *
 * **The zones are gone, and the labels with them** (`ActionZone` and `Divider` are deleted).
 * Session 1 of the space plan gives the grid the page: this bar shares one 40px row with the
 * source box rather than owning a 68px band of its own, so a 9px label above every control is
 * 20px of every screen spent on a word. Nothing they said was deleted — each label now rides the
 * control it introduced, as that control's hover text:
 *
 *  - **Stage** — leading Clear's *Radix* tooltip rather than a native `title`, because Clear is the
 *    one control here already wrapped in a `TooltipTrigger` and two tooltip mechanisms answering
 *    one hover is a bug, not two explanations. It changes what the rig is doing right now, and
 *    **Blind is its second control**, beside the fade they share. Blind has been in three places:
 *    here, then from session 2b in the `ShowBar` beside blackout (one control in one place on every
 *    view *with* a bar), and then — after the space plan's session 5 took the bar off this page —
 *    nowhere on the programmer at all, which a desk pass found unliveable (`PD-BLIND-ON-PROGRAMMER`).
 *    The answer taken was not to bring the bar back but to notice that Blind was never show
 *    chrome: `ProgrammerSummary.blind` is a programmer fact, so the one toggle is here and every
 *    other view *reports* it through `ProgrammerIndicator`. **This is the only Blind control in the
 *    app**, and `useShowBarProps` deliberately supplies none — it is not a second toggle, and
 *    adding one back to the bar for any host would be the split session 2b ended, from the other
 *    side.
 *  - **Load** — a native `title` on Include, which is not wrapped: never disabled, since it is how
 *    the programmer is filled. + Look beside it fills it too, a Look at a time.
 *  - **Save** — the same, on Record: one primary button with a destination menu, unchanged.
 *
 * `Update` is not here at all — it lives inside the source box, beside the thing it writes to.
 *
 * `sheetControls` is gone too: Groups and Columns are the *grid's* tools, not the programmer's
 * verbs, and they moved to row B where the filter already was.
 *
 * **+ Look** sits between Blind and Include (programmer-toolbar plan D11; `AddLookAndInclude`). The
 * words go in two steps (D12): below `@[1100px]` Clear, Blind and Include lose theirs while Look
 * and Record keep them; below `@[800px]` every control is its icon; below `@[600px]` Look and
 * Include are one **+**, so the bar keeps its phone width. Clear keeps its fade segment throughout,
 * and every control carries an `aria-label`, so the shrink costs a sighted operator a word and a
 * screen reader nothing. Nothing collapses into an overflow kebab — the old
 * bar hid its last four buttons behind a `MoreHorizontal` below `sm`, which put the entire point
 * of the programmer one tap further away on the surface most likely to be used standing up.
 *
 * **The phone's icon arm (space plan D8) needs one thing here, and it is not a word.** Session 4
 * puts rows A and B on icons below `@[600px]`, and 600 is inside the band this bar is already
 * iconic in — the verb that had to change was `Update`, in the source box next door. What the
 * chrome tidy-up added below 600 is the fade trigger dropping its **chevron**, and only that: the
 * value stays, because the fade has to be read before Clear is pressed. That takes the trigger
 * from 86 to 48px and the bar from 325 to 287, and those 38px are what pay for the source box's
 * `Q4 · Update · Revert` on a portrait phone (`ProgrammerSourceStrip` has the row's arithmetic).
 *
 * The container queried is **row A's**, declared by the wrapper in `ProgrammerPage`; this
 * component must not declare one of its own: a query container is the nearest ancestor. In
 * the short-height arm there is no row A and this pair leads row B instead, inside an `@container`
 * `ProgrammerGrid` puts around the two of them — so the queries here measure the ~420px the folded
 * row gives the pair rather than the row's own ~750px, and these four stay icons on an 852×393
 * phone by measurement rather than by luck. Measured with Blind in the bar
 * (`PD-BLIND-ON-PROGRAMMER`) and Undo ahead of Clear (`ProgrammerUndoRedo`): the bar is 325px
 * iconic, and the bar is 287px iconic below `@[600px]` once the fade's chevron goes, which the
 * folded block always is (its container is 419px). The source box could take the remaining 115px,
 * and does not: with nothing included it is as wide as its words (102px for `No source`) and the
 * rest goes to the row's filter field. The two figures that hold unconditionally are this bar's
 * 287 and the container's 419 — `ProgrammerGrid`'s floor for the pair is derived from them.
 */
export function ProgrammerActionBar({ projectId }: { projectId: number }) {
  const { data: summary } = useProgrammerSummaryQuery()
  const { data: stacks } = useProjectCueStackListQuery(projectId)
  const fadeMs = useProgrammerFade()
  const sheets = useProgrammerSheets()
  // Blind is the one control here whose write is gated on the socket. `programmer.setBlind` is a
  // fire-and-forget WS op on a server-owned flag, so a press while the socket is down neither
  // reaches the rig nor moves the button — it just looks broken. The button stays visible (blind is
  // state the operator must keep reading) and only stops taking the press. Clear is a WS op too and
  // is not gated, which predates this; that is its call, not Blind's.
  const deskConnected = useIsDeskConnected()

  const entryCount = summary?.entryCount ?? 0
  const blind = summary?.blind ?? false
  const target = summary?.lastIncluded ?? null
  // The picker's value, subscribed: this component owns the picker, so it re-renders on every move
  // anyway, and Clear and Blind reading one variable is what keeps them fading by the same amount.
  const fade = Number(fadeMs) || 0

  const clearAll = useProgrammerClear(projectId)
  const clear = () => clearAll(fade)

  // Clear releases programmer values, programmer-band FX, held scenery and layers alike: gating it on
  // the entry count alone would leave the documented escape hatch disabled in exactly the case an
  // operator most needs it.
  const { programmerFxCount, sceneryCount, tempoCount, layerCount, hasContent: hasSomethingToClear } =
    useProgrammerContent(projectId)

  // Record reads the programmer, so it is meaningless when the programmer is empty. Include is
  // not: it is how you *fill* the programmer. Held scenery is content: Record writes it into a cue
  // or a Look (scenery-programmer plan D7), and a Look of only the moon is a busk pad that flies it.
  const hasContent = hasSomethingToClear
  // A venue's programmer is for testing and focus: Record is off there (venue plan D11), and the
  // desk refuses one with `VENUE_RECORD_OFF` whatever this shows.
  const { isVenue } = useVenueMode(projectId)
  const canRecord = hasContent && !isVenue
  // A Look records no tempo (fx-speed plan D10), so held tempos alone are nothing to record into one.
  const canRecordLook = canRecord && (entryCount > 0 || programmerFxCount > 0 || sceneryCount > 0 || layerCount > 0)
  const canRecordInto = target?.kind === 'LOOK' ? canRecordLook : canRecord

  // *A new palette* (programmer-toolbar plan D2): the selection's heads recorded as a palette. Read
  // through the marquee store, as `useWindowPressPair` reads it, since this row sits outside the
  // grid: the heads a press would land on, and the families the marquee named (null for rows, so
  // the sheet asks). It needs a selection rather than a full programmer, so it keeps the menu open
  // when Record itself has nothing to write; off in a venue, as Record is.
  const press = useMarquee()?.press
  const paletteTargets = press?.targets ?? []
  const canNewPalette = !isVenue && paletteTargets.length > 0
  const [newPaletteOpen, setNewPaletteOpen] = useState(false)
  const [updatePaletteOpen, setUpdatePaletteOpen] = useState(false)

  const includedEntry = includedCueEntry(target, stacks)
  const includedParts = target?.kind === 'CUE' ? includedTargetParts(target) : null
  // The number shown is the entry's the cue was included from, where the stack list has it.
  const includedCue =
    includedParts == null ? null : { ...includedParts, number: includedEntry?.row.cueNumber || includedParts.number }
  const includedStack =
    includedEntry?.stack ??
    (target?.kind === 'CUE' && target.cueStackId != null ? stacks?.find((s) => s.id === target.cueStackId) : undefined)
  // *A new cue after …* places after the include's own entry only (D17), never a row guessed by cue.
  const afterEntryId =
    target?.kind === 'CUE' && target.entryId != null && includedEntry?.row.entryId === target.entryId
      ? target.entryId
      : undefined

  // ⌘K's *Programmer* group (programmer-toolbar plan D13): this row's verbs, each run as its control
  // runs it, and each missing from ⌘K while its control would be disabled.
  const contents = contentsOf(entryCount, sceneryCount, layerCount, programmerFxCount, tempoCount)
  const over = fade > 0 ? `over ${fade / 1000}s` : 'snap'
  const includedLabel = [includedCue?.number, includedCue?.name].filter(Boolean).join(' ')
  const includedLookName = target?.kind === 'LOOK' ? includedTargetParts(target).name : undefined
  useCommandDoor('record', () => [
    {
      id: 'programmer.record',
      group: 'programmer',
      label: 'Record…',
      hint: contents,
      keywords: ['record', 'save', 'cue', 'store'],
      canAct: canRecord,
      run: () => sheets.openRecord(),
    },
    {
      id: 'programmer.recordIncluded',
      group: 'programmer',
      label:
        target?.kind === 'LOOK'
          ? `Record into ${includedLookName}`
          : `Record into ${includedLabel || 'the included cue'}`,
      hint: target?.kind === 'LOOK' ? 'the Look you are editing' : 'the cue you are editing',
      keywords: ['record', 'merge', 'update', 'cue', 'look'],
      canAct: canRecordInto && target != null,
      run: () => {
        if (target != null) sheets.openRecordInto(target)
      },
    },
    {
      id: 'programmer.recordLook',
      group: 'programmer',
      label: 'Record a new Look…',
      hint: contents,
      keywords: ['record', 'look', 'save'],
      canAct: canRecordLook,
      run: sheets.openRecordLook,
    },
    {
      id: 'programmer.newPalette',
      group: 'programmer',
      label: 'A new palette from the selection…',
      hint: `${paletteTargets.length} head${paletteTargets.length === 1 ? '' : 's'}`,
      keywords: ['palette', 'record', 'save', 'new'],
      canAct: canNewPalette,
      run: () => setNewPaletteOpen(true),
    },
    {
      id: 'programmer.updatePalette',
      group: 'programmer',
      label: 'An existing palette from the selection…',
      hint: `${paletteTargets.length} head${paletteTargets.length === 1 ? '' : 's'}`,
      keywords: ['palette', 'record', 'update', 'fix', 'existing'],
      canAct: canNewPalette,
      run: () => setUpdatePaletteOpen(true),
    },
  ])
  useCommandDoor('clear', () => [
    {
      id: 'programmer.clear',
      group: 'programmer',
      label: 'Clear the programmer',
      hint: `${contents} · ${over}`,
      keywords: ['clear', 'release', 'empty', 'reset'],
      canAct: hasSomethingToClear,
      run: clear,
    },
  ])
  useCommandDoor('blind', () => [
    {
      id: 'programmer.blind',
      group: 'programmer',
      label: blind ? 'Blind off' : 'Blind on',
      hint: over,
      keywords: ['blind', 'preview', 'hold'],
      canAct: deskConnected,
      run: () => programmerSetBlind(!blind, fade),
    },
  ])
  useCommandDoor('fade', () =>
    FADE_OPTIONS.map((option) => ({
      id: `programmer.fade.${option.value}`,
      group: 'programmer' as const,
      label: `Programmer fade: ${option.label}`,
      hint: `now ${FADE_OPTIONS.find((o) => o.value === fadeMs)?.label ?? `${fade / 1000}s`}`,
      keywords: ['fade', 'time', 'programmer'],
      canAct: option.value !== fadeMs,
      run: () => setProgrammerFade(option.value),
    })),
  )

  return (
    <div className="flex shrink-0 items-center gap-2">
      <ProgrammerUndoRedo projectId={projectId} />
      <Tooltip>
        <TooltipTrigger asChild>
          {/* Wrapped so the disabled state can still explain itself. */}
          <div className="inline-flex h-8 items-stretch overflow-hidden rounded-md border">
            <button
              type="button"
              disabled={!hasSomethingToClear}
              onClick={clear}
              aria-label="Clear"
              className="inline-flex items-center gap-1.5 px-2.5 text-xs font-medium transition-colors hover:bg-accent disabled:pointer-events-none disabled:opacity-50"
            >
              <Eraser className="size-3.5" />
              <span className={MINOR_WORD_CLASS}>Clear</span>
            </button>
            <Select value={fadeMs} onValueChange={setProgrammerFade}>
              <SelectTrigger
                size="sm"
                aria-label="Fade time"
                // Wide enough for "Snap" beside the chevron at the trigger's own padding; at 72px
                // the longest label clipped to "Sna". The fade is the one thing on this row that
                // has to be *read* before Clear is pressed, so the phone's arm keeps the value and
                // drops only the chevron: 48px centred with no padding holds the four mono
                // characters of "Snap" (~29px) with room either side, where 64px with `px-2` and
                // the chevron still in it clipped to "Sna" — which is why the first cut had no
                // narrow arm at all. 86 → 48 is what pays for the source box's phone arm.
                className="h-8 w-[86px] rounded-none border-0 border-l bg-muted/40 font-mono text-xs focus-visible:ring-0 @max-[600px]:w-12 @max-[600px]:justify-center @max-[600px]:px-0 @max-[600px]:[&_svg]:hidden"
              >
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {FADE_OPTIONS.map((opt) => (
                  <SelectItem key={opt.value} value={opt.value}>
                    {opt.label}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>
        </TooltipTrigger>
        {/* The retired **Stage** zone label leads this tooltip rather than sitting on the button
            as a native `title`: this button is the one control here already inside a
            `TooltipTrigger`, and a `title` beside it means the browser's own balloon and Radix's
            floating card both answer one hover. Include and Record carry theirs as `title`s
            because neither is wrapped. */}
        <TooltipContent>
          {'Stage — '}
          {!hasSomethingToClear
            ? 'the programmer is empty'
            : clearSentence(entryCount, programmerFxCount, sceneryCount, layerCount, fade, tempoCount)}
        </TooltipContent>
      </Tooltip>

      {/* Blind: the programmer gated out of the stage output. A native `title` like Include and
          Record, because it is not wrapped in a `TooltipTrigger`; every arm of it leads with the
          Stage label, as Clear's tooltip does. Amber when on, in the SAME classes the
          `ProgrammerIndicator` in the app header uses for the same state — theme-paired, because
          light mode is a real arm here and `amber-300` on a light card is unreadable; that badge is
          the reporter, this is the control. The glyph is fixed: state is `aria-pressed` and the
          wash, as it was on this control before session 2b. It enters and leaves by the fade
          beside Clear. */}
      <Button
        variant="outline"
        size="sm"
        disabled={!deskConnected}
        aria-pressed={blind}
        aria-label="Blind"
        title={
          !deskConnected
            ? `Stage — Blind: ${DESK_OFFLINE_LABEL}, so it cannot be changed`
            : blind
              ? 'Stage — Blind is on: programmer values and FX are held out of the stage output'
              : 'Stage — Blind: edit without the rig showing it'
        }
        onClick={() => programmerSetBlind(!blind, fade)}
        className={cn(
          blind &&
            'border-amber-500/60 bg-amber-500/15 text-amber-700 hover:bg-amber-500/25 hover:text-amber-800 dark:text-amber-300 dark:hover:text-amber-200',
        )}
      >
        <EyeOff className="size-3.5" />
        <span className={MINOR_WORD_CLASS}>Blind</span>
      </Button>

      <AddLookAndInclude
        projectId={projectId}
        onInclude={sheets.openInclude}
        lookWordClass="hidden @[800px]:inline"
        includeWordClass={MINOR_WORD_CLASS}
      />

      <div className="inline-flex h-8 shrink-0 items-stretch overflow-hidden rounded-md">
        <Button
          size="sm"
          disabled={!canRecord}
          onClick={() => sheets.openRecord()}
          title={isVenue ? 'Record is off in a venue' : 'Save'}
          aria-label="Record"
          className="rounded-none px-3 font-semibold"
        >
          <Circle className="size-3 fill-current" />
          <span className="hidden @[800px]:inline">Record</span>
        </Button>
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Button
              size="sm"
              disabled={isVenue}
              aria-label="Record destination"
              className="rounded-none border-l border-primary-foreground/25 px-1.5"
            >
              <ChevronDown className="size-3.5" />
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="start" className="w-[238px]">
            <DropdownMenuLabel className="text-[9px] font-bold uppercase tracking-[0.1em] text-muted-foreground">
              {canRecord ? recordMenuLabel(entryCount, sceneryCount, layerCount, tempoCount) : 'The programmer is empty'}
            </DropdownMenuLabel>
            {target != null && (
              <MenuItem
                disabled={!canRecordInto}
                icon={<Upload className="size-3.5" />}
                title={target.kind === 'LOOK' ? (includedLookName ?? '') : includedLabel}
                sub={target.kind === 'LOOK' ? 'Update the Look you are editing' : 'Update the cue you are editing'}
                onSelect={() => sheets.openRecordInto(target)}
              />
            )}
            {includedStack && (
              <MenuItem
                disabled={!canRecord}
                icon={<Plus className="size-3.5" />}
                title={`A new cue after ${includedCue?.number ?? includedCue?.name ?? 'this one'}`}
                // NOT "becomes Q4.5": the desk numbers it from its place.
                sub={`${includedStack.name} · ${afterEntryId != null ? `directly after ${includedCue?.number ?? includedCue?.name ?? 'it'}` : 'appended'}`}
                onSelect={() => sheets.openRecord({ defaultCueStackId: includedStack.id, afterEntryId })}
              />
            )}
            <MenuItem
              disabled={!canRecordLook}
              icon={<Layers className="size-3.5" />}
              title="A new Look"
              sub="Names its own fixtures"
              onSelect={sheets.openRecordLook}
            />
            <MenuItem
              disabled={!canNewPalette}
              icon={<Palette className="size-3.5" />}
              title="A new palette"
              sub={
                canNewPalette
                  ? `From the selection’s ${paletteTargets.length} head${paletteTargets.length === 1 ? '' : 's'}`
                  : 'Select heads first'
              }
              onSelect={() => setNewPaletteOpen(true)}
            />
            <MenuItem
              disabled={!canNewPalette}
              icon={<Upload className="size-3.5" />}
              title="An existing palette…"
              sub={canNewPalette ? 'Record the selection into it' : 'Select heads first'}
              onSelect={() => setUpdatePaletteOpen(true)}
            />
            <DropdownMenuSeparator />
            <MenuItem
              disabled={!canRecord}
              icon={<Circle className="size-3.5" />}
              title="An existing cue…"
              sub="Pick any cue by name"
              onSelect={() => sheets.openRecord({ existingCue: true })}
            />
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
      <NewPaletteFromSelectionSheet
        open={newPaletteOpen}
        onOpenChange={setNewPaletteOpen}
        projectId={projectId}
        families={press?.askedFamilies ?? null}
        targets={paletteTargets}
      />
      <UpdatePaletteFromSelectionSheet
        open={updatePaletteOpen}
        onOpenChange={setUpdatePaletteOpen}
        projectId={projectId}
        families={press?.askedFamilies ?? null}
        targets={paletteTargets}
      />
    </div>
  )
}

/**
 * What a Clear releases, as its tooltip says it — the one place the programmer states what a Clear
 * will drop (it has no confirmation): *Release 3 programmer values, 1 programmer FX, 1 layer and 2
 * pieces of held scenery over 2s*. Each part only where it is held; the parts joined as a list is read.
 */
export function clearSentence(
  values: number,
  fx: number,
  scenery: number,
  layers: number,
  fadeMs: number,
  tempos = 0,
): string {
  const parts = [
    values > 0 ? `${values} programmer value${values === 1 ? '' : 's'}` : null,
    fx > 0 ? `${fx} programmer FX` : null,
    layers > 0 ? `${layers} layer${layers === 1 ? '' : 's'}` : null,
    scenery > 0 ? `${scenery} piece${scenery === 1 ? '' : 's'} of held scenery` : null,
    tempos > 0 ? `${tempos} held tempo${tempos === 1 ? '' : 's'}` : null,
  ].filter((p): p is string => p != null)
  return ['Release', listOf(parts), fadeMs > 0 ? `over ${fadeMs / 1000}s` : null].filter(Boolean).join(' ')
}

function listOf(parts: string[]): string {
  return parts.length <= 1 ? parts.join('') : `${parts.slice(0, -1).join(', ')} and ${parts[parts.length - 1]}`
}

function MenuItem({
  icon,
  title,
  sub,
  onSelect,
  disabled,
}: {
  icon: ReactNode
  title: string
  sub: string
  onSelect: () => void
  disabled?: boolean
}) {
  return (
    <DropdownMenuItem onSelect={onSelect} disabled={disabled} className="flex items-start gap-2">
      <span className="mt-0.5 text-muted-foreground">{icon}</span>
      <span className="flex min-w-0 flex-col">
        <span className="truncate text-xs font-medium">{title}</span>
        <span className="truncate text-[10.5px] text-muted-foreground">{sub}</span>
      </span>
    </DropdownMenuItem>
  )
}

/**
 * The Record menu's heading: what a Record would write — `Write 3 values into`, `Write 1 layer
 * into`, `Write 2 pieces of scenery into`, or a list of them. Record is enabled for a programmer
 * holding only scenery (scenery-programmer plan D7) or only a layer, and *Write 0 values into* would
 * say it holds nothing.
 */
export function recordMenuLabel(values: number, scenery: number, layers = 0, tempos = 0): string {
  return `Write ${contentsOf(values, scenery, layers, 0, tempos)} into`
}

/** What the programmer holds, as Record's heading and ⌘K say it: *3 values and 1 layer*. */
function contentsOf(values: number, scenery: number, layers: number, fx = 0, tempos = 0): string {
  return listOf(
    [
      values > 0 || (scenery === 0 && layers === 0 && fx === 0 && tempos === 0) ? `${values} value${values === 1 ? '' : 's'}` : null,
      fx > 0 ? `${fx} FX` : null,
      layers > 0 ? `${layers} layer${layers === 1 ? '' : 's'}` : null,
      scenery > 0 ? `${scenery} piece${scenery === 1 ? '' : 's'} of scenery` : null,
      tempos > 0 ? `${tempos} tempo${tempos === 1 ? '' : 's'}` : null,
    ].filter((p): p is string => p != null),
  )
}
