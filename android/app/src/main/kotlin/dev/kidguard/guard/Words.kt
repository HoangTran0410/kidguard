package dev.kidguard

import org.json.JSONObject

/**
 * Forms of address of this phone (rules `words`): the phone may be a grandparent's, managed by their children.
 * [who] = the person holding the phone (default "con"), [by] = the people managing it (default "bố mẹ"); "" = default.
 * The texts are written for a child; [swap] exchanges the words in a text TEMPLATE, before names / messages are filled in,
 * so nothing a person typed is ever changed. Vietnamese does not inflect, so a whole-word swap reads right; English has
 * no such forms and gets neutral words. The same rules live in the page (`ui/assets/core.js` t.sw): both run
 * src/test/resources/words-cases.json.
 */
data class Words(val who: String = "", val by: String = "") {
    val on: Boolean get() = who.isNotEmpty() || by.isNotEmpty()
    fun toJson(): JSONObject = JSONObject().put("who", who).put("by", by)

    fun swap(lang: String, s: String): String = when {
        !on || s.isEmpty() -> s
        lang == "vi" -> VI.replace(s) { m -> vi(s, m) }
        else -> EN.replace(s) { m ->
            val k = m.value.lowercase()
            if (k.startsWith("parent") && before(s, m) == "kidguard") m.value else cased(m.value, EN_MAP[k] ?: m.value)
        }
    }

    private fun vi(s: String, m: MatchResult): String {
        val k = m.value.lowercase(); val b = before(s, m)
        val to = when (k) {
            "bố mẹ" -> by.ifEmpty { return m.value }
            // the app is called "KidGuard Phụ huynh"; "trang / PIN / app phụ huynh" = "trang / PIN / app quản lý"
            "phụ huynh" -> if (b == "kidguard") return m.value else if (b in MGR) "quản lý" else "người quản lý"
            else -> if (who.isEmpty() || b in MANY || b.toIntOrNull() != null || s.countAt(m.range.first)) return m.value else who
        }
        return cased(m.value, to)
    }

    /** "{0} con", "%d con": a count of children in a list, not the holder of this phone. */
    private fun String.countAt(at: Int) = COUNT.containsMatchIn(substring((at - 8).coerceAtLeast(0), at))
    private fun before(s: String, m: MatchResult) = LAST.find(s.substring((m.range.first - 14).coerceAtLeast(0), m.range.first))?.groupValues?.get(1)?.lowercase() ?: ""

    companion object {
        const val MAX = 16
        private val VI = Regex("(?<![\\p{L}\\p{N}])(bố mẹ|phụ huynh|con|bé)(?![\\p{L}\\p{N}]| (?:\\(\\d|khác))", RegexOption.IGNORE_CASE)
        private val LAST = Regex("([\\p{L}\\p{N}]+) $")
        private val COUNT = Regex("(\\{\\d\\}|%(\\d\\\$)?d) $")
        private val MANY = setOf("các", "mọi", "mỗi", "nhiều", "những", "vài", "từng", "chọn", "chưa", "trang")   // "trang con" = a sub-page
        private val MGR = setOf("trang", "app", "pin", "máy")
        private val EN_MAP = linkedMapOf(
            "your child's phone" to "the managed phone", "your kid's phone" to "the managed phone",
            "child's phone" to "managed phone", "kid's phone" to "managed phone", "kids' phones" to "managed phones",
            "your child's" to "the user's", "your kid's" to "the user's", "your child" to "the user", "your kid" to "the user",
            "your parents are" to "your family is", "your parents have" to "your family has", "your parents" to "your family", "your parent" to "your family",
            "child's" to "user's", "kid's" to "user's", "children" to "users", "child" to "user", "kids" to "users", "kid" to "user",
            "parent's" to "manager's", "parents'" to "managers'", "parents" to "managers", "parent" to "manager",
        )
        private val EN = Regex("(?<![\\p{L}\\p{N}])(" + EN_MAP.keys.joinToString("|") + ")(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)

        private fun cased(was: String, to: String): String = when {
            was.length > 1 && was == was.uppercase() -> to.uppercase()
            was[0].isUpperCase() -> to.replaceFirstChar { it.uppercase() }
            else -> to
        }

        /** Letters and single spaces only: the words land inside HTML on the page and in notifications here. */
        fun clean(s: String?): String = (s ?: "").filter { it.isLetter() || it == ' ' }.replace(Regex(" +"), " ").trim().take(MAX).trim()
        fun fromJson(o: JSONObject?): Words {
            val w = clean(o?.optString("who", "")); val b = clean(o?.optString("by", ""))
            return Words(if (w.lowercase() == "con") "" else w, if (b.lowercase() == "bố mẹ") "" else b)
        }

        /** The words in force on this phone; set whenever the rules are read or written ([Store.baseRules]). */
        @Volatile var cur: Words = Words()
    }
}
