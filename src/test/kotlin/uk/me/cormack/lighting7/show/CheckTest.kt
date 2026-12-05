package uk.me.cormack.lighting7.show

import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.ProgrammerOwner
import uk.me.cormack.lighting7.fx.ProgrammerValue
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoRigging
import uk.me.cormack.lighting7.models.DaoUniverseConfig
import uk.me.cormack.lighting7.routes.RecordSource
import uk.me.cormack.lighting7.routes.buildUpdateChecklist
import uk.me.cormack.lighting7.routes.clearProgrammerCompletely
import uk.me.cormack.lighting7.routes.collectProgrammerEntries
import uk.me.cormack.lighting7.routes.collectProgrammerRecording
import uk.me.cormack.lighting7.routes.setProgrammerBlind
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Check's one light at a time on a live show (phone-views plan D10 to D19, P1). Two hex fixtures, A at
 * channel 1 and B at 20 (dimmer +0, red +1, strobe +7).
 */
class CheckTest : RouteIntegrationTest() {
    private val manager get() = state.show.checkManager
    private val rig get() = state.show.checkRig
    private val store get() = state.show.programmerStore
    private val controller get() = state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController

    private fun seed() {
        LocateTestSupport.seedHex(state, projectId, "hex-a", 1)
        LocateTestSupport.seedHex(state, projectId, "hex-b", 20)
    }

    private fun start() = manager.start(rig, "Chris", at = null) { _, _ -> CheckListing(listOf("hex-a", "hex-b")) }

    private fun out(channel: Int) = controller.getEffectiveValue(channel).toInt()

    private fun web(key: String, attribute: String, value: Int) {
        state.show.fxEngine.programmer.writeAttribute(
            ProgrammerOwner.WEB,
            state.show.fixtures.untypedGroupableFixture(key),
            attribute,
            CueAssignmentResolver.AttributeValue.Slider(value.toUByte()),
        )
    }

    private fun checkSlots(): Int = store.entries().sumOf { entry -> entry.slots.count { it.owner == ProgrammerOwner.CHECK } }

    @Test
    fun `up is Locate's values with the dimmer at the check's level`() {
        seed()
        start()
        assertEquals(0, checkSlots(), "a check not yet stepped holds nothing up")
        manager.step(rig, CheckDirection.NEXT)
        assertEquals("hex-a", manager.state.value.current)
        assertEquals(255, out(1), "dimmer full")
        assertEquals(255, out(2), "open white: red full")
        assertEquals(0, out(20), "Alone: B out")

        manager.setLevel(rig, 128)
        assertEquals(128, out(1))
        manager.step(rig, CheckDirection.NEXT)
        assertEquals(128, out(20), "the level is the check's, kept across a step")
        assertEquals(0, out(1))
    }

    @Test
    fun `a step leaves the fixture left as it was before the check, and stops at the ends`() {
        seed()
        web("hex-a", "dimmer", 40)
        start()
        manager.setAlone(rig, false)
        manager.step(rig, CheckDirection.NEXT)
        assertEquals(255, out(1))
        manager.step(rig, CheckDirection.NEXT)
        assertEquals(40, out(1), "A back to the operator's level")
        assertEquals(255, out(20))
        assertEquals("hex-b", manager.step(rig, CheckDirection.NEXT).current, "NEXT stops at the end")
        assertEquals("hex-a", manager.step(rig, CheckDirection.LAST).current)
        assertEquals("hex-a", manager.step(rig, CheckDirection.LAST).current, "LAST stops at the start")
    }

    @Test
    fun `Alone holds the rest out and lets it back`() {
        seed()
        web("hex-b", "dimmer", 100)
        start()
        manager.step(rig, CheckDirection.NEXT)
        assertEquals(0, out(20))
        manager.setAlone(rig, false)
        assertEquals(100, out(20), "B back to the operator's level")
        manager.setAlone(rig, true)
        assertEquals(0, out(20))
    }

    @Test
    fun `another owner's write over the check stays on top when the check moves`() {
        seed()
        start()
        manager.step(rig, CheckDirection.NEXT)
        web("hex-b", "dimmer", 90)
        manager.setLevel(rig, 200)
        assertEquals(90, out(20), "an unchanged check slot is not put back on top")
    }

