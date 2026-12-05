package uk.me.cormack.lighting7.show

import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.ProgrammerWriter
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoFixtureGroup
import uk.me.cormack.lighting7.models.DaoFixtureGroups
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import uk.me.cormack.lighting7.testsupport.mountTestApp
import uk.me.cormack.lighting7.testsupport.seedRichProject
import uk.me.cormack.lighting7.testsupport.seedShowOnVenue
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Check's list and tally (phone-views plan D14, D15, D20): the four orders, a rebuilt list,
 * the marks, a jump, *New check*, and the reasons a light does not show. Three hex fixtures on the live
 * rig, A at channel 1, B at 20 and C at 40, and the rich project's rig for the orders read from the patch.
 */
class CheckOrdersTest : RouteIntegrationTest() {
    private val manager get() = state.show.checkManager
    private val rig get() = state.show.checkRig
    private val controller get() = state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController

    private fun seed() {
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-b", 20)
        LocateTestSupport.seedHex(state, projectId, "hex-c", 40)
    }

    private fun listing(order: CheckOrder, group: String?) = checkListing(state.show, order, group)

    private fun start(order: CheckOrder? = null, group: String? = null, at: String? = null) =
        manager.start(rig, "Chris", at, order, group, ::listing)

    private fun select(vararg targets: CueTargetDto) = state.deskSelection.set(targets.toList())

    private fun fixture(key: String) = CueTargetDto(TargetRef.Fixture.TYPE, key)

    private fun out(channel: Int) = controller.getEffectiveValue(channel).toInt()

    private fun checkSlots(): Int =
        state.show.programmerStore.entries().sumOf { entry -> entry.slots.count { it.owner == ProgrammerOwner.CHECK } }

    /** The rich project's infrastructure dimmer is never in a check, and its cannon is listed apart. */
    private val richFit: (String) -> CheckFit = { key ->
        when (key) {
            "hex-3" -> CheckFit.NEVER
            "cannon-1" -> CheckFit.APART
            else -> CheckFit.STEP
        }
    }

    @Test
    fun `By bar on the rich project's rig`() {
        val rich = seedRichProject(state)
        val listing = checkListByBar(state.database, rich, richFit)
        assertEquals(listOf("hex-2", "hex-1", "hex-4", "bar-1", "ring-1", "adv2-1", "rev-1"), listing.list)
        assertEquals(listOf("cannon-1"), listing.apart)
    }

    @Test
    fun `By address on the rich project's rig is universe, then first channel`() {
        val rich = seedRichProject(state)
        val listing = checkListByAddress(state.database, rich, richFit)
        assertEquals(listOf("hex-1", "hex-2", "bar-1", "ring-1", "adv2-1", "rev-1", "hex-4"), listing.list)
        assertEquals(listOf("cannon-1"), listing.apart)
    }

    @Test
    fun `A group is its member order, and a group the rig has not got is refused`() {
        seed()
        LocateTestSupport.seedGroup(state, projectId, "front", "hex-c", "hex-a")
        assertEquals(listOf("hex-c", "hex-a"), start(CheckOrder.GROUP, "front").list)
        assertEquals("front", manager.state.value.group)

        assertEquals(
            CheckManager.CODE_GROUP_UNKNOWN,
            assertFailsWith<CheckManager.Refused> { manager.reorder(rig, CheckOrder.GROUP, "nope", ::listing) }.code,
        )
        assertEquals(
            CheckManager.CODE_GROUP_REQUIRED,
            assertFailsWith<CheckManager.Refused> { manager.reorder(rig, CheckOrder.GROUP, null, ::listing) }.code,
        )
        assertEquals(listOf("hex-c", "hex-a"), manager.state.value.list, "a refused order changes nothing")
    }

    @Test
    fun `a group without the GROUP order is refused, on start and in the settings`() {
        seed()
        LocateTestSupport.seedGroup(state, projectId, "front", "hex-c", "hex-a")
        assertEquals(
            CheckManager.CODE_GROUP_WITHOUT_ORDER,
            assertFailsWith<CheckManager.Refused> { start(group = "front") }.code,
        )
        start()
        assertEquals(
            CheckManager.CODE_GROUP_WITHOUT_ORDER,
            assertFailsWith<CheckManager.Refused> { manager.settings(rig, CheckOrder.ADDRESS, "front", null, ::listing) }.code,
        )
        assertEquals(CheckOrder.BAR, manager.state.value.order)
    }

