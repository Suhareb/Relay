package suhareb.relay.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString

@Composable
fun rememberCopier(): (String) -> Unit {
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHaptics.current
    return { text ->
        clipboard.setText(AnnotatedString(text))
        haptics.confirm()
    }
}
