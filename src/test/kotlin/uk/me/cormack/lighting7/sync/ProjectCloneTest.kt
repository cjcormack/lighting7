package uk.me.cormack.lighting7.sync

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import org.junit.After
import org.junit.Before
import org.junit.Test
import uk.me.cormack.lighting7.routes.fxInOrder
import uk.me.cormack.lighting7.midi.Does
import uk.me.cormack.lighting7.midi.RecordKind
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.models.BuskDeskFunction
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.DaoBuskPage
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.AssignmentHealth
import uk.me.cormack.lighting7.models.DaoControlSurfaceBinding
import uk.me.cormack.lighting7.models.DaoControlSurfaceBindings
import uk.me.cormack.lighting7.fixture.media.FittedSlot
import uk.me.cormack.lighting7.fixture.media.fittedMedia
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatches
import uk.me.cormack.lighting7.models.cueEventsOf
import uk.me.cormack.lighting7.models.extraPlacementsOf
import org.jetbrains.exposed.v1.core.and
import uk.me.cormack.lighting7.models.DaoCues
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRuns
import uk.me.cormack.lighting7.models.DaoUniverseConfig
import uk.me.cormack.lighting7.models.DaoUniverseConfigs
import uk.me.cormack.lighting7.models.DaoShowOverride
import uk.me.cormack.lighting7.models.DaoShowOverrides
import uk.me.cormack.lighting7.models.PatchFacet
import uk.me.cormack.lighting7.models.PositionFacet
import uk.me.cormack.lighting7.models.RigScope
import uk.me.cormack.lighting7.models.decodeFacet
import uk.me.cormack.lighting7.testsupport.seedShowOnVenue
import uk.me.cormack.lighting7.models.PlatformParams
import uk.me.cormack.lighting7.models.StageElementKind
import uk.me.cormack.lighting7.models.readElementParams
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.testsupport.IntegrationTestDb
import uk.me.cormack.lighting7.testsupport.RICH_PROJECT_NAME
import uk.me.cormack.lighting7.testsupport.RICH_PROJECT_SCRIPT_HASH
import uk.me.cormack.lighting7.testsupport.RICH_PROJECT_SCENE_IMAGES
import uk.me.cormack.lighting7.testsupport.RICH_PROJECT_DETACHED_FROM
import uk.me.cormack.lighting7.testsupport.RICH_PROJECT_PULSE_RUN
import uk.me.cormack.lighting7.testsupport.allUuidsIn
import uk.me.cormack.lighting7.testsupport.assertExportsEqual
import uk.me.cormack.lighting7.testsupport.seedRichProject
import uk.me.cormack.lighting7.testsupport.testAppConfig
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Holds [ProjectCloner] to its promise: a clone reproduces the *entire* project graph.
 *
 * The mechanism is deliberately not a hand-written list of things to check — that's exactly
 * what rotted in the old bespoke clone walker, which quietly copied 5 of 21 tables. Instead
 * the test exports the source and the clone, inverts the clone's UUID mapping, and demands
 * the two exports be byte-identical. Anything the exporter knows how to write is therefore
 * covered automatically, including tables added long after this test.
 */
class ProjectCloneTest {

    private lateinit var state: State
    private lateinit var exportDirA: Path
    private lateinit var exportDirB: Path

    @Before
    fun setUp() {
        IntegrationTestDb.reset()
        state = State(testAppConfig())
        exportDirA = Files.createTempDirectory("clone-export-a-")
        exportDirB = Files.createTempDirectory("clone-export-b-")
    }

    @After
    fun tearDown() {
        runCatching { state.shutdown() }
        runCatching { exportDirA.toFile().deleteRecursively() }
        runCatching { exportDirB.toFile().deleteRecursively() }
    }

    @Test
    fun `clone reproduces the whole project graph`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-rich", description = null)

        ProjectExporter(state).export(sourceId, exportDirA)
        ProjectExporter(state).export(result.projectId, exportDirB)

        // Undo the clone's freshly-minted UUIDs so the two graphs are directly comparable.
        // This is stronger than normalising UUIDs away: it pins every FK to the *corresponding*
        // record, so a clone that wired two group members to the same patch would still fail.
        val inverse = result.uuidMapping.entries.associate { (old, new) -> new to old }
        ExportUuidRemapper.applyMapping(exportDirB, inverse)

