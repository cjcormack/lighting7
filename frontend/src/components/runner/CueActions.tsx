import { memo, useState, type ReactNode } from 'react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'
import {
  ArrowRightLeft,
  ChevronDown,
  Copy,
  Download,
  EyeOff,
  Link,
  ListPlus,
  ListX,
  Loader2,
  MoreHorizontal,
  Play,
  RefreshCw,
  SquarePen,
  Timer,
  Trash2,
  Zap,
} from 'lucide-react'
import { Button } from '@/components/ui/button'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuSub,
  DropdownMenuSubContent,
  DropdownMenuSubTrigger,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { cn } from '@/lib/utils'
import { useCueEdited } from '@/store/cueHolds'
import { useProjectCueStackListQuery, useProjectProgramStateQuery } from '@/store/cueStacks'
import { useSavesPaused } from '@/hooks/useSaveState'
import { isUnsavedId, type ShowEdit } from '@/lib/showEdits/showEdits'
import { sendShowEdit, sendShowEdits } from './sendShowEdit'
import { programmerBlindOn } from '@/store/programmer'
import { useProgrammerBlind } from '@/hooks/useProgrammerBlind'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { getProgrammerFadeMs } from '@/lib/programmerFade'
import { setShowInclude } from '@/lib/showInclude'
import { useInclude } from '@/components/programmer/useInclude'
import { useProgrammerElsewhere } from '@/store/windows'
import { replaceDeskSelectionTargets } from '@/store/selection'
import type { CueToDelete } from '@/components/cues/CueDeleteDialog'
import { useCueActionDialogs } from './cueActionDialogs'
import { TIMELINE_LAST_FOLD_CLASS } from './timelineFolds'
import { isRemoteMode } from '@/lib/remoteMode'
import { CopyOscAddressMenu } from '@/components/osc/CopyOscAddressMenu'
import { AssignCueToSurfaceItem } from '@/components/surfaces/AssignCueToSurface'
import { useCueGoToContext } from './cueGoTo'
import { deskHolds } from './deskPlace'

/** One row the actions act on: a cue, and the entry it was opened from (null for a loose cue). */
export interface CueActionRow {
  cueId: number
  name: string
  cueNumber: string | null
  entryId: number | null
  stackId: number | null
  /**
   * How many places the cue has, where the host drew the cue rather than one of its places (the
   * Cues table): a cue in several reaches this set with no entry, which is not the same as loose.
   */
  placeCount?: number
}

/**
 * Where the set is drawn: the card's strip under its collapsed row, the cue sheet's selection bar,
 * the phone card's ⋯ menu, the Cues table's selection bar, or the Timeline's.
 */
export type CueActionsHost = 'strip' | 'bar' | 'menu' | 'table' | 'timeline'

/** A one-record action over several rows says why it is off. */
export const ONE_CUE_REASON = 'One cue at a time — select a single cue'

/** Sonner id for the stay-put toast, so a second press replaces it rather than stacking one. */
export const PROGRAMMER_ELSEWHERE_TOAST_ID = 'programmer-elsewhere'

const DEFAULT_LOCKED_REASON = 'Locked — this project cannot be edited from here'

/**
 * The words each host folds to glyphs, widest first: the stack group, then Load and Record, then
 * the split button last. Rungs are the host's container, measured in the app — the card for the
 * strip, the cue sheet's bar for the bar, the Cues table's bar for the table. Literal classes, so
 * Tailwind emits them.
 */
