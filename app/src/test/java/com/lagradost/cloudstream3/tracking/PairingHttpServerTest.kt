package com.lagradost.cloudstream3.tracking

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Test

class PairingHttpServerTest {
    private data class Reply(val status: Int, val body: String, val location: String?, val cache: String?)

    private fun request(url: String, body: String? = null): Reply {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 3000
            connection.readTimeout = 3000
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val text = (if (status >= 400) connection.errorStream else connection.inputStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            return Reply(status, text, connection.getHeaderField("Location"), connection.getHeaderField("Cache-Control"))
        } finally { connection.disconnect() }
    }

    private fun rawPost(url: String, host: String, origin: String, id: String): String {
        val target = URL(url)
        return Socket(target.host, target.port).use { socket ->
            socket.soTimeout = 3000
            val body = "client_id=$id"
            val request = "POST ${target.path} HTTP/1.1\r\nHost: $host\r\nOrigin: $origin\r\n" +
                "Content-Type: application/x-www-form-urlencoded\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
            socket.getOutputStream().apply { write(request.toByteArray(Charsets.US_ASCII)); flush() }
            socket.getInputStream().bufferedReader().use { it.readText() }
        }
    }

    @Test fun oneUsePhoneFlowAndRetry() {
        val clients = CopyOnWriteArrayList<String>()
        val server = PairingHttpServer(InetAddress.getByName("127.0.0.1")) { clients.add(it) }
        val worker = Thread { server.serve() }.apply { isDaemon = true; start() }
        val id = "a".repeat(64)
        try {
            val initial = request(server.url)
            assertEquals(200, initial.status)
            assertEquals("no-store", initial.cache)
            assertTrue(initial.body.contains("Client ID"))
            assertTrue(initial.body.contains("Create your Trakt account"))
            assertTrue(initial.body.contains("step 1 of 4"))
            assertFalse(initial.body.contains("name=\"client_id\""))
            val app = request(server.url + "?step=app")
            assertEquals(200, app.status)
            assertTrue(app.body.contains("step 2 of 4"))
            assertTrue(app.body.contains("https://developer.trakt.tv/apps/new"))
            assertTrue(app.body.contains("verified GitHub account"))
            val client = request(server.url + "?step=client&utm_source=chatgpt.com")
            assertEquals(200, client.status)
            assertTrue(client.body.contains("step 3 of 4"))
            assertTrue(client.body.contains("name=\"client_id\""))
            assertFalse(client.body.contains("name=\"client_secret\""))
            assertEquals(404, request(server.url + "wrong").status)
            assertEquals(200, request(server.url + "?utm_source=chatgpt.com").status)
            assertEquals(404, request(server.url + "wrong?utm_source=chatgpt.com").status)
            assertEquals(400, request(server.url, "client_id=bad").status)
            val host = URL(server.url).authority
            assertTrue(rawPost(server.url, "example.invalid", "http://$host", id).startsWith("HTTP/1.1 404"))
            assertTrue(rawPost(server.url, host, "https://example.invalid", id).startsWith("HTTP/1.1 403"))
            assertTrue(clients.isEmpty())
            val submit = request(server.url + "?step=client", "client_id=$id")
            assertEquals(303, submit.status)
            assertEquals(URL(server.url).path, submit.location)
            assertTrue(request(server.url).body.contains("Requesting your activation code"))
            assertEquals(303, request(server.url, "client_id=${"b".repeat(64)}").status)
            assertEquals(listOf(id), clients.toList())
            server.activation("ABCD1234", "https://trakt.tv/activate")
            val ready = request(server.url).body
            assertTrue(ready.contains("step 4 of 4"))
            assertTrue(ready.contains("ABCD1234"))
            assertTrue(ready.contains("Copy code and open Trakt"))
            assertTrue(ready.contains("https://trakt.tv/activate"))
            assertFalse(ready.contains(id))
            server.retry("Try again")
            assertTrue(request(server.url).body.contains("Try again"))
            assertFalse(request(server.url).body.contains("ABCD1234"))
            assertTrue(request(server.url + "?step=app").body.contains("Create an API app"))
            assertEquals(303, request(server.url, "client_id=$id").status)
            assertEquals(2, clients.size)
        } finally {
            server.close()
            worker.join(3000)
        }
        assertFalse(worker.isAlive)
    }

    @Test fun activationMustUseOfficialHttpsHost() {
        assertTrue(PairingHttpServer.isOfficialActivationUrl("https://trakt.tv/activate"))
        assertTrue(PairingHttpServer.isOfficialActivationUrl("https://auth.trakt.tv/activate"))
        assertFalse(PairingHttpServer.isOfficialActivationUrl("http://trakt.tv/activate"))
        assertFalse(PairingHttpServer.isOfficialActivationUrl("https://trakt.tv.evil.invalid/activate"))
        assertFalse(PairingHttpServer.isOfficialActivationUrl("https://evil.invalid@trakt.tv/activate"))
        assertFalse(PairingHttpServer.isOfficialActivationUrl("https://trakt.tv:8443/activate"))
    }
}
