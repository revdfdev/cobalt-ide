package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

private const val REQUEST_JSON = 1
private const val REQUEST_JSON_CANCELLABLE = 2
private const val REQUEST_MIXED = 3
private const val REQUEST_MIXED_CANCELLABLE = 4
private const val ACKNOWLEDGED = 5
private const val CANCEL = 6
private const val REPLY_EMPTY = 7
private const val REPLY_BUFFER = 8
private const val REPLY_JSON = 9
private const val REPLY_JSON_WITH_BUFFERS = 10
private const val REPLY_ERROR = 11
private const val REPLY_ERROR_EMPTY = 12

private const val ARGUMENT_JSON = 1
private const val ARGUMENT_BUFFER = 2
private const val ARGUMENT_JSON_WITH_BUFFERS = 3
private const val ARGUMENT_UNDEFINED = 4

private const val BUFFER_REFERENCE = "\$\$ref\$\$"
private const val UNDEFINED_REFERENCE = -1

internal sealed interface RpcValue {
  data object Undefined : RpcValue
  data class Json(val element: JsonElement) : RpcValue
  class Buffer(val bytes: ByteArray) : RpcValue

  /** An object `{"$$ref$$": n}` in [element] stands for the buffer `n`. */
  class JsonWithBuffers(val element: JsonElement, val buffers: List<ByteArray>) : RpcValue
}

/** The text that stands for the buffer [index] in a [RpcValue.JsonWithBuffers]. */
internal fun bufferReference(index: Int): JsonObject = JsonObject().apply { addProperty(BUFFER_REFERENCE, index) }

/** The JSON of a value. Buffers do not have one, so their references stay in it. */
internal fun RpcValue?.json(): JsonElement = when (this) {
  is RpcValue.Json -> element
  is RpcValue.JsonWithBuffers -> element
  is RpcValue.Buffer, RpcValue.Undefined, null -> JsonNull.INSTANCE
}

/** One message of the RPC protocol of VS Code (`rpcProtocol.ts`). */
internal sealed interface RpcMessage {
  val requestId: Int

  class Request(
    override val requestId: Int,
    val proxyId: Int,
    val method: String,
    val arguments: List<RpcValue>,
    val isCancellable: Boolean = false,
  ) : RpcMessage

  data class Acknowledged(override val requestId: Int) : RpcMessage
  data class Cancel(override val requestId: Int) : RpcMessage
  class Reply(override val requestId: Int, val value: RpcValue) : RpcMessage
  data class Failure(override val requestId: Int, val error: JsonElement?) : RpcMessage

  fun encode(): ByteArray {
    val bytes = ByteArrayOutputStream()
    val output = DataOutputStream(bytes)
    when (this) {
      is Request -> output.writeRequest(this)
      is Acknowledged -> output.writeHeader(ACKNOWLEDGED, requestId)
      is Cancel -> output.writeHeader(CANCEL, requestId)
      is Reply -> output.writeReply(this)
      is Failure -> if (error == null) output.writeHeader(REPLY_ERROR_EMPTY, requestId)
      else {
        output.writeHeader(REPLY_ERROR, requestId)
        output.writeJson(error)
      }
    }
    return bytes.toByteArray()
  }

  companion object {
    fun decode(bytes: ByteArray): RpcMessage {
      val input = DataInputStream(ByteArrayInputStream(bytes))
      val type = input.readUnsignedByte()
      val requestId = input.readInt()
      return when (type) {
        REQUEST_JSON, REQUEST_JSON_CANCELLABLE, REQUEST_MIXED, REQUEST_MIXED_CANCELLABLE -> {
          val proxyId = input.readUnsignedByte()
          val method = String(input.readExactly(input.readUnsignedByte()), Charsets.UTF_8)
          val isJson = type == REQUEST_JSON || type == REQUEST_JSON_CANCELLABLE
          val arguments = if (isJson) input.readJson().asJsonArray.map(RpcValue::Json) else input.readMixedArguments()
          Request(requestId, proxyId, method, arguments, type == REQUEST_JSON_CANCELLABLE || type == REQUEST_MIXED_CANCELLABLE)
        }
        ACKNOWLEDGED -> Acknowledged(requestId)
        CANCEL -> Cancel(requestId)
        REPLY_EMPTY -> Reply(requestId, RpcValue.Undefined)
        REPLY_BUFFER -> Reply(requestId, RpcValue.Buffer(input.readBlock()))
        REPLY_JSON -> Reply(requestId, RpcValue.Json(input.readJson()))
        REPLY_JSON_WITH_BUFFERS -> Reply(requestId, input.readJsonWithBuffers())
        REPLY_ERROR -> Failure(requestId, input.readJson())
        REPLY_ERROR_EMPTY -> Failure(requestId, null)
        else -> throw IOException("The extension host sent a message of the unknown type $type")
      }
    }
  }
}

