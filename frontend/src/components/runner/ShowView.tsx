import { memo, useCallback, useMemo } from 'react'
import { useMarkedUnsaved, useShowStacks } from '@/hooks/useShowStacks'
import { isUnsavedId } from '@/lib/showEdits/showEdits'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { sayNotSavedYet } from '@/components/saves/notSaved'
import { sendShowEdit } from './sendShowEdit'
import type { CueStack } from '@/api/cueStacksApi'
import { StackDetail } from './StackDetail'
import { ShowOverview } from './ShowOverview'
import type { CardsListView } from '@/components/ViewSwitcher'
import { nextAvailableName } from '@/lib/cueUtils'
import { useCueGoToContext } from './cueGoTo'
import { refuseUnsavedPlace } from './deskPlace'
import { useStackRun } from '@/hooks/useStackRun'

interface ShowViewProps {
  projectId: number
  /** As the desk has them: this draws the window's own edits over them. */
  stacks: CueStack[]
  drillStackId: number | null
  onDrillStack: (id: number | null) => void
  activeStackId: number | null
  /** The live entry, as the server has it — the stable "on stage" marker. */
  activeEntryId: number | null
  /**
   * Cue armed for the next GO. Only meaningful in the live stack, and only reached the row once
   * session 2b unified the transport — `StackDetail` has accepted this and `CueCardEditor` has
   * drawn a blue "next" accent from it since 2a, but nothing supplied it, so the whole affordance
   * was unreachable in Show while Run had it.
   */
  standbyEntryId?: number | null
  /** The playhead's stack id — its rows read their own fade from it. See `useCueFade`. */
  fadeStackId?: number | null
  /** Cues this session has already run, for the "played" tick. */
  completedCueIds?: number[]
  /** Prompt-book reading position per cue. */
  locationByCue?: Map<number, string>
  /** Arm a cue as the next GO. */
  onSetStandby?: (cueId: number, entryId: number) => void
  /** Show-safe mode: no dragging, no inline edits, no destructive actions. */
  locked?: boolean
  /** A running show is unlocked — tints the header row with the chrome above it. */
  unlockedWarning?: boolean
  /** Whether a cue's card is open — a predicate, because two can be. See `useCueExpansion`. */
  isExpanded: (entryId: number) => boolean
  onToggleExpanded: (entryId: number) => void
  /** The cue named in the URL, if any. */
  openedEntryId?: number | null
  /** Record the programmer into a new cue in this stack — what replaced "Add Cue". */
  onRecordIntoStack?: (stackId: number) => void
  /** Cards, the cue sheet or the Timeline, for the drilled stack. See `StackDetail`. */
  view?: CardsListView
  onOpenBook?: (cueId: number) => void
  onRequestUnlock?: () => void
  /** Open a stack's cue table on the cues its Move in dark read-out counts (`?dark=1`). */
  onShowDarkCues?: (stackId: number) => void
  /** The drilled stack's cue table shows only those cues; [onShowAllCues] lifts it. */
  darkOnly?: boolean
  onShowAllCues?: () => void
}

