package io.github.surpdeh.sheepcounter.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect

internal class CameraPermission(val isGranted: Boolean, val request: () -> Unit)

/** Asks for the camera once per launch if needed, and again on each [CameraPermission.request]. */
@Composable
internal fun rememberCameraPermission(): CameraPermission {
    val activity = checkNotNull(LocalActivity.current)
    var isGranted by remember { mutableStateOf(activity.hasCameraPermission()) }
    var hasAsked by rememberSaveable { mutableStateOf(false) }
    // Set only while a request that the user tapped for is open. The request at launch never opens the settings.
    var rationaleBefore by rememberSaveable { mutableStateOf<Boolean?>(null) }

    val launcher = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        isGranted = granted
        val before = rationaleBefore ?: return@rememberLauncherForActivityResult
        rationaleBefore = null
        if (isDialogBlocked(granted, before, activity.showsCameraRationale())) activity.openAppSettings()
    }
    LifecycleResumeEffect(activity) {
        isGranted = activity.hasCameraPermission()
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        if (!isGranted && !hasAsked) {
            hasAsked = true
            launcher.launch(Manifest.permission.CAMERA)
        }
    }
    return CameraPermission(isGranted) {
        rationaleBefore = activity.showsCameraRationale()
        launcher.launch(Manifest.permission.CAMERA)
    }
}

/**
 * Whether Android refused a request without showing its dialog, which it does not report.
 * It asks for a rationale after the first refusal and stops once it no longer shows the dialog.
 */
internal fun isDialogBlocked(isGranted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean) =
    !isGranted && !rationaleBefore && !rationaleAfter

private fun Activity.hasCameraPermission() =
    checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun Activity.showsCameraRationale() = shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)

private fun Activity.openAppSettings() =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
