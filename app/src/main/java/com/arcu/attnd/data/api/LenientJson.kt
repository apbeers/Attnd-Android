package com.arcu.attnd.data.api

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Keep decoding lenient (iOS `lenient` / `lossyArray`): one wrongly typed value must never fail a whole response. A
 * response that decodes as is takes the fast path; one that doesn't is walked against the DTO's descriptor and every
 * value of the wrong JSON type is dropped (a nullable field or list element becomes null, which the DTO's default and
 * [ApiMapper] then handle), before decoding again. Malformed JSON still fails. Pure JVM code (`LenientJsonTest`).
 */
object LenientJson {

    /** What [decode] did: [repaired] = at least one value of the wrong type was dropped. */
    data class Result<T>(val value: T, val repaired: Boolean, val error: SerializationException?)

    /**
     * Decodes [text] with [json]; on a type error, drops the offending values and decodes again ([Result.repaired]).
     * Throws [SerializationException] / [IllegalArgumentException] only when [text] is not JSON at all.
     */
    fun <T> decode(json: Json, deserializer: DeserializationStrategy<T>, text: String): Result<T> =
        try {
            Result(json.decodeFromString(deserializer, text), repaired = false, error = null)
        } catch (e: SerializationException) {
            // Not logged: the caller logs the repair from Result.error; malformed JSON throws again below.
            val cleaned = sanitize(json.parseToJsonElement(text), deserializer.descriptor)
            Result(json.decodeFromJsonElement(deserializer, cleaned ?: JsonNull), repaired = true, error = e)
        }

    /** [element] with every value that can't be [descriptor]'s type removed; null when [element] itself can't be. */
    @OptIn(ExperimentalSerializationApi::class)
    fun sanitize(element: JsonElement, descriptor: SerialDescriptor): JsonElement? {
        if (element is JsonNull) return element
        return when (val kind = descriptor.kind) {
            // Raw JsonElement fields (context, theme, layout…) take anything; the mappers read them leniently.
            is PolymorphicKind, SerialKind.CONTEXTUAL -> element
            is PrimitiveKind -> (element as? JsonPrimitive)?.takeIf { fits(it, kind) }
            SerialKind.ENUM -> element as? JsonPrimitive
            StructureKind.LIST -> (element as? JsonArray)?.let { array ->
                val item = descriptor.getElementDescriptor(0)
                JsonArray(array.mapNotNull { sanitize(it, item) ?: JsonNull.takeIf { item.isNullable } })
            }
            StructureKind.MAP -> (element as? JsonObject)?.let { obj ->
                val value = descriptor.getElementDescriptor(1)
                JsonObject(obj.mapNotNull { (k, v) -> (sanitize(v, value) ?: JsonNull.takeIf { value.isNullable })?.let { k to it } }.toMap())
            }
            StructureKind.CLASS, StructureKind.OBJECT -> (element as? JsonObject)?.let { obj ->
                JsonObject(
                    obj.mapNotNull { (key, value) ->
                        val index = descriptor.getElementIndex(key)
                        // Unknown keys are left for ignoreUnknownKeys; a bad value is dropped (missing = its default).
                        if (index < 0) key to value else sanitize(value, descriptor.getElementDescriptor(index))?.let { key to it }
                    }.toMap(),
                )
            }
            else -> element
        }
    }

    /** Whether a JSON primitive can be read as [kind] (numbers in strings count, as [ApiJson] is lenient). */
    private fun fits(value: JsonPrimitive, kind: PrimitiveKind): Boolean {
        val text = value.content
        return when (kind) {
            PrimitiveKind.STRING, PrimitiveKind.CHAR -> true
            PrimitiveKind.BOOLEAN -> text.toBooleanStrictOrNull() != null
            PrimitiveKind.INT -> text.toIntOrNull() != null
            PrimitiveKind.LONG -> text.toLongOrNull() != null
            PrimitiveKind.SHORT -> text.toShortOrNull() != null
            PrimitiveKind.BYTE -> text.toByteOrNull() != null
            PrimitiveKind.DOUBLE, PrimitiveKind.FLOAT -> text.toDoubleOrNull() != null
        }
    }
}
