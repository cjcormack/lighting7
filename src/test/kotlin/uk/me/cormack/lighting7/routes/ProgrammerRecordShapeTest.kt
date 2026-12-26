package uk.me.cormack.lighting7.routes

import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.CueAttributeAssignmentDto
import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.Fixture
import uk.me.cormack.lighting7.fixture.dmx.AdjFogFuryJettFixture
import uk.me.cormack.lighting7.fixture.dmx.HexFixture
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.AttributeFamily
import uk.me.cormack.lighting7.show.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [collapseRecordingToAssignments] — the programmer-driven twin of
 * [captureCueAssignmentsFromSnapshot], and the place the §7 "group entries" decision lives.
 *
 * The rule under test: a `sourceGroup` hint only *nominates* a group row. It is emitted iff
 * every member holds an entry for that property with the same value. That is what makes a
 * stale hint harmless — it degrades to fixture rows rather than asserting a value for members
 * the operator never set.
 */
class ProgrammerRecordShapeTest {

    private val universe = Universe(0, 0)

    private fun fixtures(): Fixtures {
        val fixtures = Fixtures()
        fixtures.register {
            val hex1 = addFixture(HexFixture(universe, "hex-1", "Hex 1", firstChannel = 1))
            val hex2 = addFixture(HexFixture(universe, "hex-2", "Hex 2", firstChannel = 13))
            val hex3 = addFixture(HexFixture(universe, "hex-3", "Hex 3", firstChannel = 25))
            createGroup<HexFixture>("front-wash") { addSpread(listOf(hex1, hex2)) }
            createGroup<HexFixture>("everything") { addSpread(listOf(hex1, hex2, hex3)) }
        }
        return fixtures
    }

    private fun entry(
        key: String,
        attribute: String = "dimmer",
        value: Int = 100,
        group: String? = null,
    ) = RecordEntry(
        fixtureKey = key,
        attribute = attribute,
        value = CueAssignmentResolver.AttributeValue.Slider(value.toUByte()),
        sourceGroup = group,
        family = AttributeFamily.INTENSITY,
    )

    @Test
    fun `no hints - every entry emits as a fixture row`() {
        val out = collapseRecordingToAssignments(
            listOf(entry("hex-1", value = 100), entry("hex-2", value = 200)),
            fixtures(),
        )
        assertEquals(0, out.groupRows)
        assertTrue(out.rows.all { it.targetType == "fixture" })
        assertEquals(
            setOf("hex-1" to "100", "hex-2" to "200"),
            out.rows.map { it.targetKey to it.value }.toSet(),
        )
    }

    @Test
    fun `uniform hinted group collapses to one row`() {
        val out = collapseRecordingToAssignments(
            listOf(
                entry("hex-1", value = 150, group = "front-wash"),
                entry("hex-2", value = 150, group = "front-wash"),
            ),
            fixtures(),
        )
        assertEquals(1, out.rows.size, "members must not be re-emitted alongside the group row")
        assertEquals(1, out.groupRows)
        val row = out.rows.single()
        assertEquals("group", row.targetType)
        assertEquals("front-wash", row.targetKey)
        assertEquals("150", row.value)
    }

    @Test
    fun `one member overridden - falls back to fixture rows`() {
        // This is the case a hint-trusting implementation would get wrong: emitting
        // front-wash@150 would silently change hex-2, which the operator set to 80.
        val out = collapseRecordingToAssignments(
            listOf(
                entry("hex-1", value = 150, group = "front-wash"),
                entry("hex-2", value = 80, group = "front-wash"),
            ),
            fixtures(),
        )
        assertEquals(0, out.groupRows)
        assertEquals(2, out.rows.size)
        assertTrue(out.rows.all { it.targetType == "fixture" })
    }

    @Test
    fun `member missing from the recording - falls back to fixture rows`() {
        // Half a group busked (or the other half masked out) is not a group decision.
        val out = collapseRecordingToAssignments(
            listOf(entry("hex-1", value = 150, group = "front-wash")),
            fixtures(),
        )
        assertEquals(0, out.groupRows)
        assertEquals(listOf("hex-1"), out.rows.map { it.targetKey })
    }

    @Test
    fun `stale hint naming an unknown group degrades to fixture rows`() {
        val out = collapseRecordingToAssignments(
            listOf(entry("hex-1", value = 150, group = "deleted-group")),
            fixtures(),
        )
        assertEquals(0, out.groupRows)
        assertEquals("fixture", out.rows.single().targetType)
    }

    @Test
    fun `overlapping groups emit the covered members only once`() {
        // hex-1/hex-2 are in both groups. Two group rows asserting the same values would
        // compose identically but read as two separate operator decisions on the cue card.
        val out = collapseRecordingToAssignments(
            listOf(
                entry("hex-1", value = 150, group = "front-wash"),
                entry("hex-2", value = 150, group = "everything"),
                entry("hex-3", value = 150, group = "everything"),
            ),
            fixtures(),
        )
        assertEquals(1, out.groupRows, "one group covers all three; the nested hint adds nothing")
        assertEquals(1, out.rows.size)
        assertEquals("everything", out.rows.single().targetKey)
    }

