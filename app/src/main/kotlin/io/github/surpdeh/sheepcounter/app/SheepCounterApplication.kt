package io.github.surpdeh.sheepcounter.app

import android.app.Application
import io.github.surpdeh.sheepcounter.feedback.Feedback
import io.github.surpdeh.sheepcounter.feedback.FeedbackOwner

class SheepCounterApplication : Application(), FeedbackOwner {
    override val feedback by lazy { Feedback(this) }
}
