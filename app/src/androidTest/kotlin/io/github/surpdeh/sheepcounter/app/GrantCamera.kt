package io.github.surpdeh.sheepcounter.app

import android.Manifest
import androidx.test.platform.app.InstrumentationRegistry

/** Keeps the system's permission dialog from covering the app. */
fun grantCamera() {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    instrumentation.uiAutomation.grantRuntimePermission(
        instrumentation.targetContext.packageName,
        Manifest.permission.CAMERA,
    )
}
