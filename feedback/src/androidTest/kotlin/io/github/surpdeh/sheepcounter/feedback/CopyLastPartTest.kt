package io.github.surpdeh.sheepcounter.feedback

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Cuts a made-up clip of 6 seconds that is turned a quarter and has a sync frame each second. */
@RunWith(AndroidJUnit4::class)
class CopyLastPartTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val whole = instrumentation.targetContext.cacheDir.resolve("whole.mp4")
    private val part = instrumentation.targetContext.cacheDir.resolve("part.mp4")

    private class Frame(val micros: Long, val isSync: Boolean, val bytes: List<Byte>)

    private class Clip(val rotation: Int, val frames: List<Frame>)

    @Before
    fun copyClip() {
        instrumentation.context.assets.open("turned.mp4").use { input -> whole.outputStream().use(input::copyTo) }
    }

    @After
    fun cleanUp() {
        whole.delete()
        part.delete()
    }

    @Test
    fun lastPartHasTheLastFramesFromASyncFrameOn() {
        val original = read(whole)
        for (share in listOf(.4, .5, .8)) {
            val limit = (whole.length() * share).toLong()
            copyLastPart(whole, part, limit) { false }
            assertTrue("${part.length()} bytes, and at most $limit", part.length() <= limit)
            val cut = read(part)
            val kept = original.frames.takeLast(cut.frames.size)
            assertTrue("${cut.frames.size} frames", cut.frames.size >= 15)
            assertEquals(original.rotation, cut.rotation)
            assertTrue(cut.frames.first().isSync)
            assertEquals(kept.map { it.bytes }, cut.frames.map { it.bytes })
            kept.zip(cut.frames).forEach { (before, after) ->
                assertEquals((before.micros - kept.first().micros).toDouble(), after.micros.toDouble(), 100.0)
            }
        }
    }

    @Test
    fun lastPartPlays() {
        copyLastPart(whole, part, whole.length() / 2) { false }
        val start = read(whole).frames.let { it[it.size - read(part).frames.size].micros }
        for (at in listOf(0L, 1_000_000L)) {
            val picture = picture(part, at)
            assertTrue("The picture lies on its side", picture.height > picture.width)
            assertTrue("Another picture at $at", picture.sameAs(picture(whole, start + at)))
        }
    }

    @Test
    fun limitBelowASecondIsAnError() {
        assertTrue(runCatching { copyLastPart(whole, part, 2_000) { false } }.exceptionOrNull() is IOException)
    }

    private fun read(file: File): Clip {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            assertEquals(1, extractor.trackCount)
            extractor.selectTrack(0)
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val frames = buildList {
                while (extractor.sampleTime >= 0) {
                    val size = extractor.readSampleData(buffer, 0)
                    val isSync = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                    add(Frame(extractor.sampleTime, isSync, buffer.array().take(size)))
                    extractor.advance()
                }
            }
            return Clip(extractor.getTrackFormat(0).getInteger(MediaFormat.KEY_ROTATION, 0), frames)
        } finally {
            extractor.release()
        }
    }

    private fun picture(file: File, micros: Long): Bitmap = MediaMetadataRetriever().use {
        it.setDataSource(file.path)
        val picture = it.getFrameAtTime(micros, MediaMetadataRetriever.OPTION_CLOSEST)
        assertNotNull("No picture at $micros", picture)
        picture!!
    }
}
