package app.naviamp.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampLogRenderingTest {
    private class SecretIoFailure(message: String) : Exception(message)

    @Test
    fun throwableRendersTypesFramesAndCausesButNeverMessages() {
        val failure = IllegalStateException("secret u=me", SecretIoFailure("https://h/x"))
        val rendered = renderNaviampThrowable(failure)
        assertTrue(rendered.contains("IllegalStateException"), rendered)
        assertTrue(rendered.contains("Caused by:"), rendered)
        assertTrue(rendered.contains("SecretIoFailure"), rendered)
        assertTrue(rendered.contains("at "), rendered)
        assertFalse(rendered.contains("secret"), rendered)
        assertFalse(rendered.contains("https://h/x"), rendered)
    }

    @Test
    fun deepCauseChainIsCappedAtMaxCauses() {
        var failure: Throwable = IllegalStateException("root")
        repeat(30) { failure = RuntimeException("level $it", failure) }
        val rendered = renderNaviampThrowable(failure, maxCauses = 8)
        assertEquals(8, Regex("Caused by:").findAll(rendered).count())
        assertTrue(rendered.contains("more causes"), rendered)
    }

    @Test
    fun rootCauseTypeSurvivesWhenOuterFramesFillTheBudget() {
        fun throwDeep(depth: Int, make: () -> Throwable): Nothing =
            if (depth == 0) throw make() else throwDeep(depth - 1, make)
        val root = runCatching { throwDeep(2_000) { SecretIoFailure("root") } }.exceptionOrNull()!!
        val outer = runCatching { throwDeep(2_000) { IllegalStateException("wrapper", root) } }.exceptionOrNull()!!
        val rendered = renderNaviampThrowable(outer, maxBytes = 4096, maxFramesPerCause = 10_000)
        assertTrue(rendered.encodeToByteArray().size <= 4096, "size ${rendered.encodeToByteArray().size}")
        assertTrue(rendered.contains("Caused by: ") && rendered.contains("SecretIoFailure"), rendered.takeLast(300))
    }

    @Test
    fun hugeTraceIsCappedAt4096Bytes() {
        fun recurse(depth: Int): Nothing = if (depth == 0) throw IllegalStateException("deep") else recurse(depth - 1)
        val failure = runCatching { recurse(3_000) }.exceptionOrNull()!!
        val rendered = renderNaviampThrowable(failure, maxBytes = 4096, maxFramesPerCause = 10_000)
        assertTrue(rendered.encodeToByteArray().size <= 4096, "size ${rendered.encodeToByteArray().size}")
        assertTrue(rendered.contains("more frames"), rendered.takeLast(200))
    }

    @Test
    fun framesBeyondPerCauseLimitAreSummarized() {
        fun recurse(depth: Int): Nothing = if (depth == 0) throw IllegalStateException("deep") else recurse(depth - 1)
        val failure = runCatching { recurse(100) }.exceptionOrNull()!!
        val rendered = renderNaviampThrowable(failure, maxFramesPerCause = 5, maxBytes = 100_000)
        assertTrue(Regex("\\.\\.\\. \\d+ more frames").containsMatchIn(rendered), rendered)
    }

    @Test
    fun lineHasTimestampLevelNameAndRenderedFields() {
        val event = NaviampDiagnosticEvent(
            name = "library.albums.loaded",
            level = NaviampLogLevel.Info,
            fields = listOf(
                "count" to NaviampLogField.Count(3572),
                "ms" to NaviampLogField.DurationMs(840),
                "album" to NaviampLogField.MusicText("Mix for me@mail.com"),
                "id" to NaviampLogField.MusicId("al-1"),
                "code" to NaviampLogField.Code(NaviampDiagnosticCode.AlbumIndexRefreshFailed),
            ),
        )
        assertEquals(
            "1970-01-01T00:00:00Z I library.albums.loaded count=3572 ms=840 album=\"Mix for <email>\" " +
                "id=al-1 code=AlbumIndexRefreshFailed",
            renderNaviampLogLine(event, epochMillis = 0, redactor = NaviampLogRedactor()),
        )
    }

    @Test
    fun otherFieldKindsRender() {
        val event = NaviampDiagnosticEvent(
            name = "x",
            level = NaviampLogLevel.Warn,
            fields = listOf(
                "status" to NaviampLogField.Status(503),
                "ok" to NaviampLogField.Outcome(false),
                "route" to NaviampLogField.Route("Library"),
                "level" to NaviampLogField.EnumName(NaviampLogLevel.Debug),
                "command" to NaviampLogField.TypeName("OpenLibraryView"),
                "error" to NaviampLogField.ErrorType(IllegalArgumentException("nope")),
            ),
        )
        val line = renderNaviampLogLine(event, epochMillis = 0, redactor = NaviampLogRedactor())
        assertEquals(
            "1970-01-01T00:00:00Z W x status=503 ok=false route=Library level=Debug command=OpenLibraryView " +
                "error=IllegalArgumentException",
            line,
        )
    }

    @Test
    fun lineWithThrowableAppendsRenderedThrowableAndCapsTotal() {
        val event = NaviampDiagnosticEvent(
            name = "core.command.failed",
            level = NaviampLogLevel.Error,
            fields = listOf("album" to NaviampLogField.MusicText("x".repeat(10_000))),
            throwable = IllegalStateException("u=secret"),
        )
        val line = renderNaviampLogLine(event, epochMillis = 0, redactor = NaviampLogRedactor(), maxBytes = 4096)
        assertTrue(line.encodeToByteArray().size <= 4096, "size ${line.encodeToByteArray().size}")
        assertFalse(line.contains("secret"))
        assertTrue(line.startsWith("1970-01-01T00:00:00Z E core.command.failed"), line.take(80))
    }

    @Test
    fun truncationNeverSplitsMultiByteCharacters() {
        val event = NaviampDiagnosticEvent(
            name = "x",
            level = NaviampLogLevel.Info,
            fields = listOf("t" to NaviampLogField.MusicText("ü".repeat(5_000))),
        )
        val line = renderNaviampLogLine(event, epochMillis = 0, redactor = NaviampLogRedactor(), maxBytes = 101)
        assertTrue(line.encodeToByteArray().size <= 101)
        assertFalse(line.contains('�'))
        assertEquals(line, line.encodeToByteArray().decodeToString())
    }
}

