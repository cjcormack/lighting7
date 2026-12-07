package uk.me.cormack.lighting7.fixture.dmx

import uk.me.cormack.lighting7.fixture.FixtureBody
import uk.me.cormack.lighting7.fixture.BodyArchetype
import uk.me.cormack.lighting7.dmx.ControllerTransaction
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.DmxFixture
import uk.me.cormack.lighting7.fixture.FixtureKind
import uk.me.cormack.lighting7.fixture.FixtureTrigger
import uk.me.cormack.lighting7.fixture.FixtureType

/**
 * Equinox Twin Shot MKII (EQLED406) — twin electric confetti / streamer launcher.
 *
 * Pyro-adjacent fire trigger. Three DMX channels:
 * - Ch 1: Output 1 (0–50 no function, 51–255 output 1).
 * - Ch 2: Output 2 (0–50 no function, 51–255 output 2).
 * - Ch 3: Master (0–50 no function, 51–255 master). An output fires only while the master is
 *   active; to fire both together the manual has channels 1 and 2 raised first, then the master.
 *
 * **Safety**: each fire spends a physical cartridge, so the two outputs are
 * [one-shot triggers][FixtureTrigger] and the master is what fires them (stage-view plan session 9,
 * D15) — none of the three is a `@FixtureAttribute`. No Look, template, cue row, effect,
 * programmer value or Record can hold one, nothing composes or crossfades them, and the desk owns
 * all three channels: every one sits idle outside a fire, which raises the tube's channel and then
 * the master (`state/EffectsService.kt`). A fire is a cue event, the cannon's hold-to-fire button or a MIDI
 * `FireTrigger`, and only while the desk is armed and the tube holds a cartridge, which the
 * operator switches on per tube (pyro plan D1) and a fire leaves in place. The class implements no
 * FX-targetable trait, so a tempo effect cannot reach it either.
 */
@FixtureType("equinox-twin-shot-mkii", manufacturer = "Equinox", model = "Twin Shot MKII", kind = FixtureKind.EFFECT, body = FixtureBody(BodyArchetype.CANNON))
class EquinoxTwinShotMkIIFixture(
    universe: Universe,
    key: String,
    fixtureName: String,
    firstChannel: Int,
    transaction: ControllerTransaction? = null,
) : DmxFixture(universe, firstChannel, 3, key, fixtureName) {

    private constructor(
        fixture: EquinoxTwinShotMkIIFixture,
        transaction: ControllerTransaction,
    ) : this(
        fixture.universe,
        fixture.key,
        fixture.fixtureName,
        fixture.firstChannel,
        transaction,
    )

    override fun withTransaction(transaction: ControllerTransaction): EquinoxTwinShotMkIIFixture =
        EquinoxTwinShotMkIIFixture(this, transaction)

    @FixtureTrigger("Tube A", label = "A", armName = ARM, armDescription = ARM_DESCRIPTION)
    val output1: DmxTrigger = DmxTrigger(universe, firstChannel, firstChannel + 2)

    @FixtureTrigger("Tube B", label = "B", armName = ARM, armDescription = ARM_DESCRIPTION)
    val output2: DmxTrigger = DmxTrigger(universe, firstChannel + 1, firstChannel + 2)

    private companion object {
        /** Channel 3: the master both tubes share, and the name a stored row once used for it. */
        const val ARM = "master"
        const val ARM_DESCRIPTION = "Master fire"
    }
}
