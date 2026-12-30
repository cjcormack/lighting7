package uk.me.cormack.lighting7.plugins

import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.CueHold
import uk.me.cormack.lighting7.fx.CueHolds
import uk.me.cormack.lighting7.fx.CueRunState
import uk.me.cormack.lighting7.history.RecordsChanged
import uk.me.cormack.lighting7.history.WriteOrigin
import uk.me.cormack.lighting7.show.FixturesChangeListener

// ─── Outbound (listener-driven; no inbound) ─────────────────────────────

@Serializable
sealed class BroadcastOutMessage : OutMessage()

/**
 * Look CRUD only — created, renamed, deleted. Deliberately *not* fired when a Look's contents
 * change: the client treats this as a cache-invalidation signal, so emitting it per resolution
 * would be an invalidation storm. A contents change publishes `provenanceState` instead (see
 * `routes/lookRepublish.kt`), which is what drives the programmer sheet to re-read resolved values.
 *
 * Replaces `presetListChanged` and the named palette banks' list frame, now that both are one
 * entity, the Look.
 */
@Serializable
@SerialName("lookListChanged")
data object LookListChangedOutMessage : BroadcastOutMessage()

/**
 * A palette (a `templates` row) was created, renamed or deleted.
 *
 * Its own message rather than a reuse of [LookListChangedOutMessage], for the same reason the
 * backend signals are separate: the two invalidate different client caches, and one message would
 * make every Look edit re-read the palette library and vice versa. Contents changes ride the
 * provenance / layer-state frames the edit itself produces.
 */
@Serializable
@SerialName("paletteListChanged")
data object PaletteListChangedOutMessage : BroadcastOutMessage()

/**
 * A palette was **pressed** — applied, from any of the four doors — and now carries [lastPressedAt].
 *
 * Keyed, and deliberately **not** a reuse of [PaletteListChangedOutMessage]: that frame's client
 * bridge invalidates `PaletteList`, `Cue` and `CueList`, and a press happens at busking rate. This
 * one carries the whole of what changed, so the client patches its cached list in place and makes
 * no request at all — the same reasoning [CuesRecomposedOutMessage] records for naming its ids.
 *
 * Flat rather than dotted, against the "new messages take the dotted form" rule in
 * `docs/websocket-engineering.md`, because the failure that rule exists to prevent is a *mixed*
 * family: `paletteListChanged` is flat, and `palettes.pressed` beside it would leave a reader
 * unable to tell which convention this family follows. If the family is ever renamed, both move.
 *
 * [lastPressedAt] is the stamp the server wrote, ISO-8601, not "now": two clients reading their own
 * clocks would order a burst of presses differently from each other and from a refetch.
 */
@Serializable
@SerialName("palettePressed")
data class PalettePressedOutMessage(
    val paletteId: Int,
    val lastPressedAt: String,
) : BroadcastOutMessage()

/**
 * A Look or template contents edit changed what [cueIds] compose to.
 *
 * The contents counterpart to the two list signals above, which is why it carries ids where they
 * carry nothing: those refuse to fire on a contents edit because they invalidate *every* cached
 * expansion, and a retune only moves a handful of cues. Naming them lets a client re-read exactly
 * those, so the frame is affordable at save cadence.
 *
 * [cueIds] is every cue layering the edited record, not only the live ones whose Layer 4 rows were
 * replaced: `GET /cues/{id}/cooked` composes on read, so a dark cue reads stale from the same edit.
 */
@Serializable
@SerialName("cuesRecomposed")
data class CuesRecomposedOutMessage(val cueIds: List<Int>) : BroadcastOutMessage()

@Serializable
@SerialName("cueListChanged")
data object CueListChangedOutMessage : BroadcastOutMessage()

@Serializable
@SerialName("cueStackListChanged")
data object CueStackListChangedOutMessage : BroadcastOutMessage()

@Serializable
@SerialName("cueSlotListChanged")
data object CueSlotListChangedOutMessage : BroadcastOutMessage()

