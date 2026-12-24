package com.circuitlab.data

import com.circuitlab.domain.model.Circuit
import com.circuitlab.domain.model.Component
import com.circuitlab.domain.model.ComponentType
import com.circuitlab.domain.model.Project
import com.circuitlab.domain.model.Wire
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Сохранение схемы в JSON.
 *
 * Используется kotlinx-serialization-json (JsonElement-дерево): ручное
 * сопоставление полей, без кодогенерации — так модель данных остаётся
 * полностью прозрачной и версионируемой.
 */
object CircuitJson {

    private const val FORMAT_VERSION = 1

    fun toJson(project: Project): String {
        val root = buildJsonObject {
            put("version", JsonPrimitive(FORMAT_VERSION))
            put("name", JsonPrimitive(project.name))
            put("updatedAt", JsonPrimitive(project.updatedAt))
            put(
                "circuit",
                buildJsonObject {
                    put(
                        "components",
                        JsonArray(project.circuit.components.map { componentToJson(it) }),
                    )
                    put(
                        "wires",
                        JsonArray(project.circuit.wires.map { wireToJson(it) }),
                    )
                },
            )
        }
        return Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), root)
    }

    /**
     * Разбирает JSON проекта. Бросает [IllegalArgumentException] с понятным
     * сообщением при повреждённом файле.
     */
    fun fromJson(text: String): Project {
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }
            .getOrElse { throw IllegalArgumentException("Файл проекта повреждён") }

        val name = root["name"]?.jsonPrimitive?.contentOrNullSafe()
            ?: throw IllegalArgumentException("В файле нет имени проекта")
        val circuitObj = root["circuit"]?.jsonObject
            ?: throw IllegalArgumentException("В файле нет схемы")

        val components = circuitObj["components"]?.jsonArray?.map { componentFromJson(it) }
            ?: throw IllegalArgumentException("В файле нет компонентов")
        val wires = circuitObj["wires"]?.jsonArray?.map { wireFromJson(it) }
            ?: emptyList()

        val updatedAt = root["updatedAt"]?.jsonPrimitive?.longOrNullSafe()
            ?: System.currentTimeMillis()

        return Project(name = name, circuit = Circuit(components, wires), updatedAt = updatedAt)
    }

    private fun componentToJson(c: Component): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(c.id))
        put("type", JsonPrimitive(c.type.name))
        put("x", JsonPrimitive(c.x))
        put("y", JsonPrimitive(c.y))
        put("rotation", JsonPrimitive(c.rotation))
        put("label", JsonPrimitive(c.label))
        put("value", JsonPrimitive(c.value))
        put("closed", JsonPrimitive(c.closed))
        put("frequency", JsonPrimitive(c.frequency))
        put("position", JsonPrimitive(c.position))
    }

    private fun componentFromJson(el: JsonElement): Component {
        val o = el.jsonObject
        val typeName = o["type"]?.jsonPrimitive?.contentOrNullSafe()
            ?: throw IllegalArgumentException("Компонент без типа")
        val type = try {
            ComponentType.valueOf(typeName)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Неизвестный тип компонента: $typeName")
        }
        return Component(
            id = o["id"]?.jsonPrimitive?.intOrNull
                ?: throw IllegalArgumentException("Компонент без id"),
            type = type,
            x = o["x"]?.jsonPrimitive?.intOrNull ?: 0,
            y = o["y"]?.jsonPrimitive?.intOrNull ?: 0,
            rotation = o["rotation"]?.jsonPrimitive?.intOrNull ?: 0,
            label = o["label"]?.jsonPrimitive?.contentOrNullSafe() ?: type.prefix,
            value = o["value"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
            closed = o["closed"]?.jsonPrimitive?.booleanOrNullSafe() ?: true,
            frequency = o["frequency"]?.jsonPrimitive?.doubleOrNull ?: 50.0,
            position = o["position"]?.jsonPrimitive?.doubleOrNull ?: 0.5,
        )
    }

    private fun wireToJson(w: Wire): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(w.id))
        put("fromComponent", JsonPrimitive(w.fromComponent))
        put("fromPin", JsonPrimitive(w.fromPin))
        put("toComponent", JsonPrimitive(w.toComponent))
        put("toPin", JsonPrimitive(w.toPin))
    }

    private fun wireFromJson(el: JsonElement): Wire {
        val o = el.jsonObject
        return Wire(
            id = o["id"]?.jsonPrimitive?.intOrNull ?: 0,
            fromComponent = o["fromComponent"]?.jsonPrimitive?.intOrNull
                ?: throw IllegalArgumentException("Провод без компонента"),
            fromPin = o["fromPin"]?.jsonPrimitive?.intOrNull ?: 0,
            toComponent = o["toComponent"]?.jsonPrimitive?.intOrNull
                ?: throw IllegalArgumentException("Провод без компонента"),
            toPin = o["toPin"]?.jsonPrimitive?.intOrNull ?: 0,
        )
    }

    private fun JsonPrimitive.contentOrNullSafe(): String? =
        if (this is JsonNull) null else content

    private fun JsonPrimitive.longOrNullSafe(): Long? =
        if (this is JsonNull) null else content.toLongOrNull()

    private fun JsonPrimitive.booleanOrNullSafe(): Boolean? =
        if (this is JsonNull) null else content.toBooleanStrictOrNull()
}
