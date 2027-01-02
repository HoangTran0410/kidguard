package dev.kidguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbEndTest {
    private fun sh(cmd: String): String = ProcessBuilder("sh", "-c", AdbEnd.wrap(cmd)).redirectErrorStream(true).start().run { outputStream.close(); inputStream.readBytes().toString(Charsets.UTF_8).also { waitFor() } }

    @Test fun markComesLastAndIsStripped() {
        for ((cmd, want) in listOf("echo done" to "done", "true" to "", "printf abc" to "abc", "echo a; exit 3" to "a", "echo a # note" to "a", "echo a; echo b" to "a\nb", "false && echo x" to "")) {
            val out = sh(cmd)
            assertTrue(cmd, AdbEnd.reached(out.toByteArray())); assertEquals(cmd, want, AdbEnd.strip(out))
        }
    }

    @Test fun notBeforeTheEnd() {
        assertFalse(AdbEnd.reached("done\n".toByteArray())); assertFalse(AdbEnd.reached("${AdbEnd.MARK}\nmore\n".toByteArray())); assertFalse(AdbEnd.reached(ByteArray(0)))
        assertEquals("error: closed", AdbEnd.strip("error: closed\n"))   // no mark (shell died): as before
    }
}
