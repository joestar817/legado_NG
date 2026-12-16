package io.legado.app.ui.book.read.config

import android.content.DialogInterface
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.ai.AiBuiltinImageFeature
import io.legado.app.help.ai.AiImageGenerationClient
import io.legado.app.help.ai.ScenePictureStyleStore
import io.legado.app.help.ai.preferredSceneSize
import io.legado.app.help.ai.selectionKey
import io.legado.app.help.book.ReaderSceneIllustrations
import io.legado.app.help.book.ReaderScenePreferences
import io.legado.app.help.book.menuCapabilities
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.ReaderSceneSizeSelectRow
import io.legado.app.ui.book.read.ReaderSceneStyleSelectRow
import io.legado.app.ui.book.read.readFloatingGlassStyle
import io.legado.app.ui.config.AiConfigFragment
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.LocalNgDialogColorMode
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgDialogColorMode
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgFormGroup
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormPanel
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.NgSlider
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class ReadAiFeatureSettingsDialog : ReadSettingsDialogFragment() {
    companion object {
        private const val ARG_FROM_MORE = "fromReadMore"
        internal const val MORE_GLOBAL_SETTINGS_NAVIGATION = "readMoreGlobalAiSettingsNavigation"

        internal fun forMore() = ReadAiFeatureSettingsDialog().apply {
            arguments = Bundle().apply { putBoolean(ARG_FROM_MORE, true) }
        }
    }

    private var registered = false
    private val reader get() = activity as? ReadBookActivity

    override fun createReaderSettingsContent(): @Composable () -> Unit {
        val host = reader ?: return {}
        if (!registered) {
            host.bottomDialog++
            registered = true
        }
        val book = ReadBook.book?.takeIf { it.menuCapabilities.textContent }?.copy()
        return {
            ReaderAiSettings(
                book = book,
                onGlobal = { page ->
                    if (arguments?.getBoolean(ARG_FROM_MORE) == true) {
                        parentFragmentManager.setFragmentResult(MORE_GLOBAL_SETTINGS_NAVIGATION, Bundle.EMPTY)
                    }
                    dismissAllowingStateLoss()
                    host.openReaderAiSettings(page)
                },
                onSceneSelected = host::jumpToSavedSceneIllustration,
                onScenePreview = host::onSavedScenePreview,
                onSceneAppearanceChanged = host::onSceneAppearanceChanged,
            )
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        if (registered) reader?.let { it.bottomDialog = (it.bottomDialog - 1).coerceAtLeast(0) }
        registered = false
        super.onDismiss(dialog)
    }
}

private enum class AiSettingsPage { HOME, ILLUSTRATION, LIBRARY }

@Composable
private fun ReaderAiSettings(
    book: Book?,
    onGlobal: (String?) -> Unit,
    onSceneSelected: (ReaderSceneIllustrations.Saved, onUnavailable: () -> Unit) -> Unit,
    onScenePreview: (ReaderSceneIllustrations.Saved, onDeleted: () -> Unit) -> Unit,
    onSceneAppearanceChanged: (String) -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(AiSettingsPage.HOME) }
    var preferences by remember(book?.bookUrl) {
        mutableStateOf(book?.let { ReaderScenePreferences.load(it.bookUrl) } ?: ReaderScenePreferences())
    }
    val context = LocalContext.current
    val styles = remember(context, book?.bookUrl) {
        if (book == null) emptyList() else ScenePictureStyleStore.available(context)
    }
    val chosenStyle = ScenePictureStyleStore.resolve(styles, preferences.styleId)
    val back = {
        page = when (page) {
            AiSettingsPage.HOME, AiSettingsPage.ILLUSTRATION -> AiSettingsPage.HOME
            else -> AiSettingsPage.ILLUSTRATION
        }
    }
    fun save(next: ReaderScenePreferences) {
        if (book == null || preferences == next) return
        val relayout = preferences.heightLimitPercent != next.heightLimitPercent ||
            preferences.hideSavedInText != next.hideSavedInText
        ReaderScenePreferences.save(book.bookUrl, next)
        preferences = next
        if (relayout) onSceneAppearanceChanged(book.bookUrl)
    }

    val isHome = page == AiSettingsPage.HOME
    BackHandler(enabled = !isHome, onBack = back)
    val title = when (page) {
        AiSettingsPage.HOME -> R.string.read_ai_feature_settings
        AiSettingsPage.ILLUSTRATION -> R.string.read_scene_book_settings
        AiSettingsPage.LIBRARY -> R.string.read_scene_library
    }
    ReadSettingsDrawer(title = stringResource(title), onBack = if (isHome) null else back) {
        when (page) {
            AiSettingsPage.HOME -> {
                if (book != null) {
                    NgFormGroup(stringResource(R.string.read_settings_current_book)) {
                        AiSettingsLink(
                            stringResource(R.string.read_scene_book_settings),
                            R.drawable.ic_ai_model_image,
                            onClick = { page = AiSettingsPage.ILLUSTRATION },
                        )
                    }
                    androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
                }
                NgFormGroup(stringResource(R.string.read_ai_global_settings)) {
                    GlobalAiSettings.entries.forEachIndexed { index, route ->
                        if (index > 0) NgFormGroupDivider()
                        AiSettingsLink(stringResource(route.title), route.icon) { onGlobal(route.page) }
                    }
                }
            }
            AiSettingsPage.ILLUSTRATION -> NgFormGroup(
                stringResource(R.string.read_scene_current_book, book?.name.orEmpty())
            ) {
                SwitchSettingRow(
                    title = stringResource(R.string.read_scene_use_avatar_reference),
                    checked = preferences.avatarReference,
                    onCheckedChange = { save(preferences.copy(avatarReference = it)) },
                    leadingIconRes = R.drawable.ic_read_menu_characters,
                    modifier = Modifier.padding(horizontal = 14.dp),
                    variant = SwitchSettingRowVariant.NAVIGATION_GROUP,
                )
                NgFormGroupDivider()
                ReaderSceneStyleSelectRow(styles, chosenStyle) { style ->
                    save(preferences.copy(styleId = style?.id, lastStandardStyleId = null))
                }
                val sizeChoices by produceState(emptyList(), book?.bookUrl) {
                    value = withContext(IO) {
                        AiImageGenerationClient.targetFor(AiBuiltinImageFeature.SCENE_ILLUSTRATION)?.sizes.orEmpty()
                    }
                }
                if (sizeChoices.isNotEmpty()) {
                    NgFormGroupDivider()
                    ReaderSceneSizeSelectRow(
                        sizeChoices, sizeChoices.preferredSceneSize(preferences.imageSizeKey),
                        stringResource(R.string.read_scene_default_image_size),
                        leadingIconRes = R.drawable.ic_reader_scene_settings_image,
                    ) { size -> save(preferences.copy(imageSizeKey = size.selectionKey)) }
                }
                NgFormGroupDivider()
                SwitchSettingRow(
                    title = stringResource(R.string.read_scene_simple),
                    checked = preferences.simple,
                    onCheckedChange = { save(preferences.copy(simple = it)) },
                    leadingIconRes = R.drawable.ic_fast_forward,
                    modifier = Modifier.padding(horizontal = 14.dp),
                    variant = SwitchSettingRowVariant.NAVIGATION_GROUP,
                )
                NgFormGroupDivider()
                ReaderSceneHeightRow(preferences.heightLimitPercent) { height ->
                    save(preferences.copy(heightPercent = height))
                }
                NgFormGroupDivider()
                AiSettingsLink(stringResource(R.string.read_scene_library), R.drawable.ic_ai_model_image) {
                    page = AiSettingsPage.LIBRARY
                }
            }
            AiSettingsPage.LIBRARY -> ReaderSceneLibrary(
                bookUrl = book?.bookUrl,
                showInText = !preferences.hideSavedInText,
                onShowInTextChanged = { save(preferences.copy(hideSavedInText = !it)) },
                onSceneSelected = onSceneSelected,
                onScenePreview = onScenePreview,
            )
        }
    }
}

