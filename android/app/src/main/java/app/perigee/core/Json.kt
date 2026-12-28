package app.perigee.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** Server answers are read field by field, so a field a newer server adds or drops never breaks a screen. */
typealias J = JsonObject

val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
val EMPTY = JsonObject(emptyMap())

fun J.s(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
fun J.str(key: String, default: String = ""): String = s(key) ?: default
// Read as text first: the library's own readers fail on a text that only begins like a number.
fun J.i(key: String): Int? = s(key)?.let { it.toIntOrNull() ?: it.toDoubleOrNull()?.toInt() }
fun J.int(key: String, default: Int = 0): Int = i(key) ?: default
fun J.l(key: String): Long? = s(key)?.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }
fun J.long(key: String, default: Long = 0): Long = l(key) ?: default
fun J.d(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
fun J.dbl(key: String, default: Double = 0.0): Double = d(key) ?: default
fun J.b(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
fun J.bn(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
fun J.o(key: String): J? = this[key] as? JsonObject
fun J.obj(key: String): J = o(key) ?: EMPTY
fun J.arr(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())
fun J.a(key: String): List<J> = arr(key).filterIsInstance<JsonObject>()
fun J.sl(key: String): List<String> = arr(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
fun J.il(key: String): List<Int> = arr(key).mapNotNull { (it as? JsonPrimitive)?.intOrNull }
fun J.dl(key: String): List<Double> = arr(key).mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }
fun J.has(key: String): Boolean = this[key].let { it != null && it !is JsonNull }

fun JsonElement?.objects(): List<J> = (this as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()
fun JsonElement?.objOrEmpty(): J = this as? JsonObject ?: EMPTY

/** Builds a JSON object from Kotlin values. A null value is sent as null. */
fun jo(vararg pairs: Pair<String, Any?>): J = JsonObject(pairs.associate { it.first to it.second.toJson() })

/** Like [jo], but leaves null values out. The server refuses some fields when they are null. */
fun joSet(vararg pairs: Pair<String, Any?>): J = JsonObject(pairs.filter { it.second != null }.associate { it.first to it.second.toJson() })

fun Any?.toJson(): JsonElement = when (this) {
    null -> JsonNull
    is JsonElement -> this
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    is Map<*, *> -> JsonObject(entries.associate { it.key.toString() to it.value.toJson() })
    is Iterable<*> -> JsonArray(map { it.toJson() })
    is Array<*> -> JsonArray(map { it.toJson() })
    else -> JsonPrimitive(toString())
}

operator fun J.plus(pair: Pair<String, Any?>): J = JsonObject(toMap() + (pair.first to pair.second.toJson()))
fun J.with(vararg pairs: Pair<String, Any?>): J = JsonObject(toMap() + pairs.associate { it.first to it.second.toJson() })
fun J.without(vararg keys: String): J = JsonObject(filterKeys { it !in keys })

fun parseJson(text: String?): JsonElement? = if (text.isNullOrBlank()) null else runCatching { JSON.parseToJsonElement(text) }.getOrNull()
fun parseObj(text: String?): J = parseJson(text) as? JsonObject ?: EMPTY
