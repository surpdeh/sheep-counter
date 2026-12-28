package io.github.surpdeh.sheepcounter.app

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.content.edit
import io.github.surpdeh.sheepcounter.counting.CountedFrame
import io.github.surpdeh.sheepcounter.counting.Crossing
import io.github.surpdeh.sheepcounter.counting.Direction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The vibration on each count. It is off until the user turns it on, and the phone remembers the choice. */
class CountVibration(context: Context) {
    private val choices = context.getSharedPreferences("choices", Context.MODE_PRIVATE)
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val on = MutableStateFlow(choices.getBoolean(KEY, false))
    val isOn: StateFlow<Boolean> = on.asStateFlow()

    fun toggle() {
        on.value = !on.value
        choices.edit { putBoolean(KEY, on.value) }
        if (on.value) vibrate()
    }

    /** Animals that pass in the same frame share one vibration. */
    fun follow(counted: CountedFrame) {
        if (on.value && counted.events.any { it is Crossing && it.direction == Direction.FORWARD }) vibrate()
    }

    private fun vibrate() = vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))

    private companion object {
        const val KEY = "vibrate-on-count"
    }
}
