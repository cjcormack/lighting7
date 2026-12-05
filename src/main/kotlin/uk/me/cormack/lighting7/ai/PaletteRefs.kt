package uk.me.cormack.lighting7.ai

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import uk.me.cormack.lighting7.models.DaoPalette
import uk.me.cormack.lighting7.models.DaoPalettes
import uk.me.cormack.lighting7.models.DaoProject
import java.util.UUID

/**
 * A palette as a tool argument names it (busk-surface-mcp plan D1): the integer id `describe_rig`
 * lists, or the `pal:{uuid}` it lists beside it, so the reference a Look value or an FX parameter
 * carries names the same palette to every tool.
 */
internal sealed interface PaletteRef {
    data class ById(val id: Int) : PaletteRef

    data class ByUuid(val uuid: UUID) : PaletteRef

    companion object {
        const val SPELLINGS = "a palette id or 'pal:{uuid}'"

        /** [element] read as a palette, or a failure naming [at]; null [element] is null. */
        fun parse(element: JsonElement?, at: String): Result<PaletteRef?> {
            if (element == null || element is JsonNull) return Result.success(null)
            val primitive = element as? JsonPrimitive ?: return failure(at)
            if (!primitive.isString) return primitive.intOrNull?.let { Result.success(ById(it)) } ?: failure(at)
            val text = primitive.content.trim()
            text.toIntOrNull()?.let { return Result.success(ById(it)) }
            val uuid = runCatching { UUID.fromString(text.removePrefix("pal:")) }.getOrNull() ?: return failure(at)
            return Result.success(ByUuid(uuid))
        }

        private fun failure(at: String): Result<PaletteRef?> =
            Result.failure(IllegalArgumentException("$at must be $SPELLINGS"))
    }
}

/** [ref]'s palette in [project], or null. Must be called inside a transaction. */
internal fun PaletteRef.find(project: DaoProject): DaoPalette? = when (this) {
    is PaletteRef.ById -> DaoPalette.findById(id)?.takeIf { it.project.id == project.id }
    is PaletteRef.ByUuid -> DaoPalette.find { (DaoPalettes.project eq project.id) and (DaoPalettes.uuid eq uuid) }.firstOrNull()
}

/** How a refusal names [this] palette: as the caller spelt it. */
internal val PaletteRef.spelt: String
    get() = when (this) {
        is PaletteRef.ById -> id.toString()
        is PaletteRef.ByUuid -> "pal:$uuid"
    }

/** The schema of an argument [PaletteRef.parse] reads. */
internal fun paletteRefSchema(description: String): JsonObject = buildJsonObject {
    put("type", buildJsonArray { add("integer"); add("string") })
    put("description", description)
}
