package uk.me.cormack.lighting7.routes

import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.fx.ProgrammerLayer
import uk.me.cormack.lighting7.fx.maskAllows
import uk.me.cormack.lighting7.models.BuskDeskFunction
import uk.me.cormack.lighting7.models.BuskPadKind
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.DaoBuskPads
import uk.me.cormack.lighting7.models.LayerSource
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.venue.VenueException
import org.slf4j.LoggerFactory
import java.util.UUID
import uk.me.cormack.lighting7.fx.takeLooseCue
import uk.me.cormack.lighting7.midi.ActionOutcome
import uk.me.cormack.lighting7.fx.CODE_CUE_STACK_LIMIT
import uk.me.cormack.lighting7.fx.CueStackLimitException
import uk.me.cormack.lighting7.fx.CODE_GO_TOO_SOON
import uk.me.cormack.lighting7.fx.GoTooSoonException

/**
 * **A busk pad press, decided once.** The busk view's `POST /busk/pads/{padId}/press` and a
 * surface's `PressPad` binding are two ways of making one gesture, and the whole reason this is a
 * service rather than a route body is that the two must not diverge — the solo rules, the
 * empty-selection refusals and the cue toggle are the pad's behaviour, not the HTTP endpoint's.
 *
 * It answers an [Outcome] rather than responding, because only one of its two callers has a reply
 * channel: a MIDI press has nowhere to put a 400, so a refusal is a log line there and a coded
 * error here. That is also why the refusals carry their codes as data — the route maps them back to
 * the strings the client already branches on.
 *
 * Every pad is playback (hall-notes D6): a palette or Look pad takes a pad hold
 * ([uk.me.cormack.lighting7.fx.PadHolds]), never a programmer layer — unless the press is an
 * **Include** (D8), which loads the pad into the programmer instead. Its rules are documented at
 * [routeApiRestBuskPress].
 */
internal object BuskPressService {
    private val logger = LoggerFactory.getLogger(BuskPressService::class.java)

    /** What a press did, or why it did nothing. */
    sealed interface Outcome {
        /**
         * [kind] is `PALETTE`, `LOOK`, `CUE`, `CUE_STACK` or `DESK_FUNCTION`. [action] is `"applied"` or
         * `"removed"`; for a stack pad `started`, `advanced`, `released`, `stayed` or `empty` (busk-stack
         * plan D9); for an arm pad `armed` or `disarmed` (pyro plan D9).
         */
        data class Pressed(
            val kind: String,
            val action: String,
            val fxCount: Int,
            val released: Int,
            val omitted: List<String> = emptyList(),
            val notCovered: List<String> = emptyList(),
            /** Whether the press was an Include (hall-notes D8): into the programmer, not a hold. */
            val include: Boolean = false,
            /** A cue Include's warnings, as the Include sheet's answer carries them. */
            val warnings: List<String> = emptyList(),
        ) : Outcome

        /** The pad, its record or its page is gone — or the pad is malformed, which reads the same. */
        data object NotFound : Outcome

        /**
         * A palette press that could not be made: a generic palette with nothing selected, or one
         * outside the selection's mask (`PALETTE_OUTSIDE_MASK`).
         */
        data class Refused(val message: String, val code: String?) : Outcome

        /** A target the press named does not resolve in the live patch. */
        data class TargetMissing(val message: String) : Outcome

        /**
         * A stack pad's GO the desk could not make as things stand — a full band (`CUE_STACK_LIMIT`),
         * or a stack that stopped or went between the press's read and its GO — a 409, as the stack
         * routes answer it. An arm pad's arm under a venue hold is one too (`VENUE_HOLD`), as the arm
         * route answers it.
         */
        data class Conflict(val message: String, val code: String?) : Outcome
    }

