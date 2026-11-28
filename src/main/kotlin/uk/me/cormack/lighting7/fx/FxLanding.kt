package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.fixture.FixtureAttributeCatalogue
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.LookFxSpec
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.state.State

/**
 * Whether a stored FX will run on its targets, asked before it is stored (moving-head FX plan D2).
 *
 * The answer is the engine's own: the target the spawn would build ([FxSpawner.resolveTargetForCue])
 * and the heads its expansion paints ([FxSpawner.landingHeads]), so a write checked here runs as
 * checked. [FxLanding.Lands.attribute] is the attribute that runs, which the MCP tools store.
 */
internal sealed interface FxLanding {
    /** It runs on [heads] (fixture or cell keys); each head of the targets it does not reach is in [skipped]. */
    data class Lands(val attribute: String, val heads: List<String>, val skipped: List<FxSkip>) : FxLanding

    /** It runs nowhere: [message] names the FX, its attribute and its targets. */
    data class Refused(val message: String) : FxLanding
}

/** A head of an FX's targets that it does not run on, and why. */
internal data class FxSkip(val targetKey: String, val attribute: String, val reason: String)

/** [spec] on [targets]: where it lands, or why it lands nowhere. */
internal fun fxLanding(state: State, targets: FxTargetsRef, spec: LookFxSpec): FxLanding {
    val named = "FX '${spec.fxType}'"
    val attribute = spec.attribute ?: FxSpawner.inferredAttribute(state, spec)
        ?: return FxLanding.Refused(
            "$named names no attribute and its family '${spec.family}' implies none" +
                (paletteStepsProblem(state, spec)?.let { ": $it" } ?: "; give 'attribute'"),
        )
    val pointed = "$named on $attribute cannot be pointed at ${describe(targets)}"
    val group = ((targets as? FxTargetsRef.Single)?.target as? TargetRef.Group)?.key
    if (group != null && runCatching { state.show.fixtures.untypedGroup(group) }.isFailure) {
        return FxLanding.Refused("$pointed: no group '$group' is patched")
    }
    val (target, painted) = try {
        val resolved = FxSpawner.resolveTargetForCue(state, targets, spec.copy(attribute = attribute))
            ?: return FxLanding.Refused(pointed)
        FxSpawner.landingHeads(state, spec, resolved)
    } catch (e: Exception) {
        return FxLanding.Refused("$pointed: ${e.message}")
    }
    val skipped = skippedHeads(state, targets, target, painted.toSet())
    if (painted.isEmpty()) {
        return FxLanding.Refused(
            "$named on ${target.attribute} lands on no head of ${describe(targets)}" +
                (skipped.distinctBy { it.reason }.takeIf { it.isNotEmpty() }
                    ?.joinToString("; ", prefix = " — ") { "${it.targetKey}: ${it.reason}" } ?: ""),
        )
    }
    return FxLanding.Lands(target.attribute, painted, skipped)
}

/**
 * An FX palette's [spec] against the whole patch (D3): a palette names no targets, so it is refused
 * only where no fixture in the rig can take it, and skips nothing.
 */
internal fun fxLandingInPatch(state: State, spec: LookFxSpec): FxLanding {
    val keys = state.show.fixtures.fixtures.map { it.key }
    if (keys.isEmpty()) return FxLanding.Refused("FX '${spec.fxType}' has no fixture to land on: the patch is empty")
    return when (val landing = fxLanding(state, FxTargetsRef.of(keys.map { TargetRef.Fixture(it) }), spec)) {
        is FxLanding.Lands -> landing.copy(skipped = emptyList())
        is FxLanding.Refused -> FxLanding.Refused(
            "FX '${spec.fxType}'" + (spec.attribute ?: FxSpawner.inferredAttribute(state, spec))?.let { " on $it" }.orEmpty() +
                " lands on no fixture in the patch",
        )
    }
}

private fun paletteStepsProblem(state: State, spec: LookFxSpec): String? {
    if (state.show.fxRegistry.getRegistration(spec.fxType)?.id != PALETTE_STEPS_ID) return null
    return paletteStepsShape(PaletteSource(state.show.paletteRegistry).paletteStepsOf(spec.parameters["palettes"]))
        .exceptionOrNull()?.message ?: "its palettes drive no one attribute"
}

private fun describe(targets: FxTargetsRef): String =
    targets.items.joinToString(", ") { "${it.discriminator} '${it.key}'" }

/**
 * Each fixture the targets name (a group by its members) none of whose heads is in [painted], with
 * the reason. A head the target could take but the engine does not paint is one a mixed group leaves
 * out, since a group runs on its first member's kind.
 */
private fun skippedHeads(
    state: State,
    targets: FxTargetsRef,
    target: FxTarget,
    painted: Set<String>,
): List<FxSkip> {
    val fixtures = state.show.fixtures
    val units = LinkedHashSet<String>()
    val missing = ArrayList<FxSkip>()
    for (item in targets.items) {
        when (item) {
            is TargetRef.Fixture -> units += item.key
            is TargetRef.Group -> runCatching { fixtures.untypedGroup(item.key) }.getOrNull()
                ?.allMembers?.forEach { units += it.key }
                ?: missing.add(FxSkip(item.key, target.attribute, "no group '${item.key}' is patched"))
        }
    }
    return missing + units.mapNotNull { key ->
        val unit = runCatching { fixtures.untypedGroupableFixture(key) }.getOrNull()
            ?: return@mapNotNull FxSkip(key, target.attribute, "not in the patch")
        val heads = listOf(unit) + ((unit as? MultiElementFixture<*>)?.elements.orEmpty())
        if (heads.any { it.targetKey in painted }) return@mapNotNull null
        FxSkip(key, target.attribute, skipReason(target, heads))
    }
}

private fun skipReason(target: FxTarget, heads: List<GroupableFixture>): String = when {
    heads.any { target.fixtureHasAttribute(it) } ->
        "takes ${target.attribute}, but its group runs on its first member's kind"
    target is ColourTarget && !target.wheels && heads.any { FixtureAttributeCatalogue.of(it::class).colourWheels.isNotEmpty() } ->
        "its colour is a wheel, which only a colour FX that steps lands on"
    else -> "has no ${target.attribute}"
}
