package com.pulsesweeper.fx

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/** Permission-free haptics via View.performHapticFeedback. */
class Haptics(private val view: View) {
    var enabled = true

    fun tick() = perform(HapticFeedbackConstants.KEYBOARD_TAP)

    fun flag() = perform(HapticFeedbackConstants.LONG_PRESS)

    fun heavy() = perform(
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS,
    )

    fun success() = perform(
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
    )

    private fun perform(constant: Int) {
        if (enabled) view.performHapticFeedback(constant)
    }
}
