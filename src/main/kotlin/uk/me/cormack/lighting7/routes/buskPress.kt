package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.request.receive
import io.ktor.server.resources.post
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.serialization.Serializable
import uk.me.cormack.lighting7.fx.parseFamilies
import uk.me.cormack.lighting7.mcp.requireEffectsAccess
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.state.State

private const val PAD_NOT_FOUND = "Busk pad not found"

/** 400 code: a generic template's rows take their targets from the press, so with none it asserts nothing. */
internal const val CODE_PALETTE_NEEDS_SELECTION = "PALETTE_NEEDS_SELECTION"

/** 400 code: an Include press on a stack pad, which has no one cue to load (hall-notes D8). */
internal const val CODE_INCLUDE_NEEDS_CUE = "INCLUDE_NEEDS_CUE"

/**
 * `POST /projects/{id}/busk/pads/{padId}/press` — the busk view's one gesture.
 *
 * The press itself lives in [BuskPressService]; this is its HTTP door. It was one function until
 * session 4 of the midi-surface plan gave a control surface a `PressPad` binding: a hardware press
 * and a screen press of one pad have to be the same press, and a route body cannot be called from
 * the MIDI router. What moved out is the whole of the behaviour; what stayed is the mapping from
 * [BuskPressService.Outcome] to a status and a coded body.
 *
 * A press goes through the pad, and **the bank decides the siblings** (busk-layout plan D4): the
 * pad, its record and — when the bank is solo — the records on its sibling pads are read in one
 * transaction, exactly as the template toggle reads its group, so a page rewritten by another
 * client mid-press cannot release the wrong set. Then, by kind:
 *
 * - a **template** → a pad hold (`PadHolds.toggle`, hall-notes D6) with its derived family mask and
 *   the siblings, refused by name when the selection's mask leaves that family out
 *   (`PALETTE_OUTSIDE_MASK`) — on the on arm only, an off press coming off under any mask;
 * - a **Look** → the same `toggle`, whole (absolute-looks plan P1): no targets and no mask, whatever
 *   the press carries, on taking every sibling off whole and off taking every layer of it off;
 * - a **cue** → apply / stop through `CueStackManager`, exactly as a cue slot presses: a toggle,
 *   lit from the stack's `activeCueId`, live without being the playhead. Never the playhead's GO.
 * - a **stack** → the busk stack's GO (busk-stack plan D9): stopped it starts, running it advances.
 * - an **arm pad** (pyro plan D9) → toggles the arm, gated as the arm route is (`REMOTE_EFFECTS_DISABLED`,
 *   409 `VENUE_HOLD`); outside its bank's solo, and an Include press of it is refused (`INCLUDE_NEEDS_CUE`).
 *
 * **Solo has one meaning for every kind** (D6): pressing one *on* turns its siblings off. A palette
 * sibling under a palette press is narrowed on the pressed heads by `toggle`'s own
 * `releaseSiblings` rule; a Look sibling, which cannot be narrowed, comes off whole, and a Look
 * press takes every layer sibling off whole (absolute-looks plan P3); a cue sibling that is live is
 * stopped; and a cue press takes its layer siblings off *wholesale* through
 * [uk.me.cormack.lighting7.fx.PadHolds.release], because a cue has no targets to narrow by. A
 * running sibling stack is stopped over its release time by every kind's on press, and a stack pad's
 * press is *on* only when it starts its stack (busk-stack plan D10); an advance takes nothing off. An
 * **off** press releases nothing, whatever the kind. A stacking bank (solo off) has no siblings at
 * all.
 *
 * An **Include** press (`include: true`, hall-notes D8) loads the pad into the programmer instead
 * and moves nothing playback: a template or Look pad is `ProgrammerLayerStack.toggle`, as the
 * programmer's palette strip presses it, its solo siblings taken off the programmer's layers; a cue
 * pad is the programmer's Include of the cue; a stack pad is refused (`INCLUDE_NEEDS_CUE`).
 *
 * `/palettes/{id}/toggle` and `/looks/{id}/toggle` remain the programmer's, for its palette strip
 * and the AI, with no solo siblings (hall-notes D10). A palette's family replacement (apply-model D2)
 * is the press's own in both tiers.
 */
