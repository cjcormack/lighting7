package uk.me.cormack.lighting7.show

import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.ProgrammerStore
import uk.me.cormack.lighting7.history.ProgrammerHistory

/**
 * What a **same-project reload** carries from the show being replaced into its successor
 * (`ProjectManager.switchProject` with the current project's id: a sync pull imported whole, a venue
 * Update, Detach, Extract, Attach, a venue's Discard). Those rebuild the whole [Show] from the database, because what changed
 * underneath can be anything; without a carry the rig went dark and stayed dark until the operator
 * started everything again. With one, the successor starts on the outgoing show's last frame
 * ([values]) and [Show.resume] brings back what was running, crossfading whatever moved.
 *
 * Taken by [capture] before the outgoing show is torn down — its effects stop with it.
 */
class ShowCarry internal constructor(
    /**
     * Each controller's frame as the rig is showing it — a parked channel at its park, and a **held**
     * controller (a show behind its venue, `dmx/OutputHold.kt`) at zero on every other channel —
     * which is the successor's starting frame. So a park the reload drops (a pull that unparked it)
     * starts from the parked value, exactly as an unpark hands it down, rather than from whatever sat
     * in the buffer under it; and a reload that lifts a hold (an Update, Detach) brings the new
     * show up from dark rather than putting the held show's old-patch levels on the new addresses.
     */
    val values: Map<Universe, Map<Int, UByte>>,
    /** Each live stack and its live entry, as (stackId, entryId), to GO again (cue model plan P2). */
    val liveEntries: List<Pair<Int, Int>>,
    /** The [liveEntries]' stacks gone to without their follow (`CueStackManager.playTransition`), which stay so. */
    val followsWithheld: Set<Int>,
    /** Each armed standby, stack → entry, to arm again after the GOs (which consume it). */
    val standbys: Map<Int, Int>,
    /** The live stacks the playhead left, kept on stage until its next GO (`CueStackManager.holdUntilPlayheadGo`). */
    val heldForPlayheadGo: Set<Int>,
    /** The stacks a Release at the end stopped, which have nothing on deck until their next start (busk-stack plan D3). */
    val releasedAtEnd: Set<Int>,
    /** Each stack's FX amount below full (effects plan D10), set before the GOs so their effects arrive weighed. */
    val stackFxAmounts: Map<Int, Double>,
    /**
     * Each live stack's band and rank (busk-stack plan D5), restored before the GOs so the stacks
     * compose in the order the operator last GO'd them, whatever order the GOs run in.
     */
    val stackRanks: Map<Int, uk.me.cormack.lighting7.fx.StackRanks.Place>,
    /**
     * The loosely held cues, oldest press first, to take again in that order (cue model plan §3.4). A
     * pad hold's cue among them names its layer in [padLayers].
     */
    val looseCues: List<Int>,
    /** Each pad hold's layer by the cue it was held under (hall-notes D6), taken again in its place among [looseCues]. */
    val padLayers: Map<Int, uk.me.cormack.lighting7.fx.ProgrammerLayer> = emptyMap(),
    /** Each playback level above 0 (busk-surface-mcp plan D14), set again after the loose holds. */
    val playbackLevels: Map<uk.me.cormack.lighting7.fx.PlaybackLevels.Key, Double> = emptyMap(),
    /** Where Move in dark holds each stack's dark heads, by stack and head (`MoveInDarkService.heldPlaces`). */
    val darkPlaces: Map<Int, Map<String, List<uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment>>> = emptyMap(),
    /** The programmer itself — values, layers, sideband, Blind — handed over whole. */
    val programmerStore: ProgrammerStore,
    /**
     * Which targets are located, and what each asserted: the bookkeeping for the store's LOCATE
     * slots, so they travel together and the next Locate press releases rather than re-asserts.
     */
    val locateManager: LocateManager,
    /** The check and its place in its list, for the store's `CHECK` slots it describes (phone-views plan D18). */
    val checkManager: CheckManager,
    /** The programmer's steps to undo and redo, which describe the store and Locate carried with them. */
    val programmerHistory: ProgrammerHistory,
    /**
     * The effects nothing else will bring back: neither a cue's (its GO respawns it) nor a programmer
     * layer's (the layer's recook does). What the operator ran by hand, Include's ad-hoc children, a
     * script's. The instances themselves move to the successor's engine; their phase restarts.
     */
    val effects: List<FxInstance>,
    /** The show-time recorder's open run, so a reload mid-show neither loses a run that is not recorded nor splits one that is. */
    val showRun: ShowRunRecorder.Carry? = null,
) {
    companion object {
        fun capture(show: Show): ShowCarry = ShowCarry(
            values = show.fixtures.controllers.associate { controller ->
                val buffer = if (controller.held) emptyMap() else controller.currentValues
                controller.universe to (1..512).associateWith { channel ->
                    show.parkManager.getParkedValue(controller.universe.universe, channel) ?: buffer[channel] ?: 0u
                }
            },
            liveEntries = show.cueStackManager.getActiveStackIds().mapNotNull { stackId ->
                show.cueStackManager.getActiveEntryId(stackId)?.let { stackId to it }
            },
            followsWithheld = show.cueStackManager.followsWithheld(),
            standbys = show.cueStackManager.runState.armedStandbys(),
            heldForPlayheadGo = show.cueStackManager.heldUntilPlayheadGo(),
            releasedAtEnd = show.cueStackManager.runState.releasedAtEndStacks(),
            stackFxAmounts = show.cueStackManager.fxAmounts.snapshot(),
            stackRanks = show.cueStackManager.holds.ranks.snapshot()
                .filterKeys { show.cueStackManager.isStackActive(it) },
            looseCues = show.cueStackManager.holds.looseCueIdsInPressOrder(),
            padLayers = show.padHolds.heldByCue(),
            playbackLevels = show.playbackLevels.snapshot(),
            darkPlaces = show.moveInDark.heldPlaces(),
            programmerStore = show.programmerStore,
            locateManager = show.locateManager,
            checkManager = show.checkManager,
            programmerHistory = show.programmerHistory,
            // A leaving instance is on its way out, and the successor has no fade to finish it.
            effects = show.fxEngine.getActiveFx().filter {
                it.cueId == null && it.cueStackId == null && it.programmerLayerFxKey == null && !it.leaving
            },
            showRun = show.showRunRecorder.carry(),
        )
    }
}