@Composable
private fun ReaderSceneHeightRow(height: Int, onHeightChanged: (Int) -> Unit) {
    val title = stringResource(R.string.read_scene_height)
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    var draft by remember(height) { mutableIntStateOf(height) }
    val minimum = ReaderScenePreferences.MIN_HEIGHT_PERCENT
    val maximum = ReaderScenePreferences.MAX_HEIGHT_PERCENT
    ReadFormSliderRow(title, "$draft%", 114.dp * fontScale, 42.dp * fontScale, Color(NgTheme.colors.onSurface)) { modifier ->
        NgSlider(
            value = draft.toFloat(),
            onValueChange = { draft = it.roundToInt() },
            valueRange = minimum.toFloat()..maximum.toFloat(),
            steps = (maximum - minimum) / 5 - 1,
            visualSteps = 0,
            onValueChangeFinished = { onHeightChanged(draft) },
            modifier = modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
private fun ReaderSceneLibrary(
    bookUrl: String?,
    showInText: Boolean,
    onShowInTextChanged: (Boolean) -> Unit,
    onSceneSelected: (ReaderSceneIllustrations.Saved, onUnavailable: () -> Unit) -> Unit,
    onScenePreview: (ReaderSceneIllustrations.Saved, onDeleted: () -> Unit) -> Unit,
) {
    var revision by remember { mutableStateOf(0) }
    var unavailable by remember { mutableStateOf<ReaderSceneIllustrations.Saved?>(null) }
    val illustrations by produceState(emptyList(), bookUrl, revision) {
        value = if (bookUrl == null) emptyList() else withContext(IO) {
            ReaderSceneIllustrations.saved(bookUrl, appDb.bookChapterDao.getChapterList(bookUrl))
        }
    }
    NgFormPanel {
        SwitchSettingRow(
            title = stringResource(R.string.read_scene_show_in_text),
            checked = showInText,
            onCheckedChange = onShowInTextChanged,
            leadingIconRes = R.drawable.ic_reader_scene_settings_image,
            modifier = Modifier.padding(horizontal = 14.dp),
            variant = SwitchSettingRowVariant.NAVIGATION_GROUP,
        )
        NgFormGroupDivider()
        if (illustrations.isEmpty()) Text(stringResource(R.string.read_scene_library_empty), Modifier.padding(14.dp))
        illustrations.forEachIndexed { index, saved ->
            if (index > 0) NgFormGroupDivider()
            AiSettingsLink(saved.chapter.title, R.drawable.ic_ai_model_image,
                stringResource(if (saved.fromPreviousSource) R.string.reader_scene_previous_source
                    else R.string.reader_scene_paragraph, saved.paragraph + 1)) {
                if (showInText) onSceneSelected(saved) { unavailable = saved }
                else onScenePreview(saved) { revision++ }
            }
        }
    }
    unavailable?.let { saved ->
        CompositionLocalProvider(LocalNgDialogColorMode provides NgDialogColorMode.INHERIT_HOST) {
            NgActionDialogWindow(onDismiss = { unavailable = null }) {
                NgDialogPanel(
                    title = stringResource(R.string.read_scene_location_unavailable),
                    actions = listOf(
                        NgPanelAction(stringResource(R.string.close), { unavailable = null }),
                        NgPanelAction(
                            stringResource(R.string.read_scene_view_original),
                            {
                                unavailable = null
                                onScenePreview(saved) { revision++ }
                            },
                            variant = NgButtonVariant.PRIMARY,
                        ),
                    ),
                    style = readFloatingGlassStyle(),
                ) {}
            }
        }
    }
}

@Composable
private fun AiSettingsLink(
    title: String,
    icon: Int,
    summary: String? = null,
    onClick: () -> Unit,
) {
    androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = 14.dp)) {
        EditorNavigationRow(title = title, summary = summary, color = Color(NgTheme.colors.onSurface),
            leadingIconRes = icon, onClick = onClick)
    }
}

private enum class GlobalAiSettings(val title: Int, val icon: Int, val page: String?) {
    PURIFY(R.string.ai_purify_settings, R.drawable.ic_ai_purify, AiConfigFragment.PAGE_PURIFY),
    CHARACTER(R.string.ai_character_card, R.drawable.ic_read_menu_characters, AiConfigFragment.PAGE_CHARACTER_CARD),
    SCENE(R.string.ai_scene_illustration, R.drawable.ic_ai_model_image, AiConfigFragment.PAGE_SCENE_ILLUSTRATION),
    ALOUD(R.string.ai_read_aloud, R.drawable.ic_ai_capability_tts, AiConfigFragment.PAGE_READ_ALOUD),
    ALL(R.string.read_ai_all_settings, R.drawable.ic_manga_menu_settings, null),
}
