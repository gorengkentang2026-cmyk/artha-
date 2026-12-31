package com.stockbitidx.analyzer

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

private val BgDark = Color(0xFF0B1117)
private val SurfaceDark = Color(0xFF131B24)
private val Surface2Dark = Color(0xFF19232F)
private val GreenPrimary = Color(0xFF00B87C)
private val RedDanger = Color(0xFFF05252)
private val BlueInfo = Color(0xFF38BDF8)
private val TextPrimary = Color(0xFFE8EEF5)
private val TextMuted = Color(0xFF8FA1B3)

data class PendingOrder(
    val id: Long,
    val ticker: String,
    val side: String,
    val lots: Int,
    val price: Double,
    val reservedCash: Double = 0.0,
    val avgBuyPrice: Double = 0.0
)

data class DemoTradeHistory(
    val ticker: String,
    val side: String,
    val lots: Int,
    val price: Double,
    val total: Double,
    val realizedPL: Double = 0.0
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = BgDark, surface = SurfaceDark)) {
                StockbitIdxApp()
            }
        }
    }
}

@Composable
fun StockbitIdxApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Analisa, 1 = Demo
    var tickerInput by remember { mutableStateOf("BBCA") }
    var activeTicker by remember { mutableStateOf("BBCA") }
    var timeframe by remember { mutableStateOf(Timeframe.D1) }
    var candles by remember { mutableStateOf<List<Candle>>(emptyList()) }
    var analysis by remember { mutableStateOf<AnalysisResult?>(null) }
    var isLiveSource by remember { mutableStateOf(false) }
    var liveTickOn by remember { mutableStateOf(true) }
    var zoomCount by remember { mutableIntStateOf(40) }

    // Demo State
    var demoCash by remember { mutableDoubleStateOf(10_000_000.0) }
    val holdings = remember { mutableStateMapOf<String, Pair<Int, Double>>() } // ticker -> (lots, avgPrice)
    val lastPrices = remember { mutableStateMapOf<String, Double>() }
    val pendingOrders = remember { mutableStateListOf<PendingOrder>() }
    val historyList = remember { mutableStateListOf<DemoTradeHistory>() }

    fun processPending(sym: String, curPrice: Double) {
        val toRemove = mutableListOf<PendingOrder>()
        pendingOrders.filter { it.ticker == sym }.forEach { o ->
            if (o.side == "BELI" && curPrice <= o.price) {
                val ex = holdings[sym]
                if (ex != null) {
                    val nl = ex.first + o.lots
                    holdings[sym] = nl to ((ex.first * ex.second + o.lots * o.price) / nl)
                } else {
                    holdings[sym] = o.lots to o.price
                }
                historyList.add(0, DemoTradeHistory(sym, "BELI", o.lots, o.price, o.reservedCash))
                toRemove.add(o)
            } else if (o.side == "JUAL" && curPrice >= o.price) {
                val net = o.price * o.lots * 100 * (1 - 0.0025)
                val cost = o.avgBuyPrice * o.lots * 100 * 1.0015
                demoCash += net
                historyList.add(0, DemoTradeHistory(sym, "JUAL", o.lots, o.price, net, net - cost))
                toRemove.add(o)
            }
        }
        pendingOrders.removeAll(toRemove)
    }

    fun loadStock(sym: String, tf: Timeframe) {
        val clean = sym.trim().uppercase().removeSuffix(".JK").ifEmpty { "BBCA" }
        activeTicker = clean
        tickerInput = clean
        timeframe = tf
        scope.launch {
            val (data, live) = YahooFinanceService.fetchCandles(clean, tf)
            candles = data
            isLiveSource = live
            val res = StockAnalyzer.analyze(data, tf.isIntraday)
            analysis = res
            lastPrices[clean] = res.currentPrice
            processPending(clean, res.currentPrice)
        }
    }

    LaunchedEffect(Unit) {
        loadStock("BBCA", Timeframe.D1)
        val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val currentCode = if (Build.VERSION.SDK_INT >= 28) {
            pInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pInfo.versionCode.toLong()
        }
        availableUpdate = UpdateChecker.checkForUpdate(currentCode)
    }

    val updateInfo = availableUpdate
    if (updateInfo != null) {
        AlertDialog(
            onDismissRequest = { availableUpdate = null },
            containerColor = SurfaceDark,
            title = {
                Text(
                    "Update Tersedia (v${updateInfo.versionName})",
                    color = GreenPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Apa saja yang diperbarui:", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    updateInfo.changelog.forEach { item ->
                        Text("• $item", color = TextMuted, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(updateInfo.downloadUrl))
                        context.startActivity(intent)
                        availableUpdate = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GreenPrimary, contentColor = Color.Black)
                ) {
                    Text("Update Sekarang", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { availableUpdate = null }) {
                    Text("Nanti", color = TextMuted)
                }
            }
        )
    }

    // Live Tick 1s simulation
    LaunchedEffect(liveTickOn, activeTicker, timeframe) {
        while (liveTickOn) {
            delay(1000L)
            if (candles.size >= 25) {
                val last = candles.last()
                val tick = StockAnalyzer.getTickSize(last.close)
                val step = listOf(-1, 0, 1, 0).random(Random)
                if (step != 0) {
                    val nextClose = StockAnalyzer.snapToTick(max(tick, last.close + step * tick))
                    val updated = last.copy(
                        close = nextClose,
                        high = max(last.high, nextClose),
                        low = min(last.low, nextClose)
                    )
                    candles = candles.dropLast(1) + updated
                    val res = StockAnalyzer.analyze(candles, timeframe.isIntraday)
                    analysis = res
                    lastPrices[activeTicker] = nextClose
                    processPending(activeTicker, nextClose)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .padding(14.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header & Tabs
        Text("Artha • Saham BEI", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                label = { Text("Analisa") }
            )
            FilterChip(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                label = { Text("Demo") }
            )
            FilterChip(
                selected = liveTickOn,
                onClick = { liveTickOn = !liveTickOn },
                label = { Text(if (liveTickOn) "● Live" else "Live Off") }
            )
        }

        // Search Bar
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = tickerInput,
                onValueChange = { tickerInput = it.uppercase() },
                label = { Text("Kode Saham") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { loadStock(tickerInput, timeframe) },
                colors = ButtonDefaults.buttonColors(containerColor = GreenPrimary, contentColor = Color.Black)
            ) {
                Text("Analisa", fontWeight = FontWeight.Bold)
            }
        }

        // Watchlist Chips
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("BBCA", "BBRI", "BMRI", "TLKM", "ASII", "GOTO").forEach { code ->
                AssistChip(
                    onClick = { loadStock(code, timeframe) },
                    label = { Text(code, color = if (code == activeTicker) GreenPrimary else TextMuted) }
                )
            }
        }

        val res = analysis
        if (selectedTab == 0 && res != null) {
            // Summary Card
            Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("$activeTicker.JK • ${if (isLiveSource) "Live" else "Simulasi"}", color = TextMuted, fontSize = 12.sp)
                    Text(StockAnalyzer.formatRp(res.currentPrice), color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "${res.verdict} (Skor ${res.score}/100)",
                        color = if (res.verdictBullish) GreenPrimary else RedDanger,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // 3 Action Cards: Beli, Target Jual, Stop Loss
            ActionBox("1. BELI DI HARGA", "${StockAnalyzer.formatRp(res.plan.entryLow)} – ${StockAnalyzer.formatRp(res.plan.entryHigh)}", BlueInfo)
            ActionBox("2. TARGET JUAL (TP 1 / TP 2)", "${StockAnalyzer.formatRp(res.plan.tp1)} (+${"%.1f".format(res.plan.tp1Pct)}%) | ${StockAnalyzer.formatRp(res.plan.tp2)}", GreenPrimary)
            ActionBox("3. BATAS RUGI (STOP LOSS)", "${StockAnalyzer.formatRp(res.plan.sl)} (${"%.1f".format(res.plan.slPct)}%)", RedDanger)

            // Timeframe & Zoom Bar
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Timeframe.entries.forEach { tf ->
                    FilterChip(
                        selected = tf == timeframe,
                        onClick = { loadStock(activeTicker, tf) },
                        label = { Text(tf.label) }
                    )
                }
                AssistChip(onClick = { zoomCount = max(12, zoomCount - 8) }, label = { Text("🔍+") })
                AssistChip(onClick = { zoomCount = min(65, zoomCount + 10) }, label = { Text("🔍-") })
            }

            // Candlestick Canvas
            CandlestickChart(candles.takeLast(zoomCount), res.plan)
        } else if (selectedTab == 1 && res != null) {
            DemoTradingScreen(
                activeTicker = activeTicker,
                currentPrice = res.currentPrice,
                demoCash = demoCash,
                holdings = holdings,
                lastPrices = lastPrices,
                pendingOrders = pendingOrders,
                historyList = historyList,
                onBuy = { lots, price ->
                    val cost = price * lots * 100 * 1.0015
                    if (cost <= demoCash) {
                        demoCash -= cost
                        if (price >= res.currentPrice) {
                            val ex = holdings[activeTicker]
                            if (ex != null) {
                                val nl = ex.first + lots
                                holdings[activeTicker] = nl to ((ex.first * ex.second + lots * price) / nl)
                            } else {
                                holdings[activeTicker] = lots to price
                            }
                            historyList.add(0, DemoTradeHistory(activeTicker, "BELI", lots, price, cost))
                        } else {
                            pendingOrders.add(PendingOrder(System.currentTimeMillis(), activeTicker, "BELI", lots, price, reservedCash = cost))
                        }
                    }
                },
                onSell = { lots, price ->
                    val ex = holdings[activeTicker]
                    if (ex != null && lots <= ex.first) {
                        val rem = ex.first - lots
                        if (rem <= 0) holdings.remove(activeTicker) else holdings[activeTicker] = rem to ex.second
                        if (price <= res.currentPrice) {
                            val net = price * lots * 100 * (1 - 0.0025)
                            val cost = ex.second * lots * 100 * 1.0015
                            demoCash += net
                            historyList.add(0, DemoTradeHistory(activeTicker, "JUAL", lots, price, net, net - cost))
                        } else {
                            pendingOrders.add(PendingOrder(System.currentTimeMillis(), activeTicker, "JUAL", lots, price, avgBuyPrice = ex.second))
                        }
                    }
                },
                onReset = {
                    demoCash = 10_000_000.0
                    holdings.clear()
                    pendingOrders.clear()
                    historyList.clear()
                }
            )
        }
    }
}

