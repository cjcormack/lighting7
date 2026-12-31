package uk.me.cormack.lighting7.routes

import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.resources.post
import io.ktor.server.response.*
import io.ktor.server.routing.*
import uk.me.cormack.lighting7.state.State

/**
 * The programmer's REST surface.
 *
 * - `record` / `include` / `update` are the authoring loop.
 * - `record-look` records the programmer into a Look — the gesture that creates a *bound* Look.
 *   Masked by an explicit `mask`, because a Look has no type to imply one, and optionally moving
 *   running programmer-band effects in by id.
 *
 * A `make-hard` route stood here too, replacing the programmer's palette references with the
 * literals they resolved to. It went with the `ref:` grammar itself: there are no value-level
 * references left to harden, and "promote a layer's values into local rows" is
 * `POST /cues/{id}/flatten`.
 *
 * Why these three are REST rather than `programmer.*` WS ops, unlike every other programmer
 * operation: they all need a *structured reply* — the created cue, the fixture keys to select,
 * the Mode B checklist — and the programmer WS channel is fire-and-forget with no
 * request/response correlation. They also mutate cues, which is REST's job everywhere else in
 * this codebase, and going through RTK Query gets the client cue-tag invalidation and error
 * surfacing for free. The WS channel stays what it is: live stage state.
 */
internal fun Route.routeApiRestProgrammer(state: State) {
    route("/programmer") {
        post<ProgrammerRecordResource> { handleProgrammerRecord(state) }
        post<ProgrammerRecordLookResource> { handleProgrammerRecordLook(state) }
        post<ProgrammerRecordLookImpactResource> { handleProgrammerRecordLookImpact(state) }
        post<ProgrammerIncludeResource> { handleProgrammerInclude(state) }
        post<ProgrammerUpdateResource> { handleProgrammerUpdate(state) }
        post<ProgrammerPutIntoLookResource> { handleProgrammerPutIntoLook(state) }
    }
}

/** The longest programmer fade a surface or an MCP tool takes, in seconds. */
internal const val MAX_PROGRAMMER_FADE_SECONDS = 600.0

/** What a full programmer clear swept: stored entries, and programmer-band FX instances. */
internal data class ProgrammerClearOutcome(val entryCount: Int, val fxCleared: Int)

/**
 * The full programmer clear: reset the toggle bookkeeping that tracks programmer entries
 * (locate targets, preset toggles and previews) *first*, then remove the programmer-band FX,
 * then sweep and republish the store in one pass. Order matters twice over —
 *
 * - bookkeeping first: the store sweep releases every owner's entries, so running the
 *   subsystems' own release paths afterwards would double-release, and leaving their
 *   bookkeeping would desync the toggles — and, for the Look-layer stack, would let the next
 *   recook put the whole look back on stage after the operator cleared it;
 * - band FX before the store sweep: removing them restores the cascade under their targets
 *   while the programmer still holds its values, so the single [ProgrammerWriter.clearAll]
 *   republish that follows lands every affected key once instead of twice.
 *
 * Clear is specified as "programmer values **and** programmer FX" — busking effects created
 * with `programmerOwned` therefore go with the values they were modulating — and, since the
 * scenery-programmer plan's D1, the scenery the programmer holds, on the same fade. The effects
 * shrink to nothing over it too (effects plan D13) and are removed at 0; a fade of 0 removes them at
 * once, as before. While they shrink they still cover their keys, so the values under them move as
 * the engine's reset pass reads the layer below, not on the values' publish.
 */
internal fun clearProgrammerCompletely(state: State, fadeMs: Long = 0): ProgrammerClearOutcome {
    state.show.locateManager.reset()
    // A live cue's effects Include adopted go back to it running, before the sweep would stop them.
    state.show.cueStackManager.holds.handBackAllAdopted(state)
    state.show.programmerLayerStack.reset()
    val fxCleared = state.show.fxEngine.fadeOutProgrammerBandFx(fadeMs)
    val entryCount = state.show.checkManager.endSwept { state.show.fxEngine.programmer.clearAll(fadeMs) }
    // The programmer's scenery goes with its values, flying home on the same fade (scenery-programmer
    // plan D1). Here rather than in `ProgrammerStore.clearAll`, which takes no fade and which
    // `ProgrammerWriter.clearAll` skips when no value is held — a programmer holding only scenery.
    state.programmerScenery.clear(fadeMs)
    // And its tempos: each held master lands its live tempo (fx-speed plan D8).
    state.programmerTempo.clear()
    // And the include target, which `ProgrammerStore.clearAll` drops only when a value was held. A
    // cue Included for its scenery or its layers alone left it set while every client's
    // `programmer.cleared` dropped its copy — so Including that cue again changed nothing the
    // StateFlow would re-send, and the source strip read *No source* with Update out of reach.
    state.show.programmerStore.lastIncludedTarget = null
    state.show.programmerStore.includedLayerSnapshot = emptyList()
    state.show.programmerStore.includedKeys = null
    state.show.programmerStore.sourceKeys = null
    state.show.programmerStore.recordedValues = null
    return ProgrammerClearOutcome(entryCount, fxCleared)
}

/**
 * Put the programmer into Blind or take it out over [fadeMs], with everything that follows Blind:
 * its Looks' scenery, its held tempos, and the fires it rehearses. Answers whether it changed.
 */
internal fun setProgrammerBlind(state: State, blind: Boolean, fadeMs: Long = 0): Boolean {
    if (state.show.programmerStore.blind == blind) return false
    state.show.fxEngine.programmer.setBlind(blind, fadeMs)
    state.sceneryService.onBlindChanged()
    state.programmerTempo.onBlindChanged()
    state.effectsService.onBlindChanged()
    state.show.checkManager.reasonsChanged()
    return true
}
