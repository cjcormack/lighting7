package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.resources.post
import io.ktor.server.resources.put
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.mcp.requireEffectsAccess
import uk.me.cormack.lighting7.models.CueEventDto
import uk.me.cormack.lighting7.models.CueType
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.RigScope
import uk.me.cormack.lighting7.models.cueEventPatchesOf
import uk.me.cormack.lighting7.models.cueEventsOf
import uk.me.cormack.lighting7.models.cueHoldsAllLoaded
import uk.me.cormack.lighting7.models.parseCueEventList
import uk.me.cormack.lighting7.models.replaceCueEvents
import uk.me.cormack.lighting7.models.toDto
import uk.me.cormack.lighting7.plugins.toMessage
import uk.me.cormack.lighting7.state.EffectsService
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.state.VenueHoldService

/**
 * One-shot effects over REST (stage-view plan session 9, §3.3, P2):
 *
 * - `POST /projects/{id}/effects/arm` `{on, seconds?}` — arm the desk (for [seconds], default 60) or
 *   disarm it; answers the arm as `effects.armed` carries it.
 * - `POST /projects/{id}/patches/{pid}/fire` `{trigger, rehearse?, hold?}` — fire one tube now. 409
 *   `TRIGGER_NOT_ARMED` unarmed, 409 `TRIGGER_NO_CARTRIDGE` on an empty tube (nothing is sent), 409
 *   `TRIGGER_STILL_FIRING` inside the tube's last fire, 400 `TRIGGER_UNKNOWN` for a trigger the
 *   fixture does not have. `rehearse` — or a blind programmer — rehearses: announced, drawn, never
 *   sent, no arm or cartridge needed. `hold` keeps a real fire open until released, and answers its
 *   `holdId`.
 * - `POST /projects/{id}/effects/fire-loaded` `{rehearse?, hold?}`, the body optional — fire every
 *   tube holding a cartridge, together; answers `{fired: [...], holdId?}`. 409 `TRIGGER_NOT_ARMED`
 *   unarmed, 409 `TRIGGER_NO_CARTRIDGE` with none loaded (announced too), 409 `TRIGGER_STILL_FIRING`
 *   when every loaded tube is inside its last fire. Rehearsed, it draws every tube of every cannon;
 *   with no tube on the rig it is `TRIGGER_NO_CARTRIDGE` too.
 * - `POST /projects/{id}/effects/release` `{holdId}` — end a held fire, never sooner than its minimum;
 *   answers `{released}`, false for a hold already ended. Never refused for the project: ending a
 *   fire is always allowed.
 * - `PUT /projects/{id}/patches/{pid}/cartridges` `{trigger?, fitted}` — switch the cartridge in one
 *   tube (or, with no trigger, every tube of the cannon) on or off; answers the arm and the tubes with
 *   a cartridge. 409 `CARTRIDGES_NOT_READ` before the desk has read them at start, or with no show.
 * - Arm and a real fire are 409 `VENUE_HOLD` while the show is behind its venue on output — held, or
 *   running against an older pin (venue plan P5, `state/VenueHoldService.kt`); a rehearsal is not.
 * - `PUT /projects/{id}/cues/{cid}/events` `{events: [{patchId, trigger, offsetMs}]}` — a cue's whole
 *   event list, every problem at once.
 *
 * Arm, fire and cartridges are **the current project's** (its cannons are the ones patched) and, on the
 * public listener, refused unless an admin has allowed them ([requireEffectsAccess]) — both roles
 * may use them on the desk's own listener. They are REST rather than WS commands so the socket gains
 * no operation (P2). The event list is stored data, ungated by the current project like scenery.
 */
