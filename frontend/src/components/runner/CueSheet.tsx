import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { AudioWaveform, Blinds, Layers, Lock, Play, X } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { UnlockShowDialog } from './UnlockShowDialog'
import { CueEditorPane, cuePaneOpenStore, useCuePaneOpen } from './CueEditorPane'
import { paneContentOf, useHeldPaneContent } from './cuePaneContent'
import type { CueEditorTab } from '@/components/cues/editor/cueEditorTab'
import { CueActions, type CueActionRow } from './CueActions'
import { entryRowId, useSheetFollow } from './useSheetFollow'
import { cn } from '@/lib/utils'
import { usePatchProjectCueMutation } from '@/store/cues'
import { usePatchCueStackEntryMutation } from '@/store/cueStacks'
import type { CueEntryPatch } from '@/api/cueStacksApi'
import type { CuePlace } from '@/lib/cuePlaces'
import { SharedCueChip } from './SharedCueChip'
import { EditedSinceGoChip } from '@/components/cues/EditedSinceGo'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { CUE_CURVE_OPTIONS, formatFadeDuration, parseFadeDuration, parseFollowDelay } from '@/lib/cueUtils'
import { formatMs } from '@/lib/formatMs'
import { cueSceneryLines } from '@/lib/scenery'
import { useStageElementListQuery } from '@/store/stageElements'
import { CueSceneryEditor } from '@/components/scenery/CueSceneryEditor'
import { TRACKED_HATCH_CLASS } from '@/components/scenery/trackedHatch'
import { AUTO_CUE_NUMBER_CLASS, canonicalCueNumber, cueNumberColumnChars } from '@/lib/cueNumber'
import { useCueNumberPlacement } from '@/components/cues/CueNumberPlacement'
import { RenumberCuesButton, renumberStartOf, useRenumberCues } from './RenumberCuesButton'
import { CueNumberCell, isRenumberCommit } from './CueNumberCell'
import { TruncateStart } from '@/components/TruncateStart'
import { CueStatePip } from '@/components/cues/CueRowParts'
import { useCueArmLabel } from './cueGoTo'
import { CellSelectionActions } from '@/components/sheet/CellSelectionActions'
import { SpreadPanel, type SpreadPlan } from '@/components/editor/SpreadPanel'
import { SelectionBar } from '@/components/sheet/SelectionBar'
import { ReadOutButton } from '@/components/sheet/ReadOutButton'
import { LegendSwatch, SheetPage } from '@/components/sheet/SheetPage'
import { useCueStackMoveInDarkQuery } from '@/store/cueStacks'
import { useMoveInDarkHeads } from '@/store/moveInDark'
import { darkCellOf, darkCellSentence, darkCellShows, movingNow } from '@/lib/moveInDark'
import { DarkCellFace, DarkChip } from '@/components/cues/moveInDarkMarks'
import type { MoveInDarkPlanEntry } from '@/api/cueStacksApi'

/**
 * The live and standby rows' tints — one constant each, worn by the row *and* by its legend
 * swatch, so retuning a row moves the key with it (`LegendSwatch`'s contract).
 */
const LIVE_ROW_CLASS = 'bg-green-500/[0.08] shadow-[inset_3px_0_0_rgb(34,197,94)]'
const STANDBY_ROW_CLASS = 'bg-blue-500/[0.06] shadow-[inset_3px_0_0_rgb(59,130,246)]'
import { SheetTable } from '@/components/sheet/SheetTable'
import { useSheet } from '@/components/sheet/useSheet'
import type { SheetKeyRefusal } from '@/components/sheet/useSheetKeyboard'
import { OptionCell, type SheetOption } from '@/components/sheet/cells/OptionCell'
import { TextCell } from '@/components/sheet/cells/TextCell'
import { PHONE_FOLDED_CLASS, WORD_CLASS } from '@/components/sheet/toolbarFolds'
import { dragGroupOf, listNames, type SheetColumn, type SheetRow } from '@/components/sheet/sheetModel'
import { isCueRow, type CueStack, type CueStackCueEntry, type CueStackCueRow } from '@/api/cueStacksApi'

export type CueColumnKey = 'cueNumber' | 'name' | 'fade' | 'curve' | 'follow' | 'dark' | 'book' | 'layers' | 'fx' | 'scenery' | 'notes'

/**
 * One row of the stack's list — an **entry**: a cue, or a marker drawn as a divider. Keyed by the
 * entry id, since a marker has no cue id and the two id spaces overlap.
 */
export interface CueSheetRow extends SheetRow {
  entry: CueStackCueEntry
}

/**
 * The cue a row places. The kit never asks a column about a divider (`takesValue`, `SheetTable`'s
 * divider arm, the selectable-row filter), so every column reads its row through this, and a
 * marker reaching one is a broken invariant rather than a value to draw.
 */
function cueOf(row: CueSheetRow): CueStackCueRow {
  if (!isCueRow(row.entry)) throw new Error(`marker row ${row.id} reached a cue column`)
  return row.entry
}

const CURVE_OPTIONS: SheetOption[] = [...CUE_CURVE_OPTIONS]

/** The *Dark* cell's words, folded to its glyphs and counts on a narrow sheet (plan §4). */
const DARK_WORD_CLASS = 'hidden @[900px]/cuesheet:inline'

/** Deselect's word beside the cue action set — measured with it, on the bar's container. */
const DESELECT_WORD_CLASS = 'hidden @[760px]:inline'

/** The lock's reason, said once — the verbs' titles and the bar's strip read it. */
const LOCKED_REASON = 'Locked — cells are read-only · L to edit'

