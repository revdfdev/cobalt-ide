package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

/** One call of the extension host. */
internal class HostCall(val proxy: String, val method: String, private val arguments: List<RpcValue>) {
  val name: String get() = "$proxy.$method"

  fun json(index: Int): JsonElement = arguments.getOrNull(index).json()
  fun textOrNull(index: Int): String? = json(index).takeIf(JsonElement::isJsonPrimitive)?.asString
  fun text(index: Int): String = textOrNull(index) ?: throw ExtensionHostException("The call $name has no text in argument $index")
  fun number(index: Int): Int = json(index).takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: throw ExtensionHostException("The call $name has no number in argument $index")
  fun flag(index: Int): Boolean = json(index).takeIf(JsonElement::isJsonPrimitive)?.asBoolean == true
  fun objectAt(index: Int): JsonObject = json(index) as? JsonObject ?: JsonObject()
  fun list(index: Int): List<JsonElement> = (json(index) as? JsonArray)?.toList().orEmpty()
  fun bytes(index: Int): ByteArray = (arguments.getOrNull(index) as? RpcValue.Buffer)?.bytes ?: throw ExtensionHostException("The call $name has no data in argument $index")
  fun buffersFrom(index: Int): List<ByteArray> = arguments.drop(index).filterIsInstance<RpcValue.Buffer>().map { it.bytes }
}

/** Answers the calls of one area of VS Code. */
internal fun interface CallGroup {
  /** Returns `null` for a call that Cobalt does not support yet. */
  suspend fun handle(call: HostCall): RpcValue?
}
