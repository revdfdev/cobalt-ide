package dev.cobalt.vscode.exthost

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer

private const val HEADER_LENGTH = 13
private const val MAX_DATA_LENGTH = 512 * 1024 * 1024

/** One frame of the `PersistentProtocol` of VS Code (`ipc.net.ts`). */
internal class ProtocolFrame(val type: Int, val id: Int, val acknowledgedId: Int, val data: ByteArray) {
  fun encode(): ByteBuffer = ByteBuffer.allocate(HEADER_LENGTH + data.size)
    .put(type.toByte())
    .putInt(id)
    .putInt(acknowledgedId)
    .putInt(data.size)
    .put(data)
    .flip()

  companion object {
    const val REGULAR: Int = 1
    const val ACKNOWLEDGE: Int = 3

    /** Returns `null` at the end of the stream. A frame of an unknown type is a normal result, so the reader stays in step. */
    fun read(input: DataInputStream): ProtocolFrame? {
      val type = input.read()
      if (type < 0) return null
      val id = input.readInt()
      val acknowledgedId = input.readInt()
      val length = input.readInt()
      if (length !in 0..MAX_DATA_LENGTH) throw IOException("The extension host sent a frame of $length bytes")
      val data = input.readNBytes(length)
      if (data.size < length) throw EOFException("The extension host closed the connection inside a frame")
      return ProtocolFrame(type, id, acknowledgedId, data)
    }
  }
}
