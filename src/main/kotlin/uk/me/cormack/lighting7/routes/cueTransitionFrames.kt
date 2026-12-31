package uk.me.cormack.lighting7.routes

import io.ktor.http.HttpStatusCode
import io.ktor.resources.Resource
import io.ktor.server.resources.get
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.dmx.EasingCurve
import uk.me.cormack.lighting7.fixture.GroupableFixture
import uk.me.cormack.lighting7.fx.AttributeChannelWriter
import uk.me.cormack.lighting7.fx.CookedCues
import uk.me.cormack.lighting7.fx.CueAssignmentResolver
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.Assignment
import uk.me.cormack.lighting7.fx.CueAssignmentResolver.AttributeValue
import uk.me.cormack.lighting7.fx.CueFades
import uk.me.cormack.lighting7.fx.CueHold
import uk.me.cormack.lighting7.fx.FxOutput
import uk.me.cormack.lighting7.fx.LevelFx
import uk.me.cormack.lighting7.fx.TransitionPlan
import uk.me.cormack.lighting7.fx.cueDerivedPriority
import uk.me.cormack.lighting7.fx.lights
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.models.moveInDarkSettings
import uk.me.cormack.lighting7.show.Show
import uk.me.cormack.lighting7.state.State
import java.util.Base64

/**
 * What the stage shows at each moment of a GO, with nothing published: the preview of `cuePreview.kt` run at
 * instants of the transition, over the rows, fades and plan the GO would use. A channel only the cue it leaves
 * sets falls to its rest at the end, as it does on stage.
 *
 * It has the preview's limits: the cue layer alone, with no FX drawn.
 */
internal fun Route.routeApiRestCueTransitionFrames(state: State) {
    get<CueTransitionFramesResource> { resource ->
        withCurrentProject(state, resource.parent.parent.projectId, "Cannot preview - not current project") { project ->
            val show = state.show
            val run = transaction(state.database) { runOf(state, show, project, resource.parent.stackId, resource.entryId, resource.fromEntryId) }
            if (run == null) call.respond(HttpStatusCode.NotFound, ErrorResponse("Cue stack or entry not found"))
            else call.respond(framesOf(state, show, run))
        }
    }
}

/** Frames are at least this far apart, about a tick of the crossfade. */
private const val FRAME_MS = 16L
private const val MAX_FRAMES = 121

/** Stands for the rows Move in dark has in place before the GO, which no fade moves. */
private const val IN_PLACE_CUE_ID = Int.MIN_VALUE

/** One cue's fade over the transition. */
private class Mover(val cueId: Int, val leaves: Boolean)

/** A transition ready to be composed at any instant. */
private class TransitionRun(
    val stackId: Int,
    val entryId: Int,
    val cueId: Int,
    val fromEntryId: Int?,
    val fromCueId: Int?,
    val lengthMs: Long,
    val curve: EasingCurve,
    val plan: TransitionPlan?,
    val movers: List<Mover>,
    val during: List<Assignment>,
    /** The rows once the cue it leaves has gone. */
    val landed: List<Assignment>,
    val levelFx: LevelFx,
)

