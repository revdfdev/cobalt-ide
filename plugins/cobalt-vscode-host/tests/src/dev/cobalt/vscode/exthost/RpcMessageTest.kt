package dev.cobalt.vscode.exthost

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException

internal class RpcMessageTest {
  @Test
  fun `a request has the byte layout of VS Code`() {
    val bytes = RpcMessage.Request(1, 9, "\$m", listOf(json("42"))).encode()
    assertThat(bytes).isEqualTo(byteArrayOf(1, 0, 0, 0, 1, 9, 2) + "\$m".toByteArray() + byteArrayOf(0, 0, 0, 4) + "[42]".toByteArray())
  }

  @Test
  fun `each kind of message is the same after encoding and decoding`() {
    val buffers = RpcValue.JsonWithBuffers(JsonParser.parseString("""[{"${'$'}${'$'}ref${'$'}${'$'}":0}]"""), listOf(byteArrayOf(9, 9)))
    val messages = listOf(
      RpcMessage.Request(1, 9, "\$text", listOf(json("""{"a":[1,"ż",null]}"""))),
      RpcMessage.Request(2, 3, "\$mixed", listOf(RpcValue.Undefined, RpcValue.Buffer(byteArrayOf(1, 2)), buffers, json("true")), isCancellable = true),
      RpcMessage.Acknowledged(3),
      RpcMessage.Cancel(4),
      RpcMessage.Reply(5, RpcValue.Undefined),
      RpcMessage.Reply(6, RpcValue.Buffer(byteArrayOf(0, -1))),
      RpcMessage.Reply(7, json("[]")),
      RpcMessage.Reply(8, buffers),
      RpcMessage.Failure(9, JsonParser.parseString("""{"message":"boom"}""")),
      RpcMessage.Failure(10, null),
    )
    for (message in messages) {
      assertThat(RpcMessage.decode(message.encode())).usingRecursiveComparison().isEqualTo(message)
    }
  }

  @Test
  fun `an undefined value in an object removes the key`() {
    val sent = """{"old":{"${'$'}${'$'}ref${'$'}${'$'}":-1},"new":{"path":"/a"},"list":[{"${'$'}${'$'}ref${'$'}${'$'}":-1},{"${'$'}${'$'}ref${'$'}${'$'}":0}]}"""
    val request = RpcMessage.Request(1, 2, "\$m", listOf(RpcValue.JsonWithBuffers(JsonParser.parseString(sent), listOf(byteArrayOf(1)))))
    val received = RpcMessage.decode(request.encode()) as RpcMessage.Request
    assertThat(received.arguments.single().json().toString()).isEqualTo("""{"new":{"path":"/a"},"list":[null,{"${'$'}${'$'}ref${'$'}${'$'}":0}]}""")
  }

  @Test
  fun `an incomplete message is an error`() {
    val bytes = RpcMessage.Reply(1, json("[1,2,3]")).encode()
    assertThatThrownBy { RpcMessage.decode(bytes.copyOf(bytes.size - 2)) }.isInstanceOf(IOException::class.java)
  }

  @Test
  fun `the reader stays in step after a frame of an unknown type`() {
    val unknown = byteArrayOf(4, 0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 1, 7)
    val regular = ProtocolFrame(ProtocolFrame.REGULAR, 9, 3, "ok".toByteArray()).encode().array()
    val input = DataInputStream(ByteArrayInputStream(unknown + regular))
    assertThat(ProtocolFrame.read(input)!!.type).isEqualTo(4)
    assertThat(ProtocolFrame.read(input)).usingRecursiveComparison().isEqualTo(ProtocolFrame(ProtocolFrame.REGULAR, 9, 3, "ok".toByteArray()))
    assertThat(ProtocolFrame.read(input)).isNull()
  }

  @Test
  fun `the call groups get their numbers from the program of the host`() {
    val ids = ProxyIds.parse("""var a={MainThreadCommands:x("MainThreadOldCommands"),MainThreadWindow:x("MainThreadWindow")},b={ExtHostCommands:x("ExtHostCommands")}""")
    assertThat(ids.id("ExtHostCommands")).isEqualTo(3)
    assertThat(ids.name(1)).isEqualTo("MainThreadCommands")
    assertThat(ids.name(0)).isNull()
    assertThat(ids.name(4)).isNull()
  }

  private fun json(text: String) = RpcValue.Json(JsonParser.parseString(text))
}