/**
 * The busk layout of [pageIds] changed — page CRUD or reorder, a whole-page layout write, or a
 * record delete that took pads off them. Keyed for [CuesRecomposedOutMessage]'s reason: an edit-mode
 * gesture saves one page, and the client can re-read exactly that one. Dotted, per the naming rule
 * in `docs/websocket-engineering.md`.
 */
@Serializable
@SerialName("busk.layoutChanged")
data class BuskLayoutChangedOutMessage(val pageIds: List<Int>) : BroadcastOutMessage()

/**
 * The busk **rig** changed — a whole-document write, or a group or patch delete that took tiles off
 * it. Keyed by name (dotted, per the naming rule) but **payload-free**: there is one rig per project
 * (busk-further plan D1), so there is no id to carry and the client re-reads the one document.
 */
@Serializable
@SerialName("busk.rigChanged")
data object BuskRigChangedOutMessage : BroadcastOutMessage()

/** [changeId] is the id a window sent the change under, so that it can tell its own (as [RecordsChangedOutMessage]'s). */
@Serializable
@SerialName("patchListChanged")
data class PatchListChangedOutMessage(val changeId: String? = null) : BroadcastOutMessage()

@Serializable
@SerialName("riggingListChanged")
data object RiggingListChangedOutMessage : BroadcastOutMessage()

@Serializable
@SerialName("stageRegionListChanged")
data object StageRegionListChangedOutMessage : BroadcastOutMessage()

/** Scene-element CRUD (stage-view plan session 2), from the REST routes and `set_scene` alike. */
@Serializable
@SerialName("stageElementListChanged")
data object StageElementListChangedOutMessage : BroadcastOutMessage()

/** Saved-viewpoint CRUD, from the REST routes and `set_scene` alike. */
@Serializable
@SerialName("stageViewpointListChanged")
data object StageViewpointListChangedOutMessage : BroadcastOutMessage()

/**
 * Speed-master CRUD only — created, renamed, deleted. Live BPM changes stream over the
 * `speedMasters.*` family instead, for the same storm rationale as [LookListChangedOutMessage]:
 * this message is a cache-invalidation signal, and a tapped tempo would fire it twice a second.
 *
 * Named into the `speedMasters.*` wire namespace even though it is fired from this file's
 * [FixturesChangeListener] like its `*ListChanged` neighbours: the namespace describes the client
 * cache the frame invalidates, not which server component emits it.
 */
@Serializable
@SerialName("speedMasters.listChanged")
data class SpeedMasterListChangedOutMessage(val changeId: String? = null) : BroadcastOutMessage()

/** A script was created, renamed, edited or deleted. */
@Serializable
@SerialName("scriptListChanged")
data class ScriptListChangedOutMessage(val changeId: String? = null) : BroadcastOutMessage()

/** An FX definition (user-created effect) was created, edited or deleted. */
@Serializable
@SerialName("fxDefinitionListChanged")
data object FxDefinitionListChangedOutMessage : BroadcastOutMessage()

@Serializable
@SerialName("showChanged")
data class ShowChangedOutMessage(
    val projectId: Int,
    val activeStackId: Int?,
    val activeStackName: String?,
) : BroadcastOutMessage()

/**
 * A cue stack's run state — live cue, armed next, fade progress. One frame per transition, not a
 * per-tick stream: the client animates the fade locally from [fadeElapsedMs] and
 * [transitionDurationMs], the same way the session that pressed GO always has.
 *
 * Mirrors [uk.me.cormack.lighting7.fx.CueRunState]; see its KDoc for the field semantics, in
 * particular why the fade is described as an elapsed duration rather than a start timestamp.
 */
