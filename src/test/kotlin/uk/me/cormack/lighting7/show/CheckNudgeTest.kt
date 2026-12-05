package uk.me.cormack.lighting7.show

import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.Test
import uk.me.cormack.lighting7.dmx.MockDmxController
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.locate.UnitLocate
import uk.me.cormack.lighting7.fixture.locate.storedLocate
import uk.me.cormack.lighting7.fx.LocateValueResolver
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.routes.reassertLocates
import uk.me.cormack.lighting7.routes.refreshStoredLocate
import uk.me.cormack.lighting7.routes.writeStoredLocate
import uk.me.cormack.lighting7.testsupport.LocateTestSupport
import uk.me.cormack.lighting7.testsupport.RouteIntegrationTest
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * Check's pad (phone-views plan D21): the nudge moves the fixture up off its locate, coarse and fine,
 * and goes on a step, a jump and *End*; *Set locate from here* stores where it stands and drops it, and
 * a frame drawn from the old locate lands nowhere.
 */
class CheckNudgeTest : RouteIntegrationTest() {
    private val manager get() = state.show.checkManager
    private val rig get() = state.show.checkRig
    private val controller get() = state.show.fixtures.controllerOrNull(Universe(0, 0)) as MockDmxController

    private fun seed() {
        LocateTestSupport.seedFixture(state, projectId, "martin-mac-250-mode-4", "mac-1", 1)
        LocateTestSupport.seedFixture(state, projectId, "martin-mac-250-mode-4", "mac-2", 40)
        LocateTestSupport.seedHex(state, projectId, "hex-a", 100)
    }

    private fun start(vararg keys: String) =
        manager.start(rig, "Chris", at = null) { _, _ -> CheckListing(keys.toList()) }

    private fun axesOf(key: String): LocateValueResolver.LocateAxes {
        val target: GroupableFixture = state.show.fixtures.untypedGroupableFixture(key)
        return LocateValueResolver.axesOf(target)!!
    }

    /** A frame from a phone that has seen the state as it is now. */
    private fun nudge(key: String, nudge: CheckNudge): CheckState {
        val pad = manager.state.value.pad
        return manager.nudge(rig, key, nudge, pad?.pan?.locate ?: 0.0, pad?.tilt?.locate ?: 0.0)
    }

    private fun out(slider: DmxSlider) = controller.getEffectiveValue(slider.channelNo).toInt()

    /** The exact coarse position the desk sends [slider] and its [fine] channel. */
    private fun exact(slider: DmxSlider, fine: DmxSlider) = out(slider) + out(fine) / 256.0

    @Test
    fun `a nudge moves the fixture up off its locate, fine included, and a step drops it`() {
        seed()
        start("mac-1", "mac-2")
        manager.step(rig, CheckDirection.NEXT)
        val pad = assertNotNull(rig.pad("mac-1"))
        val axes = axesOf("mac-1")
        assertEquals(pad.pan.locate, exact(axes.pan, axes.panFine!!.second), "up at its locate")

        nudge("mac-1", CheckNudge(pan = 10.5, tilt = -3.25))
        assertEquals(pad.pan.locate + 10.5, exact(axes.pan, axes.panFine.second))
        assertEquals(pad.tilt.locate - 3.25, exact(axes.tilt, axes.tiltFine!!.second))
        assertEquals(CheckNudge(10.5, -3.25), manager.state.value.nudge)

        manager.setLevel(rig, 100)
        assertEquals(pad.pan.locate + 10.5, exact(axes.pan, axes.panFine.second), "the level keeps the nudge")

        manager.step(rig, CheckDirection.NEXT)
        assertNull(manager.state.value.nudge, "a step drops it")
        manager.step(rig, CheckDirection.LAST)
        assertEquals(pad.pan.locate, exact(axes.pan, axes.panFine.second), "and the fixture comes back at its locate")
    }

