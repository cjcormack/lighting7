package uk.me.cormack.lighting7.testsupport

import uk.me.cormack.lighting7.models.TIMING_CYCLE
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.models.TIMING_HEAD
import uk.me.cormack.lighting7.fixture.locate.UnitLocate
import uk.me.cormack.lighting7.fixture.locate.storedLocate
import uk.me.cormack.lighting7.fixture.media.FittedMedia
import uk.me.cormack.lighting7.fixture.media.FittedSlot
import uk.me.cormack.lighting7.fixture.media.fittedMedia
import uk.me.cormack.lighting7.fixture.lantern.LanternFocus
import uk.me.cormack.lighting7.fixture.lantern.ShutterBlade
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.fx.FxMode
import uk.me.cormack.lighting7.fx.FxOutputType
import uk.me.cormack.lighting7.fx.ParameterCondition
import uk.me.cormack.lighting7.fx.ParameterInfo
import uk.me.cormack.lighting7.fx.ParameterOption
import uk.me.cormack.lighting7.fx.TimingSource
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.models.ColourPath
import uk.me.cormack.lighting7.models.SettingsAt
import uk.me.cormack.lighting7.models.TransitionKind
import uk.me.cormack.lighting7.models.TransitionLaneDto
import uk.me.cormack.lighting7.models.DaoCueSceneryRow
import uk.me.cormack.lighting7.models.DaoCueEvent
import uk.me.cormack.lighting7.models.DaoCueStackSceneryRow
import uk.me.cormack.lighting7.models.DaoCueStackRigColumn
import uk.me.cormack.lighting7.models.DaoLookSceneryRow
import uk.me.cormack.lighting7.models.DaoStageElement
import uk.me.cormack.lighting7.models.encodeSceneryState
import uk.me.cormack.lighting7.models.DaoStageViewpoint
import uk.me.cormack.lighting7.models.DrapeDrawFrom
import uk.me.cormack.lighting7.models.DrapeFabric
import uk.me.cormack.lighting7.models.DrapeOperation
import uk.me.cormack.lighting7.models.FlatOpening
import uk.me.cormack.lighting7.models.FlatParams
import uk.me.cormack.lighting7.models.OpeningKind
import uk.me.cormack.lighting7.models.RoomParams
import uk.me.cormack.lighting7.models.ScenePaint
import uk.me.cormack.lighting7.models.DrapeParams
import uk.me.cormack.lighting7.models.DrapeRole
import uk.me.cormack.lighting7.models.ElementStates
import uk.me.cormack.lighting7.models.PlatformParams
import uk.me.cormack.lighting7.models.SeatingParams
import uk.me.cormack.lighting7.models.SeatingAisle
import uk.me.cormack.lighting7.models.SeatingBlock
import uk.me.cormack.lighting7.models.ChairStyle
import uk.me.cormack.lighting7.models.StageElementKind
import uk.me.cormack.lighting7.models.StageElementLayer
import uk.me.cormack.lighting7.models.StageSide
import uk.me.cormack.lighting7.models.StageViewpointKind
import uk.me.cormack.lighting7.models.SurfaceFinish
import uk.me.cormack.lighting7.models.SurfacePattern
import uk.me.cormack.lighting7.models.ModelPart
import uk.me.cormack.lighting7.models.ObjectParams
import uk.me.cormack.lighting7.models.ObjectShape
import uk.me.cormack.lighting7.models.PartShape
import uk.me.cormack.lighting7.models.PartTexture
import uk.me.cormack.lighting7.models.PartTextureMode
import uk.me.cormack.lighting7.models.encodeElementParams
import uk.me.cormack.lighting7.models.CueStackType
import uk.me.cormack.lighting7.models.CueType
import uk.me.cormack.lighting7.models.BuskBankKind
import uk.me.cormack.lighting7.models.BuskDeskFunction
import uk.me.cormack.lighting7.models.BuskFlow
import uk.me.cormack.lighting7.models.BuskRigCellMode
import uk.me.cormack.lighting7.models.DaoBuskRigRow
import uk.me.cormack.lighting7.models.DaoBuskRigTile
import uk.me.cormack.lighting7.models.DaoBuskBank
import uk.me.cormack.lighting7.models.DaoBuskColumn
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.DaoBuskPage
import uk.me.cormack.lighting7.models.DaoControlSurfaceBinding
import uk.me.cormack.lighting7.midi.Binding
import uk.me.cormack.lighting7.midi.ColourAxis
import uk.me.cormack.lighting7.midi.ControlPart
import uk.me.cormack.lighting7.midi.Does
import uk.me.cormack.lighting7.midi.How
import uk.me.cormack.lighting7.midi.RecordKind
import uk.me.cormack.lighting7.midi.SelectionMove
import uk.me.cormack.lighting7.midi.Subject
import uk.me.cormack.lighting7.midi.encodePayload
import uk.me.cormack.lighting7.midi.JobItem
import uk.me.cormack.lighting7.midi.JobKind
import uk.me.cormack.lighting7.midi.encodeJobItems
import uk.me.cormack.lighting7.models.DaoSurfaceJob
import uk.me.cormack.lighting7.models.DaoCue
import uk.me.cormack.lighting7.models.CueTargetDto
import uk.me.cormack.lighting7.models.DaoCueAdHocFxEntity
import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.DaoCueLayer
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPaletteFxEntity
import uk.me.cormack.lighting7.models.DaoPaletteRow
import uk.me.cormack.lighting7.models.DaoLook
import uk.me.cormack.lighting7.models.DaoLookFxEntity
import uk.me.cormack.lighting7.models.DaoLookRow
import uk.me.cormack.lighting7.models.DaoCueAttributeAssignment
import uk.me.cormack.lighting7.models.DaoCueSlot
import uk.me.cormack.lighting7.models.DaoCueStack
import uk.me.cormack.lighting7.models.DaoCueTrigger
import uk.me.cormack.lighting7.models.DaoFixtureGroup
import uk.me.cormack.lighting7.models.DaoFixtureGroupMember
import uk.me.cormack.lighting7.models.DaoFixturePatch
import uk.me.cormack.lighting7.models.DaoFixturePatchPlacement
import uk.me.cormack.lighting7.models.DaoFxDefinition
import uk.me.cormack.lighting7.models.DaoParkedChannel
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.DaoPromptBook
import uk.me.cormack.lighting7.models.DaoPromptBookAnchor
import uk.me.cormack.lighting7.models.DaoPromptBookAnnotation
import uk.me.cormack.lighting7.models.DaoPromptBookBookmark
import uk.me.cormack.lighting7.models.DaoShowRun
import uk.me.cormack.lighting7.models.DaoShowRunMark
import uk.me.cormack.lighting7.models.ShowPhase
import uk.me.cormack.lighting7.models.ShowRunEnd
import uk.me.cormack.lighting7.models.ShowRunKind
import uk.me.cormack.lighting7.models.ShowRunMarkKind
import uk.me.cormack.lighting7.models.DaoRigging
import uk.me.cormack.lighting7.models.DaoScript
import uk.me.cormack.lighting7.models.CueSpeedMasterDto
import uk.me.cormack.lighting7.models.DaoSpeedMaster
import uk.me.cormack.lighting7.models.SpeedMasterSource
import uk.me.cormack.lighting7.models.DaoStageRegion
import uk.me.cormack.lighting7.models.DaoUniverseConfig
import uk.me.cormack.lighting7.models.LookFxSpec
import uk.me.cormack.lighting7.models.TargetRef
import uk.me.cormack.lighting7.models.FxTargetsRef
import uk.me.cormack.lighting7.models.PromptBookRectDto
import uk.me.cormack.lighting7.models.TriggerType
import uk.me.cormack.lighting7.scripts.ScriptType
import uk.me.cormack.lighting7.state.State
import uk.me.cormack.lighting7.sync.Overrides
import java.time.Duration
import java.time.Instant
import java.util.UUID
import uk.me.cormack.lighting7.models.DaoCueStackEntry
import uk.me.cormack.lighting7.models.CueStackEntryKind

/** Name of the project [seedRichProject] creates. */
const val RICH_PROJECT_NAME = "round-trip-rich"

/**
 * The venue the rich project records being detached from (venue-attach plan D1), and the version: a
 * venue no desk holds, since the origin only steers an attach, and non-default so canonical JSON
 * carries both. An extract of the rich project clears them, so `seedShowOnVenue`'s show has none.
 */
val RICH_PROJECT_DETACHED_FROM: Pair<UUID, Int> = UUID.fromString("5b0e6c1a-7f2d-4c3e-9a8b-1d2e3f4a5b6c") to 7

/**
 * The run key (stack-timeline plan D7) the Pulse in `open` and `build`, show-1's first two cues, share.
 * Not an identity, so a clone keeps it.
 */
val RICH_PROJECT_PULSE_RUN: UUID = UUID.fromString("3c9d2e7a-41f6-4b8e-a0d5-6e2f8c1b9a47")