@Composable
fun ActionBox(title: String, value: String, accent: Color) {
    Card(colors = CardDefaults.cardColors(containerColor = Surface2Dark), shape = RoundedCornerShape(10.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(title, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(value, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun CandlestickChart(candles: List<Candle>, plan: TradePlan) {
    if (candles.isEmpty()) return
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(230.dp).padding(12.dp)) {
            val minP = min(candles.minOf { it.low }, plan.sl) * 0.995
            val maxP = max(candles.maxOf { it.high }, plan.tp2) * 1.005
            val range = max(1.0, maxP - minP)
            val yOf = { p: Double -> ((maxP - p) / range * size.height).toFloat() }

            val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
            drawLine(GreenPrimary, Offset(0f, yOf(plan.tp1)), Offset(size.width, yOf(plan.tp1)), strokeWidth = 2f, pathEffect = dash)
            drawLine(BlueInfo, Offset(0f, yOf(plan.entryMid)), Offset(size.width, yOf(plan.entryMid)), strokeWidth = 2f, pathEffect = dash)
            drawLine(RedDanger, Offset(0f, yOf(plan.sl)), Offset(size.width, yOf(plan.sl)), strokeWidth = 2f, pathEffect = dash)

            val stepX = size.width / candles.size
            val cw = max(4f, stepX * 0.6f)
            candles.forEachIndexed { i, c ->
                val cx = i * stepX + stepX / 2f
                val col = if (c.close >= c.open) GreenPrimary else RedDanger
                drawLine(col, Offset(cx, yOf(c.high)), Offset(cx, yOf(c.low)), strokeWidth = 2.5f)
                val top = yOf(max(c.open, c.close))
                val bot = yOf(min(c.open, c.close))
                drawRect(col, topLeft = Offset(cx - cw / 2f, top), size = Size(cw, max(3f, bot - top)))
            }
        }
    }
}

@Composable
fun DemoTradingScreen(
    activeTicker: String,
    currentPrice: Double,
    demoCash: Double,
    holdings: Map<String, Pair<Int, Double>>,
    lastPrices: Map<String, Double>,
    pendingOrders: List<PendingOrder>,
    historyList: List<DemoTradeHistory>,
    onBuy: (Int, Double) -> Unit,
    onSell: (Int, Double) -> Unit,
    onReset: () -> Unit
) {
    var priceText by remember(activeTicker) { mutableStateOf(currentPrice.toInt().toString()) }
    var lotsText by remember { mutableStateOf("5") }

    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Saldo Kas Demo: ${StockAnalyzer.formatRp(demoCash)}", color = GreenPrimary, fontWeight = FontWeight.Bold)
            Text("Harga Pasar $activeTicker.JK: ${StockAnalyzer.formatRp(currentPrice)}", color = TextMuted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = priceText,
                    onValueChange = { priceText = it },
                    label = { Text("Harga (Rp)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = lotsText,
                    onValueChange = { lotsText = it },
                    label = { Text("Lot") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val p = priceText.toDoubleOrNull() ?: currentPrice
                        val l = lotsText.toIntOrNull() ?: 0
                        if (p > 0 && l > 0) onBuy(l, StockAnalyzer.snapToTick(p))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GreenPrimary, contentColor = Color.Black),
                    modifier = Modifier.weight(1f)
                ) { Text("BELI", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = {
                        val p = priceText.toDoubleOrNull() ?: currentPrice
                        val l = lotsText.toIntOrNull() ?: 0
                        if (p > 0 && l > 0) onSell(l, StockAnalyzer.snapToTick(p))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RedDanger, contentColor = Color.White),
                    modifier = Modifier.weight(1f)
                ) { Text("JUAL", fontWeight = FontWeight.Bold) }
            }
            TextButton(onClick = onReset) { Text("Reset Saldo Rp 10 Juta", color = TextMuted) }
        }
    }

    // Riwayat Status: MENUNGGU / SEDANG BERJALAN / SELESAI
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Riwayat Transaksi & Status", color = TextPrimary, fontWeight = FontWeight.Bold)
            pendingOrders.forEach { o ->
                Text("• ${o.ticker} ${o.side} ${o.lots} Lot @ ${StockAnalyzer.formatRp(o.price)} — [MENUNGGU]", color = BlueInfo, fontSize = 13.sp)
            }
            historyList.forEach { tx ->
                val holding = holdings[tx.ticker]
                val status = if (tx.side == "BELI" && holding != null && holding.first > 0) "SEDANG BERJALAN" else "SELESAI"
                val col = if (status == "SEDANG BERJALAN") BlueInfo else GreenPrimary
                Text("• ${tx.ticker} ${tx.side} ${tx.lots} Lot @ ${StockAnalyzer.formatRp(tx.price)} — [$status]", color = col, fontSize = 13.sp)
            }
            if (pendingOrders.isEmpty() && historyList.isEmpty()) {
                Text("Belum ada transaksi.", color = TextMuted, fontSize = 13.sp)
            }
        }
    }
}
