package io.legado.app.ui.book.read

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import io.legado.app.ui.design.components.compose.LocalNgDialogColorMode
import io.legado.app.ui.design.components.compose.NgDialogColorMode
import io.legado.app.ui.design.components.compose.NgDrawerContentCardStyle
import io.legado.app.ui.design.components.compose.NgDrawerThemeProvider
import io.legado.app.ui.design.theme.NgDrawerPalette
import io.legado.app.ui.design.theme.NgThemeSnapshot

/** Match the card surface to the reader's own day/night palette. */
internal fun readingContentCardSnapshot(
    snapshot: NgThemeSnapshot,
    primaryStrengthPercent: Int,
): NgThemeSnapshot {
    val cardColor = NgDrawerPalette.resolveAdaptiveContentCardColor(
        snapshot = snapshot,
        primaryStrengthPercent = primaryStrengthPercent,
    )
    return snapshot.copy(colors = snapshot.colors.copy(cardContainer = cardColor))
}

@Composable
internal fun ReadDrawerContentTheme(
    snapshot: NgThemeSnapshot,
    primaryStrengthPercent: Int = ReadFloatingAppearanceState.primaryStrengthPercent,
    content: @Composable () -> Unit,
) {
    val cardSnapshot = remember(snapshot, primaryStrengthPercent) {
        readingContentCardSnapshot(snapshot, primaryStrengthPercent)
    }
    NgDrawerThemeProvider(
        snapshot = cardSnapshot,
        contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE,
        hasThemeProfile = false,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides Color(cardSnapshot.colors.onSurface),
            LocalNgDialogColorMode provides NgDialogColorMode.INHERIT_HOST,
            content = content,
        )
    }
}
