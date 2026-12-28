package app.john.clinical.model

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun observationId() = UUID.randomUUID().toString()

enum class ValueKind(val label: String) {
    INTEGER("Ціле"), DECIMAL("Десяткове"), BOOLEAN("Так / ні"), ENUM("Один варіант"),
    MULTI("Кілька варіантів"), ORDINAL("Шкала"), TEXT("Текст"), DURATION("Тривалість"), COMPOSITE("Складений");

    val numeric get() = this == INTEGER || this == DECIMAL || this == DURATION
    val choices get() = this == ENUM || this == MULTI || this == ORDINAL
}

enum class TemporalBehavior(val label: String) {
    MEASUREMENT("Вимірювання"), STATE("Стан на момент"), EVENT("Подія"), ACCUMULATION("Внесок"),
    INTERVAL("Інтервал"), ATTRIBUTE("Властивість")
}

@Serializable
data class ParameterOption(
    val name: String, val code: String = "", val description: String = "", val id: String = observationId(),
    val aliases: List<String>? = null,
)

@Serializable
data class Component(val version: String, val required: Boolean = true, val key: String? = null)

@Serializable
data class Parameter(
    val name: String,
    val kind: ValueKind,
    val unit: String = "",
    val behavior: TemporalBehavior = TemporalBehavior.MEASUREMENT,
    val shortName: String = "",
    val category: String = "",
    val options: List<ParameterOption> = emptyList(),
    val allowOther: Boolean = false,
    val parts: List<Component> = emptyList(),
    val yes: String = "Так",
    val no: String = "Ні",
    val id: String = observationId(),
    val version: String = observationId(),
    val recognition: RecognitionRules? = null,
) {
    val caption get() = shortName.ifBlank { name } + if (unit.isBlank()) "" else " · $unit"
}

@Serializable
data class ObservationSet(
    val name: String, val parameters: List<String>, val description: String = "",
    val pinned: Boolean = false, val id: String = observationId(),
)

@Serializable
data class ParameterCatalog(
    val definitions: List<Parameter> = emptyList(),
    val archived: Set<String> = emptySet(),
    val pinned: Set<String> = emptySet(),
    val contexts: List<String> = emptyList(),
    val presets: List<ObservationSet> = emptyList(),
) {
    @delegate:kotlin.jvm.Transient
    val versions by lazy { definitions.associateBy { it.version } }
    @delegate:kotlin.jvm.Transient
    internal val recognizer by lazy { ObservationRecognizer(this) }
    @delegate:kotlin.jvm.Transient
    val latest by lazy { definitions.associateBy { it.id } }
    fun number(parameter: Parameter) = definitions.filter { it.id == parameter.id }.indexOf(parameter) + 1

    fun available(p: Parameter): Boolean = p.id !in archived && p.parts.none { versions[it.version]?.id in archived }

    fun resolve(ids: List<String>): List<String> {
        val byId = latest
        return ids.map { id ->
            val p = requireNotNull(byId[id])
            require(available(p)) { "У складі є архівований параметр. Відредагуйте набір або відновіть параметр." }
            p.version
        }
    }

    fun save(p: Parameter): ParameterCatalog {
        val previous = latest[p.id]
        if (previous == p) return this
        val next = if (previous == null) p else p.copy(version = observationId())
        return copy(definitions = definitions + next).also { it.validate() }
    }

    fun save(set: ObservationSet) = copy(presets = presets.filterNot { it.id == set.id } + set)
        .also { it.validate() }

    fun validate() {
        val seen = mutableMapOf<String, Parameter>()
        for (p in definitions) {
            require(p.name.isNotBlank() && p.id.isNotBlank() && p.version.isNotBlank() && p.version !in seen) {
                "Потрібні назва й унікальна версія"
            }
            require(p.kind != ValueKind.BOOLEAN || (p.yes.isNotBlank() && p.no.isNotBlank() && p.yes != p.no)) {
                "Вкажіть два різні підписи"
            }
            require(p.kind != ValueKind.DURATION || p.unit.isNotBlank()) { "Вкажіть одиницю тривалості" }
            require(p.behavior != TemporalBehavior.ACCUMULATION || p.kind.numeric) { "Для внеску потрібне число" }
            require(p.kind.choices == p.options.isNotEmpty() && p.options.all { it.id.isNotBlank() && it.name.isNotBlank() } &&
                p.options.distinctBy { it.id }.size == p.options.size) { "Заповніть варіанти" }
            require(!p.allowOther || p.kind == ValueKind.ENUM || p.kind == ValueKind.MULTI)
            require((p.kind == ValueKind.COMPOSITE) == p.parts.isNotEmpty()) { "Оберіть компоненти" }
            val children = p.parts.map { seen.getValue(it.version) }
            require(children.distinctBy { it.id }.size == children.size &&
                children.all { it.id != p.id && it.kind != ValueKind.COMPOSITE }) { "Перевірте компоненти" }
            p.compileRules(seen)
            seen[p.version] = p
        }
        val ids = latest.keys
        require(ids.containsAll(pinned + archived))
        require(contexts.distinct().size == contexts.size && contexts.none { it.isBlank() })
        require(presets.distinctBy { it.id }.size == presets.size)
        for (set in presets) require(set.name.isNotBlank() && set.id.isNotBlank() && set.parameters.isNotEmpty() &&
            ids.containsAll(set.parameters) && set.parameters.distinct().size == set.parameters.size) {
            "Заповніть назву й оберіть параметри"
        }
    }

    // Configuration has its own codec. Never serialize a workspace for dictionary exchange.
    fun exportConfig() = Json.encodeToString(serializer(), this)

    fun mergeConfig(text: String): ParameterCatalog {
        val incoming = Json.decodeFromString(serializer(), text).also { it.validate() }
        val known = versions
        val ids = latest.keys
        require(incoming.definitions.all { it.id !in ids || known[it.version] == it } &&
            incoming.presets.none { set -> presets.any { it.id == set.id && it != set } }) {
            "Конфлікт версій словника"
        }
        return copy(
            definitions = definitions + incoming.definitions.filter { it.id !in ids },
            contexts = (contexts + incoming.contexts).distinct(),
            archived = archived + (incoming.archived - ids),
            pinned = pinned + incoming.pinned,
            presets = (presets + incoming.presets).distinctBy { it.id },
        ).also { it.validate() }
    }
}
