package io.github.surpdeh.sheepcounter.feedback

import android.content.Context

/** Tests put the address of a service on the computer in the app's private file `feedback-url`. Only debug builds read it. */
internal fun serviceUrl(context: Context): String =
    context.filesDir.resolve("feedback-url").takeIf { it.exists() }?.readText()?.trim() ?: SERVICE_URL
