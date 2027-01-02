package com.stockbitidx.analyzer

import android.accounts.AccountManager
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

private val BgDark = Color(0xFF0B1117)
private val SurfaceDark = Color(0xFF131B24)
private val Surface2Dark = Color(0xFF19232F)
private val GreenPrimary = Color(0xFF00B87C)
private val RedDanger = Color(0xFFF05252)
private val BlueInfo = Color(0xFF38BDF8)
private val GoldWarn = Color(0xFFF59E0B)
private val TextPrimary = Color(0xFFE8EEF5)
private val TextMuted = Color(0xFF8FA1B3)

fun nowTimestamp(): String =
    SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale("id", "ID")).format(Date())

data class PendingOrder(
    val id: Long,
    val ticker: String,
    val side: String,
    val lots: Int,
    val price: Double,
    val reservedCash: Double = 0.0,
    val avgBuyPrice: Double = 0.0,
    val timestamp: String = nowTimestamp()
)

data class DemoTradeHistory(
    val id: Long = System.currentTimeMillis() + Random.nextLong(1000),
    val ticker: String,
    val side: String,
    val lots: Int,
    val price: Double,
    val total: Double,
    val realizedPL: Double = 0.0,
    val timestamp: String = nowTimestamp(),
    val remainingLots: Int = if (side == "BELI") lots else 0
)

data class ConfirmDialogState(
    val title: String,
    val message: String,
    val onConfirm: () -> Unit
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = BgDark, surface = SurfaceDark)) {
                ArthaApp()
            }
        }
    }
}