    /**
     * Read a pad and everything its press depends on, in **one transaction** — the pad, its record
     * and, when its bank is solo, the records on its sibling pads. One read so a page rewritten by
     * another client mid-press cannot release the wrong set.
     *
     * Returns null for a pad that is not this project's, or whose row is malformed.
     */
    fun plan(state: State, projectId: Int, padId: Int): PressPlan? = transaction(state.database) {
        planInTransaction(state, projectId) { DaoBuskPad.findById(padId) }
    }

    /** [plan] addressed by uuid — what a binding carries, since an int id does not survive a clone. */
    fun planByUuid(state: State, projectId: Int, padUuid: UUID): PressPlan? = transaction(state.database) {
        planInTransaction(state, projectId) { DaoBuskPad.find { DaoBuskPads.uuid eq padUuid }.firstOrNull() }
    }

    private fun planInTransaction(state: State, projectId: Int, find: () -> DaoBuskPad?): PressPlan? {
        val pad = find() ?: return null
        val bank = pad.bank
        if (bank.column.page.project.id.value != projectId) return null
        val record = when (pad.kind) {
            BuskPadKind.PALETTE -> pad.palette!!.let { t ->
                PressRecord.Palette(
                    source = LayerSource.palette(t.id.value, t.uuid, t.name),
                    family = t.familyOf(),
                    isGeneric = t.isGenericPalette(),
                )
            }
            BuskPadKind.LOOK -> PressRecord.Look(pad.look!!.layerSource())
            // A cue pad names the cue and holds it loose (cue model plan D6): no stack, no entry.
            BuskPadKind.CUE -> PressRecord.Cue(pad.cue!!.id.value)
            // A stack pad names a busk stack and GOs it (busk-stack plan D9).
            BuskPadKind.CUE_STACK -> PressRecord.Stack(pad.cueStack!!.id.value)
            // A desk-function pad works the desk, and takes no part in its bank's solo (pyro plan D9).
            BuskPadKind.DESK_FUNCTION -> return PressPlan(projectId, PressRecord.Function(pad.function!!), emptySet(), emptyList(), emptyList())
            // A malformed pad is absent everywhere it is read, this route included.
            null -> return null
        }
        // The siblings, read beside the source, each through `kind` so a malformed sibling
        // is as absent here as on every other read. A record sitting on two pads of one
        // bank is not its own sibling, so the pressed record's identity is taken out of
        // both sets.
        val siblings = if (bank.solo) {
            DaoBuskPad.find { (DaoBuskPads.bank eq bank.id) and (DaoBuskPads.id neq pad.id) }.toList()
        } else {
            emptyList()
        }
        val ownUuid = (record as? PressRecord.Layer)?.source?.uuid
        val ownCue = (record as? PressRecord.Cue)?.cueId
        val ownStack = (record as? PressRecord.Stack)?.stackId
        return PressPlan(
            projectId = projectId,
            record = record,
            layerSiblings = siblings
                .mapNotNullTo(HashSet()) { sibling ->
                    when (sibling.kind) {
                        BuskPadKind.PALETTE -> sibling.palette!!.uuid
                        BuskPadKind.LOOK -> sibling.look!!.uuid
                        BuskPadKind.CUE, BuskPadKind.CUE_STACK, BuskPadKind.DESK_FUNCTION, null -> null
                    }
                }
                .also { it.remove(ownUuid) },
            cueSiblings = siblings
                .filter { it.kind == BuskPadKind.CUE }
                .map { it.cue!!.id.value }
                .filter { it != ownCue }
                .distinct(),
            stackSiblings = siblings
                .filter { it.kind == BuskPadKind.CUE_STACK }
                .map { it.cueStack!!.id.value }
                .filter { it != ownStack }
                .distinct(),
        )
    }