    @Test
    fun `output is deterministic regardless of entry order`() {
        // A store walk has no inherent order. Two identical Records producing differently
        // ordered rows would make cue diffs unreadable.
        val base = listOf(
            entry("hex-3", attribute = "dimmer", value = 10),
            entry("hex-1", attribute = "strobe", value = 20),
            entry("hex-1", attribute = "dimmer", value = 30),
        )
        val a = collapseRecordingToAssignments(base, fixtures()).rows
        val b = collapseRecordingToAssignments(base.reversed(), fixtures()).rows
        assertEquals(a.map { it.targetKey to it.attribute }, b.map { it.targetKey to it.attribute })
        assertEquals(listOf(0, 1, 2), a.map { it.sortOrder })
    }

    @Test
    fun `group rows sort before the fixture rows they do not cover`() {
        val out = collapseRecordingToAssignments(
            listOf(
                entry("hex-1", value = 150, group = "front-wash"),
                entry("hex-2", value = 150, group = "front-wash"),
                entry("hex-3", value = 42),
            ),
            fixtures(),
        )
        assertEquals(listOf("group", "fixture"), out.rows.map { it.targetType })
        assertEquals(listOf("front-wash", "hex-3"), out.rows.map { it.targetKey })
    }

    @Test
    fun `a recorded entry stores its literal`() {
        // What the five tests removed here used to surround. They covered `preserveRefs`: a recorded
        // row could store `ref:{uuid}` instead of a literal, and two members resolving to the same
        // colour from *different* palettes had to stay un-collapsed so a group row could not
        // silently rebind one of them. The `ref:` grammar retired in session 4, so a recorded row is
        // always a literal and value equality is the whole uniformity test.
        val out = collapseRecordingToAssignments(listOf(entry("hex-1", value = 100)), fixtures())
        assertEquals("100", out.rows.single().value)
    }

    /** A hex, then a fog machine: `fog` is on the second alone and `uv` on the first. */
    private fun mixedGroup(): Fixtures = Fixtures().apply {
        register {
            val hex = addFixture(HexFixture(universe, "hex-1", "Hex 1", firstChannel = 1))
            val jett = addFixture(AdjFogFuryJettFixture.Mode7Ch(universe, "jett-1", "Jett 1", firstChannel = 13))
            createGroup<Fixture>("haze") { addSpread(listOf(hex, jett)) }
        }
    }

    @Test
    fun `a member without the attribute has no say in the group row`() {
        val out = collapseRecordingToAssignments(listOf(entry("jett-1", attribute = "fog", group = "haze")), mixedGroup())
        assertEquals(1, out.groupRows)
        assertEquals("haze" to "fog", out.rows.single().let { it.targetKey to it.attribute })
        val half = collapseRecordingToAssignments(listOf(entry("jett-1", group = "haze")), mixedGroup())
        assertEquals(0, half.groupRows, "the hex has a dimmer and holds none")
    }

    @Test
    fun `a mixed group's row fits what the cue already holds`() {
        val fixtures = Fixtures().apply {
            register {
                val hex = addFixture(HexFixture(universe, "hex-1", "Hex 1", firstChannel = 1))
                val jetts = (1..2).map { addFixture(AdjFogFuryJettFixture.Mode7Ch(universe, "jett-$it", "Jett $it", firstChannel = 6 + 7 * it)) }
                createGroup<Fixture>("haze") { addSpread(listOf(hex) + jetts) }
                createGroup<Fixture>("jetts") { addSpread(jetts) }
            }
        }
        val pal = "pal:00000000-0000-0000-0000-000000000001"
        fun fit(group: String, vararg stored: Pair<TargetRef, String>) = fitMixedGroupRows(
            listOf(CueAttributeAssignmentDto("group", group, "fog", "90")),
            stored.associate { (target, value) -> (target to "fog") to value },
            fixtures,
        ).also { rows -> assertEquals(rows.indices.toList(), rows.map { it.sortOrder }) }.map { it.targetKey }

        val haze = TargetRef.Group("haze")
        val jett = TargetRef.Fixture("jett-1")
        assertEquals(listOf("haze"), fit("haze"))
        assertEquals(listOf("haze"), fit("haze", haze to "10"))
        assertEquals(listOf("jett-1", "jett-2"), fit("haze", jett to "10"))
        assertEquals(listOf("haze", "jett-1"), fit("haze", haze to "10", jett to "10"))
        assertEquals(listOf("jett-1", "jett-2"), fit("haze", haze to pal), "the reference may land on the hex")
        assertEquals(listOf("jetts"), fit("jetts", jett to "10"), "every member has it, so the row stands")
    }
}
