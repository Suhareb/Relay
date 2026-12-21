package suhareb.relay.core.designsystem

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

/** Small, consistent haptic vocabulary. Respects Android's own touch-feedback setting and Relay's switch. */
class Haptics(private val view: View?, private val enabled: Boolean) {
    private fun fire(constant: Int) {
        if (enabled) view?.performHapticFeedback(constant)
    }

    /** Light tick: selections, tab changes. */
    fun tick() = fire(HapticFeedbackConstants.CLOCK_TICK)

    /** Firmer press: main buttons. */
    fun click() = fire(HapticFeedbackConstants.VIRTUAL_KEY)

    /** Success: connected, copied. */
    fun confirm() = fire(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)

    /** Failure: could not connect. */
    fun reject() = fire(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)

    fun toggle(on: Boolean) = fire(
        if (Build.VERSION.SDK_INT >= 34) {
            if (on) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.TOGGLE_OFF
        } else HapticFeedbackConstants.CLOCK_TICK
    )
}

val LocalHaptics = staticCompositionLocalOf { Haptics(null, false) }

@Composable
fun rememberHaptics(enabled: Boolean): Haptics {
    val view = LocalView.current
    return remember(view, enabled) { Haptics(view, enabled) }
}
