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

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks [RefusingProxy]: connections that `HttpURLConnection` and plain sockets make through the
 * default selector are refused and recorded by host name, the SOCKS and HTTP requests it reads are
 * recorded as `host:port`, and the loopback interface goes direct.
 */
@RunWith(AndroidJUnit4::class)
class RefusingProxyTest {

  private val previousSelector: ProxySelector? = ProxySelector.getDefault()
  private lateinit var proxy: RefusingProxy

  @Before
  fun start() {
    proxy = RefusingProxy.start()
  }

  @After
  fun stop() {
    proxy.close()
  }

  @Test
  fun httpsConnectionIsRefusedAndRecordedByHostName() {
    val connection = URL("https://api.example.invalid/v1/items").openConnection()

    assertThrows(IOException::class.java) { connection.connect() }
    assertThat(proxy.drain()).containsExactly("api.example.invalid:443")
  }

  @Test
  fun httpRequestGetsBadGatewayAndIsRecordedWithItsPort() {
    val connection = URL("http://Example.invalid:8080/x?q=1").openConnection() as HttpURLConnection

    assertThat(connection.responseCode).isEqualTo(502)
    assertThat(proxy.drain()).containsExactly("example.invalid:8080")
  }

  @Test
  fun socketIsRefusedThroughSocksAndRecordedByHostName() {
    Socket().use { socket ->
      assertThrows(IOException::class.java) {
        socket.connect(InetSocketAddress.createUnresolved("mail.example.invalid", 25))
      }
    }

    assertThat(proxy.drain()).containsExactly("mail.example.invalid:25")
  }

  @Test
  fun aClientWithTheSelectorOfBeforeTheStartReachesTheProxy() {
    proxy.close()
    val earlier = ProxySelector.getDefault()
    val hostProperty = System.getProperty("https.proxyHost")
    proxy = RefusingProxy.start()

    val route = earlier.select(URI("https://api.example.invalid/")).single()
    assertThat(route.type()).isEqualTo(Proxy.Type.HTTP)
    assertThrows(IOException::class.java) {
      URL("https://api.example.invalid/").openConnection(route).connect()
    }
    assertThat(proxy.drain()).containsExactly("api.example.invalid:443")
    proxy.close()
    assertThat(System.getProperty("https.proxyHost")).isEqualTo(hostProperty)
  }

  @Test
  fun socks5AddressesAreRecorded() {
    val ipv4 = byteArrayOf(5, 1, 0, 1, 10, 0, 0, 7, 0x01, 0xBB.toByte())
    val ipv6 = byteArrayOf(5, 1, 0, 4) + ByteArray(15) + byteArrayOf(1, 0, 80)

    for (request in listOf(ipv4, ipv6)) {
      val reply = send(byteArrayOf(5, 1, 0) + request, replyLength = 12)
      // No authentication, then "connection refused".
      assertThat(reply.toList().subList(0, 4).map { it.toInt() })
        .containsExactly(5, 0, 5, 5)
        .inOrder()
    }
    assertThat(proxy.drain()).containsExactly("10.0.0.7:443", "[0:0:0:0:0:0:0:1]:80")
  }

  @Test
  fun socks4AndSocks4aAreRefusedAndRecorded() {
    val socks4 =
      byteArrayOf(4, 1, 0, 21, 192.toByte(), 168.toByte(), 0, 1) + "me\u0000".toByteArray()
    val socks4a =
      byteArrayOf(4, 1, 0x1F, 0x90.toByte(), 0, 0, 0, 1) +
        "me\u0000".toByteArray() +
        "Files.Example.invalid\u0000".toByteArray()

    for (request in listOf(socks4, socks4a)) {
      val reply = send(request, replyLength = 8)
      assertThat(reply[1]).isEqualTo(0x5B.toByte()) // Rejected.
    }
    assertThat(proxy.drain()).containsExactly("192.168.0.1:21", "files.example.invalid:8080")
  }

  @Test
  fun requestThatNamesNoDestinationIsNotRecorded() {
    val reply = send("HELLO\r\n\r\n".toByteArray(), replyLength = 12)

    assertThat(String(reply)).startsWith("HTTP/1.1 502")
    assertThat(proxy.drain()).isEmpty()
  }

  @Test
  fun loopbackConnectionsGoDirectAndAreNotRecorded() {
    ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
      Socket().use { socket ->
        socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), server.localPort))
        server.accept().close()
      }
      val local = URL("http://localhost:${server.localPort}/").openConnection()
      assertThat(proxy.selector.select(local.url.toURI())).containsExactly(Proxy.NO_PROXY)
    }

    assertThat(proxy.drain()).isEmpty()
  }

  @Test
  fun underscoreHostAndNonProxyHostsDoNotBypassTheProxy() {
    proxy.close()
    val previousNonProxy = System.getProperty("http.nonProxyHosts")
    System.setProperty("http.nonProxyHosts", "*.example.invalid|localhost")
    proxy = RefusingProxy.start()
    try {
      val underscoreUri = URI("http://sub_domain.example.invalid:8080/items")
      val selected = proxy.selector.select(underscoreUri).single()
      assertThat(selected.type()).isEqualTo(Proxy.Type.HTTP)

      val connection =
        URL("http://sub_domain.example.invalid:8080/items").openConnection() as HttpURLConnection
      assertThat(connection.responseCode).isEqualTo(502)
      assertThat(proxy.drain()).containsExactly("sub_domain.example.invalid:8080")
    } finally {
      proxy.close()
      assertThat(System.getProperty("http.nonProxyHosts")).isEqualTo("*.example.invalid|localhost")
      if (previousNonProxy == null) {
        System.clearProperty("http.nonProxyHosts")
      } else {
        System.setProperty("http.nonProxyHosts", previousNonProxy)
      }
      proxy = RefusingProxy.start()
    }
  }

  @Test
  fun drainSortsRemovesRepeatsAndClears() {
    for (host in listOf("b.example.invalid", "a.example.invalid", "b.example.invalid")) {
      assertThrows(IOException::class.java) { URL("https://$host/").openConnection().connect() }
    }

    assertThat(proxy.drain())
      .containsExactly("a.example.invalid:443", "b.example.invalid:443")
      .inOrder()
    assertThat(proxy.drain()).isEmpty()
  }

  @Test
  fun closeRestoresTheSelectorThatWasTheDefault() {
    assertThat(RefusingProxy.installed).isSameInstanceAs(proxy)

    proxy.close()

    assertThat(ProxySelector.getDefault()).isSameInstanceAs(previousSelector)
    assertThat(RefusingProxy.installed).isNull()
  }

  /** Sends [request] to the proxy directly and returns the first [replyLength] bytes it answers. */
  private fun send(request: ByteArray, replyLength: Int): ByteArray =
    Socket(Proxy.NO_PROXY).use { socket ->
      socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), proxy.port))
      socket.soTimeout = 5_000
      socket.getOutputStream().write(request)
      socket.getOutputStream().flush()
      val reply = ByteArray(replyLength)
      var read = 0
      while (read < replyLength) {
        val n = socket.getInputStream().read(reply, read, replyLength - read)
        if (n < 0) break
        read += n
      }
      reply.copyOf(read)
    }
}
