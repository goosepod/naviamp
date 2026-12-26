package app.naviamp.tools.apiv1diff

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class SpecOperation(
    val method: String,
    val path: String,
    val operationId: String?,
    val stability: String?,
)

data class SpecDiff(
    val addedOperations: List<SpecOperation>,
    val removedOperations: List<SpecOperation>,
    val stabilityChanges: List<Triple<SpecOperation, String?, String?>>,
    val addedFields: Map<String, List<String>>,
    val removedFields: Map<String, List<String>>,
    /** Schema name to (added required fields, removed required fields). */
    val requiredChanges: Map<String, Pair<List<String>, List<String>>>,
    val addedSchemas: List<String> = emptyList(),
    val removedSchemas: List<String> = emptyList(),
    /** Schema name to sorted descriptions of properties whose type, nullability or reference changed. */
    val changedFields: Map<String, List<String>> = emptyMap(),
)

private val httpMethods = listOf("get", "post", "put", "patch", "delete")
private val promotedLevels = setOf("beta", "stable")

val SpecDiff.promotedOperations: List<SpecOperation>
    get() = stabilityChanges.filter { (_, _, new) -> new in promotedLevels }.map { it.first } +
        addedOperations.filter { it.stability in promotedLevels }

fun diffSpecs(old: JsonObject, new: JsonObject): SpecDiff {
    val oldOps = operations(old)
    val newOps = operations(new)
    val added = (newOps.keys - oldOps.keys).sorted().map { newOps.getValue(it) }
    val removed = (oldOps.keys - newOps.keys).sorted().map { oldOps.getValue(it) }
    val stability = (oldOps.keys intersect newOps.keys).sorted().mapNotNull { key ->
        val before = oldOps.getValue(key).stability
        val after = newOps.getValue(key).stability
        if (before != after) Triple(newOps.getValue(key), before, after) else null
    }

    val oldSchemas = schemas(old)
    val newSchemas = schemas(new)
    val addedFields = sortedMapOf<String, List<String>>()
    val removedFields = sortedMapOf<String, List<String>>()
    val requiredChanges = sortedMapOf<String, Pair<List<String>, List<String>>>()
    val changedFields = sortedMapOf<String, List<String>>()
    for (name in (oldSchemas.keys intersect newSchemas.keys).sorted()) {
        val oldProps = propertyNames(oldSchemas.getValue(name))
        val newProps = propertyNames(newSchemas.getValue(name))
        (newProps - oldProps).sorted().takeIf { it.isNotEmpty() }?.let { addedFields[name] = it }
        (oldProps - newProps).sorted().takeIf { it.isNotEmpty() }?.let { removedFields[name] = it }
        val oldRequired = requiredNames(oldSchemas.getValue(name))
        val newRequired = requiredNames(newSchemas.getValue(name))
        val oldDefs = (oldSchemas.getValue(name)["properties"] as? JsonObject).orEmpty()
        val newDefs = (newSchemas.getValue(name)["properties"] as? JsonObject).orEmpty()
        val changed = (oldProps intersect newProps).sorted().mapNotNull { prop ->
            val before = describe(oldDefs[prop])
            val after = describe(newDefs[prop])
            if (before != after) "$name.$prop: $before -> $after" else null
        }
        if (changed.isNotEmpty()) changedFields[name] = changed
        val requiredAdded = (newRequired - oldRequired).sorted()
        val requiredRemoved = (oldRequired - newRequired).sorted()
        if (requiredAdded.isNotEmpty() || requiredRemoved.isNotEmpty()) {
            requiredChanges[name] = requiredAdded to requiredRemoved
        }
    }
    return SpecDiff(
        added, removed, stability, addedFields, removedFields, requiredChanges,
        addedSchemas = (newSchemas.keys - oldSchemas.keys).sorted(),
        removedSchemas = (oldSchemas.keys - newSchemas.keys).sorted(),
        changedFields = changedFields,
    )
}

fun SpecDiff.render(): String {
    val lines = mutableListOf<String>()
    addedOperations.forEach {
        lines += "ADDED operation ${it.label()}" + if (it.stability in promotedLevels) " PROMOTED" else ""
    }
    addedSchemas.forEach { lines += "ADDED schema $it" }
    removedSchemas.forEach { lines += "REMOVED schema $it" }
    removedOperations.forEach { lines += "REMOVED operation ${it.label()}" }
    stabilityChanges.forEach { (op, before, after) ->
        val prefix = if (after in promotedLevels) "PROMOTED" else "STABILITY"
        lines += "$prefix ${op.label()}: ${before ?: "none"} -> ${after ?: "none"}"
    }
    addedFields.forEach { (schema, fields) -> lines += "ADDED fields $schema: ${fields.joinToString()}" }
    removedFields.forEach { (schema, fields) -> lines += "REMOVED fields $schema: ${fields.joinToString()}" }
    requiredChanges.forEach { (schema, change) ->
        if (change.first.isNotEmpty()) lines += "REQUIRED now $schema: ${change.first.joinToString()}"
        if (change.second.isNotEmpty()) lines += "OPTIONAL now $schema: ${change.second.joinToString()}"
    }
    changedFields.values.flatten().forEach { lines += "CHANGED field $it" }
    return if (lines.isEmpty()) "No changes." else lines.joinToString("\n")
}

private fun SpecOperation.label(): String =
    "$method $path" + (operationId?.let { " ($it)" } ?: "") + (stability?.let { " [$it]" } ?: "")

private fun operations(spec: JsonObject): Map<String, SpecOperation> {
    val result = mutableMapOf<String, SpecOperation>()
    val paths = spec["paths"] as? JsonObject ?: return result
    for ((path, item) in paths) {
        val pathItem = item as? JsonObject ?: continue
        for (method in httpMethods) {
            val op = pathItem[method] as? JsonObject ?: continue
            val upper = method.uppercase()
            result["$upper $path"] = SpecOperation(
                method = upper,
                path = path,
                operationId = op.string("operationId"),
                stability = op.string("x-stability-level"),
            )
        }
    }
    return result
}

private fun schemas(spec: JsonObject): Map<String, JsonObject> =
    ((spec["components"] as? JsonObject)?.get("schemas") as? JsonObject)
        ?.mapNotNull { (name, value) -> (value as? JsonObject)?.let { name to it } }
        ?.toMap()
        .orEmpty()

private fun propertyNames(schema: JsonObject): Set<String> =
    (schema["properties"] as? JsonObject)?.keys.orEmpty()

private fun requiredNames(schema: JsonObject): Set<String> =
    (schema["required"] as? JsonArray)?.mapNotNull { it.stringOrNull() }?.toSet().orEmpty()

private fun JsonObject.string(key: String): String? = this[key]?.stringOrNull()

private fun JsonElement.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun describe(property: JsonElement?): String {
    val obj = property as? JsonObject
    val type = obj?.string("type") ?: "-"
    val nullable = (obj?.get("nullable") as? JsonPrimitive)?.content ?: "false"
    val ref = obj?.string("\$ref")
        ?: ((obj?.get("allOf") as? JsonArray)?.firstOrNull() as? JsonObject)?.string("\$ref")
        ?: ((obj?.get("items") as? JsonObject)?.string("\$ref"))
        ?: "-"
    return "type=$type nullable=$nullable ref=$ref"
}