private fun DataOutputStream.writeHeader(type: Int, requestId: Int) {
  writeByte(type)
  writeInt(requestId)
}

private fun DataOutputStream.writeRequest(request: RpcMessage.Request) {
  val isMixed = request.arguments.any { it !is RpcValue.Json }
  val type = when {
    isMixed -> if (request.isCancellable) REQUEST_MIXED_CANCELLABLE else REQUEST_MIXED
    else -> if (request.isCancellable) REQUEST_JSON_CANCELLABLE else REQUEST_JSON
  }
  writeHeader(type, request.requestId)
  writeByte(request.proxyId)
  val method = request.method.toByteArray()
  writeByte(method.size)
  write(method)
  if (!isMixed) {
    writeJson(JsonArray().apply { request.arguments.forEach { add(it.json()) } })
    return
  }
  writeByte(request.arguments.size)
  for (argument in request.arguments) {
    when (argument) {
      is RpcValue.Json -> {
        writeByte(ARGUMENT_JSON)
        writeJson(argument.element)
      }
      is RpcValue.Buffer -> {
        writeByte(ARGUMENT_BUFFER)
        writeBlock(argument.bytes)
      }
      is RpcValue.JsonWithBuffers -> {
        writeByte(ARGUMENT_JSON_WITH_BUFFERS)
        writeJsonWithBuffers(argument)
      }
      RpcValue.Undefined -> writeByte(ARGUMENT_UNDEFINED)
    }
  }
}

private fun DataOutputStream.writeReply(reply: RpcMessage.Reply) {
  when (val value = reply.value) {
    RpcValue.Undefined -> writeHeader(REPLY_EMPTY, reply.requestId)
    is RpcValue.Buffer -> {
      writeHeader(REPLY_BUFFER, reply.requestId)
      writeBlock(value.bytes)
    }
    is RpcValue.Json -> {
      writeHeader(REPLY_JSON, reply.requestId)
      writeJson(value.element)
    }
    is RpcValue.JsonWithBuffers -> {
      writeHeader(REPLY_JSON_WITH_BUFFERS, reply.requestId)
      writeJsonWithBuffers(value)
    }
  }
}

private fun DataOutputStream.writeBlock(bytes: ByteArray) {
  writeInt(bytes.size)
  write(bytes)
}

private fun DataOutputStream.writeJson(element: JsonElement) = writeBlock(element.toString().toByteArray())

private fun DataOutputStream.writeJsonWithBuffers(value: RpcValue.JsonWithBuffers) {
  writeInt(value.buffers.size)
  writeJson(value.element)
  value.buffers.forEach { writeBlock(it) }
}

private fun DataInputStream.readExactly(length: Int): ByteArray {
  if (length !in 0..available()) throw IOException("The extension host sent an incomplete message")
  return readNBytes(length)
}

private fun DataInputStream.readBlock(): ByteArray = readExactly(readInt())

private fun DataInputStream.readJson(): JsonElement = try {
  JsonParser.parseString(String(readBlock(), Charsets.UTF_8))
}
catch (e: JsonParseException) {
  throw IOException("The extension host sent a message that is not JSON", e)
}

private fun DataInputStream.readJsonWithBuffers(): RpcValue.JsonWithBuffers {
  val count = readInt()
  if (count !in 0..available()) throw IOException("The extension host sent an incomplete message")
  val element = withoutUndefined(readJson())
  return RpcValue.JsonWithBuffers(element, List(count) { readBlock() })
}

private fun DataInputStream.readMixedArguments(): List<RpcValue> = List(readUnsignedByte()) {
  when (val type = readUnsignedByte()) {
    ARGUMENT_JSON -> RpcValue.Json(readJson())
    ARGUMENT_BUFFER -> RpcValue.Buffer(readBlock())
    ARGUMENT_JSON_WITH_BUFFERS -> readJsonWithBuffers()
    ARGUMENT_UNDEFINED -> RpcValue.Undefined
    else -> throw IOException("The extension host sent an argument of the unknown type $type")
  }
}

/** VS Code writes `undefined` as `{"$$ref$$": -1}`. An object loses the key, and an array gets `null`. */
private fun withoutUndefined(element: JsonElement): JsonElement = when (element) {
  is JsonObject -> JsonObject().apply {
    for ((key, value) in element.entrySet()) {
      if (!isUndefined(value)) add(key, withoutUndefined(value))
    }
  }
  is JsonArray -> JsonArray().apply {
    for (value in element) add(if (isUndefined(value)) JsonNull.INSTANCE else withoutUndefined(value))
  }
  else -> element
}

private fun isUndefined(element: JsonElement): Boolean {
  val reference = (element as? JsonObject)?.get(BUFFER_REFERENCE)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
  return reference?.asInt == UNDEFINED_REFERENCE
}
