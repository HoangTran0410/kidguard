package dev.kidguard

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WordsTest {
    /** Same cases as the page: scripts/check-words.mjs. */
    @Test fun cases() {
        val a = JSONArray(javaClass.getResource("/words-cases.json")!!.readText())
        for (i in 0 until a.length()) a.getJSONObject(i).let { c ->
            assertEquals(c.getString("out"), Words(c.getString("who"), c.getString("by")).swap(c.getString("lang"), c.getString("in")))
        }
    }

    @Test fun clean() {
        assertEquals("bà Năm", Words.clean("  bà   Năm<b>".replace("<b>", "")))
        assertEquals("mẹscript", Words.clean("mẹ<script>"))
        assertEquals(Words(), Words.fromJson(null))
        assertEquals(Words(), Words.fromJson(JSONObject("""{"who":"Con","by":"Bố mẹ"}""")))
        assertFalse(Words().on)
    }

    @Test fun rulesKeepThem() {
        val r = Rules.fromJson(JSONObject("""{"words":{"who":"mẹ","by":"con"}}"""))
        assertEquals(Words("mẹ", "con"), r.words)
        assertEquals(r.words, Rules.fromJson(r.toJson()).words)
    }
}
