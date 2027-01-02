package app.naviamp.domain.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectionFormMusicFoldersTest {
    private val folders = listOf(
        ConnectionFormMusicFolder("1", "Music Library"),
        ConnectionFormMusicFolder("2", "Classical"),
    )

    @Test
    fun allLibrariesAreTickedWhenNoneIsChosen() {
        assertEquals(listOf("1", "2"), defaultSelectedMusicFolderIds(emptyList(), folders, selectionRequired = false))
        assertEquals(listOf("2"), defaultSelectedMusicFolderIds(listOf("2"), folders, selectionRequired = false))
        assertEquals(emptyList(), defaultSelectedMusicFolderIds(emptyList(), emptyList(), selectionRequired = false))
    }

    @Test
    fun aProviderThatRequiresAChoiceStartsWithTheFirstLibrary() {
        assertEquals(listOf("1"), defaultSelectedMusicFolderIds(emptyList(), folders, selectionRequired = true))
    }

    @Test
    fun allTickedIsSavedAsNoChoiceInAnyOrder() {
        assertEquals(emptyList(), musicFolderSelectionToSave(listOf("2", "1"), folders, selectionRequired = false))
        assertEquals(listOf("2"), musicFolderSelectionToSave(listOf("2"), folders, selectionRequired = false))
        assertEquals(listOf("2", "1"), musicFolderSelectionToSave(listOf("2", "1"), folders, selectionRequired = true))
    }

    @Test
    fun toggleKeepsAtLeastOneSelectedWhenRequired() {
        assertEquals(
            listOf("1"),
            listOf("1").toggleSelectedMusicFolderId(id = "1", requireOne = true),
        )
        assertEquals(
            listOf("2"),
            listOf("1", "2").toggleSelectedMusicFolderId(id = "1", requireOne = true),
        )
        assertEquals(
            emptyList(),
            listOf("1").toggleSelectedMusicFolderId(id = "1", requireOne = false),
        )
    }

    @Test
    fun toggleAddsNewLibraryOnce() {
        assertEquals(
            listOf("1", "2"),
            listOf("1").toggleSelectedMusicFolderId(id = "2", requireOne = true),
        )
        assertEquals(
            listOf("1", "2"),
            listOf("1", "2").toggleSelectedMusicFolderId(id = "2", requireOne = true)
                .toggleSelectedMusicFolderId(id = "2", requireOne = true),
        )
    }

    @Test
    fun summaryUsesNamesWithoutExposingUnknownInternalIds() {
        assertEquals("Music Library", selectedMusicFolderSummary(listOf("1", "3"), folders))
        assertEquals("", selectedMusicFolderSummary(listOf("3"), folders))
    }
}