/** Must run inside a transaction. */
private fun runOf(state: State, show: Show, project: DaoProject, stackId: Int, entryId: Int, fromEntryId: Int?): TransitionRun? {
    val ends = transitionEndsOf(project, stackId, entryId, fromEntryId) ?: return null
    val holds = show.cueStackManager.holds
    val to = ends.to.cue!!
    val from = ends.from?.cue
    val toId = to.id.value
    val fromId = from?.id?.value
    val cooked = CookedCues(state, setOfNotNull(fromId, toId), ends.stack.moveInDarkSettings)
    val fx = cooked.fxChange(fromId, toId)
    val change = cooked.change(fromId, toId, fx)
    val fadeMs = to.fadeDuration?.toMillis() ?: 0L
    val curve = EasingCurve.ofStored(to.fadeCurve)

    val toPriority = cueDerivedPriority(placedAtGo(holds, to, ends.to), holds.ranks)
    val fromPriority = if (from == null) 0 else cueDerivedPriority(placedAtGo(holds, from, ends.from), holds.ranks)
    fun groupOf(cueId: Int): Int? = if (ends.stack.replacesShow) stackId else holds.snapshot().firstOrNull { it.cueId == cueId }?.replaceGroup
    fun rowsOf(cueId: Int, rows: List<Assignment>, priority: Int): List<Assignment> =
        groupOf(cueId).let { group -> rows.map { it.copy(priority = priority, replaceGroup = group ?: it.replaceGroup) } }

    // A cue something else holds is up before the GO and after it.
    fun isHeldElsewhere(cueId: Int) = holds.holdsOf(cueId).any { it !is CueHold.Stack || it.stackId != stackId }
    val leavingId = fromId?.takeIf { it != toId && !isHeldElsewhere(it) }
    val arrives = fromId != toId && !isHeldElsewhere(toId)

    val retained = rowsStaying(show, holds.cuesHeldOnlyBy(stackId) + setOfNotNull(toId, leavingId))
    val incoming = rowsOf(toId, change.incoming, toPriority)
    val outgoing = if (leavingId == null) emptyList() else rowsOf(leavingId, change.outgoing, fromPriority)
    // What the GO finds: a cue that is up already, or stays, moves nothing, and nor do its effects.
    val met = TransitionPlan.Change(
        outgoing = outgoing,
        incoming = incoming,
        beside = retained,
        arrives = arrives,
        arrivingFx = if (arrives) change.arrivingFx else emptyList(),
        leavingFx = if (leavingId == null) emptyList() else change.leavingFx,
        landed = change.landed,
    )
    val plan = TransitionPlan.compile(to.transition, fadeMs, curve, met, TransitionPlan.Rig.of(show.fixtures), cooked.data.getValue(toId).transitionSeed)

    val inPlace = if (arrives) change.landed else emptySet()
    fun isInPlace(row: Assignment) = (row.targetKey to row.attribute) in inPlace
    return TransitionRun(
        stackId = stackId,
        entryId = entryId,
        cueId = toId,
        fromEntryId = ends.from?.id?.value,
        fromCueId = fromId,
        lengthMs = plan?.lengthMs ?: fadeMs,
        curve = curve,
        plan = plan,
        movers = listOfNotNull(leavingId?.let { Mover(it, leaves = true) }, Mover(toId, leaves = false).takeIf { arrives }),
        during = retained + outgoing.filterNot(::isInPlace) + incoming.map { if (isInPlace(it)) it.copy(cueId = IN_PLACE_CUE_ID) else it },
        landed = retained + incoming,
        levelFx = fx.lights(show.fxEngine, fromId, toId, fromPriority, toPriority),
    )
}

private fun framesOf(state: State, show: Show, run: TransitionRun): TransitionFramesDto {
    val count = if (run.lengthMs <= 0) 1 else (run.lengthMs / FRAME_MS + 1).coerceIn(2, MAX_FRAMES.toLong()).toInt()
    val writer = StageWriter(show, (run.during + run.landed).groupBy({ it.targetKey }, { it.attribute }).mapValues { (_, attributes) -> attributes.toSet() })
    val frames = instantsOf(run, count).map { values -> writer.channelsOf(values) }

    val channels = frames.last().keys.sortedWith(compareBy({ it.first }, { it.second }))
    val (moving, still) = channels.partition { key -> frames.any { it[key] != frames.last()[key] } }
    val bytes = ByteArray(moving.size * count)
    frames.forEachIndexed { at, frame -> moving.forEachIndexed { i, key -> bytes[at * moving.size + i] = frame.getValue(key).toByte() } }
    return TransitionFramesDto(
        stackId = run.stackId,
        entryId = run.entryId,
        fromEntryId = run.fromEntryId,
        lengthMs = run.lengthMs,
        frameCount = count,
        still = still.map { (universe, channel) -> PreviewChannel(universe, channel, frames.last().getValue(universe to channel)) },
        moving = moving.map { (universe, channel) -> FrameChannelDto(universe, channel) },
        levels = Base64.getEncoder().encodeToString(bytes),
        scenery = state.sceneryService.previewTransition(run.stackId, run.fromEntryId, run.fromCueId, run.entryId, run.cueId).map { it.toDto() },
    )
}

