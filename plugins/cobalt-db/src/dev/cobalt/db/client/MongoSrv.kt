package dev.cobalt.db.client

import java.util.Hashtable
import javax.naming.Context
import javax.naming.NameNotFoundException
import javax.naming.NamingException
import javax.naming.directory.InitialDirContext

/** The servers and the options that the DNS records of a `mongodb+srv` address give. */
internal data class MongoSrvRecord(val servers: List<Pair<String, Int>>, val authSource: String?)

/** Reads the `SRV` and `TXT` records of [host], as the "Initial DNS Seedlist Discovery" specification of MongoDB says. */
internal fun resolveMongoSrv(host: String): MongoSrvRecord {
  val environment = Hashtable(mapOf(
    Context.INITIAL_CONTEXT_FACTORY to "com.sun.jndi.dns.DnsContextFactory",
    "com.sun.jndi.dns.timeout.initial" to "2000",
    "com.sun.jndi.dns.timeout.retries" to "3",
  ))
  val context = InitialDirContext(environment)
  try {
    fun records(name: String, type: String): List<String> = try {
      context.getAttributes(name, arrayOf(type)).get(type)?.all?.asSequence()?.map { it.toString() }?.toList().orEmpty()
    }
    catch (_: NameNotFoundException) {
      emptyList()
    }

    // A record has the form "priority weight port target".
    val servers = records("_mongodb._tcp.$host", "SRV").map { record ->
      val (_, _, port, target) = record.split(' ')
      target.trimEnd('.') to port.toInt()
    }
    if (servers.isEmpty()) error("DNS has no MongoDB servers for \"$host\"")
    val foreign = servers.firstOrNull { !isSameDomain(host, it.first) }
    // Otherwise a false DNS answer could send the client to the server of another person.
    if (foreign != null) error("The DNS record of \"$host\" names the server \"${foreign.first}\" of another domain")
    val options = records(host, "TXT").joinToString("").replace("\"", "").replace(" ", "").split('&')
    return MongoSrvRecord(servers, options.firstOrNull { it.startsWith("authSource=", ignoreCase = true) }?.substringAfter('='))
  }
  catch (e: NamingException) {
    throw IllegalStateException("DNS lookup of \"$host\" failed: ${e.message ?: e.javaClass.simpleName}", e)
  }
  finally {
    context.close()
  }
}

private fun isSameDomain(host: String, server: String): Boolean {
  val parts = host.trimEnd('.').split('.')
  val domain = (if (parts.size > 2) parts.drop(1) else parts).joinToString(".")
  return server.endsWith(".$domain", ignoreCase = true)
}