/**
 * The scene images the fixture paints with (scrim plan session 1), made in code: a PNG with alpha
 * (a cut cloth's front), a JPEG (its back), an opaque PNG (the flat's) and a JPEG only a model's
 * part is textured with, so an image no cloth names still has to travel. Media type and bytes, in
 * that order; [seedRichProject] stores each in the project's scene-image store.
 */
val RICH_PROJECT_SCENE_IMAGES: List<Pair<String, ByteArray>> by lazy {
    listOf(
        "image/png" to scenePng(96, 48, alpha = true, seed = 11),
        "image/jpeg" to sceneJpeg(96, 48, seed = 12),
        "image/png" to scenePng(40, 40, seed = 13),
        "image/jpeg" to sceneJpeg(32, 32, seed = 14),
    )
}

/** The scene bookmark the fixture's performance times (show-time plan D7): a reference, never an identity. */
val RICH_PROJECT_SCENE_BOOKMARK: UUID = UUID.fromString("8e1f4c2a-6b3d-4a9e-b7c5-2d0f9e8a1b34")

/** SHA-256 the fixture's prompt book claims as its script hash. */
const val RICH_PROJECT_SCRIPT_HASH = "a2c4e6081a2c4e6081a2c4e6081a2c4e6081a2c4e6081a2c4e6081a2c4e60810"

/**
 * Seeds one project populated across **every portable table**, with the interesting nullable
 * and defaulted columns given non-default values.
 *
 * Shared by the three tests that guard the sync/clone contract, and required to stay
 * exhaustive by `SyncCoverageTest`:
 *
 *  * `ProjectRoundTripTest` — export → import → export must be byte-identical, which pins
 *    the *importer* to the exporter.
 *  * `ProjectCloneTest` — clone must reproduce the graph, which pins *clone* to the exporter.
 *  * `SyncCoverageTest` — every table declared portable must produce records here, which pins
 *    the *exporter* (and this fixture) to the schema.
 *
 * Populating non-default values matters as much as covering tables: a field left at its
 * default is omitted from canonical JSON, so a copier that drops it looks correct.
 *
 * @return the new project's id.
 */
