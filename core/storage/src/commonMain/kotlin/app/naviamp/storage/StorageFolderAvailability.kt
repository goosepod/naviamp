package app.naviamp.storage

/**
 * Whether a folder can be looked into, so that a file missing there is really gone. When that is unclear the answer is
 * no: a file that is to be deleted then stays recorded and is looked for again at a later start. Only a file whose write
 * failed, with its folder unavailable before and after, is not: it was never created, so its entry ends.
 *
 * A folder that exists is available. A missing one was never created, and so has no files, only if it belongs in the
 * app's own storage and no broken link is on the way. Any other missing folder may be on a drive that is away.
 *
 * [foldersUpwards] is the folder itself and every folder above it, with absolute and normalized paths, and is read
 * more than once. The host answers for each whether it [isDirectory], also through a link, and whether there certainly
 * [isNothing], not even a link.
 */
fun <Folder> isStorageFolderAvailable(
    foldersUpwards: Sequence<Folder>,
    appStorage: Folder,
    isDirectory: (Folder) -> Boolean,
    isNothing: (Folder) -> Boolean,
): Boolean {
    val folder = foldersUpwards.firstOrNull() ?: return false
    if (isDirectory(folder)) return true
    if (appStorage !in foldersUpwards) return false
    // A broken link is itself something, but no folder.
    return foldersUpwards.firstOrNull { !isNothing(it) }?.let(isDirectory) == true
}
