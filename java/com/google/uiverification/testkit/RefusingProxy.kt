/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.uiverification.testkit

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * A proxy on the loopback interface that refuses every connection and records where it was going,
 * as `host:port`: the network side effects of an app, without a change to the app.
 *
 * [start] makes it the JVM's default [ProxySelector], which `HttpURLConnection`, OkHttp (unless the
 * app gives it a proxy of its own), and plain `Socket`s ask before they connect, and points the
 * JDK's proxy properties (`http.proxyHost`, `https.proxyHost`, `socksProxyHost`, and their ports)
 * at it, for the clients that took the JDK's default selector before [start]. The selector sends
 * `http` and `https` connections to the proxy as an HTTP proxy, so that the host name reaches it
 * unresolved (`CONNECT host:443`), and every other connection as a SOCKS proxy (SOCKS 5, or 4 and
 * 4a). The proxy reads the destination and answers that the connection was refused: SOCKS reply
 * "connection refused", or HTTP `502 Bad Gateway`. Connections to the loopback interface go direct,
 * so that a fake server of the test, such as a `MockWebServer`, still works; they are not recorded.
 *
 * Nothing leaves the host: every `https` and SOCKS connection fails, and a plain `http` request
 * gets the `502` response.
 */
class RefusingProxy private constructor() : AutoCloseable {

  private val server = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
  private val lock = Object()
  // Guarded by lock.
  private val destinations = HashSet<String>()
  // Guarded by lock: connections accepted whose destination is not read yet.
  private var pending = 0
  private var previous: ProxySelector? = null
  // The proxy properties before start, null for those that were not set.
  private val previousProperties = HashMap<String, String?>()

  /** The port of the proxy on the loopback interface. */
  val port: Int
    get() = server.localPort

  /** The selector that [start] installs; see the class comment. */
  val selector: ProxySelector =
    object : ProxySelector() {
      override fun select(uri: URI): List<Proxy> {
        val host = extractHost(uri)
        if (host == null || isLoopback(host)) return listOf(Proxy.NO_PROXY)
        val address = InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort)
        val type =
          if (uri.scheme == "http" || uri.scheme == "https") Proxy.Type.HTTP else Proxy.Type.SOCKS
        return listOf(Proxy(type, address))
      }