fun seedRichProject(state: State): Int = transaction(state.database) {
    val project = DaoProject.new {
        name = RICH_PROJECT_NAME
        description = "exercises every synced table"
        isCurrent = true
        stageWidthM = 12.0
        stageDepthM = 8.0
        stageHeightM = 6.0
        detachedFromVenueUuid = RICH_PROJECT_DETACHED_FROM.first
        detachedFromVersion = RICH_PROJECT_DETACHED_FROM.second
        inProduction = false
        curtainTime = "19:30"
        intervalLength = Duration.ofMinutes(20)
    }

    // 2 universes, 4 patches, 2 groups. The address is machine-local (Phase 2 cloud sync)
    // and lives in machine_overrides — set via Overrides.setUniverseAddress, not on the column.
    val u0 = DaoUniverseConfig.new {
        this.project = project
        subnet = 0; universe = 0; controllerType = "MOCK"
    }
    val u1 = DaoUniverseConfig.new {
        this.project = project
        subnet = 0; universe = 1; controllerType = "MOCK"
    }
    Overrides.setUniverseAddress(project.id.value, u0.uuid, "10.0.0.1")

    // 2 riggings — one fully populated (covers all pose fields), one mostly null
    // (covers the omit-null canonical encoder for riggings too).
    val rigFront = DaoRigging.new {
        this.project = project
        name = "FOH Truss"
        kind = "TRUSS"
        positionX = 0.0
        positionY = -2.0
        positionZ = 6.0
        yawDeg = 0.0
        pitchDeg = 0.0
        rollDeg = 0.0
        lengthM = 9.0
        sortOrder = 0
    }
    val rigBoom = DaoRigging.new {
        this.project = project
        name = "Boom-SL"
        sortOrder = 1
    }

    // 2 stage regions — main stage + a thrust extension downstage.
    DaoStageRegion.new {
        this.project = project
        name = "main"
        centerX = 0.0; centerY = 0.0; centerZ = 0.0
        widthM = 12.0; depthM = 8.0; heightM = 0.0
        yawDeg = 0.0
        sortOrder = 0
    }
    val thrust = DaoStageRegion.new {
        this.project = project
        name = "thrust"
        centerY = -5.0
        widthM = 4.0; depthM = 2.0
        sortOrder = 1
    }

    // v18: the scene document. The seating carries every non-default column (a yaw, a finish, a
    // hidden flag, a sort order); the platform links the thrust by uuid, so a clone must re-point
    // it; the drape carries a state and a travel time. Params go through the real encoder, as a write would.
    val stalls = DaoStageElement.new {
        this.project = project
        name = "Stalls"
        kind = StageElementKind.SEATING.name
        layer = StageElementLayer.VENUE.name
        positionX = 0.5; positionY = -3.0; positionZ = -0.9; yawDeg = 5.0
        finishColour = "#6a2733"; finishPattern = SurfacePattern.PLAIN.name; emissive = true
        params = encodeElementParams(
            StageElementKind.SEATING,
            SeatingParams(
                rows = 8, seatsPerRow = 10, rowPitchM = 0.95, seatPitchM = 0.52, firstRow = "B", rakeM = 0.1,
                aisles = listOf(SeatingAisle(afterSeat = 5, widthM = 1.1)), chair = ChairStyle.BANQUET, frameColour = "#c9a44c",
                // Not the default (absent = PRESET): a venue's Fixed block, venue plan D6.
                block = SeatingBlock.FIXED,
            ),
        )
        hidden = true
        sortOrder = 2
    }
    val thrustDeck = DaoStageElement.new {
        this.project = project
        name = "Thrust deck"
        kind = StageElementKind.PLATFORM.name
        layer = StageElementLayer.SET.name
        positionY = -5.0; positionZ = 0.4
        widthM = 4.0; depthM = 2.0; heightM = 0.4
        params = encodeElementParams(
            StageElementKind.PLATFORM,
            PlatformParams(railHeightM = 0.9, railEdge = StageSide.DOWNSTAGE, regionUuid = thrust.uuid.toString()),
        )
        sortOrder = 1
    }
    val houseTabs = DaoStageElement.new {
        this.project = project
        name = "House tabs"
        kind = StageElementKind.DRAPE.name
        layer = StageElementLayer.VENUE.name
        positionY = 0.6
        widthM = 5.6; depthM = 0.12; heightM = 3.1
        params = encodeElementParams(
            StageElementKind.DRAPE,
            // travelS (scenery-programmer plan D6) and drawFrom: optional params, off their null defaults.
            DrapeParams(DrapeRole.TABS, DrapeOperation.DRAW, ElementStates(open = 1.0), travelS = 4.5, drawFrom = DrapeDrawFrom.STAGE_LEFT),
        )
    }
    // v23: the painted cloths (scrim plan session 1). A muslin drape painted front (an image with
    // holes) and back (a JPEG), and a flat painted on its front, every key off its default; the
    // images go into the store as an upload would put them, so the exporter has bytes to copy.
    val (cutFront, cutBack, flatFront, stoneTexture) = RICH_PROJECT_SCENE_IMAGES.map { (type, bytes) ->
        state.sceneImages.store(project.uuid.toString(), bytes, type).hash
    }
    DaoStageElement.new {
        this.project = project
        name = "Day/night cloth"
        kind = StageElementKind.DRAPE.name
        layer = StageElementLayer.SET.name
        positionY = 6.5
        widthM = 9.6; depthM = 0.05; heightM = 4.8
        finishUvGlow = "#e4ff3a"
        params = encodeElementParams(
            StageElementKind.DRAPE,
            DrapeParams(
                DrapeRole.BACKCLOTH, DrapeOperation.FLY, travelS = 8.0,
                fabric = DrapeFabric.MUSLIN, paint = ScenePaint(front = cutFront, back = cutBack),
            ),
        )
        sortOrder = 3
    }
    DaoStageElement.new {
        this.project = project
        name = "Cottage flat"
        kind = StageElementKind.FLAT.name
        layer = StageElementLayer.SET.name
        positionX = -3.0; positionY = 3.0
        widthM = 2.4; depthM = 0.1; heightM = 2.4
        params = encodeElementParams(
            StageElementKind.FLAT,
            FlatParams(
                openings = listOf(FlatOpening(OpeningKind.DOOR, fromM = 0.7, widthM = 0.9, heightM = 2.1)),
                paint = ScenePaint(front = flatFront),
            ),
        )
        sortOrder = 4
    }
    // A MODEL object: an arch cut from an outline over two lathed columns, one part textured with an
    // image no cloth names, every optional part key off its default.
    DaoStageElement.new {
        this.project = project
        name = "Garden arch"
        kind = StageElementKind.OBJECT.name
        layer = StageElementLayer.SET.name
        positionX = 2.0; positionY = 4.0
        widthM = 2.4; depthM = 0.4; heightM = 3.0
        params = encodeElementParams(
            StageElementKind.OBJECT,
            ObjectParams(
                shape = ObjectShape.MODEL,
                parts = listOf(
                    ModelPart(
                        shape = PartShape.EXTRUDE, name = "Arch", z = 2.4, yawDeg = 0.5, pitchDeg = 1.0, rollDeg = 2.0,
                        outline = listOf(listOf(-1.2, 0.0), listOf(1.2, 0.0), listOf(1.2, 0.6), listOf(-1.2, 0.6)),
                        holes = listOf(listOf(listOf(-0.8, 0.0), listOf(0.8, 0.0), listOf(0.0, 0.4))),
                        depthM = 0.3, colour = "#7a6a58", pattern = SurfacePattern.TILES,
                        texture = PartTexture(stoneTexture, PartTextureMode.TILE, 0.25),
                    ),
                    ModelPart(shape = PartShape.LATHE, x = -1.0, profile = listOf(listOf(0.15, 0.0), listOf(0.1, 2.4)), segments = 16, shadow = false),
                    ModelPart(shape = PartShape.CYLINDER, x = 1.0, z = 1.2, widthM = 0.3, topWidthM = 0.2, heightM = 2.4, emissive = true),
                    ModelPart(shape = PartShape.SPHERE, x = 0.0, z = 3.0, widthM = 0.3, depthM = 0.2, heightM = 0.25, uvGlow = "#39ff14"),
                ),
            ),
        )
        sortOrder = 5
    }
    DaoStageElement.new {
        this.project = project
        name = "Sea cave"
        kind = StageElementKind.ROOM.name
        layer = StageElementLayer.SET.name
        positionY = 5.0
        widthM = 6.0; depthM = 3.0; heightM = 3.5
        params = encodeElementParams(
            StageElementKind.ROOM,
            RoomParams(
                omit = listOf(StageSide.DOWNSTAGE),
                floor = SurfaceFinish(colour = "#1b2a33", pattern = SurfacePattern.BOARDS, uvGlow = "#8ea0ff"),
                ceiling = SurfaceFinish(colour = "#0d1418"),
            ),
        )
        sortOrder = 6
    }
    DaoStageViewpoint.new {
        this.project = project
        name = "Row F centre"
        kind = StageViewpointKind.SEAT.name
        seatElementUuid = stalls.uuid
        seatId = "F5"
        targetX = 0.0; targetY = 2.4; targetZ = 0.9
        fovDeg = 55.0
        sortOrder = 1
    }
    DaoStageViewpoint.new {
        this.project = project
        name = "Balcony desk"
        kind = StageViewpointKind.EYE.name
        eyeX = 1.25; eyeY = -17.0; eyeZ = 2.6
        targetX = 0.0; targetY = 2.6; targetZ = 0.8
        fovDeg = 50.0
    }

    val patches = (1..4).map { i ->
        DaoFixturePatch.new {
            this.project = project
            universeConfig = if (i <= 2) u0 else u1
            fixtureTypeKey = "hex-fixture"
            key = "hex-$i"; displayName = "Hex $i"; startChannel = i * 10; sortOrder = i
            // Patches 1 & 2 hang from the FOH truss (offsets in its local frame);
            // patch 3 is a free-standing fixture; patch 4 has no geometry at all.
            if (i in 1..2) rigging = rigFront
            if (i == 3) rigging = rigBoom
            if (i <= 3) {
                stageX = (i - 2).toDouble()      // -1, 0, 1
                stageY = 4.5
                stageZ = -2.0 + i * 0.5
                baseYawDeg = if (i == 1) -90.0 else 45.0
                basePitchDeg = if (i == 2) 30.0 else null
            }
            // Optional patch metadata — only on some rows so both the set and unset
            // encodings are exercised.
            if (i == 1) {
                beamAngleDeg = 26
                gelCode = "L201"
                kindOverride = "wash"
                colour = "red"
            }
            // Patch 4 has no stage geometry at all — the stand-in for the case
            // stageHidden exists for (real DMX, not a stage object).
            if (i == 4) stageHidden = true
            // …and patch 3 stands in for infrastructure (a power dimmer): non-default, so the
            // round-trip and clone tests see the field.
            if (i == 3) infrastructure = true
            // Head numbers (v16) on all but one, out of address order, so the round-trip and clone
            // tests see both encodings and a number that is not a patch's position.
            if (i != 4) headNumber = 100 + (5 - i)
        }
    }
    // Hex 2 is a paired dimmer: its other lantern hangs at the far end of the FOH truss, and a
    // third, free-standing, is on the deck with only some geometry — so both the set and unset
    // encodings of an embedded placement are exercised, and a placement's rigging reference is.
    DaoFixturePatchPlacement.new {
        fixturePatch = patches[1]
        rigging = rigFront
        label = "SR"
        stageX = 3.5
        stageY = 0.25
        stageZ = -0.5
        baseYawDeg = 180.0
        basePitchDeg = -15.0
        sortOrder = 0
    }
    DaoFixturePatchPlacement.new {
        fixturePatch = patches[1]
        stageX = -4.0
        stageY = 1.0
        sortOrder = 1
    }
    // A multi-head bar (v12), so the busk rig below can hold a HALVES tile, a PER_CELL tile and a
    // single-cell tile — none of which a hex can carry.
    val bar = DaoFixturePatch.new {
        this.project = project
        universeConfig = u0
        fixtureTypeKey = "led-lightbar-12-pixel-48ch"
        key = "bar-1"; displayName = "Bar 1"; startChannel = 100; sortOrder = 5
    }
    // A lightstrip laid as a ring (v15): the run's own length, and a segment with a length of its
    // own. Both non-default, so a copier that lost either would show in the round-trip.
    val ring = DaoFixturePatch.new {
        this.project = project
        universeConfig = u0
        fixtureTypeKey = "lightstrip"
        key = "ring-1"; displayName = "Ring 1"; startChannel = 200; sortOrder = 6
        stageX = 0.0; stageY = 0.0; lengthM = 8.5
        // Roll (v17) on the patch and on a segment below: a ring's side stood on end.
        baseRollDeg = -12.5
    }
    DaoFixturePatchPlacement.new {
        fixturePatch = ring
        label = "US"
        stageX = 0.0
        stageY = 6.0
        baseYawDeg = 180.0
        baseRollDeg = 90.0
        lengthM = 12.25
        sortOrder = 0
    }
    // A confetti cannon (v21): its tubes are what a cue's events name.
    val cannon = DaoFixturePatch.new {
        this.project = project
        universeConfig = u0
        fixtureTypeKey = "equinox-twin-shot-mkii"
        key = "cannon-1"; displayName = "ADV1 Twin Shot"; startChannel = 400; sortOrder = 8
    }
    // A pair of conventionals on one dimmer (v19): a zoom profile focused off the pros, and its
    // partner a PAR can with its lamp turned — every focus field off its default on one or the other,
    // so a copier that lost any of them would show in the round-trip and clone tests.
    val profile = DaoFixturePatch.new {
        this.project = project
        universeConfig = u0
        fixtureTypeKey = "generic-dimmer"
        key = "adv2-1"; displayName = "ADV2 1"; startChannel = 300; sortOrder = 7
        stageX = 1.5; stageY = -3.0; stageZ = 4.0; baseYawDeg = 180.0; basePitchDeg = 12.0
        kindOverride = "PROFILE"
        lanternType = "s4-zoom-25-50"
        zoomDeg = 31.5
        shutters = LanternFocus.shuttersToText(
            listOf(ShutterBlade(0.28, 0.0), ShutterBlade(0.05, 4.0), ShutterBlade(0.35, -12.5), ShutterBlade()),
        )
        gateRotationDeg = 7.5
        iris = 0.8
        focusSoftness = 0.25
        // Its own lamp (v26): non-default, so a copier that lost either would show.
        lampWatts = 750
        lampKelvin = 3000
    }
    DaoFixturePatchPlacement.new {
        fixturePatch = profile
        label = "SR"
        stageX = -1.5; stageY = -3.0; stageZ = 4.0
        lanternType = "par64-cp62"
        lampRotationDeg = 45.0
        zoomDeg = 44.0
        shutters = LanternFocus.shuttersToText(
            listOf(ShutterBlade(), ShutterBlade(0.4, 10.0), ShutterBlade(), ShutterBlade(0.15, -3.0)),
        )
        gateRotationDeg = -20.0
        iris = 0.6
        focusSoftness = 0.9
        sortOrder = 0
    }
    // A Revolution with fitted media (v22): a venue string on the patch — R26 where the stock frame 9
    // holds L201, a gobo in a wheel slot, an empty frame — and a placement fitted with its own frame
    // 9 and a media-frame gel. Non-default on both, so a copier that lost either would show in the
    // round-trip and clone tests.
    val revolution = DaoFixturePatch.new {
        this.project = project
        universeConfig = u0
        fixtureTypeKey = "etc-source4-revolution-base-frame"
        key = "rev-1"; displayName = "Rev 1"; startChannel = 440; sortOrder = 9
        // A stored locate (v31, venue-visit plan D6): off centre, fine bytes and all, so the round
        // trip, a clone, an extract and a detach each carry it or show they lost it.
        storedLocate = listOf(UnitLocate(head = null, pan = 140, tilt = 96, panFine = 12, tiltFine = 200))
        fittedMedia = FittedMedia(
            mapOf(
                "gelScroller" to mapOf("L201_FULL_CT_BLUE" to FittedSlot(gel = "R26"), "R02_BASTARD_AMBER" to FittedSlot()),
                "fbWheelPos" to mapOf("SLOT_1" to FittedSlot(gobo = "breakup")),
            ),
        )
    }
    DaoFixturePatchPlacement.new {
        fixturePatch = revolution
        label = "SL"
        stageX = -4.0; stageY = -16.0; stageZ = 2.8
        fittedMedia = FittedMedia(
            mapOf(
                "gelScroller" to mapOf("L201_FULL_CT_BLUE" to FittedSlot(gel = "R80")),
                "mediaFrame" to mapOf("IN" to FittedSlot(gel = "L202")),
            ),
        )
        sortOrder = 0
    }
    val groupA = DaoFixtureGroup.new { this.project = project; name = "front-wash"; colour = "green" }
    DaoFixtureGroupMember.new {
        group = groupA; fixturePatch = patches[0]; sortOrder = 0
    }
    DaoFixtureGroupMember.new {
        group = groupA; fixturePatch = patches[1]; sortOrder = 1; panOffset = 30.0; tiltOffset = -5.0
    }
    val groupB = DaoFixtureGroup.new { this.project = project; name = "back-wash" }
    DaoFixtureGroupMember.new {
        group = groupB; fixturePatch = patches[2]; sortOrder = 0
    }

    // 2 scripts, of different ScriptType — a copier that ignores the column reverts both
    // to GENERAL and changes how they run.
    val script1 = DaoScript.new {
        this.project = project; name = "intro"; script = "// hello\nfixture(\"hex-1\")"
        scriptType = ScriptType.GENERAL
    }
    DaoScript.new {
        this.project = project; name = "fx-pack"; script = "// fx defs"
        scriptType = ScriptType.FX_DEFINITION
    }

    // 1 fx definition
    DaoFxDefinition.new {
        this.project = project
        fxId = "custom-flicker"; name = "Custom Flicker"
        family = "intensity"; outputType = FxOutputType.SLIDER
        fxMode = FxMode.STANDARD
        script = "// effect"
        timingSource = TimingSource.BEAT
        defaultTiming = TIMING_HEAD
        compatibleAttributes = listOf("dimmer")
        // Non-empty so the importer's decodeFromJsonElement over this column is exercised —
        // left at its emptyList() default the field is omitted from canonical JSON entirely,
        // and a copier that lost every effect's parameter metadata would still pass.
        parameters = listOf(
            ParameterInfo(
                name = "depth", type = "double", defaultValue = "0.8", description = "flicker depth",
                label = "Depth", min = 0.0, max = 1.0, step = 0.05, unit = "ratio", role = "detail",
                shownWhen = ParameterCondition("mode", listOf("DEEP")), pair = "depthMax",
            ),
            ParameterInfo(name = "depthMax", type = "double", defaultValue = "1.0"),
            ParameterInfo(
                name = "mode", type = "choice", defaultValue = "DEEP",
                options = listOf(ParameterOption("DEEP", "Deep"), ParameterOption("SHALLOW", "Shallow")),
            ),
            ParameterInfo(name = "seed", type = "int", defaultValue = "7"),
        )
    }

    // 3 speed masters with every optional column set to a non-default value — master 1 is
    // the protected global master and would normally sit at its defaults, so the fixture
    // seeds masters 1 and 2 both off-default to keep the canonical-JSON round-trip honest.
    val houseMaster = DaoSpeedMaster.new {
        this.project = project
        masterIndex = 1; name = "House Tempo"
        bpm = 128.0; source = SpeedMasterSource.TAP.name
        notes = "tapped at soundcheck"
        // Master 1 may not follow, so it carries the usage instead of the ratio.
        family = "intensity"
        // *Tempo only* (beat-timing D5, formatVersion 61): a tap here sets the tempo and keeps the beat.
        tapSync = false
    }
    val slowMaster = DaoSpeedMaster.new {
        this.project = project
        masterIndex = 2; name = "Slow Wash"
        bpm = 64.0; source = SpeedMasterSource.MANUAL.name
        notes = "half-time position waves"
        family = "position"
        // No target: the pre-follow-target spelling of "follows master 1", which still has to
        // survive a round trip as the null it is.
        followNum = 1; followDen = 2
    }
    // A third master following master 2 rather than master 1 — the follow *target* is a uuid
    // reference like any other, so it has to be exported, re-pointed by ExportUuidRemapper on
    // clone, and imported. A chain also proves the exporter doesn't quietly flatten one.
    DaoSpeedMaster.new {
        this.project = project
        masterIndex = 3; name = "Crawl"
        bpm = 32.0; source = SpeedMasterSource.MANUAL.name
        notes = "half of the half"
        followNum = 1; followDen = 2
        followTargetUuid = slowMaster.uuid
    }

    // 2 looks covering both targeting modes, because they exercise different code paths.
    //
    // Every optional field is set to a NON-default value on purpose: canonical JSON omits
    // defaults entirely, so a field left at its default is invisible to the round-trip and clone
    // tests and they would pass vacuously.

    // A *bound* look — rows naming their own targets, the shape a palette migrated into and the
    // shape Record produces. Carries both a fixture row and a group row so the
    // expansion-and-specificity path is exercised end to end.
    val boundLook = DaoLook.new {
        this.project = project
        name = "Warm Amber"
        notes = "act one wash"
    }
    DaoLookRow.new {
        look = boundLook; targetType = "fixture"; targetKey = "hex-1"
        attribute = "colour"; value = "#ff8800"; sortOrder = 0
        fadeDuration = Duration.ofMillis(750L)
    }
    DaoLookRow.new {
        look = boundLook; targetType = "group"; targetKey = "front-wash"
        attribute = "colour"; value = "#ffaa44"; sortOrder = 1
    }
    DaoLookRow.new {
        look = boundLook; targetType = "fixture"; targetKey = "hex-3"
        attribute = "position"; value = "120,64"; sortOrder = 2
    }
    // One effect over a selection (effects plan session 3, formatVersion 34): a fixture, then a
    // group, in that order — the order the effect spreads in.
    DaoLookFxEntity.new {
        look = boundLook; targetType = FxTargetsRef.Selection.TYPE
        targetKey = FxTargetsRef.Selection(listOf(TargetRef.Fixture("hex-3"), TargetRef.Group("front-wash"))).key
        fxType = "Wave"; family = "intensity"; attribute = "dimmer"
        cycle = 2.0; blendMode = "OVERRIDE"; order = "REVERSE"
        parameters = mapOf("low" to "40")
        sortOrder = 0
    }

    // An **effects-only** look, the shape an FX preset migrated into. Its effect names its own
    // group, as every Look effect does (absolute-looks plan D2).
    val effectsLook = DaoLook.new {
        this.project = project
        name = "warm-pulse"
        notes = "warm pulse"
    }
    DaoLookFxEntity.new {
        look = effectsLook; targetType = "group"; targetKey = "front-wash"
        fxType = "Wave"; family = "intensity"; attribute = "dimmer"
        cycle = 0.5; blendMode = "OVERRIDE"; order = "NORMAL"
        phaseOffset = 0.25
        elementMode = "ALL"
        elementFilter = "ODD"
        timing = TIMING_HEAD
        parameters = mapOf("shape" to "PULSE", "hold" to "0.8")
        // A real column now rather than a field inside a JSON blob, but the reference still has
        // to be remapped for a clone to point at its own master.
        speedMasterUuid = slowMaster.uuid
        rateSpeedMasterUuid = slowMaster.uuid
        // Own tempo (fx-speed plan D3, formatVersion 49) at a non-default tempo, so the round trip sees
        // it. A row the desk writes never holds a master beside it; the masters stay here, dormant, only
        // so the clone test's remap still has a reference to rewrite.
        ownBpm = 96.5
        // Size, direction and runs (effects plan session 1, formatVersion 30), non-default so the
        // round trip sees them.
        amount = 0.4
        direction = "BACKWARD"
        runs = 2
        // The spread's shape (effects plan session 2, formatVersion 33), likewise.
        spread = 0.5
        wings = 2
        segments = 3
        parts = 4
        sortOrder = 0
    }

    // Two FX stacked in apply order (FX editor plan §3.5): the one made first applies on top, so its
    // `sortOrder` is not its id order and a reader that ignored the field would flip the stack.
    val stackedLook = DaoLook.new {
        this.project = project
        name = "stacked"
    }
    DaoLookFxEntity.new {
        look = stackedLook; targetType = "fixture"; targetKey = "hex-2"
        fxType = "Wave"; family = "intensity"; attribute = "dimmer"; parameters = emptyMap()
        cycle = 1.0; blendMode = "OVERRIDE"; order = "NORMAL"
        sortOrder = 1
    }
    DaoLookFxEntity.new {
        look = stackedLook; targetType = "fixture"; targetKey = "hex-2"
        fxType = "Flicker"; family = "intensity"; attribute = "dimmer"; parameters = emptyMap()
        cycle = 1.0; blendMode = "MULTIPLY"; order = "NORMAL"
        sortOrder = 0
    }
    // A chase one colour behind on each head (fx-settings plan D6, formatVersion 43): its spread counts
    // Colour Cycle's own steps, so the round trip sees a non-default unit.
    val chaseLook = DaoLook.new {
        this.project = project
        name = "Steps chase"
    }
    DaoLookFxEntity.new {
        look = chaseLook; targetType = "group"; targetKey = "front-wash"
        fxType = "ColourCycle"; family = "colour"; attribute = "rgbColour"
        // Only `colours`: a test re-reads this archive as v23, which drops a `between` the old FX never read.
        parameters = mapOf("colours" to "#ff0000,#00ff00,#0000ff")
        // Half a beat a colour (beat-timing plan D8, formatVersion 62): a step that is not the new default.
        cycle = 0.5; cycleUnit = "STEP"; blendMode = "OVERRIDE"; order = "NORMAL"
        spread = 2.0
        spreadUnit = "STEP"
        // Where it starts (moving-head-fx plan D13, formatVersion 60), non-default in each FX home.
        start = "NEXT_BAR"
        sortOrder = 0
    }
    // A position FX's centre, spelled the UK way since v39 (terminology plan D20).
    val swirlLook = DaoLook.new {
        this.project = project
        name = "Swirl"
    }
    DaoLookFxEntity.new {
        look = swirlLook; targetType = "fixture"; targetKey = "hex-2"
        fxType = "Path"; family = "position"; attribute = "position"
        parameters = mapOf("shape" to "CIRCLE", "panCentre" to "100", "tiltCentre" to "140", "panSize" to "30")
        cycle = 4.0; blendMode = "OVERRIDE"; order = "NORMAL"
    }
    // A Path's Line (fx-settings plan session 3), whose two ends a round trip must keep.
    DaoLookFxEntity.new {
        look = swirlLook; targetType = "fixture"; targetKey = "hex-2"
        fxType = "Path"; family = "position"; attribute = "position"
        parameters = mapOf("shape" to "LINE", "startPan" to "20", "startTilt" to "40", "endPan" to "230", "endTilt" to "90", "curve" to "QUAD_IN")
        cycle = 2.0; blendMode = "OVERRIDE"; order = "NORMAL"; direction = "BOUNCE"; sortOrder = 1
    }

    // A **generic** template: one deferred row, one family, an intent rather than a literal. This is
    // the half of the old deferred look that is not a look at all.
    val colourPalette = DaoPalette.new {
        this.project = project
        name = "amber-key"
        notes = "warm key light"
        fadeDuration = Duration.ofMillis(1_500L)
    }
    DaoPaletteRow.new {
        palette = colourPalette; targetType = DEFERRED_TARGET_TYPE; targetKey = ""
        attribute = "rgbColour"; value = "#ff9d4a;policy=extract"; sortOrder = 0
    }

    // A Look row holding a **palette reference** (palette-references plan D1, formatVersion 47):
    // the value is `pal:{uuid}`, so the clone's remap has to rewrite it inside a row's value.
    DaoLookRow.new {
        look = boundLook; targetType = "fixture"; targetKey = "hex-2"
        attribute = "rgbColour"; value = "pal:${colourPalette.uuid}"; sortOrder = 3
    }

    // An **effect** template: no rows, one target-less effect (fx-templates D1–D3). Seeded with a
    // non-default value on every optional field, because canonical JSON omits defaults — a field
    // left at its default is invisible to the round-trip and clone tests, so a copier that drops it
    // would look correct.
    //
    // Its colour parameter names `colourPalette` as `pal:{uuid}` (D12's allowed direction), which
    // is what proves `ExportUuidRemapper` rewrites a reference *inside a parameters map* on clone —
    // the analogue of the retired `ref:{boundLook.uuid}` case.
    val fxPalette = DaoPalette.new {
        this.project = project
        name = "amber-breathe"
        notes = "slow warm breathe on the selection"
        // Deliberately null: an effect has no arrival, so an effect template has no fade. Left as
        // the one default here so a copier inventing a fade for it is caught.
        fadeDuration = null
    }
    DaoPaletteFxEntity.new {
        palette = fxPalette
        fxType = "ColourWave"; family = "colour"; attribute = "rgbColour"
        cycle = 2.0; blendMode = "MAX"; order = "REVERSE"
        phaseOffset = 0.125
        elementMode = "FLAT"
        elementFilter = "EVEN"
        timing = TIMING_CYCLE
        parameters = mapOf("colours" to "pal:${colourPalette.uuid}", "depth" to "0.6")
        speedMasterUuid = slowMaster.uuid
        rateSpeedMasterUuid = slowMaster.uuid
        // Own tempo (fx-speed plan D3, formatVersion 49) at a non-default tempo, so the round trip sees
        // it. A row the desk writes never holds a master beside it; the masters stay here, dormant, only
        // so the clone test's remap still has a reference to rewrite.
        ownBpm = 96.5
        // Size, direction and runs (effects plan session 1, formatVersion 30), non-default so the
        // round trip sees them.
        amount = 0.75
        direction = "BOUNCE"
        runs = 3
        spread = 1.5
        wings = 3
        segments = 2
        parts = 2
    }

    // A step chase as an FX palette (fx-settings plan D6, formatVersion 43): its spread counts Colour
    // Cycle's steps, so the palette FX's import and export carry a non-default unit.
    val stepsPalette = DaoPalette.new {
        this.project = project
        name = "steps-chase"
        fadeDuration = null
    }
    DaoPaletteFxEntity.new {
        palette = stepsPalette
        fxType = "ColourCycle"; family = "colour"; attribute = "rgbColour"
        cycle = 4.0; cycleUnit = "CYCLE"; blendMode = "OVERRIDE"; order = "NORMAL"
        parameters = mapOf("colours" to "#ff0000,#00ff00,#0000ff")
        spread = 1.5
        spreadUnit = "STEP"
        start = "RESTART"
    }

    // A **per-fixture** template — a focus position, where each head holds its own value. Seeded
    // as well as the generic one because the two row shapes are the case the library labels
    // *Generic* / *Per fixture*, and a copier that handles one and not the other must be caught.
    // One row in each position unit (venue-visit plan P3): a `deg:` row stored before v28 and a
    // centre-relative `pos:` one, so a round trip that rewrote either unit would show.
    val positionPalette = DaoPalette.new {
        this.project = project
        name = "downstage-centre"
    }
    DaoPaletteRow.new {
        palette = positionPalette; targetType = "fixture"; targetKey = "hex-1"
        attribute = "position"; value = "deg:12,-8"; sortOrder = 0
    }
    DaoPaletteRow.new {
        palette = positionPalette; targetType = "fixture"; targetKey = "hex-2"
        attribute = "position"; value = "pos:-14,-8"; sortOrder = 1
    }

    // 2 cue stacks, 3 cues, with property assignments + ad-hoc + preset apps + triggers
    val stack1 = DaoCueStack.new {
        this.project = project; name = "show-1"; loop = false
        type = CueStackType.STACK.name; sortOrder = 0
        // After the last cue: Continue (v67).
        continueAtEnd = true
    }
    val stack2 = DaoCueStack.new {
        this.project = project; name = "show-2"; loop = true
        type = CueStackType.STACK.name; sortOrder = 2
        // Move in dark (v45), every field off its default; show-1 keeps the column defaults (off).
        moveInDarkSettings = uk.me.cormack.lighting7.models.MoveInDarkSettings(
            on = true,
            whenMode = uk.me.cormack.lighting7.models.MoveInDarkWhen.LATE,
            delay = Duration.ofMillis(2500),
            time = Duration.ofMillis(500),
            families = setOf(uk.me.cormack.lighting7.fx.AttributeFamily.POSITION),
        )
    }
    val cue1 = DaoCue.new {
        this.project = project; name = "open"
        // Every optional cue field set, so a copier that skips one is caught.
        fadeDuration = Duration.ofMillis(1000L)
        notes = "house to half, then go"
        stomp = true
        fadeCurve = "SINE_IN_OUT"
        // v35: the masters it sets on GO — master 1, and a follower, which a GO skips.
        speedMasters = listOf(CueSpeedMasterDto(houseMaster.uuid.toString(), 132.0), CueSpeedMasterDto(slowMaster.uuid.toString(), 96.5))
        // v46: its own Move in dark — Late, a delay and a move time of its own, one head kept live.
        moveInDarkSettings = uk.me.cormack.lighting7.models.CueMoveInDarkSettings(
            mode = uk.me.cormack.lighting7.models.CueMoveInDarkMode.LATE,
            delay = Duration.ofMillis(1500),
            time = Duration.ofMillis(800),
            live = listOf("hex-2"),
        )
        // v69: a lane for a kind and one for a group within it, every field set between them and off its default.
        transition = listOf(
            TransitionLaneDto(
                kind = TransitionKind.COLOUR, startMs = 500, timeMs = 4000, curve = EasingCurve.CUBIC_OUT,
                perHeadMs = 120, order = "CENTRE_OUT", colourPath = ColourPath.SHORT, settingsAt = SettingsAt.HALF,
            ),
            TransitionLaneDto(
                kind = TransitionKind.UP, target = CueTargetDto("group", "front-wash"), startMs = 250, timeMs = 1500,
                curve = EasingCurve.QUAD_IN, perHeadMs = 80, order = "REVERSE",
            ),
        )
    }
    // Its place in show-1 is its entry's (cue model plan session 1): every optional entry field
    // set too — an explicit number and a follow.
    val cue1Entry = DaoCueStackEntry.new {
        stack = stack1; cue = cue1; ordinal = 1.0
        cueNumber = "1.5"
        autoAdvance = true
        autoAdvanceDelay = Duration.ofMillis(2500L)
    }
    // v20: scenery on a cue, a stack and a Look (stage-view plan session 8). Two rows each, so
    // the second carries a non-default sort order; the cue's carry a transition, which only a cue
    // may. The states go through the real encoder, as a write would.
    DaoCueSceneryRow.new {
        cue = cue1; element = houseTabs; stateJson = encodeSceneryState(ElementStates(open = 0.0))
        transition = Duration.ofMillis(4000L)
    }
    DaoCueSceneryRow.new {
        cue = cue1; element = thrustDeck; stateJson = encodeSceneryState(ElementStates(visible = false))
        transition = Duration.ofMillis(1500L); sortOrder = 1
    }
    DaoCueStackSceneryRow.new {
        stack = stack1; element = stalls; stateJson = encodeSceneryState(ElementStates(visible = false))
    }
    DaoCueStackSceneryRow.new {
        stack = stack1; element = houseTabs; stateJson = encodeSceneryState(ElementStates(open = 0.25, visible = true))
        sortOrder = 1
    }
    // A group then the bar, opened to its heads, so the round-trip sees the order and `showHeads`.
    DaoCueStackRigColumn.new { stack = stack1; group = groupA; sortOrder = 0 }
    DaoCueStackRigColumn.new { stack = stack1; patch = bar; showHeads = true; sortOrder = 1 }
    DaoLookSceneryRow.new {
        look = boundLook; element = thrustDeck; stateJson = encodeSceneryState(ElementStates(visible = true))
    }
    DaoLookSceneryRow.new {
        look = boundLook; element = houseTabs; stateJson = encodeSceneryState(ElementStates(open = 0.75))
        sortOrder = 1
    }
    // v21: two events on a cue, both off the default offset, the second off the default sort order.
    DaoCueEvent.new {
        cue = cue1; patch = cannon; trigger = "output1"; offset = Duration.ofMillis(600L)
    }
    DaoCueEvent.new {
        cue = cue1; patch = cannon; trigger = "output2"; offset = Duration.ofMillis(750L); sortOrder = 1
    }
    DaoCueAttributeAssignment.new {
        cue = cue1; targetType = "fixture"; targetKey = "hex-1"
        attribute = "dimmer"; value = "255"; sortOrder = 0
        fadeDuration = Duration.ofMillis(1500L)
    }
    DaoCueAttributeAssignment.new {
        cue = cue1; targetType = "group"; targetKey = "front-wash"
        attribute = "position"; value = "120,64"; sortOrder = 1
    }
    // A group row referencing a palette (palette-references plan D1, formatVersion 47).
    DaoCueAttributeAssignment.new {
        cue = cue1; targetType = "group"; targetKey = "back-wash"
        attribute = "rgbColour"; value = "pal:${colourPalette.uuid}"; sortOrder = 2
    }
    // There used to be a third row here holding `ref:{boundLook.uuid}`, seeded to prove
    // ExportUuidRemapper rewrote the reference on a clone. The `ref:` value grammar retired in
    // session 4 and a cue row can only hold a literal, so the case no longer exists to cover —
    // a cue depends on a Look through a `DaoCueLayer` FK now, and the two layers below are what
    // exercise the clone path.
    // v37: the Pulse runs on into "build", show-1's next cue, so two rows share a run key.
    DaoCueAdHocFxEntity.new {
        cue = cue1; targetType = "fixture"; targetKey = "hex-1"
        fxType = "Wave"; family = "intensity"; cycle = 0.5
        blendMode = "OVERRIDE"; order = "NORMAL"
        parameters = mapOf("shape" to "PULSE", "hold" to "0.8")
        attribute = "dimmer"
        phaseOffset = 0.25
        elementMode = "ALL"
        elementFilter = "ODD"
        timing = TIMING_HEAD
        delay = Duration.ofMillis(100L)
        interval = Duration.ofMillis(200L)
        randomWindow = Duration.ofMillis(50L)
        sortOrder = 3
        speedMasterUuid = slowMaster.uuid
        rateSpeedMasterUuid = slowMaster.uuid
        // Own tempo (fx-speed plan D3, formatVersion 49) at a non-default tempo, so the round trip sees
        // it. A row the desk writes never holds a master beside it; the masters stay here, dormant, only
        // so the clone test's remap still has a reference to rewrite.
        ownBpm = 96.5
        // Size, direction and runs (effects plan session 1, formatVersion 30), non-default so the
        // round trip sees them.
        amount = 0.6
        direction = "BACKWARD"
        runs = 1
        spread = 0.25
        wings = 2
        segments = 4
        parts = 3
        runUuid = RICH_PROJECT_PULSE_RUN
    }
    // An ad-hoc effect over a selection (formatVersion 34), the shape Record writes for a Local effect
    // started on a marquee.
    DaoCueAdHocFxEntity.new {
        cue = cue1; targetType = FxTargetsRef.Selection.TYPE
        targetKey = FxTargetsRef.Selection(listOf(TargetRef.Group("front-wash"), TargetRef.Fixture("hex-4"))).key
        fxType = "Wave"; family = "intensity"; cycle = 1.0
        blendMode = "OVERRIDE"; order = "CENTRE_OUT"
        parameters = mapOf("shape" to "PULSE", "hold" to "0.5")
        attribute = "dimmer"
        elementMode = "WHOLE"
        sortOrder = 4
    }
    // A step chase as a cue's own FX (fx-settings plan D6, formatVersion 43).
    DaoCueAdHocFxEntity.new {
        cue = cue1; targetType = "group"; targetKey = "front-wash"
        fxType = "ColourCycle"; family = "colour"; cycle = 2.0; cycleUnit = "STEP"
        blendMode = "OVERRIDE"; order = "NORMAL"
        parameters = mapOf("colours" to "#ff0000,#00ff00,#0000ff")
        attribute = "rgbColour"
        spread = 3.0
        spreadUnit = "STEP"
        start = "NEXT_BEAT"
        sortOrder = 5
    }
    // A timed layer over the effects-only look — the shape a timed preset application migrated into,
    // carrying all three timing fields plus both speed-master overrides. A Look layer names no
    // targets (absolute-looks plan D1); the palette layer below carries the field.
    DaoCueLayer.new {
        cue = cue1; look = effectsLook
        targets = emptyList()
        sortOrder = 2
        delay = Duration.ofMillis(250L)
        interval = Duration.ofMillis(500L)
        randomWindow = Duration.ofMillis(125L)
        speedMasterUuid = slowMaster.uuid
        rateSpeedMasterUuid = slowMaster.uuid
    }
    // A layer applying a **template** rather than a look, so the polymorphic referent is exercised
    // on both arms — an export or clone that carried only `look_id` would lose this one silently.
    DaoCueLayer.new {
        cue = cue1; palette = colourPalette
        targets = listOf(CueTargetDto("fixture", "hex-2"))
        sortOrder = 4
        attributeMask = "COLOUR"
    }
    // A second layer exercising every field the first leaves at its default: disabled, masked,
    // non-OVERRIDE blend, partial amount, stomp.
    DaoCueLayer.new {
        cue = cue1; look = boundLook
        targets = emptyList()
        sortOrder = 3
        enabled = false
        attributeMask = "COLOUR"
        blendMode = "MULTIPLY"
        amount = 0.5
        stomp = true
    }
    DaoCueTrigger.new {
        cue = cue1; this.script = script1
        triggerType = TriggerType.ACTIVATION; sortOrder = 0
        delay = Duration.ofMillis(400L)
        interval = Duration.ofMillis(800L)
        randomWindow = Duration.ofMillis(200L)
    }
    val build = DaoCue.new {
        this.project = project; name = "build"
    }
    DaoCueStackEntry.new { stack = stack1; cue = build; ordinal = 2.0 }
    // v63: all loaded tubes, off the default offset, naming no patch and no trigger.
    DaoCueEvent.new { cue = build; patch = null; trigger = null; offset = Duration.ofMillis(2000L) }
    DaoCueAdHocFxEntity.new {
        cue = build; targetType = "fixture"; targetKey = "hex-1"
        fxType = "Wave"; family = "intensity"; attribute = "dimmer"; cycle = 0.5
        blendMode = "OVERRIDE"; order = "NORMAL"; parameters = mapOf("shape" to "PULSE", "hold" to "0.8")
        runUuid = RICH_PROJECT_PULSE_RUN
    }
    // v32 (cue model plan §3.9): show-1's list as the archive now carries it, entry by entry, with
    // every entry shape off its default. A marker in a gap (a midpoint ordinal, P6), an auto number
    // (never exported, P5) beside cue 1's explicit one, and two entries sharing one ordinal — two
    // desks that inserted into the same gap — which play in uuid order.
    DaoCueStackEntry.new {
        stack = stack1; kind = CueStackEntryKind.MARKER.name; label = "house to half"; ordinal = 1.5
    }
    val left = DaoCue.new { this.project = project; name = "left" }
    val right = DaoCue.new { this.project = project; name = "right" }
    DaoCueStackEntry.new { stack = stack1; cue = left; ordinal = 2.5 }
    DaoCueStackEntry.new { stack = stack1; cue = right; ordinal = 2.5 }
    val snap = DaoCue.new { this.project = project; name = "snap" }
    DaoCueStackEntry.new {
        stack = stack1; cue = snap; ordinal = 3.0
        // The auto number a renumber gives it after cue 1's 1.5 and the three unnumbered cues — one a
        // reader derives too, so it is never exported (a held one is: `CueStackEntrySyncTest`).
        cueNumber = "5"; cueNumberAuto = true
        autoAdvance = true
    }
    // A marker entry: a labelled divider, no cue (cue model plan D12).
    DaoCueStackEntry.new {
        stack = stack2; kind = CueStackEntryKind.MARKER.name; label = "finale"; ordinal = 1.0
    }
    // Sharing, which v32 is the first format able to say (cue model plan §3.2, D1, D7): cue 1 is
    // show-2's too — one cue in two stacks, anchored at both places below — and "build" sits in
    // show-2 twice. A cue in no stack is loose; this one is on a busk pad.
    val cue1Act2Entry = DaoCueStackEntry.new { stack = stack2; cue = cue1; ordinal = 2.0 }
    DaoCueStackEntry.new { stack = stack2; cue = build; ordinal = 3.0 }
    DaoCueStackEntry.new { stack = stack2; cue = build; ordinal = 4.0 }
    val looseCue = DaoCue.new { this.project = project; name = "blackout" }

    // separator between the two stacks (replaces the old show MARKER entry); the stacks'
    // sortOrder values above define show order.
    DaoCueStack.new {
        this.project = project; name = "intermission"; label = "intermission"
        loop = false; type = CueStackType.SEPARATOR.name; sortOrder = 1
    }
    // A busk stack (v50): out of the running order, Release at the end, a 3 s release; on Replaces (v51).
    val songStack = DaoCueStack.new {
        this.project = project; name = "song-1"; loop = false
        type = CueStackType.STACK.name; sortOrder = 3
        inRunningOrder = false
        releaseAtEnd = true
        releaseTime = Duration.ofSeconds(3)
        overShow = uk.me.cormack.lighting7.models.CueStackOverShow.REPLACES
    }

    // cue slot
    DaoCueSlot.new {
        this.project = project; page = 1; slotIndex = 1; cue = cue1
    }
    // A Look slot (v10): the bound Look, pressed onto its own fixtures.
    DaoCueSlot.new {
        this.project = project; page = 1; slotIndex = 3; look = boundLook
    }

    // A **busk page** (v10): two rows, a stacked column, a solo bank holding all three kinds, a
    // COLUMN-flow bank, an empty bank, a Running bank, and a record on two pads. Every structural field is
    // off-default (a non-zero page position, a solo bank, a non-WRAP flow, a width other than
    // full) so a copier that drops one is caught rather than passing vacuously.
    val actOne = DaoBuskPage.new {
        this.project = project; name = "act-one"; sortOrder = 2
    }
    val keysColumn = DaoBuskColumn.new {
        page = actOne; row = 0; sortOrder = 0; width = 8
    }
    val keysBank = DaoBuskBank.new {
        column = keysColumn; sortOrder = 0; name = "keys"; solo = true; flow = BuskFlow.WRAP.name
    }
    DaoBuskPad.new { bank = keysBank; sortOrder = 0; palette = colourPalette }
    DaoBuskPad.new { bank = keysBank; sortOrder = 1; look = boundLook }
    val cuePad = DaoBuskPad.new { bank = keysBank; sortOrder = 2; cue = cue1 }
    val sideColumn = DaoBuskColumn.new {
        page = actOne; row = 0; sortOrder = 1; width = 4
    }
    val movesBank = DaoBuskBank.new {
        column = sideColumn; sortOrder = 0; name = "moves"; solo = false; flow = BuskFlow.COLUMN.name
    }
    DaoBuskPad.new { bank = movesBank; sortOrder = 0; palette = positionPalette }
    // A loose cue (no stack) on a pad: held loose when pressed (cue model plan §3.2, D6).
    DaoBuskPad.new { bank = movesBank; sortOrder = 1; cue = looseCue }
    // A stack pad (v52) on the busk stack above (busk-stack plan D9).
    DaoBuskPad.new { bank = movesBank; sortOrder = 2; cueStack = songStack }
    // The arm pad (v65), a desk function (pyro plan D9).
    DaoBuskPad.new { bank = movesBank; sortOrder = 3; deskFunction = BuskDeskFunction.EFFECTS_ARM.name }
    DaoBuskBank.new {
        column = sideColumn; sortOrder = 1; name = "cues"; solo = false; flow = BuskFlow.WRAP.name
    }
    val fxColumn = DaoBuskColumn.new {
        page = actOne; row = 1; sortOrder = 0; width = 12
    }
    val fxBank = DaoBuskBank.new {
        column = fxColumn; sortOrder = 0; name = "fx"; solo = true; flow = BuskFlow.WRAP.name
    }
    DaoBuskPad.new { bank = fxBank; sortOrder = 0; palette = fxPalette }
    DaoBuskPad.new { bank = fxBank; sortOrder = 1; look = effectsLook }
    // The same template on a second pad — one record, two places.
    DaoBuskPad.new { bank = fxBank; sortOrder = 2; palette = colourPalette }
    // A Running bank (v63) showing every live stack, on-page ones included: both fields off-default.
    DaoBuskBank.new {
        column = fxColumn; sortOrder = 1; name = "running"; solo = false; flow = BuskFlow.WRAP.name
        kind = BuskBankKind.RUNNING.name; offPageOnly = false
    }

    // The **busk rig** (v12): two rows, every tile shape — a group tile with a label, a WHOLE
    // fixture tile, a HALVES tile with its split, a PER_CELL tile and a single-cell tile — and
    // every field off-default (a non-zero row position, a non-PIPS mode, a split, a label, an
    // element key, and — on the Bars row — a non-default flow and width) so a copier that drops one
    // is caught rather than passing vacuously.
    val wash = DaoBuskRigRow.new { this.project = project; name = "Wash"; sortOrder = 1 }
    DaoBuskRigTile.new { row = wash; sortOrder = 0; group = groupA; label = "Front" }
    DaoBuskRigTile.new { row = wash; sortOrder = 1; patch = patches[2]; cellMode = BuskRigCellMode.WHOLE.name }
    val bars = DaoBuskRigRow.new { this.project = project; name = "Bars"; sortOrder = 0; flow = "WRAP"; width = 6 }
    DaoBuskRigTile.new { row = bars; sortOrder = 0; patch = bar; cellMode = BuskRigCellMode.HALVES.name; cellSplit = 3 }
    DaoBuskRigTile.new { row = bars; sortOrder = 1; patch = bar; cellMode = BuskRigCellMode.PER_CELL.name }
    DaoBuskRigTile.new { row = bars; sortOrder = 2; patch = bar; elementKey = "bar-1.pixel-3"; cellMode = BuskRigCellMode.WHOLE.name; label = "Pixel 4" }

    // prompt book with an anchor (FK-by-UUID to a cue) and two annotation kinds
    val promptBook = DaoPromptBook.new {
        this.project = project
        scriptHash = RICH_PROJECT_SCRIPT_HASH
        scriptFileName = "act-one.pdf"
        pageCount = 12
        coverPages = 3
    }
    DaoPromptBookAnchor.new {
        this.promptBook = promptBook; entry = cue1Entry
        region = listOf(PromptBookRectDto(page = 0, x = 0.1, y = 0.2, w = 0.8, h = 0.05))
        label = "LX 1"
    }
    // The shared cue's second place gets its own anchor (D4), a line (prompt-book navigation D12).
    DaoPromptBookAnchor.new {
        this.promptBook = promptBook; entry = cue1Act2Entry
        region = listOf(PromptBookRectDto(page = 7, x = 0.1, y = 0.4, w = 0.8, h = 0.0))
        label = "LX 1 (act two)"
    }
    DaoPromptBookAnnotation.new {
        this.promptBook = promptBook; kind = "STRIKETHROUGH"
        region = listOf(PromptBookRectDto(page = 1, x = 0.1, y = 0.5, w = 0.8, h = 0.1))
    }
    DaoPromptBookAnnotation.new {
        this.promptBook = promptBook; kind = "NOTE"
        region = listOf(PromptBookRectDto(page = 2, x = 0.05, y = 0.9, w = 0.4, h = 0.03))
        text = "slow build, watch conductor"; color = "#ffb000"; tone = "warn"
    }
    // Bookmarks: one with a label, one without.
    val actOneBookmark = DaoPromptBookBookmark.new {
        this.promptBook = promptBook; kind = "ACT"; title = "Act One"; label = "I"; page = 3; y = 0.05
    }
    DaoPromptBookBookmark.new {
        this.promptBook = promptBook; kind = "NUMBER"; title = "Opening"; page = 4; y = 0.35
    }

    // parked channels — two on universe 0, one on universe 1, exercises sort + UUID round-trip
    DaoParkedChannel.new {
        this.project = project; universe = 0; channel = 5; value = 128
    }
    DaoParkedChannel.new {
        this.project = project; universe = 0; channel = 12; value = 0
    }
    DaoParkedChannel.new {
        this.project = project; universe = 1; channel = 7; value = 255
    }

    // control surface bindings in the grammar (surface-setup plan session 1): one bank-scoped, one
    // global (null bank), every subject shape, a push part, Hows of On and Replace, a flash at a
    // percentage and a stack's FX amount. Non-default fields throughout: canonical JSON omits
    // defaults, so a field left at its default is invisible to the round-trip and clone tests. Every
    // record is uuid-addressed, which is what the export remapper rewrites and the clone test checks.
    fun bind(controlId: String, binding: Binding, bank: String? = null, part: ControlPart = ControlPart.MAIN, takeover: String? = null, sortOrder: Int) =
        DaoControlSurfaceBinding.new {
            this.project = project
            deviceTypeKey = "xtouch-mini"; this.controlId = controlId; this.bank = bank
            this.part = part.name
            targetType = binding.functionId
            targetPayload = binding.encodePayload()
            takeoverPolicy = takeover
            this.sortOrder = sortOrder
        }
    bind("fader-1", Binding(Does.Level("dimmer"), Subject.Fixture("hex-1")), bank = "bank-a", takeover = "PICKUP", sortOrder = 0)
    bind("fader-3", Binding(Does.Level("rgbColour", ColourAxis.SATURATION), Subject.Group("front-wash")), sortOrder = 30)
    bind("button-13", Binding(Does.Flash("dimmer", percent = 78), Subject.Fixture("hex-1")), sortOrder = 31)
    bind("button-1", Binding(Does.GrandMaster()), sortOrder = 1)
    bind("enc-1", Binding(Does.Level("pan"), Subject.Selection), sortOrder = 2)
    bind("enc-1", Binding(Does.Select, Subject.Group("front-wash")), part = ControlPart.PUSH, sortOrder = 16)
    bind("button-2", Binding(Does.Select, Subject.Group("front-wash"), How.REPLACE), sortOrder = 3)
    bind("button-3", Binding(Does.SelectionStep(SelectionMove.CLEAR)), sortOrder = 4)
    bind("button-4", Binding(Does.Locate, Subject.Selection), sortOrder = 5)
    bind("button-5", Binding(Does.Cue, Subject.Record(RecordKind.CUE, cue1.uuid)), sortOrder = 6)
    // An encoder-page button (midi-surface plan, session 2).
    bind("button-6", Binding(Does.EncoderPage("pan")), sortOrder = 8)
    // A Look on, a palette, a pad and the busk page functions (midi-surface plan, session 4).
    bind("button-7", Binding(Does.Look, Subject.Record(RecordKind.LOOK, boundLook.uuid), How.ON), sortOrder = 9)
    bind("button-8", Binding(Does.Palette(colourPalette.uuid), Subject.Selection), sortOrder = 10)
    bind("button-9", Binding(Does.Pad, Subject.Record(RecordKind.PAD, cuePad.uuid)), sortOrder = 11)
    bind("button-10", Binding(Does.BuskPage(), Subject.Record(RecordKind.PAGE, actOne.uuid)), sortOrder = 12)
    bind("button-11", Binding(Does.BuskPage(1)), sortOrder = 13)
    bind("button-12", Binding(Does.BuskPage(-1)), sortOrder = 14)
    // A stack's FX amount on a fader.
    bind("fader-2", Binding(Does.FxAmount, Subject.Record(RecordKind.STACK, stack1.uuid)), sortOrder = 15)
    // The show's playhead, a sticky level and a button held to fire (busk-surface-mcp plan).
    bind("button-14", Binding(Does.ShowGo, holdToFire = true), sortOrder = 32)
    bind("button-15", Binding(Does.ShowSelect, Subject.Record(RecordKind.STACK, stack2.uuid)), sortOrder = 33)
    bind("button-16", Binding(Does.LevelTo("dimmer", 40), Subject.Group("front-wash")), sortOrder = 34)

    // Surface jobs (v55): groups on Layer A's strips with a gap, wheels
    // on both layers, and a stack's transport naming it by uuid — which the clone remaps.
    fun job(region: String, bank: String?, kind: JobKind, items: List<JobItem?>) = DaoSurfaceJob.new {
        this.project = project
        deviceTypeKey = "x-touch-compact-standard"; this.region = region; this.bank = bank
        this.kind = kind.id; this.items = encodeJobItems(items)
    }
    job("strips", "layer-a", JobKind.GROUPS, listOf(JobItem.Group("front-wash"), null, JobItem.Group("back-wash")))
    job("encoders", null, JobKind.WHEELS, listOf(JobItem.Function(Does.Level("rgbColour", ColourAxis.SATURATION), Subject.Selection), JobItem.Function(Does.FxSpeed, Subject.Selection)))
    job("keys", null, JobKind.TRANSPORT, listOf(JobItem.Record(RecordKind.STACK, stack1.uuid)))

    // Runs (v66, show-time plan D12): a performance to Down with its phases and a scene, and a tech run
    // stopped part way with a stop. Every optional field is set on one of them.
    fun at(text: String): Instant = Instant.parse(text)
    val performance = DaoShowRun.new {
        this.project = project; kind = ShowRunKind.PERFORMANCE
        startedAt = at("2026-12-05T18:55:00Z"); endedAt = at("2026-12-05T21:40:12.250Z"); endedBy = ShowRunEnd.DOWN
        curtainAt = at("2026-12-05T19:30:00Z"); intervalLength = Duration.ofMinutes(20)
        showReport = "Act One ran long: the fly cue held."
    }
    fun mark(run: DaoShowRun, kind: ShowRunMarkKind, startedAt: String, endedAt: String?, init: DaoShowRunMark.() -> Unit = {}) =
        DaoShowRunMark.new {
            this.run = run; this.kind = kind; this.startedAt = at(startedAt); this.endedAt = endedAt?.let(::at); init()
        }
    mark(performance, ShowRunMarkKind.PHASE, "2026-12-05T18:55:00Z", "2026-12-05T19:32:40Z") { phase = ShowPhase.PRE_SHOW; cueNumber = "0.5" }
    mark(performance, ShowRunMarkKind.PHASE, "2026-12-05T19:32:40Z", "2026-12-05T21:40:12.250Z") {
        phase = ShowPhase.ACT; bookmarkUuid = actOneBookmark.uuid; label = "I"; title = "Act One"; cueNumber = "1"
    }
    mark(performance, ShowRunMarkKind.SCENE, "2026-12-05T19:32:40Z", "2026-12-05T20:01:00Z") {
        bookmarkUuid = RICH_PROJECT_SCENE_BOOKMARK; label = "I.1"; title = "The forest"; cueNumber = "1"
    }
    mark(performance, ShowRunMarkKind.PHASE, "2026-12-05T21:40:12.250Z", null) { phase = ShowPhase.DOWN; cueNumber = "99" }
    val tech = DaoShowRun.new {
        this.project = project; kind = ShowRunKind.TECH
        startedAt = at("2026-12-03T14:00:00Z"); endedAt = at("2026-12-03T17:12:00Z"); endedBy = ShowRunEnd.STOPPED
    }
    mark(tech, ShowRunMarkKind.PHASE, "2026-12-03T14:00:00Z", "2026-12-03T17:12:00Z") {
        phase = ShowPhase.ACT; bookmarkUuid = actOneBookmark.uuid; label = "I"; title = "Act One"
    }
    mark(tech, ShowRunMarkKind.STOP, "2026-12-03T15:10:00Z", "2026-12-03T15:45:30Z")

    // Wire up the show playhead to the first stack.
    project.activeStackId = stack1.id.value
    project.id.value
}
