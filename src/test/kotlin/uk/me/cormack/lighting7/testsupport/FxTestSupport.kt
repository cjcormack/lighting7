package uk.me.cormack.lighting7.testsupport

import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fx.BlendMode
import uk.me.cormack.lighting7.fx.FxEngine
import uk.me.cormack.lighting7.fx.FxInstance
import uk.me.cormack.lighting7.fx.FxTargetFactory
import uk.me.cormack.lighting7.fx.FxTiming
import uk.me.cormack.lighting7.fx.createFxWithPalettes
import uk.me.cormack.lighting7.state.State

/**
 * Start an effect on the live engine the way the add routes build one — the registry's effect, the
 * target factory's target — with the provenance fields set directly, so a test can stand an
 * effect in any band (a cue's, a manual one, the programmer's own) without the route that would
 * normally own it. Group targets go through [FxTargetFactory.forGroup], as the group add route does.
 */
object FxTestSupport {
    fun start(
        state: State,
        fxType: String,
        targetKey: String,
        attribute: String,
        group: Boolean = false,
        programmerBand: Boolean = false,
        priority: Int = 0,
        cueId: Int? = null,
        blendMode: BlendMode = BlendMode.OVERRIDE,
        parameters: Map<String, String> = emptyMap(),
    ): FxInstance {
        val effect = state.show.fxRegistry.createFxWithPalettes(
            state.show.paletteRegistry, fxType, parameters, fixtures = state.show.fixtures,
        )
        val target = if (group) {
            val first = state.show.fixtures.untypedGroup(targetKey).fixtures.firstOrNull() as? Fixture
            FxTargetFactory.forGroup(targetKey, attribute, effect.outputType, first)
        } else {
            FxTargetFactory.forFixture(
                targetKey, attribute, effect.outputType,
                state.show.fixtures.untypedGroupableFixture(targetKey),
            )
        }
        val instance = FxInstance(effect, target, FxTiming(0.5), blendMode).apply {
            registrationId = state.show.fxRegistry.getRegistration(fxType)?.id
            this.priority = if (programmerBand) FxEngine.PROGRAMMER_FX_PRIORITY_BASE else priority
            this.cueId = cueId
        }
        state.show.fxEngine.addFx(instance)
        return instance
    }
}

/** Wave as the Pulse it replaced: Pulse's QUAD_OUT curve is not Wave's default. */
val PULSE_WAVE: Map<String, String> = mapOf("shape" to "PULSE", "curve" to "QUAD_OUT")
