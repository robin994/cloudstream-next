package com.lagradost.cloudstream3.tracking

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** One-use LAN form. No OAuth credentials or device polling tokens are exposed here. */
internal class PairingHttpServer(address: InetAddress, private val allowDebugLoopback: Boolean = false, private val onClient: (String) -> Unit) : AutoCloseable {
    private val listener = ServerSocket().apply { bind(InetSocketAddress(address, 0), 4) }
    private val path = "/pair/" + UUID.randomUUID().toString().replace("-", "")
    private val host = "${address.hostAddress}:${listener.localPort}"
    val url = "http://$host$path"
    val debugLoopbackUrl: String? = if (allowDebugLoopback) "http://127.0.0.1:${listener.localPort}$path" else null
    private val closed = AtomicBoolean(false)
    @Volatile private var currentSocket: Socket? = null
    @Volatile private var state: State = State.Input()

    private sealed interface State {
        data class Input(val error: String = "") : State
        data object Requesting : State
        data class Activation(val code: String, val url: String) : State
    }

    private enum class SetupStep { ACCOUNT, APP, CLIENT }

    private fun setupStep(target: String): SetupStep? = when (
        target.substringAfter('?', "").split('&').firstOrNull { it.startsWith("step=") }
    ) {
        "step=app" -> SetupStep.APP
        "step=client" -> SetupStep.CLIENT
        "step=account" -> SetupStep.ACCOUNT
        else -> null
    }

    fun serve() {
        while (!closed.get()) {
            val socket = try { listener.accept() } catch (_: Exception) { break }
            currentSocket = socket
            try {
                socket.use { if (!closed.get()) handle(it) }
            } catch (_: Exception) {
                // A disconnected or malformed browser request must not terminate pairing.
            } finally { currentSocket = null }
        }
    }

    fun activation(code: String, verificationUrl: String) {
        require(code.matches(Regex("[A-Za-z0-9-]{1,32}")))
        require(isOfficialActivationUrl(verificationUrl))
        if (!closed.get()) state = State.Activation(code, verificationUrl)
    }

