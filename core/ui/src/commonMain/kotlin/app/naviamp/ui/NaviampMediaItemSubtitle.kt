package app.naviamp.ui

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource

/** The subtitle in the selected language; a translated label takes precedence over provider text. */
@Composable
fun SharedMediaItemUi.displaySubtitle(): String = subtitleResource?.let { stringResource(it) } ?: subtitle