    @Test
    fun `End releases every check slot and keeps the place for the next start`() {
        seed()
        web("hex-b", "dimmer", 100)
        start()
        manager.step(rig, CheckDirection.NEXT)
        manager.end(rig)
        assertEquals(0, checkSlots())
        assertEquals(0, out(1))
        assertEquals(100, out(20))
        assertFalse(manager.state.value.active)

        val resumed = manager.start(rig, "Sam", at = null) { _, _ -> error("a resumed check keeps its list") }
        assertEquals("hex-a", resumed.current)
        assertEquals("Sam", resumed.startedBy)
        assertEquals(255, out(1))
    }

    @Test
    fun `Clear ends the check and takes its slots with every other owner's`() {
        seed()
        start()
        manager.step(rig, CheckDirection.NEXT)
        clearProgrammerCompletely(state)
        assertEquals(0, checkSlots())
        assertFalse(manager.state.value.active)
        assertEquals(0, out(1))
    }

    @Test
    fun `a project switch ends the check and a same-project reload carries it`() {
        seed()
        start()
        manager.step(rig, CheckDirection.NEXT)
        val before = manager
        runBlocking { state.projectManager.switchProject(projectId, reload = true) }
        assertSame(before, manager, "a reload carries the manager")
        assertTrue(manager.state.value.active)
        assertTrue(checkSlots() > 0, "and the store's check slots with it")

        val other = transaction(state.database) {
            DaoProject.new { name = "Other" }.id.value
        }
        runBlocking { state.projectManager.switchProject(other) }
        assertFalse(manager.state.value.active, "another project's show has no check")
        assertEquals(0, checkSlots())
    }

    @Test
    fun `a same-project reload re-asserts the check on the new show's rig`() {
        seed()
        start()
        manager.step(rig, CheckDirection.NEXT)
        store.put(ProgrammerOwner.WEB, "hex-c", "dimmer", CueAssignmentResolver.AttributeValue.Slider(100u))
        transaction(state.database) {
            DaoFixturePatch.new {
                project = DaoProject[projectId]
                universeConfig = DaoUniverseConfig.all().first()
                fixtureTypeKey = "hex"
                key = "hex-c"
                displayName = "hex-c"
                startChannel = 40
                sortOrder = 40
            }
        }
        runBlocking { state.projectManager.switchProject(projectId, reload = true) }
        assertEquals(ProgrammerOwner.CHECK, store.get("hex-c", "dimmer")?.owner, "Alone holds the added fixture out")
        assertEquals(0, out(40))
    }

    @Test
    fun `an unpark during a check is held out by Alone`() {
        seed()
        runBlocking { state.show.parkManager.park(0, 20, 80u) }
        start()
        manager.step(rig, CheckDirection.NEXT)
        assertEquals(80, out(20))
        assertNull(store.valueFor(ProgrammerOwner.CHECK, "hex-b", "dimmer"), "a parked dimmer is not the check's to write")

        runBlocking { state.show.parkManager.unpark(0, 20) }
        assertNotNull(store.valueFor(ProgrammerOwner.CHECK, "hex-b", "dimmer"))
        assertEquals(0, out(20), "over the parked value handed down")

        manager.end(rig)
        assertEquals(80, out(20), "End shows the hand-down under the check")
    }

    @Test
    fun `a Release leaves the check's slots and takes the operator's under them`() {
        seed()
        web("hex-a", "dimmer", 40)
        start()
        manager.step(rig, CheckDirection.NEXT)
        val programmer = state.show.fxEngine.programmer
        programmer.clearEntries(listOf(state.show.fixtures.untypedGroupableFixture("hex-a") to "dimmer"))
        assertNull(store.valueFor(ProgrammerOwner.WEB, "hex-a", "dimmer"))
        assertEquals(255, out(1), "the fixture up stays up")

        val release = programmer.releaseFixtures(listOf(state.show.fixtures.untypedGroupableFixture("hex-b")))
        assertEquals(0, release.values, "the check's slots are no value of the operator's to release")
        assertEquals(0, out(20))
        assertTrue(manager.state.value.active)
    }

