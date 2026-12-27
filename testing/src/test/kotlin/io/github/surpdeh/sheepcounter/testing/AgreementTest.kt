package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Detection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgreementTest {
    private val desktop = DesktopReference.detections("yolo26s")

    @Test
    fun `the desktop model agrees with itself`() {
        assertTrue(desktop.isNotEmpty())
        assertTrue(Agreement(desktop, desktop).isWithinTolerance)
    }

    @Test
    fun `a shifted box is out of tolerance`() {
        val shifted = desktop.map { it.copy(box = it.box.run { BoundingBox(left + .03f, top, right + .03f, bottom) }) }
        val agreement = Agreement(desktop, shifted)
        assertEquals(.03f, agreement.worstEdge, 1e-4f)
        assertFalse(agreement.isWithinTolerance)
    }

    @Test
    fun `a missing or an invented object is unmatched`() {
        val cat = desktop.first { it.label == "cat" }
        val dog = Detection(cat.box, "dog", .9f)
        assertEquals(listOf("cat", "dog"), Agreement(desktop, desktop - cat + dog).unmatched)
    }

    @Test
    fun `a faint extra object is allowed`() {
        val faint = Detection(BoundingBox(0f, 0f, .1f, .1f), "dog", .3f)
        assertTrue(Agreement(desktop, desktop + faint).isWithinTolerance)
    }
}
