package io.github.surpdeh.sheepcounter.feedback

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

internal const val SERVICE_URL = "https://sheep-feedback.belllap.workers.dev"

/** What the service said, as far as the phone acts on it. `backend/feedback/README.md` lists every status. */
internal sealed interface Answer {
    data class SendVideo(val to: UploadAddress) : Answer

    /** [issue] is null while the service waits for GitHub. */
    data class Done(val issue: Issue?) : Answer

    data class Refused(val reason: FailureReason) : Answer

    /** The service does not have the report or its video, so begin with opening the report. */
    data object StartAgain : Answer

    data object TryLater : Answer
}

@Serializable
internal data class UploadAddress(val method: String, val url: String, val headers: Map<String, String>)

/**
 * The requests to the feedback service, one at a time. Each waits for its answer, and throws an [IOException] when there is none.
 * [connect] decides which network they use.
 */
internal class FeedbackService(
    private val url: String,
    private val key: TesterKey,
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    @Volatile
    private var isStopped = false

    @Volatile
    private var current: HttpURLConnection? = null

    fun open(report: Report, videoBytes: Long): Answer {
        val body = json.encodeToString(ReportBody(report, videoBytes)).encodeToByteArray()
        return request("$url/v1/reports", "POST", mapOf("Content-Type" to "application/json") + authorization, body.size.toLong(), { it.write(body) }) {
            when (responseCode) {
                200, 201, 202 -> progress(text())
                400, 413 -> Answer.Refused(FailureReason.Refused)
                401 -> Answer.Refused(FailureReason.KeyRefused)
                409 -> Answer.Refused(FailureReason.Conflict)
                else -> Answer.TryLater
            }
        }
    }

    /** Returns whether the whole video arrived. */
    fun upload(video: File, to: UploadAddress): Boolean = video.inputStream().use { input ->
        // The connection sets the length itself, and must not send it twice.
        val headers = to.headers.filterKeys { !it.equals("Content-Length", ignoreCase = true) }
        request(to.url, to.method, headers, video.length(), { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                if (isStopped) throw InterruptedIOException()
                output.write(buffer, 0, size)
            }
        }) { responseCode in 200..299 }
    }

    fun submit(reportId: String): Answer = request("$url/v1/reports/$reportId/submit", "POST", authorization, 0, {}) {
        when (responseCode) {
            200, 202 -> progress(text())
            401 -> Answer.Refused(FailureReason.KeyRefused)
            404, 409, 422 -> Answer.StartAgain
            else -> Answer.TryLater
        }
    }

    /** Ends the request in progress and refuses the next ones. Call it from any thread. */
    fun stop() {
        isStopped = true
        current?.disconnect()
    }

    private val authorization = mapOf("Authorization" to "Bearer ${key.secret}")

    private fun <T> request(
        url: String,
        method: String,
        headers: Map<String, String>,
        bytes: Long,
        write: (OutputStream) -> Unit,
        read: HttpURLConnection.() -> T,
    ): T {
        val connection = connect(URL(url)).apply {
            requestMethod = method
            headers.forEach(::setRequestProperty)
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 30_000
            readTimeout = 60_000
            doOutput = true
            // Without this, the whole video would go into memory first.
            setFixedLengthStreamingMode(bytes)
        }
        current = connection
        try {
            if (isStopped) throw InterruptedIOException()
            connection.outputStream.use(write)
            return connection.read()
        } finally {
            current = null
            connection.disconnect()
        }
    }

    private fun HttpURLConnection.text() = inputStream.use { it.readBytes().decodeToString() }

    /** A service that answers in a way that this version does not know may do better later. */
    private fun progress(body: String): Answer {
        val progress = try {
            json.decodeFromString<Progress>(body)
        } catch (_: SerializationException) {
            return Answer.TryLater
        }
        return when (progress.state) {
            "awaiting_upload" -> progress.upload?.let(Answer::SendVideo)
            "filed" -> progress.issue?.let { Answer.Done(Issue(it.number, it.url)) }
            "queued" -> Answer.Done(null)
            else -> null
        } ?: Answer.TryLater
    }

    @Serializable
    private data class Progress(val state: String, val upload: UploadAddress? = null, val issue: IssueBody? = null)

    @Serializable
    private data class IssueBody(val number: Int, val url: String)

    @Serializable
    private data class ReportBody(
        val reportId: String,
        val comment: String,
        val appVersion: String,
        val modelVersion: String,
        val phoneModel: String,
        val count: CountBody,
        val video: VideoBody,
    ) {
        constructor(report: Report, videoBytes: Long) : this(
            report.reportId,
            report.content.comment,
            report.content.appVersion,
            report.content.modelVersion,
            report.phoneModel,
            CountBody(report.content.tally.counted, report.content.tally.correction),
            VideoBody("video/mp4", videoBytes),
        )
    }

    @Serializable
    private data class CountBody(val automatic: Int, val corrections: Int)

    @Serializable
    private data class VideoBody(val contentType: String, val sizeBytes: Long)

    private companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
