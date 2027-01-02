package com.stockbitidx.analyzer

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class Candle(
    val date: String,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Long
)

data class TradePlan(
    val entryLow: Double,
    val entryHigh: Double,
    val entryMid: Double,
    val breakoutEntry: Double,
    val tp1: Double,
    val tp2: Double,
    val sl: Double,
    val tp1Pct: Double,
    val tp2Pct: Double,
    val slPct: Double,
    val rr1: String
)

data class AnalysisResult(
    val currentPrice: Double,
    val change: Double,
    val changePct: Double,
    val tickSize: Double,
    val rsi: Double,
    val macdHist: Double,
    val volumeRatio: Double,
    val sma20: List<Double?>,
    val score: Int,
    val verdict: String,
    val verdictBullish: Boolean,
    val plan: TradePlan
)

object StockAnalyzer {
    fun getTickSize(price: Double): Double = when {
        price < 200 -> 1.0
        price < 500 -> 2.0
        price < 2000 -> 5.0
        price < 5000 -> 10.0
        else -> 25.0
    }

    fun snapToTick(price: Double, direction: String = "nearest"): Double {
        if (price <= 0) return 1.0
        val tick = getTickSize(price)
        val ratio = price / tick
        val steps = when (direction) {
            "down" -> floor(ratio + 1e-9)
            "up" -> ceil(ratio - 1e-9)
            else -> kotlin.math.round(ratio)
        }
        return max(tick, steps * tick)
    }

    fun formatRp(value: Double): String {
        val nf = NumberFormat.getNumberInstance(Locale("id", "ID"))
        return "Rp ${nf.format(value.roundToInt())}"
    }

    fun calcSMA(values: List<Double>, period: Int): List<Double?> {
        val out = MutableList<Double?>(values.size) { null }
        if (values.size < period) return out
        var sum = 0.0
        for (i in values.indices) {
            sum += values[i]
            if (i >= period) sum -= values[i - period]
            if (i >= period - 1) out[i] = sum / period
        }
        return out
    }

    fun calcEMA(values: List<Double>, period: Int): List<Double?> {
        val out = MutableList<Double?>(values.size) { null }
        if (values.size < period) return out
        val k = 2.0 / (period + 1)
        var ema = values.take(period).average()
        out[period - 1] = ema
        for (i in period until values.size) {
            ema = values[i] * k + ema * (1.0 - k)
            out[i] = ema
        }
        return out
    }

    fun calcMACDHistogram(closes: List<Double>): Double {
        val ema12 = calcEMA(closes, 12)
        val ema26 = calcEMA(closes, 26)
        val macdLine = closes.indices.mapNotNull { i ->
            val f = ema12[i]
            val s = ema26[i]
            if (f != null && s != null) f - s else null
        }
        if (macdLine.size < 9) return 0.0
        val signal = calcEMA(macdLine, 9).lastOrNull() ?: 0.0
        return macdLine.last() - signal
    }

    fun calcRSI(closes: List<Double>, period: Int = 14): Double {
        if (closes.size <= period) return 50.0
        var gains = 0.0
        var losses = 0.0
        for (i in 1..period) {
            val diff = closes[i] - closes[i - 1]
            if (diff >= 0) gains += diff else losses -= diff
        }
        var avgGain = gains / period
        var avgLoss = losses / period
        for (i in (period + 1) until closes.size) {
            val diff = closes[i] - closes[i - 1]
            val gain = if (diff > 0) diff else 0.0
            val loss = if (diff < 0) -diff else 0.0
            avgGain = (avgGain * (period - 1) + gain) / period
            avgLoss = (avgLoss * (period - 1) + loss) / period
        }
        return if (avgLoss == 0.0) 100.0 else 100.0 - 100.0 / (1.0 + avgGain / avgLoss)
    }

    fun calcATR(candles: List<Candle>, period: Int = 14): Double {
        if (candles.size < 2) return candles.last().close * 0.02
        val tr = candles.mapIndexed { i, c ->
            if (i == 0) c.high - c.low
            else {
                val prev = candles[i - 1].close
                max(c.high - c.low, max(abs(c.high - prev), abs(c.low - prev)))
            }
        }
        return tr.takeLast(min(period, tr.size)).average()
    }

