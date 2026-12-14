package me.rerere.rikkahub.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.rerere.rikkahub.AppScope
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateCheckerTest {
    private lateinit var appScope: AppScope

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        appScope = AppScope()
    }

    @After
    fun tearDown() {
        appScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `manual check returns a published personal release with its APK`() = runTest {
        val url = "${MohenRelease.REPOSITORY_URL}/releases/download/v3.4.0-mohen.2/app.apk"
        val checker = checkerFor(
            """
            [{
              "tag_name": "v3.4.0-mohen.2",
              "published_at": "2026-12-01T00:00:00Z",
              "body": "Release notes",
              "assets": [{"name": "app.apk", "browser_download_url": "$url", "size": 1048576, "state": "uploaded"}]
            }]
            """.trimIndent()
        )

        assertEquals(
            UpdateInfo(
                version = "3.4.0-mohen.2",
                publishedAt = "2026-12-01T00:00:00Z",
                changelog = "Release notes",
                downloads = listOf(UpdateDownload("app.apk", url, "1.0 MB")),
            ),
            checker.checkUpdateManually().getOrThrow(),
        )
    }

    @Test
    fun `manual check succeeds with null when no releases exist`() = runTest {
        assertNull(checkerFor("[]").checkUpdateManually().getOrThrow())
    }

    @Test
    fun `manual check returns a failure for HTTP errors`() = runTest {
        val result = checkerFor("[]", code = 500).checkUpdateManually()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message?.contains("HTTP 500") == true)
    }

    @Test
    fun `automatic check becomes idle when no releases exist`() = runTest {
        val state = checkerFor("[]").updateState.first { it != UiState.Loading }

        assertEquals(UiState.Idle, state)
    }

    @Test
    fun `version comparison handles personal revisions and upstream installs`() {
        val info = UpdateInfo("3.4.0-mohen.2", "", "", emptyList())

        assertTrue(UpdateChecker.isNewerVersion(info, "3.4.0-mohen.1"))
        assertFalse(UpdateChecker.isNewerVersion(info, "3.4.0-mohen.2"))
        assertFalse(UpdateChecker.isNewerVersion(info, "3.4.0-mohen.10"))
        assertTrue(UpdateChecker.isNewerVersion(info, "3.4.0"))
        assertTrue(UpdateChecker.isNewerVersion(info, "3.3.0"))
    }

    private fun checkerFor(body: String, code: Int = 200): UpdateChecker {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("")
                    .body(body.toResponseBody())
                    .build()
            }
            .build()
        return UpdateChecker(client, appScope)
    }
}