const FOLDS: Record<Exclude<CueActionsHost, 'menu'>, { stack: string; programmer: string; split: string }> = {
  // The card's content box: the strip worded needs 835 + the strip's 24px gutter, 611 with the
  // stack group folded, 424 with Load and Record folded too (measured 2026-10-16).
  strip: {
    stack: 'hidden @[864px]:inline',
    programmer: 'hidden @[640px]:inline',
    split: 'hidden @[452px]:inline',
  },
  // The cue sheet's bar, measured with a cell selection — Set · Clear · Spread and the counts beside
  // the set, whose words the kit folds below 1100: worded the set fits from 1440, stack-folded from
  // 1230, and Load and Record folded until 1050 (2026-10-16).
  bar: {
    stack: 'hidden @[1456px]:inline',
    programmer: 'hidden @[1240px]:inline',
    split: 'hidden @[1056px]:inline',
  },
  // The Cues table's bar, measured with a Notes cell selected — the counts, Set · Clear and their
  // hints beside the set: worded the set fits from 1025, stack-folded from 805, and Load and Record
  // folded from 625, each rung ~45 over for longer counts (2026-10-17).
  table: {
    stack: 'hidden @[1072px]:inline',
    programmer: 'hidden @[848px]:inline',
    split: 'hidden @[672px]:inline',
  },
  // The Timeline's bar, measured with a cell selected — the counts, the hints and On · Off · Fill ↓ ·
  // Replace with… · Settings… beside the set: worded the set fits from 1611, stack-folded from 1386,
  // and Load and Record folded from 1199, each rung with room for *Update stage…*. Below the split's
  // rung the Timeline's own verbs fold too, leaving 818 (2026-10-30).
  timeline: {
    stack: 'hidden @[1728px]:inline',
    programmer: 'hidden @[1504px]:inline',
    split: TIMELINE_LAST_FOLD_CLASS,
  },
}

interface CueActionsProps {
  projectId: number
  /** The rows acted on, in row order — one from a card, several from the sheet's selection. */
  rows: readonly CueActionRow[]
  host: CueActionsHost
  /** The show-editing lock as this host draws it (CLAUDE.md §The show-editing lock). */
  locked: boolean
  /**
   * Given, a locked action asks to unlock and then lifts the lock through this; absent, every action
   * but *Blind edit* is disabled with [lockedReason] — the lock is not the operator's to lift here.
   */
  onRequestUnlock?: () => void
  lockedReason?: string
  /**
   * The host is the Show view (the card, the cue sheet, the phone runner there): its Includes are
   * recorded for the programmer's *← Show* (D16). The Prompt Book's and the busk view's are not.
   * Its Duplicate also stays put rather than opening the copy.
   */
  fromShowView?: boolean
  /** The Show view's copies, by entry, after Duplicate — the host selects or scrolls to them. */
  onDuplicated?: (entryIds: number[]) => void
  className?: string
}

/**
 * **One cue action set, five hosts** (show-cue-editing plan §5, D6, D8, D9): the card's strip, the
 * cue sheet's selection bar, the phone card's ⋯ menu, the Cues table's bar and the Timeline's bar
 * all draw this, so they cannot drift.
 *
 * - **The split button follows the show** (D6). Stopped, its face is *Edit in programmer* — Include,
 *   then the programmer — with *Blind edit in programmer* in its menu; running, the two swap, and the
 *   face is amber while it is Blind edit. *Blind edit* switches Blind on at the programmer fade, waits
 *   for the desk to say it is on (Blind is a WS gesture and Include a REST call, which the desk does
 *   not order), then Includes and opens the programmer; nothing reaches the stage until Blind goes
 *   off, effects included (D7).
 * - **Both stay put when the programmer is open elsewhere** (timeline-rig plan D1–D3): with another
 *   window of this user on this project's programmer, they Include, write the Included heads to the
 *   desk selection (keeping its mask), and toast that window's name with *Open here*.
 * - **Load** Includes and stays; its title says whether that is live or blind. **Record…** opens the
 *   Record sheet on the cue. In the ⋯ menu, **Update stage…** follows it while the one cue is edited
 *   since GO (§4.4), opening its confirm. **Duplicate** is `POST /cues/{id}/duplicate`, the copy appended to the
 *   end of its stack (D12), with its entry's follow, and opened — loose without one, and never opened
 *   from the table, which lists it, or from the Show view, which is handed the copies through
 *   `onDuplicated`; over several rows, each in row order. **Remove from stack**
 *   deletes the entry and keeps the cue. **Delete…** is the D8 confirm, one for all the rows.
 *   **⋯** holds *Add to stack…*, *Move to stack…* — the entry whole, number, follow and anchor with
 *   it — *Copy timing to…* and *Copy link*, and for a cue in a running-order stack off the playhead *Go to this cue
 *   now*, from the page's `CueGoTo`.
 * - **Locked, only Blind edit works** (D8, §4.6): every other action asks to unlock, or is disabled
 *   with the reason where the lock is not the operator's to lift. Over several rows the one-cue
 *   actions are disabled with [ONE_CUE_REASON].
 *
 * The run state comes off the playhead query and the stacks off the stack list, both cached, so a
 * host hands in only the rows and the lock.
 */
