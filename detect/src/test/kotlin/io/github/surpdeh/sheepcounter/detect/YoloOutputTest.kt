package io.github.surpdeh.sheepcounter.detect

import org.junit.Assert.assertEquals
import org.junit.Test

class YoloOutputTest {
    /** One candidate box, in fractions of the model's input. */
    private class Box(val x: Float, val y: Float, val width: Float, val height: Float, val cow: Float = 0f, val sheep: Float = 0f)

    private val square = Letterbox(640, 640, 640)

    private fun detect(vararg boxes: Box, letterbox: Letterbox = square) =
        YoloOutput(listOf("cow", "sheep"), inputSize = 640).detections(
            listOf(Box::x, Box::y, Box::width, Box::height, Box::cow, Box::sheep)
                .flatMap { row -> boxes.map(row) }
                .toFloatArray(),
            letterbox,
        )

    @Test
    fun `a box gets its best label and its edges`() {
        val found = detect(Box(.5f, .5f, .2f, .4f, cow = .3f, sheep = .8f)).single()
        assertEquals("sheep", found.label)
        assertEquals(.8f, found.confidence)
        assertEquals(.4f, found.box.left, 1e-5f)
        assertEquals(.3f, found.box.top, 1e-5f)
        assertEquals(.6f, found.box.right, 1e-5f)
        assertEquals(.7f, found.box.bottom, 1e-5f)
    }

    @Test
    fun `an animal that looks like a sheep and a cow gets one box`() {
        val found = detect(Box(.5f, .5f, .2f, .4f, cow = .6f), Box(.51f, .5f, .2f, .4f, sheep = .7f))
        assertEquals(listOf("sheep"), found.map { it.label })
    }

    @Test
    fun `sheep that partly hide each other keep a box each`() {
        val found = detect(Box(.5f, .5f, .2f, .4f, sheep = .6f), Box(.6f, .5f, .2f, .4f, sheep = .7f))
        assertEquals(2, found.size)
    }

    @Test
    fun `boxes too faint for the tracker are left out`() {
        assertEquals(1, detect(Box(.5f, .5f, .2f, .4f, sheep = .12f)).size)
        assertEquals(0, detect(Box(.5f, .5f, .2f, .4f, sheep = .08f)).size)
    }

    @Test
    fun `a box is measured against the frame and not the bars beside it`() {
        // A 4:3 frame fills the middle three quarters of the square, sideways or upright.
        val sideways = detect(Box(.5f, .3125f, .5f, .375f, sheep = .9f), letterbox = Letterbox(1280, 960, 640)).single().box
        assertEquals(.25f, sideways.left, 1e-5f)
        assertEquals(0f, sideways.top, 1e-5f)
        assertEquals(.75f, sideways.right, 1e-5f)
        assertEquals(.5f, sideways.bottom, 1e-5f)

        val upright = detect(Box(.3125f, .5f, .375f, .5f, sheep = .9f), letterbox = Letterbox(960, 1280, 640)).single().box
        assertEquals(0f, upright.left, 1e-5f)
        assertEquals(.25f, upright.top, 1e-5f)
        assertEquals(.5f, upright.right, 1e-5f)
        assertEquals(.75f, upright.bottom, 1e-5f)
    }

    @Test
    fun `a box stops at the edge of the frame`() {
        val box = detect(Box(.95f, .5f, .2f, .2f, sheep = .9f)).single().box
        assertEquals(1f, box.right)
    }
}