@Composable
fun ArthaApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authPrefs = remember { context.getSharedPreferences("artha_auth_prefs", Context.MODE_PRIVATE) }

    // User Login / Google Account state
    var loggedInEmail by remember { mutableStateOf(authPrefs.getString("user_email", "Tamu (Lokal)") ?: "Tamu (Lokal)") }
    var showLoginDialog by remember { mutableStateOf(false) }

    val userKey = remember(loggedInEmail) {
        "artha_user_" + loggedInEmail.lowercase().replace(Regex("[^a-z0-9]"), "_")
    }
    val prefs = remember(userKey) { context.getSharedPreferences(userKey, Context.MODE_PRIVATE) }

    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0=Analisa, 1=Demo, 2=Berita, 3=Belajar
    var tickerInput by remember { mutableStateOf("BBCA") }
    var activeTicker by remember { mutableStateOf("BBCA") }
    var timeframe by remember { mutableStateOf(Timeframe.D1) }
    var candles by remember { mutableStateOf<List<Candle>>(emptyList()) }
    var analysis by remember { mutableStateOf<AnalysisResult?>(null) }
    var isLiveSource by remember { mutableStateOf(false) }
    var liveTickOn by remember { mutableStateOf(true) }

    var zoomCount by remember { mutableIntStateOf(38) }
    var panOffset by remember { mutableIntStateOf(0) }

    var newsList by remember { mutableStateOf<List<StockNewsItem>>(emptyList()) }
    var hotAlerts by remember { mutableStateOf<List<HotStockAlert>>(emptyList()) }
    var showHotPopup by remember { mutableStateOf<HotStockAlert?>(null) }

    // Confirmation Dialog State
    var confirmDialog by remember { mutableStateOf<ConfirmDialogState?>(null) }

    // Demo Account State (Loaded per logged-in user)
    var demoCash by remember { mutableDoubleStateOf(10_000_000.0) }
    val holdings = remember { mutableStateMapOf<String, Pair<Int, Double>>() }
    val lastPrices = remember { mutableStateMapOf<String, Double>() }
    val pendingOrders = remember { mutableStateListOf<PendingOrder>() }
    val historyList = remember { mutableStateListOf<DemoTradeHistory>() }

    fun saveDemoState() {
        val hJson = JSONObject()
        holdings.forEach { (k, v) ->
            hJson.put(k, JSONObject().put("lots", v.first).put("avg", v.second))
        }
        val pendArr = JSONArray()
        pendingOrders.forEach { o ->
            pendArr.put(
                JSONObject()
                    .put("id", o.id)
                    .put("ticker", o.ticker)
                    .put("side", o.side)
                    .put("lots", o.lots)
                    .put("price", o.price)
                    .put("reservedCash", o.reservedCash)
                    .put("avgBuyPrice", o.avgBuyPrice)
                    .put("timestamp", o.timestamp)
            )
        }
        val histArr = JSONArray()
        historyList.take(50).forEach { tx ->
            histArr.put(
                JSONObject()
                    .put("id", tx.id)
                    .put("ticker", tx.ticker)
                    .put("side", tx.side)
                    .put("lots", tx.lots)
                    .put("price", tx.price)
                    .put("total", tx.total)
                    .put("pl", tx.realizedPL)
                    .put("timestamp", tx.timestamp)
                    .put("remLots", tx.remainingLots)
            )
        }
        prefs.edit()
            .putFloat("cash", demoCash.toFloat())
            .putString("holdings", hJson.toString())
            .putString("pending", pendArr.toString())
            .putString("history", histArr.toString())
            .apply()
    }

    // Reload user data whenever userKey (Google account) changes
    LaunchedEffect(userKey) {
        demoCash = prefs.getFloat("cash", 10_000_000f).toDouble()
        holdings.clear()
        pendingOrders.clear()
        historyList.clear()
        try {
            val hStr = prefs.getString("holdings", null)
            if (hStr != null) {
                val obj = JSONObject(hStr)
                obj.keys().forEach { k ->
                    val item = obj.getJSONObject(k)
                    holdings[k] = item.getInt("lots") to item.getDouble("avg")
                }
            }
            val pendStr = prefs.getString("pending", null)
            if (pendStr != null) {
                val arr = JSONArray(pendStr)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    pendingOrders.add(
                        PendingOrder(
                            id = o.getLong("id"),
                            ticker = o.getString("ticker"),
                            side = o.getString("side"),
                            lots = o.getInt("lots"),
                            price = o.getDouble("price"),
                            reservedCash = o.optDouble("reservedCash", 0.0),
                            avgBuyPrice = o.optDouble("avgBuyPrice", 0.0),
                            timestamp = o.optString("timestamp", nowTimestamp())
                        )
                    )
                }
            }
            val histStr = prefs.getString("history", null)
            if (histStr != null) {
                val arr = JSONArray(histStr)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    historyList.add(
                        DemoTradeHistory(
                            id = o.optLong("id", System.currentTimeMillis() + i),
                            ticker = o.getString("ticker"),
                            side = o.getString("side"),
                            lots = o.getInt("lots"),
                            price = o.getDouble("price"),
                            total = o.getDouble("total"),
                            realizedPL = o.getDouble("pl"),
                            timestamp = o.optString("timestamp", nowTimestamp()),
                            remainingLots = o.optInt("remLots", if (o.getString("side") == "BELI") o.getInt("lots") else 0)
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
    }

    // Google Account Picker Launcher
    val googleAccountLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val accountName = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            if (!accountName.isNullOrBlank()) {
                loggedInEmail = accountName
                authPrefs.edit().putString("user_email", accountName).apply()
                showLoginDialog = false
            }
        }
    }

    fun closeFifoBuyLots(sym: String, soldLots: Int) {
        var toDeduct = soldLots
        for (idx in historyList.indices.reversed()) {
            if (toDeduct <= 0) break
            val tx = historyList[idx]
            if (tx.ticker == sym && tx.side == "BELI" && tx.remainingLots > 0) {
                val take = min(tx.remainingLots, toDeduct)
                historyList[idx] = tx.copy(remainingLots = tx.remainingLots - take)
                toDeduct -= take
            }
        }
    }

    fun processPending(sym: String, curPrice: Double, candleHigh: Double = curPrice, candleLow: Double = curPrice) {
        val toRemove = mutableListOf<PendingOrder>()
        var changed = false
        pendingOrders.filter { it.ticker == sym }.forEach { o ->
            if (o.side == "BELI" && (curPrice <= o.price || candleLow <= o.price)) {
                val ex = holdings[sym]
                if (ex != null) {
                    val nl = ex.first + o.lots
                    holdings[sym] = nl to ((ex.first * ex.second + o.lots * o.price) / nl)
                } else {
                    holdings[sym] = o.lots to o.price
                }
                historyList.add(0, DemoTradeHistory(ticker = sym, side = "BELI", lots = o.lots, price = o.price, total = o.reservedCash, remainingLots = o.lots))
                toRemove.add(o)
                changed = true
            } else if (o.side == "JUAL" && (curPrice >= o.price || candleHigh >= o.price)) {
                val ex = holdings[sym]
                if (ex != null && ex.first >= o.lots) {
                    val rem = ex.first - o.lots
                    if (rem <= 0) holdings.remove(sym) else holdings[sym] = rem to ex.second
                    closeFifoBuyLots(sym, o.lots)
                    val net = o.price * o.lots * 100 * (1 - 0.0025)
                    val cost = ex.second * o.lots * 100 * 1.0015
                    demoCash += net
                    historyList.add(0, DemoTradeHistory(ticker = sym, side = "JUAL", lots = o.lots, price = o.price, total = net, realizedPL = net - cost, remainingLots = 0))
                    changed = true
                }
                toRemove.add(o)
            }
        }
        pendingOrders.removeAll(toRemove)
        if (changed) saveDemoState()
    }

    fun loadStock(sym: String, tf: Timeframe) {
        val clean = sym.trim().uppercase().removeSuffix(".JK").ifEmpty { "BBCA" }
        activeTicker = clean
        tickerInput = clean
        timeframe = tf
        panOffset = 0
        scope.launch {
            val (data, live) = YahooFinanceService.fetchCandles(clean, tf)
            candles = data
            isLiveSource = live
            val res = StockAnalyzer.analyze(data, tf.isIntraday)
            analysis = res
            lastPrices[clean] = res.currentPrice
            val lastBar = data.lastOrNull()
            processPending(clean, res.currentPrice, lastBar?.high ?: res.currentPrice, lastBar?.low ?: res.currentPrice)
            newsList = NewsService.fetchIdxNews("saham $clean BEI")
        }
    }

    LaunchedEffect(Unit) {
        loadStock("BBCA", Timeframe.D1)
        try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val currentCode = if (Build.VERSION.SDK_INT >= 28) {
                pInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pInfo.versionCode.toLong()
            }
            availableUpdate = UpdateChecker.checkForUpdate(currentCode)
        } catch (_: Exception) {
        }
        val alerts = NewsService.scanHotStocks(listOf("BBCA", "BBRI", "BMRI", "TLKM", "ASII", "AMMN"))
        hotAlerts = alerts
        if (alerts.isNotEmpty()) {
            showHotPopup = alerts.first()
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(120_000L)
            val alerts = NewsService.scanHotStocks(listOf("BBCA", "BBRI", "BMRI", "TLKM", "ASII"))
            if (alerts.isNotEmpty()) hotAlerts = alerts
            newsList = NewsService.fetchIdxNews("saham $activeTicker IHSG")
            try {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                val currentCode = if (Build.VERSION.SDK_INT >= 28) {
                    pInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    pInfo.versionCode.toLong()
                }
                val found = UpdateChecker.checkForUpdate(currentCode)
                if (found != null) availableUpdate = found
            } catch (_: Exception) {
            }
        }
    }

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

    // Confirmation AlertDialog (Reset, Batal, Hapus)
    val cDlg = confirmDialog
    if (cDlg != null) {
        AlertDialog(
            onDismissRequest = { confirmDialog = null },
            containerColor = SurfaceDark,
            title = { Text(cDlg.title, color = GoldWarn, fontWeight = FontWeight.Bold) },
            text = { Text(cDlg.message, color = TextPrimary, fontSize = 14.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        cDlg.onConfirm()
                        confirmDialog = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RedDanger, contentColor = Color.White)
                ) { Text("Ya, Lanjutkan", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDialog = null }) { Text("Batal", color = TextMuted) }
            }
        )
    }

    // Login / Google Account & Logout Dialog
    if (showLoginDialog) {
        var emailInput by remember { mutableStateOf(if (loggedInEmail == "Tamu (Lokal)") "" else loggedInEmail) }
        var loginError by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showLoginDialog = false },
            containerColor = SurfaceDark,
            title = { Text("Akun & Sinkronisasi Riwayat", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Akun aktif: $loggedInEmail", color = GreenPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("Masuk dengan akun Google atau email agar saldo & riwayat transaksi Demo tersimpan khusus untuk akun Anda.", color = TextMuted, fontSize = 12.sp)
                    Button(
                        onClick = {
                            try {
                                val intent = AccountManager.newChooseAccountIntent(
                                    null, null, arrayOf("com.google"), null, null, null, null
                                )
                                googleAccountLauncher.launch(intent)
                            } catch (_: Exception) {
                                loginError = "Pemilih akun Google tidak tersedia di perangkat ini, silakan ketik email Anda di bawah."
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BlueInfo, contentColor = Color.Black),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Pilih Akun Google dari HP", fontWeight = FontWeight.Bold) }

                    OutlinedTextField(
                        value = emailInput,
                        onValueChange = {
                            emailInput = it
                            loginError = ""
                        },
                        label = { Text("Email Google / Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (loginError.isNotBlank()) {
                        Text(loginError, color = RedDanger, fontSize = 11.sp)
                    }

                    if (loggedInEmail != "Tamu (Lokal)") {
                        OutlinedButton(
                            onClick = {
                                showLoginDialog = false
                                confirmDialog = ConfirmDialogState(
                                    title = "Konfirmasi Log Out",
                                    message = "Yakin ingin keluar dari akun $loggedInEmail dan kembali ke mode Tamu?"
                                ) {
                                    loggedInEmail = "Tamu (Lokal)"
                                    authPrefs.edit().putString("user_email", "Tamu (Lokal)").apply()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Log Out dari Akun", color = RedDanger, fontWeight = FontWeight.Bold) }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanEmail = emailInput.trim()
                        if (cleanEmail.length < 3) {
                            loginError = "Masukkan minimal 3 karakter email/username."
                        } else {
                            loggedInEmail = cleanEmail
                            authPrefs.edit().putString("user_email", cleanEmail).apply()
                            showLoginDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GreenPrimary, contentColor = Color.Black)
                ) { Text("Masuk / Simpan", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showLoginDialog = false }) { Text("Tutup", color = TextMuted) }
            }
        )
    }

    // Pop-up Update Aplikasi
    val updateInfo = availableUpdate
    if (updateInfo != null) {
        AlertDialog(
            onDismissRequest = { availableUpdate = null },
            containerColor = SurfaceDark,
            title = {
                Text("Update Artha Tersedia (v${updateInfo.versionName})", color = GreenPrimary, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Pembaruan terbaru:", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    updateInfo.changelog.forEach { item ->
                        Text("• $item", color = TextMuted, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(updateInfo.downloadUrl)))
                        availableUpdate = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GreenPrimary, contentColor = Color.Black)
                ) { Text("Download & Update", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { availableUpdate = null }) { Text("Nanti", color = TextMuted) }
            }
        )
    }

    // Pop-up Notifikasi Saham Berpotensi Naik
    val hotItem = showHotPopup
    if (hotItem != null && updateInfo == null && !showLoginDialog) {
        AlertDialog(
            onDismissRequest = { showHotPopup = null },
            containerColor = SurfaceDark,
            title = { Text("Info Saham Potensial Naik!", color = GoldWarn, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${hotItem.ticker}.JK (${StockAnalyzer.formatRp(hotItem.price)})", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Sinyal: ${hotItem.verdict} (Skor ${hotItem.score}/100)", color = GreenPrimary)
                    Text(hotItem.reason, color = TextMuted, fontSize = 13.sp)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        loadStock(hotItem.ticker, timeframe)
                        selectedTab = 0
                        showHotPopup = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GreenPrimary, contentColor = Color.Black)
                ) { Text("Lihat Analisa", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showHotPopup = null }) { Text("Tutup", color = TextMuted) }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(14.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header with Account Button + Live Tick
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Artha • Saham Analisa", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Akun: $loggedInEmail",
                    color = BlueInfo,
                    fontSize = 11.sp,
                    modifier = Modifier.clickable { showLoginDialog = true }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip(
                    onClick = { showLoginDialog = true },
                    label = { Text("Akun", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = liveTickOn,
                    onClick = { liveTickOn = !liveTickOn },
                    label = { Text(if (liveTickOn) "● Live" else "Off", fontSize = 11.sp) }
                )
            }
        }

        // 4 Main Navigation Tabs
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("Analisa", "Demo", "Berita", "Belajar").forEachIndexed { idx, label ->
                FilterChip(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    label = { Text(label, fontWeight = FontWeight.SemiBold) }
                )
            }
        }

        if (selectedTab == 0 || selectedTab == 1) {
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
                ) { Text("Cari", fontWeight = FontWeight.Bold) }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("BBCA", "BBRI", "BMRI", "TLKM", "ASII", "GOTO", "AMMN").forEach { code ->
                    AssistChip(
                        onClick = { loadStock(code, timeframe) },
                        label = { Text(code, color = if (code == activeTicker) GreenPrimary else TextMuted) }
                    )
                }
            }
        }

        val res = analysis
        when (selectedTab) {
            0 -> if (res != null) {
                Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("$activeTicker.JK • ${if (isLiveSource) "Live Data" else "Simulasi"}", color = TextMuted, fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(StockAnalyzer.formatRp(res.currentPrice), color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                            val chgSign = if (res.change >= 0) "+" else ""
                            Text(
                                "$chgSign${"%.2f".format(res.changePct)}%",
                                color = if (res.change >= 0) GreenPrimary else RedDanger,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            "${res.verdict} (Skor ${res.score}/100)",
                            color = if (res.verdictBullish) GreenPrimary else RedDanger,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                ActionBox("1. AREA BELI (ENTRY)", "${StockAnalyzer.formatRp(res.plan.entryLow)} – ${StockAnalyzer.formatRp(res.plan.entryHigh)}", BlueInfo)
                ActionBox("2. TARGET JUAL (TP 1 / TP 2)", "${StockAnalyzer.formatRp(res.plan.tp1)} (+${"%.1f".format(res.plan.tp1Pct)}%) | ${StockAnalyzer.formatRp(res.plan.tp2)}", GreenPrimary)
                ActionBox("3. BATAS RUGI (STOP LOSS)", "${StockAnalyzer.formatRp(res.plan.sl)} (${"%.1f".format(res.plan.slPct)}%)", RedDanger)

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
                    AssistChip(onClick = { zoomCount = max(12, zoomCount - 8) }, label = { Text("+") })
                    AssistChip(onClick = { zoomCount = min(65, zoomCount + 10) }, label = { Text("-") })
                }

                CandlestickChart(
                    candles = candles,
                    sma20 = res.sma20,
                    zoomCount = zoomCount,
                    panOffset = panOffset,
                    plan = res.plan,
                    currentPrice = res.currentPrice,
                    onZoomChange = { delta -> zoomCount = (zoomCount + delta).coerceIn(12, max(15, candles.size)) },
                    onPanChange = { delta -> panOffset = (panOffset + delta).coerceIn(0, max(0, candles.size - zoomCount)) }
                )

                ChartExplanationCard(res)
            }

            1 -> if (res != null) {
                var orderFeedback by remember { mutableStateOf("") }
                DemoTradingScreen(
                    activeTicker = activeTicker,
                    currentPrice = res.currentPrice,
                    candles = candles,
                    isIntraday = timeframe.isIntraday,
                    demoCash = demoCash,
                    holdings = holdings,
                    lastPrices = lastPrices,
                    pendingOrders = pendingOrders,
                    historyList = historyList,
                    orderFeedback = orderFeedback,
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
                                historyList.add(0, DemoTradeHistory(ticker = activeTicker, side = "BELI", lots = lots, price = price, total = cost))
                                orderFeedback = "Berhasil BELI $lots Lot $activeTicker di ${StockAnalyzer.formatRp(price)} (SEDANG BERJALAN)."
                            } else {
                                pendingOrders.add(PendingOrder(System.currentTimeMillis(), activeTicker, "BELI", lots, price, reservedCash = cost))
                                orderFeedback = "Antri BELI $lots Lot $activeTicker di ${StockAnalyzer.formatRp(price)} (MENUNGGU)."
                            }
                            saveDemoState()
                        } else {
                            orderFeedback = "Saldo kas tidak cukup (butuh ${StockAnalyzer.formatRp(cost)})."
                        }
                    },
                    onSell = { lots, price ->
                        val ex = holdings[activeTicker]
                        val reservedSellLots = pendingOrders.filter { it.ticker == activeTicker && it.side == "JUAL" }.sumOf { it.lots }
                        val availableLots = (ex?.first ?: 0) - reservedSellLots
                        if (ex != null && lots <= availableLots) {
                            if (price <= res.currentPrice) {
                                val rem = ex.first - lots
                                if (rem <= 0) holdings.remove(activeTicker) else holdings[activeTicker] = rem to ex.second
                                closeFifoBuyLots(activeTicker, lots)
                                val net = price * lots * 100 * (1 - 0.0025)
                                val cost = ex.second * lots * 100 * 1.0015
                                demoCash += net
                                historyList.add(0, DemoTradeHistory(ticker = activeTicker, side = "JUAL", lots = lots, price = price, total = net, realizedPL = net - cost, remainingLots = 0))
                                orderFeedback = "SELESAI! Terjual $lots Lot $activeTicker di ${StockAnalyzer.formatRp(price)}."
                            } else {
                                pendingOrders.add(PendingOrder(System.currentTimeMillis(), activeTicker, "JUAL", lots, price, avgBuyPrice = ex.second))
                                orderFeedback = "Antri JUAL $lots Lot $activeTicker di ${StockAnalyzer.formatRp(price)} (MENUNGGU)."
                            }
                            saveDemoState()
                        } else {
                            orderFeedback = "Lot tidak mencukupi (tersedia $availableLots Lot)."
                        }
                    },
                    onCancelPending = { order ->
                        confirmDialog = ConfirmDialogState(
                            title = "Konfirmasi Batal Order",
                            message = "Yakin ingin membatalkan order ${order.side} ${order.lots} Lot ${order.ticker} di ${StockAnalyzer.formatRp(order.price)}?"
                        ) {
                            if (pendingOrders.remove(order)) {
                                if (order.side == "BELI") demoCash += order.reservedCash
                                orderFeedback = "Order ${order.side} ${order.ticker} dibatalkan."
                                saveDemoState()
                            }
                        }
                    },
                    onDeleteHistory = { tx ->
                        confirmDialog = ConfirmDialogState(
                            title = "Konfirmasi Hapus Riwayat",
                            message = "Yakin ingin menghapus riwayat ${tx.ticker} ${tx.side} (${tx.timestamp})?"
                        ) {
                            historyList.remove(tx)
                            saveDemoState()
                        }
                    },
                    onClearAllHistory = {
                        confirmDialog = ConfirmDialogState(
                            title = "Hapus Semua Riwayat",
                            message = "Yakin ingin menghapus seluruh riwayat transaksi Anda? Saldo dan saham yang sedang dipegang tetap aman."
                        ) {
                            historyList.clear()
                            orderFeedback = "Semua riwayat transaksi berhasil dihapus."
                            saveDemoState()
                        }
                    },
                    onReset = {
                        confirmDialog = ConfirmDialogState(
                            title = "Reset Saldo & Semua Transaksi",
                            message = "Saldo akan dikembalikan ke Rp 10.000.000, dan seluruh portofolio, order antri, serta riwayat akan dihapus. Lanjutkan?"
                        ) {
                            demoCash = 10_000_000.0
                            holdings.clear()
                            pendingOrders.clear()
                            historyList.clear()
                            orderFeedback = "Saldo di-reset ke Rp 10.000.000 & semua transaksi dihapus."
                            saveDemoState()
                        }
                    }
                )
            }

            2 -> NewsScreen(
                activeTicker = activeTicker,
                hotAlerts = hotAlerts,
                newsList = newsList,
                onSelectTicker = { t ->
                    loadStock(t, timeframe)
                    selectedTab = 0
                },
                onOpenLink = { url ->
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            )

            3 -> BeginnerGuideScreen()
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
fun CandlestickChart(
    candles: List<Candle>,
    sma20: List<Double?>,
    zoomCount: Int,
    panOffset: Int,
    plan: TradePlan,
    currentPrice: Double,
    onZoomChange: (Int) -> Unit,
    onPanChange: (Int) -> Unit
) {
    if (candles.isEmpty()) return
    val context = LocalContext.current
    val activity = context as? Activity
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val total = candles.size
    val count = zoomCount.coerceIn(12, total)
    val endIdx = (total - panOffset).coerceIn(count, total)
    val startIdx = max(0, endIdx - count)
    val visible = candles.subList(startIdx, endIdx)
    val visibleSma = if (sma20.size == total) sma20.subList(startIdx, endIdx) else emptyList()

    var cursorMode by remember { mutableStateOf(false) }
    var selectedIdx by remember(startIdx, endIdx) { mutableIntStateOf(visible.lastIndex) }
    val inspected = visible.getOrElse(selectedIdx) { visible.last() }

    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = cursorMode,
                    onClick = { cursorMode = !cursorMode },
                    label = { Text(if (cursorMode) "Kursor: AKTIF (Geser)" else "Kursor Garis", fontSize = 11.sp) }
                )
                AssistChip(
                    onClick = {
                        activity?.requestedOrientation = if (isLandscape) {
                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        }
                    },
                    label = { Text(if (isLandscape) "Mode Portrait" else "Mode Landscape", fontSize = 11.sp) }
                )
            }

            // Detailed OHLCV + Date Banner
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Surface2Dark, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(inspected.date, color = BlueInfo, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    "O:${inspected.open.roundToInt()} H:${inspected.high.roundToInt()} L:${inspected.low.roundToInt()} C:${inspected.close.roundToInt()}",
                    color = if (inspected.close >= inspected.open) GreenPrimary else RedDanger,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isLandscape) 310.dp else 270.dp)
                    .pointerInput(total, visible.size) {
                        detectTapGestures { offset ->
                            val chartW = max(100f, size.width - 140f)
                            val idx = ((offset.x / chartW) * visible.size).toInt().coerceIn(0, visible.lastIndex)
                            selectedIdx = idx
                        }
                    }
                    .pointerInput(total, cursorMode, visible.size) {
                        if (cursorMode) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                val chartW = max(100f, size.width - 140f)
                                val idx = ((change.position.x / chartW) * visible.size).toInt().coerceIn(0, visible.lastIndex)
                                selectedIdx = idx
                            }
                        } else {
                            detectTransformGestures { _, pan, zoom, _ ->
                                if (zoom > 1.03f) onZoomChange(-2)
                                else if (zoom < 0.97f) onZoomChange(2)
                                if (pan.x > 18f) onPanChange(1)
                                else if (pan.x < -18f) onPanChange(-1)
                            }
                        }
                    }
            ) {
                val rightPad = 140f
                val bottomPad = 40f
                val chartW = max(100f, size.width - rightPad)
                val priceH = max(100f, (size.height - bottomPad) * 0.82f)
                val volTop = priceH + 8f
                val volH = max(20f, (size.height - bottomPad) - volTop)

                val minP = min(visible.minOf { it.low }, plan.sl) * 0.994
                val maxP = max(visible.maxOf { it.high }, plan.tp2) * 1.006
                val range = max(1.0, maxP - minP)
                val yOf = { p: Double -> ((maxP - p) / range * priceH).toFloat() }

                val gridColor = Color(0xFF1F2B38)
                for (g in 0..4) {
                    val gy = (priceH / 4f) * g
                    drawLine(gridColor, Offset(0f, gy), Offset(chartW, gy), strokeWidth = 1f)
                }

                val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                drawLine(GreenPrimary, Offset(0f, yOf(plan.tp1)), Offset(chartW, yOf(plan.tp1)), strokeWidth = 2.5f, pathEffect = dash)
                drawLine(BlueInfo, Offset(0f, yOf(plan.entryMid)), Offset(chartW, yOf(plan.entryMid)), strokeWidth = 2.5f, pathEffect = dash)
                drawLine(RedDanger, Offset(0f, yOf(plan.sl)), Offset(chartW, yOf(plan.sl)), strokeWidth = 2.5f, pathEffect = dash)

                val curY = yOf(currentPrice)
                drawLine(GoldWarn, Offset(0f, curY), Offset(chartW, curY), strokeWidth = 2f, pathEffect = dash)

                val stepX = chartW / visible.size
                val cw = max(5f, stepX * 0.62f)
                val maxVol = max(1L, visible.maxOf { it.volume }).toFloat()

                visible.forEachIndexed { i, c ->
                    val cx = i * stepX + stepX / 2f
                    val col = if (c.close >= c.open) GreenPrimary else RedDanger
                    drawLine(col, Offset(cx, yOf(c.high)), Offset(cx, yOf(c.low)), strokeWidth = 2.5f)
                    val top = yOf(max(c.open, c.close))
                    val bot = yOf(min(c.open, c.close))
                    drawRect(col, topLeft = Offset(cx - cw / 2f, top), size = Size(cw, max(3f, bot - top)))

                    val barH = (c.volume / maxVol) * volH
                    drawRect(
                        col.copy(alpha = 0.38f),
                        topLeft = Offset(cx - cw / 2f, volTop + volH - barH),
                        size = Size(cw, max(2f, barH))
                    )
                }

                if (visibleSma.size == visible.size) {
                    val maPath = Path()
                    var started = false
                    visibleSma.forEachIndexed { i, maVal ->
                        if (maVal != null) {
                            val mx = i * stepX + stepX / 2f
                            val my = yOf(maVal)
                            if (!started) {
                                maPath.moveTo(mx, my)
                                started = true
                            } else {
                                maPath.lineTo(mx, my)
                            }
                        }
                    }
                    if (started) {
                        drawPath(maPath, color = BlueInfo, style = Stroke(width = 2.5f))
                    }
                }

                // Crosshair Vertical + Horizontal Tracking Line on selected candle
                val selX = selectedIdx * stepX + stepX / 2f
                val selY = yOf(inspected.close)
                drawLine(Color(0xAAFFFFFF), Offset(selX, 0f), Offset(selX, priceH + volH), strokeWidth = 2f)
                drawLine(Color(0x77FFFFFF), Offset(0f, selY), Offset(chartW, selY), strokeWidth = 1.5f, pathEffect = dash)
                drawCircle(Color.White, radius = 6f, center = Offset(selX, selY))

                val datePaint = Paint().apply {
                    isAntiAlias = true
                    textSize = 23f
                    color = android.graphics.Color.parseColor("#8FA1B3")
                    textAlign = Paint.Align.CENTER
                }
                val labelCount = if (isLandscape) 5 else 3
                for (k in 0..labelCount) {
                    val idx = min(visible.lastIndex, (k.toFloat() / labelCount * visible.lastIndex).roundToInt())
                    val lx = (idx * stepX + stepX / 2f).coerceIn(45f, chartW - 45f)
                    drawContext.canvas.nativeCanvas.drawText(visible[idx].date.take(10), lx, size.height - 8f, datePaint)
                }

                val paint = Paint().apply {
                    isAntiAlias = true
                    textSize = 25f
                }
                fun drawTag(y: Float, text: String, bgColor: Int, textColor: Int) {
                    val clampedY = y.coerceIn(24f, priceH - 12f)
                    drawRect(Color(bgColor), topLeft = Offset(chartW + 6f, clampedY - 22f), size = Size(rightPad - 8f, 32f))
                    paint.color = textColor
                    drawContext.canvas.nativeCanvas.drawText(text, chartW + 12f, clampedY + 3f, paint)
                }

                drawTag(yOf(plan.tp1), "TP ${plan.tp1.roundToInt()}", android.graphics.Color.parseColor("#00B87C"), android.graphics.Color.BLACK)
                drawTag(yOf(plan.entryMid), "BELI ${plan.entryMid.roundToInt()}", android.graphics.Color.parseColor("#38BDF8"), android.graphics.Color.BLACK)
                drawTag(yOf(plan.sl), "SL ${plan.sl.roundToInt()}", android.graphics.Color.parseColor("#F05252"), android.graphics.Color.WHITE)
                drawTag(curY, "NOW ${currentPrice.roundToInt()}", android.graphics.Color.parseColor("#F59E0B"), android.graphics.Color.BLACK)
            }

            // Smooth Scrubber Slider to track previous candles easily
            if (visible.size > 1) {
                Slider(
                    value = selectedIdx.toFloat(),
                    onValueChange = { selectedIdx = it.roundToInt().coerceIn(0, visible.lastIndex) },
                    valueRange = 0f..visible.lastIndex.toFloat(),
                    colors = SliderDefaults.colors(thumbColor = BlueInfo, activeTrackColor = BlueInfo)
                )
            }
        }
    }
}

