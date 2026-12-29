package dev.tabgroups

/** Identifies files that share a tab. [directory] has Unreal's visibility folders removed. */
data class GroupKey(val group: List<String>, val directory: String, val name: String)

private val VISIBILITY_FOLDERS = listOf("Public", "Private", "Classes")

/** The sets of extensions that share a tab, without leading dots and in button order. */
data class ExtensionGroups(val groups: List<List<String>>) {
    // Longest first, so that "xaml.cs" wins over "cs".
    private val byLength = groups.flatMap { group -> group.map { it to group } }.sortedByDescending { it.first.length }

    private fun match(path: String): Pair<String, List<String>>? {
        val name = path.substringAfterLast('/')
        return byLength.firstOrNull { (extension, _) ->
            name.length > extension.length + 1 && name.endsWith(".$extension", ignoreCase = true)
        }
    }

    /** The configured extension of [path], or null if it is not in any group. */
    fun extensionOf(path: String): String? = match(path)?.first

    /** All extensions that share a tab with [path], including its own. */
    fun groupOf(path: String): List<String> = match(path)?.second.orEmpty()

    /** The file name of [path] without its configured extension. */
    fun baseName(path: String): String = path.substringAfterLast('/').dropLast(extensionOf(path)?.let { it.length + 1 } ?: 0)

    /**
     * Returns the group of a file, or null if its extension is not in any.
     * `Mod/Public/UI/Foo.h` and `Mod/Private/UI/Foo.cpp` share a group. Same-named files elsewhere do not.
     */
    fun keyOf(path: String): GroupKey? {
        val (_, group) = match(path) ?: return null
        val folders = path.split('/').dropLast(1).toMutableList()
        // Only the innermost one: outer folders with these names are ordinary folders.
        val visibility = visibilityIndex(folders)
        if (visibility >= 0) folders.removeAt(visibility)
        return GroupKey(group, folders.joinToString("/").lowercase(), baseName(path).lowercase())
    }

    /** Every path where the file with [extension] in [path]'s group could be, most likely first. */
    fun counterpartPaths(path: String, extension: String): List<String> {
        val key = keyOf(path) ?: return emptyList()
        val folders = path.split('/').dropLast(1)
        val name = "${baseName(path)}.$extension"

        val visibility = visibilityIndex(folders)
        val base = if (visibility >= 0) folders.filterIndexed { index, _ -> index != visibility } else folders
        // The other file's visibility folder is normally at the same depth. Without one, try the deepest first.
        val depths = if (visibility >= 0) listOf(visibility) else base.indices.reversed().map { it + 1 }
        val moved = depths.flatMap { depth -> VISIBILITY_FOLDERS.map { base.toMutableList().apply { add(depth, it) } } }
        return (listOf(folders, base) + moved)
            .map { (it + name).joinToString("/") }
            .distinct()
            .filter { keyOf(it) == key && extensionOf(it) == extension }
    }

    private fun visibilityIndex(folders: List<String>) =
        folders.indexOfLast { folder -> VISIBILITY_FOLDERS.any { it.equals(folder, ignoreCase = true) } }

    /** The settings text for these groups. [parse] reads it back. */
    override fun toString(): String = groups.joinToString("\n") { it.joinToString(", ") }

    companion object {
        val DEFAULT = ExtensionGroups(listOf(listOf("h", "cpp")))

        private val VALID_EXTENSION = Regex("[^\\s,;*?/\\\\:\"<>|.]+(\\.[^\\s,;*?/\\\\:\"<>|.]+)*")

        /**
         * Reads one group per line, with extensions separated by commas, semicolons or spaces.
         * `h`, `.h` and `*.h` mean the same.
         * @throws IllegalArgumentException with a message for the user
         */
        fun parse(text: String): ExtensionGroups {
            val seen = HashSet<String>()
            val groups = text.lines().filter { it.isNotBlank() }.map { line ->
                val group = line.split(',', ';', ' ', '\t').filter { it.isNotBlank() }
                    .map { it.trim().removePrefix("*").removePrefix(".").lowercase() }.distinct()
                for (extension in group) {
                    require(VALID_EXTENSION.matches(extension)) { "\"$extension\" is not a valid extension." }
                    require(seen.add(extension)) { "\"$extension\" is in more than one line. Use it only once." }
                }
                require(group.size >= 2) { "\"${line.trim()}\" needs at least two extensions to group." }
                group
            }
            return ExtensionGroups(groups)
        }
    }
}
