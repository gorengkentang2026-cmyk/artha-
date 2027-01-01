package com.stockbitidx.analyzer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL

data class StockNewsItem(
    val title: String,
    val link: String,
    val pubDate: String,
    val source: String,
    val sentiment: String // "POSITIF", "NETRAL", "WASPADA"
)

data class HotStockAlert(
    val ticker: String,
    val price: Double,
    val score: Int,
    val verdict: String,
    val reason: String
)

object NewsService {
    private val positiveKeywords = listOf(
        "naik", "menguat", "rebound", "melonjak", "laba", "dividen",
        "untung", "cuan", "bullish", "akumulasi", "ekspansi", "rekor", "tumbuh"
    )
    private val negativeKeywords = listOf(
        "turun", "melemah", "anjlok", "rugi", "koreksi", "bearish",
        "tekanan", "suspend", "utang", "gagal"
    )

    suspend fun fetchIdxNews(query: String = "saham IHSG BEI"): List<StockNewsItem> =
        withContext(Dispatchers.IO) {
            val encoded = java.net.URLEncoder.encode(query, "UTF-8")
            val rssUrl = "https://news.google.com/rss/search?q=$encoded&hl=id&gl=ID&ceid=ID:id"
            try {
                val conn = (URL(rssUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                if (conn.responseCode != 200) return@withContext fallbackNews()
                val xml = conn.inputStream.bufferedReader().use { it.readText() }
                val parsed = parseRss(xml)
                if (parsed.isEmpty()) fallbackNews() else parsed.take(15)
            } catch (_: Exception) {
                fallbackNews()
            }
        }

    private fun parseRss(xml: String): List<StockNewsItem> {
        val items = mutableListOf<StockNewsItem>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        var insideItem = false
        var title = ""
        var link = ""
        var pubDate = ""
        var source = "Berita Pasar"
        var eventType = parser.eventType

        while (eventType != XmlPullParser.END_DOCUMENT) {
            val tag = parser.name
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    if (tag.equals("item", ignoreCase = true)) {
                        insideItem = true
                        title = ""
                        link = ""
                        pubDate = ""
                        source = "Berita Pasar"
                    } else if (insideItem) {
                        when {
                            tag.equals("title", ignoreCase = true) -> title = parser.nextText()
                            tag.equals("link", ignoreCase = true) -> link = parser.nextText()
                            tag.equals("pubDate", ignoreCase = true) -> pubDate = parser.nextText()
                            tag.equals("source", ignoreCase = true) -> source = parser.nextText()
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (tag.equals("item", ignoreCase = true) && insideItem) {
                        if (title.isNotBlank() && link.isNotBlank()) {
                            val lower = title.lowercase()
                            val sentiment = when {
                                positiveKeywords.any { lower.contains(it) } -> "POSITIF"
                                negativeKeywords.any { lower.contains(it) } -> "WASPADA"
                                else -> "NETRAL"
                            }
                            items.add(
                                StockNewsItem(
                                    title = title.substringBeforeLast(" - ").trim(),
                                    link = link.trim(),
                                    pubDate = pubDate.take(16),
                                    source = source,
                                    sentiment = sentiment
                                )
                            )
                        }
                        insideItem = false
                    }
                }
            }
            eventType = parser.next()
        }
        return items
    }

    suspend fun scanHotStocks(tickers: List<String>): List<HotStockAlert> =
        withContext(Dispatchers.IO) {
            val alerts = mutableListOf<HotStockAlert>()
            for (t in tickers) {
                try {
                    val (candles, _) = YahooFinanceService.fetchCandles(t, Timeframe.D1)
                    if (candles.size >= 25) {
                        val res = StockAnalyzer.analyze(candles, false)
                        if (res.score >= 62) {
                            alerts.add(
                                HotStockAlert(
                                    ticker = t,
                                    price = res.currentPrice,
                                    score = res.score,
                                    verdict = res.verdict,
                                    reason = "RSI ${"%.1f".format(res.rsi)}, potensi naik ke ${StockAnalyzer.formatRp(res.plan.tp1)}"
                                )
                            )
                        }
                    }
                } catch (_: Exception) {
                }
            }
            alerts.sortedByDescending { it.score }
        }

    private fun fallbackNews(): List<StockNewsItem> = listOf(
        StockNewsItem(
            title = "Perbankan Big Caps (BBCA, BBRI, BMRI) Tetap Jadi Penopang Utama IHSG",
            link = "https://www.idx.co.id",
            pubDate = "Hari ini",
            source = "Artha Market Info",
            sentiment = "POSITIF"
        ),
        StockNewsItem(
            title = "Tips Pemula: Perhatikan Volume dan Support Sebelum Membeli Saham",
            link = "https://www.idx.co.id",
            pubDate = "Hari ini",
            source = "Edukasi BEI",
            sentiment = "NETRAL"
        )
    )
}