internal fun Route.routeApiRestProjectEffects(state: State) {
    post<EffectsArmResource> { resource ->
        call.requireEffectsAccess(state)
        withCurrentProject(state, resource.parent.projectId, "Only the current project's cannons can be armed") { _ ->
            val request = call.receive<ArmRequest>()
            val armed = if (request.on) state.effectsService.arm(request.seconds) else state.effectsService.disarm("disarmed")
            call.respond(armed.toDto())
        }
    }

    post<PatchFireResource> { resource ->
        call.requireEffectsAccess(state)
        withCurrentProject(state, resource.parent.parent.projectId, "Only the current project's cannons can be fired") { project ->
            val request = call.receive<FireRequest>()
            val key = patchKeyOf(state, project.id.value, resource.parent.patchId)
                ?: return@withCurrentProject call.respond(HttpStatusCode.NotFound, ErrorResponse("Patch not found"))
            when (val outcome = state.effectsService.fire(key, request.trigger, EffectsService.Source.PANEL, rehearse = request.rehearse, hold = request.hold)) {
                is EffectsService.FireOutcome.Done -> call.respond(FireResponse(outcome.fired.toDto(), outcome.holdId))
                EffectsService.FireOutcome.Unarmed -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("The desk is not armed: arm it first, or rehearse the fire", "TRIGGER_NOT_ARMED"),
                )
                EffectsService.FireOutcome.NoCartridge -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("That tube holds no cartridge: nothing was sent", "TRIGGER_NO_CARTRIDGE"),
                )
                EffectsService.FireOutcome.StillFiring -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("That tube is still firing: nothing more was sent", "TRIGGER_STILL_FIRING"),
                )
                is EffectsService.FireOutcome.Unknown -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(outcome.message, "TRIGGER_UNKNOWN"))
                is EffectsService.FireOutcome.Held -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse(outcome.message, VenueHoldService.CODE_VENUE_HOLD),
                )
            }
        }
    }

    post<EffectsFireLoadedResource> { resource ->
        call.requireEffectsAccess(state)
        withCurrentProject(state, resource.parent.projectId, "Only the current project's cannons can be fired") { _ ->
            val request = call.receiveText().takeIf { it.isNotBlank() }?.let { body ->
                try {
                    Json.decodeFromString<FireLoadedRequest>(body)
                } catch (e: SerializationException) {
                    throw BadRequestException("Malformed fire-loaded body", e)
                }
            } ?: FireLoadedRequest()
            when (val outcome = state.effectsService.fireLoaded(EffectsService.Source.PANEL, rehearse = request.rehearse, hold = request.hold)) {
                is EffectsService.FireLoadedOutcome.Done -> call.respond(FireLoadedResponse(outcome.fired.map { it.toDto() }, outcome.holdId))
                EffectsService.FireLoadedOutcome.Unarmed -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("The desk is not armed: arm it first, or rehearse the fire", "TRIGGER_NOT_ARMED"),
                )
                EffectsService.FireLoadedOutcome.NoCartridge -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("No tube holds a cartridge: nothing was sent", "TRIGGER_NO_CARTRIDGE"),
                )
                EffectsService.FireLoadedOutcome.StillFiring -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("Every loaded tube is still firing: nothing more was sent", "TRIGGER_STILL_FIRING"),
                )
                is EffectsService.FireLoadedOutcome.NotReady -> call.respond(HttpStatusCode.Conflict, ErrorResponse(outcome.message, "CARTRIDGES_NOT_READ"))
                is EffectsService.FireLoadedOutcome.Held -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse(outcome.message, VenueHoldService.CODE_VENUE_HOLD),
                )
            }
        }
    }

    post<EffectsReleaseResource> {
        call.requireEffectsAccess(state)
        val request = call.receive<ReleaseRequest>()
        call.respond(ReleaseResponse(state.effectsService.release(request.holdId)))
    }

    put<PatchCartridgesResource> { resource ->
        call.requireEffectsAccess(state)
        withCurrentProject(state, resource.parent.parent.projectId, "Only the current project's cartridges can be switched") { project ->
            val request = call.receive<CartridgeRequest>()
            val key = patchKeyOf(state, project.id.value, resource.parent.patchId)
                ?: return@withCurrentProject call.respond(HttpStatusCode.NotFound, ErrorResponse("Patch not found"))
            when (val outcome = state.effectsService.setCartridge(key, request.trigger, request.fitted)) {
                is EffectsService.CartridgeOutcome.Done -> call.respond(outcome.state.toDto())
                is EffectsService.CartridgeOutcome.Unknown -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(outcome.message, "TRIGGER_UNKNOWN"))
                EffectsService.CartridgeOutcome.NotRunning -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("The show is not running, so its cartridges are not read", "CARTRIDGES_NOT_READ"),
                )
                EffectsService.CartridgeOutcome.NotRead -> call.respond(
                    HttpStatusCode.Conflict,
                    ErrorResponse("The desk is still reading the cannons' cartridges — try again in a moment", "CARTRIDGES_NOT_READ"),
                )
            }
        }
    }

    put<CueEventsResource> { resource ->
        withProject(state, resource.parent.projectId) { project ->
            val body = call.receive<JsonObject>()
            val items = (body["events"]?.takeIf { it !is JsonNull } as? JsonArray)
                ?: return@withProject call.respond(HttpStatusCode.BadRequest, ErrorResponse("events is required: an array of {patchId, trigger, offsetMs}"))
            val outcome: Pair<List<CueEventDto>?, Pair<HttpStatusCode, String>?> = transaction(state.database) {
                val cue = DaoCue.findById(resource.cueId)?.takeIf { it.project.id == project.id }
                    ?: return@transaction null to (HttpStatusCode.NotFound to "Cue not found")
                // A marker is an entry, not a cue (cue model plan D12), so no cue id names one.
                val problems = mutableListOf<String>()
                val writes = parseCueEventList(items, cueEventPatchesOf(project), "events", problems, storedAll = cueHoldsAllLoaded(cue.id))
                if (problems.isNotEmpty()) return@transaction null to (HttpStatusCode.BadRequest to problems.joinToString("; "))
                replaceCueEvents(cue, writes)
                RigScope.of(project).let { rig -> cueEventsOf(cue.id).map { it.toDto(rig) } } to null
            }
            val (events, error) = outcome
            if (events == null) {
                val (status, message) = error!!
                call.respond(status, ErrorResponse(message))
                return@withProject
            }
            state.show.fixtures.cueListChanged()
            call.respond(events)
        }
    }
}

