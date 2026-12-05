package uk.me.cormack.lighting7.fx

import uk.me.cormack.lighting7.models.DEFERRED_TARGET_TYPE
import uk.me.cormack.lighting7.models.TargetRef
import java.util.UUID

/**
 * How many steps a stored built-in step FX runs through, told from its type's frontmatter and its
 * stored parameters with no registry: what [Fx.stepCount] answers for the FX the built-in's factory
 * builds from them. Database step 19 and the importer read it (beat-timing plan D13), and the step runs
 * before the show has compiled any FX.
 *
 * A project's FX definition can declare `stepsFrom`, but its steps cannot be counted without compiling
 * it, and an FX a script registers is not known here, so neither has steps by this count.
 */
internal object StoredSteps {
    /**
     * A built-in step FX: the list parameter its `stepsFrom` names, that parameter's type, its schema, and
     * its `attributeDefaults` by lower-case attribute.
     */
    class Source(
        val parameter: String,
        val type: String,
        val schema: List<ParameterInfo>,
        val attributeDefaults: Map<String, Map<String, String>> = emptyMap(),
    )

    /**
     * A palette as a Palette Steps step reads it ([PaletteSource.paletteStepOf]): whether it holds an FX,
     * and the values of its rows that `loadPaletteSnapshot` keeps (a deferred row, or one naming a fixture
     * or a group).
     */
    class Palette(val holdsFx: Boolean, val rowValues: List<String>) {
        companion object {
            /** [Palette] from its stored rows, each `(targetType, targetKey, value)`. */
            fun of(holdsFx: Boolean, rows: List<Triple<String, String, String>>) = Palette(
                holdsFx,
                rows.filter { (type, key) -> type == DEFERRED_TARGET_TYPE || TargetRef.ofOrNull(type, key) != null }.map { it.third },
            )
        }
    }

    private val builtIns: Map<String, Source> by lazy(::load)

    /** The step source of built-in [fxType] (by id or alias, as the registry matches one), or null for an FX with no steps. */
    fun sourceOf(fxType: String): Source? = builtIns[normalizeFxType(fxType)]

    /**
     * How many steps [parameters] give [source]'s FX on [attribute], filled from its attribute defaults as
     * [FxRegistry.withAttributeDefaults] fills them, a Palette Steps palette read through [palette].
     */
    fun count(source: Source, parameters: Map<String, String>, attribute: String?, palette: (UUID) -> Palette?): Int {
        val defaults = attribute?.let { source.attributeDefaults[it.lowercase()] }.orEmpty()
        val params = TypedParams(parameters + defaults.filterKeys { parameters[it].isNullOrBlank() }, source.schema)
        if (source.type != "paletteList") return params.stepCount(source.parameter)
        return params.raw(source.parameter).split(",").map { it.trim() }.filter { it.isNotEmpty() }.count { entry ->
            val found = parsePaletteColourRefUuid(entry)?.let(palette)
            found != null && !found.holdsFx && found.rowValues.isNotEmpty() && found.rowValues.all { parsePaletteIntent(it) != null }
        }
    }

    private fun load(): Map<String, Source> {
        val loader = StoredSteps::class.java.classLoader
        val index = loader.getResource("fx/index.txt")?.readText() ?: error("fx/index.txt not found")
        val sources = HashMap<String, Source>()
        for (path in index.lines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }) {
            val text = loader.getResource("fx/$path")?.readText() ?: continue
            val metadata = FxFileLoader.parseFxFile(text).first
            val from = metadata.stepsFrom ?: continue
            val schema = metadata.parameters.map(FxFileParameter::toParameterInfo)
            val defaults = metadata.attributeDefaults.mapKeys { it.key.lowercase() }
            val source = Source(from, schema.first { it.name == from }.type, schema, defaults)
            for (name in listOf(metadata.id) + metadata.aliases.orEmpty()) sources[normalizeFxType(name)] = source
        }
        return sources
    }
}
