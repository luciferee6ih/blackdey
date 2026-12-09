package com.uacspoofer.mobile.pool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramHtmlExtractorTest {

    @Test
    fun extractEmptyHtmlReturnsEmptyList() {
        val result = TelegramHtmlExtractor.extract("")
        assertTrue(result.isEmpty())
    }

    @Test
    fun extractSingleMessageWithBrAndEntities() {
        val html = """
            <div class="tgme_widget_message_wrap">
              <div class="tgme_widget_message_text js-message_text" dir="auto">
                vless://uuid@1.2.3.4:443?security=tls&amp;sni=example.com#tag<br>
                trojan://pwd@5.6.7.8:443#&quot;test&#39;s&quot;
              </div>
              <div class="tgme_widget_message_footer"></div>
            </div>
        """.trimIndent()

        val extracted = TelegramHtmlExtractor.extract(html)
        assertEquals(1, extracted.size)
        val text = extracted[0]
        assertTrue(text.contains("vless://uuid@1.2.3.4:443?security=tls&sni=example.com#tag"))
        assertTrue(text.contains("trojan://pwd@5.6.7.8:443#\"test's\""))
    }

    @Test
    fun extractMultipleMessages() {
        val html = """
            <div class="tgme_widget_message_text" dir="auto">Message 1: ss://Y2hhY2hhMjA6cGFzcw@1.1.1.1:8388</div>
            <div class="tgme_widget_message_info">info</div>
            <div class="tgme_widget_message_text" dir="auto">Message 2: &#x31;&#x32;&#x33;</div>
            <div class="tgme_widget_message_footer">footer</div>
        """.trimIndent()

        val extracted = TelegramHtmlExtractor.extract(html)
        assertEquals(2, extracted.size)
        assertEquals("Message 1: ss://Y2hhY2hhMjA6cGFzcw@1.1.1.1:8388", extracted[0])
        assertEquals("Message 2: 123", extracted[1])
    }

    @Test
    fun decodeHtmlEntities() {
        val decoded = TelegramHtmlExtractor.decodeHtml("&amp; &lt; &gt; &quot; &#39; &apos; &#65; &#x42;")
        assertEquals("& < > \" ' ' A B", decoded)
    }
}
