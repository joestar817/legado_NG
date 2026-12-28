package io.legado.app.help.update

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.MessageDigest

class AppUpdateReleaseTest {

    @Test
    fun `build channel is explicit`() {
        assertEquals(AppVariant.OFFICIAL, AppVariant.fromUpdateChannel("official"))
        assertEquals(AppVariant.BETA_RELEASE, AppVariant.fromUpdateChannel("beta"))
        assertEquals(AppVariant.UNKNOWN, AppVariant.fromUpdateChannel("other"))
    }

    @Test
    fun `version comparison ignores debug suffix and compares numeric fields`() {
        val current = requireNotNull(AppVersion.parse("3.26.090407debug"))
        val sameRelease = requireNotNull(AppVersion.parse("3.26.090407"))
        val nextRelease = requireNotNull(AppVersion.parse("3.26.090408"))

        assertEquals(0, current.compareTo(sameRelease))
        assertTrue(nextRelease > current)
    }

    @Test
    fun `asset version parser requires the expected channel suffix`() {
        assertEquals(
            "3.26.090407",
            AppVersion.fromAssetName(
                "legado_NG_3.26.09040726_release.apk",
                AppVariant.OFFICIAL,
            )?.value
        )
        assertNull(
            AppVersion.fromAssetName(
                "legado_NG_3.26.09040726_release.apk",
                AppVariant.BETA_RELEASE,
            )
        )
    }

    @Test
    fun `release mapping keeps github digest size and authoritative version`() {
        val release = GithubRelease(
            assets = listOf(
                Asset(
                    apkUrl = OFFICIAL_DOWNLOAD_URL,
                    contentType = "application/vnd.android.package-archive",
                    createdAt = "2026-09-04T01:00:00Z",
                    downloadCount = 12,
                    digest = "sha256:${"a".repeat(64)}",
                    id = 1L,
                    name = OFFICIAL_FILE_NAME,
                    size = 36_392_690L,
                    state = "uploaded",
                    url = "https://api.github.com/repos/joestar817/legado_NG/releases/assets/1",
                )
            ),
            body = "更新内容",
            isPreRelease = false,
            tagName = "3.26.090407",
        )

        val mapped = release.gitReleaseToAppReleaseInfo().single()

        assertEquals(AppVariant.OFFICIAL, mapped.appVariant)
        assertEquals("3.26.090407", mapped.versionName)
        assertEquals(36_392_690L, mapped.fileSize)
        assertEquals("a".repeat(64), mapped.sha256)
    }

    @Test
    fun `beta selects the higher APK version across both tag styles in either order`() = runBlocking {
        val fixed = release("beta", "12272256")
        val versioned = release("beta-3.26.12280719", "12280719")
        for (body in listOf("[$fixed,$versioned]", "[$versioned,$fixed]")) {
            val selected = AppUpdateGitHub.getLatestRelease(AppVariant.BETA_RELEASE) { body }
            assertEquals("3.26.122807", selected.versionName)
            assertTrue(selected.version > requireNotNull(AppVersion.parse("3.26.122722")))
            assertEquals("beta-3.26.12280719", selected.note)
            assertTrue(selected.downloadUrl.endsWith("/beta-3.26.12280719/${selected.name}"))
        }
    }

    @Test
    fun `beta checks further pages and fixed tag can be newer`() = runBlocking {
        val requests = mutableListOf<String>()
        val first = List(99) { "{}" } + release("beta-next", "12280719")
        val selected = AppUpdateGitHub.getLatestRelease(AppVariant.BETA_RELEASE) { url ->
            requests += url
            if (requests.size == 1) first.joinToString(",", "[", "]")
            else "[${release("beta", "12281000")}]"
        }
        assertEquals("3.26.122810", selected.versionName)
        assertEquals(listOf("$PROXY_API?per_page=100&page=1", "$PROXY_API?per_page=100&page=2"), requests)
    }

    @Test
    fun `beta retries from page one without mixing partial proxy results`() = runBlocking {
        val requests = mutableListOf<String>()
        val partial = List(99) { "{}" } + release("beta-stale", "12291000")
        val selected = AppUpdateGitHub.getLatestRelease(AppVariant.BETA_RELEASE) { url ->
            requests += url
            when (url) {
                "$PROXY_API?per_page=100&page=1" -> partial.joinToString(",", "[", "]")
                "$PROXY_API?per_page=100&page=2" -> error("relay unavailable")
                else -> "[${release("beta", "12280719")}]"
            }
        }
        assertEquals("3.26.122807", selected.versionName)
        assertEquals("$API?per_page=100&page=1", requests.last())
        assertEquals(3, requests.size)
    }