@Serializable
@SerialName("cueRunStateChanged")
data class CueRunStateChangedOutMessage(
    val projectId: Int,
    val stackId: Int,
    val activeCueId: Int?,
    val nextCueId: Int?,
    /** The entries behind [activeCueId] and [nextCueId], and the armed one (cue model plan P2). */
    val activeEntryId: Int?,
    val nextEntryId: Int?,
    val standbyEntryId: Int?,
    val nextIsArmed: Boolean,
    val transition: Boolean,
    val fadeDurationMs: Long?,
    /** How long the last GO takes, what [fadeElapsedMs] counts towards: the cue's fade, or its transition lanes'. */
    val transitionDurationMs: Long?,
    val fadeElapsedMs: Long?,
    val autoAdvance: Boolean,
    val autoAdvanceDelayMs: Long?,
    val releasedAtEnd: Boolean = false,
) : BroadcastOutMessage() {
    companion object {
        fun of(runState: CueRunState) = CueRunStateChangedOutMessage(
            projectId = runState.projectId,
            stackId = runState.stackId,
            activeCueId = runState.activeCueId,
            nextCueId = runState.nextCueId,
            activeEntryId = runState.activeEntryId,
            nextEntryId = runState.nextEntryId,
            standbyEntryId = runState.standbyEntryId,
            nextIsArmed = runState.nextIsArmed,
            transition = runState.transition,
            fadeDurationMs = runState.fadeDurationMs,
            transitionDurationMs = runState.transitionDurationMs,
            fadeElapsedMs = runState.fadeElapsedMs,
            autoAdvance = runState.autoAdvance,
            autoAdvanceDelayMs = runState.autoAdvanceDelayMs,
            releasedAtEnd = runState.releasedAtEnd,
        )
    }
}

@Serializable
@SerialName("fixturesChanged")
data object FixturesChangedOutMessage : BroadcastOutMessage()

@Serializable
@SerialName("promptBookChanged")
data object PromptBookChangedOutMessage : BroadcastOutMessage()

/**
 * A project's own row changed — name, description or stage bounding box — through the REST edit
 * or the `set_stage` tool. The client re-reads its project queries; without it the Stage view
 * kept drawing the old stage box until a reload.
 */
@Serializable
@SerialName("projectDetailsChanged")
data class ProjectDetailsChangedOutMessage(val projectId: Int) : BroadcastOutMessage()

/** A run of [projectId]'s was written, changed or deleted (show-time plan §3): the client re-reads its runs. */
@Serializable
@SerialName("showRuns.changed")
data class ShowRunsChangedOutMessage(val projectId: Int) : BroadcastOutMessage()

/**
 * What a commit changed, by record ([RecordsChanged]): a window reads again what it drew from those and
 * leaves the rest. `everything` where they are too many to name or the history could not follow them, in
 * [projectId] or, where that is null, in some project. [window] is the `windows.state` id of the window that
 * made the change, and [changeId] the id it gave it, so that window can tell its own.
 */
@Serializable
@SerialName("records.changed")
data class RecordsChangedOutMessage(
    val projectId: Int?,
    val everything: Boolean = false,
    val records: List<ChangedRecordDto> = emptyList(),
    val window: String? = null,
    val changeId: String? = null,
) : BroadcastOutMessage()

/** One record: its [folder] in the export, its row's [id] and [change], `added`, `removed` or `changed` with the [fields] that moved. */
@Serializable
data class ChangedRecordDto(
    val folder: String,
    val id: Int,
    val uuid: String,
    val change: String,
    val fields: List<String> = emptyList(),
    val cueId: Int? = null,
    val stackId: Int? = null,
)

internal fun RecordsChanged.toMessage() = RecordsChangedOutMessage(
    projectId, everything,
    records.map {
        ChangedRecordDto(it.folder, it.id, it.uuid.toString(), it.kind.name.lowercase(), it.fields.toList(), it.cueId, it.stackId)
    },
    window, changeId,
)

// ─── Listener wiring ────────────────────────────────────────────────────

/**
 * What holds each live cue of the current show (cue model plan §3.4, `fx/CueHolds.kt`): per cue,
 * its holds in the order taken and the priority it composes at. **Outbound only** and
 * `StateFlow`-backed (`State.cueHoldsFrame`), so the subscription is the connect snapshot and every
 * change is a whole frame; the socket gains no operation, so `FU-AUTH-WS-PER-MESSAGE` does not fire
 * and `TraceSampling.WS_MESSAGES` needs no row. Pads, slots and the cues table draw D11's two looks
 * from it: a cue held loose is solid, one live only through a stack is an outline. A cue edited
 * since it came on carries `edited` (show-cue-editing plan §3.5), the *Edited since GO* chip.
 */
