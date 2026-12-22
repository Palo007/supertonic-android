package com.brahmadeo.supertonic.tts.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

/** The readable part of a web page. */
object WebPageText {

    suspend fun extract(url: String): String = withContext(Dispatchers.IO) {
        val page = Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36")
            .timeout(10000)
            .get()
        page.select("script, style, header, footer, nav, aside, iframe, noscript, .comments, .sidebar, .menu, .nav, .footer, .header, #comments, #sidebar, #footer, #header, #nav").remove()

        // The longest one, because teasers of other stories are often articles too.
        val article = page.select("article").maxByOrNull { it.text().length } ?: page.selectFirst("main")
        if (article?.hasText() == true) return@withContext EbookParser.textBetween(article)

        // Such a name is often on a small box above the text, so this reads on after its end.
        val start = page.selectFirst("[id*=article], [id*=content], [id*=story], [id*=post-body], [class*=article], [class*=content], [class*=story]")
        EbookParser.textBetween(page.body(), start)
    }
}
