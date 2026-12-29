package io.github.surpdeh.sheepcounter.feedback

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.rules.ExternalResource
import java.io.BufferedInputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** What goes wrong with one request. */
sealed interface Fault {
    /** The service answers this and does nothing. */
    data class Status(val code: Int, val body: String = """{"error":"made_up"}""") : Fault

    /** The connection breaks half way through what the phone sends. */
    data object DropsHalfWay : Fault

    /** The service does its work, but the connection breaks before the phone hears the answer. */
    data object LosesTheAnswer : Fault

    /** Nothing comes back until the phone gives up. */
    data object Hangs : Fault
}

/** A feedback service on this computer that behaves as `backend/feedback/README.md` says, with faults on request. */
class FakeService : ExternalResource() {
    private lateinit var server: ServerSocket
    private val opened = mutableMapOf<String, String>()
    private val videos = mutableMapOf<String, ByteArray>()
    private val faults = ArrayDeque<Pair<String, Fault>>()

    val url get() = "http://localhost:${server.localPort}"
    var key = "secret"

    /** False makes the service answer `queued`. */
    var isGitHubUp = true

    /** Each request as "open", "upload" or "submit", in order. */
    val requests: List<String> get() = synchronized(this) { log.toList() }
    private val log = mutableListOf<String>()

    /** The bodies of the reports that became an issue. */
    val issues: List<String> get() = synchronized(this) { filed.toList() }
    private val filed = mutableListOf<String>()
    private val filedIds = mutableListOf<String>()

    fun video(reportId: String): ByteArray? = synchronized(this) { videos[reportId] }

    /** The next [request] ("open", "upload" or "submit") fails this way. */
    fun failNext(request: String, fault: Fault) = synchronized(this) { faults.addLast(request to fault) }

    override fun before() {
        server = ServerSocket(0)
        thread(isDaemon = true) {
            while (true) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    return@thread
                }
                thread(isDaemon = true) { socket.use { runCatching { serve(it) } } }
            }
        }
    }

    override fun after() = server.close()

    private fun serve(socket: Socket) {
        val input = BufferedInputStream(socket.getInputStream())
        val head = generateSequence { input.line().ifEmpty { null } }.toList()
        val (method, path) = head.first().split(" ")
        val headers = head.drop(1).associate { it.substringBefore(":").lowercase() to it.substringAfter(":").trim() }
        val length = headers.getValue("content-length").toInt()
        val name = if (method == "PUT") "upload" else if (path.endsWith("/submit")) "submit" else "open"
        val fault = synchronized(this) {
            log += name
            faults.find { it.first == name }?.also { faults.remove(it) }?.second
        }
        if (fault == Fault.DropsHalfWay) {
            input.readNBytes(length / 2)
            return
        }
        val body = input.readNBytes(length)
        if (fault == Fault.Hangs) {
            input.read()
            return
        }
        val answer = if (fault is Fault.Status) fault else synchronized(this) { answer(name, path, headers, body) }
        if (fault == Fault.LosesTheAnswer) return
        val text = answer.body.encodeToByteArray()
        socket.getOutputStream().write("HTTP/1.1 ${answer.code} Made up\r\nContent-Length: ${text.size}\r\nConnection: close\r\n\r\n".encodeToByteArray() + text)
    }

    private fun answer(name: String, path: String, headers: Map<String, String>, body: ByteArray): Fault.Status {
        if (name == "upload") {
            check("authorization" !in headers) { "The key went to the bucket" }
            val id = path.substringAfterLast("/")
            if (headers["content-type"] != "video/mp4" || headers["content-length"] != declaredSize(id)) return Fault.Status(403)
            videos[id] = body
            return Fault.Status(200, "")
        }
        if (headers["authorization"] != "Bearer $key") return Fault.Status(401)
        if (name == "open") {
            val text = body.decodeToString()
            val id = Json.parseToJsonElement(text).jsonObject.getValue("reportId").jsonPrimitive.content
            val status = if (id in opened) 200 else 201
            if (opened.getOrPut(id) { text } != text) return Fault.Status(409, """{"error":"report_conflict"}""")
            if (id in filedIds) return progress(id)
            val upload = """{"method":"PUT","url":"$url/videos/$id","headers":{"Content-Type":"video/mp4","Content-Length":"${declaredSize(id)}"},"expiresAt":"2026-12-29T04:27:00Z"}"""
            return Fault.Status(status, """{"state":"awaiting_upload","upload":$upload}""")
        }
        val id = path.removeSuffix("/submit").substringAfterLast("/")
        if (id !in opened) return Fault.Status(404, """{"error":"not_found"}""")
        if (id !in filedIds) {
            if (id !in videos) return Fault.Status(409, """{"error":"upload_missing"}""")
            filedIds += id
            filed += opened.getValue(id)
        }
        return progress(id)
    }

    private fun declaredSize(id: String) =
        Json.parseToJsonElement(opened.getValue(id)).jsonObject.getValue("video").jsonObject.getValue("sizeBytes").jsonPrimitive.content

    private fun progress(id: String): Fault.Status {
        if (!isGitHubUp) return Fault.Status(202, """{"state":"queued"}""")
        val number = filedIds.indexOf(id) + 1
        return Fault.Status(200, """{"state":"filed","issue":{"number":$number,"url":"https://github.com/surpdeh/sheep-counter/issues/$number"}}""")
    }

    private fun BufferedInputStream.line() = buildString {
        while (true) {
            val next = read()
            if (next < 0) throw IOException("The request ended early")
            if (next == '\n'.code) return@buildString
            if (next != '\r'.code) append(next.toChar())
        }
    }
}
