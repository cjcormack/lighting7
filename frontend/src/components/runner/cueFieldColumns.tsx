import { useCallback, useMemo, type ComponentProps, type ReactNode } from 'react'
import { cn } from '@/lib/utils'
import { useEditDrawn, type DrawnTest } from '@/hooks/useEditDrawn'
import { isCueRow, type CueEntryPatch, type CueStack, type CueStackCueEntry, type CueStackCueRow } from '@/api/cueStacksApi'
import type { CuePlace } from '@/lib/cuePlaces'
import { formatFadeDuration, parseFadeDuration, parseFollowDelay } from '@/lib/cueUtils'
import { formatMs } from '@/lib/formatMs'
import { AUTO_CUE_NUMBER_CLASS, canonicalCueNumber, cueNumberColumnChars } from '@/lib/cueNumber'
import { fadeWords } from '@/lib/transition/transition'
import { useCueNumberPlacement } from '@/components/cues/CueNumberPlacement'
import { EditedSinceGoChip } from '@/components/cues/EditedSinceGo'
import { TruncateStart } from '@/components/TruncateStart'
import type { SpreadPlan } from '@/components/editor/SpreadPanel'
import { TextCell } from '@/components/sheet/cells/TextCell'
import type { SheetColumn, SheetRow } from '@/components/sheet/sheetModel'
import type { CueRowPatch, ShowEdit } from '@/lib/showEdits/showEdits'
import { sendShowEdit, sendShowEdits } from './sendShowEdit'
import { renumberStartOf, useRenumberCues } from './RenumberCuesButton'
import { CueNumberCell, isRenumberCommit } from './CueNumberCell'
import { FadePicture } from './FadePicture'
import { SharedCueChip } from './SharedCueChip'

/** A row of a stack's sheet: one entry, a cue or a marker drawn as a divider. */
export interface CueEntrySheetRow extends SheetRow {
  entry: CueStackCueEntry
  /** On stage, or the next GO. */
  state?: 'live' | 'next'
  /** Where else the cue is, for the shared-cue chip. */
  places?: readonly CuePlace[]
}

/** The part of a cue's row that the show and the other stacks say rather than its entry. */
export function cueRowState(
  entry: CueStackCueRow,
  activeEntryId: number | null,
  standbyEntryId: number | null | undefined,
  placesByCue: ReadonlyMap<number, readonly CuePlace[]> | undefined,
): Pick<CueEntrySheetRow, 'state' | 'places'> {
  return {
    state: entry.entryId === activeEntryId ? 'live' : entry.entryId === standbyEntryId ? 'next' : undefined,
    places: placesByCue?.get(entry.id),
  }
}

export type CueFieldKey = 'cueNumber' | 'name' | 'fade' | 'follow'

function cueOf(row: CueEntrySheetRow): CueStackCueRow {
  if (!isCueRow(row.entry)) throw new Error(`marker row ${row.id} reached a cue column`)
  return row.entry
}

/** Whether the cue's transition lanes give it times of its own to draw. */
const hasLanes = (cue: CueStackCueRow): boolean => (cue.transitionSpans?.length ?? 0) > 0

/**
 * The Cue # column for a widest number of `chars` characters (the `Q` included): the mono number
 * (8.5px a character at text-sm) beside the cell's margins and marks gutter (36px), never narrower
 * than 76px.
 */
function cueSheetNumberColumnWidth(chars: number): string {
  return `${Math.max(76, Math.ceil(36 + chars * 8.5))}px`
}

