package app.naviamp.ui

import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import app.naviamp.ui.generated.resources.*
import kotlin.test.Test

/** Home mix builder cards show the builder's translated name, not its English fallback. */
@OptIn(ExperimentalTestApi::class)
class NaviampHomeMixBuilderLabelTest {
    @Test fun homeMixBuilderCardsUseTheTranslatedBuilderName() = runComposeUiTest {
        val builder = SharedMixBuilderUi("genre", "fallback title", "fallback subtitle",
            Res.string.nav_genre_mix, Res.string.mix_builder_genre_subtitle)
        val item = SharedHomeCollectionItemUi(
            mediaItem = SharedMediaItemUi("genre", builder.title, builder.subtitle),
            mediaKind = SharedMediaItemKind.MixBuilder,
            action = SharedHomeCollectionItemAction.SelectMixBuilder,
            mixBuilder = builder,
        )
        setContent { Column { Text(item.displayTitle()); Text(item.displaySubtitle()) } }
        onNodeWithText("Genre Mix").assertExists()
        onNodeWithText("Start a station from a genre").assertExists()
    }
}