class NaviampCredentialRenderingTest {
    private fun renderTitle(title: String) = renderNaviampLogLine(
        NaviampDiagnosticEvent("x", NaviampLogLevel.Warn, listOf("title" to NaviampLogField.MusicText(title))),
        epochMillis = 0,
        redactor = NaviampLogRedactor(),
    )

    @Test
    fun basicAuthorizationCredentialIsRemovedWithItsScheme() {
        val line = renderTitle("Live Authorization: Basic dXNlcjpwYXNzd29yZA== tape")
        assertFalse(line.contains("dXNlcjpwYXNzd29yZA"), line)
        assertTrue(line.contains("Live <token> tape"), line)
    }

    @Test
    fun otherAuthorizationSchemesAreRemovedWholeToo() {
        listOf("Authorization=Bearer abc.def.ghi", "authorization: Digest username123", "Authorization: MediaBrowser Token=secret99")
            .forEach { header ->
                val line = renderTitle("x $header y")
                listOf("abc.def.ghi", "username123", "secret99").forEach { assertFalse(line.contains(it), line) }
            }
    }

    @Test
    fun aBareBasicCredentialIsRemoved() {
        assertFalse(renderTitle("Basic dXNlcjpwYXNzd29yZA==").contains("dXNlcjpwYXNzd29yZA"))
    }
}

class NaviampCredentialFalsePositiveTest {
    @Test
    fun musicTitlesThatStartWithASchemeWordAreKept() {
        val redactor = NaviampLogRedactor()
        listOf("Basic Instinct", "Basic Channel – Phylyps Trak", "Negotiate Love", "Digest Mixtape Vol 2")
            .forEach { title -> assertEquals(title, redactor.filter(title)) }
    }
}
