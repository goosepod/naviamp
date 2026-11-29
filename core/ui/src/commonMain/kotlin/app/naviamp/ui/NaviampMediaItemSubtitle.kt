package app.naviamp.ui

import androidx.compose.runtime.Composable
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The subtitle in the selected language; a translated label takes precedence over provider text. */
@Composable
fun SharedMediaItemUi.displaySubtitle(): String = subtitleResource?.let { stringResource(it) } ?: subtitle

@Composable
fun SharedMixBuilderUi.displayTitle(): String = titleResource?.let { stringResource(it) } ?: title

@Composable
fun SharedMixBuilderUi.displaySubtitle(): String = subtitleResource?.let { stringResource(it) } ?: subtitle
