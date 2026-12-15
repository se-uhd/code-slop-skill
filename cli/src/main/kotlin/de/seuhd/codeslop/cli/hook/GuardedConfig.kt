package de.seuhd.codeslop.cli.hook

// ADR-016 the one table of the Git configuration keys that can let git push without the pre-push hook: every key of
// the sections alias, include, and includeIf, and hooksPath of core. GitWrites and ShellGuard read the forms that
// follow from it, each in lowercase
internal object GuardedConfig {
    // ADR-016 a section of the table, with name for one key of it, or null for every key
    private class Entry(
        val section: String,
        private val name: String? = null
    ) {
        val prefix: String get() = name?.let { "$section.$it" } ?: "$section."
    }

    private val HOOKS = Entry("core", "hookspath")
    private val ENTRIES = listOf(Entry("alias"), Entry("include"), Entry("includeif"), HOOKS)

    /** The key `core.hookspath`, which holds the folder of the Git hooks. */
    val hooksPath: String = HOOKS.prefix

    /** Whether [key], such as `alias.p` or `includeif.gitdir:~/x/.path`, is a guarded key. */
    fun guarded(key: String): Boolean = ENTRIES.any { key.startsWith(it.prefix) }

    /** Whether renaming or removing [section], such as `core` or `includeif.gitdir:~/x/`, changes a guarded key. */
    fun section(section: String): Boolean = ENTRIES.any { section.substringBefore('.') == it.section }
}