    @Test
    fun `a nudge is kept inside the range, and goes on a jump and on End`() {
        seed()
        start("mac-1", "mac-2")
        manager.step(rig, CheckDirection.NEXT)
        val pad = assertNotNull(rig.pad("mac-1"))
        val axes = axesOf("mac-1")

        nudge("mac-1", CheckNudge(pan = 10_000.0, tilt = -10_000.0))
        assertEquals(CheckNudge(pad.pan.max - pad.pan.locate, pad.tilt.min - pad.tilt.locate), manager.state.value.nudge)
        assertEquals(axes.pan.max.toInt(), out(axes.pan))
        assertEquals(axes.tilt.min.toInt(), out(axes.tilt))

        manager.goTo(rig, "mac-2")
        assertNull(manager.state.value.nudge, "a jump drops it")
        manager.goTo(rig, "mac-1")
        nudge("mac-1", CheckNudge(5.0, 5.0))
        manager.end(rig)
        assertNull(manager.state.value.nudge, "End drops it")
    }

    @Test
    fun `a nudge for a fixture that is not up, or one that does not pan and tilt, moves nothing`() {
        seed()
        start("mac-1", "hex-a")
        manager.step(rig, CheckDirection.NEXT)
        val before = manager.state.value
        assertSame(before, nudge("mac-2", CheckNudge(5.0, 5.0)), "not the fixture up")
        assertSame(before, nudge("mac-1", CheckNudge(Double.NaN, 0.0)), "not a number")

        manager.step(rig, CheckDirection.NEXT)
        assertNull(rig.pad("hex-a"), "a fixture with no pan and tilt has no pad")
        val hex = manager.state.value
        assertSame(hex, nudge("hex-a", CheckNudge(5.0, 5.0)))
    }

    @Test
    fun `a multi-head fixture moves every head by the nudge`() {
        LocateTestSupport.seedFixture(state, projectId, "slender-beam-bar-quad-27ch", "bar-1", 1)
        start("bar-1")
        manager.step(rig, CheckDirection.NEXT)
        val heads = (0..3).map { axesOf("bar-1.head-$it") }
        val before = heads.map { out(it.pan) }
        nudge("bar-1", CheckNudge(pan = -20.0, tilt = 0.0))
        assertEquals(before.map { it - 20 }, heads.map { out(it.pan) })
    }

    @Test
    fun `Set locate from here stores where the nudge stands, drops it, and a later check comes up there`() {
        seed()
        start("mac-1", "mac-2")
        manager.step(rig, CheckDirection.NEXT)
        val pad = assertNotNull(rig.pad("mac-1"))
        val axes = axesOf("mac-1")
        nudge("mac-1", CheckNudge(pan = 12.0, tilt = 7.5))
        val aimed = exact(axes.pan, axes.panFine!!.second) to exact(axes.tilt, axes.tiltFine!!.second)

        val project = transaction(state.database) { DaoProject[projectId] }
        writeStoredLocate(state, project, listOf(CueTargetDto(TargetRef.Fixture.TYPE, "mac-1")), store = true)

        val stored = transaction(state.database) {
            DaoFixturePatch.find { (DaoFixturePatches.project eq projectId) and (DaoFixturePatches.key eq "mac-1") }.single().storedLocate
        }.single()
        assertEquals(aimed.first, stored.pan + (stored.panFine ?: 0) / 256.0, "the patch's locate is where the nudge stood")
        assertNull(manager.state.value.nudge, "the nudge goes")
        assertEquals(pad.pan.locate + 12.0, assertNotNull(rig.pad("mac-1")).pan.locate, "Locate's value is that point")
        assertEquals(aimed, exact(axes.pan, axes.panFine.second) to exact(axes.tilt, axes.tiltFine.second), "and the fixture stays there")

        manager.reset(rig)
        start("mac-1", "mac-2")
        manager.step(rig, CheckDirection.NEXT)
        assertEquals(aimed, exact(axes.pan, axes.panFine.second) to exact(axes.tilt, axes.tiltFine.second), "a later check comes up there")
    }

