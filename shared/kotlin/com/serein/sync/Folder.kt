package com.serein.sync

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A file in the shared folder. [createdAt] comes from the folder's own clock, so it's the same for every device. */
class RemoteFile(val id: String, val name: String, val createdAt: String)

/** The place that all paired devices can reach. Files are only ever added and deleted, never changed. */
interface SyncFolder {
    fun list(): List<RemoteFile>
    /** Null when the file was deleted meanwhile. */
    fun read(file: RemoteFile): ByteArray?
    fun create(name: String, data: ByteArray)
    /** Fine when it's already gone. */
    fun delete(file: RemoteFile)
}

/** Google wants the person to sign in again. */
class SignInNeeded : IOException("Sign in to Google again.")

/** A request that was answered with an error. */
class HttpProblem(val code: Int, body: String) : IOException("Error $code: ${body.take(300)}")

/** Gives out what Google needs to see with every request. */
interface GoogleAccount {
    /** [rejected] is one that Google no longer takes. Throws [SignInNeeded] when only the person can help. */
    fun token(rejected: String? = null): String
}

/** The app data folder in someone's Google Drive. It's hidden there, and only Serein can open it. */
class DriveFolder(private val account: GoogleAccount, private val server: String = "https://www.googleapis.com") : SyncFolder {
    override fun list(): List<RemoteFile> = buildList {
        var page: String? = null
        do {
            val answer = json(String(ask("GET", "/drive/v3/files?spaces=appDataFolder&pageSize=1000&orderBy=createdTime" +
                "&fields=" + encode("nextPageToken,files(id,name,createdTime)") + (page?.let { "&pageToken=" + encode(it) } ?: "")))) as Map<*, *>
            (answer["files"] as? List<*>).orEmpty().forEach {
                val file = it as Map<*, *>
                add(RemoteFile(file["id"] as String, file["name"] as String, file["createdTime"] as String))
            }
            page = answer["nextPageToken"] as? String
        } while (page != null)
    }

    override fun read(file: RemoteFile): ByteArray? = unlessGone { ask("GET", "/drive/v3/files/${encode(file.id)}?alt=media") }

    override fun create(name: String, data: ByteArray) {
        require(name.all { it.isLetterOrDigit() || it == '-' })
        val edge = "serein-" + Primitives.hex(Primitives.randomBytes(16))
        val body = ("--$edge\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{\"name\":\"$name\",\"parents\":[\"appDataFolder\"]}\r\n" +
            "--$edge\r\nContent-Type: application/octet-stream\r\n\r\n").toByteArray() + data + "\r\n--$edge--\r\n".toByteArray()
        ask("POST", "/upload/drive/v3/files?uploadType=multipart&fields=id", body, "multipart/related; boundary=$edge")
    }

    override fun delete(file: RemoteFile) { unlessGone { ask("DELETE", "/drive/v3/files/${encode(file.id)}") } }

    private fun <T> unlessGone(work: () -> T): T? = try { work() } catch (e: HttpProblem) { if (e.code == 404) null else throw e }

    private fun ask(method: String, path: String, body: ByteArray? = null, type: String? = null): ByteArray {
        val token = account.token()
        fun send(token: String) = request(method, server + path, body, type, token)
        return try { send(token) } catch (e: HttpProblem) {
            if (e.code != 401) throw e
            try { send(account.token(rejected = token)) } catch (e: HttpProblem) { throw if (e.code == 401) SignInNeeded() else e }
        }
    }
}

internal fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

internal fun request(method: String, url: String, body: ByteArray? = null, type: String? = null, token: String? = null): ByteArray {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = method
        connection.connectTimeout = 20_000
        connection.readTimeout = 60_000
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", type)
            connection.outputStream.use { it.write(body) }
        }
        val code = connection.responseCode
        if (code !in 200..299) throw HttpProblem(code, connection.errorStream?.use { it.readBytes() }?.let(::String).orEmpty())
        return connection.inputStream.use { it.readBytes() }
    } finally {
        connection.disconnect()
    }
}

/** Reads JSON into maps, lists, text, numbers, booleans and null. The phone and the computer have no reader in common. */
internal fun json(text: String): Any? {
    var at = 0
    fun fail(): Nothing = throw IOException("Google's answer couldn't be read.")
    fun space() { while (at < text.length && text[at].isWhitespace()) at++ }
    fun next(): Char { space(); return text.getOrNull(at) ?: fail() }
    fun take(ch: Char) { if (next() != ch) fail(); at++ }
    fun string(): String {
        take('"')
        val out = StringBuilder()
        while (true) {
            when (val ch = text.getOrNull(at++) ?: fail()) {
                '"' -> return out.toString()
                '\\' -> when (val code = text.getOrNull(at++) ?: fail()) {
                    'n' -> out.append('\n'); 't' -> out.append('\t'); 'r' -> out.append('\r'); 'b' -> out.append('\b'); 'f' -> out.append('\u000c')
                    'u' -> { out.append((text.substring(at, minOf(at + 4, text.length)).toIntOrNull(16) ?: fail()).toChar()); at += 4 }
                    else -> out.append(code)
                }
                else -> out.append(ch)
            }
        }
    }
    fun value(): Any? = when (next()) {
        '"' -> string()
        '{' -> buildMap {
            at++
            if (next() == '}') at++ else while (true) {
                val name = string()
                take(':')
                put(name, value())
                if (next() == ',') at++ else { take('}'); break }
            }
        }
        '[' -> buildList {
            at++
            if (next() == ']') at++ else while (true) {
                add(value())
                if (next() == ',') at++ else { take(']'); break }
            }
        }
        else -> {
            val start = at
            while (at < text.length && text[at] !in ",]} \r\n\t") at++
            when (val word = text.substring(start, at)) { "true" -> true; "false" -> false; "null" -> null; else -> word.toDoubleOrNull() ?: fail() }
        }
    }
    return value()
}
