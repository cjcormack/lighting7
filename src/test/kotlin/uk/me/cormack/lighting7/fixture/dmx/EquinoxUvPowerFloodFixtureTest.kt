package uk.me.cormack.lighting7.fixture.dmx

import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.FixtureTypeRegistry
import uk.me.cormack.lighting7.fixture.createTestTransaction
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.FxOutput
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.SliderTarget
import uk.me.cormack.lighting7.fx.FxTargetRef
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.show.DbFixtureLoader
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertEquals
import kotlin.test.assertSame

class EquinoxUvPowerFloodFixtureTest {

    private val universe = Universe(0, 0)

    private fun flood() = EquinoxUvPowerFloodFixture(universe, "uv-1", "UV 1", 1)

    @Test
    fun `writes master, strobe, program, speed and four rows to the right channels`() {
        val (controller, transaction) = createTestTransaction(universe)
        val fixture = flood().withTransaction(transaction)

        fixture.dimmer.value = 200u
        fixture.strobe.strobe(128u)
        fixture.program.setting = EquinoxUvPowerFloodFixture.Program.SOUND_ACTIVE
        fixture.speed.value = 77u
        for (i in 0 until 4) fixture.row(i).dimmer.value = (10 * (i + 1)).toUByte()
        transaction.apply()

        assertEquals(200u.toUByte(), controller.getValue(1))
        assertEquals(fixture.strobe.strobeLevel(128u), controller.getValue(2))
        assertEquals(126u.toUByte(), controller.getValue(3))
        assertEquals(77u.toUByte(), controller.getValue(4))
        for (i in 0 until 4) assertEquals((10 * (i + 1)).toUByte(), controller.getValue(5 + i), "row ${i + 1}")
    }

    @Test
    fun `uv is the master dimmer`() {
        val fixture = flood()
        assertSame(fixture.dimmer, fixture.uv)
    }

    @Test
    fun `the strobe band's ends - open at 0 to 9, strobing from 10 to 255`() {
        val (controller, transaction) = createTestTransaction(universe)
        val fixture = flood().withTransaction(transaction)

        fixture.strobe.fullOn()
        transaction.apply()
        assertEquals(0u.toUByte(), controller.getValue(2))

        fixture.strobe.strobe(0u)
        transaction.apply()
        assertEquals(EquinoxUvPowerFloodFixture.STROBE_MIN, controller.getValue(2))

        fixture.strobe.strobe(255u)
        transaction.apply()
        assertEquals(EquinoxUvPowerFloodFixture.STROBE_MAX, controller.getValue(2))
    }

    @Test
    fun `program options are the manual's band starts`() {
        assertEquals(0u.toUByte(), EquinoxUvPowerFloodFixture.Program.AUTO.level)
        assertEquals(126u.toUByte(), EquinoxUvPowerFloodFixture.Program.SOUND_ACTIVE.level)
    }

    @Test
    fun `four rows with stable element keys`() {
        val fixture = flood()
        assertEquals(4, fixture.elementCount)
        assertEquals(listOf("uv-1.row-1", "uv-1.row-2", "uv-1.row-3", "uv-1.row-4"), fixture.elements.map { it.elementKey })
    }

    @Test
    fun `the rows rest at full and the master at 0`() {
        val fixture = flood()
        val target = SliderTarget(FxTargetRef.fixture("uv-1.row-1"), "dimmer")
        for (row in fixture.elements) assertEquals(FxOutput.Slider(255u), target.baselineFallback(row), row.elementKey)
        assertEquals(FxOutput.Slider(0u), SliderTarget(FxTargetRef.fixture("uv-1"), "dimmer").baselineFallback(fixture))
        assertEquals(mapOf(5 to 255u.toUByte(), 6 to 255u.toUByte(), 7 to 255u.toUByte(), 8 to 255u.toUByte()), DbFixtureLoader.restLevelsOf(fixture))
    }

    @Test
    fun `the type is registered with the manual's body and field`() {
        val info = FixtureTypeRegistry.allTypes.single { it.typeKey == "equinox-uv-power-flood-8ch" }
        assertEquals("Equinox", info.manufacturer)
        assertEquals("UV Power Flood", info.model)
        assertEquals(8, info.channelCount)
        assertEquals(60.0, info.fieldDeg)
        assertEquals(0.353, info.lengthM)
        assertEquals(0.122, info.widthM)
        assertEquals(0.230, info.heightM)
    }
}