    @Test
    fun `palette Record references the operator's value under the check`() {
        seed()
        web("hex-a", "dimmer", 60)
        start()
        manager.step(rig, CheckDirection.NEXT)
        val palette = UUID.randomUUID()
        assertTrue(store.referenceInPlace("hex-a", "dimmer", palette))
        val slots = store.slotsFor("hex-a", "dimmer")
        assertEquals(listOf(ProgrammerOwner.CHECK, ProgrammerOwner.WEB), slots.map { it.owner }, "the check stays on top")
        assertEquals(palette, (slots[1].value as? ProgrammerValue.Reference)?.paletteUuid)
        assertEquals(CueAssignmentResolver.AttributeValue.Slider(60u), slots[1].value.resolved)
    }

    @Test
    fun `a dimmerless fixture's colour follows the level`() {
        LocateTestSupport.seedFixture(state, projectId, "lightstrip-rgb", "strip", 1)
        manager.start(rig, "Chris", at = null) { _, _ -> CheckListing(listOf("strip")) }
        manager.step(rig, CheckDirection.NEXT)
        assertEquals(255, out(1))
        manager.setLevel(rig, 128)
        assertEquals(128, out(1))
        assertEquals(128, out(3))
    }

    @Test
    fun `Record and Update keep an operator's raw channel under an Alone check`() {
        seed()
        state.show.fxEngine.programmer.writeChannel(
            ProgrammerOwner.WEB, 0, 20, 77u, CueAssignmentResolver.Key.fixture("hex-b", "dimmer"),
        )
        start()
        manager.step(rig, CheckDirection.NEXT)
        assertEquals(0, out(20), "Alone holds B out over the raw value")

        val touched = collectProgrammerEntries(state, RecordSource.TOUCHED, mask = null).first
        assertEquals(listOf("hex-b" to "dimmer"), touched.map { it.fixtureKey to it.attribute })
        assertEquals(CueAssignmentResolver.AttributeValue.Slider(77u), touched.single().value)

        val all = collectProgrammerRecording(state, RecordSource.ALL, mask = null, includeFx = false)
        assertEquals(listOf("hex-b" to "dimmer"), all.rows.map { it.targetKey to it.attribute })

        val checklist = buildUpdateChecklist(state, mask = null)
        assertEquals(listOf("hex-b" to "dimmer"), checklist.unattributed.map { it.targetKey to it.attribute })
    }

    @Test
    fun `nothing the check holds is recorded, offered to Update or a step for undo (P1)`() {
        seed()
        web("hex-a", "dimmer", 60)
        val steps = state.show.programmerHistory.frame().undo.size
        start()
        manager.step(rig, CheckDirection.NEXT)
        manager.setLevel(rig, 200)
        assertTrue(checkSlots() > 0)

        val touched = collectProgrammerEntries(state, RecordSource.TOUCHED, mask = null).first
        assertEquals(listOf("hex-a" to "dimmer"), touched.map { it.fixtureKey to it.attribute }, "TOUCHED: only the operator's value")
        assertEquals(CueAssignmentResolver.AttributeValue.Slider(60u), touched.single().value, "read under the check")

        val all = collectProgrammerRecording(state, RecordSource.ALL, mask = null, includeFx = false)
        assertEquals(listOf("hex-a" to "dimmer"), all.rows.map { it.targetKey to it.attribute }, "ALL: still only the operator's")

        val checklist = buildUpdateChecklist(state, mask = null)
        assertEquals(1, checklist.totalKeys, "Update offers only the operator's value")
        assertEquals(listOf("hex-a" to "dimmer"), checklist.unattributed.map { it.targetKey to it.attribute })

        assertEquals(steps, state.show.programmerHistory.frame().undo.size, "the check took no programmer step")
    }

    @Test
    fun `Blind refuses a check, and turned on during one is a reason`() {
        seed()
        setProgrammerBlind(state, true)
        val refused = assertFailsWith<CheckManager.Refused> { start() }
        assertEquals(CheckManager.CODE_BLIND, refused.code)
        setProgrammerBlind(state, false)

        start()
        manager.step(rig, CheckDirection.NEXT)
        setProgrammerBlind(state, true)
        assertEquals(listOf(CheckReason.BLIND), rig.reasons(manager.state.value))
        assertEquals(0, out(1), "Blind hides the check's light as it hides the programmer")
    }

