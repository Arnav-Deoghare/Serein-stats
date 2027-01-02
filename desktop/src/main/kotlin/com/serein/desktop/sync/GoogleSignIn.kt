package com.serein.desktop.sync

import com.serein.sync.GoogleAccount
import com.serein.sync.HttpProblem
import com.serein.sync.Secrets
import com.serein.sync.SignInNeeded
import com.serein.sync.encode
import com.serein.sync.json
import com.serein.sync.request
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.appdata"

/** Why signing in didn't work, in words for the person. */
class SignInFailed(message: String) : Exception(message)

/**
 * Signs in to Google in the person's own browser, and keeps only what Google calls a refresh token.
 * Google sends the browser back to this computer, to a port that is open only for that moment.
 *
 * [client] is google-client.json, which the person who builds Serein downloads from their Google Cloud
 * project. What it calls a secret isn't one: Google says so for desktop apps, because everyone who has the app has it.
 */
class GoogleSignIn(client: String, private val secrets: Secrets, private val browse: (URI) -> Unit,
    private val signInPage: String = "https://accounts.google.com/o/oauth2/v2/auth", private val tokenPage: String = "https://oauth2.googleapis.com/token") : GoogleAccount {

    private val clientId: String
    private val clientSecret: String
    private var token: String? = null
    private var until = 0L

    init {
        val installed = (json(client) as? Map<*, *>)?.get("installed") as? Map<*, *> ?: error("google-client.json isn't for a desktop app.")
        clientId = installed["client_id"] as String
        clientSecret = installed["client_secret"] as? String ?: ""
    }

    val isSignedIn get() = secrets.get(REFRESH) != null

    @Synchronized
    override fun token(rejected: String?): String {
        token?.let { if (it != rejected && System.currentTimeMillis() < until) return it }
        val refresh = secrets.get(REFRESH) ?: throw SignInNeeded()
        val answer = try { ask("grant_type" to "refresh_token", "refresh_token" to refresh) } catch (e: HttpProblem) {
            // Google ended the sign-in, such as after the person removed Serein from their account.
            if (e.code == 400 || e.code == 401) { secrets.set(REFRESH, null); throw SignInNeeded() }
            throw e
        }
        return keep(answer)
    }

    /** Opens the browser, and waits until the person is done there. */
    fun signIn(waitMillis: Int = 5 * 60_000) {
        val verifier = random(48)
        val state = random(24)
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { server ->
            val back = "http://127.0.0.1:${server.localPort}"
            val challenge = URL64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
            browse(URI("$signInPage?" + form("client_id" to clientId, "redirect_uri" to back, "response_type" to "code", "scope" to DRIVE_SCOPE,
                "code_challenge" to challenge, "code_challenge_method" to "S256", "state" to state, "access_type" to "offline", "prompt" to "consent")))
            val end = System.currentTimeMillis() + waitMillis
            while (true) {
                server.soTimeout = (end - System.currentTimeMillis()).coerceAtLeast(1).toInt()
                val socket = try { server.accept() } catch (e: SocketTimeoutException) { throw SignInFailed("Nobody signed in, so sync is still off.") }
                val answer = socket.use {
                    it.soTimeout = 5_000
                    // Something that connects and says nothing must not end the wait.
                    val line = try { it.getInputStream().bufferedReader().readLine() } catch (e: java.io.IOException) { null } ?: return@use null
                    val found = line.split(' ').getOrNull(1)?.substringAfter('?', "")?.split('&')?.filter { part -> '=' in part }
                        ?.associate { part -> part.substringBefore('=') to URLDecoder.decode(part.substringAfter('='), "UTF-8") }.orEmpty()
                    // Only Google knows the state, so anything else that calls here is ignored.
                    val real = found["state"] == state
                    val text = if (!real) "" else if ("code" in found) "You can close this page and go back to Serein." else "Serein wasn't connected. You can close this page."
                    val page = "<!doctype html><meta charset=utf-8><title>Serein</title><body style=\"font:18px system-ui;padding:3em\">$text".toByteArray()
                    runCatching {
                        it.getOutputStream().write("HTTP/1.1 ${if (real) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${page.size}\r\nConnection: close\r\n\r\n".toByteArray() + page)
                    }
                    found.takeIf { real }
                } ?: continue
                val code = answer["code"] ?: throw SignInFailed("Google didn't connect Serein to your Drive, so sync is still off.")
                val tokens = try {
                    ask("grant_type" to "authorization_code", "code" to code, "code_verifier" to verifier, "redirect_uri" to back)
                } catch (e: HttpProblem) {
                    System.err.println("Serein couldn't sign in: $e")
                    throw SignInFailed("Google refused the sign-in. Check google-client.json.")
                }
                if (DRIVE_SCOPE !in (tokens["scope"] as? String).orEmpty().split(' ')) throw SignInFailed("Serein needs the permission for its own data in Google Drive. Try again and allow it.")
                secrets.set(REFRESH, tokens["refresh_token"] as? String ?: throw SignInFailed("Google's answer was incomplete. Try again."))
                synchronized(this) { keep(tokens) }
                return
            }
        }
    }

    private fun keep(answer: Map<*, *>): String {
        until = System.currentTimeMillis() + ((answer["expires_in"] as? Double ?: 3600.0).toLong() - 120) * 1_000
        return (answer["access_token"] as String).also { token = it }
    }

    private fun ask(vararg values: Pair<String, String>) = json(String(request("POST", tokenPage,
        form("client_id" to clientId, "client_secret" to clientSecret, *values).toByteArray(), "application/x-www-form-urlencoded"))) as Map<*, *>

    private fun form(vararg values: Pair<String, String>) = values.joinToString("&") { (name, value) -> "$name=${encode(value)}" }
    private fun random(bytes: Int) = URL64.encodeToString(ByteArray(bytes).also { SecureRandom().nextBytes(it) })

    private companion object {
        const val REFRESH = "google"
        val URL64: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    }
}
