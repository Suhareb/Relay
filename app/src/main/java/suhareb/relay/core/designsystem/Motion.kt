package suhareb.relay.core.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Fades and slides content in the first time it appears, staggered by [index].
 * Once shown it stays shown (also after scrolling away and back, or switching tabs).
 */
@Composable
fun Appear(index: Int, content: @Composable () -> Unit) {
    var shown by rememberSaveable { mutableStateOf(false) }
    val state = remember { MutableTransitionState(shown).apply { targetState = true } }
    LaunchedEffect(Unit) { shown = true }
    val delay = minOf(index, 8) * 45
    AnimatedVisibility(
        visibleState = state,
        enter = fadeIn(tween(320, delayMillis = delay)) +
            slideInVertically(tween(340, delayMillis = delay, easing = FastOutSlowInEasing)) { it / 12 }
    ) { content() }
}

/** Like `item`, but with the staggered entrance animation. */
fun LazyListScope.animatedItem(index: Int, content: @Composable LazyItemScope.() -> Unit) {
    item { Appear(index) { content() } }
}