/** The rows' rest on a real show: a patched unit lights from its master alone, and a released row goes back to full. */
class EquinoxUvPowerFloodRestTest : RouteIntegrationTest() {

    private fun controller() = state.show.fixtures.controller(Universe(0, 0))

    private fun patch() = LocateTestSupport.seedFixture(state, projectId, "equinox-uv-power-flood-8ch", "uv-1", startChannel = 1)

    @Test
    fun `a newly patched unit's rows are at full, so the master alone lights it`() = runBlocking {
        patch()
        for (ch in 5..8) assertEquals(255u.toUByte(), controller().getValue(ch), "row on ch $ch")
        assertEquals(0u.toUByte(), controller().getValue(1), "the master rests at 0")

        state.show.fxEngine.programmer.writeAttribute(
            ProgrammerOwner.WEB,
            state.show.fixtures.untypedGroupableFixture("uv-1"),
            "dimmer",
            CueAssignmentResolver.AttributeValue.Slider(180u),
        )
        assertEquals(180u.toUByte(), controller().getValue(1))
        for (ch in 5..8) assertEquals(255u.toUByte(), controller().getValue(ch), "row on ch $ch with only the master set")
    }

    @Test
    fun `a row released by the programmer goes back to full, not to 0`() = runBlocking {
        patch()
        val row = state.show.fixtures.untypedGroupableFixture("uv-1.row-2")
        state.show.fxEngine.programmer.writeAttribute(ProgrammerOwner.WEB, row, "dimmer", CueAssignmentResolver.AttributeValue.Slider(40u))
        assertEquals(40u.toUByte(), controller().getValue(6))

        state.show.fxEngine.programmer.clearAttribute(ProgrammerOwner.WEB, row, "dimmer")
        assertEquals(255u.toUByte(), controller().getValue(6))
    }

    @Test
    fun `a reload of an unchanged patch leaves a held row where it is`() = runBlocking {
        patch()
        val row = state.show.fixtures.untypedGroupableFixture("uv-1.row-3")
        state.show.fxEngine.programmer.writeAttribute(ProgrammerOwner.WEB, row, "dimmer", CueAssignmentResolver.AttributeValue.Slider(90u))

        LocateTestSupport.reloadFixtures(state, projectId)
        assertEquals(90u.toUByte(), controller().getValue(7))
    }

    private fun movePatch(key: String, startChannel: Int) {
        transaction(state.database) {
            DaoFixturePatch.find { DaoFixturePatches.key eq key }.single().startChannel = startChannel
        }
        LocateTestSupport.reloadFixtures(state, projectId)
    }

    private fun unpatch(key: String) {
        transaction(state.database) { DaoFixturePatch.find { DaoFixturePatches.key eq key }.single().delete() }
        LocateTestSupport.reloadFixtures(state, projectId)
    }

    @Test
    fun `a moved unit keeps a held row, rests the others at full, and puts its old rows back to 0`() = runBlocking {
        patch()
        val row = state.show.fixtures.untypedGroupableFixture("uv-1.row-2")
        state.show.fxEngine.programmer.writeAttribute(ProgrammerOwner.WEB, row, "dimmer", CueAssignmentResolver.AttributeValue.Slider(40u))

        movePatch("uv-1", 21)

        assertEquals(40u.toUByte(), controller().getValue(26), "the held row at its new channel")
        for (ch in listOf(25, 27, 28)) assertEquals(255u.toUByte(), controller().getValue(ch), "row on ch $ch")
        for (ch in 5..8) assertEquals(0u.toUByte(), controller().getValue(ch), "old row on ch $ch")
    }

    @Test
    fun `an unpatched unit's rows go back to 0, but not where another unit rests`() = runBlocking {
        patch()
        LocateTestSupport.seedFixture(state, projectId, "equinox-uv-power-flood-8ch", "uv-2", startChannel = 4)
        unpatch("uv-1")
        for (ch in 5..7) assertEquals(0u.toUByte(), controller().getValue(ch), "old row on ch $ch")
        for (ch in 8..11) assertEquals(255u.toUByte(), controller().getValue(ch), "uv-2's row on ch $ch")
    }
}
