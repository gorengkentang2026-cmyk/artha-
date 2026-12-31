package com.stockbitidx.analyzer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin
import kotlin.random.Random

enum class Timeframe(
    val label: String,
    val interval: String,
    val range: String,
    val isIntraday: Boolean
) {
    M1("1m", "1m", "1d", true),
    M5("5m", "5m", "5d", true),
    M15("15m", "15m", "5d", true),
    M30("30m", "30m", "1mo", true),
    H1("1H", "60m", "1mo", true),
    D1("1D", "1d", "6mo", false),
    W1("1W", "1wk", "2y", false),
    MO1("1M", "1mo", "5y", false)
}

object YahooFinanceService {
    suspend fun fetchCandles(ticker: String, tf: Timeframe): Pair<List<Candle>, Boolean> =
        withContext(Dispatchers.IO) {
            val clean = ticker.trim().uppercase().removeSuffix(".JK")
            val urlStr =
                "https://query1.finance.yahoo.com/v8/finance/chart/$clean.JK?range=${tf.range}&interval=${tf.interval}"
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(body)
                val result = root.getJSONObject("chart").getJSONArray("result").getJSONObject(0)
                val timestamps = result.getJSONArray("timestamp")
                val quote = result.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)

                val opens = quote.getJSONArray("open")
                val highs = quote.getJSONArray("high")
                val lows = quote.getJSONArray("low")
                val closes = quote.getJSONArray("close")
                val volumes = quote.optJSONArray("volume")

                val fmt = SimpleDateFormat(if (tf.isIntraday) "dd MMM HH:mm" else "yyyy-MM-dd", Locale("id", "ID"))
                val list = mutableListOf<Candle>()
                for (i in 0 until timestamps.length()) {
                    if (opens.isNull(i) || closes.isNull(i) || highs.isNull(i) || lows.isNull(i)) continue
                    list.add(
                        Candle(
                            date = fmt.format(Date(timestamps.getLong(i) * 1000L)),
                            open = StockAnalyzer.snapToTick(opens.getDouble(i)),
                            high = StockAnalyzer.snapToTick(highs.getDouble(i), "up"),
                            low = StockAnalyzer.snapToTick(lows.getDouble(i), "down"),
                            close = StockAnalyzer.snapToTick(closes.getDouble(i)),
                            volume = volumes?.optLong(i, 0L) ?: 0L
                        )
                    )
                }
                if (list.size < 25) throw IllegalStateException("Data kurang")
                list to true
            } catch (_: Exception) {
                generatePreset(clean, tf) to false
            }
        }

    private fun generatePreset(ticker: String, tf: Timeframe): List<Candle> {
        val base = when (ticker) {
            "BBCA" -> 9650.0
            "BBRI" -> 4320.0
            "BMRI" -> 6150.0
            "TLKM" -> 2740.0
            "ASII" -> 4980.0
            "GOTO" -> 72.0
            else -> 2500.0
        }
        val rand = Random(ticker.hashCode() + tf.ordinal)
        var price = base
        val list = mutableListOf<Candle>()
        for (i in 65 downTo 1) {
            val ret = sin(i / 6.0) * 0.006 + (rand.nextDouble() - 0.48) * 0.015
            val open = StockAnalyzer.snapToTick(price)
            val close = StockAnalyzer.snapToTick(open * (1 + ret))
            val high = StockAnalyzer.snapToTick(maxOf(open, close) * 1.008, "up")
            val low = StockAnalyzer.snapToTick(minOf(open, close) * 0.992, "down")
            list.add(Candle("H-$i", open, high, low, close, 25_000_000L))
            price = close
        }
        return list
    }
}
