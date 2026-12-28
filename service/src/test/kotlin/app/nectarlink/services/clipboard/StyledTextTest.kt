// SPDX-License-Identifier: GPL-3.0-or-later
package app.nectarlink.services.clipboard

import android.text.Spanned
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.lang.reflect.Proxy

class StyledTextTest {
    /** Text with [styles] character styles on it. */
    private fun styled(styles: Int): Spanned = Proxy.newProxyInstance(
        javaClass.classLoader,
        arrayOf(Spanned::class.java),
    ) { _, method, args ->
        when (method.name) {
            "length" -> 5
            "getSpans" -> java.lang.reflect.Array.newInstance(args[2] as Class<*>, styles)
            else -> throw UnsupportedOperationException(method.name)
        }
    } as Spanned

    @Test
    fun styles_become_html() {
        assertEquals("<b>hello</b>", styledHtml(styled(1)) { "<b>hello</b>" })
    }

    @Test
    fun text_without_styles_has_no_html() {
        assertNull(styledHtml(null) { "<p>" })
        assertNull(styledHtml("hello") { "<p>" })
        assertNull(styledHtml(styled(0)) { "<p>" })
        assertNull(styledHtml(styled(1)) { " " })
    }

    @Test
    fun a_style_android_cannot_write_leaves_the_plain_text() {
        assertNull(styledHtml(styled(1)) { throw NullPointerException("style with nothing in it") })
    }
}