    fun retry(message: String) {
        if (!closed.get()) state = State.Input(message)
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 2500
        val input = BufferedInputStream(socket.getInputStream())
        val deadline = System.nanoTime() + 3_000_000_000L
        fun readByte(): Int {
            check(System.nanoTime() < deadline)
            return input.read()
        }
        fun line(limit: Int): String {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val value = readByte()
                check(value >= 0)
                if (value == 10) return bytes.toString("US-ASCII").removeSuffix("\r")
                check(bytes.size() < limit)
                bytes.write(value)
            }
        }
        val request = line(2048).split(' ')
        if (request.size != 3 || request[2] !in setOf("HTTP/1.1", "HTTP/1.0")) return
        val headers = mutableMapOf<String, String>()
        var ended = false
        repeat(40) {
            if (!ended) {
                val header = line(2048)
                if (header.isEmpty()) ended = true else {
                    val separator = header.indexOf(':')
                    check(separator > 0)
                    val key = header.substring(0, separator).trim().lowercase(java.util.Locale.ROOT)
                    check(key !in headers)
                    headers[key] = header.substring(separator + 1).trim()
                }
            }
        }
        val requestHost = headers["host"]
        val allowedHost = requestHost == host || (allowDebugLoopback && requestHost == "127.0.0.1:${listener.localPort}")
        if (!ended || !allowedHost || request[1].substringBefore('?') != path) {
            respond(socket, "404 Not Found", "Not found")
            return
        }
        when (request[0]) {
            "GET" -> respond(socket, "200 OK", page(state, setupStep(request[1])))
            "POST" -> {
                val origin = headers["origin"]
                if ((origin != null && origin != "http://$requestHost") || headers.containsKey("transfer-encoding") ||
                    headers["content-type"]?.substringBefore(';')?.trim() != "application/x-www-form-urlencoded") {
                    respond(socket, "403 Forbidden", "Request rejected")
                    return
                }
                val length = headers["content-length"]?.toIntOrNull()
                if (length == null || length !in 1..512) {
                    respond(socket, "400 Bad Request", "Invalid input")
                    return
                }
                val body = ByteArray(length) { readByte().also { check(it >= 0) }.toByte() }.toString(StandardCharsets.US_ASCII)
                val id = body.takeIf { it.startsWith("client_id=") && '&' !in it }
                    ?.substringAfter('=')?.let { URLDecoder.decode(it, "UTF-8").trim() }
                if (id == null || !id.matches(Regex("[A-Za-z0-9_-]{16,128}"))) {
                    respond(socket, "400 Bad Request", page(State.Input("Enter a valid Trakt API Client ID."), SetupStep.CLIENT))
                    return
                }
                if (state is State.Input && !closed.get()) {
                    state = State.Requesting
                    onClient(id)
                }
                respond(socket, "303 See Other", "", "Location: $path\r\n")
            }
            else -> respond(socket, "405 Method Not Allowed", "Method not allowed")
        }
    }

    private fun respond(socket: Socket, status: String, html: String, extra: String = "") {
        val body = html.toByteArray(StandardCharsets.UTF_8)
        val headers = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: ${body.size}\r\n" +
            "Connection: close\r\nCache-Control: no-store\r\nReferrer-Policy: same-origin\r\nX-Content-Type-Options: nosniff\r\n" +
            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'\r\n" + extra + "\r\n"
        socket.getOutputStream().apply { write(headers.toByteArray(StandardCharsets.US_ASCII)); write(body); flush() }
    }

    private fun page(value: State, requestedStep: SetupStep? = null): String {
        val refresh = if (value == State.Requesting) "<meta http-equiv=\"refresh\" content=\"2\">" else ""
        val step = requestedStep ?: if (value is State.Input && value.error.isNotEmpty()) SetupStep.CLIENT else SetupStep.ACCOUNT
        val progress = if (value is State.Input) step.ordinal + 1 else 4
        val stepLabels = listOf("Account", "API app", "Client ID", "Activate")
        val steps = stepLabels.mapIndexed { index, label ->
            val number = index + 1
            val css = when { number == progress -> "current"; number < progress -> "done"; else -> "pending" }
            "<li class=\"$css\"${if (number == progress) " aria-current=\"step\"" else ""}><span>$number</span><small>$label</small></li>"
        }.joinToString("")
        val content = when (value) {
            is State.Input -> when (step) {
                SetupStep.ACCOUNT -> """
                    <h2>Create your Trakt account</h2>
                    <p>Connect Trakt to get personalized recommendations, Discover, and optional watch progress synchronization on your TV.</p>
                    <p>Open the official Trakt website, choose Join Trakt for Free, and register or sign in. Return to this page when you're ready.</p>
                    <a class="secondary action" href="https://trakt.tv/" target="_blank" rel="noopener noreferrer">Register or sign in on Trakt ↗</a>
                    <a class="primary action" href="?step=app">I have a Trakt account · Continue</a>
                    <a class="skip" href="?step=client">Already have a Client ID? Skip to step 3</a>
                """.trimIndent()
                SetupStep.APP -> """
                    <h2>Create an API app</h2>
                    <p>For an authorized personal setup, open the official developer portal using the same Trakt account. Trakt currently requires a verified GitHub account linked in My Apps before you can create an API app.</p>
                    <a class="secondary action" href="https://developer.trakt.tv/apps" target="_blank" rel="noopener noreferrer">Open My Apps ↗</a>
                    <ol class="instructions">
                        <li>Sign in and connect your verified GitHub account if requested.</li>
                        <li>Choose <strong>Create a new API app</strong> (a Development app for personal use).</li>
                        <li>Give it a descriptive name, for example <strong>CloudStream Next - Personal</strong>.</li>
                        <li>If a description is requested, describe your personal watch tracking and recommendations. If the development form requires a redirect URI, use <code>http://localhost</code>. This TV device-code flow does not use a redirect callback. Leave optional allowed origins blank.</li>
                        <li>Review Trakt's API terms, save the app, and copy its <strong>Client ID</strong>.</li>
                    </ol>
                    <a class="secondary action" href="https://developer.trakt.tv/apps/new" target="_blank" rel="noopener noreferrer">Create API app ↗</a>
                    <p class="note">Use only an app authorized for your account and sign-in. Do not create additional apps to avoid API restrictions or rate limits. No Client Secret is needed here.</p>
                    <p><a href="https://developer.trakt.tv/docs/create-an-app" target="_blank" rel="noopener noreferrer">Official app registration guide ↗</a></p>
                    <a class="primary action" href="?step=client">I have my Client ID · Continue</a>
                    <a class="skip" href="?step=account">Back to account setup</a>
                """.trimIndent()
                SetupStep.CLIENT -> """
                    <h2>Enter your Client ID</h2>
                    <p>Copy the Client ID from your approved Trakt API app and paste it here. Do not enter your password or a Client Secret.</p>
                    <p><a href="https://developer.trakt.tv/apps" target="_blank" rel="noopener noreferrer">Find your Client ID in My Apps ↗</a></p>
                    ${if (value.error.isNotEmpty()) "<p class=\"error\" role=\"alert\">${escape(value.error)}</p>" else ""}
                    <form method="post" action="$path?step=client"><label for="client">Client ID</label>
                    <input id="client" name="client_id" placeholder="Paste your Client ID" required minlength="16" maxlength="128" autocomplete="off" autocapitalize="none" spellcheck="false">
                    <button class="primary" type="submit">Generate activation code</button></form>
                    <a class="skip" href="?step=app">Back to API app setup</a>
                """.trimIndent()
            }
            State.Requesting -> "<h2>Getting your activation code</h2><p role=\"status\">Requesting your activation code. This page refreshes automatically.</p><div class=\"loading\" aria-hidden=\"true\"></div>"
            is State.Activation -> """
                <h2>Authorize your TV</h2>
                <p>Your activation code is ready. Copy it, open Trakt, and paste it into the activation page.</p>
                <label for="code">Activation code</label><input class="activation-code" id="code" readonly value="${escape(value.code)}">
                <button class="primary" id="copy">Copy code and open Trakt</button>
                <p id="status" role="status"></p>
                <p><a id="activate" href="${escape(value.url)}" rel="noreferrer">Open Trakt activation page</a></p>
                <p class="note">Accept the authorization on Trakt. Your TV will detect the connection automatically.</p>
                <script>
                document.getElementById('copy').onclick = async function () {
                  const code = document.getElementById('code');
                  const link = document.getElementById('activate');
                  let copied = false;
                  try {
                    if (navigator.clipboard && window.isSecureContext) { await navigator.clipboard.writeText(code.value); copied = true; }
                    else { code.focus(); code.select(); code.setSelectionRange(0, code.value.length); copied = document.execCommand('copy'); }
                  } catch (_) {}
                  if (copied) { window.location.assign(link.href); }
                  else { code.focus(); code.select(); document.getElementById('status').textContent = 'Copy the selected code manually, then tap Open Trakt activation page.'; }
                };
                </script>
            """.trimIndent()
        }
        return """<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">$refresh<title>Connect Trakt · CloudStream Next</title><style>
            *{box-sizing:border-box}body{font:16px/1.55 system-ui,sans-serif;background:#11161d;color:#eef3f8;margin:0;padding:24px 16px}main{max-width:500px;margin:3vh auto}h1{font-size:30px;line-height:1.15;margin:6px 0 24px}h2{font-size:23px;line-height:1.25;margin:0 0 12px}p{margin:0 0 16px}a{color:#9edce4}a:focus-visible,button:focus-visible,input:focus-visible{outline:3px solid #9edce4;outline-offset:3px}.brand{color:#9edce4;font-size:13px;font-weight:700;letter-spacing:1px;text-transform:uppercase}.panel{background:#1b222c;border:1px solid #35404c;border-radius:16px;padding:24px}.steps{display:grid;grid-template-columns:repeat(4,1fr);gap:8px;list-style:none;padding:0;margin:0 0 24px}.steps li{display:flex;flex-direction:column;align-items:center;text-align:center;gap:6px}.steps span{display:grid;place-items:center;width:34px;height:34px;border-radius:50%;border:1px solid #596879;color:#b9c3cf}.steps .current span{background:#9edce4;color:#102124;border-color:#9edce4;font-weight:700}.steps .done span{border-color:#9edce4;color:#9edce4}.steps .current small{color:#f4f7fa;font-weight:700}.steps small{font-size:12px}.action,button,input{font:inherit;width:100%;border-radius:8px;padding:13px 15px;margin:8px 0;min-height:48px}.action,button{display:block;text-align:center;text-decoration:none;font-weight:650;cursor:pointer}.primary{background:#9edce4;border:1px solid #9edce4;color:#102124}.secondary{border:1px solid #627483;background:transparent;color:#e4edf5}.skip{display:block;text-align:center;font-size:14px;margin:18px 0 0}label{font-weight:600}input{border:1px solid #66717c;background:#11161d;color:#fff}.activation-code{text-align:center;font-size:25px;font-weight:700;letter-spacing:3px}.instructions{padding-left:22px;margin:18px 0}.instructions li{padding-left:3px;margin-bottom:12px}code{overflow-wrap:anywhere;color:#b8e4ed}.note,footer{font-size:13px;color:#b7c0c8}.note{border-left:2px solid #687e90;padding-left:12px;margin:16px 0}.error{color:#ffc7c3;border-left:3px solid #f08080;padding-left:12px}.loading{height:4px;background:#9edce4;border-radius:4px;animation:pulse 1.4s ease-in-out infinite alternate}@keyframes pulse{from{opacity:.35}to{opacity:1}}small{color:#b7c0c8}footer{margin-top:20px;text-align:center}@media(max-width:380px){.panel{padding:16px}h1{font-size:26px}}
            </style></head><body><main><div class="brand">CloudStream Next</div><h1>Connect Trakt</h1><ol class="steps" aria-label="Setup progress, step $progress of 4">$steps</ol><section class="panel">$content</section><footer>Temporary setup page hosted on your TV. Use a trusted local network.<br>CloudStream Next uses Trakt but is not endorsed or certified by Trakt.</footer></main></body></html>""".trimIndent()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { listener.close() }
            runCatching { currentSocket?.close() }
        }
    }

    companion object {
        internal fun isOfficialActivationUrl(value: String): Boolean = runCatching {
            val uri = URI(value)
            uri.scheme == "https" && uri.host in setOf("trakt.tv", "auth.trakt.tv") &&
                uri.userInfo == null && uri.port in setOf(-1, 443) && !uri.path.isNullOrBlank()
        }.getOrDefault(false)

        private fun escape(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
    }
}
