package dev.cobalt.db.client

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-Kotlin RFC 5802 SCRAM client supporting SCRAM-SHA-256 (PostgreSQL & MongoDB)
 * and SCRAM-SHA-1 (legacy MongoDB using MD5 hex password digest).
 */
internal class ScramClient(
  private val username: String,
  password: String,
  private val sha256Mode: Boolean = true,
) {
  private val secretPassword: String = if (sha256Mode) password else mongoMd5Password(username, password)
  private val hashAlgo = if (sha256Mode) "SHA-256" else "SHA-1"
  private val hmacAlgo = if (sha256Mode) "HmacSHA256" else "HmacSHA1"
  private val pbkdf2Algo = if (sha256Mode) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"
  private val keyBits = if (sha256Mode) 256 else 160

  private val rng = SecureRandom()
  private val clientNonce: String = ByteArray(18).also(rng::nextBytes).let { Base64.getEncoder().encodeToString(it) }
  private val clientFirstBare: String = "n=${escape(username)},r=$clientNonce"
  private var serverSignature: ByteArray? = null

  val mechanismName: String get() = if (sha256Mode) "SCRAM-SHA-256" else "SCRAM-SHA-1"

  fun clientFirstMessage(): String = "n,,$clientFirstBare"

  fun processServerFirst(serverFirst: String): String {
    val parts = parseKeyValues(serverFirst)
    val serverNonce = parts["r"] ?: error("SCRAM server-first missing nonce (r)")
    val saltB64 = parts["s"] ?: error("SCRAM server-first missing salt (s)")
    val iterations = parts["i"]?.toIntOrNull() ?: error("SCRAM server-first invalid iterations (i)")
    require(serverNonce.startsWith(clientNonce)) { "SCRAM server nonce does not match client nonce" }
    require(iterations in 1..1_000_000) { "SCRAM iteration count out of range: $iterations" }

    val salt = Base64.getDecoder().decode(saltB64)
    val saltedPassword = pbkdf2(secretPassword, salt, iterations)
    val clientKey = hmac(saltedPassword, "Client Key".toByteArray(StandardCharsets.UTF_8))
    val storedKey = digest(clientKey)
    val serverKey = hmac(saltedPassword, "Server Key".toByteArray(StandardCharsets.UTF_8))

    val clientFinalNoProof = "c=biws,r=$serverNonce"
    val authMessage = "$clientFirstBare,$serverFirst,$clientFinalNoProof"
    val authBytes = authMessage.toByteArray(StandardCharsets.UTF_8)
    val clientSignature = hmac(storedKey, authBytes)
    val proof = ByteArray(clientKey.size) { i -> (clientKey[i].toInt() xor clientSignature[i].toInt()).toByte() }
    serverSignature = hmac(serverKey, authBytes)

    return "$clientFinalNoProof,p=${Base64.getEncoder().encodeToString(proof)}"
  }

  fun verifyServerFinal(serverFinal: String) {
    val parts = parseKeyValues(serverFinal)
    parts["e"]?.let { error("SCRAM authentication error: $it") }
    val verifierB64 = parts["v"] ?: error("SCRAM server-final missing verifier (v)")
    val received = Base64.getDecoder().decode(verifierB64)
    val expected = serverSignature ?: error("SCRAM server-first was not processed")
    if (!MessageDigest.isEqual(expected, received)) {
      error("SCRAM server signature verification failed")
    }
  }

  private fun mongoMd5Password(user: String, pass: String): String {
    val md5 = MessageDigest.getInstance("MD5")
    val bytes = md5.digest("$user:mongo:$pass".toByteArray(StandardCharsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
  }

  private fun escape(name: String): String = name.replace("=", "=3D").replace(",", "=2C")

  private fun parseKeyValues(text: String): Map<String, String> =
    text.split(',').mapNotNull { entry ->
      val eq = entry.indexOf('=')
      if (eq <= 0) null else entry.substring(0, eq) to entry.substring(eq + 1)
    }.toMap()

  private fun pbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
    val spec = PBEKeySpec(password.toCharArray(), salt, iterations, keyBits)
    return SecretKeyFactory.getInstance(pbkdf2Algo).generateSecret(spec).encoded
  }

  private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
    val mac = Mac.getInstance(hmacAlgo)
    mac.init(SecretKeySpec(key, hmacAlgo))
    return mac.doFinal(data)
  }

  private fun digest(data: ByteArray): ByteArray = MessageDigest.getInstance(hashAlgo).digest(data)
}

internal typealias ScramSha256Client = ScramClient