    private fun findSwingSupportResistance(candles: List<Candle>, currentPrice: Double): Pair<List<Double>, List<Double>> {
        val slice = candles.takeLast(min(candles.size, 45))
        val supports = mutableListOf<Double>()
        val resistances = mutableListOf<Double>()
        for (i in 2 until slice.size - 2) {
            val c = slice[i]
            if (c.low <= slice[i - 1].low && c.low <= slice[i - 2].low && c.low <= slice[i + 1].low && c.low <= slice[i + 2].low) {
                if (c.low < currentPrice) supports.add(snapToTick(c.low, "down"))
            }
            if (c.high >= slice[i - 1].high && c.high >= slice[i - 2].high && c.high >= slice[i + 1].high && c.high >= slice[i + 2].high) {
                if (c.high > currentPrice) resistances.add(snapToTick(c.high, "up"))
            }
        }
        return supports.distinct().sortedDescending() to resistances.distinct().sorted()
    }

    fun analyze(candles: List<Candle>, isIntraday: Boolean): AnalysisResult {
        require(candles.size >= 25) { "Minimal 25 candle dibutuhkan." }
        val closes = candles.map { it.close }
        val last = candles.last()
        val prev = candles[candles.size - 2]

        val currentPrice = last.close
        val change = currentPrice - prev.close
        val changePct = (change / prev.close) * 100.0

        val sma20List = calcSMA(closes, 20)
        val sma50List = calcSMA(closes, min(50, closes.size - 1))
        val ema9 = calcEMA(closes, 9).lastOrNull() ?: currentPrice
        val ema21 = calcEMA(closes, 21).lastOrNull() ?: ema9
        val lastSma20 = sma20List.last() ?: currentPrice
        val lastSma50 = sma50List.last() ?: lastSma20
        val rsi = calcRSI(closes, 14)
        val macdHist = calcMACDHistogram(closes)
        val atr = calcATR(candles, 14)

        val avgVol = candles.takeLast(20).map { it.volume.toDouble() }.average().coerceAtLeast(1.0)
        val volumeRatio = last.volume.toDouble() / avgVol

        val pivot = (prev.high + prev.low + prev.close) / 3.0
        val pS1 = snapToTick(2 * pivot - prev.high, "down")
        val pS2 = snapToTick(pivot - (prev.high - prev.low), "down")
        val pR1 = snapToTick(2 * pivot - prev.low, "up")
        val pR2 = snapToTick(pivot + (prev.high - prev.low), "up")

        val (swingSups, swingRess) = findSwingSupportResistance(candles, currentPrice)
        val s1 = (swingSups + pS1).filter { it < currentPrice }.maxOrNull() ?: snapToTick(currentPrice - atr * 1.1, "down")
        val s2 = (swingSups + pS2).filter { it < s1 * 0.985 }.maxOrNull() ?: snapToTick(s1 - atr * 1.2, "down")
        val r1 = (swingRess + pR1).filter { it > currentPrice }.minOrNull() ?: snapToTick(currentPrice + atr * 1.3, "up")
        val r2 = (swingRess + pR2).filter { it > r1 * 1.015 }.minOrNull() ?: snapToTick(r1 + atr * 1.5, "up")

        // Multi-factor scoring: Trend + Momentum (MACD) + RSI + Volume Confirmation + Support Proximity
        var score = 50
        if (isIntraday) {
            if (ema9 > ema21) score += 12 else score -= 10
        } else {
            if (currentPrice > lastSma20) score += 10 else score -= 9
            if (lastSma20 > lastSma50) score += 10 else score -= 8
        }

        if (macdHist > 0) score += 10 else score -= 8

        when {
            rsi <= 32 -> score += 14
            rsi >= 70 -> score -= 14
            rsi >= 50 -> score += 7
            else -> score -= 4
        }

        // Volume spike confirmation
        if (volumeRatio >= 1.25 && change >= 0) score += 8
        else if (volumeRatio >= 1.25 && change < 0) score -= 6

        val distSupportPct = ((currentPrice - s1) / currentPrice) * 100.0
        if (distSupportPct <= 2.2) score += 6

        score = score.coerceIn(5, 95)

        val verdict = when {
            score >= 72 -> "SANGAT LAYAK BELI"
            score >= 58 -> "LAYAK BELI (CICIL)"
            score <= 35 -> "HINDARI / JUAL"
            else -> "TUNGGU DULU"
        }

        val tick = getTickSize(currentPrice)
        val entryLow: Double
        val entryHigh: Double
        val breakoutEntry: Double
        val tp1: Double
        val tp2: Double
        val sl: Double

        if (isIntraday) {
            // Scalping: ketat, TP realistis di resistance terdekat, SL maksimal ~2.2%
            entryLow = snapToTick(max(s1, currentPrice - atr * 0.55), "down")
            entryHigh = max(entryLow, snapToTick(min(currentPrice, entryLow + atr * 0.35), "up"))
            val mid = snapToTick((entryLow + entryHigh) / 2.0)
            sl = snapToTick(max(entryLow * 0.978, entryLow - atr * 0.65), "down")
            val riskUnit = max(tick * 2, mid - sl)
            breakoutEntry = snapToTick(max(r1, currentPrice + tick * 2), "up")
            tp1 = snapToTick(max(mid + riskUnit * 1.4, min(r1, mid + atr * 1.1)), "up")
            tp2 = snapToTick(max(tp1 + tick * 2, mid + riskUnit * 2.2), "up")
        } else {
            // Swing: beli di support kuat, SL disiplin maksimal ~4%, TP1 minimal 1.5x risiko
            entryLow = snapToTick(max(s2, s1 - atr * 0.35), "down")
            entryHigh = max(entryLow, snapToTick(min(currentPrice, s1 + atr * 0.3), "up"))
            val mid = snapToTick((entryLow + entryHigh) / 2.0)
            sl = snapToTick(max(entryLow * 0.96, s1 - atr * 0.85), "down")
            val riskUnit = max(tick * 3, mid - sl)
            breakoutEntry = snapToTick(r1 + getTickSize(r1), "up")
            tp1 = snapToTick(max(mid + riskUnit * 1.5, r1), "up")
            tp2 = snapToTick(max(tp1 + riskUnit * 0.9, r2), "up")
        }

        val entryMid = snapToTick((entryLow + entryHigh) / 2.0)
        val risk = max(tick, entryMid - sl)
        val rr1 = String.format(Locale.US, "%.1f", (tp1 - entryMid) / risk)

        return AnalysisResult(
            currentPrice = currentPrice,
            change = change,
            changePct = changePct,
            tickSize = tick,
            rsi = rsi,
            macdHist = macdHist,
            volumeRatio = volumeRatio,
            sma20 = sma20List,
            score = score,
            verdict = verdict,
            verdictBullish = score >= 58,
            plan = TradePlan(
                entryLow = entryLow,
                entryHigh = entryHigh,
                entryMid = entryMid,
                breakoutEntry = breakoutEntry,
                tp1 = tp1,
                tp2 = tp2,
                sl = sl,
                tp1Pct = ((tp1 - entryMid) / entryMid) * 100.0,
                tp2Pct = ((tp2 - entryMid) / entryMid) * 100.0,
                slPct = ((sl - entryMid) / entryMid) * 100.0,
                rr1 = rr1
            )
        )
    }

