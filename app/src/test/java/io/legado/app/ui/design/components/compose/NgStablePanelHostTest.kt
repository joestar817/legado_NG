package io.legado.app.ui.design.components.compose

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.ui.book.read.config.showReadComposeDialog
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.ui.widget.dialog.applyNgStablePanelWindow
import io.legado.app.ui.widget.dialog.setNgStablePanelContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi", application = InterfaceFontTestApplication::class)
class NgStablePanelHostTest {
    @get:Rule val compose = createComposeRule()

    class ListDialog : DialogFragment() {
        val loaded = mutableStateOf(false)

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) =
            ComposeView(requireContext()).also { view ->
                setNgStablePanelContent(view) {
                    Box(Modifier.width(240.dp).height(if (loaded.value) 440.dp else 112.dp).testTag("list"))
                }
            }

        override fun onStart() {
            super.onStart()
            applyNgStablePanelWindow(NG_ACTION_DIALOG_MARGIN_DP)
        }
    }

    @Test
    fun loadingAndLoadedListsKeepTheFragmentWindowAndPanelCenter() {
        Robolectric.buildActivity(FragmentActivity::class.java).use { controller ->
            val dialog = ListDialog()
            dialog.showNow(controller.setup().get().supportFragmentManager, "list")
            try {
                val list = compose.onNodeWithTag("list")
                val before = list.fetchSemanticsNode().boundsInRoot
                for (loaded in listOf(true, false)) {
                    compose.runOnIdle { dialog.loaded.value = loaded }
                    val after = list.fetchSemanticsNode().boundsInRoot
                    assertEquals(MATCH_PARENT, dialog.requireDialog().window!!.attributes.height)
                    assertEquals(before.center.y, after.center.y, 1f)
                    val height = if (loaded) 440.dp else 112.dp
                    assertEquals(with(compose.density) { height.toPx() }, after.height, 1f)
                }
            } finally {
                dialog.dismissNow()
            }
        }
    }

    @Test
    fun bottomAndCenterPanelAnchorsRemainStableWhenHeightChanges() {
        val height = mutableStateOf(100.dp)
        val alignment = mutableStateOf<Alignment>(Alignment.BottomCenter)
        compose.setContent {
            Box(Modifier.size(width = 320.dp, height = 300.dp).testTag("window")) {
                NgStablePanelHost(alignment.value) {
                    Box(Modifier.width(240.dp).height(height.value).testTag("panel"))
                }
            }
        }
        val window = compose.onNodeWithTag("window").fetchSemanticsNode().boundsInRoot
        for (next in listOf(100.dp, 230.dp, 170.dp, 100.dp)) {
            compose.runOnIdle { height.value = next }
            val panel = compose.onNodeWithTag("panel").fetchSemanticsNode().boundsInRoot
            assertEquals(window.bottom, panel.bottom, 1f)
            assertEquals(window.center.x, panel.center.x, 1f)
        }
        compose.runOnIdle { alignment.value = Alignment.Center }
        for (next in listOf(100.dp, 230.dp, 170.dp, 100.dp)) {
            compose.runOnIdle { height.value = next }
            val panel = compose.onNodeWithTag("panel").fetchSemanticsNode().boundsInRoot
            assertEquals(window.center.y, panel.center.y, 1f)
        }
    }

    @Test
    fun readComponentDialogBottomVariantUsesStableWindow() {
        val snapshot = NgThemeResolver.resolve(
            NgLegacyThemeInput(
                primaryColor = 0xFFFFF1E8.toInt(),
                accentColor = 0xFF007D69.toInt(),
                backgroundColor = 0xFFFFF9F5.toInt(),
                bottomBackground = 0xFFFFF1E8.toInt(),
                errorColor = 0xFFB3261E.toInt(),
                isDark = false,
                isEInk = false,
            ),
        )
        Robolectric.buildActivity(FragmentActivity::class.java).use { controller ->
            val activity = controller.setup().get()
            val dialog = showReadComposeDialog(
                context = activity, marginDp = 0, bottomAligned = true, themeSnapshot = snapshot,
            ) { Box(Modifier.size(100.dp)) }
            try {
                assertEquals(MATCH_PARENT, dialog.window!!.attributes.height)
                assertEquals(MATCH_PARENT, dialog.window!!.attributes.width)
            } finally {
                dialog.dismiss()
            }
        }
    }
}