    @Test
    fun `New check in a group the rig has since renamed starts by bar`() {
        seed()
        LocateTestSupport.seedGroup(state, projectId, "front", "hex-c", "hex-a")
        start(CheckOrder.GROUP, "front")
        manager.reset(rig)
        transaction(state.database) { DaoFixtureGroup.find { DaoFixtureGroups.name eq "front" }.single().name = "back" }
        LocateTestSupport.reloadFixtures(state, projectId)

        val fresh = start()
        assertEquals(CheckOrder.BAR, fresh.order)
        assertNull(fresh.group)
        assertEquals(listOf("hex-a", "hex-b", "hex-c"), fresh.list)
    }

    @Test
    fun `an order and Alone together change in one publish`() {
        seed()
        start()
        manager.step(rig, CheckDirection.NEXT)
        val asserted = ArrayList<List<ProgrammerWriter.AttributeWrite>>()
        val live = rig
        val counting = object : CheckRig by live {
            override fun assert(writes: List<ProgrammerWriter.AttributeWrite>) {
                asserted += writes
                live.assert(writes)
            }
        }
        select(fixture("hex-a"), fixture("hex-b"))
        val next = manager.settings(counting, CheckOrder.SELECTION, null, alone = false, ::listing)
        assertEquals(1, asserted.size)
        assertEquals(listOf("hex-a", "hex-b"), next.list)
        assertFalse(next.alone)
        assertEquals("hex-a", next.current)
    }

    @Test
    fun `Selection is the desk's selection when the list is built, groups expanded`() {
        seed()
        LocateTestSupport.seedGroup(state, projectId, "front", "hex-c", "hex-a")
        select(fixture("hex-b"), CueTargetDto(TargetRef.Group.TYPE, "front"), fixture("hex-a"))
        assertEquals(listOf("hex-b", "hex-c", "hex-a"), start(CheckOrder.SELECTION).list)

        select(fixture("hex-a"))
        manager.end(rig)
        assertEquals(listOf("hex-b", "hex-c", "hex-a"), start().list, "a resumed check keeps the list it was built with")
    }

    @Test
    fun `a fixture Locate brings nothing up on is listed apart and never stepped to`() {
        seed()
        LocateTestSupport.seedFixture(state, projectId, "equinox-twin-shot-mkii", "cannon", 100)
        val started = start()
        assertEquals(listOf("hex-a", "hex-b", "hex-c"), started.list)
        assertEquals(listOf("cannon"), started.apart)
        assertEquals(
            CheckManager.CODE_NOT_IN_LIST,
            assertFailsWith<CheckManager.Refused> { manager.goTo(rig, "cannon") }.code,
        )

        transaction(state.database) {
            DaoFixturePatch.find { (DaoFixturePatches.project eq projectId) and (DaoFixturePatches.key eq "cannon") }.single().delete()
        }
        LocateTestSupport.reloadFixtures(state, projectId)
        assertTrue(manager.step(rig, CheckDirection.NEXT).apart.isEmpty(), "an unpatched fixture leaves the apart list")
    }

    @Test
    fun `a rebuilt list keeps the fixture up where the new list has it, and lets it go where not`() {
        seed()
        LocateTestSupport.seedGroup(state, projectId, "front", "hex-c", "hex-a")
        start()
        manager.step(rig, CheckDirection.NEXT)
        manager.step(rig, CheckDirection.NEXT, CheckMark.OK)
        assertEquals("hex-b", manager.state.value.current)

        select(fixture("hex-c"), fixture("hex-b"))
        val kept = manager.reorder(rig, CheckOrder.SELECTION, null, ::listing)
        assertEquals(listOf("hex-c", "hex-b"), kept.list)
        assertEquals("hex-b", kept.current)
        assertEquals(255, out(20), "still up")
        assertEquals(mapOf("hex-a" to CheckMark.OK), kept.marks, "a new order keeps the marks")

        val gone = manager.reorder(rig, CheckOrder.GROUP, "front", ::listing)
        assertNull(gone.current)
        assertEquals(0, checkSlots(), "the fixture up is let go")
        assertEquals(CheckOrder.GROUP, gone.order)
    }

    @Test
    fun `OK marks the fixture left, a mark is set and cleared without stepping, and a jump brings one up`() {
        seed()
        start()
        manager.step(rig, CheckDirection.NEXT, CheckMark.OK)
        assertTrue(manager.state.value.marks.isEmpty(), "nothing was up to mark")
        manager.step(rig, CheckDirection.NEXT, CheckMark.OK)
        assertEquals(mapOf("hex-a" to CheckMark.OK), manager.state.value.marks)
        manager.step(rig, CheckDirection.NEXT)
        assertEquals(mapOf("hex-a" to CheckMark.OK), manager.state.value.marks, "NEXT steps without marking")

        manager.step(rig, CheckDirection.NEXT, CheckMark.OK)
        assertEquals("hex-c", manager.state.value.current, "at the end OK marks and stays")
        assertEquals(setOf("hex-a", "hex-c"), manager.state.value.marks.keys)

        manager.mark("hex-a", null)
        manager.mark("hex-b", CheckMark.OK)
        assertEquals(setOf("hex-b", "hex-c"), manager.state.value.marks.keys)
        assertEquals(
            CheckManager.CODE_NOT_IN_LIST,
            assertFailsWith<CheckManager.Refused> { manager.mark("no-such", CheckMark.OK) }.code,
        )

        val jumped = manager.goTo(rig, "hex-a")
        assertEquals("hex-a", jumped.current)
        assertEquals(255, out(1))
        assertEquals(0, out(40))
    }