    @Test
    fun `same version selects the later upload without treating it as an upgrade`() = runBlocking {
        val older = release("beta", "12280705")
        val newer = release("beta-3.26.12280719", "12280719")
            .replace("2026-12-28T00:00:00Z", "2026-12-28T00:14:00Z")
        for (body in listOf("[$older,$newer]", "[$newer,$older]")) {
            val selected = AppUpdateGitHub.getLatestRelease(AppVariant.BETA_RELEASE) { body }
            assertEquals("legado_NG_3.26.12280719_beta.apk", selected.name)
            assertEquals(0, selected.version.compareTo(requireNotNull(AppVersion.parse("3.26.122807"))))
        }
    }

    @Test
    fun `unrelated or invalid releases cannot hide a valid beta`() = runBlocking {
        val bad = release("beta-bad", "12290900")
        val body = listOf(
            release("not-beta", "12291000"),
            release("nightly", "12291000"),
            release("beta-draft", "12291000", draft = true),
            release("3.26.122910", "12291000", prerelease = false),
            """{"tag_name":"beta-empty","prerelease":true,"assets":[]}""",
            bad.replace("_beta.apk", "_release.apk"),
            bad.replace("sha256:", "invalid:"),
            bad.replace("github.com/joestar817", "github.com/other"),
            bad.replace("2026-12-28T00:00:00Z", "invalid"),
            release("Beta2", "12280719"),
        ).joinToString(",", "[", "]")
        val selected = AppUpdateGitHub.getLatestRelease(AppVariant.BETA_RELEASE) { body }
        assertEquals("Beta2", selected.note)
    }

    @Test
    fun `empty proxy list retries GitHub and official still uses latest`() = runBlocking {
        val requests = mutableListOf<String>()
        val beta = AppUpdateGitHub.getLatestRelease(AppVariant.BETA_RELEASE) { url ->
            requests += url
            if (url.startsWith(PROXY_API)) "[]" else "[${release("beta", "12272256")}]"
        }
        assertEquals("3.26.122722", beta.versionName)
        assertEquals(listOf("$PROXY_API?per_page=100&page=1", "$API?per_page=100&page=1"), requests)
        val official = AppUpdateGitHub.getLatestRelease(AppVariant.OFFICIAL) { url ->
            requests += url
            release("3.26.122220", "12222031", prerelease = false)
        }
        assertEquals("$PROXY_API/latest", requests.last())
        assertEquals("3.26.122220", official.versionName)
    }

    private fun release(
        tag: String,
        build: String,
        prerelease: Boolean = true,
        draft: Boolean = false,
    ): String {
        val suffix = if (prerelease) "beta" else "release"
        val name = "legado_NG_3.26.${build}_$suffix.apk"
        return """
            {"tag_name":"$tag","prerelease":$prerelease,"draft":$draft,"body":"$tag","assets":[{
                "name":"$name","state":"uploaded","content_type":"application/vnd.android.package-archive",
                "browser_download_url":"https://github.com/joestar817/legado_NG/releases/download/$tag/$name",
                "url":"$API/assets/1","created_at":"2026-12-28T00:00:00Z","size":123,"digest":"sha256:${"a".repeat(64)}"
            }]}
        """.trimIndent()
    }

    @Test
    fun `relay candidates keep github as final fallback`() {
        val apiUrl = "https://api.github.com/repos/joestar817/legado_NG/releases/latest"

        assertEquals(
            listOf("https://gh-proxy.com/$apiUrl", apiUrl),
            AppUpdateRelay.apiCandidates(apiUrl)
        )
        assertEquals(
            listOf(
                "https://download.githubcdn.com?url=" +
                    "https%3A%2F%2Fgithub.com%2Fjoestar817%2Flegado_NG%2Freleases%2Fdownload%2F" +
                    "3.26.090407%2Flegado_NG_3.26.09040726_release.apk",
                "https://gh-proxy.com/$OFFICIAL_DOWNLOAD_URL",
                OFFICIAL_DOWNLOAD_URL,
            ),
            AppUpdateRelay.downloadCandidates(OFFICIAL_DOWNLOAD_URL, OFFICIAL_FILE_NAME)
        )
    }

    @Test
    fun `download verifier checks size and sha256`() {
        val bytes = "legado-ng".toByteArray()
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

        assertNull(
            AppUpdateDownloadVerifier.verify(
                ByteArrayInputStream(bytes),
                bytes.size.toLong(),
                sha256,
            )
        )
        assertEquals(
            "文件大小不一致",
            AppUpdateDownloadVerifier.verify(
                ByteArrayInputStream(bytes),
                bytes.size + 1L,
                sha256,
            )
        )
    }

    private companion object {
        const val API = "https://api.github.com/repos/joestar817/legado_NG/releases"
        const val PROXY_API = "https://gh-proxy.com/$API"
        const val OFFICIAL_FILE_NAME = "legado_NG_3.26.09040726_release.apk"
        const val OFFICIAL_DOWNLOAD_URL =
            "https://github.com/joestar817/legado_NG/releases/download/3.26.090407/" +
                OFFICIAL_FILE_NAME
    }
}