    /**
     * Apply [plan] with [targets] as the press's selection and [families] as its attribute mask.
     *
     * Runs outside any transaction: it touches the engine, not the database. Every pad's hold snaps,
     * with no fade and no beat-division override.
     *
     * [families] null is every attribute. Under a mask (multi-screen plan D5, table in §3.3): a
     * **template** whose family is outside it is refused by name — a template's layer is already
     * masked to its own family, so the intersection is the family itself or nothing. A **Look**
     * ignores both [targets] and [families] — it lands whole (absolute-looks plan D1, D3) — and a
     * **cue** has no targets to be masked on. The mask rides the press rather than being read from
     * the desk fact here (D4), because an unlinked window's targets are not the desk's and its mask
     * should not be either.
     */
    fun apply(
        state: State,
        plan: PressPlan,
        targets: List<CueTargetDto>,
        families: Set<AttributeFamily>? = null,
        include: Boolean = false,
    ): Outcome {
        if (include) return pressIntoProgrammer(state, plan, targets, families)
        val manager = state.show.cueStackManager
        val holds = manager.holds
        val pads = state.show.padHolds

        /**
         * Let go of every cue sibling's loose hold; returns how many. Only an *on* press calls this.
         * A sibling a stack holds stays on stage — the solo bank owns its pads' loose holds, not a
         * running stack (cue model plan D11).
         */
        fun stopCueSiblings(): Int = plan.cueSiblings.count { cueId ->
            holds.looseHeld(cueId).also { held -> if (held) holds.dropLoose(state, cueId) }
        }

        /**
         * Stop every running sibling stack over its release time (busk-stack plan D6, D10); returns how
         * many. Only an *on* press calls this.
         */
        fun stopStackSiblings(announce: Boolean = true): Int = plan.stackSiblings.count { stackId ->
            manager.isStackActive(stackId).also { running -> if (running) manager.stopStack(state, stackId) }
        }.also { if (announce && it > 0) state.show.fixtures.cueStackListChanged() }

        return when (val record = plan.record) {
            is PressRecord.Layer -> {
                val pressTargets = when (record) {
                    is PressRecord.Palette -> {
                        // A generic template's rows take their targets from the press, so with
                        // none the layer would assert nothing while lighting the pad. A
                        // per-fixture template names its own heads and lands on them.
                        if (record.isGeneric && targets.isEmpty()) {
                            return Outcome.Refused(
                                "This palette needs a selection to press onto",
                                CODE_PALETTE_NEEDS_SELECTION,
                            )
                        }
                        targets.map { CueTargetDto(it.type, it.key) }
                    }
                    // A Look lands whole: whatever is selected, it names no targets.
                    is PressRecord.Look -> emptyList()
                }
                // The same dead-pad reading under a mask: a layer the cook would skip whole is
                // refused rather than lit — on the *on* arm only (`pressWouldRelease`).
                if (record is PressRecord.Palette && families != null && !maskAllows(families, record.family) &&
                    !pads.wouldRelease(record.source.uuid, pressTargets)
                ) {
                    return Outcome.Refused(
                        paletteOutsideMaskMessage(record.source.name, record.family, families),
                        CODE_PALETTE_OUTSIDE_MASK,
                    )
                }
                try {
                    val outcome = pads.toggle(
                        source = record.source,
                        targets = pressTargets,
                        attributeMask = (record as? PressRecord.Palette)?.family?.name,
                        releaseSiblings = plan.layerSiblings,
                    )
                    val stopped = if (outcome.action == "applied") stopCueSiblings() + stopStackSiblings() else 0
                    // The busk-pad door of the press log. Templates only — a Look has no recents
                    // row — and only on the arm that put it on, since a release is not a press
                    // (`PalettePressLog`). A refusal above has already returned.
                    if (record is PressRecord.Palette && outcome.action == "applied") {
                        PalettePressLog.record(state, plan.projectId, record.source.id)
                    }
                    Outcome.Pressed(record.kind.name, outcome.action, outcome.fxCount, outcome.released + stopped, outcome.omitted, outcome.notCovered)
                } catch (e: IllegalStateException) {
                    Outcome.TargetMissing(e.message ?: "Target not found")
                }
            }
            is PressRecord.Cue -> {
                // A press always toggles the cue's loose hold (D11): a cue live only through a stack
                // takes one, which puts it on top of every stack (D10); a second press lets it go,
                // leaving whatever stack also holds it on stage.
                if (!holds.looseHeld(record.cueId)) {
                    val released = pads.release(plan.layerSiblings)
                    val stopped = stopCueSiblings() + stopStackSiblings()
                    val press = holds.takeLooseCue(state, record.cueId)
                        ?: return Outcome.NotFound
                    Outcome.Pressed(BuskPadKind.CUE.name, "applied", press.acquired.fxCount, released + stopped)
                } else {
                    val removed = holds.dropLoose(state, record.cueId).fxRemoved
                    Outcome.Pressed(BuskPadKind.CUE.name, "removed", removed, 0)
                }
            }
            // The stack's own GO announces the list once, sibling stops included.
            is PressRecord.Stack -> pressStack(state, record) {
                pads.release(plan.layerSiblings) + stopCueSiblings() + stopStackSiblings(announce = false)
            }
            is PressRecord.Function -> pressFunction(state, record)
        }
    }

