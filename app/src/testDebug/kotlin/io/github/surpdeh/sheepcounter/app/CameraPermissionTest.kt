package io.github.surpdeh.sheepcounter.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraPermissionTest {
    @Test
    fun grantedCameraNeedsNoSettings() {
        assertFalse(isDialogBlocked(isGranted = true, rationaleBefore = false, rationaleAfter = false))
        assertFalse(isDialogBlocked(isGranted = true, rationaleBefore = true, rationaleAfter = false))
    }

    @Test
    fun firstRefusalCanBeAskedAgain() =
        assertFalse(isDialogBlocked(isGranted = false, rationaleBefore = false, rationaleAfter = true))

    @Test
    fun secondRefusalStaysInTheApp() =
        assertFalse(isDialogBlocked(isGranted = false, rationaleBefore = true, rationaleAfter = false))

    @Test
    fun requestAfterTwoRefusalsNeedsSettings() =
        assertTrue(isDialogBlocked(isGranted = false, rationaleBefore = false, rationaleAfter = false))
}
