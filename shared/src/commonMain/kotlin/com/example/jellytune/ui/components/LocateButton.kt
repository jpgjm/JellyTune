package com.example.jellytune.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.example.jellytune.log.AppLog
import com.example.jellytune.resources.Res
import com.example.jellytune.resources.ic_my_location
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.vectorResource

/** The small button that scrolls back to the current track (same as MusicPlayer). Hidden when [index] < 0. */
@Composable
fun LocateButton(index: Int, where: String, modifier: Modifier = Modifier, scroll: suspend (Int) -> Unit) {
    if (index < 0) return
    val scope = rememberCoroutineScope()
    SmallFloatingActionButton(
        onClick = {
            AppLog.d("UI", "scroll to current track: $where index=$index")
            scope.launch { scroll(index) }
        },
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Icon(vectorResource(Res.drawable.ic_my_location), "Scroll to the current track")
    }
}

/** Items left to animate over after the jump: a long list isn't animated from end to end. */
private const val ANIMATED_DISTANCE = 5

/**
 * Scrolls so that item [index] is the first visible one: jumps close to it, then animates the last few items,
 * so it takes the same short time in a list of thousands (same as MusicPlayer).
 */
suspend fun LazyListState.scrollToCurrent(index: Int) {
    val first = firstVisibleItemIndex
    when {
        index > first + ANIMATED_DISTANCE -> scrollToItem(index - ANIMATED_DISTANCE)
        index < first - ANIMATED_DISTANCE -> scrollToItem(index + ANIMATED_DISTANCE)
    }
    animateScrollToItem(index)
}