    /** A desk-function pad's press (pyro plan D9): the arm pad toggles the arm, never firing or extending it. */
    private fun pressFunction(state: State, record: PressRecord.Function): Outcome = when (record.function) {
        BuskDeskFunction.EFFECTS_ARM -> {
            val kind = BuskPadKind.DESK_FUNCTION.name
            try {
                when (state.effectsService.toggleArm("arm pad")) {
                    true -> Outcome.Pressed(kind, "armed", 0, 0)
                    false -> Outcome.Pressed(kind, "disarmed", 0, 0)
                    null -> Outcome.Conflict("No show is loaded to arm", ActionOutcome.NO_SHOW)
                }
            } catch (e: VenueException) {
                Outcome.Conflict(e.message ?: "Output is held", e.code)
            }
        }
    }

    /**
     * An **Include** press (hall-notes D8): the pad into the programmer rather than a hold. A palette
     * or Look pad is the programmer's own press ([ProgrammerLayerStack.toggle]), solo siblings taken
     * off the programmer's layers by the same rule; a cue pad is the programmer's Include of that cue under the press's mask.
     * Nothing playback moves: no pad hold, loose hold or stack is taken or let go. A stack pad has no
     * one cue to load and is refused (`INCLUDE_NEEDS_CUE`).
     */
    private fun pressIntoProgrammer(
        state: State,
        plan: PressPlan,
        targets: List<CueTargetDto>,
        families: Set<AttributeFamily>?,
    ): Outcome = when (val record = plan.record) {
        is PressRecord.Layer -> {
            val pressTargets = when (record) {
                is PressRecord.Palette -> {
                    if (record.isGeneric && targets.isEmpty()) {
                        return Outcome.Refused("This palette needs a selection to press onto", CODE_PALETTE_NEEDS_SELECTION)
                    }
                    targets.map { CueTargetDto(it.type, it.key) }
                }
                is PressRecord.Look -> emptyList()
            }
            if (record is PressRecord.Palette && families != null && !maskAllows(families, record.family) &&
                !pressWouldRelease(state, record.source.uuid, pressTargets)
            ) {
                return Outcome.Refused(
                    paletteOutsideMaskMessage(record.source.name, record.family, families),
                    CODE_PALETTE_OUTSIDE_MASK,
                )
            }
            try {
                val outcome = state.show.programmerLayerStack.toggle(
                    source = record.source,
                    targets = pressTargets,
                    attributeMask = (record as? PressRecord.Palette)?.family?.name,
                    releaseSiblings = plan.layerSiblings,
                )
                if (record is PressRecord.Palette && outcome.action == "applied") {
                    PalettePressLog.record(state, plan.projectId, record.source.id)
                }
                Outcome.Pressed(
                    record.kind.name, outcome.action, outcome.fxCount, outcome.released, outcome.omitted, outcome.notCovered,
                    include = true,
                )
            } catch (e: IllegalStateException) {
                Outcome.TargetMissing(e.message ?: "Target not found")
            }
        }
        is PressRecord.Cue -> {
            val project = state.projectManager.currentProject
            when (val result = performProgrammerInclude(state, project, record.cueId, null, mask = families, fadeMs = 0)) {
                is IncludeCoreResult.Cue -> Outcome.Pressed(
                    BuskPadKind.CUE.name, "included", result.outcome.fxSpawned, 0,
                    include = true, warnings = result.outcome.warnings,
                )
                is IncludeCoreResult.Failure ->
                    if (result.notFound) Outcome.TargetMissing(result.message) else Outcome.Refused(result.message, null)
                is IncludeCoreResult.Look -> error("a cue Include answered a Look")
            }
        }
        is PressRecord.Stack -> Outcome.Refused(
            "A stack pad has no one cue to include: include a cue pad, or the cue from its stack",
            CODE_INCLUDE_NEEDS_CUE,
        )
        is PressRecord.Function -> Outcome.Refused("A desk-function pad has nothing to include", CODE_INCLUDE_NEEDS_CUE)
    }