internal fun Route.routeApiRestBuskPress(state: State) {
    post<BuskPadPressResource> { resource ->
        withCurrentProject(
            state,
            resource.projectId,
            { p -> "Cannot press busk pads in project '${p.name}' - only the current project is live" },
        ) { project ->
            val request = call.receive<BuskPressRequest>()
            val plan = BuskPressService.plan(state, project.id.value, resource.padId)
            if (plan == null) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse(PAD_NOT_FOUND))
                return@withCurrentProject
            }
            if (plan.record is PressRecord.Function && !request.include) call.requireEffectsAccess(state)
            val families = try {
                val masked = plan.record is PressRecord.Palette || (request.include && plan.record is PressRecord.Cue)
                if (masked) parseFamilies(request.families) else null
            } catch (e: IllegalArgumentException) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Bad mask"))
                return@withCurrentProject
            }
            val outcome = BuskPressService.apply(state, plan, request.targets, families = families, include = request.include)
            when (outcome) {
                is BuskPressService.Outcome.Pressed -> call.respond(
                    BuskPressResponse(
                        outcome.kind, outcome.action, outcome.fxCount, outcome.released, outcome.omitted, outcome.notCovered,
                        include = outcome.include, warnings = outcome.warnings,
                    ),
                )
                is BuskPressService.Outcome.Refused ->
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse(outcome.message, code = outcome.code))
                is BuskPressService.Outcome.Conflict ->
                    call.respond(HttpStatusCode.Conflict, ErrorResponse(outcome.message, code = outcome.code))
                // A target that vanished between the read and the press is a 404 about the target,
                // not about the pad — the shape `toggle`'s IllegalStateException already carried.
                is BuskPressService.Outcome.TargetMissing ->
                    call.respond(HttpStatusCode.NotFound, ErrorResponse(outcome.message))
                BuskPressService.Outcome.NotFound ->
                    call.respond(HttpStatusCode.NotFound, ErrorResponse(PAD_NOT_FOUND))
            }
        }
    }
}

/**
 * `POST /projects/{id}/busk/pads/release-all` — *Release all pads* (hall-notes D7): every palette and
 * Look pad hold and every cue pad's loose hold let go. The programmer and the stacks are untouched.
 */
internal fun Route.routeApiRestBuskReleaseAll(state: State) {
    post<BuskPadsReleaseAllResource> { resource ->
        withCurrentProject(
            state,
            resource.projectId,
            { p -> "Cannot release busk pads in project '${p.name}' - only the current project is live" },
        ) { project ->
            val released = BuskPressService.releaseAll(state, project.id.value)
            call.respond(BuskReleaseAllResponse(released.padHolds, released.cues))
        }
    }
}

/**
 * `POST /projects/{id}/busk/pads/include-all` — *Include all pads* (hall-notes D8): every held palette
 * and Look pad loaded into the programmer in press order, then its hold let go. Cue pads' loose holds
 * and the stacks are untouched.
 */
internal fun Route.routeApiRestBuskIncludeAll(state: State) {
    post<BuskPadsIncludeAllResource> { resource ->
        withCurrentProject(
            state,
            resource.projectId,
            { p -> "Cannot include busk pads in project '${p.name}' - only the current project is live" },
        ) {
            val result = BuskPressService.includeAll(state)
            call.respond(BuskIncludeAllResponse(result.included, result.released))
        }
    }
}

@Resource("/{projectId}/busk/pads/include-all")
internal data class BuskPadsIncludeAllResource(val projectId: String)

/** [included] palette and Look pads loaded into the programmer, and [released] pad holds let go. */
@Serializable
internal data class BuskIncludeAllResponse(val included: Int, val released: Int)

@Resource("/{projectId}/busk/pads/release-all")
internal data class BuskPadsReleaseAllResource(val projectId: String)

/** [padHolds] palette and Look layers let go, and [cues] cue pads' loose holds. */
@Serializable
internal data class BuskReleaseAllResponse(val padHolds: Int, val cues: Int)

@Resource("/{projectId}/busk/pads/{padId}/press")
internal data class BuskPadPressResource(val projectId: String, val padId: Int)

/**
 * The selection and its attribute mask, a palette pad's: both ignored, unread, for a cue or a Look
 * pad. [families] (`AttributeFamily` names) absent is every attribute and an unknown name is 400;
 * a palette outside it is `PALETTE_OUTSIDE_MASK` — multi-screen plan D5.
 */
@Serializable
internal data class BuskPressRequest(
    val targets: List<CueTargetDto> = emptyList(),
    val families: List<String>? = null,
    /** An Include press (hall-notes D8): the pad into the programmer rather than a hold. */
    val include: Boolean = false,
)

@Serializable
internal data class BuskPressResponse(
    /** `PALETTE`, `LOOK`, `CUE`, `CUE_STACK` or `DESK_FUNCTION`. */
    val kind: String,
    /**
     * `"applied"` or `"removed"`; a stack pad's `started`, `advanced`, `released`, `stayed` or `empty`;
     * a cue pad's Include `included`; an arm pad's `armed` or `disarmed`.
     */
    val action: String,
    val fxCount: Int,
    /**
     * What an *on* press turned off: layer siblings narrowed or dropped and cue siblings stopped in a
     * solo bank, plus the palettes of a pressed palette's family and kind it replaced (apply-model
     * D2). Always 0 for an off press.
     */
    val released: Int = 0,
    /** A per-fixture palette's heads the press did not name (palette-references plan D14). */
    val omitted: List<String> = emptyList(),
    /** Pressed heads the palette lands nothing on (D14). */
    val notCovered: List<String> = emptyList(),
    /** Whether the press was an Include: what it did is in the programmer. */
    val include: Boolean = false,
    /** A cue pad Include's warnings (`IncludeOutcome.warnings`). */
    val warnings: List<String> = emptyList(),
)
