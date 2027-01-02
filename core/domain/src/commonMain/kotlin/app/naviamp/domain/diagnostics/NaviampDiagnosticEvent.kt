package app.naviamp.domain.diagnostics

enum class NaviampLogLevel(val letter: Char) {
    Debug('D'),
    Info('I'),
    Warn('W'),
    Error('E'),
}

/** Fixed explanations for failures; logged instead of free-form exception messages. */
enum class NaviampDiagnosticCode {
    CoreCommandFailed,
    AlbumIndexRefreshFailed,
    LibraryScanStatusFailed,
    LibraryLoadFailed,
    LibraryRowsReadFailed,
    LibraryRefreshRefused,
    FavoriteSaveFailed,
    FavoriteReadFailed,
    FavoriteCheckFailed,
    FavoriteCheckNotWhole,
    UnsentChangeGivenUp,
    UnsentChangesStorageFailed,
    ArtworkDecodeFailed,
    PlaybackError,
    PlaybackSessionSaveFailed,
    ProviderCallFailed,
    PreviousExit,
    LogDropped,
}

/**
 * A typed value in a diagnostic event. There is deliberately no free-form text kind for provider,
 * network or exception data: only music metadata is free text, and it is always filtered.
 */
sealed interface NaviampLogField {
    /** Track, artist, album, playlist, genre or station names. Filtered for excluded values. */
    data class MusicText(val value: String) : NaviampLogField

    /** A library identifier (album, artist, track, playlist) that a provider explicitly marked. */
    data class MusicId(val value: String) : NaviampLogField

    data class Count(val value: Long) : NaviampLogField

    data class DurationMs(val value: Long) : NaviampLogField

    data class Status(val value: Int) : NaviampLogField

    data class Outcome(val success: Boolean) : NaviampLogField

    data class Route(val name: String) : NaviampLogField

    data class EnumName(val value: Enum<*>) : NaviampLogField

    /** A code identifier such as a command class or an allow-listed endpoint name. */
    data class TypeName(val value: String) : NaviampLogField

    data class Code(val value: NaviampDiagnosticCode) : NaviampLogField

    /** Renders only the exception's class name, never its message. */
    data class ErrorType(val throwable: Throwable) : NaviampLogField
}

/** Event names and field keys must be compile-time constants at call sites. */
data class NaviampDiagnosticEvent(
    val name: String,
    val level: NaviampLogLevel,
    val fields: List<Pair<String, NaviampLogField>> = emptyList(),
    val throwable: Throwable? = null,
)