    /** What *Include all pads* did: pad layers loaded into the programmer, and the holds of those layers let go. */
    data class IncludedAll(val included: Int, val released: Int)

    /**
     * *Include all pads* (hall-notes D8): every held palette and Look pad loaded into the programmer in
     * press order, each as its Include press would, then its hold let go. A pad the programmer already
     * holds on those heads is left on rather than toggled off, and still counts as loaded. A pad whose
     * press fails (a target gone) keeps its hold. Cue pads' loose holds are not pad holds and stay.
     */
    fun includeAll(state: State): IncludedAll {
        val stack = state.show.programmerLayerStack
        val pads = state.show.padHolds
        val loaded = ArrayList<ProgrammerLayer>()
        for (layer in pads.layers()) {
            val source = layer.source
            try {
                if (!stack.wouldRelease(source.uuid, layer.targets)) {
                    val outcome = stack.toggle(source = source, targets = layer.targets, attributeMask = layer.attributeMask)
                    if (source.isPalette && outcome.action == "applied") {
                        PalettePressLog.record(state, state.projectManager.currentProject.id.value, source.id)
                    }
                }
                loaded += layer
            } catch (e: IllegalStateException) {
                logger.warn("Include all pads skipped '{}': {}", source.name, e.message)
            }
        }
        return IncludedAll(loaded.size, pads.releaseLayers(loaded))
    }

    /**
     * A stack pad's tap is the stack's GO (busk-stack plan D9). Stopped, it starts the stack on its
     * armed or first cue and, in a solo bank, takes [releaseSiblings] off (D10); running, it advances
     * one cue and takes nothing off — at the end of the stack that releases it, loops or stays, as the
     * stack is set. A stack with no cues answers `empty` and touches nothing.
     */
    private fun pressStack(state: State, record: PressRecord.Stack, releaseSiblings: () -> Int): Outcome {
        val manager = state.show.cueStackManager
        val kind = BuskPadKind.CUE_STACK.name
        // GO's meaning is `CueStackManager.go`'s alone; what it did is read from what the stack was.
        val wasActive = manager.isStackActive(record.stackId)
        val was = manager.getActiveEntryId(record.stackId)
        val result = try {
            manager.go(state, record.stackId)
        } catch (e: CueStackLimitException) {
            return Outcome.Conflict(e.message ?: "Too many live stacks", CODE_CUE_STACK_LIMIT)
        } catch (e: GoTooSoonException) {
            return Outcome.Conflict(e.message!!, CODE_GO_TOO_SOON)
        } catch (e: IllegalArgumentException) {
            // A stopped stack with no cue entries has nothing to start.
            if (!wasActive) return Outcome.Pressed(kind, "empty", 0, 0)
            return Outcome.Conflict(e.message ?: "The stack moved under the press", null)
        } catch (e: IllegalStateException) {
            return Outcome.Conflict(e.message ?: "The stack moved under the press", null)
        } ?: return Outcome.Pressed(kind, "empty", 0, 0)
        val outcome = when {
            !wasActive -> Outcome.Pressed(kind, "started", result.fxCount, releaseSiblings())
            result.released -> Outcome.Pressed(kind, "released", 0, 0)
            result.entryId == was -> Outcome.Pressed(kind, "stayed", 0, 0)
            else -> Outcome.Pressed(kind, "advanced", result.fxCount, 0)
        }
        state.show.fixtures.cueStackListChanged()
        return outcome
    }