    data class BacktestSummary(
        val totalTrades: Int,
        val wins: Int,
        val losses: Int,
        val winRate: Double,
        val finalEquity: Double,
        val totalReturnPct: Double
    )

    fun runBacktest(candles: List<Candle>, isIntraday: Boolean, initialCapital: Double = 10_000_000.0): BacktestSummary {
        if (candles.size < 35) {
            return BacktestSummary(0, 0, 0, 0.0, initialCapital, 0.0)
        }
        val window = 26
        val step = if (isIntraday) 3 else 4
        val maxHold = if (isIntraday) 12 else 14
        var equity = initialCapital
        var wins = 0
        var losses = 0
        var total = 0

        var i = window
        while (i < candles.size - 3) {
            val res = analyze(candles.subList(0, i + 1), isIntraday)
            if (res.score >= 58) {
                val entryTarget = res.plan.entryHigh
                val tp1 = res.plan.tp1
                val sl = res.plan.sl
                var filled = false
                var entryPrice = entryTarget
                var exitPrice: Double? = null

                val endIdx = min(candles.size - 1, i + maxHold)
                for (j in (i + 1)..endIdx) {
                    val bar = candles[j]
                    if (!filled) {
                        if (bar.low <= entryTarget) {
                            filled = true
                            entryPrice = min(bar.open, entryTarget)
                        }
                        continue
                    }
                    if (bar.low <= sl) {
                        exitPrice = sl
                        losses++
                        break
                    }
                    if (bar.high >= tp1) {
                        exitPrice = tp1
                        wins++
                        break
                    }
                }
                if (filled) {
                    val ex = exitPrice ?: candles[endIdx].close
                    val netPct = ((ex - entryPrice) / entryPrice) * 100.0 - 0.4
                    equity += equity * (netPct / 100.0)
                    total++
                    i += 2
                }
            }
            i += step
        }
        val closed = wins + losses
        val winRate = if (closed > 0) (wins.toDouble() / closed) * 100.0 else 0.0
        val retPct = ((equity - initialCapital) / initialCapital) * 100.0
        return BacktestSummary(total, wins, losses, winRate, equity, retPct)
    }
}
