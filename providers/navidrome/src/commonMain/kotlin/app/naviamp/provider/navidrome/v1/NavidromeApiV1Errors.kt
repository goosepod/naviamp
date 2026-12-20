package app.naviamp.provider.navidrome.v1

import app.naviamp.provider.navidrome.NavidromeException
import app.naviamp.provider.navidrome.NavidromeHttpException
import kotlinx.serialization.Serializable

sealed class NavidromeApiV1Error(message: String) : NavidromeException(message) {
    class Unauthorized(message: String) : NavidromeApiV1Error(message)
    class Forbidden(message: String) : NavidromeApiV1Error(message)
    class InsufficientScope(message: String) : NavidromeApiV1Error(message)
    class NotFound(message: String) : NavidromeApiV1Error(message)
    class Validation(message: String, val fields: List<String>) : NavidromeApiV1Error(message)
    class Unavailable(message: String) : NavidromeApiV1Error(message)
    class Unknown(message: String, val status: Int, val code: String?) : NavidromeApiV1Error(message)
}

@Serializable
private data class ApiV1ProblemField(val field: String? = null)

@Serializable
private data class ApiV1Problem(
    val title: String? = null,
    val status: Int? = null,
    val code: String? = null,
    val errors: List<ApiV1ProblemField> = emptyList(),
)

private const val MaxTitleLength = 120

internal fun NavidromeHttpException.toApiV1Error(): NavidromeApiV1Error {
    val problem = responseBody
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { NavidromeApiV1Json.decodeFromString<ApiV1Problem>(it) }.getOrNull() }
    val code = problem?.code
    val title = problem?.title?.take(MaxTitleLength)
    val message = title?.takeIf { it.isNotBlank() } ?: "Navidrome API returned HTTP $statusCode."
    return when {
        statusCode == 401 -> NavidromeApiV1Error.Unauthorized(message)
        statusCode == 403 && code == "insufficient_scope" -> NavidromeApiV1Error.InsufficientScope(message)
        statusCode == 403 -> NavidromeApiV1Error.Forbidden(message)
        statusCode == 404 -> NavidromeApiV1Error.NotFound(message)
        statusCode == 503 -> NavidromeApiV1Error.Unavailable(message)
        code == "validation" || (problem?.errors.orEmpty().isNotEmpty()) ->
            NavidromeApiV1Error.Validation(message, problem?.errors.orEmpty().mapNotNull { it.field })
        else -> NavidromeApiV1Error.Unknown(message, statusCode, code)
    }
}
