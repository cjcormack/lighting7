package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObjectBuilder
import uk.me.cormack.lighting7.routes.LookImpactCueDto
import uk.me.cormack.lighting7.routes.LookImpactDto

/** How a tool that writes a Look answers which cues it changed. */

/** An empty list says no cue changes, so it is sent. */
internal val impactJson = Json { encodeDefaults = true; explicitNulls = false }

/** [impact] under `impact`, or nothing where there is none to say. */
internal fun JsonObjectBuilder.putImpact(impact: LookImpactDto?) {
    if (impact != null) put("impact", impactJson.encodeToJsonElement(LookImpactDto.serializer(), impact))
}

internal fun impactSentence(changed: List<LookImpactCueDto>, kept: List<LookImpactCueDto>): String {
    fun cues(count: Int) = if (count == 1) "1 cue" else "$count cues"
    val running = changed.count { it.running }
    return "${cues(changed.size)} using it change${if (changed.size == 1) "s" else ""}" +
        (if (running > 0) " ($running running)" else "") +
        (if (kept.isNotEmpty()) ", ${cues(kept.size)} ${if (kept.size == 1) "keeps what it has" else "keep what they have"}" else "")
}
