package com.streamvault.data.remote.stremio

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Add-ons are third-party and frequently sloppy. These serializers keep one malformed field or list item from
 * failing a whole catalog, meta or stream response.
 */
private fun JsonElement.lenientText(): String? = when (this) {
    is JsonPrimitive -> if (this is JsonNull) null else content
    is JsonObject -> (this["name"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    else -> null
}

/** Accepts a string, a list of strings, or a list of objects carrying a `name`; bad elements are dropped. */
@OptIn(ExperimentalSerializationApi::class)
internal object StremioLenientStringListSerializer : KSerializer<List<String>?> {
    override val descriptor: SerialDescriptor = ListSerializer(String.serializer()).descriptor

    override fun deserialize(decoder: Decoder): List<String>? {
        val input = decoder as? JsonDecoder ?: throw SerializationException("JSON input required")
        return when (val element = input.decodeJsonElement()) {
            is JsonNull -> null
            is JsonArray -> element.mapNotNull { it.lenientText() }
            is JsonPrimitive -> listOf(element.content)
            is JsonObject -> element.lenientText()?.let(::listOf) ?: emptyList()
        }
    }

    override fun serialize(encoder: Encoder, value: List<String>?) {
        if (value == null) encoder.encodeNull()
        else encoder.encodeSerializableValue(ListSerializer(String.serializer()), value)
    }
}

/** Decodes a JSON array element by element, dropping elements that do not match [element]. */
@OptIn(ExperimentalSerializationApi::class)
internal abstract class StremioElementWiseListSerializer<T : Any>(
    private val element: KSerializer<T>
) : KSerializer<List<T>?> {
    override val descriptor: SerialDescriptor = ListSerializer(element).descriptor

    override fun deserialize(decoder: Decoder): List<T>? {
        val input = decoder as? JsonDecoder ?: throw SerializationException("JSON input required")
        val array = input.decodeJsonElement() as? JsonArray ?: return null
        return array.mapNotNull { item ->
            try {
                input.json.decodeFromJsonElement(element, item)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    override fun serialize(encoder: Encoder, value: List<T>?) {
        if (value == null) encoder.encodeNull()
        else encoder.encodeSerializableValue(ListSerializer(element), value)
    }
}

internal object StremioCatalogListSerializer :
    StremioElementWiseListSerializer<StremioCatalogDto>(StremioCatalogDto.serializer())
internal object StremioMetaPreviewListSerializer :
    StremioElementWiseListSerializer<StremioMetaPreviewDto>(StremioMetaPreviewDto.serializer())
internal object StremioMetaListSerializer :
    StremioElementWiseListSerializer<StremioMetaDto>(StremioMetaDto.serializer())
internal object StremioMetaLinkListSerializer :
    StremioElementWiseListSerializer<StremioMetaLinkDto>(StremioMetaLinkDto.serializer())
internal object StremioVideoListSerializer :
    StremioElementWiseListSerializer<StremioVideoDto>(StremioVideoDto.serializer())
internal object StremioStreamListSerializer :
    StremioElementWiseListSerializer<StremioStreamDto>(StremioStreamDto.serializer())
internal object StremioSubtitleListSerializer :
    StremioElementWiseListSerializer<StremioSubtitleDto>(StremioSubtitleDto.serializer())
internal object StremioDirectoryEntryListSerializer :
    StremioElementWiseListSerializer<StremioDirectoryEntryDto>(StremioDirectoryEntryDto.serializer())