@Serializable
@SerialName("cueHolds.state")
data class CueHoldsStateOutMessage(
    val projectId: Int?,
    val cues: List<LiveCueHoldsDto>,
) : BroadcastOutMessage() {
    companion object {
        fun of(frame: CueHolds.Frame) = CueHoldsStateOutMessage(
            projectId = frame.projectId,
            cues = frame.cues.map { cue ->
                LiveCueHoldsDto(cue.cueId, cue.priority, cue.holds.map(CueHoldDto::of), cue.stackId, cue.edited)
            },
        )
    }
}

/**
 * One live cue. [stackId] is its highest hold's stack, null when that hold is loose — the stack whose
 * FX amount weighs its effects (effects plan D10). [edited] while its stored rows, layers or effects
 * differ from what came on with it, until *Update stage* or its next first hold.
 */
@Serializable
data class LiveCueHoldsDto(
    val cueId: Int,
    val priority: Int,
    val holds: List<CueHoldDto>,
    val stackId: Int? = null,
    val edited: Boolean = false,
)

/** One hold: `STACK` with its [stackId] and [entryId], or `LOOSE` with its press [seq] (newest on top). */
@Serializable
data class CueHoldDto(
    val kind: String,
    val stackId: Int? = null,
    val entryId: Int? = null,
    val seq: Long? = null,
) {
    companion object {
        fun of(hold: CueHold) = when (hold) {
            is CueHold.Stack -> CueHoldDto("STACK", stackId = hold.stackId, entryId = hold.entryId)
            is CueHold.Loose -> CueHoldDto("LOOSE", seq = hold.seq)
        }
    }
}

/**
 * Registers the [FixturesChangeListener] and the project-change re-registration handler.
 * Returns an `unregister` function the WS teardown should call to detach the listener
 * from whatever [Fixtures] instance is current at disconnect — the project may have
 * switched mid-connection.
 */