@Composable
fun ChartExplanationCard(res: AnalysisResult) {
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Penjelasan Warna Garis & Metode Analisa", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)

            Text("• Garis BIRU (BELI / Entry): Area beli aman di sekitar Support (${StockAnalyzer.formatRp(res.plan.entryMid)}).", color = BlueInfo, fontSize = 13.sp)
            Text("• Garis HIJAU (TP / Target Jual): Area ambil untung (${StockAnalyzer.formatRp(res.plan.tp1)}) di Resistance.", color = GreenPrimary, fontSize = 13.sp)
            Text("• Garis MERAH (SL / Stop Loss): Batas rugi maksimal (${StockAnalyzer.formatRp(res.plan.sl)}) di bawah Support + ATR.", color = RedDanger, fontSize = 13.sp)
            Text("• Garis KUNING (NOW / Realtime): Harga pasar saat ini yang bergerak langsung.", color = GoldWarn, fontSize = 13.sp)

            HorizontalDivider(color = Surface2Dark)
            Text("Indikator Keakuratan Multi-Faktor:", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(
                "1. Tren: SMA 20/50 & EMA 9/21\n" +
                    "2. Momentum MACD Histogram: ${if (res.macdHist >= 0) "+" else ""}${"%.2f".format(res.macdHist)}\n" +
                    "3. RSI (14): ${"%.1f".format(res.rsi)} • Konfirmasi Volume: ${"%.2f".format(res.volumeRatio)}x rata-rata\n" +
                    "4. Swing Support/Resistance + Classic Pivot + Fraksi BEI (Rp ${res.tickSize.toInt()})",
                color = TextMuted,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
fun DemoTradingScreen(
    activeTicker: String,
    currentPrice: Double,
    candles: List<Candle>,
    isIntraday: Boolean,
    demoCash: Double,
    holdings: Map<String, Pair<Int, Double>>,
    lastPrices: Map<String, Double>,
    pendingOrders: List<PendingOrder>,
    historyList: List<DemoTradeHistory>,
    orderFeedback: String,
    onBuy: (Int, Double) -> Unit,
    onSell: (Int, Double) -> Unit,
    onCancelPending: (PendingOrder) -> Unit,
    onDeleteHistory: (DemoTradeHistory) -> Unit,
    onClearAllHistory: () -> Unit,
    onReset: () -> Unit
) {
    var priceText by remember(activeTicker) { mutableStateOf(currentPrice.toInt().toString()) }
    var lotsText by remember { mutableStateOf("5") }
    val backtest = remember(candles, isIntraday) { StockAnalyzer.runBacktest(candles, isIntraday) }

    // Calculate Portfolio Summary
    var portfolioValue = 0.0
    var costBasis = 0.0
    holdings.forEach { (sym, pair) ->
        val mkt = lastPrices[sym] ?: pair.second
        portfolioValue += pair.first * 100 * mkt
        costBasis += pair.first * 100 * pair.second
    }
    val floatingPL = portfolioValue - costBasis
    val totalAssets = demoCash + portfolioValue

    // 1. Clean 2x2 Account Summary Grid
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        MetricBox("Kas Tersedia", StockAnalyzer.formatRp(demoCash), GreenPrimary, Modifier.weight(1f))
        MetricBox("Total Aset", StockAnalyzer.formatRp(totalAssets), TextPrimary, Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        MetricBox("Nilai Saham", StockAnalyzer.formatRp(portfolioValue), BlueInfo, Modifier.weight(1f))
        MetricBox(
            "Floating P/L",
            "${if (floatingPL >= 0) "+" else ""}${StockAnalyzer.formatRp(floatingPL)}",
            if (floatingPL >= 0) GreenPrimary else RedDanger,
            Modifier.weight(1f)
        )
    }

    // 2. Uji Akurasi Sinyal
    Card(colors = CardDefaults.cardColors(containerColor = Surface2Dark), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Akurasi Sinyal Artha ($activeTicker.JK)", color = GoldWarn, fontWeight = FontWeight.Bold)
            Text("Win Rate: ${"%.1f".format(backtest.winRate)}% (${backtest.wins} Menang • ${backtest.losses} Kalah)", color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Text("Hasil Uji Modal Rp 10 Juta: ${StockAnalyzer.formatRp(backtest.finalEquity)} (${if (backtest.totalReturnPct >= 0) "+" else ""}${"%.2f".format(backtest.totalReturnPct)}%)", color = if (backtest.totalReturnPct >= 0) GreenPrimary else RedDanger, fontSize = 12.sp)
        }
    }

    // 3. Clean Order Form
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Order $activeTicker.JK", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("Pasar: ${StockAnalyzer.formatRp(currentPrice)}", color = GoldWarn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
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
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(25, 50, 100).forEach { pct ->
                    AssistChip(
                        onClick = {
                            val p = priceText.toDoubleOrNull() ?: currentPrice
                            if (p > 0) {
                                val maxLots = ((demoCash * pct / 100.0) / (p * 100.0 * 1.0015)).toInt().coerceAtLeast(1)
                                lotsText = maxLots.toString()
                            }
                        },
                        label = { Text("$pct%", fontSize = 11.sp) }
                    )
                }
                AssistChip(
                    onClick = { priceText = currentPrice.toInt().toString() },
                    label = { Text("Harga Pasar", fontSize = 11.sp) }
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
            if (orderFeedback.isNotBlank()) {
                Text(orderFeedback, color = BlueInfo, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            TextButton(onClick = onReset) { Text("Reset Saldo & Semua Transaksi", color = RedDanger) }
        }
    }

    // 4. Portofolio Aktif
    if (holdings.isNotEmpty()) {
        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Portofolio Saham Anda", color = TextPrimary, fontWeight = FontWeight.Bold)
                holdings.forEach { (sym, pair) ->
                    val mkt = lastPrices[sym] ?: pair.second
                    val pl = pair.first * 100 * (mkt - pair.second)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Surface2Dark, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("$sym.JK • ${pair.first} Lot", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("Avg ${StockAnalyzer.formatRp(pair.second)} | Kini ${StockAnalyzer.formatRp(mkt)}", color = TextMuted, fontSize = 11.sp)
                        }
                        Text(
                            "${if (pl >= 0) "+" else ""}${StockAnalyzer.formatRp(pl)}",
                            color = if (pl >= 0) GreenPrimary else RedDanger,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }

    // 5. Riwayat & Antrean
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Riwayat Transaksi", color = TextPrimary, fontWeight = FontWeight.Bold)
                if (historyList.isNotEmpty()) {
                    TextButton(onClick = onClearAllHistory) { Text("Hapus Semua", color = RedDanger, fontSize = 12.sp) }
                }
            }

            pendingOrders.forEach { o ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Surface2Dark, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${o.ticker} ${o.side} ${o.lots} Lot @ ${StockAnalyzer.formatRp(o.price)}", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("${o.timestamp} • [MENUNGGU HARGA]", color = GoldWarn, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { onCancelPending(o) }) { Text("Batal", color = RedDanger, fontSize = 12.sp) }
                }
            }

            historyList.forEach { tx ->
                val isRunning = tx.side == "BELI" && tx.remainingLots > 0
                val statusText = if (isRunning) "SEDANG BERJALAN (${tx.remainingLots} Lot)" else "SELESAI"
                val statusColor = if (isRunning) BlueInfo else GreenPrimary
                val plInfo = if (tx.side == "JUAL") {
                    " • ${if (tx.realizedPL >= 0) "+" else ""}${StockAnalyzer.formatRp(tx.realizedPL)}"
                } else ""

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Surface2Dark, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${tx.ticker} ${tx.side} ${tx.lots} Lot @ ${StockAnalyzer.formatRp(tx.price)}$plInfo", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("${tx.timestamp} • [$statusText]", color = statusColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { onDeleteHistory(tx) }) { Text("Hapus", color = TextMuted, fontSize = 12.sp) }
                }
            }

            if (pendingOrders.isEmpty() && historyList.isEmpty()) {
                Text("Belum ada transaksi.", color = TextMuted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
fun MetricBox(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(10.dp), modifier = modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, color = TextMuted, fontSize = 11.sp)
            Spacer(Modifier.height(2.dp))
            Text(value, color = valueColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun NewsScreen(
    activeTicker: String,
    hotAlerts: List<HotStockAlert>,
    newsList: List<StockNewsItem>,
    onSelectTicker: (String) -> Unit,
    onOpenLink: (String) -> Unit
) {
    if (hotAlerts.isNotEmpty()) {
        Card(colors = CardDefaults.cardColors(containerColor = Surface2Dark), shape = RoundedCornerShape(12.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Rekomendasi Saham Berpotensi Naik", color = GoldWarn, fontWeight = FontWeight.Bold)
                hotAlerts.forEach { alert ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectTicker(alert.ticker) }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${alert.ticker}.JK (${StockAnalyzer.formatRp(alert.price)})", color = TextPrimary, fontWeight = FontWeight.Bold)
                            Text(alert.reason, color = TextMuted, fontSize = 12.sp)
                        }
                        Text("Skor ${alert.score}", color = GreenPrimary, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Berita Saham Terkini ($activeTicker & BEI)", color = TextPrimary, fontWeight = FontWeight.Bold)
            newsList.forEach { item ->
                val sentColor = when (item.sentiment) {
                    "POSITIF" -> GreenPrimary
                    "WASPADA" -> RedDanger
                    else -> BlueInfo
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenLink(item.link) }
                        .padding(vertical = 6.dp)
                ) {
                    Text("[${item.sentiment}] ${item.source} • ${item.pubDate}", color = sentColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(item.title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    HorizontalDivider(color = Surface2Dark, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

@Composable
fun BeginnerGuideScreen() {
    val lessons = listOf(
        "1. Apa itu Saham & 1 Lot?" to "Saham adalah bukti kepemilikan perusahaan. Di Bursa Efek Indonesia (BEI), minimal pembelian adalah 1 Lot = 100 lembar saham.",
        "2. Cara Membaca Candlestick" to "Candle HIJAU berarti harga ditutup naik. Candle MERAH berarti harga ditutup turun. Sumbu tipis di atas/bawah menunjukkan harga tertinggi dan terendah.",
        "3. Arti Support, Resistance, Entry, TP & SL" to "Support adalah batas bawah (cocok untuk Entry/Beli). Resistance adalah batas atas (cocok untuk Take Profit / TP). Stop Loss (SL) adalah batas jual rugi agar kerugian tidak membesar.",
        "4. Aturan Emas Pemula" to "Batasi risiko maksimal 1%–2% dari modal per transaksi, cicil di area Entry, dan jangan FOMO mengejar saham yang sudah naik terlalu tinggi."
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Panduan Belajar Saham untuk Pemula", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        lessons.forEach { (title, body) ->
            Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, color = GreenPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(body, color = TextMuted, fontSize = 13.sp, lineHeight = 19.sp)
                }
            }
        }
    }
}
