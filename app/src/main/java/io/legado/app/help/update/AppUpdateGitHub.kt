package io.legado.app.help.update

import androidx.annotation.Keep
import io.legado.app.constant.AppConst
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.GitHubRelay
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.text
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

@Keep
@Suppress("unused")
object AppUpdateGitHub : AppUpdate.AppUpdateInterface {

    private const val API_ATTEMPT_TIMEOUT = GitHubRelay.METADATA_ATTEMPT_TIMEOUT_MS
    private const val RELEASES_API = "https://api.github.com/repos/joestar817/legado_NG/releases"
    private const val PAGE_SIZE = 100
    private val releaseOrder = compareBy<AppReleaseInfo> { it.version }.thenBy { it.createdAt }

    private val checkVariant: AppVariant
        get() = when (AppConfig.updateToVariant) {
            "official_version" -> AppVariant.OFFICIAL
            "beta_release_version" -> AppVariant.BETA_RELEASE
            else -> AppConst.appInfo.appVariant
        }

    internal suspend fun getLatestRelease(
        variant: AppVariant,
        fetch: suspend (String) -> String = ::getReleaseBody,
    ): AppReleaseInfo {
        val gitHubUrl = if (variant.isBeta()) RELEASES_API else "$RELEASES_API/latest"
        var lastError: Throwable? = null
        for (releaseUrl in AppUpdateRelay.apiCandidates(gitHubUrl)) {
            try {
                return withTimeout(API_ATTEMPT_TIMEOUT) {
                    findLatestRelease(releaseUrl, variant, fetch)
                }
            } catch (error: TimeoutCancellationException) {
                lastError = error
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                lastError = error
            }
        }
        throw NoStackTraceException(
            lastError?.localizedMessage?.let { "获取新版本出错 $it" } ?: "获取新版本出错"
        )
    }

    private suspend fun findLatestRelease(
        releaseUrl: String,
        variant: AppVariant,
        fetch: suspend (String) -> String,
    ): AppReleaseInfo {
        // 固定 beta 和带版本号的 beta 可以同时存在。按 APK 版本比较，不依赖发布顺序。
        var latest: AppReleaseInfo? = null
        var page = 1
        do {
            val releases = if (variant.isBeta()) {
                val body = fetch("$releaseUrl?per_page=$PAGE_SIZE&page=$page")
                GSON.fromJsonArray<GithubRelease>(body).getOrThrow()
            } else {
                listOf(GSON.fromJsonObject<GithubRelease>(fetch(releaseUrl)).getOrThrow())
            }
            for (release in releases) {
                if (release.isPreRelease != variant.isBeta()) continue
                for (apk in release.gitReleaseToAppReleaseInfo()) {
                    if (apk.appVariant == variant &&
                        (latest == null || releaseOrder.compare(apk, latest) > 0)
                    ) {
                        latest = apk
                    }
                }
            }
            page++
        } while (releases.size == PAGE_SIZE)
        return latest ?: throw NoStackTraceException("没有可用的更新安装包")
    }

    private suspend fun getReleaseBody(releaseUrl: String): String {
        val res = okHttpClient.newCallResponse {
            url(releaseUrl)
        }
        res.use {
            if (!it.isSuccessful) {
                throw NoStackTraceException("获取新版本出错(${it.code})")
            }
            val body = it.body.text()
            if (body.isBlank()) {
                throw NoStackTraceException("获取新版本出错")
            }
            return body
        }
    }

    override fun check(
        scope: CoroutineScope,
    ): Coroutine<AppUpdate.UpdateInfo> {
        return Coroutine.async(scope) {
            val installedVersion = AppVersion.parse(AppConst.appInfo.versionName)
                ?: throw NoStackTraceException("当前版本号格式异常")
            getLatestRelease(checkVariant)
                .takeIf { it.version > installedVersion }
                ?.toUpdateInfo()
                ?: throw NoStackTraceException("已是最新版本")
        }.timeout(10000)
    }

    override fun latest(
        scope: CoroutineScope,
    ): Coroutine<AppUpdate.UpdateInfo> {
        return Coroutine.async(scope) {
            getLatestRelease(checkVariant).toUpdateInfo()
        }.timeout(10000)
    }

    private fun AppReleaseInfo.toUpdateInfo() = AppUpdate.UpdateInfo(
        tagName = versionName,
        updateLog = note,
        downloadUrls = AppUpdateRelay.downloadCandidates(downloadUrl, name),
        fileName = name,
        fileSize = fileSize,
        sha256 = sha256,
    )
}