// Memoized: `ShowPage` subscribes to the runner slice (via `useShowTransport` for the Row 3 show
// bar), so it re-renders on every fade frame. Its props are stable during a fade — `activeEntryId` is
// the server cursor, not the optimistic fade cursor — so memo keeps the whole editor subtree from
// reconciling ~60x/sec while a cue fades.
//
// That is why no fade *value* is a prop here, only `fadeStackId`. Session 2b needed a fade
// countdown on the row and passing one through would have re-rendered the whole list every frame
// with this memo still in place, looking like it was working. Each row reads its own instead — see
// `useCueFade`.
export const ShowView = memo(function ShowView({
  projectId,
  stacks: savedStacks,
  drillStackId,
  onDrillStack,
  activeStackId,
  activeEntryId,
  standbyEntryId,
  fadeStackId,
  completedCueIds,
  locationByCue,
  onSetStandby,
  locked,
  unlockedWarning,
  isExpanded,
  onToggleExpanded: toggleExpanded,
  openedEntryId,
  onRecordIntoStack,
  view,
  onOpenBook,
  onRequestUnlock,
  onShowDarkCues,
  darkOnly,
  onShowAllCues,
}: ShowViewProps) {
  const { stacks } = useShowStacks(projectId, savedStacks)
  const { unsavedEntries, unsavedStacks } = useMarkedUnsaved(projectId, savedStacks)

  const drillStack = drillStackId != null ? stacks.find((s) => s.id === drillStackId) : null
  const onPlayhead = drillStackId != null && drillStackId === activeStackId
  // Any other stack that is running — a busk stack, or a show stack held live — draws its own run
  // from the server's frames (D6). Its next lights as the playhead's standby does; arming stays the
  // playhead's, below.
  const run = useStackRun(onPlayhead ? null : drillStack)
  const offRun = run != null && run.running ? run : null

  // Off the playhead a row's standby action is *Next: Act 2 Q8*, where the page offers it.
  const goTo = useCueGoToContext()
  const offPlayheadNext = drillStackId != null && drillStackId !== activeStackId && goTo?.reaches(drillStackId) === true
  const makeNext = useCallback(
    (_cueId: number, entryId: number) => {
      if (drillStackId != null) goTo?.next(drillStackId, entryId)
    },
    [goTo, drillStackId],
  )

  // The open card is addressed in the stack as the desk has it.
  const savedDrillStack = savedStacks.find((s) => s.id === drillStackId)
  const onToggleExpanded = useCallback(
    (entryId: number) => {
      if (!refuseUnsavedPlace(savedDrillStack, entryId)) toggleExpanded(entryId)
    },
    [savedDrillStack, toggleExpanded],
  )
  const drill = useCallback((id: number) => (isUnsavedId(id) ? sayNotSavedYet() : onDrillStack(id)), [onDrillStack])

  // The names on every stack's rows, which a new separator's must differ from. A cue in no stack is
  // not among them and may share one.
  const existingRowNames = useMemo(() => new Set(stacks.flatMap((s) => s.cues.map((c) => c.name))), [stacks])

  // In-stack separators are marker *entries* (lighting7 cue model plan D12): a labelled row of
  // the stack's list with no cue, made, renamed and removed on the stack.
  const handleAddMarker = useCallback(() => {
    if (drillStackId == null) return
    const label = nextAvailableName('New Separator', existingRowNames)
    sendShowEdit(projectId, { op: 'addMarker', stackId: drillStackId, label }).catch(ignoreReportedError)
  }, [drillStackId, projectId, existingRowNames])

  const handleMarkerRename = useCallback(
    (entryId: number, label: string, gesture: string) => {
      if (drillStackId == null) return
      // Typed before any pause, so none refuses it.
      sendShowEdit(projectId, { op: 'renameMarker', stackId: drillStackId, entryId, label }, { held: true, gesture }).catch(ignoreReportedError)
    },
    [projectId, drillStackId],
  )

  const handleMarkerDelete = useCallback(
    (entryId: number) => {
      if (drillStackId == null) return
      sendShowEdit(projectId, { op: 'removeMarker', stackId: drillStackId, entryId }).catch(ignoreReportedError)
    },
    [projectId, drillStackId],
  )

  if (drillStack) {
    return (
      <StackDetail
        stack={drillStack}
        stacks={stacks}
        projectId={projectId}
        activeEntryId={onPlayhead ? activeEntryId : offRun != null ? drillStack.activeEntryId : null}
        standbyEntryId={onPlayhead ? standbyEntryId : offRun != null ? drillStack.nextEntryId : null}
        // A stack being read has no fade of its own, and the playhead's runner says nothing about
        // these rows; a running stack off the playhead is timed by the server's frames.
        fadeStackId={onPlayhead ? fadeStackId : offRun != null ? drillStack.id : null}
        fadeSource={onPlayhead ? 'playhead' : 'server'}
        completedCueIds={onPlayhead ? completedCueIds : offRun?.completedCueIds}
        locationByCue={locationByCue}
        // `setStandby` arms against the *playhead's* stack, so a stack that is merely being read
        // never gets it: one click would replace the live stack's armed cue with a cue not in it.
        onSetStandby={onPlayhead ? onSetStandby : offPlayheadNext ? makeNext : undefined}
        locked={locked}
        unlockedWarning={unlockedWarning}
        isExpanded={isExpanded}
        onToggleExpanded={onToggleExpanded}
        openedEntryId={openedEntryId}
        onBack={() => onDrillStack(null)}
        onRecordIntoStack={onRecordIntoStack}
        onAddMarker={handleAddMarker}
        onMarkerRename={handleMarkerRename}
        onMarkerDelete={handleMarkerDelete}
        view={view}
        onOpenBook={onOpenBook}
        onRequestUnlock={onRequestUnlock}
        onShowDarkCues={onShowDarkCues}
        darkOnly={darkOnly}
        onShowAllCues={onShowAllCues}
        unsavedEntries={unsavedEntries}
      />
    )
  }

  // Overview — the project's ordered stacks + separators.
  return (
    <ShowOverview
      projectId={projectId}
      stacks={stacks}
      activeStackId={activeStackId}
      onDrillStack={drill}
      locked={locked}
      unlockedWarning={unlockedWarning}
      onShowDarkCues={onShowDarkCues}
      unsavedStacks={unsavedStacks}
    />
  )
})
