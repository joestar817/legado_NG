package io.legado.app.ui.book.character

import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookCharacterDao.ActiveVoiceStage
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.help.ai.VoiceStageStore
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.BookTtsAutomationConfig
import io.legado.app.help.tts.BookTtsCastingCoordinator
import io.legado.app.help.tts.VoiceUse
import io.legado.app.help.tts.voiceWorkKey
import io.legado.app.ui.config.ReadAloudVoiceActions
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.config.TtsSheetLaunchDebouncer
import io.legado.app.ui.design.components.compose.NgActionMenuHostBinding
import io.legado.app.ui.design.components.compose.showNgConfirmationDialog
import io.legado.app.ui.design.components.compose.showNgMessageDialog
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.utils.observeEvent
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

open class BookCharacterTtsActivity : BaseActivity<NgActionMenuHostBinding>(),
    BookCharacterEditDialog.Callback {

    override val binding by viewBinding(NgActionMenuHostBinding::inflate)
    override val bindNgToolbarMenu: Boolean = false
    protected open val isCharacterPool: Boolean = false
    private val cardClickDebouncer = TtsSheetLaunchDebouncer()
    private lateinit var workKey: String
    private var bookName: String = ""
    private var bookAuthor: String = ""
    private var bookUrl: String? = null
    private var snapshot = Snapshot()
    private var voiceCatalogJob: Job? = null
    private var renderedRows: List<Row> = emptyList()
    private var uiRows by mutableStateOf<List<BookCharacterTtsUiRow>>(emptyList())
    private var disabledRoles by mutableStateOf<List<DisabledRoleUiItem>>(emptyList())
    private var routeWarningVisible by mutableStateOf(false)
    private var disabledRoleDialogVisible by mutableStateOf(false)
    private var poolPickerVisible by mutableStateOf(false)
    private var poolChoices by mutableStateOf<List<BookCharacterTtsUiRow>>(emptyList())
    private var scrollTargetKey by mutableStateOf<String?>(null)
    private var pendingCharacterId: Long? = null
    private var reassigning by mutableStateOf(false)

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        bookName = intent.getStringExtra(BookCharacterActivity.EXTRA_BOOK_NAME).orEmpty()
        bookAuthor = intent.getStringExtra(BookCharacterActivity.EXTRA_BOOK_AUTHOR).orEmpty()
        bookUrl = intent.getStringExtra(BookCharacterActivity.EXTRA_BOOK_URL)
        workKey = intent.getStringExtra(BookCharacterActivity.EXTRA_WORK_KEY)
            ?: BookCharacterProfile.workKey(bookName, bookAuthor)
        appDb.bookCharacterDao.getOrCreateProfile(bookName, bookAuthor, bookUrl)
        initContent()
        observeData()
    }

    private fun initContent() {
        binding.composeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
        )
        binding.setContent {
            NgAppTheme {
                BookCharacterTtsScreen(
                    isCharacterPool = isCharacterPool,
                    rows = uiRows,
                    reassigning = reassigning,
                    disabledRoles = disabledRoles,
                    disabledRoleDialogVisible = disabledRoleDialogVisible,
                    poolPickerVisible = poolPickerVisible,
                    poolChoices = poolChoices,
                    routeWarningVisible = routeWarningVisible,
                    scrollTargetKey = scrollTargetKey,
                    onBack = { onBackPressedDispatcher.onBackPressed() },
                    onAdd = {
                        if (isCharacterPool) showCharacterDialog() else poolPickerVisible = true
                    },
                    onDismissPoolPicker = { poolPickerVisible = false },
                    onPickFromPool = ::addFromPool,
                    onReassign = ::confirmReassign,
                    onShowDisabledRoles = ::showDisabledRoleManager,
                    onChooseSilhouetteStyle = {
                        showDialogFragment(BookCharacterEditDialog.forSilhouetteStyle(workKey))
                    },
                    onDismissDisabledRoles = { disabledRoleDialogVisible = false },
                    onReenableDisabledRoles = ::reenableDisabledRoles,
                    onDeleteDisabledRecords = ::confirmDeleteDisabledRecords,
                    onRowClick = ::onRowClick,
                    onCharacterCard = ::onCharacterCard,
                    onDeleteRequested = ::deleteRows,
                    onMove = ::moveRow,
                    onMoveFinished = ::persistCardOrder,
                    onScrollTargetConsumed = { key ->
                        if (scrollTargetKey == key) scrollTargetKey = null
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isCharacterPool) {
            renderRouteWarning()
            reloadVoiceCatalog()
        }
    }

    override fun observeLiveBus() {
        super.observeLiveBus()
        if (!isCharacterPool) {
            observeEvent<Boolean>(EventBus.TTS_ROUTE_WARNING) {
                renderRouteWarning()
            }
        }
    }

    private fun renderRouteWarning() {
        val warning = BaseReadAloudService.ttsRouteWarning
            ?.takeIf {
                it.bookUrl == bookUrl
            }
        routeWarningVisible = warning != null
    }

    private fun observeData() {
        lifecycleScope.launch {
            val dao = appDb.bookCharacterDao
            if (isCharacterPool) {
                dao.flowCharacters(workKey).catch { toastOnUi(it.localizedMessage) }.flowOn(IO)
                    .collect { characters ->
                        snapshot = Snapshot(characters = characters)
                        renderPage()
                    }
                return@launch
            }
            combine(
                dao.flowCharacters(workKey),
                dao.flowTtsCastRoles(workKey),
                dao.flowTtsBindings(workKey),
                dao.flowActiveVoiceStages(workKey),
                dao.flowOriginalVoiceMemos(workKey),
            ) { characters, castRoles, bindings, stages, memos ->
                Snapshot(characters, castRoles, bindings, stages.toSet(),
                    originalBands = VoiceStageStore.originalReferenceBands(memos))
            }.catch {
                toastOnUi(it.localizedMessage)
            }.flowOn(IO).collect { value ->
                snapshot = value.copy(voiceCatalog = snapshot.voiceCatalog)
                renderPage()
            }
        }
    }

    private fun reloadVoiceCatalog() {
        voiceCatalogJob?.cancel()
        voiceCatalogJob = lifecycleScope.launch {
            val voiceCatalog = withContext(IO) { BookCharacterVoiceCatalog.load(workKey) }
            snapshot = snapshot.copy(voiceCatalog = voiceCatalog)
            renderPage()
        }
    }

    private fun renderPage() {
        val rows = buildRows()
        renderedRows = rows
        uiRows = rows.map { it.toUiRow() }
        if (!isCharacterPool) {
            val roleCardIds = snapshot.castRoles.mapNotNullTo(hashSetOf()) { it.linkedCharacterId }
            poolChoices = snapshot.characters
                .filter { it.enabled && it.id !in roleCardIds }
                .map { Row.Character(it).toUiRow() }
            disabledRoles = blacklistedRoles().map { role ->
                DisabledRoleUiItem(
                    key = "cast_${role.id}",
                    name = role.name,
                    summary = getString(
                        R.string.character_disabled_role_summary,
                        BookCharacterLabels.genderLabel(this, role.gender),
                        role.occurrenceCount,
                    ),
                )
            }
            return
        }
        val characterId = pendingCharacterId ?: return
        val row = rows.firstOrNull {
            it is Row.Character && it.character.id == characterId
        }
        if (row != null) {
            pendingCharacterId = null
            scrollTargetKey = row.key()
        }
    }

    private fun buildRows(): List<Row> {
        if (isCharacterPool) return snapshot.characters.filter { it.enabled }.map { Row.Character(it) }
        val charactersById = snapshot.characters.associateBy { it.id }
        val voices = snapshot.bindings.roleVoiceSummaries(
            BookTtsAutomationConfig.stagedVoicesEnabled(workKey), snapshot.voiceCatalog.roleEngineId, snapshot.activeStages
        )
        val bound = snapshot.bindings.mapTo(hashSetOf()) { it.targetId }
        return buildList {
            add(Row.Narrator)
            addAll(
                snapshot.castRoles.filter {
                    isRosterRole(it) || it.isRoutableRole() && it.id in bound
                }.sortedWith(rosterComparator()).map { role ->
                    Row.CastRole(
                        role = role,
                        voices = voices[role.id],
                        linkedCharacter = role.linkedCharacterId?.let(charactersById::get),
                    )
                },
            )
        }
    }

    private fun rosterComparator(): Comparator<BookTtsCastRole> {
        val currentChapterIndex = ReadBook.book
            ?.takeIf { BookCharacterProfile.workKey(it.name, it.author) == workKey }
            ?.let { ReadBook.durChapterIndex }
        return compareByDescending<BookTtsCastRole> {
            currentChapterIndex != null && it.lastChapterIndex == currentChapterIndex
        }.thenByDescending { it.lastChapterIndex }
            .thenByDescending { it.occurrenceCount }
            .thenBy { it.id }
    }

    private fun showCharacterDialog(castRoleId: Long = 0L) {
        showDialogFragment(BookCharacterEditDialog(workKey, castRoleId = castRoleId))
    }

    private fun addFromPool(key: String) {
        val character = snapshot.characters.firstOrNull { "character_${it.id}" == key } ?: return
        poolPickerVisible = false
        lifecycleScope.launch {
            val role = withContext(IO) { appDb.bookCharacterDao.addCharacterToCasting(character) }
            if (role == null) {
                toastOnUi(R.string.character_tts_pool_add_unavailable)
            } else if (role.ignored) {
                toastOnUi(R.string.character_tts_blacklisted)
            } else {
                scrollTargetKey = "cast_${role.id}"
                toastOnUi(R.string.character_tts_pool_added)
                refreshRunningReadAloud(workKey)
            }
        }
    }

    override fun onCharacterSaved(characterId: Long, castRoleId: Long) {
        setResult(RESULT_OK)
        if (isCharacterPool) {
            pendingCharacterId = characterId
            renderPage()
        }
    }

    private fun onRowClick(key: String) {
        val row = rowForKey(key) ?: return
        if (row is Row.Character) {
            openCharacterCard(row.character.id)
        } else if (cardClickDebouncer.tryAcquire(SystemClock.elapsedRealtime())) {
            showVoiceSheet(row)
        }
    }

    private fun openCharacterCard(characterId: Long) {
        BookCharacterDetailActivity.open(
            this, workKey, characterId, intent.automaticCharacterSilhouetteStyle(),
        )
    }

    private fun onCharacterCard(key: String) {
        val row = rowForKey(key) as? Row.CastRole ?: return
        val character = row.linkedCharacter
        if (character != null) {
            openCharacterCard(character.id)
        } else {
            showCharacterDialog(castRoleId = row.role.id)
        }
    }

    private fun rowForKey(key: String): Row? = renderedRows.firstOrNull { it.key() == key }

    private fun moveRow(fromIndex: Int, toIndex: Int) {
        if (!isCharacterPool) return
        val from = renderedRows.getOrNull(fromIndex)
        val to = renderedRows.getOrNull(toIndex)
        if (from !is Row.Character || to !is Row.Character) return
        val moved = renderedRows.toMutableList()
        moved.add(toIndex, moved.removeAt(fromIndex))
        renderedRows = moved
        uiRows = moved.map { it.toUiRow() }
    }

    private fun persistCardOrder() {
        if (!isCharacterPool) return
        val now = System.currentTimeMillis()
        val sorted = renderedRows.mapIndexedNotNull { index, row ->
            (row as? Row.Character)?.character?.apply {
                sortOrder = index
                updatedAt = now
            }
        }
        lifecycleScope.launch(IO) {
            appDb.bookCharacterDao.updateCharacters(*sorted.toTypedArray())
            appDb.bookCharacterDao.updateCharacterCount(workKey, now)
            setResult(RESULT_OK)
        }
    }

    private fun showVoiceSheet(row: Row) {
        val actions = ReadAloudVoiceActions(this, onChanged = ::reloadVoiceCatalog)
        when (row) {
            Row.Narrator -> actions.choose(workKey, VoiceUse.NARRATOR)
            is Row.CastRole -> showBookCharacterVoiceSheet(
                title = row.title(),
                target = BookCharacterTtsBinding.castRole(workKey, row.role.id),
                onCatalogRefreshed = ::reloadVoiceCatalog,
            )
            is Row.Character -> Unit
        }
    }

    private fun blacklistedRoles(): List<BookTtsCastRole> {
        return snapshot.castRoles
            .filter { it.ignored }
            .sortedWith(
                compareByDescending<BookTtsCastRole> { it.occurrenceCount }
                    .thenBy { it.id }
            )
    }

    private fun isRosterRole(role: BookTtsCastRole): Boolean =
        !role.ignored && role.isVisibleTemporaryRole()

    private fun confirmReassign() {
        if (reassigning || snapshot.castRoles.none(::isRosterRole)) return
        if (snapshot.voiceCatalog.enabled[snapshot.voiceCatalog.roleEngineId].isNullOrEmpty()) {
            ReadAloudVoiceActions(this, onChanged = ::reloadVoiceCatalog).chooseRoleEngine(workKey)
            return
        }
        showNgMessageDialog(
            title = getString(R.string.character_reassign),
            message = getString(R.string.character_reassign_message),
            confirmText = getString(R.string.yes),
            onConfirm = { reassignTemporaryRoles() },
            cancelText = getString(R.string.no),
        )
    }

    private fun reassignTemporaryRoles() {
        if (reassigning) return
        reassigning = true
        if (BaseReadAloudService.isRun && AppConfig.readAloudMultiRole && ReadBook.book?.voiceWorkKey == workKey) {
            ReadAloud.prepareTtsCasting(this)
        }
        lifecycleScope.launch(IO) {
            val result = runCatching {
                BookTtsCastingCoordinator.reassignTemporaryRoles(workKey)
            }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                reassigning = false
                result.onSuccess { count ->
                    toastOnUi(getString(R.string.character_reassign_done, count))
                }.onFailure { error ->
                    toastOnUi(error.localizedMessage ?: getString(R.string.character_reassign_failed))
                }
                refreshRunningReadAloud(workKey)
            }
        }
    }

    private fun showDisabledRoleManager() {
        disabledRoleDialogVisible = true
    }

    private fun reenableDisabledRoles(keys: Set<String>) {
        val roles = blacklistedRoles().filter { "cast_${it.id}" in keys }
        if (roles.isEmpty()) return
        disabledRoleDialogVisible = false
        lifecycleScope.launch(IO) {
            appDb.runInTransaction {
                val now = System.currentTimeMillis()
                roles.forEach { role ->
                    appDb.bookCharacterDao.restoreTtsCastRole(role.id, now)
                }
            }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                setResult(RESULT_OK)
                toastOnUi(getString(R.string.character_reenable_done, roles.size))
                refreshRunningReadAloud(workKey)
            }
        }
    }

    private fun confirmDeleteDisabledRecords(keys: Set<String>) {
        val count = disabledRoles.count { it.key in keys }
        if (count == 0) return
        showNgConfirmationDialog(
            title = getString(R.string.character_disabled_delete_title, count),
            message = getString(R.string.character_disabled_delete_message),
            confirmText = getString(R.string.delete),
        ) {
            disabledRoleDialogVisible = false
            deleteDisabledRecords(keys)
        }
    }

    private fun deleteDisabledRecords(keys: Set<String>) {
        val roles = blacklistedRoles().filter { "cast_${it.id}" in keys }
        if (roles.isEmpty()) return
        lifecycleScope.launch(IO) {
            var deletedCount = 0
            appDb.runInTransaction {
                roles.forEach { role ->
                    if (appDb.bookCharacterDao.permanentlyDeleteIgnoredTtsCastRole(role.id)) {
                        deletedCount++
                    }
                }
            }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                setResult(RESULT_OK)
                toastOnUi(getString(R.string.character_disabled_delete_done, deletedCount))
                refreshRunningReadAloud(workKey)
            }
        }
    }

    private fun discardUnusedCharacterImages(character: BookCharacter) {
        runCatching {
            character.portraitAlbum().cleanRemoved(applicationContext, CharacterPortraitAlbum())
            BookCharacterPortraits.discardIfUnreferenced(applicationContext, character.avatarUri)
        }
    }

    private fun deleteRows(keys: Set<String>, mode: BookCharacterDeleteMode) {
        val rows = renderedRows.filter { it.key() in keys }
            .filter { it is Row.Character || it is Row.CastRole }
        if (rows.isEmpty()) return
        lifecycleScope.launch(IO) {
            appDb.runInTransaction {
                rows.forEach { row ->
                    when (row) {
                        is Row.Character -> appDb.bookCharacterDao.deleteCharacterCard(row.character)

                        is Row.CastRole -> if (mode == BookCharacterDeleteMode.DELETE) {
                            appDb.bookCharacterDao.deleteTtsCastRoleWithTts(row.role)
                        } else {
                            appDb.bookCharacterDao.ignoreTtsCastRole(row.role)
                        }

                        else -> Unit
                    }
                }
            }
            rows.filterIsInstance<Row.Character>().forEach { discardUnusedCharacterImages(it.character) }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                setResult(RESULT_OK)
                toastOnUi(
                    getString(
                        when {
                            isCharacterPool -> R.string.character_pool_delete_done
                            mode == BookCharacterDeleteMode.BLACKLIST -> R.string.character_tts_blacklisted_done
                            else -> R.string.character_tts_remove_done
                        },
                        rows.size,
                    ),
                )
                if (!isCharacterPool) refreshRunningReadAloud(workKey)
            }
        }
    }

    private fun Row.summaryLines(): List<String> = when (this) {
        Row.Narrator -> listOf(snapshot.voiceCatalog.narrator)
        is Row.Character -> listOfNotNull(character.displayIntro())
        is Row.CastRole -> snapshot.voiceCatalog.rosterVoiceLines(this@BookCharacterTtsActivity, voices, snapshot.originalBands)
    }

    private fun Row.title(): String = when (this) {
        Row.Narrator -> getString(R.string.character_tts_narrator)
        is Row.Character -> character.name
        is Row.CastRole -> role.name
    }

    private fun Row.gender(): String? = when (this) {
        Row.Narrator -> null
        is Row.Character -> character.gender
        is Row.CastRole -> role.gender
    }

    private fun Row.toUiRow(): BookCharacterTtsUiRow {
        val characterCard = when (this) {
            is Row.Character -> character
            is Row.CastRole -> linkedCharacter
            Row.Narrator -> null
        }
        return BookCharacterTtsUiRow(
            key = key(),
            title = title(),
            avatar = when (this) {
                Row.Narrator -> getString(R.string.character_tts_narrator_avatar)
                is Row.Character -> character.name.firstOrNull()?.toString().orEmpty()
                is Row.CastRole -> role.name.firstOrNull()?.toString().orEmpty()
            },
            gender = when (gender()) {
                BookCharacter.Gender.MALE -> BookCharacterTtsGender.MALE
                BookCharacter.Gender.FEMALE -> BookCharacterTtsGender.FEMALE
                else -> BookCharacterTtsGender.UNKNOWN
            },
            roleLabel = characterCard?.let {
                BookCharacterLabels.roleLabel(this@BookCharacterTtsActivity, it.roleTag)
            },
            summaryLines = summaryLines(),
            kind = when (this) {
                is Row.Character -> BookCharacterTtsRowKind.CARD
                is Row.CastRole -> BookCharacterTtsRowKind.VOICE
                Row.Narrator -> BookCharacterTtsRowKind.NARRATOR
            },
            hasCharacterCard = this is Row.CastRole && characterCard != null,
            avatarUri = characterCard?.avatarUri,
        )
    }

    private fun Row.key(): String = when (this) {
        Row.Narrator -> "narrator"
        is Row.Character -> "character_${character.id}"
        is Row.CastRole -> "cast_${role.id}"
    }

    private data class Snapshot(
        val characters: List<BookCharacter> = emptyList(),
        val castRoles: List<BookTtsCastRole> = emptyList(),
        val bindings: List<BookCharacterTtsBinding> = emptyList(),
        val activeStages: Set<ActiveVoiceStage> = emptySet(),
        val originalBands: Map<Long, String> = emptyMap(),
        val voiceCatalog: BookCharacterVoiceCatalog = BookCharacterVoiceCatalog()
    )

    private sealed interface Row {
        data object Narrator : Row

        data class Character(
            val character: BookCharacter,
        ) : Row

        data class CastRole(
            val role: BookTtsCastRole,
            val voices: RoleVoiceSummary?,
            val linkedCharacter: BookCharacter?,
        ) : Row
    }

}