fun setupBroadcastSubscriptions(scope: SocketScope): () -> Unit {
    val state = scope.state
    val session = scope.session

    val runStateGate = CueRunStateGate { scope.send(it) }

    val listener = object : FixturesChangeListener {
        // Bridges the non-suspending callback into the suspending [scope.send]; safe to call
        // from any thread because [DefaultWebSocketServerSession] is its own CoroutineScope.
        private fun fire(message: OutMessage) {
            session.launch { scope.send(message) }
        }

        override fun channelsChanged(universe: Universe, changes: Map<Int, UByte>) {
            if (universe.subnet != 0) return
            fire(ChannelStateOutMessage(changes.map { ChannelState(universe.universe, it.key, it.value) }))
        }

        override fun controllersChanged() {
            fire(UniversesStateOutMessage(buildUniverseList(state)))
        }

        override fun fixturesChanged() {
            fire(FixturesChangedOutMessage)
            fire(buildChannelMappingMessage(state))
            // And the layer frame, for its **resolved** half: `applied` expands groups against
            // live membership, so adding a head to the front wash changes what every layer
            // already on the stack covers without changing a single layer. Nothing else would
            // re-send it — the layer list is untouched — and the pads would keep drawing rings
            // computed against the old rig until an unrelated press.
            fire(ProgrammerHandler.layerState(state))
        }

        override fun lookListChanged() = fire(LookListChangedOutMessage)
        override fun paletteListChanged() = fire(PaletteListChangedOutMessage)
        override fun palettePressed(paletteId: Int, lastPressedAt: String) =
            fire(PalettePressedOutMessage(paletteId, lastPressedAt))
        override fun cuesRecomposed(cueIds: List<Int>) = fire(CuesRecomposedOutMessage(cueIds))
        override fun cueListChanged() = fire(CueListChangedOutMessage)
        override fun cueStackListChanged() = fire(CueStackListChangedOutMessage)
        override fun cueSlotListChanged() = fire(CueSlotListChangedOutMessage)
        override fun buskLayoutChanged(pageIds: List<Int>) = fire(BuskLayoutChangedOutMessage(pageIds))
        override fun buskRigChanged() = fire(BuskRigChangedOutMessage)
        override fun patchListChanged() = fire(PatchListChangedOutMessage(WriteOrigin.current()?.changeId))
        override fun riggingListChanged() = fire(RiggingListChangedOutMessage)
        override fun stageRegionListChanged() = fire(StageRegionListChangedOutMessage)
        override fun stageElementListChanged() = fire(StageElementListChangedOutMessage)
        override fun stageViewpointListChanged() = fire(StageViewpointListChangedOutMessage)
        override fun speedMasterListChanged() = fire(SpeedMasterListChangedOutMessage(WriteOrigin.current()?.changeId))
        override fun scriptListChanged() = fire(ScriptListChangedOutMessage(WriteOrigin.current()?.changeId))
        override fun fxDefinitionListChanged() = fire(FxDefinitionListChangedOutMessage)

        override fun showChanged(
            projectId: Int,
            activeStackId: Int?,
            activeStackName: String?,
        ) {
            fire(ShowChangedOutMessage(projectId, activeStackId, activeStackName))
        }

        override fun cueRunStateChanged(runState: CueRunState) {
            session.launch { runStateGate.change(runState) }
        }

        override fun promptBookChanged() = fire(PromptBookChangedOutMessage)
        override fun projectDetailsChanged(projectId: Int) = fire(ProjectDetailsChangedOutMessage(projectId))
        override fun showRunsChanged(projectId: Int) = fire(ShowRunsChangedOutMessage(projectId))
    }

    // The desk's history outlives a project switch, so one subscription does for the socket's life.
    val stopRecords = state.history.announcements.listen { changed ->
        val message = changed.toMessage()
        session.launch { scope.send(message) }
    }

    var currentFixtures = state.show.fixtures
    currentFixtures.registerListener(listener)

    // Connect snapshots for the three channel-family states this file broadcasts changes for
    // (see docs/websocket-engineering.md §"Snapshot rule"). One snapshot job for all three
    // rather than three: `scope.send` only throws on a serialization bug, which fails the whole
    // session scope anyway, so splitting them buys no isolation. Clients must not read anything
    // into the order — the families are set up in separate coroutines and the burst as a whole
    // has none. The matching request messages stay as explicit resync.
    scope.sendSnapshot {
        send(buildChannelStateMessage(state))
        send(UniversesStateOutMessage(buildUniverseList(state)))
        send(buildChannelMappingMessage(state))
    }

    // Run-state snapshot, for the same reason plus one more: a session that opens mid-fade
    // gets a non-null `fadeElapsedMs` and animates the remainder instead of nothing.
    //
    // Captured after the listener is registered, so a GO in between is never missed, and
    // through [runStateGate], which drops the snapshot when the listener's frame for that GO
    // went first. One transaction for the whole walk, since each `runStateFor` would otherwise
    // open its own.
    val runStateSnapshot = transaction(state.database) {
        val runState = state.show.cueStackManager.runState
        runState.stacksWithRunState().map { runState.runStateFor(state, it) }
    }
    if (runStateSnapshot.isNotEmpty()) {
        scope.sendSnapshot {
            for (runState in runStateSnapshot) runStateGate.snapshot(runState)
        }
    }

    // Re-register on project switch — the previous project's [Fixtures] instance is replaced
    // wholesale, so a stale registration would silently stop firing. No `drop(1)` here: it used
    // to skip `projectChangedFlow`'s replay-1 cached event, but that flow is replay-0 now (the
    // connect snapshot is `projectState`, not a replayed change event), and a `drop(1)` against
    // an empty replay cache swallows the *first real* switch instead — leaving the connection
    // listening to the outgoing project's [Fixtures] for the rest of its life.
    scope.subscribe(state.projectManager.projectChangedFlow) {
        currentFixtures.unregisterListener(listener)
        currentFixtures = state.show.fixtures
        currentFixtures.registerListener(listener)
    }

    // The holds frame: one subscription for the life of the socket, since the flow is the State's
    // and every show publishes into it.
    scope.subscribe(state.cueHoldsFrame) { scope.send(CueHoldsStateOutMessage.of(it)) }

    return {
        stopRecords()
        currentFixtures.unregisterListener(listener)
    }
}