export interface CueSheetProps {
  stack: CueStack
  projectId: number
  /** The live and armed entries — a row is an entry, and a cue may sit twice in one stack. */
  activeEntryId: number | null
  standbyEntryId?: number | null
  completedCueIds?: number[]
  locationByCue?: Map<number, string>
  /** Arm a cue as the next GO. Absent where there is no transport, or off the playhead's stack. */
  onSetStandby?: (cueId: number, entryId: number) => void
  /** The show-editing lock — this sheet's read-only scope. */
  locked?: boolean
  /**
   * The cue named in the URL — `?cue=`, the external contract the Prompt Book mints. The cards
   * expand it; the sheet selects its row and scrolls to it, which is what "opened" means on a
   * sheet. Consumed on arrival and whenever it changes.
   */
  openedEntryId?: number | null
  /** Open the Prompt Book at this cue's anchor — the Book column's read-out. */
  onOpenBook?: (cueId: number) => void
  /**
   * The show is locked and the operator reached for an edit anyway. Given, the refused gestures
   * stop being dead controls and ask to unlock instead; absent, they stay disabled with the reason.
   */
  onRequestUnlock?: () => void
  /**
   * Reorder the stack — every row id in its new order, separators included, which is the same
   * `reorderCues` the cards view's drag calls. Absent leaves the rows static.
   */
  /** Every row's entry id in its new order, markers included. */
  onReorder?: (entryIds: number[]) => void
  /** Every cue's places across the show — the shared chip on a cue in more than one. */
  placesByCue?: ReadonlyMap<number, readonly CuePlace[]>
  /**
   * Show only the cues the *Dark* column says something about — the stack sheet's read-out opens the
   * sheet so (`?dark=1`). [onShowAll] lifts it.
   */
  darkOnly?: boolean
  onShowAll?: () => void
}

/**
 * The cue sheet — one row per cue, a marker as a divider row, on the sheet kit
 * (CLAUDE.md §Sheet kit). The first column is the **row head** — the kit's grip, the pip, the played
 * mark — and selects the row. Cue # · Name · Fade · Curve · Follow · Notes are cells; Book is a
 * read-out that opens the Prompt Book, and Layers · FX select their row and open the bottom pane on
 * that tab. Live row green, next row blue, as the cards.
 *
 * **Cue # is a cell of its own kind.** One cell is the number field, written on the entry with
 * `placement: 'ASK'`, so a number out of order asks where it goes; several are one renumber of those
 * cues in stack order, whole numbers only (`CueNumberCell`); Clear returns each to auto.
 *
 * **The pip arms** a cue that is neither live nor next as the next GO, locked or not.
 *
 * **The bottom pane** (`CueEditorPane`) is drawn while this window's *Editor* toggle is on: the cue
 * editor for the one selected cue row, else a blank state at the same height, so a selection never
 * moves the rows. A read-out that opens it turns the toggle on.
 *
 * **The lock is this sheet's read-only scope**, the way Output scope is the programmer's. Locked,
 * every value cell is inert — `pointer-events-none` on the wrapper, `disabled` on the trigger,
 * the keyboard refused through the permission, Set · Clear · Spread disabled with the reason — the
 * marquee still works, and a click on the row head arms the cue as next, exactly as a card
 * click does. Unlocked, cells edit under the amber wash the chrome above already wears. GO, BACK,
 * Space and ⌫ are untouched: `useTransportKeys` is the page's, enabled exactly while locked as it
 * always was, and `canOperate` is never handed `locked` (CLAUDE.md §The show-editing lock).
 *
 * **A commit reaches only the columns of its own kind.** Name, Fade, Curve, Follow and Notes all
 * take a string, so the kit's shape test cannot tell a fade from a follow delay; each declares its
 * own `kind`, and a `3s` typed into Fade over a Fade→Follow→Notes marquee sets three fades and
 * nothing else — `CueSheet.test.tsx` pins it.
 *
 * Writes are one PATCH per cue carrying the field — the same auto-saving contract the cards'
 * inline fields keep. Spread on Fade spreads first→last along a curve — the panel's curve row,
 * where the one-option Spread select was (`FU-SPREAD-DURATION-CURVES`).
 *
 * No Hooks column: `CueStackCueEntry` carries no trigger count, and adding one is a backend field.
 *
 * **Scenery is a read-out that opens an editor** (scenery-programmer plan D13): the cue's own
 * changes as `Tabs → closed · 4 s`, off the stack list's `CueStackCueEntry.scenery`, or the tracked
 * hatch where it changes nothing but something is tracked into it; a press opens `CueSceneryEditor`
 * (the cue editor's Scenery tab body, `SceneryEditor` with times) at the cell, so a cue's scenery is edited without
 * opening its card. It is no `cell` — one cue's list is not a value a marquee spreads — and it
 * follows the lock as the value cells do: locked, a press asks to unlock (or is disabled with the
 * reason where the lock is not the operator's), and an editor open when the show locks closes.
 *
 * **Blank means unsettable; an em-dash means empty but settable.** Follow and Notes draw the dash
 * because a marquee can reach them and Set will write them; a read-out (Book, Layers, FX) and a
 * snap cue's Curve draw nothing at all, because there is no cell there to select. One glyph for
 * both made half the sheet's dashes look editable. Any column added here answers the same way.
 */