      override fun connectFailed(uri: URI, address: SocketAddress, e: IOException) {}
    }

  init {
    val acceptor = Thread(::accept, "RefusingProxy")
    acceptor.isDaemon = true
    acceptor.start()
  }

  /**
   * Returns the destinations recorded since the last call, sorted and each once, after waiting up
   * to [timeoutMs] for the connections already accepted to say where they were going.
   */
  fun drain(timeoutMs: Long = DRAIN_TIMEOUT_MS): List<String> {
    synchronized(lock) {
      val deadline = System.nanoTime() + timeoutMs * 1_000_000
      while (pending > 0) {
        val left = (deadline - System.nanoTime()) / 1_000_000
        if (left <= 0) break
        lock.wait(left)
      }
      val list = destinations.sorted()
      destinations.clear()
      return list
    }
  }

  /**
   * Restores the selector that was the default before [start] and the proxy properties, and stops
   * the proxy.
   */
  override fun close() {
    if (ProxySelector.getDefault() === selector) ProxySelector.setDefault(previous)
    for ((key, value) in previousProperties) {
      if (value == null) System.clearProperty(key) else System.setProperty(key, value)
    }
    previousProperties.clear()
    if (installed === this) installed = null
    server.close()
  }

  private fun accept() {
    while (true) {
      val socket =
        try {
          server.accept()
        } catch (e: IOException) {
          return // Closed.
        }
      synchronized(lock) { pending++ }
      val handler = Thread({ handle(socket) }, "RefusingProxy-connection")
      handler.isDaemon = true
      handler.start()
    }
  }

  private fun handle(socket: Socket) {
    try {
      socket.use {
        it.soTimeout = READ_TIMEOUT_MS
        val destination = refuse(it.getInputStream(), it.getOutputStream())
        if (destination != null) synchronized(lock) { destinations.add(destination) }
      }
    } catch (e: IOException) {
      // The client went away before it said where it was going; nothing to record.
    } finally {
      synchronized(lock) {
        pending--
        lock.notifyAll()
      }
    }
  }

  companion object {
    /** The proxy that [start] installed and that is not closed, or `null`. */
    @Volatile
    var installed: RefusingProxy? = null
      private set

    private const val BACKLOG = 50
    private const val READ_TIMEOUT_MS = 2_000
    private const val DRAIN_TIMEOUT_MS = 1_000L
    private const val MAX_LINE = 8_192
    private const val END_OF_STREAM = "End of stream"
    private const val LOOPBACK_NON_PROXY_HOSTS = "localhost|127.*|[::1]"
    private val PROXY_PROPERTIES =
      listOf(
        "http.proxyHost",
        "http.proxyPort",
        "https.proxyHost",
        "https.proxyPort",
        "socksProxyHost",
        "socksProxyPort",
      )
    private val NON_PROXY_PROPERTIES = listOf("http.nonProxyHosts", "ftp.nonProxyHosts")

    /** Starts a proxy and makes its [selector] the JVM's default [ProxySelector]. */
    fun start(): RefusingProxy {
      val proxy = RefusingProxy()
      proxy.previous = ProxySelector.getDefault()
      ProxySelector.setDefault(proxy.selector)
      // A client built before, such as an OkHttp client that the app built when it started, keeps
      // the JDK's default selector, which reads these properties on every connection.
      val host = InetAddress.getLoopbackAddress().hostAddress ?: "127.0.0.1"
      val port = proxy.port.toString()
      for (key in PROXY_PROPERTIES) {
        proxy.previousProperties[key] = System.getProperty(key)
        System.setProperty(key, if (key.endsWith("Host")) host else port)
      }
      for (key in NON_PROXY_PROPERTIES) {
        proxy.previousProperties[key] = System.getProperty(key)
        System.setProperty(key, LOOPBACK_NON_PROXY_HOSTS)
      }
      installed = proxy
      return proxy
    }

    /**
     * Reads one proxy request from [input], answers on [output] that the connection was refused,
     * and returns its destination as `host:port`, or `null` if the request is not one this proxy
     * reads.
     */
    internal fun refuse(input: InputStream, output: OutputStream): String? =
      when (val first = input.read()) {
        -1 -> null
        5 -> refuseSocks5(input, output)
        4 -> refuseSocks4(input, output)
        else -> refuseHttp(first, input, output)
      }

    private fun refuseSocks5(input: InputStream, output: OutputStream): String? {
      val methods = readFully(input, input.read())
      if (0 !in methods) {
        output.write(byteArrayOf(5, 0xFF.toByte())) // No acceptable method.
        return null
      }
      output.write(byteArrayOf(5, 0)) // No authentication.
      output.flush()
      val header = readFully(input, 4) // Version, command, reserved, address type.
      val host =
        when (header[3].toInt()) {
          1 -> InetAddress.getByAddress(readFully(input, 4)).hostAddress ?: return null
          3 -> String(readFully(input, input.read()), Charsets.US_ASCII)
          4 ->
            "[" + (InetAddress.getByAddress(readFully(input, 16)).hostAddress ?: return null) + "]"
          else -> return null
        }
      val port = readPort(input)
      // Connection refused, with an empty bound address.
      output.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
      output.flush()
      return destination(host, port)
    }

    private fun refuseSocks4(input: InputStream, output: OutputStream): String? {
      val unusedCommand = input.read()
      val port = readPort(input)
      val address = readFully(input, 4)
      val unusedUser = readNulTerminated(input)
      // SOCKS 4a: an address of 0.0.0.x with x != 0 means that a host name follows.
      val named =
        address[0].toInt() == 0 &&
          address[1].toInt() == 0 &&
          address[2].toInt() == 0 &&
          address[3].toInt() != 0
      val host =
        if (named) readNulTerminated(input)
        else InetAddress.getByAddress(address).hostAddress ?: return null
      output.write(byteArrayOf(0, 0x5B, 0, 0, 0, 0, 0, 0)) // Rejected or failed.
      output.flush()
      return destination(host, port)
    }

    private fun refuseHttp(first: Int, input: InputStream, output: OutputStream): String? {
      val requestLine = Char(first) + readLine(input)
      while (readLine(input).isNotEmpty()) {
        // Skips the headers.
      }
      output.write(
        "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
          .toByteArray(Charsets.US_ASCII)
      )
      output.flush()
      val parts = requestLine.split(' ')
      if (parts.size < 2) return null
      if (parts[0] == "CONNECT") {
        val parsed = parseAuthority(parts[1]) ?: return null
        val port = parsed.second ?: return null
        return destination(parsed.first, port)
      }
      val uri =
        try {
          URI(parts[1])
        } catch (e: URISyntaxException) {
          return null
        }
      val host = extractHost(uri) ?: return null
      val port = extractPort(uri) ?: if (uri.scheme == "https") 443 else 80
      return destination(host, port)
    }

    /**
     * Extracts the host from [uri], falling back to [URI.getRawAuthority] when [URI.getHost] is
     * `null` (for example host names containing underscores, which RFC 2396 leaves out of `host`).
     */
    private fun extractHost(uri: URI): String? =
      uri.host ?: uri.rawAuthority?.let { parseAuthority(it)?.first }

    private fun extractPort(uri: URI): Int? =
      if (uri.port >= 0) uri.port else uri.rawAuthority?.let { parseAuthority(it)?.second }

    private fun parseAuthority(rawAuthority: String): Pair<String, Int?>? {
      val hostPort = rawAuthority.substringAfterLast('@')
      if (hostPort.isEmpty()) return null
      if (hostPort.startsWith('[')) {
        val close = hostPort.indexOf(']')
        if (close <= 1) return null
        val host = hostPort.substring(0, close + 1)
        val rest = hostPort.substring(close + 1)
        if (rest.isEmpty()) return Pair(host, null)
        if (!rest.startsWith(':')) return null
        val port = parsePort(rest.substring(1)) ?: return null
        return Pair(host, port)
      }
      val colon = hostPort.lastIndexOf(':')
      val host = if (colon >= 0) hostPort.substring(0, colon) else hostPort
      if (host.isEmpty()) return null
      val port =
        if (colon >= 0) {
          parsePort(hostPort.substring(colon + 1)) ?: return null
        } else {
          null
        }
      return Pair(host, port)
    }

    private fun parsePort(text: String): Int? =
      text.toIntOrNull()?.takeIf { it in VALID_PORT_RANGE }

    private fun destination(host: String, port: Int): String =
      "${host.lowercase(Locale.ROOT)}:$port"

    private fun readPort(input: InputStream): Int {
      val bytes = readFully(input, 2)
      return (bytes[0].toInt() and 0xFF shl 8) or (bytes[1].toInt() and 0xFF)
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
      if (count < 0) throw IOException(END_OF_STREAM)
      val bytes = ByteArray(count)
      var read = 0
      while (read < count) {
        val n = input.read(bytes, read, count - read)
        if (n < 0) throw IOException(END_OF_STREAM)
        read += n
      }
      return bytes
    }

    private fun readNulTerminated(input: InputStream): String {
      val bytes = ByteArrayOutputStream()
      while (true) {
        val b = input.read()
        if (b < 0) throw IOException(END_OF_STREAM)
        if (b == 0) return bytes.toString(Charsets.US_ASCII.name())
        if (bytes.size() >= MAX_LINE) throw IOException("Field too long")
        bytes.write(b)
      }
    }

    /** Reads a line ended by CRLF or LF, without the end. */
    private fun readLine(input: InputStream): String {
      val bytes = ByteArrayOutputStream()
      while (true) {
        val b = input.read()
        if (b < 0) throw IOException(END_OF_STREAM)
        if (b == '\n'.code) break
        if (bytes.size() >= MAX_LINE) throw IOException("Line too long")
        bytes.write(b)
      }
      val line = bytes.toString(Charsets.US_ASCII.name())
      return line.removeSuffix("\r")
    }

    /** Whether [host] names the loopback interface, without a name lookup. */
    private fun isLoopback(host: String): Boolean {
      val bare = host.removePrefix("[").removeSuffix("]")
      if (bare.equals("localhost", ignoreCase = true)) return true
      if (IPV4.matches(bare)) return bare.startsWith("127.")
      if (':' in bare) {
        // An IPv6 literal, which getByName reads without a lookup.
        return try {
          InetAddress.getByName(bare).isLoopbackAddress
        } catch (e: IOException) {
          false
        }
      }
      return false
    }

    private const val MIN_PORT = 0
    private val VALID_PORT_RANGE = MIN_PORT..UShort.MAX_VALUE.toInt()
    private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
  }
}