export const CueActions = memo(function CueActions({
  projectId,
  rows,
  host,
  locked,
  onRequestUnlock,
  lockedReason = DEFAULT_LOCKED_REASON,
  fromShowView = false,
  onDuplicated,
  className,
}: CueActionsProps) {
  const navigate = useNavigate()
  const { data: programState } = useProjectProgramStateQuery(projectId)
  const running = programState?.activeStackId != null
  const blind = useProgrammerBlind()
  const { data: stacks } = useProjectCueStackListQuery(projectId)
  // Every stack, busk stacks included (busk-stack plan D4): a cue may be moved or shared into any stack.
  const runnable = (stacks ?? []).filter((s) => s.type === 'STACK')
  const { includeCue, isLoading: including } = useInclude(projectId)
  const elsewhere = useProgrammerElsewhere(projectId)
  const pausedReason = useSavesPaused()

  // The Record sheet, the delete confirm and the unlock question live above the views, so a host
  // that goes — a live card collapsing on a GO from elsewhere — cannot take one with it.
  const dialogs = useCueActionDialogs()
  const [blindPending, setBlindPending] = useState(false)
  const [duplicating, setDuplicating] = useState(false)

  const one = rows.length === 1 ? rows[0] : null
  const edited = useCueEdited(projectId, one?.cueId ?? -1)
  // *Go to this cue now* is transport, not editing, so the lock leaves it alone.
  const goTo = useCueGoToContext()
  const goNow = one?.entryId != null && one.stackId != null && goTo?.reaches(one.stackId) ? { ...one, entryId: one.entryId, stackId: one.stackId } : null
  const placed = rows.filter((r) => r.entryId != null && r.stackId != null)
  /** Locked with no way to unlock here: everything but Blind edit is off. */
  const lockedOut = locked && onRequestUnlock == null

  /** Run [action] — or, locked, ask to unlock instead. */
  const guarded = (action: () => void) => () => {
    if (locked) {
      if (onRequestUnlock != null) dialogs.openUnlock(onRequestUnlock)
      return
    }
    action()
  }

  /** [there] is the window the faces' titles named at the press, so the action does what they said. */
  const include = async (row: CueActionRow, then: 'programmer' | 'stay', there: typeof elsewhere = null, blindly = false) => {
    const response = await includeCue(row.cueId, row.entryId)
    if (response == null) return
    if (fromShowView && row.entryId != null) setShowInclude({ projectId, cueId: row.cueId, entryId: row.entryId })
    if (then === 'stay') return
    const programmer = `/projects/${projectId}/programmer`
    if (there == null) {
      navigate(programmer)
      return
    }
    replaceDeskSelectionTargets([
      ...response.fixtureKeys.map((key) => ({ type: 'fixture' as const, key })),
      ...response.groupKeys.map((key) => ({ type: 'group' as const, key })),
    ])
    const cue = row.cueNumber ? `Q${row.cueNumber} ${row.name}` : row.name
    toast(`${cue} loaded${blindly ? ' blind' : ''} into the programmer on ${there.name}`, {
      id: PROGRAMMER_ELSEWHERE_TOAST_ID,
      action: { label: 'Open here', onClick: () => navigate(programmer) },
    })
  }

  const editInProgrammer = () => {
    if (one != null) void include(one, 'programmer', elsewhere)
  }

  // Not guarded: Blind edit is the one action that works locked.
  const blindEdit = async () => {
    if (one == null) return
    const there = elsewhere
    setBlindPending(true)
    try {
      const on = await programmerBlindOn(getProgrammerFadeMs())
      if (!on) {
        toast.error('Blind did not come on, so nothing was loaded into the programmer')
        return
      }
      await include(one, 'programmer', there, true)
    } finally {
      setBlindPending(false)
    }
  }

  const load = () => {
    if (one != null) void include(one, 'stay')
  }

  const duplicate = async () => {
    if (duplicating) return
    setDuplicating(true)
    const sent = await Promise.allSettled(
      rows.map((row) =>
        sendShowEdit(projectId, { op: 'duplicateCue', cueId: row.cueId, stackId: row.stackId, entryId: row.entryId }, { held: true }),
      ),
    )
    // A refusal is said as it comes.
    const copies = sent.flatMap((s) => (s.status === 'fulfilled' && s.value.answer != null ? [s.value.answer] : []))
    setDuplicating(false)
    const copy = copies[0]
    // The table lists the copy itself, so it stays where it is.
    if (host === 'table') {
      if (copies.length === 1) toast.success(`Duplicated as “${copy.name}”${copy.stackId == null ? ', in no stack' : ''}`)
      else if (copies.length > 1) toast.success(`Duplicated ${copies.length} cues`)
    } else if (fromShowView) {
      if (copies.length === 1 && copy.entryId == null) toast.success(`Duplicated as “${copy.name}”, in no stack`)
      else if (copies.length > 0) toast.success(`Duplicated ${copies.length} cue${copies.length === 1 ? '' : 's'}`)
      const entryIds = copies.flatMap((c) => (c.entryId != null ? [c.entryId] : []))
      if (entryIds.length > 0) onDuplicated?.(entryIds)
    } else if (rows.length === 1 && copy != null) {
      if (copy.entryId != null && copy.stackId != null) {
        // The bare path lands on the window's sticky view.
        navigate(`/projects/${projectId}/show/stacks/${copy.stackId}?cue=${copy.cueId}&entry=${copy.entryId}`)
      } else {
        toast.success(`Duplicated as “${copy.name}”, in no stack`)
      }
    } else if (copies.length > 0) {
      toast.success(`Duplicated ${copies.length} cue${copies.length === 1 ? '' : 's'} to the end of their stacks`)
    }
  }

  const send = (edits: ShowEdit[]) => {
    sendShowEdits(projectId, edits).catch(ignoreReportedError)
  }

  const removeFromStack = () => {
    send(placed.map((row) => ({ op: 'removeEntry', stackId: row.stackId!, entryId: row.entryId!, cueId: row.cueId })))
  }

  const askDelete = () => {
    const seen = new Set<number>()
    const cues: CueToDelete[] = []
    for (const row of rows) {
      if (seen.has(row.cueId)) continue
      seen.add(row.cueId)
      cues.push({ id: row.cueId, name: row.cueNumber ? `Q${row.cueNumber} ${row.name}` : row.name })
    }
    dialogs.openDelete(projectId, cues)
  }

  const addTo = (stackId: number) => {
    send(rows.map((row) => ({ op: 'addCue', stackId, cueId: row.cueId })))
  }

  // One the desk refuses — a number the target already holds — goes back alone, and is named.
  const moveTo = (toStackId: number) => {
    send(
      placed
        .filter((row) => row.stackId !== toStackId)
        .map((row) => ({ op: 'moveEntry', stackId: row.stackId!, entryId: row.entryId!, cueId: row.cueId, toStackId })),
    )
  }

  const copyLink = () => {
    if (one?.entryId == null || one.stackId == null) return
    const url = `${window.location.origin}/projects/${projectId}/show/stacks/${one.stackId}?cue=${one.cueId}&entry=${one.entryId}`
    // `navigator.clipboard` is absent on a plain-http LAN origin, where the phone runner usually is.
    void (async () => {
      try {
        await navigator.clipboard.writeText(url)
        toast.success('Link copied')
      } catch {
        toast.error('Could not copy the link')
      }
    })()
  }

  const moveChoices = one?.stackId != null ? runnable.filter((s) => s.id !== one.stackId) : runnable

  // ── Why each action is off, or null when it is on ──
  const unsavedReason = rows.some((r) => isUnsavedId(r.cueId) || isUnsavedId(r.entryId)) ? 'Not saved yet' : null
  const lockReason = lockedOut ? lockedReason : unsavedReason
  // A row drawn in a stack the desk has not put it in yet can be edited, and not played.
  const placeReason =
    unsavedReason ??
    (stacks != null && placed.some((r) => !deskHolds(stacks.find((s) => s.id === r.stackId), r.entryId!)) ? 'Not saved yet' : null)
  const playReason = lockReason ?? placeReason
  const editReason = lockReason ?? pausedReason
  const oneReason = rows.length > 1 ? ONE_CUE_REASON : null
  // A cue drawn whole (the Cues table) in several places names no entry to remove or move.
  const severalPlaces = rows.some((r) => r.entryId == null && (r.placeCount ?? 0) > 1)
  const severalReason = 'In several places — open it in the stack to change one'
  const unplacedReason = severalPlaces ? severalReason : 'Not in a stack'
  const reasons = {
    edit: playReason ?? oneReason,
    blind: placeReason ?? oneReason,
    load: playReason ?? oneReason,
    record: lockReason ?? oneReason,
    duplicate: editReason ?? (duplicating ? 'Duplicating…' : null),
    remove: editReason ?? (severalPlaces ? severalReason : placed.length === 0 ? unplacedReason : null),
    delete: editReason,
    add: editReason ?? (runnable.length === 0 ? 'No stack to add it to' : null),
    move:
      editReason ??
      (severalPlaces ? severalReason : placed.length === 0 ? unplacedReason : moveChoices.length === 0 ? 'No other stack' : null),
    copyTiming: editReason ?? (runnable.length === 0 ? 'No stack in this show to copy it through' : null),
    link: lockReason ?? oneReason ?? (one?.entryId == null ? unplacedReason : null),
  }

  const blindFace = running
  const editAction: Action = {
    key: 'edit',
    label: 'Edit in programmer',
    icon: <SquarePen className="size-3.5" />,
    title:
      elsewhere == null
        ? 'Load this cue into the programmer and open it — it goes live on stage'
        : `Load this cue into the programmer on ${elsewhere.name} and stay here — it goes live on stage`,
    onSelect: guarded(editInProgrammer),
    reason: reasons.edit,
  }
  const blindAction: Action = {
    key: 'blind',
    label: 'Blind edit in programmer',
    icon: <EyeOff className="size-3.5" />,
    title:
      elsewhere == null
        ? 'Blind on, then load this cue into the programmer and open it — nothing reaches the stage'
        : `Blind on, then load this cue into the programmer on ${elsewhere.name} and stay here — nothing reaches the stage`,
    onSelect: () => void blindEdit(),
    reason: reasons.blind,
  }
  const [face, other] = blindFace ? [blindAction, editAction] : [editAction, blindAction]
  const pending = including || blindPending

  const programmerActions: Action[] = [
    {
      key: 'load',
      label: 'Load into programmer',
      icon: <Download className="size-3.5" />,
      title: blind
        ? 'Load this cue into the programmer and stay — Blind is on, so nothing reaches the stage'
        : 'Load this cue into the programmer and stay — it goes live on stage',
      onSelect: guarded(load),
      reason: reasons.load,
    },
    {
      key: 'record',
      label: 'Record…',
      icon: <Zap className="size-3.5" />,
      title: 'Record the programmer into this cue',
      // Named when it opens — a card's row can move on meanwhile.
      onSelect: guarded(() => one && dialogs.openRecord(projectId, one.cueId, one.name)),
      reason: reasons.record,
    },
    ...(host === 'menu' && one != null && edited
      ? [
          {
            key: 'update-stage',
            label: 'Update stage…',
            icon: <RefreshCw className="size-3.5" />,
            title: 'Send this cue’s stored values and FX to the stage, over its own fade',
            onSelect: guarded(() =>
              dialogs.openUpdateStage({ projectId, cueId: one.cueId, name: one.cueNumber ? `Q${one.cueNumber} ${one.name}` : one.name }),
            ),
            reason: playReason,
          },
        ]
      : []),
  ]
  const stackActions: Action[] = [
    {
      key: 'duplicate',
      label: 'Duplicate',
      icon: <Copy className="size-3.5" />,
      title:
        host === 'table'
          ? 'Copy each cue to the end of its stack, or in no stack where it has none or several'
          : rows.length > 1 || fromShowView
            ? `Copy ${rows.length > 1 ? 'each cue' : 'this cue'} to the end of its stack`
            : 'Copy this cue to the end of its stack and open it',
      onSelect: guarded(() => void duplicate()),
      reason: reasons.duplicate,
    },
    {
      key: 'remove',
      label: 'Remove from stack',
      icon: <ListX className="size-3.5" />,
      title: 'Take it out of this stack — the cue itself is kept',
      onSelect: guarded(removeFromStack),
      reason: reasons.remove,
    },
    {
      key: 'delete',
      label: 'Delete…',
      icon: <Trash2 className="size-3.5" />,
      title: 'Delete the cue, after listing everything that uses it',
      onSelect: guarded(askDelete),
      reason: reasons.delete,
      destructive: true,
    },
  ]

  const stackMenus = (
    <>
      {goNow != null && (
        <>
          <DropdownMenuItem
            disabled={placeReason != null}
            title={placeReason ?? 'Move the playhead here and fire this cue now'}
            onSelect={() => goTo?.goNow(goNow.stackId, goNow.entryId)}
          >
            <Play className="size-3.5" />
            Go to this cue now
          </DropdownMenuItem>
          <DropdownMenuSeparator />
        </>
      )}
      <DropdownMenuSub>
        <DropdownMenuSubTrigger disabled={reasons.add != null} title={reasons.add ?? undefined}>
          <ListPlus className="size-3.5" />
          Add to stack…
        </DropdownMenuSubTrigger>
        <DropdownMenuSubContent>
          <DropdownMenuLabel className="text-xs">Share {rows.length > 1 ? 'these cues' : 'this cue'} with</DropdownMenuLabel>
          {runnable.map((s) => (
            <DropdownMenuItem key={s.id} onSelect={guarded(() => addTo(s.id))}>
              {s.name}
            </DropdownMenuItem>
          ))}
        </DropdownMenuSubContent>
      </DropdownMenuSub>
      <DropdownMenuSub>
        <DropdownMenuSubTrigger disabled={reasons.move != null} title={reasons.move ?? undefined}>
          <ArrowRightLeft className="size-3.5" />
          Move to stack…
        </DropdownMenuSubTrigger>
        <DropdownMenuSubContent>
          <DropdownMenuLabel className="text-xs">Move {rows.length > 1 ? 'these entries' : 'this entry'} to the end of</DropdownMenuLabel>
          {moveChoices.map((s) => (
            <DropdownMenuItem key={s.id} onSelect={guarded(() => moveTo(s.id))}>
              {s.name}
            </DropdownMenuItem>
          ))}
        </DropdownMenuSubContent>
      </DropdownMenuSub>
      <DropdownMenuItem
        disabled={reasons.copyTiming != null}
        title={reasons.copyTiming ?? (rows.length > 1 ? 'Give the other cues the first one’s transition lanes, fade and curve' : 'Give other cues this one’s transition lanes, fade and curve')}
        onSelect={guarded(() => dialogs.openCopyTiming({ projectId, cues: rows }))}
      >
        <Timer className="size-3.5" />
        Copy timing to…
      </DropdownMenuItem>
      {/* The addresses QLab sends to reach this place and this cue (lighting7 OSC plan §4). */}
      {one != null && unsavedReason == null && (
        <CopyOscAddressMenu
          projectId={projectId}
          records={[...(one.entryId != null ? [{ kind: 'ENTRY' as const, id: one.entryId }] : []), { kind: 'CUE', id: one.cueId }]}
          menu="dropdown"
        />
      )}
      {one != null && unsavedReason == null && (
        <AssignCueToSurfaceItem projectId={projectId} cueId={one.cueId} entryId={one.entryId} name={one.cueNumber != null ? `Q${one.cueNumber} · ${one.name}` : one.name} menu="dropdown" />
      )}
      {/* A link names this origin, which only the cloud's shell can open in remote mode. */}
      {!isRemoteMode() && (
        <DropdownMenuItem
          disabled={reasons.link != null}
          title={reasons.link ?? undefined}
          onSelect={guarded(copyLink)}
        >
          <Link className="size-3.5" />
          Copy link
        </DropdownMenuItem>
      )}
    </>
  )

  if (host === 'menu') {
    return (
      <>
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button
              type="button"
              aria-label="Cue actions"
              className={cn(
                'inline-flex size-6 items-center justify-center rounded text-current hover:bg-foreground/10',
                className,
              )}
              onClick={(e) => e.stopPropagation()}
            >
              <MoreHorizontal className="size-4" />
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" onClick={(e) => e.stopPropagation()}>
            {[face, other].map((a) => (
              <MenuAction
                key={a.key}
                action={pending ? { ...a, reason: 'Loading the cue…' } : a}
                amber={a.key === 'blind' && blindFace}
              />
            ))}
            {programmerActions.map((a) => (
              <MenuAction key={a.key} action={a} />
            ))}
            <DropdownMenuSeparator />
            {stackActions.map((a) => (
              <MenuAction key={a.key} action={a} />
            ))}
            <DropdownMenuSeparator />
            {stackMenus}
          </DropdownMenuContent>
        </DropdownMenu>
        {/* Drawn here only where no provider is mounted. The dialogs are portaled, but React events
            still bubble through the tree, and here it runs through the phone card's header — whose
            click scrolls the Prompt Book and toggles anchor placing. */}
        <span className="contents" onClick={(e) => e.stopPropagation()}>
          {dialogs.local}
        </span>
      </>
    )
  }

  const folds = FOLDS[host]
  return (
    // 4px between controls on the bar, which carries the cell verbs too and is otherwise 12px short
    // at 600 of sheet, just above where the Show view becomes the phone runner.
    <div className={cn('flex shrink-0 items-center', host === 'strip' ? 'gap-1.5' : 'gap-1', className)} data-cue-actions={host}>
      {/* The split button: the face, then its menu holding the other edit. */}
      <div className="inline-flex shrink-0" data-split-face={face.key}>
        <Button
          size="sm"
          className={cn(
            'h-7 gap-1 rounded-r-none text-xs',
            blindFace && 'bg-amber-500 text-amber-950 hover:bg-amber-400',
          )}
          disabled={face.reason != null || pending}
          title={face.reason ?? face.title}
          aria-label={face.label}
          onClick={face.onSelect}
        >
          {pending ? <Loader2 className="size-3.5 animate-spin" /> : face.icon}
          <span className={folds.split}>{face.label}</span>
        </Button>
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Button
              size="sm"
              className={cn(
                'h-7 w-6 rounded-l-none border-l border-background/30 px-0',
                blindFace && 'bg-amber-500 text-amber-950 hover:bg-amber-400',
              )}
              aria-label="More ways to edit"
              disabled={other.reason != null || pending}
              title={other.reason ?? undefined}
            >
              <ChevronDown className="size-3.5" />
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="start">
            <MenuAction action={pending ? { ...other, reason: 'Loading the cue…' } : other} />
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
      {programmerActions.map((a) => (
        <StripButton key={a.key} action={a} word={folds.programmer} />
      ))}
      <span aria-hidden className={cn('h-5 w-px shrink-0 bg-border', host === 'strip' && 'mx-0.5')} />
      {stackActions.map((a) => (
        <StripButton key={a.key} action={a} word={folds.stack} />
      ))}
      <DropdownMenu>
        <DropdownMenuTrigger asChild>
          <Button variant="ghost" size="sm" className="h-7 w-7 shrink-0 px-0" aria-label="More cue actions">
            <MoreHorizontal className="size-3.5" />
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end">{stackMenus}</DropdownMenuContent>
      </DropdownMenu>
      {dialogs.local}
    </div>
  )
})

interface Action {
  key: string
  label: string
  icon: ReactNode
  title: string
  onSelect: () => void
  /** Why it is off; null when it is on. */
  reason: string | null
  destructive?: boolean
}

function StripButton({ action, word }: { action: Action; word: string }) {
  return (
    <Button
      variant={action.destructive ? 'ghost' : 'outline'}
      size="sm"
      className={cn(
        'h-7 shrink-0 gap-1 text-xs',
        action.destructive && 'text-destructive hover:text-destructive',
      )}
      disabled={action.reason != null}
      title={action.reason ?? action.title}
      aria-label={action.label}
      onClick={action.onSelect}
    >
      {action.icon}
      <span className={word}>{action.label}</span>
    </Button>
  )
}

function MenuAction({ action, amber = false }: { action: Action; amber?: boolean }) {
  return (
    <DropdownMenuItem
      disabled={action.reason != null}
      title={action.reason ?? action.title}
      onSelect={action.onSelect}
      className={cn(
        action.destructive && 'text-destructive focus:text-destructive',
        amber && 'text-amber-500 focus:text-amber-500',
      )}
    >
      {action.icon}
      {action.label}
    </DropdownMenuItem>
  )
}
