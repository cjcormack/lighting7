package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import uk.me.cormack.lighting7.fx.FxLanding
import uk.me.cormack.lighting7.fx.FxSkip
import uk.me.cormack.lighting7.fx.fxLanding
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.LookFxSpec
import uk.me.cormack.lighting7.state.State

/** A head an FX at [at] in a tool call does not run on. */
internal data class FxSkipAt(val at: String, val skip: FxSkip)

/**
 * [spec] on [targets] as the MCP tools check it before storing or running it (moving-head FX plan
 * D2, D3): the attribute that will run, with each head it skips added to [skips]. Throws naming [at]
 * when it runs on no head, which the tool answers as a refusal.
 */
internal fun landedFxAttribute(
    state: State,
    at: String,
    targets: FxTargetsRef,
    spec: LookFxSpec,
    skips: MutableList<FxSkipAt>,
): String = when (val landing = fxLanding(state, targets, spec)) {
    is FxLanding.Refused -> throw IllegalArgumentException("$at: ${landing.message}")
    is FxLanding.Lands -> {
        landing.skipped.mapTo(skips) { FxSkipAt(at, it) }
        landing.attribute
    }
}

/** The heads an FX skips, as `fxSkipped`; omitted when every head takes every FX. */
internal fun JsonObjectBuilder.putFxSkips(skips: List<FxSkipAt>) {
    if (skips.isEmpty()) return
    putJsonArray("fxSkipped") {
        for (s in skips) {
            addJsonObject {
                put("fx", s.at)
                put("fixture", s.skip.targetKey)
                put("attribute", s.skip.attribute)
                put("reason", s.skip.reason)
            }
        }
    }
}