        // Runs are a log of the source's evenings, which the clone does not carry (show-time plan D13).
        assertTrue(Files.isDirectory(exportDirA.resolve("showRuns")))
        assertTrue(!Files.exists(exportDirB.resolve("showRuns")), "the clone has no runs")
        exportDirA.resolve("showRuns").toFile().deleteRecursively()
        assertExportsEqual(exportDirA, exportDirB, ignoreProjectIdentity = true)
    }

    @Test
    fun `clone carries the show settings and none of the runs`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-runs", description = null)
        transaction(state.database) {
            assertEquals(2, DaoShowRun.find { DaoShowRuns.project eq sourceId }.count(), "the source keeps its runs")
            assertTrue(DaoShowRun.find { DaoShowRuns.project eq result.projectId }.empty(), "a clone is a new show, with no runs")
            val clone = DaoProject[result.projectId]
            assertEquals("19:30", clone.curtainTime)
            assertEquals(java.time.Duration.ofMinutes(20), clone.intervalLength)
        }
    }

    @Test
    fun `clone mints fresh identities for the project and every record`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-ids", description = null)

        val sourceUuid = transaction(state.database) {
            DaoProject.findById(sourceId)!!.uuid.toString()
        }
        assertNotEquals(sourceUuid, result.projectUuid, "clone must not reuse the project UUID")

        // Compare what actually landed on disk, not `result.uuidMapping` — every value in that
        // map came from UUID.randomUUID(), so asserting its keys and values are disjoint is a
        // tautology that holds even if the remapper skipped every record. Scanning both exports
        // for UUIDs is independent of the remapper's idea of what an identity is, which is the
        // only way this catches an identity it failed to mint (as it once did for the UUIDs of
        // records embedded in a parent document).
        ProjectExporter(state).export(sourceId, exportDirA)
        ProjectExporter(state).export(result.projectId, exportDirB)
        // The clone carries no runs (show-time plan D13), so theirs are no identity it should have minted.
        exportDirA.resolve("showRuns").toFile().deleteRecursively()
        // The origin's venue uuid (venue-attach plan D1) names a project outside the archive, so a clone
        // keeps it: a reference to nothing the archive holds. A run key (stack-timeline plan D7) is no
        // identity, so a clone keeps that too.
        val external = setOf(RICH_PROJECT_DETACHED_FROM.first.toString(), RICH_PROJECT_PULSE_RUN.toString())
        val sourceUuids = allUuidsIn(exportDirA) - external
        val cloneUuids = allUuidsIn(exportDirB)
        assertTrue(cloneUuids.containsAll(external), "the clone keeps the origin")

        assertTrue(sourceUuids.size > 20, "expected the rich fixture to hold identities, got ${sourceUuids.size}")
        assertEquals(
            emptySet(), sourceUuids intersect cloneUuids,
            "clone shares identities with its source",
        )
        assertEquals(
            sourceUuids.size, (cloneUuids - external).size,
            "clone holds a different number of identities than its source",
        )
        // Every identity in the export is a row the clone copied, plus the project row itself.
        assertEquals((cloneUuids - external).size - 1, result.recordsCloned, "recordsCloned does not match the graph")
    }

    /**
     * A clone copies the whole project, its runs with it (stack-timeline plan §3.4), so every run key
     * comes across as it is — unlike a copy of cues, which gets fresh ones.
     */
    @Test
    fun `clone keeps every effect run key as it is`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-runs", description = null)

        transaction(state.database) {
            fun runs(projectId: Int) = DaoCue.find { DaoCues.project eq projectId }
                .flatMap { cue -> cue.adHocFx.map { cue.name to it.runUuid } }
                .filter { it.second != null }.sortedBy { it.first }
            val expected = listOf("build" to RICH_PROJECT_PULSE_RUN, "open" to RICH_PROJECT_PULSE_RUN)
            assertEquals(expected, runs(sourceId))
            assertEquals(expected, runs(result.projectId), "the clone's Pulse is one run under the source's key")
        }
    }

    @Test
    fun `clone keeps a show not in production`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-production", description = null)
        transaction(state.database) { assertFalse(DaoProject[result.projectId].inProduction) }
    }

    /**
     * Fitted media (v22) is cloned because it is exported — cloning is derived, never a path of its
     * own. The byte comparison above already covers it; this names the failure if it ever goes.
     */
    @Test
    fun `clone carries fitted media on the patch and its placement`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-media", description = null)

        transaction(state.database) {
            val rev = DaoFixturePatch.find {
                (DaoFixturePatches.project eq result.projectId) and (DaoFixturePatches.key eq "rev-1")
            }.single()
            assertEquals(FittedSlot(gel = "R26"), rev.fittedMedia?.slot("gelScroller", "L201_FULL_CT_BLUE"))
            assertEquals(FittedSlot(gobo = "breakup"), rev.fittedMedia?.slot("fbWheelPos", "SLOT_1"))
            val sl = extraPlacementsOf(rev).single()
            assertEquals(FittedSlot(gel = "R80"), sl.fittedMedia?.slot("gelScroller", "L201_FULL_CT_BLUE"))
            assertEquals(FittedSlot(gel = "L202"), sl.fittedMedia?.slot("mediaFrame", "IN"))
        }
    }

    /** The arm pad names no record, so a clone's page carries it as it is. */
    @Test
    fun `clone carries the arm pad`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-arm", description = null)

        transaction(state.database) {
            val pads = DaoBuskPad.all().filter { it.bank.column.page.project.id.value == result.projectId }
            assertEquals(listOf(BuskDeskFunction.EFFECTS_ARM), pads.mapNotNull { it.function })
        }
    }

    /** All loaded tubes names no patch, so a clone's cue carries it as it is. */
    @Test
    fun `clone carries a cue's all loaded tubes event`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-pyro", description = null)

        transaction(state.database) {
            val build = DaoCue.find { (DaoCues.project eq result.projectId) and (DaoCues.name eq "build") }.single()
            val event = cueEventsOf(build.id).single()
            assertTrue(event.allLoaded)
            assertEquals(2000L, event.offset.toMillis())
        }
    }

    /** A clone's Look keeps its FX in their stored order, which is not the order they were made in. */
    @Test
    fun `clone keeps a Look's FX order`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-order", description = null)

        fun stacked(projectId: Int) = transaction(state.database) {
            DaoProject.findById(projectId)!!.looks.single { it.name == "stacked" }.fxInOrder().map { it.fxType to it.sortOrder }
        }
        assertEquals(listOf("Flicker" to 0, "Wave" to 1), stacked(sourceId))
        assertEquals(stacked(sourceId), stacked(result.projectId))
    }

    /**
     * A named-palette reference lives inside an opaque `value` string, not in a `{table}Uuid`
     * field, so it is remapped only because [ExportUuidRemapper] substitutes uuids across the
     * whole JSON text. That is the property the `ref:{uuid}` form (rather than `ref:{intId}`)
     * depends on, and it is worth asserting head-on: the byte-comparison test above passes
     * whether or not the ref was rewritten (an un-rewritten ref inverts back to the source's
     * own value), and `clone mints fresh identities` catches it only as an opaque set
     * intersection. Neither names the failure.
     */
    @Test
    fun `clone rewires a palette reference to the clone's own palette`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-refs", description = null)

        transaction(state.database) {
            val clone = DaoProject.findById(result.projectId)!!
            val source = DaoProject.findById(sourceId)!!

            val cloneLook = clone.looks.single { it.name == "Warm Amber" }
            val sourceLook = source.looks.single { it.name == "Warm Amber" }
            assertNotEquals(
                sourceLook.uuid, cloneLook.uuid,
                "clone must mint a fresh look identity",
            )

            // A cue's dependency on a Look is a `DaoCueLayer` FK, so the clone's layers must name
            // the clone's Look. Until session 4 this also checked a cue *row* whose opaque value
            // string held `ref:{uuid}`, rewired by ExportUuidRemapper's text substitution; the
            // `ref:` grammar retired and the FK is the only path left — which is the structural win
            // of the merge, since an FK cannot be half-rewritten.
            val clonedLayerLookIds = clone.cues.flatMap { it.layers }.mapNotNull { it.look?.id?.value }.toSet()
            assertTrue(
                clonedLayerLookIds.isNotEmpty(),
                "expected the fixture's cue layers in the clone",
            )
            assertTrue(
                clone.looks.map { it.id.value }.containsAll(clonedLayerLookIds),
                "every cloned layer must name a look in the clone, not in the source",
            )

            // Look rows hold literals only — `validateLookRows` rejects a `ref:`-shaped value at the
            // write boundary, and that rejection is what keeps looks from nesting.
            assertTrue(
                clone.looks.flatMap { it.rows.toList() }.none { it.value.startsWith("ref:") },
                "looks hold literals only",
            )
        }
    }

    /**
     * The speed-master analogue of the palette-ref test above. The preset-effect reference
     * lives inside the `fx_presets.effects` JSON blob (remapped only because
     * [ExportUuidRemapper] substitutes uuids across the whole export text); the ad-hoc and
     * preset-application references are real columns. All three must point at the *clone's*
     * master — an un-rewritten reference would silently run the clone's effects at the
     * original project's tempo, or (after the original is deleted) fall back to master 1.
     */
    @Test
    fun `clone rewires speed-master references to the clone's own master`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-masters", description = null)

        transaction(state.database) {
            val clone = DaoProject.findById(result.projectId)!!
            val source = DaoProject.findById(sourceId)!!

            val cloneMaster = clone.speedMasters.single { it.name == "Slow Wash" }
            val sourceMaster = source.speedMasters.single { it.name == "Slow Wash" }
            assertNotEquals(
                sourceMaster.uuid, cloneMaster.uuid,
                "clone must mint a fresh master identity",
            )

            // The routing/follow columns (busking-view session 1) travel with the master —
            // "export/import carries the three columns" is exactly this assertion.
            assertEquals("position", cloneMaster.family)
            assertEquals(1, cloneMaster.followNum)
            assertEquals(2, cloneMaster.followDen)
            assertEquals(
                "intensity",
                clone.speedMasters.single { it.masterIndex == 1 }.family,
            )
            assertNull(
                cloneMaster.followTargetUuid,
                "a follower of master 1 stores no target, and must not acquire one in the clone",
            )

            // A follow target is a uuid reference like any other: the cloned chain must point
            // at the clone's own leader, not at the source project's master.
            val cloneChained = clone.speedMasters.single { it.name == "Crawl" }
            assertEquals(
                cloneMaster.uuid, cloneChained.followTargetUuid,
                "the follow target must be re-pointed at the clone's own leader",
            )
            assertNotEquals(
                source.speedMasters.single { it.name == "Crawl" }.followTargetUuid,
                cloneChained.followTargetUuid,
                "…and must not still name the source project's master",
            )

            val lookFx = clone.looks.flatMap { it.effects.toList() }.single { it.speedMasterUuid != null }
            assertEquals(
                cloneMaster.uuid, lookFx.speedMasterUuid,
                "the look effect's reference must point at the clone's master",
            )
            assertEquals(
                cloneMaster.uuid, lookFx.rateSpeedMasterUuid,
                "and so must the rate role — parity matters, they are set independently",
            )

            val adHoc = clone.cues.flatMap { it.adHocFx }.single { it.speedMasterUuid != null }
            assertEquals(
                cloneMaster.uuid, adHoc.speedMasterUuid,
                "the ad-hoc effect's column must point at the clone's master",
            )

            val layer = clone.cues.flatMap { it.layers }.single { it.speedMasterUuid != null }
            assertEquals(
                cloneMaster.uuid, layer.speedMasterUuid,
                "the cue layer's override must point at the clone's master",
            )

            // The rate role is a second, independent reference to the same master — it has to be
            // rewritten everywhere too, or a cloned wall-clock effect would scale against the
            // source project's tempo.
            assertEquals(
                cloneMaster.uuid, adHoc.rateSpeedMasterUuid,
                "the ad-hoc effect's rate column must point at the clone's master",
            )
            assertEquals(
                cloneMaster.uuid, layer.rateSpeedMasterUuid,
                "the preset application's rate override must point at the clone's master",
            )

            // The effect template's two master columns are the same kind of reference, in a table
            // `ExportUuidRemapper` knows nothing about — which is the point: the remap is a blind
            // uuid substitution across the export text, so a new inline child is covered with no
            // code of its own.
            val paletteFx = clone.palettes.single { it.name == "amber-breathe" }.effect!!
            assertEquals(
                cloneMaster.uuid, paletteFx.speedMasterUuid,
                "the template effect's reference must point at the clone's master",
            )
            assertEquals(cloneMaster.uuid, paletteFx.rateSpeedMasterUuid)
        }
    }

    /**
     * The reference *inside a parameters map* — D12's allowed direction, an effect template's
     * colour parameter naming a value colour template.
     *
     * Worth its own test rather than folding into the master one above: the master columns are
     * real uuid columns, whereas this is a uuid embedded in a `pal:` string inside a JSON value,
     * and only the remapper being deliberately *not* field-aware makes it work. A cloned effect
     * still naming the source project's template would resolve to nothing and silently run white.
     */
    @Test
    fun `clone rewires a template reference inside an effect parameter`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-tmpl-ref", description = null)

        transaction(state.database) {
            val clone = DaoProject.findById(result.projectId)!!
            val source = DaoProject.findById(sourceId)!!

            val cloneColour = clone.palettes.single { it.name == "amber-key" }
            val sourceColour = source.palettes.single { it.name == "amber-key" }
            assertNotEquals(sourceColour.uuid, cloneColour.uuid, "clone must mint a fresh identity")

            val effect = clone.palettes.single { it.name == "amber-breathe" }.effect!!
            assertEquals(
                "pal:${cloneColour.uuid}", effect.parameters["colours"],
                "the parameter must name the clone's own colour template",
            )
        }
    }

    @Test
    fun `clone rewires busk pads to the clone's own records`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-busk", description = null)

        transaction(state.database) {
            val clone = DaoProject.findById(result.projectId)!!
            val source = DaoProject.findById(sourceId)!!

            val page = clone.buskPages.single()
            assertEquals("act-one", page.name)
            assertEquals(2, page.sortOrder, "the off-default position must survive the clone")
            assertNotEquals(source.buskPages.single().uuid, page.uuid, "clone must mint a fresh page identity")

            val pads = page.columns.flatMap { it.banks }.flatMap { it.pads }
            assertEquals(10, pads.size)
            assertTrue(
                pads.filter { it.function == null }.all { pad ->
                    (pad.palette?.project?.id ?: pad.look?.project?.id ?: pad.cue?.project?.id ?: pad.cueStack?.project?.id) == clone.id
                },
                "every pad points at a record of the clone, never of the source",
            )
            assertEquals(2, pads.count { it.palette?.name == "amber-key" }, "the record on two pads is on two pads of the clone")
            assertEquals("song-1", pads.single { it.cueStack != null }.cueStack!!.name, "the stack pad names the clone's busk stack")
            val running = page.columns.flatMap { it.banks }.single { it.name == "running" }
            assertEquals(listOf("RUNNING", "false"), listOf(running.kind, running.offPageOnly.toString()), "the Running bank keeps its kind and filter")
            assertEquals(clone.id, clone.cueSlots.single { it.look != null }.look!!.project.id, "the Look slot points at the clone's Look")
        }
    }

    /**
     * The scene document's two references (v18) — a seat view's `seatElementUuid` and a platform's
     * `regionUuid`, which lives inside the params document rather than in a column — both re-point
     * at the clone's own records. Neither is an FK, so nothing else would notice them still naming
     * the source's.
     */
    @Test
    fun `clone rewires a seat view and a platform's region to the clone's own records`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-scene", description = null)

        transaction(state.database) {
            val clone = DaoProject.findById(result.projectId)!!
            val source = DaoProject.findById(sourceId)!!
            val stalls = clone.stageElements.single { it.name == "Stalls" }
            assertNotEquals(source.stageElements.single { it.name == "Stalls" }.uuid, stalls.uuid)

            val seatView = clone.stageViewpoints.single { it.name == "Row F centre" }
            assertEquals(stalls.uuid, seatView.seatElementUuid, "the seat view sits in the clone's seating")
            assertEquals("F5", seatView.seatId)

            val deck = clone.stageElements.single { it.name == "Thrust deck" }
            val params = readElementParams(StageElementKind.PLATFORM, deck.params) as PlatformParams
            val thrust = clone.stageRegions.single { it.name == "thrust" }
            assertEquals(thrust.uuid.toString(), params.regionUuid, "the deck links the clone's own region")
        }
    }

    @Test
    fun `clone rewires a cue binding's uuid to the clone's own cue`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-binding", description = null)

        val (sourceCueUuid, cloneCueUuid) = transaction(state.database) {
            val sourceCue = DaoCue.find { DaoCues.project eq sourceId }.single { it.name == "open" }
            val cloneCue = DaoCue.find { DaoCues.project eq result.projectId }.single { it.name == "open" }
            sourceCue.uuid to cloneCue.uuid
        }
        assertNotEquals(sourceCueUuid, cloneCueUuid)
        val cloned = state.controlSurfaceBindingService.list(result.projectId).single { it.binding.does == Does.Cue }
        assertEquals(
            Subject.Record(RecordKind.CUE, cloneCueUuid),
            cloned.binding.on,
            "the subject's uuid must be the clone's cue, not the source's",
        )
        assertEquals(AssignmentHealth.Ok, cloned.health, "a cloned cue binding resolves healthy through its uuid")
    }

    @Test
    fun `clone points every record subject at the clone's own records`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-subjects", description = null)

        fun recordsOf(projectId: Int): Map<RecordKind, Set<java.util.UUID>> = transaction(state.database) {
            mapOf(
                RecordKind.CUE to DaoCue.all().filter { it.project.id.value == projectId }.map { it.uuid }.toSet(),
                RecordKind.STACK to DaoCueStack.all().filter { it.project.id.value == projectId }.map { it.uuid }.toSet(),
                RecordKind.LOOK to DaoLook.all().filter { it.project.id.value == projectId }.map { it.uuid }.toSet(),
                RecordKind.PALETTE to DaoPalette.all().filter { it.project.id.value == projectId }.map { it.uuid }.toSet(),
                RecordKind.PAGE to DaoBuskPage.all().filter { it.project.id.value == projectId }.map { it.uuid }.toSet(),
                RecordKind.PAD to DaoBuskPad.all()
                    .filter { it.bank.column.page.project.id.value == projectId }.map { it.uuid }.toSet(),
            )
        }
        val source = recordsOf(sourceId)
        val clone = recordsOf(result.projectId)

        var named = 0
        for (binding in state.controlSurfaceBindingService.list(result.projectId).map { it.binding }) {
            val (kind, uuid) = when (val does = binding.does) {
                is Does.Palette -> RecordKind.PALETTE to does.palette
                else -> (binding.on as? Subject.Record)?.let { it.kind to it.uuid } ?: continue
            }
            assertTrue(uuid in clone.getValue(kind), "$binding names the clone's $kind")
            assertTrue(uuid !in source.getValue(kind), "$binding does not name the source's $kind")
            named++
        }
        assertEquals(7, named, "a cue, two stacks, a Look, palette, pad and page")
    }

    /**
     * A show on a venue clones with its facet overrides (venue plan session 5): the whole graph again,
     * each override a fresh identity naming the same venue patch, and a value that names the show's own
     * rigging remapped to the clone's copy while one naming the venue's universe keeps it.
     */
    @Test
    fun `clone of a show on a venue carries its facet overrides`() {
        val f = seedShowOnVenue(state)
        val result = ProjectCloner(state).clone(f.showId, "cloned-panto", description = null)

        ProjectExporter(state).export(f.showId, exportDirA)
        ProjectExporter(state).export(result.projectId, exportDirB)
        val inverse = result.uuidMapping.entries.associate { (old, new) -> new to old }
        ExportUuidRemapper.applyMapping(exportDirB, inverse)
        exportDirA.resolve("showRuns").toFile().deleteRecursively()
        assertExportsEqual(exportDirA, exportDirB, ignoreProjectIdentity = true)

        transaction(state.database) {
            val source = DaoShowOverride.find { DaoShowOverrides.project eq f.showId }.associateBy { it.facet }
            val cloned = DaoShowOverride.find { DaoShowOverrides.project eq result.projectId }.associateBy { it.facet }
            assertEquals(source.keys, cloned.keys)
            for ((facet, row) in cloned) {
                assertNotEquals(source.getValue(facet).uuid, row.uuid, "$facet: a fresh identity")
                assertEquals(f.overriddenUuid, row.recordUuid, "$facet: the same venue patch")
            }
            val boom = (decodeFacet(PatchFacet.POSITION, cloned.getValue(PatchFacet.POSITION).value) as PositionFacet).riggingUuid
            assertEquals(result.uuidMapping.getValue(f.boomUuid).toString(), boom, "the show's own boom is the clone's copy")
            assertEquals(source.getValue(PatchFacet.ADDRESS).value, cloned.getValue(PatchFacet.ADDRESS).value, "the venue's universe is kept")
            val rig = RigScope.of(result.projectId)
            val unit = rig.effective(rig.patches().first { it.uuid == f.overriddenUuid })
            assertEquals(470, unit.startChannel)
            assertEquals(result.uuidMapping.getValue(f.boomUuid), unit.rigging?.uuid)
            assertEquals("Panto SR special", unit.displayName, "the clone keeps the show's name for it")
        }
    }

    @Test
    fun `clone carries machine-local controller addresses`() {
        // Addresses are excluded from the export by design (per-rig), but a clone lands on the
        // same machine, so it should be able to output DMX without re-entering every IP.
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-addresses", description = null)

        transaction(state.database) {
            val cloned = DaoUniverseConfig
                .find { DaoUniverseConfigs.project eq result.projectId }
                .associateBy { it.universe }
            assertEquals(
                "10.0.0.1",
                Overrides.resolveUniverseAddress(result.projectId, cloned.getValue(0).uuid),
                "universe 0's controller IP did not survive the clone",
            )
            assertNull(
                Overrides.resolveUniverseAddress(result.projectId, cloned.getValue(1).uuid),
                "universe 1 had no address on the source and must not gain one",
            )
        }
    }

    @Test
    fun `clone copies the prompt book PDF into the new project's store`() {
        val sourceId = seedRichProject(state)
        val sourceUuid = transaction(state.database) { DaoProject.findById(sourceId)!!.uuid.toString() }
        val pdfBytes = "%PDF-1.4 fixture".toByteArray()
        val sourcePdf = state.promptScriptPath(sourceUuid, RICH_PROJECT_SCRIPT_HASH)
        Files.createDirectories(sourcePdf.parent)
        Files.write(sourcePdf, pdfBytes)

        val result = ProjectCloner(state).clone(sourceId, "cloned-book", description = null)

        val clonedPdf = state.promptScriptPath(result.projectUuid, RICH_PROJECT_SCRIPT_HASH)
        assertTrue(Files.exists(clonedPdf), "prompt-book PDF was not copied to $clonedPdf")
        assertContentEquals(pdfBytes, Files.readAllBytes(clonedPdf))
    }

    /** Cloning is derived (export → import), so the import's hydrate is what fills the clone's store. */
    @Test
    fun `clone copies the scene images into the new project's store`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-cloths", description = null)

        for ((type, bytes) in RICH_PROJECT_SCENE_IMAGES) {
            val hash = RecordHasher.sha256Hex(bytes)
            val cloned = state.sceneImages.original(result.projectUuid, hash)
            assertTrue(cloned != null, "scene image $hash ($type) was not copied into the clone's store")
            assertContentEquals(bytes, Files.readAllBytes(cloned.first))
        }
    }

    @Test
    fun `clone does not become current or inherit the playhead`() {
        val sourceId = seedRichProject(state)
        val result = ProjectCloner(state).clone(sourceId, "cloned-inert", description = null)

        transaction(state.database) {
            val cloned = DaoProject.findById(result.projectId)!!
            assertEquals(false, cloned.isCurrent, "cloning must not switch the current project")
            assertNull(cloned.activeStackId, "cloning must not inherit the show playhead")
        }
    }

    @Test
    fun `clone applies a description override and defaults to the source description`() {
        val sourceId = seedRichProject(state)
        val sourceDescription = transaction(state.database) {
            DaoProject.findById(sourceId)!!.description
        }

        val overridden = ProjectCloner(state).clone(sourceId, "cloned-described", description = "new words")
        val inherited = ProjectCloner(state).clone(sourceId, "cloned-inherited", description = null)

        transaction(state.database) {
            assertEquals("new words", DaoProject.findById(overridden.projectId)!!.description)
            assertEquals(sourceDescription, DaoProject.findById(inherited.projectId)!!.description)
        }
    }

    @Test
    fun `clone refuses a name that is already taken`() {
        val sourceId = seedRichProject(state)
        val ex = assertFailsWith<ImportError> {
            ProjectCloner(state).clone(sourceId, RICH_PROJECT_NAME, description = null)
        }
        assertEquals(io.ktor.http.HttpStatusCode.Conflict, ex.status)
        // Nothing half-created.
        transaction(state.database) {
            assertEquals(1, DaoProject.all().count())
        }
    }

    @Test
    fun `clone rejects an unknown source project`() {
        val ex = assertFailsWith<ImportError> {
            ProjectCloner(state).clone(99999, "nope", description = null)
        }
        assertEquals(io.ktor.http.HttpStatusCode.NotFound, ex.status)
    }
}