export function CueSheet({
  stack,
  projectId,
  activeEntryId,
  standbyEntryId,
  completedCueIds,
  locationByCue,
  onSetStandby,
  locked = false,
  openedEntryId,
  onOpenBook,
  onRequestUnlock,
  onReorder,
  placesByCue,
  darkOnly = false,
  onShowAll,
}: CueSheetProps) {
  const armLabel = useCueArmLabel(stack.id)
  const [patchCue] = usePatchProjectCueMutation()
  const [patchEntryMutation] = usePatchCueStackEntryMutation()
  const { data: elements } = useStageElementListQuery(projectId)
  const elementsByUuid = useMemo(() => (elements == null ? null : new Map(elements.map((e) => [e.uuid, e]))), [elements])
  /**
   * The cues something is tracked *into* — the stack's set, or an earlier cue's own change — for the
   * Scenery column's hatch: a cue that changes nothing reads *tracked* only where there is something
   * to track, and an em-dash (empty, but the editor will set it) where the stack moves nothing above
   * it. Scenery tracks from the top of the list, as the desk's `trackedSceneryAt` folds it.
   */
  const tracksScenery = useMemo(() => {
    const out = new Set<number>()
    let above = (stack.scenery?.length ?? 0) > 0
    for (const c of stack.cues) {
      if (!isCueRow(c)) continue
      if (above) out.add(c.id)
      if ((c.scenery?.length ?? 0) > 0) above = true
    }
    return out
  }, [stack.cues, stack.scenery])
  /** The entry whose scenery editor is open — an entry, so a shared cue tracks from its place here. */
  const [sceneryEntryId, setSceneryEntryId] = useState<number | null>(null)
  const sceneryAnchorRef = useRef<HTMLElement | null>(null)
  // The GO that re-locks the show forgets the open editor rather than holding it for the unlock.
  useEffect(() => {
    if (locked) setSceneryEntryId(null)
  }, [locked])
  const patch = useCallback(
    (cueId: number, body: Record<string, unknown>) => {
      patchCue({ projectId, cueId, ...body }).unwrap().catch(ignoreReportedError)
    },
    [patchCue, projectId],
  )

  /** The number and the follow are the entry's, written on the entry. */
  const patchEntry = useCallback(
    (row: CueStackCueRow, body: CueEntryPatch) => {
      patchEntryMutation({ projectId, stackId: stack.id, entryId: row.entryId, cueId: row.id, ...body })
        .unwrap()
        .catch(ignoreReportedError)
    },
    [patchEntryMutation, projectId, stack.id],
  )

  const { writeNumber, dialog: numberDialog } = useCueNumberPlacement()

  const [unlockAsked, setUnlockAsked] = useState(false)

  /**
   * A read-out's ask for the pane: select its row and show that tab. Keyed by the entry, so a later
   * plain click on another row opens the pane on the window's own tab rather than this one. Reached
   * through a ref because the columns are built before the sheet that selects.
   */
  const [tabRequest, setTabRequest] = useState<{ entryId: number; tab: CueEditorTab; section?: 'moveInDark'; seq: number } | null>(null)
  const openPaneRef = useRef<(row: CueSheetRow, tab: CueEditorTab, section?: 'moveInDark') => void>(() => {})
  const sheetRef = useRef<HTMLDivElement>(null)

  /** The stack's Move in dark plan by entry — the *Dark* column — and what it is moving now. */
  const { data: darkPlan } = useCueStackMoveInDarkQuery({ projectId, stackId: stack.id })
  const darkByEntry = useMemo(
    () => new Map<number, MoveInDarkPlanEntry>((darkPlan?.entries ?? []).map((e) => [e.entryId, e])),
    [darkPlan],
  )
  const darkHeads = useMoveInDarkHeads(stack.id)
  const darkNow = useMemo(() => movingNow(darkHeads), [darkHeads])
  /** Whether any cue's *Dark* cell says something — the footer's legend. */
  const darkSays = useMemo(() => (darkPlan?.entries ?? []).some((e) => darkCellShows(darkCellOf(e))), [darkPlan])
  /** `darkOnly` filters once there is a plan to filter by; before that, or off the current project, it says why not. */
  const darkFilterReady = darkPlan != null && darkPlan.rigLoaded

  // The plan reaches the rows only through the filter, so a refetch of it re-mints none otherwise.
  const darkFilter = darkOnly && darkFilterReady ? darkByEntry : null
  const rows = useMemo<CueSheetRow[]>(
    () =>
      stack.cues.flatMap((entry): CueSheetRow[] => {
        if (!isCueRow(entry)) return darkFilter ? [] : [{ id: entryRowId(entry.entryId), entry, divider: entry.name }]
        if (darkFilter && !darkCellShows(darkCellOf(darkFilter.get(entry.entryId)))) return []
        return [{ id: entryRowId(entry.entryId), entry }]
      }),
    [darkFilter, stack.cues],
  )
  const completedSet = useMemo(() => new Set(completedCueIds), [completedCueIds])

  const { renumber } = useRenumberCues(projectId, stack.id)
  // Wide enough for the widest number, so a decimal is never clipped down to its tail ("….5"
  // cannot be told from Q3.5).
  const numberColumnWidth = useMemo(
    () => cueSheetNumberColumnWidth(cueNumberColumnChars(stack.cues.filter(isCueRow).map((c) => c.cueNumber))),
    [stack.cues],
  )

  const columns = useMemo<SheetColumn<CueSheetRow, CueColumnKey>[]>(
    () => [
      {
        key: 'cueNumber',
        label: 'Cue #',
        kind: 'cueNumber',
        width: numberColumnWidth,
        // The entry's own number; an auto number is the position's, so there is nothing typed to edit.
        value: (row) => (cueOf(row).cueNumberAuto ? '' : (cueOf(row).cueNumber ?? '')),
        cell: (row, props) => {
          const cue = cueOf(row)
          return (
            <CueNumberCell
              {...(props as React.ComponentProps<typeof CueNumberCell>)}
              defaultStart={(rows) => {
                const first = rows[0] as CueSheetRow | undefined
                return renumberStartOf(first != null && isCueRow(first.entry) ? first.entry.cueNumber : null)
              }}
              face={
                // `inline-block`: left inline, `TruncateStart`'s blocks made the line box 59px tall for a
                // 20px number, and as the row's tallest min-content that became the track.
                <span
                  className={cn(
                    'mx-1.5 inline-block min-w-0 max-w-full font-mono text-sm',
                    cue.cueNumberAuto ? AUTO_CUE_NUMBER_CLASS : 'font-semibold',
                  )}
                  title={cue.cueNumberAuto ? 'Auto-numbered from position — edit to set an explicit cue number' : 'Cue number'}
                >
                  <TruncateStart text={cue.cueNumber ? `Q${cue.cueNumber}` : '—'} />
                </span>
              }
            />
          )
        },
        write: (batch, value) => {
          if (isRenumberCommit(value)) {
            void renumber(
              batch.map((row) => row.entry.entryId),
              value.renumber.start,
              value.renumber.step,
            )
            return true
          }
          if (typeof value !== 'string' || batch.length !== 1) return false
          const row = batch[0]
          const cue = cueOf(row)
          const blank = value.trim() === ''
          const number = blank ? null : canonicalCueNumber(value)
          if (!blank && number == null) return false
          if (number === (cue.cueNumberAuto ? null : (cue.cueNumber ?? null))) return true
          writeNumber((placement) =>
            patchEntryMutation({
              projectId,
              stackId: stack.id,
              entryId: row.entry.entryId,
              cueId: cue.id,
              cueNumber: number,
              placement,
            }).unwrap(),
          )
          return true
        },
        clear: (batch) => {
          for (const row of batch) if (!cueOf(row).cueNumberAuto && cueOf(row).cueNumber != null) patchEntry(cueOf(row), { cueNumber: null })
        },
      },
      {
        key: 'name',
        label: 'Name',
        kind: 'name',
        width: 'minmax(200px, 1fr)',
        value: (row) => cueOf(row).name,
        cell: (row, props) => {
          const active = row.entry.entryId === activeEntryId
          const standby = row.entry.entryId === standbyEntryId && !active
          return (
            <TextCell
              {...(props as React.ComponentProps<typeof TextCell>)}
              face={
                <span className="mx-1.5 flex min-w-0 items-center gap-1.5">
                  <span
                    className={cn(
                      'truncate text-sm',
                      active ? 'font-semibold text-green-300' : standby ? 'font-semibold text-blue-300' : 'font-medium',
                    )}
                  >
                    {cueOf(row).name}
                  </span>
                  <SharedCueChip places={placesByCue?.get(cueOf(row).id)} entryId={cueOf(row).entryId} interactive={false} />
                  <EditedSinceGoChip projectId={projectId} cueId={cueOf(row).id} />
                </span>
              }
            />
          )
        },
        write: (batch, value) => {
          if (typeof value !== 'string' || value.trim() === '') return false
          for (const row of batch) if (value !== cueOf(row).name) patch(cueOf(row).id, { name: value })
          return true
        },
        clearRefusal: 'A cue has a name — it cannot be blank',
      },
      {
        key: 'fade',
        label: 'Fade',
        kind: 'fade',
        width: '88px',
        value: (row) => formatFadeDuration(cueOf(row).fadeDurationMs),
        cell: (row, props) => (
          <TextCell
            {...(props as React.ComponentProps<typeof TextCell>)}
            mono
            allowEmpty
            placeholder="2s"
            face={
              <span className="mx-1.5 font-mono text-xs font-medium tabular-nums">
                {formatFadeDuration(cueOf(row).fadeDurationMs) || 'SNAP'}
              </span>
            }
            validate={(draft) =>
              parseFadeDuration(draft) === undefined ? 'A fade is seconds, or a number with ms, s or m — or SNAP' : null
            }
          />
        ),
        write: (batch, value) => {
          if (typeof value !== 'string') return false
          const parsed = parseFadeDuration(value)
          if (parsed === undefined) return false
          for (const row of batch) if (parsed !== (cueOf(row).fadeDurationMs ?? null)) patch(cueOf(row).id, { fadeDurationMs: parsed })
          return true
        },
        clear: (batch) => {
          for (const row of batch) if (cueOf(row).fadeDurationMs != null) patch(cueOf(row).id, { fadeDurationMs: null })
        },
        spread: (batch): SpreadPlan | null =>
          batch.length === 0
            ? null
            : {
                kind: 'duration',
                col: 'fade',
                label: 'Fade',
                count: batch.length,
                names: batch.map((row) => `Q${cueOf(row).cueNumber ?? '—'}`),
                apply: (ms) => {
                  batch.forEach((row, i) => {
                    const next = ms[i] > 0 ? ms[i] : null
                    if (next !== (cueOf(row).fadeDurationMs ?? null)) patch(cueOf(row).id, { fadeDurationMs: next })
                  })
                },
              },
      },
      {
        key: 'curve',
        label: 'Curve',
        kind: 'curve',
        width: '118px',
        value: (row) => {
          const cue = cueOf(row)
          return cue.fadeDurationMs != null && cue.fadeDurationMs > 0 ? cue.fadeCurve : undefined
        },
        cell: (_row, props) => (
          <OptionCell {...(props as React.ComponentProps<typeof OptionCell>)} options={CURVE_OPTIONS} />
        ),
        // Nothing to set on a snap cue, so nothing drawn — see the docblock's blank-vs-em-dash rule.
        // A marquee that sweeps one up skips it (the kit drops it before `write`) and says why.
        display: () => null,
        skipNote: (skipped) => `${listNames(skipped.map(cueRowName), 'cue')} ${skipped.length === 1 ? 'snaps' : 'snap'} · skipped`,
        write: (batch, value) => {
          if (typeof value !== 'string' || !CURVE_OPTIONS.some((o) => o.value === value)) return false
          for (const row of batch) if (value !== cueOf(row).fadeCurve) patch(cueOf(row).id, { fadeCurve: value })
          return true
        },
        clearRefusal: 'A fade has a curve — pick one',
      },
      {
        key: 'follow',
        label: 'Follow',
        kind: 'follow',
        width: '96px',
        value: (row) => (cueOf(row).autoAdvance ? formatMs(cueOf(row).autoAdvanceDelayMs ?? 0) : ''),
        cell: (row, props) => (
          <TextCell
            {...(props as React.ComponentProps<typeof TextCell>)}
            mono
            allowEmpty
            placeholder="2s"
            face={
              cueOf(row).autoAdvance ? (
                <span className="mx-1.5 inline-flex items-center gap-1 text-xs">
                  <span className="text-[9px] uppercase tracking-wide text-blue-500">auto</span>
                  <span className="font-mono tabular-nums">{formatMs(cueOf(row).autoAdvanceDelayMs ?? 0)}</span>
                </span>
              ) : (
                <span className="mx-1.5 text-xs text-muted-foreground/60">—</span>
              )
            }
            validate={(draft) =>
              parseFollowDelay(draft) === undefined ? 'A follow is a delay in seconds (0 fires at once), or blank for none' : null
            }
          />
        ),
        write: (batch, value) => {
          if (typeof value !== 'string') return false
          const parsed = parseFollowDelay(value)
          if (parsed === undefined) return false
          for (const row of batch) {
            if (parsed === null) {
              if (cueOf(row).autoAdvance) patchEntry(cueOf(row), { autoAdvance: false })
            } else if (!cueOf(row).autoAdvance || parsed !== cueOf(row).autoAdvanceDelayMs) {
              patchEntry(cueOf(row), { autoAdvance: true, autoAdvanceDelayMs: parsed })
            }
          }
          return true
        },
        clear: (batch) => {
          for (const row of batch) if (cueOf(row).autoAdvance) patchEntry(cueOf(row), { autoAdvance: false })
        },
      },
      {
        key: 'dark',
        label: 'Dark',
        width: '112px',
        value: () => undefined,
        display: (row) => {
          const cell = darkCellOf(darkByEntry.get(row.entry.entryId))
          const live = row.entry.entryId === activeEntryId && darkNow.moving + darkNow.litEarly > 0
          if (!live && !darkCellShows(cell)) return null
          const said = live
            ? `${darkNow.moving} moving${darkNow.label ? ` for ${darkNow.label}` : ''}${darkNow.litEarly > 0 ? `, ${darkNow.litEarly} lit early` : ''}`
            : darkCellSentence(cell)
          return (
            <ReadOutButton
              data-dark-entry={row.entry.entryId}
              onClick={() => openPaneRef.current(row, 'cue', 'moveInDark')}
              title={`${said} — open this cue's Move in dark`}
              aria-label={`Move in dark of ${cueRowName(row)}: ${said}`}
            >
              {live ? (
                <span className="inline-flex items-center gap-1">
                  {darkNow.moving > 0 && (
                    <DarkChip>
                      {darkNow.moving}
                      <span className={DARK_WORD_CLASS}> moving{darkNow.label ? ` → ${darkNow.label}` : ''}</span>
                    </DarkChip>
                  )}
                  {darkNow.litEarly > 0 && <DarkChip lit>{darkNow.litEarly}</DarkChip>}
                </span>
              ) : (
                <DarkCellFace cell={cell} wordClass={DARK_WORD_CLASS} />
              )}
            </ReadOutButton>
          )
        },
      },
      {
        key: 'book',
        // Wider than the design's 76px, and not in the mono face: the mockup's value was `p1`,
        // and a real one is a sentence — `bottom of p. 12`, up to 85px of proportional 11px text.
        // At 76px mono it wrapped to two lines and pushed the cell past the row's fixed height,
        // painting over the row below. The kit clips a read-out now (`SheetTable`), so this is
        // about the label being *readable* rather than about the overflow.
        label: 'Book',
        width: '108px',
        value: () => undefined,
        display: (row) => {
          const location = locationByCue?.get(cueOf(row).id)
          // **The Book column opens the Prompt Book**, not the cue's card — it is the one read-out
          // that names a place in another document, and sending it to the card was answering a
          // different question from the one the column asks.
          return location ? (
            <ReadOutButton
              onClick={() => onOpenBook?.(cueOf(row).id)}
              disabled={onOpenBook == null}
              title={`${location} — open the Prompt Book here`}
            >
              <span className="truncate text-[11px]">{location}</span>
            </ReadOutButton>
          ) : null
        },
      },
      {
        key: 'layers',
        label: 'Layers',
        width: '76px',
        value: () => undefined,
        display: (row) =>
          cueOf(row).layerCount > 0 ? (
            <ReadOutButton onClick={() => openPaneRef.current(row, 'looks')} title="Open this cue's Looks in the editor below">
              <CountBadge n={cueOf(row).layerCount} />
              <Layers className="size-3" />
            </ReadOutButton>
          ) : null,
      },
      {
        key: 'fx',
        label: 'FX',
        width: '56px',
        value: () => undefined,
        display: (row) =>
          cueOf(row).adHocFxCount > 0 ? (
            <ReadOutButton onClick={() => openPaneRef.current(row, 'fx')} title="Open this cue's FX in the editor below" className="text-violet-400">
              <CountBadge n={cueOf(row).adHocFxCount} className="border-violet-400/60" />
              <AudioWaveform className="size-3" />
            </ReadOutButton>
          ) : null,
      },
      {
        key: 'scenery',
        label: 'Scenery',
        width: '196px',
        value: () => undefined,
        display: (row) => {
          const lines = cueSceneryLines(cueOf(row).scenery, elementsByUuid)
          const said = lines.join(' · ')
          const face =
            lines.length > 0 ? (
              <span className="truncate text-[11px] text-foreground">{said}</span>
            ) : tracksScenery.has(cueOf(row).id) ? (
              <span className={cn('rounded px-1.5 text-[10px] leading-4 text-muted-foreground', TRACKED_HATCH_CLASS)}>tracked</span>
            ) : (
              <span className="text-xs text-muted-foreground/60">—</span>
            )
          const what = lines.length > 0 ? said : tracksScenery.has(cueOf(row).id) ? 'Changes nothing — its scenery is tracked' : 'Changes no scenery'
          return (
            <ReadOutButton
              data-scenery-cue={cueOf(row).id}
              // Locked and not the operator's to lift: legible but inert, with the reason.
              disabled={locked && onRequestUnlock == null}
              title={locked ? `${what} — ${LOCKED_REASON}` : `${what} — edit the scenery this cue changes`}
              aria-label={`Scenery of ${cueRowName(row)}: ${what}`}
              onClick={(e) => {
                // **A refused edit asks to unlock**, the sheet's rule for every gesture the lock refuses.
                if (locked) {
                  setUnlockAsked(true)
                  return
                }
                sceneryAnchorRef.current = e.currentTarget
                setSceneryEntryId(row.entry.entryId)
              }}
            >
              {lines.length > 0 && <Blinds className="size-3 shrink-0" />}
              {face}
            </ReadOutButton>
          )
        },
      },
      {
        key: 'notes',
        label: 'Notes',
        kind: 'notes',
        width: 'minmax(200px, 1fr)',
        value: (row) => cueOf(row).notes ?? '',
        cell: (row, props) => (
          <TextCell
            {...(props as React.ComponentProps<typeof TextCell>)}
            allowEmpty
            face={
              cueOf(row).notes ? (
                <span className="mx-1.5 truncate text-xs text-muted-foreground">{cueOf(row).notes}</span>
              ) : (
                <span className="mx-1.5 text-xs text-muted-foreground/60">—</span>
              )
            }
          />
        ),
        write: (batch, value) => {
          if (typeof value !== 'string') return false
          const next = value.trim() === '' ? null : value
          for (const row of batch) if (next !== (cueOf(row).notes ?? null)) patch(cueOf(row).id, { notes: next })
          return true
        },
        clear: (batch) => {
          for (const row of batch) if (cueOf(row).notes) patch(cueOf(row).id, { notes: null })
        },
      },
    ],
    [activeEntryId, darkByEntry, darkNow, elementsByUuid, locationByCue, locked, numberColumnWidth, onOpenBook, onRequestUnlock, patch, patchEntry, patchEntryMutation, placesByCue, projectId, renumber, stack.id, standbyEntryId, tracksScenery, writeNumber],
  )

  const copy = useCallback(
    (cellCount: number) => {
      if (locked) return { setTitle: LOCKED_REASON, clearTitle: LOCKED_REASON }
      const cells = `${cellCount} selected cell${cellCount === 1 ? '' : 's'}`
      return { setTitle: `Set the ${cells} (Enter)`, clearTitle: `Clear the ${cells} (Backspace)` }
    },
    [locked],
  )
  const permission = useMemo(() => ({ entry: !locked, clear: !locked }), [locked])
  const cellDisabled = useCallback(() => locked, [locked])

  /**
   * **A refused edit asks to unlock rather than doing nothing.** Locked, Set · Clear · Spread were
   * greyed out and ⏎ was swallowed — which reads as a broken sheet rather than as a mode, since
   * the marquee that put the operator there still works. Now each of those opens this dialog, and
   * the way out is one press.
   *
   * Offered only when the lock is the operator's to lift (`onRequestUnlock` is withheld where the
   * backend would refuse the write anyway — see `ShowPage`), so the inert case keeps the disabled
   * buttons and their reason, which is the honest answer there.
   */
  const askToUnlock = useCallback(() => setUnlockAsked(true), [])
  /** The verbs' half: a press, so there is no key to weigh. */
  const refuseVerb = locked && onRequestUnlock ? askToUnlock : undefined

  /**
   * The keyboard's half — **Enter alone**, which is this surface's call to make rather than the
   * kit's. While a show is locked, `useTransportKeys` owns Backspace (it is BACK) and a typed `l`
   * (the lock toggle, and the keyboard's own way back to editing); both stand aside on
   * `defaultPrevented`, so claiming either here would take them away in the state they matter
   * most. The transport binds no Enter.
   *
   * Memoised, not an inline ternary: `useSheetKeyboard` has this in its effect's deps, so an
   * identity that moved per render would tear down and rebuild a window keydown listener at
   * render rate.
   */
  const refuseKey = useMemo(() => {
    if (!locked || !onRequestUnlock) return undefined
    return ({ key }: SheetKeyRefusal) => {
      if (key !== 'Enter') return false
      setUnlockAsked(true)
      return true
    }
  }, [locked, onRequestUnlock])

  const sheet = useSheet<CueSheetRow, CueColumnKey>({
    rows,
    columns,
    permission,
    copy,
    cellDisabled,
    onRefused: refuseKey,
    noun: 'cue',
    rowName: cueRowName,
  })
  const { selectedRows, cellCount, setRows, scrollTo } = sheet
  openPaneRef.current = (row, tab, section) => {
    cuePaneOpenStore.set(true)
    setRows([row.id])
    setTabRequest((prev) => ({ entryId: row.entry.entryId, tab, section, seq: (prev?.seq ?? 0) + 1 }))
  }
  const paneOpen = useCuePaneOpen()
  const paneContent = useHeldPaneContent(paneContentOf(selectedRows), sheet.marqueeDragging)
  const paneEntryId = paneOpen && paneContent.kind === 'cue' ? paneContent.entryId : null
  const paneRowId = paneOpen && paneContent.kind === 'cue' ? paneContent.rowId : null
  // A read-out's tab is asked for once: when the pane moves off its row, blanks or is switched off, it is spent.
  useEffect(() => {
    setTabRequest((request) => (request == null || request.entryId === paneEntryId ? request : null))
  }, [paneEntryId])
  /**
   * The pane opened or took a height: the row it edits stays in sight above it, by the least move
   * (`scrollTo` centres, which would jump the sheet on every click).
   */
  const keepPaneRowInView = useCallback(() => {
    if (paneRowId == null) return
    const el = sheetRef.current?.querySelector(`[data-row-id="${paneRowId}"]`)
    el?.scrollIntoView?.({ block: 'nearest' })
  }, [paneRowId])
  useEffect(keepPaneRowInView, [keepPaneRowInView])

  // The deep link: select the addressed cue's row and bring it into view — **once per id**. Not
  // an expansion — a sheet has no card to open — but the row is what the Prompt Book's "Edit cue"
  // was pointing at, and a link that lands on the right stack with the wrong cue nowhere in sight
  // would have dropped the contract on the floor.
  //
  // Once, because `rows` is re-minted on every refetch of the stack — each cell commit invalidates
  // the stack list, and every GO moves `activeEntryId` — and `?cue=` is never cleared on this view.
  // Keyed on `rows` alone the effect re-fired after every commit, wiping a live marquee and
  // re-scrolling to the linked cue (found by the fresh verifier). The ref remembers which id has
  // been acted on; a cue not yet in `rows` (the stack still loading) is consumed when it arrives.
  const consumedCueRef = useRef<number | null>(null)
  useEffect(() => {
    if (openedEntryId == null) {
      consumedCueRef.current = null
      return
    }
    if (consumedCueRef.current === openedEntryId) return
    const row = rows.find((r) => r.divider == null && r.entry.entryId === openedEntryId)
    if (row == null) return
    const id = row.id
    consumedCueRef.current = openedEntryId
    // *Edit cue* asks to edit that cue, as a read-out does: it turns the pane on.
    cuePaneOpenStore.set(true)
    setRows([id])
    scrollTo(id)
  }, [openedEntryId, rows, scrollTo, setRows])

  const onDuplicated = useSheetFollow({
    stack,
    rows,
    activeEntryId,
    standbyEntryId,
    linkedEntryId: openedEntryId,
    sheetRef,
    setRows,
    scrollTo,
  })

  /** Arming is what a click on the row head means while locked — the cards' body-click rule. */
  const onRowClick = useCallback(
    (id: string, e: React.MouseEvent) => {
      if (locked && onSetStandby) {
        const row = rows.find((r) => r.id === id && r.divider == null)
        if (row && row.entry.entryId !== activeEntryId) onSetStandby(cueOf(row).id, row.entry.entryId)
        return
      }
      sheet.tableProps.onRowClick(id, e)
    },
    [activeEntryId, locked, onSetStandby, rows, sheet.tableProps],
  )

  const armable = onSetStandby != null && selectedRows.length === 1 && selectedRows[0].entry.entryId !== activeEntryId
  /** The selected cue rows, in row order — what the action set acts on; a marker is no cue. */
  const actionRows = useMemo<CueActionRow[]>(
    () =>
      selectedRows
        .filter((row) => row.divider == null && isCueRow(row.entry))
        .map((row) => ({
          cueId: cueOf(row).id,
          name: cueOf(row).name,
          cueNumber: cueOf(row).cueNumber ?? null,
          entryId: row.entry.entryId,
          stackId: stack.id,
        })),
    [selectedRows, stack.id],
  )
  const renumberRows = useMemo(
    () => actionRows.flatMap((r) => (r.entryId != null ? [{ entryId: r.entryId, cueNumber: r.cueNumber }] : [])),
    [actionRows],
  )
  const verbs =
    selectedRows.length > 0 ? (
      <div className="flex shrink-0 items-center gap-1.5 sm:gap-2">
        {cellCount > 0 && (
          <CellSelectionActions
            copy={sheet.copy}
            permission={sheet.permission}
            setRef={sheet.setButtonRef}
            onSet={sheet.toggleCellEditor}
            onClear={sheet.clearSelectedCells}
            onRefused={refuseVerb}
            spread={
              <SpreadPanel
                host="popover"
                plans={sheet.spreadPlans}
                disabledReason={locked ? LOCKED_REASON : null}
                onRefused={refuseVerb}
                drivableHint="fade"
                className={PHONE_FOLDED_CLASS}
              />
            }
          />
        )}
        {onSetStandby && (
          <Button
            variant="outline"
            size="sm"
            disabled={!armable}
            onClick={() => armable && onSetStandby(cueOf(selectedRows[0]).id, selectedRows[0].entry.entryId)}
            title={armable ? 'Arm this cue as the next GO' : 'Select one cue that is not on stage to arm it'}
          >
            <Play className="size-3.5" />
            <span className={WORD_CLASS}>Arm as next</span>
          </Button>
        )}
        {renumberRows.length > 0 && (
          <RenumberCuesButton
            projectId={projectId}
            stackId={stack.id}
            rows={renumberRows}
            disabledReason={locked ? LOCKED_REASON : null}
          />
        )}
        {/* The cue action set, after Set · Clear · Spread and before Deselect (show-cue-editing
            plan §4.3); a one-cue action is disabled over several rows, with the reason. */}
        {actionRows.length > 0 && (
          <CueActions
            projectId={projectId}
            host="bar"
            rows={actionRows}
            locked={locked}
            onRequestUnlock={onRequestUnlock}
            lockedReason={LOCKED_REASON}
            fromShowView
            onDuplicated={onDuplicated}
          />
        )}
        <Button variant="ghost" size="sm" onClick={sheet.clearByLadder} title="Deselect all">
          <X className="size-3.5" />
          {/* Folded below the bar's last rung, beside the action set's glyphs. */}
          <span className={actionRows.length > 0 ? DESELECT_WORD_CLASS : 'hidden sm:inline'}>Deselect</span>
        </Button>
      </div>
    ) : null

  const rowNoun = selectedRows.length === 1 ? 'cue' : 'cues'
  const standardCount = rows.filter((row) => row.divider == null).length
  const markerCount = rows.length - standardCount

  return (
    <div className="flex min-h-0 flex-1 flex-col" data-cue-sheet-column>
      {numberDialog}
      <div className="@container">
        <SelectionBar
          rowLabel={selectedRows.length > 0 ? `${selectedRows.length} ${rowNoun}` : null}
          cellLabel={cellCount > 0 ? `${cellCount} cell${cellCount === 1 ? '' : 's'}` : null}
          cellTitle={`${selectedRows.length} ${rowNoun} · ${sheet.family ?? ''} — edit once, applies to all`}
          family={sheet.family}
          hints={{ entry: cellCount > 0 && sheet.permission.entry, clear: cellCount > 0 && sheet.permission.clear }}
          strip={
            locked ? (
              <span className="inline-flex shrink-0 items-center gap-1.5 border-l pl-3 text-xs text-muted-foreground">
                <Lock className="size-3" />
                {LOCKED_REASON}
              </span>
            ) : undefined
          }
          verbs={verbs}
          marqueeDragging={sheet.marqueeDragging}
          addLatch={sheet.addLatch}
          // The cue action set rides the bar with the cell verbs, so the bar folds their words and
          // its hints as any loaded bar does. With only markers selected there is no action set,
          // and the lock note alone needs no room.
          foldForStrip={actionRows.length > 0}
        />
      </div>
      {darkOnly && (
        <div className="flex shrink-0 items-center gap-2 border-b px-3 py-1 text-xs text-muted-foreground" data-dark-filter>
          <span>
            {darkFilterReady
              ? 'The cues Move in dark moves heads for, or that move heads lit'
              : darkPlan == null
                ? 'Reading what Move in dark moves… every cue is shown until then'
                : 'What Move in dark moves is counted once this project is current, so every cue is shown'}
          </span>
          {onShowAll && (
            <Button variant="ghost" size="sm" className="h-6 px-2 text-xs" onClick={onShowAll}>
              Show all
            </Button>
          )}
        </div>
      )}
      <div ref={sheetRef} className="@container/cuesheet flex min-h-0 flex-1 flex-col" data-cue-sheet-body>
      <SheetTable<CueSheetRow, CueColumnKey>
        {...sheet.tableProps}
        onRowClick={onRowClick}
        // **Reordering is an unlocked gesture**, like every other edit on this sheet — the grip is
        // drawn only then, and the rows the cards view can drag are the rows this can. The ids come
        // back as row ids (`cue:<n>`), which is the sheet's vocabulary, so they are unwrapped here
        // rather than making the kit know what a cue is.
        rowDrag={
          onReorder
            ? {
                // A drag over the filtered rows would name only them, and the desk puts the rest after.
                enabled: !locked && darkFilter == null,
                onReorder: (ids) =>
                  onReorder(ids.map((id) => Number(id.slice('entry:'.length))).filter(Number.isFinite)),
                group: (id) => dragGroupOf(selectedRows, id),
              }
            : undefined
        }
        minWidth={`${trackFloor(ROW_HEAD_WIDTH) + columns.reduce((n, c) => n + trackFloor(c.width), 0)}px`}
        // Asked of every row, dividers included — a marker is never live or next.
        rowClass={(row) =>
          !isCueRow(row.entry)
            ? undefined
            : row.entry.entryId === activeEntryId
              ? LIVE_ROW_CLASS
              : row.entry.entryId === standbyEntryId
                ? STANDBY_ROW_CLASS
                : undefined
        }
        firstColumn={{
          label: 'Cue',
          width: ROW_HEAD_WIDTH,
          render: (row) => {
            const active = row.entry.entryId === activeEntryId
            const standby = row.entry.entryId === standbyEntryId && !active
            return (
              <span
                className="relative flex min-w-0 items-center gap-2"
                data-cue-row={cueOf(row).id}
                data-entry-row={row.entry.entryId}
              >
                <CueStatePip
                  isActive={active}
                  isStandby={standby}
                  onArm={onSetStandby ? () => onSetStandby(cueOf(row).id, row.entry.entryId) : undefined}
                  label={armLabel(cueOf(row))}
                />
                {completedSet.has(cueOf(row).id) && !active && (
                  <span className="sr-only">Played</span>
                )}
              </span>
            )
          },
        }}
      />
      </div>
      {paneOpen && (
        <CueEditorPane
          projectId={projectId}
          content={paneContent}
          locked={locked}
          onRequestUnlock={onRequestUnlock}
          tabRequest={paneEntryId != null && tabRequest?.entryId === paneEntryId ? tabRequest : null}
          sheetRef={sheetRef}
          onResized={keepPaneRowInView}
        />
      )}
      <CueSceneryEditor
        projectId={projectId}
        // Closed by the lock as well as by its own dismissal: every edit on this sheet is an
        // unlocked gesture, and the GO that re-locks the show must not leave one open.
        cue={locked || sceneryEntryId == null ? null : (stack.cues.filter(isCueRow).find((c) => c.entryId === sceneryEntryId) ?? null)}
        anchorRef={sceneryAnchorRef}
        onClose={() => setSceneryEntryId(null)}
      />
      <UnlockShowDialog open={unlockAsked} onOpenChange={setUnlockAsked} onUnlock={() => onRequestUnlock?.()} />
      {/* The shell's footer, and its one swatch (CLAUDE.md §List shell): each wears the tint and
          the 3px edge its row wears above, so the key teaches the mark and not a stand-in. */}
      <SheetPage.Footer>
        <span>
          {standardCount} cue{standardCount === 1 ? '' : 's'}
          {markerCount > 0 ? ` · ${markerCount} marker${markerCount === 1 ? '' : 's'}` : ''}
        </span>
        <span className="inline-flex items-center gap-1.5">
          <LegendSwatch className={cn(LIVE_ROW_CLASS, 'ring-1 ring-inset ring-green-500/40')} />
          Live
        </span>
        <span className="inline-flex items-center gap-1.5">
          <LegendSwatch className={cn(STANDBY_ROW_CLASS, 'ring-1 ring-inset ring-blue-500/40')} />
          Next
        </span>
        <span className={cn('items-center gap-1.5', darkSays ? 'inline-flex' : 'hidden')}>
          <DarkChip>n</DarkChip>
          set in dark for this cue
        </span>
        <span className={cn('items-center gap-1.5', darkSays ? 'inline-flex' : 'hidden')}>
          <DarkChip lit>n</DarkChip>
          will move while lit
        </span>
      </SheetPage.Footer>
    </div>
  )
}

/** A cue in a skip read-out — `Q14`, the number the operator reads the sheet by. */
function cueRowName(row: CueSheetRow): string {
  return cueOf(row).cueNumber ? `Q${cueOf(row).cueNumber}` : cueOf(row).name
}

function CountBadge({ n, className }: { n: number; className?: string }) {
  return (
    <span className={cn('rounded border px-1 font-mono text-[10px] tabular-nums', className)}>{n}</span>
  )
}

function trackFloor(width: string): number {
  const m = /^(?:minmax\()?\s*(\d+)px/.exec(width)
  return m ? Number(m[1]) : 96
}

/** The row head's track: the grip, the pip and the padding. */
const ROW_HEAD_WIDTH = '64px'

/**
 * The Cue # column for a widest number of `chars` characters (the `Q` included): the mono number
 * (8.5px a character at text-sm) beside the cell's margins and marks gutter (36px), never narrower
 * than 76px.
 */
export function cueSheetNumberColumnWidth(chars: number): string {
  return `${Math.max(76, Math.ceil(36 + chars * 8.5))}px`
}