/** What the cue layer composes to at each of [count] instants, evenly over [run], the last with the cue it leaves gone. */
private fun instantsOf(run: TransitionRun, count: Int): Sequence<Map<String, Map<String, AttributeValue>>> = sequence {
    val resolver = CueAssignmentResolver()
    if (count > 1) {
        val cook = resolver.cook(run.during)
        val fades = CueFades()
        run.movers.filterNot { it.leaves }.forEach { fades.put(it.cueId, 0.0) }
        run.plan?.let(fades::install)
        for (at in 0 until count - 1) {
            val elapsedMs = run.lengthMs * at / (count - 1)
            val eased = run.curve.apply(elapsedMs.toDouble() / run.lengthMs)
            val frame = run.plan?.at(elapsedMs)
            fades.advance(run.movers.map { CueFades.Move(it.cueId, it.leaves, if (it.leaves) 1.0 - eased else eased, progress = eased, frame = frame) })
            yield(resolver.compose(cook, fades.weights(run.levelFx)))
        }
    }
    yield(resolver.resolveIndexed(run.landed))
}

/**
 * Turns composed values into subnet 0's channels, one instant after another. An attribute of [attributes], by head,
 * that an instant leaves unset is at its rest there.
 */
private class StageWriter(private val show: Show, private val attributes: Map<String, Set<String>>) {
    private val fixtures: Map<String, GroupableFixture> = attributes.keys.mapNotNull { key ->
        runCatching { show.fixtures.untypedGroupableFixture(key) }.getOrNull()?.let { key to it }
    }.toMap()

    private val rests = HashMap<Pair<String, String>, List<Pair<Pair<Int, Int>, UByte>>>()
    private val before = HashMap<String, Map<String, AttributeValue>>()
    private val channels = HashMap<String, Map<Pair<Int, Int>, UByte>>()

    fun channelsOf(values: Map<String, Map<String, AttributeValue>>): Map<Pair<Int, Int>, UByte> {
        for ((key, fixture) in fixtures) {
            val now = values[key].orEmpty()
            if (key in channels && before[key] == now) continue
            before[key] = now
            channels[key] = buildMap {
                for (attribute in attributes.getValue(key)) if (attribute !in now) putAll(restOf(key, fixture, attribute))
                for ((attribute, value) in now) putAll(writesOf(fixture, attribute, value))
            }
        }
        return HashMap<Pair<Int, Int>, UByte>().apply { channels.values.forEach(::putAll) }
    }

    private fun restOf(key: String, fixture: GroupableFixture, attribute: String) = rests.getOrPut(key to attribute) {
        val target = show.fxEngine.cascade.inferTargetForAttribute(fixture, CueAssignmentResolver.Key.fixture(key, attribute)) ?: return@getOrPut emptyList()
        val value = when (val rest = target.baselineFallback(fixture)) {
            is FxOutput.Slider -> AttributeValue.Slider(rest.value)
            is FxOutput.Colour -> AttributeValue.Colour(rest.color)
            is FxOutput.Position -> AttributeValue.Position(rest.pan, rest.tilt)
            else -> return@getOrPut emptyList()
        }
        writesOf(fixture, attribute, value)
    }

    private fun writesOf(fixture: GroupableFixture, attribute: String, value: AttributeValue) =
        AttributeChannelWriter.resolve(fixture, attribute, value).filter { it.universe.subnet == 0 }
            .map { (it.universe.universe to it.channel) to it.value }
}

@Resource("/transition/frames")
internal data class CueTransitionFramesResource(val parent: ProjectCueStackResource, val entryId: Int, val fromEntryId: Int? = null)

/** `GET …/cue-stacks/{sid}/transition/frames`: evenly spaced over [lengthMs], the first at the GO and the last at its end. */
@Serializable
internal data class TransitionFramesDto(
    val stackId: Int,
    val entryId: Int,
    /** The entry it goes from; null from nothing. */
    val fromEntryId: Int?,
    val lengthMs: Long,
    val frameCount: Int,
    /** The channels a cue sets that hold one level throughout. */
    val still: List<PreviewChannel>,
    val moving: List<FrameChannelDto>,
    /** Base64: a frame after another, each a byte for each of [moving] in its order. */
    val levels: String,
    /** The whole stage's, each moving from the GO over its own time. */
    val scenery: List<PreviewSceneryDto>,
)

@Serializable
internal data class FrameChannelDto(val universe: Int, val channel: Int)
