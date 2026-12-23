package io.legado.app.ui.design.components.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A scroll viewport may receive different measure constraints from a wrap-content parent.
 * Keep the first valid page boundary independent of those constraints. A real window/font
 * configuration change creates a new instance; temporary limits (e.g. IME) only clamp it.
 */
@Stable
internal class NgStableDialogViewport {
    private var preferredHeight by mutableStateOf<Dp?>(null)
    val isInitialized: Boolean get() = preferredHeight != null

    fun resolve(initial: Dp, available: Dp): Dp =
        minOf(preferredHeight ?: initial, available).coerceAtLeast(0.dp)

    fun capture(height: Dp) {
        if (preferredHeight == null && height.value.isFinite() && height > 0.dp) {
            preferredHeight = height
        }
    }
}

@Composable
internal fun rememberNgStableDialogViewport(width: Dp, contentKey: Any? = null): NgStableDialogViewport {
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(
        config.screenWidthDp, config.screenHeightDp, width,
        density.density, density.fontScale, contentKey,
    ) { NgStableDialogViewport() }
}