    @Test
    fun `a jump with no check running is refused`() {
        seed()
        assertEquals(
            CheckManager.CODE_NOT_STARTED,
            assertFailsWith<CheckManager.Refused> { manager.goTo(rig, "hex-a") }.code,
        )
    }

    @Test
    fun `marks survive End and a resume, and go on New check`() {
        seed()
        start(CheckOrder.ADDRESS)
        manager.step(rig, CheckDirection.NEXT)
        manager.step(rig, CheckDirection.NEXT, CheckMark.OK)
        manager.end(rig)
        assertEquals(mapOf("hex-a" to CheckMark.OK), manager.state.value.marks)

        val resumed = start()
        assertEquals(mapOf("hex-a" to CheckMark.OK), resumed.marks)
        assertEquals("hex-b", resumed.current)

        val reset = manager.reset(rig)
        assertEquals(false, reset.active)
        assertTrue(reset.marks.isEmpty() && reset.list.isEmpty())
        assertNull(reset.current)
        assertEquals(CheckOrder.ADDRESS, reset.order, "the next check keeps the order")
        assertEquals(0, checkSlots())

        val fresh = start()
        assertEquals(listOf("hex-a", "hex-b", "hex-c"), fresh.list)
        assertNull(fresh.current)
    }

    @Test
    fun `a patch removed mid-check is skipped and its mark pruned`() {
        seed()
        start()
        manager.step(rig, CheckDirection.NEXT)
        manager.step(rig, CheckDirection.NEXT, CheckMark.OK)
        transaction(state.database) {
            DaoFixturePatch.find { (DaoFixturePatches.project eq projectId) and (DaoFixturePatches.key eq "hex-a") }.single().delete()
        }
        LocateTestSupport.reloadFixtures(state, projectId)
        val stepped = manager.step(rig, CheckDirection.LAST)
        assertEquals("hex-b", stepped.current, "LAST has nothing left before B")
        assertEquals(listOf("hex-b", "hex-c"), stepped.list)
        assertTrue(stepped.marks.isEmpty())
    }

    @Test
    fun `the grand master at 0, the Blackout and Make rig safe's blackout are reasons, widest first`() {
        seed()
        start()
        manager.step(rig, CheckDirection.NEXT)
        assertTrue(rig.reasons(manager.state.value).isEmpty())

        state.show.globalScalerState.setGrandMasterLevel(0.0)
        assertEquals(listOf(CheckReason.GRAND_MASTER), rig.reasons(manager.state.value))

        state.scalerHolderFor(projectId).setSafeBlackout(true)
        assertEquals(listOf(CheckReason.RIG_SAFE, CheckReason.GRAND_MASTER), rig.reasons(manager.state.value))

        state.show.globalScalerState.setBlackout(true)
        assertEquals(
            listOf(CheckReason.RIG_SAFE, CheckReason.BLACKOUT, CheckReason.GRAND_MASTER),
            rig.reasons(manager.state.value),
        )

        state.show.globalScalerState.setBlackout(false)
        state.scalerHolderFor(projectId).setSafeBlackout(false)
        state.show.globalScalerState.setGrandMasterLevel(100.0)
        assertTrue(rig.reasons(manager.state.value).isEmpty())
    }

    @Test
    fun `the venue holding the show's output is a reason`() = testApplication {
        mountTestApp(state)
        val f = seedShowOnVenue(state)
        val free = transaction(state.database) {
            DaoFixturePatch.find { DaoFixturePatches.project eq f.venueId }
                .filter { it.fixtureTypeKey == "hex" && it.uuid != f.hiddenUuid && it.uuid != f.overriddenUuid }
                .minBy { it.key }
        }
        transaction(state.database) { DaoFixturePatch[free.id].startChannel = 260 }
        runBlocking { state.venueVersions.publish(f.venueId, "Re-address ${free.key}", "Test") }
        runBlocking { state.projectManager.switchProject(f.showId) }
        assertTrue(state.venueHold.status.value.held)

        assertEquals(listOf(CheckReason.VENUE_HOLD), state.show.checkRig.reasons(CheckState(active = true)))
    }
}