/** A column's narrowest track in px: its width, or a `minmax(…)`'s floor; 96 for anything else. */
export function trackFloor(width: string): number {
  const m = /^(?:minmax\()?\s*(\d+)px/.exec(width)
  return m ? Number(m[1]) : 96
}

/** One gesture's write of a cue's own fields over several rows; [body] may differ by row, and [typed] is a value typed before any pause. */
export type CuePatch<Row> = (rows: readonly Row[], body: CueRowPatch | ((index: number) => CueRowPatch), typed?: boolean) => void

/** Whether a write of [body] to the entries [written] names shows in the stack's rows: one of its fields has changed there. */
export function fieldsDrawn(written: (entry: CueStackCueEntry) => boolean, body: object): DrawnTest<readonly CueStackCueEntry[]> {
  const fields = Object.keys(body) as (keyof CueStackCueEntry)[]
  // A number typed over the same auto number changes only whose it is.
  if ('cueNumber' in body) fields.push('cueNumberAuto')
  return (now, before) =>
    now.some((entry) => {
      if (!written(entry)) return false
      const was = before.find((e) => e.entryId === entry.entryId)
      return was != null && fields.some((field) => entry[field] !== was[field])
    })
}

/**
 * A stack's cue fields as sheet columns — Cue #, Name, Fade and Follow — written the one way the
 * Table and the Timeline both edit them: a cue PATCH for the name and the fade, an entry PATCH for
 * the number and the follow, each drawn at once by whoever hands in [stack] (`useShowStacks`). One Cue # cell is the number field, asking where an out-of-order
 * number goes; several are one renumber of those cues in stack order. Each column declares its own
 * `kind`, so a value typed over a marquee reaches only the columns of its origin's kind.
 *
 * A cue whose transition lanes give it a time of its own says it beside the fade, with a small picture
 * of its lanes; [onOpenTransition] is the press on that.
 *
 * `dialog` is the number placement's ask, for the host to mount. The live, next and shared marks
 * are the row's own ([cueRowState]), so a GO rebuilds no column and redraws only the rows it moves
 * between.
 */
export function useCueFieldColumns<Row extends CueEntrySheetRow>({
  stack,
  projectId,
  nameWidth,
  onOpenTransition,
}: {
  stack: CueStack
  projectId: number
  nameWidth: string
  /** A stable callback: the columns are rebuilt with it. */
  onOpenTransition: (row: Row) => void
}): { columns: Record<CueFieldKey, SheetColumn<Row, CueFieldKey>>; patch: CuePatch<Row>; dialog: ReactNode } {
  const timed = useEditDrawn('cue_fields', stack.cues)
  /** One gesture over [rows]; [typed] was typed before any pause, which does not refuse it. */
  const send = useCallback(
    <E extends Extract<ShowEdit, { op: 'cue' | 'entry' }>>(edits: readonly E[], typed: boolean) => {
      const forget = edits.map((edit) =>
        timed(fieldsDrawn((entry) => (edit.op === 'cue' ? entry.id === edit.cueId : entry.entryId === edit.entryId), edit.patch)),
      )
      sendShowEdits(projectId, edits, { held: typed }).catch(() => forget.forEach((f) => f()))
    },
    [projectId, timed],
  )
  const patch = useCallback<CuePatch<Row>>(
    (rows, body, typed = false) =>
      send(
        rows.map((row, i) => ({ op: 'cue', stackId: stack.id, cueId: cueOf(row).id, patch: typeof body === 'function' ? body(i) : body })),
        typed,
      ),
    [send, stack.id],
  )
  /** The number and the follow are the entry's, written on the entry. */
  const patchEntries = useCallback(
    (rows: readonly Row[], body: CueEntryPatch, typed = false) =>
      send(
        rows.map((row) => ({ op: 'entry', stackId: stack.id, entryId: row.entry.entryId, cueId: cueOf(row).id, patch: body })),
        typed,
      ),
    [send, stack.id],
  )
  const sendNumber = useCallback(
    async (cue: CueStackCueRow, body: CueEntryPatch) => {
      const forget = timed(fieldsDrawn((entry) => entry.entryId === cue.entryId, body))
      try {
        await sendShowEdit(projectId, { op: 'entry', stackId: stack.id, entryId: cue.entryId, cueId: cue.id, patch: body }, { held: true })
      } catch (error) {
        forget()
        throw error
      }
    },
    [projectId, stack.id, timed],
  )
  const { writeNumber, dialog } = useCueNumberPlacement()
  const { renumber } = useRenumberCues(projectId, stack.id)
  // Wide enough for the widest number, so a decimal is never clipped down to its tail ("….5"
  // cannot be told from Q3.5).
  const numberColumnWidth = useMemo(
    () => cueSheetNumberColumnWidth(cueNumberColumnChars(stack.cues.filter(isCueRow).map((c) => c.cueNumber))),
    [stack.cues],
  )

  const anyLanes = stack.cues.some((c) => isCueRow(c) && hasLanes(c))

  const columns = useMemo<Record<CueFieldKey, SheetColumn<Row, CueFieldKey>>>(
    () => ({
      cueNumber: {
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
              {...(props as ComponentProps<typeof CueNumberCell>)}
              defaultStart={(rows) => {
                const first = rows[0] as CueEntrySheetRow | undefined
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
          writeNumber((placement) => sendNumber(cue, { cueNumber: number, placement }))
          return true
        },
        clear: (batch) => {
          patchEntries(batch.filter((row) => !cueOf(row).cueNumberAuto && cueOf(row).cueNumber != null), { cueNumber: null })
        },
      },
      name: {
        key: 'name',
        label: 'Name',
        kind: 'name',
        width: nameWidth,
        value: (row) => cueOf(row).name,
        cell: (row, props) => (
          <TextCell
            {...(props as ComponentProps<typeof TextCell>)}
            face={
              <span className="mx-1.5 flex min-w-0 items-center gap-1.5">
                <span
                  className={cn(
                    'truncate text-sm',
                    row.state === 'live' ? 'font-semibold text-green-300' : row.state === 'next' ? 'font-semibold text-blue-300' : 'font-medium',
                  )}
                >
                  {cueOf(row).name}
                </span>
                <SharedCueChip places={row.places} entryId={cueOf(row).entryId} interactive={false} />
                <EditedSinceGoChip projectId={projectId} cueId={cueOf(row).id} />
              </span>
            }
          />
        ),
        write: (batch, value) => {
          if (typeof value !== 'string' || value.trim() === '') return false
          patch(batch.filter((row) => value !== cueOf(row).name), { name: value }, true)
          return true
        },
        clearRefusal: 'A cue has a name — it cannot be blank',
      },
      fade: {
        key: 'fade',
        label: 'Fade',
        kind: 'fade',
        width: anyLanes ? '232px' : '88px',
        value: (row) => formatFadeDuration(cueOf(row).fadeDurationMs),
        cell: (row, props) => {
          const cue = cueOf(row)
          return (
            <>
              <TextCell
                {...(props as ComponentProps<typeof TextCell>)}
                mono
                allowEmpty
                placeholder="2s"
                face={
                  <span className={cn('ml-1.5 min-w-0 truncate font-mono text-xs font-medium tabular-nums', hasLanes(cue) ? 'mr-16' : 'mr-1.5')}>
                    {fadeWords(cue.fadeDurationMs, hasLanes(cue) ? cue.transitionDurationMs : null)}
                  </span>
                }
                validate={(draft) =>
                  parseFadeDuration(draft) === undefined ? 'A fade is seconds, or a number with ms, s or m — or SNAP' : null
                }
              />
              {hasLanes(cue) && <FadePicture cue={cue} onOpen={() => onOpenTransition(row)} />}
            </>
          )
        },
        write: (batch, value) => {
          if (typeof value !== 'string') return false
          const parsed = parseFadeDuration(value)
          if (parsed === undefined) return false
          patch(batch.filter((row) => parsed !== (cueOf(row).fadeDurationMs ?? null)), { fadeDurationMs: parsed }, true)
          return true
        },
        clear: (batch) => {
          patch(batch.filter((row) => cueOf(row).fadeDurationMs != null), { fadeDurationMs: null })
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
                  const spread = batch
                    .map((row, i) => ({ row, fadeDurationMs: ms[i] > 0 ? ms[i] : null }))
                    .filter(({ row, fadeDurationMs }) => fadeDurationMs !== (cueOf(row).fadeDurationMs ?? null))
                  patch(
                    spread.map(({ row }) => row),
                    (i) => ({ fadeDurationMs: spread[i].fadeDurationMs }),
                  )
                },
              },
      },
      follow: {
        key: 'follow',
        label: 'Follow',
        kind: 'follow',
        width: '96px',
        value: (row) => (cueOf(row).autoAdvance ? formatMs(cueOf(row).autoAdvanceDelayMs ?? 0) : ''),
        cell: (row, props) => (
          <TextCell
            {...(props as ComponentProps<typeof TextCell>)}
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
          if (parsed === null) patchEntries(batch.filter((row) => cueOf(row).autoAdvance), { autoAdvance: false }, true)
          else {
            patchEntries(
              batch.filter((row) => !cueOf(row).autoAdvance || parsed !== cueOf(row).autoAdvanceDelayMs),
              { autoAdvance: true, autoAdvanceDelayMs: parsed },
              true,
            )
          }
          return true
        },
        clear: (batch) => {
          patchEntries(batch.filter((row) => cueOf(row).autoAdvance), { autoAdvance: false })
        },
      },
    }),
    [anyLanes, nameWidth, numberColumnWidth, onOpenTransition, patch, patchEntries, projectId, renumber, sendNumber, writeNumber],
  )
  return { columns, patch, dialog }
}
