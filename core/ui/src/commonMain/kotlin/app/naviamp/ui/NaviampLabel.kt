package app.naviamp.ui

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Text Core or a mapper publishes for the UI to word in the selected language.
 *
 * Arguments are shown inside the translated sentence. A [NaviampLabel] argument is worded too; anything
 * else, such as a library name or a count, is inserted as it is.
 */
sealed interface NaviampLabel {
    data class Resource(val resource: StringResource, val arguments: List<Any> = emptyList()) : NaviampLabel

    /** A count sentence; [arguments] defaults to the count itself, the usual `%1$d`. */
    data class Plural(
        val resource: PluralStringResource,
        val quantity: Int,
        val arguments: List<Any> = listOf(quantity),
    ) : NaviampLabel

    /** Text that is already in its final form, such as a name from the library or a provider's own message. */
    data class Resolved(val text: String) : NaviampLabel

    /** A typed status Core publishes; tests compare the status itself and the UI words it through [label]. */
    interface Status : NaviampLabel {
        val label: NaviampLabel
    }
}

/** A provider's own message when it has one, otherwise Naviamp's [fallback]. */
fun providerMessageOr(message: String?, fallback: () -> NaviampLabel): NaviampLabel =
    message?.takeIf { it.isNotBlank() }?.let(NaviampLabel::Resolved) ?: fallback()

fun naviampLabel(resource: StringResource, vararg arguments: Any): NaviampLabel =
    NaviampLabel.Resource(resource, arguments.toList())

fun naviampPluralLabel(resource: PluralStringResource, quantity: Int, vararg arguments: Any): NaviampLabel =
    NaviampLabel.Plural(resource, quantity, if (arguments.isEmpty()) listOf(quantity) else arguments.toList())

@Composable
fun NaviampLabel.resolve(): String = when (this) {
    is NaviampLabel.Resource ->
        if (arguments.isEmpty()) stringResource(resource) else stringResource(resource, *resolvedArguments(arguments))
    is NaviampLabel.Plural -> pluralStringResource(resource, quantity, *resolvedArguments(arguments))
    is NaviampLabel.Resolved -> text
    is NaviampLabel.Status -> label.resolve()
}

/** Words the label outside composition, in the language Naviamp has selected. */
suspend fun NaviampLabel.load(): String = when (this) {
    is NaviampLabel.Resource ->
        if (arguments.isEmpty()) naviampString(resource) else naviampString(resource, *loadedArguments(arguments))
    is NaviampLabel.Plural -> naviampPluralString(resource, quantity, *loadedArguments(arguments))
    is NaviampLabel.Resolved -> text
    is NaviampLabel.Status -> label.load()
}

@Composable
private fun resolvedArguments(arguments: List<Any>): Array<Any> {
    val resolved = ArrayList<Any>(arguments.size)
    for (argument in arguments) resolved += if (argument is NaviampLabel) argument.resolve() else argument
    return resolved.toTypedArray()
}

private suspend fun loadedArguments(arguments: List<Any>): Array<Any> =
    arguments.map { if (it is NaviampLabel) it.load() else it }.toTypedArray()