    @Test
    fun `a reload carries the nudge`() {
        seed()
        start("mac-1", "mac-2")
        manager.step(rig, CheckDirection.NEXT)
        nudge("mac-1", CheckNudge(4.0, 4.0))
        val axes = axesOf("mac-1")
        val aimed = exact(axes.pan, axes.panFine!!.second)
        runBlocking { state.projectManager.switchProject(projectId, reload = true) }
        assertEquals(CheckNudge(4.0, 4.0), manager.state.value.nudge)
        assertEquals(aimed, exact(axes.pan, axes.panFine.second))
    }

    @Test
    fun `a locate moved with no nudge re-reads the pad and brings the fixture up there`() {
        seed()
        start("mac-1", "mac-2")
        manager.step(rig, CheckDirection.NEXT)
        val before = manager.state.value
        val axes = axesOf("mac-1")

        refreshStoredLocate(state, "mac-1", listOf(UnitLocate(pan = 40, tilt = 200)))

        val after = manager.state.value
        assertNotEquals(before, after, "the state changes, so every phone is sent it")
        assertEquals(40.0, assertNotNull(after.pad).pan.locate)
        assertEquals(200.0, after.pad.tilt.locate)
        assertEquals(40.0, exact(axes.pan, axes.panFine!!.second), "and the fixture comes up at the new locate")
    }

    @Test
    fun `a patch change that leaves the stored locate where it was keeps the nudge`() {
        seed()
        start("mac-1", "mac-2")
        manager.step(rig, CheckDirection.NEXT)
        val pad = assertNotNull(manager.state.value.pad)
        val axes = axesOf("mac-1")
        nudge("mac-1", CheckNudge(pan = 12.0, tilt = -4.0))

        reassertLocates(state, setOf("mac-1"))

        assertEquals(CheckNudge(12.0, -4.0), manager.state.value.nudge)
        assertEquals(pad, manager.state.value.pad)
        assertEquals(pad.pan.locate + 12.0, exact(axes.pan, axes.panFine!!.second), "the fixture stays nudged")
        assertEquals(pad.tilt.locate - 4.0, exact(axes.tilt, axes.tiltFine!!.second))
    }

    @Test
    fun `a frame drawn from the locate before a store moves nothing`() {
        seed()
        start("mac-1", "mac-2")
        manager.step(rig, CheckDirection.NEXT)
        val old = assertNotNull(manager.state.value.pad)
        val axes = axesOf("mac-1")
        nudge("mac-1", CheckNudge(pan = 12.0, tilt = 0.0))
        val project = transaction(state.database) { DaoProject[projectId] }
        writeStoredLocate(state, project, listOf(CueTargetDto(TargetRef.Fixture.TYPE, "mac-1")), store = true)
        val stored = manager.state.value

        assertSame(stored, manager.nudge(rig, "mac-1", CheckNudge(12.0, 0.0), old.pan.locate, old.tilt.locate), "a stale frame")
        assertEquals(old.pan.locate + 12.0, exact(axes.pan, axes.panFine!!.second), "the fixture stays where it was stored")

        nudge("mac-1", CheckNudge(pan = 1.0, tilt = 0.0))
        assertEquals(old.pan.locate + 13.0, exact(axes.pan, axes.panFine.second), "a frame from the new locate lands")
    }

    @Test
    fun `a fixture whose position is parked has no pad and a nudge moves nothing`() {
        seed()
        val axes = axesOf("mac-1")
        runBlocking {
            state.show.parkManager.park(0, axes.pan.channelNo, 10u)
            state.show.parkManager.park(0, axes.tilt.channelNo, 10u)
        }
        start("mac-1", "mac-2")
        manager.step(rig, CheckDirection.NEXT)
        assertNull(manager.state.value.pad, "no pad to drag")
        val before = manager.state.value
        assertSame(before, manager.nudge(rig, "mac-1", CheckNudge(5.0, 5.0), 0.0, 0.0))

        runBlocking {
            state.show.parkManager.unpark(0, axes.pan.channelNo)
            state.show.parkManager.unpark(0, axes.tilt.channelNo)
        }
        assertNotNull(manager.state.value.pad, "an unpark brings the pad back")
    }
}
