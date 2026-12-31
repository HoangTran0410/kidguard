package dev.kidguard

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.util.SparseArray
import java.util.Collections
import java.util.WeakHashMap

/** Our own texts with this phone's forms of address ([Words]); everything else is the wrapped resources' (same assets). */
@Suppress("DEPRECATION")
class WordsRes private constructor(src: Resources, private val w: Words) : Resources(src.assets, src.displayMetrics, src.configuration) {
    private val base = Configuration(src.configuration)
    private val lang = base.locales[0].language
    private val seen = SparseArray<CharSequence>()

    private fun sw(s: CharSequence): CharSequence {
        if (s !is Spanned) return w.swap(lang, s.toString())
        val o = s.toString(); val n = w.swap(lang, o)
        return if (n == o) s else SpannableStringBuilder(n).apply {   // styled text: keep the styles whose text is still found
            for (sp in s.getSpans(0, s.length, Any::class.java)) {
                val part = w.swap(lang, o.substring(s.getSpanStart(sp), s.getSpanEnd(sp))); val at = n.indexOf(part)
                if (part.isNotEmpty() && at >= 0) setSpan(sp, at, at + part.length, s.getSpanFlags(sp))
            }
        }
    }
    private fun own(id: Int) = id ushr 24 == 0x7f
    override fun getText(id: Int): CharSequence {
        if (!own(id)) return super.getText(id)
        synchronized(seen) { seen.get(id)?.let { return it } }
        return sw(super.getText(id)).also { synchronized(seen) { seen.put(id, it) } }
    }
    override fun getText(id: Int, def: CharSequence?): CharSequence? = if (own(id)) runCatching { getText(id) }.getOrDefault(def) else super.getText(id, def)
    override fun getQuantityText(id: Int, quantity: Int): CharSequence = super.getQuantityText(id, quantity).let { if (own(id)) sw(it) else it }
    override fun getStringArray(id: Int): Array<String> = super.getStringArray(id).let { a -> if (own(id)) Array(a.size) { w.swap(lang, a[it]) } else a }

    companion object {
        private val made = Collections.synchronizedMap(WeakHashMap<Resources, WordsRes>())
        /** [src] in this phone's words; [src] itself with the default ones (no cost for a child's phone). */
        fun of(src: Resources): Resources {
            val w = Words.cur
            if (!w.on || src is WordsRes) return src
            made[src]?.let { if (it.w == w && it.base == src.configuration) return it }
            return runCatching { WordsRes(src, w).also { made[src] = it } }.getOrDefault(src)
        }
    }
}

/** Base context of an activity that asks for its resources through it. */
class WordsCtx(base: Context) : ContextWrapper(base) { override fun getResources(): Resources = WordsRes.of(super.getResources()) }