    /** What *Release all pads* let go: palette and Look pad holds, and cue pads' loose holds. */
    data class ReleasedAll(val padHolds: Int, val cues: Int)

    /**
     * *Release all pads* (hall-notes D7): every pad hold, and the loose hold of every cue a pad of
     * [projectId] presses. A stack pad's stack keeps running, as a stack is released by its own GO.
     * The programmer is untouched.
     */
    fun releaseAll(state: State, projectId: Int): ReleasedAll {
        val holds = state.show.cueStackManager.holds
        val padCues = transaction(state.database) {
            DaoBuskPad.find { DaoBuskPads.cue.isNotNull() }
                .filter { it.bank.column.page.project.id.value == projectId }
                .mapNotNullTo(LinkedHashSet()) { it.cue?.id?.value }
        }
        val padHolds = state.show.padHolds.releaseAll()
        val cues = padCues.count { cueId ->
            holds.looseHeld(cueId).also { held -> if (held) holds.dropLoose(state, cueId) }
        }
        return ReleasedAll(padHolds, cues)
    }

    /** [plan] then [apply], for a caller with nothing to say between the two. */
    fun pressByUuid(
        state: State,
        projectId: Int,
        padUuid: UUID,
        targets: List<CueTargetDto>,
        families: Set<AttributeFamily>? = null,
        include: Boolean = false,
    ): Outcome = planByUuid(state, projectId, padUuid)?.let { apply(state, it, targets, families, include) } ?: Outcome.NotFound
}

/** What the one transaction read about the pressed pad. */
internal data class PressPlan(
    /**
     * The project the pad was read under — already checked against the page's own, so it is the
     * pad's project and not merely the caller's belief about it.
     *
     * Carried so [BuskPressService.apply] can record a template press without a second read: the
     * press log scopes its update by project, and `apply` runs outside any transaction.
     */
    val projectId: Int,
    val record: PressRecord,
    /** Template and Look uuids on the sibling pads — what `toggle` / `release` take off. */
    val layerSiblings: Set<UUID>,
    /** The cue on every sibling pad. */
    val cueSiblings: List<Int>,
    /** The stack on every sibling stack pad (busk-stack plan D10). */
    val stackSiblings: List<Int>,
)

internal sealed interface PressRecord {
    sealed interface Layer : PressRecord {
        val source: LayerSource
        val kind: BuskPadKind
    }

    /** [family] is the template's own (`familyOf`), the mask its layer carries and the one a selection mask tests. */
    data class Palette(override val source: LayerSource, val family: AttributeFamily?, val isGeneric: Boolean) : Layer {
        override val kind get() = BuskPadKind.PALETTE
    }

    data class Look(override val source: LayerSource) : Layer {
        override val kind get() = BuskPadKind.LOOK
    }

    /** A cue pad's cue, held loose by a press (cue model plan D6) — it names no stack. */
    data class Cue(val cueId: Int) : PressRecord

    /** A stack pad's busk stack, which a press GOs (busk-stack plan D9). */
    data class Stack(val stackId: Int) : PressRecord

    /** A desk-function pad's function, which a press works (pyro plan D9). */
    data class Function(val function: BuskDeskFunction) : PressRecord
}