private fun patchKeyOf(state: State, projectId: Int, patchId: Int): String? = transaction(state.database) {
    RigScope.of(projectId).patches(DaoFixturePatches.id eq patchId).firstOrNull()?.key
}

@Resource("/{projectId}/effects")
internal data class ProjectEffectsResource(val projectId: String)

@Resource("/arm")
internal data class EffectsArmResource(val parent: ProjectEffectsResource)

@Resource("/fire-loaded")
internal data class EffectsFireLoadedResource(val parent: ProjectEffectsResource)

@Resource("/release")
internal data class EffectsReleaseResource(val parent: ProjectEffectsResource)

@Resource("/fire")
internal data class PatchFireResource(val parent: ProjectPatchResource)

@Resource("/cartridges")
internal data class PatchCartridgesResource(val parent: ProjectPatchResource)

@Resource("/{cueId}/events")
internal data class CueEventsResource(val parent: ProjectCuesResource, val cueId: Int)

@Serializable
data class ArmRequest(val on: Boolean, val seconds: Long? = null)

@Serializable
data class FireRequest(val trigger: String, val rehearse: Boolean = false, val hold: Boolean = false)

@Serializable
data class FireLoadedRequest(val rehearse: Boolean = false, val hold: Boolean = false)

@Serializable
data class ReleaseRequest(val holdId: Long)

@Serializable
data class ReleaseResponse(val released: Boolean)

@Serializable
data class CartridgeRequest(val trigger: String? = null, val fitted: Boolean)

@Serializable
data class FiredDto(
    val fixture: String,
    val fixtureName: String,
    val trigger: String,
    val label: String,
    val at: String,
    val rehearsed: Boolean,
)

@Serializable
data class FireResponse(val fired: FiredDto, val holdId: Long? = null)

@Serializable
data class FireLoadedResponse(val fired: List<FiredDto>, val holdId: Long? = null)

private fun EffectsService.Fired.toDto(): FiredDto =
    toMessage().let { FiredDto(it.fixture, it.fixtureName, it.trigger, it.label, it.at, it.rehearsed) }

/** The arm and the tubes with a cartridge over REST — `effects.armed`'s fields, without the frame's type. */
@Serializable
data class EffectsStateDto(
    val armed: Boolean,
    val armedUntil: String? = null,
    val remainingMs: Long? = null,
    val rehearsal: Boolean = false,
    val tubes: List<uk.me.cormack.lighting7.plugins.CartridgeDto> = emptyList(),
)

internal fun EffectsService.ArmState.toDto(): EffectsStateDto = toMessage().let {
    EffectsStateDto(it.armed, it.armedUntil, it.remainingMs, it.rehearsal, it.tubes)
}
