package io.duox.filemanager.engine

/**
 * Filename matching used by in-folder filter and recursive search.
 * Plain queries are case-insensitive substrings. `*` and `?` enable glob mode.
 */
object Wildcard {
    fun matches(name: String, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return if (q.contains('*') || q.contains('?')) {
            globToRegex(q).matches(name)
        } else {
            name.contains(q, ignoreCase = true)
        }
    }

    fun globToRegex(glob: String): Regex {
        val builder = StringBuilder("^")
        for (ch in glob) {
            when (ch) {
                '*' -> builder.append(".*")
                '?' -> builder.append('.')
                '.', '(', ')', '+', '|', '^', '$', '@', '%', '{', '}', '[', ']', '\\' -> {
                    builder.append('\\').append(ch)
                }
                else -> builder.append(ch)
            }
        }
        builder.append('$')
        return Regex(builder.toString(), RegexOption.IGNORE_CASE)
    }
}