    @Test
    fun `a parked fixture is still stepped to and reports PARKED`() {
        seed()
        runBlocking { state.show.parkManager.park(0, 1, 30u) }
        start()
        manager.step(rig, CheckDirection.NEXT)
        assertEquals("hex-a", manager.state.value.current)
        assertEquals(listOf(CheckReason.PARKED), rig.reasons(manager.state.value))
        assertEquals(30, out(1))
    }

    @Test
    fun `a key the patch has lost is skipped and pruned`() {
        seed()
        start()
        transaction(state.database) { DaoFixturePatch.find { DaoFixturePatches.key eq "hex-a" }.single().delete() }
        LocateTestSupport.reloadFixtures(state, projectId)
        val stepped = manager.step(rig, CheckDirection.NEXT)
        assertEquals("hex-b", stepped.current)
        assertEquals(listOf("hex-b"), stepped.list)
    }

    @Test
    fun `By bar lists riggings in order, each from stage left, then the patches on no bar`() {
        LocateTestSupport.seedHex(state, projectId, "loose", 100)
        LocateTestSupport.seedHex(state, projectId, "lx2-sr", 40)
        LocateTestSupport.seedHex(state, projectId, "lx2-sl", 60)
        LocateTestSupport.seedHex(state, projectId, "lx1-sr", 1)
        LocateTestSupport.seedHex(state, projectId, "lx1-sl", 20)
        LocateTestSupport.seedHex(state, projectId, "boom-up", 140)
        LocateTestSupport.seedHex(state, projectId, "boom-down", 160)
        transaction(state.database) {
            val project = DaoProject[projectId]
            fun bar(name: String, order: Int, yaw: Double?) = DaoRigging.new {
                this.project = project; this.name = name; kind = "BAR"; positionY = order.toDouble(); sortOrder = order; yawDeg = yaw
            }
            val lx1 = bar("LX1", 1, null)
            val lx2 = bar("LX2", 2, 180.0)
            val boom = bar("Boom", 3, 90.0)
            fun hang(key: String, on: DaoRigging, x: Double) {
                DaoFixturePatch.find { DaoFixturePatches.key eq key }.single().apply { rigging = on; stageX = x; stageY = 0.0 }
            }
            // +x is audience right — stage left — on an unturned bar, and audience left on LX2.
            hang("lx1-sr", lx1, -2.0)
            hang("lx1-sl", lx1, 2.0)
            hang("lx2-sr", lx2, 2.0)
            hang("lx2-sl", lx2, -2.0)
            // Turned to run up and down stage, its +x points upstage.
            hang("boom-down", boom, -1.0)
            hang("boom-up", boom, 1.0)
        }
        val list = checkListByBar(state.database, projectId) { CheckFit.STEP }.list
        assertEquals(listOf("lx1-sl", "lx1-sr", "lx2-sl", "lx2-sr", "boom-down", "boom-up", "loose"), list)
    }

    @Test
    fun `By bar reads a bar standing on end from the bottom, whatever its yaw`() {
        LocateTestSupport.seedHex(state, projectId, "a-top", 1)
        LocateTestSupport.seedHex(state, projectId, "a-bottom", 20)
        LocateTestSupport.seedHex(state, projectId, "b-top", 40)
        LocateTestSupport.seedHex(state, projectId, "b-bottom", 60)
        transaction(state.database) {
            val project = DaoProject[projectId]
            fun ladder(name: String, order: Int, yaw: Double) = DaoRigging.new {
                this.project = project; this.name = name; kind = "BAR"; sortOrder = order; yawDeg = yaw; rollDeg = 90.0
            }
            val a = ladder("A", 1, 0.0)
            val b = ladder("B", 2, -90.0)
            fun hang(key: String, on: DaoRigging, x: Double) {
                DaoFixturePatch.find { DaoFixturePatches.key eq key }.single().apply { rigging = on; stageX = x; stageY = 0.0 }
            }
            // Rolled 90 degrees, +x points up; its sideways components are float noise either side of 0.
            hang("a-top", a, 1.0)
            hang("a-bottom", a, -1.0)
            hang("b-top", b, 1.0)
            hang("b-bottom", b, -1.0)
        }
        val list = checkListByBar(state.database, projectId) { CheckFit.STEP }.list
        assertEquals(listOf("a-bottom", "a-top", "b-bottom", "b-top"), list)
    }
}
