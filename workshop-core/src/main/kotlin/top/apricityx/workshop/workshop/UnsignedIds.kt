package top.apricityx.workshop.workshop

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

/**
 * Steam 把 uint64 字段（hcontent_file / publishedfileid / creator …）在 Web API 的 JSON 里
 * 编码成**带引号的十进制字符串**，而且数值可能超过 Kotlin Long 的上限：
 *
 *     "hcontent_file": "14879597377134768462"   // > Long.MAX (9223372036854775807)
 *
 * 如果用 Long 接收，kotlinx 会先按数字解析再报 "Numeric value overflow"；
 * 用 Int 接收则任何 uint64 都会溢出。所以这里统一按字符串接收、再自行转成无符号数。
 *
 * 同时兼容 Steam 偶尔把同一字段写成裸数字的情况（quoted / unquoted 都能吃）。
 */
object ULongFromStringOrNumberSerializer : KSerializer<ULong> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("ULongFromStringOrNumber", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ULong) {
        encoder.encodeString(value.toString())
    }

    override fun deserialize(decoder: Decoder): ULong {
        val raw = (decoder as? JsonDecoder)
            ?.decodeJsonElement()
            ?.let { element -> (element as? JsonPrimitive)?.content }
            ?: decoder.decodeString()
        return raw.trim().toULong()
    }
}
