package app.kagem.core

import java.util.regex.Matcher

/**
 * Android gives every [Matcher] a copy of the whole text outside Java's memory, and Kotlin makes a new one for every match: an extension
 * that looks for its links in a long page held hundreds of copies of it, until the device closed the app. Kotlin's own `Regex` is led here
 * (see `LightMatches` in buildSrc): one copy serves all the matches of a search, and is given back as soon as it ends.
 */
object Matches {
    @JvmStatic
    fun findNext(m: Matcher, from: Int, text: CharSequence): MatchResult? {
        val r = if (m.find(from)) One(m, text, false) else null
        // most searches want the first match only
        drop(m)
        return r
    }

    @JvmStatic
    fun entire(m: Matcher, text: CharSequence): MatchResult? {
        val r = if (m.matches()) One(m, text, false) else null
        drop(m)
        return r
    }

    @JvmStatic fun matches(m: Matcher): Boolean = m.matches().also { drop(m) }

    @JvmStatic fun find(m: Matcher): Boolean = m.find().also { drop(m) }

    @JvmStatic fun replaceAll(m: Matcher, by: String): String = m.replaceAll(by).also { drop(m) }

    @JvmStatic fun replaceFirst(m: Matcher, by: String): String = m.replaceFirst(by).also { drop(m) }

    private fun drop(m: Matcher) {
        m.reset("")
    }

    /** One match, whole in itself: its places are kept, its words are cut from the text when they are asked for. */
    private class One(private val m: Matcher, private val text: CharSequence, private val held: Boolean) : MatchResult {
        private val at = IntArray((m.groupCount() + 1) * 2) { if (it % 2 == 0) m.start(it / 2) else m.end(it / 2) }

        override val range
            get() = at[0] until at[1]

        override val value
            get() = text.substring(at[0], at[1])

        private fun word(i: Int) = if (at[i * 2] < 0) null else text.substring(at[i * 2], at[i * 2 + 1])

        override val groupValues: List<String> =
            object : AbstractList<String>() {
                override val size
                    get() = at.size / 2

                override fun get(index: Int): String {
                    if (index !in 0 until size) throw IndexOutOfBoundsException("No group $index")
                    return word(index).orEmpty()
                }
            }

        override val groups: MatchGroupCollection =
            object : AbstractCollection<MatchGroup?>(), MatchNamedGroupCollection {
                override val size
                    get() = at.size / 2

                override fun isEmpty() = false

                override fun iterator() = (0 until size).asSequence().map { get(it) }.iterator()

                override fun get(index: Int): MatchGroup? {
                    if (index !in 0 until size) throw IndexOutOfBoundsException("No group $index")
                    return word(index)?.let { MatchGroup(it, at[index * 2] until at[index * 2 + 1]) }
                }

                override fun get(name: String): MatchGroup? {
                    val i = names(m.pattern().pattern()).indexOf(name)
                    if (i < 0) throw IllegalArgumentException("No group with name <$name>")
                    return get(i + 1)
                }
            }

        override fun next(): MatchResult? {
            val from = at[1] + if (at[1] == at[0]) 1 else 0
            if (from > text.length) return null
            // the first of a row lets go of its copy; from the second on the row shares one
            return synchronized(m) {
                if (!held) m.reset(text)
                if (m.find(from)) One(m, text, true)
                else {
                    drop(m)
                    null
                }
            }
        }
    }

    /** The names of the groups of [p], in their order; a group without one is null. */
    fun names(p: String): List<String?> {
        val out = ArrayList<String?>()
        var i = 0
        var set = 0
        while (i < p.length) {
            when (p[i]) {
                '\\' ->
                    if (p.startsWith("\\Q", i)) {
                        val e = p.indexOf("\\E", i + 2)
                        i = if (e < 0) p.length else e + 1
                    } else i++
                '[' -> set++
                ']' -> if (set > 0) set--
                '(' ->
                    if (set == 0) {
                        if (!p.startsWith("(?", i)) out += null
                        else if (p.startsWith("(?<", i) && p.getOrNull(i + 3) != '=' && p.getOrNull(i + 3) != '!')
                            out += p.substring(i + 3, p.indexOf('>', i).coerceAtLeast(i + 3))
                    }
            }
            i++
        }
        return out
    }
}
