package io.legado.app.ui.about

import android.net.Uri
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.constant.AppConst.appInfo
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.help.CrashHandler
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.update.AppUpdate
import io.legado.app.ui.design.components.compose.NgActionMenuHostBinding
import io.legado.app.ui.design.components.compose.NgFloatingTitleToolbar
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.widget.dialog.MarkdownTextDrawer
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.FileDoc
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFileIfNotExist
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.delete
import io.legado.app.utils.externalCache
import io.legado.app.utils.find
import io.legado.app.utils.list
import io.legado.app.utils.openInputStream
import io.legado.app.utils.openOutputStream
import io.legado.app.utils.openUrl
import io.legado.app.utils.putPrefString
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.delay
import splitties.init.appCtx
import java.io.File

class AboutActivity : BaseActivity<NgActionMenuHostBinding>() {

    override val binding by viewBinding(NgActionMenuHostBinding::inflate)

    private val waitDialog by lazy {
        WaitDialog(this)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        var updateToVariant by mutableStateOf(AppConfig.updateToVariant ?: "default_version")
        binding.composeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
        )
        binding.setContent {
            NgAppTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    NgFloatingTitleToolbar(
                        title = stringResource(R.string.about),
                        onBack = ::onHomeNavigationSelected,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        AboutScreen(
                            versionName = appInfo.versionName,
                            updateToVariant = updateToVariant,
                            onUpdateToVariantChanged = { value ->
                                if (value != updateToVariant) {
                                    putPrefString(PreferKey.updateToVariant, value)
                                    updateToVariant = value
                                }
                            },
                            onContributorsClick = { openUrl(R.string.contributors_url) },
                            onCheckUpdateClick = ::checkUpdate,
                            onCheckUpdateLongClick = if (BuildConfig.DEBUG) ::showLatestRelease else null,
                            onTelegramClick = { openUrl(R.string.telegram_group_url) },
                            onPrivacyPolicyClick = {
                                showMdFile(getString(R.string.privacy_policy), "privacyPolicy.md")
                            },
                            onLicenseClick = {
                                showMdFile(getString(R.string.license), "LICENSE.md")
                            },
                            onDisclaimerClick = {
                                showMdFile(getString(R.string.disclaimer), "disclaimer.md")
                            },
                            onCrashLogClick = { showDialogFragment<CrashLogsDialog>() },
                            onSaveLogClick = ::saveLog,
                            onCreateHeapDumpClick = ::createHeapDump,
                        )
                    }
                }
            }
        }
    }

    private fun openUrl(@StringRes addressId: Int) {
        openUrl(getString(addressId))
    }

    private fun showMdFile(title: String, fileName: String) {
        val mdText = String(assets.open(fileName).readBytes())
        showDialogFragment(MarkdownTextDrawer(title, mdText))
    }

    private fun checkUpdate() {
        waitDialog.show()
        AppUpdate.gitHubUpdate.run {
            check(lifecycleScope)
                .onSuccess {
                    showDialogFragment(UpdateDialog(it))
                }.onError {
                    appCtx.toastOnUi("${getString(R.string.check_update)}\n${it.localizedMessage}")
                }.onFinally {
                    waitDialog.dismiss()
                }
        }
    }

    private fun showLatestRelease() {
        if (!BuildConfig.DEBUG) return
        waitDialog.show()
        AppUpdate.gitHubUpdate.latest(lifecycleScope)
            .onSuccess {
                showDialogFragment(UpdateDialog(it))
            }.onError {
                appCtx.toastOnUi("${getString(R.string.check_update)}\n${it.localizedMessage}")
            }.onFinally {
                waitDialog.dismiss()
            }
    }

    private fun saveLog() {
        Coroutine.async {
            val backupPath = AppConfig.backupPath ?: let {
                appCtx.toastOnUi("未设置备份目录")
                return@async
            }
            if (!AppConfig.recordLog) {
                appCtx.toastOnUi("未开启调试日志记录，请去其他设置里打开记录调试日志")
                delay(3000)
            }
            val doc = FileDoc.fromUri(Uri.parse(backupPath), true)
            copyLogs(doc)
            copyHeapDump(doc)
            appCtx.toastOnUi("已保存至备份目录")
        }.onError {
            AppLog.put("保存日志出错\n${it.localizedMessage}", it, true)
        }
    }

    private fun createHeapDump() {
        Coroutine.async {
            val backupPath = AppConfig.backupPath ?: let {
                appCtx.toastOnUi("未设置备份目录")
                return@async
            }
            if (!AppConfig.recordHeapDump) {
                appCtx.toastOnUi("未开启堆转储记录，请去其他设置里打开记录堆转储")
                delay(3000)
            }
            appCtx.toastOnUi("开始创建堆转储")
            System.gc()
            CrashHandler.doHeapDump(true)
            val doc = FileDoc.fromUri(Uri.parse(backupPath), true)
            if (!copyHeapDump(doc)) {
                appCtx.toastOnUi("未找到堆转储文件")
            } else {
                appCtx.toastOnUi("已保存至备份目录")
            }
        }.onError {
            AppLog.put("保存堆转储失败\n${it.localizedMessage}", it)
        }
    }

    private fun copyLogs(doc: FileDoc) {
        val cacheDir = appCtx.externalCache
        val logFiles = File(cacheDir, "logs")
        val crashFiles = File(cacheDir, "crash")
        val logcatFile = File(cacheDir, "logcat.txt")

        dumpLogcat(logcatFile)

        val zipFile = File(cacheDir, "logs.zip")
        ZipUtils.zipFiles(arrayListOf(logFiles, crashFiles, logcatFile), zipFile)

        doc.find("logs.zip")?.delete()

        zipFile.inputStream().use { input ->
            doc.createFileIfNotExist("logs.zip").openOutputStream().getOrNull()
                ?.use {
                    input.copyTo(it)
                }
        }
        zipFile.delete()
    }

    private fun copyHeapDump(doc: FileDoc): Boolean {
        val heapFile = FileDoc.fromFile(File(appCtx.externalCache, "heapDump")).list()
            ?.firstOrNull() ?: return false
        doc.find("heapDump")?.delete()
        val heapDumpDoc = doc.createFolderIfNotExist("heapDump")
        heapFile.openInputStream().getOrNull()?.use { input ->
            heapDumpDoc.createFileIfNotExist(heapFile.name).openOutputStream().getOrNull()
                ?.use {
                    input.copyTo(it)
                }
        }
        return true
    }

    private fun dumpLogcat(file: File) {
        try {
            val process = Runtime.getRuntime().exec("logcat -d")
            file.outputStream().use {
                process.inputStream.copyTo(it)
            }
        } catch (e: Exception) {
            AppLog.put("保存Logcat失败\n$e", e)
        }
    }
}
