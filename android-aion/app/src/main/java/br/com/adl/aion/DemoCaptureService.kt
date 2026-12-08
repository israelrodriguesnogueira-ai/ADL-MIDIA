package br.com.adl.aion

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ExecutionException

internal class DemoCaptureService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val api = AionApi()
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var frames: ImageReader? = null
    private var running = false
    private val frameReady = Channel<Unit>(Channel.CONFLATED)

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        val consent = intent?.getParcelableExtra<Intent>("consent")
        val owner = intent?.getStringExtra("owner")
        val ticketId = intent?.getStringExtra("ticketId")
        val ticketToken = intent?.getStringExtra("ticketToken")
        val ticketExpires = intent?.getLongExtra("ticketExpires", 0L) ?: 0L
        val approved = if (ticketId != null && ticketToken != null && ticketExpires > System.currentTimeMillis()) {
            DemoTicket(ticketId, ticketToken, ticketExpires)
        } else null
        if (consent == null || (owner.isNullOrBlank() && approved == null) || intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val manager = getSystemService(NotificationManager::class.java)!!
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Monitor demo AION", NotificationManager.IMPORTANCE_LOW))
            startForeground(NOTIFICATION, notification("Preparando captura da Conta demo"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val capture = getSystemService(MediaProjectionManager::class.java)!!
                .getMediaProjection(Activity.RESULT_OK, consent) ?: error("Captura indisponível.")
            projection = capture
            capture.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))
            val width = intent.getIntExtra("width", 0)
            val height = intent.getIntExtra("height", 0)
            val density = intent.getIntExtra("density", 0)
            require(width > 0 && height > 0 && density > 0)
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            frames = reader
            reader.setOnImageAvailableListener({ frameReady.trySend(Unit) }, Handler(Looper.getMainLooper()))
            display = capture.createVirtualDisplay("AION demo", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null)
            running = true
            captureState.value = true
            scope.launch { monitor(owner, approved, reader, manager) }
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, "Não foi possível iniciar a captura do AION.", android.widget.Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun monitor(owner: String?, approved: DemoTicket?, reader: ImageReader, manager: NotificationManager) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val ticket = approved ?: api.startNativeDemo(requireNotNull(owner))
            for (sequence in 1..120) {
                delay(1_000)
                if (!scope.isActive || System.currentTimeMillis() >= ticket.expires) break
                val image = awaitFrame(reader)
                val reading = if (image == null) {
                    DemoReading("ERROR_SCREEN_TOOL")
                } else {
                    val bitmap = image.use {
                        val plane = it.planes[0]
                        val padded = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, it.height, Bitmap.Config.ARGB_8888)
                        try {
                            padded.copyPixelsFromBuffer(plane.buffer)
                            Bitmap.createBitmap(padded, 0, 0, it.width, it.height)
                        } finally {
                            if (plane.rowStride / plane.pixelStride != it.width) padded.recycle()
                        }
                    }
                    try {
                        val text = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)))
                        demoReading(text, bitmap.width, bitmap.height)
                    } catch (error: ExecutionException) {
                        Log.w("AionDemoCapture", "OCR failed for the captured frame", error.cause ?: error)
                        DemoReading("ERROR_OCR_UNCERTAIN")
                    } finally {
                        bitmap.recycle()
                    }
                }
                try {
                    val response = api.syncNativeDemo(ticket, reading.payload(sequence))
                    if (response.optString("action") == "STOP") break
                    updateNotification(manager, reading.status)
                } catch (_: IOException) {
                    updateNotification(manager, "Aguardando reconexão com o AION")
                    delay(2_000)
                }
            }
            try { api.syncNativeDemo(ticket, DemoReading("STOPPED").payload(121)) } catch (_: IOException) { }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Handler(Looper.getMainLooper()).post {
                android.widget.Toast.makeText(this, "A sessão demo do AION foi interrompida.", android.widget.Toast.LENGTH_LONG).show()
            }
        } finally {
            recognizer.close()
            stopSelf()
        }
    }

    private suspend fun awaitFrame(reader: ImageReader): Image? {
        reader.acquireLatestImage()?.let { return it }
        frameReady.tryReceive()
        reader.acquireLatestImage()?.let { return it }
        withTimeoutOrNull(1_500) { frameReady.receive() } ?: return null
        return reader.acquireLatestImage()
    }

    private fun updateNotification(manager: NotificationManager, text: String) {
        if (Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            manager.notify(NOTIFICATION, notification(text))
        }
    }

    private fun notification(text: String): Notification {
        val stop = PendingIntent.getService(this, 1, Intent(this, DemoCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("AION · Monitor demo")
            .setContentText(text)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Parar captura", stop).build())
            .build()
    }

    override fun onDestroy() {
        captureState.value = false
        scope.cancel()
        display?.release()
        frames?.setOnImageAvailableListener(null, null)
        frames?.close()
        projection?.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private val captureState = MutableStateFlow(false)
        val isCapturing = captureState.asStateFlow()

        private const val CHANNEL = "aion_demo"
        private const val NOTIFICATION = 320
        private const val ACTION_STOP = "br.com.adl.aion.STOP_DEMO_CAPTURE"
    }
}

private data class DemoReading(val state: String, val asset: String? = null, val timer: Int? = null, val price: String? = null, val confidence: Float? = null) {
    val status get() = if (asset != null) asset + if (price != null) " · " + price else " · lendo cotação" else when (state) {
        "ERROR_NOT_DEMO", "ERROR_OCR_MODE" -> "Conta demo ainda não identificada"
        "ERROR_CHROME_BACKGROUND" -> "Página da IQ Option ainda não identificada"
        "ERROR_SCREEN_RATIO" -> "Use o Galaxy na vertical"
        "ERROR_SCREEN_TOOL" -> "Aguardando imagem da captura do Android"
        else -> "Aguardando uma leitura reconhecível do gráfico"
    }

    fun payload(seq: Int) = JSONObject().put("state", state).put("seq", seq).apply {
        if (asset != null && timer != null && price != null && confidence != null) put("market", JSONObject().put("asset", asset)
            .put("account_mode", "DEMO").put("timer_sec", timer).put("confidence", confidence.toDouble())
            .put("price", price))
    }
}

private fun demoReading(text: Text, width: Int, height: Int): DemoReading {
    if (width.toDouble() / height !in 0.42..0.48) return DemoReading("ERROR_SCREEN_RATIO")
    val lines = text.textBlocks.flatMap { it.lines }
    val host = Regex("""^(?:https?://)?(?:www\.)?iqoption\.com(?:/[^\s]*)?""", RegexOption.IGNORE_CASE)
    val correctPage = lines.any { line ->
        val box = line.boundingBox ?: return@any false
        val address = line.text.trim().replace(Regex("""\s*([./])\s*"""), "$1")
        val matched = host.find(address) ?: return@any false
        val remainder = address.drop(matched.value.length)
        box.centerY() < height * 0.17 && line.confidence >= 0.85f &&
            (remainder.isBlank() || remainder.first().isWhitespace())
    }
    if (!correctPage) return DemoReading("ERROR_CHROME_BACKGROUND")
    val demoNames = setOf("conta demo", "conta de prática", "demo account")
    val realNames = setOf("conta real", "conta ao vivo", "real account", "live account")
    val accountLabels = lines.mapNotNull { line ->
        val box = line.boundingBox ?: return@mapNotNull null
        if (box.centerY().toDouble() !in (height * 0.16)..(height * 0.43)) return@mapNotNull null
        if (box.centerX().toDouble() !in (width * 0.24)..(width * 0.76)) return@mapNotNull null
        val name = line.text.trim().lowercase().replace(Regex("""\s+"""), " ").trimEnd(' ', '⌄', '▼', '˅', '∨')
        if (name in realNames || (name in demoNames && line.confidence >= 0.85f)) name to box else null
    }
    if (accountLabels.any { it.first in realNames }) return DemoReading("ERROR_NOT_DEMO")
    val demo = accountLabels.singleOrNull() ?: return DemoReading("ERROR_OCR_MODE")
    val assetPattern = Regex("""^[\p{L}\p{M}\p{N} .+&'()/_-]{2,64}$""")
    val assetTop = demo.second.bottom
    val assetBottom = assetTop + height * 0.065
    val asset = lines.mapNotNull { line ->
        val box = line.boundingBox ?: return@mapNotNull null
        val label = line.text.trim()
        val type = label.lowercase()
        label.takeIf {
            line.confidence >= 0.85f && box.centerY() > assetTop && box.centerY() <= assetBottom &&
                box.centerX().toDouble() in (width * 0.12)..(width * 0.86) &&
                assetPattern.matches(it) && it.any(Char::isLetter) &&
                "..." !in it && !type.startsWith("cfd") &&
                type !in setOf("blitz", "digital", "forex", "otc", "opções")
        }?.let { Triple(it, line.confidence, box.centerY()) }
    }.groupBy { it.first }.values.map { group -> group.maxBy { it.second } }
        .sortedBy { it.third }.let { candidates ->
            val first = candidates.firstOrNull()
            if (first != null && candidates.drop(1).none { it.third - first.third < height * 0.012 }) first else null
        } ?: return DemoReading("ERROR_OCR_ASSET")
    val timerFormat = Regex("""^[0-9]{2}:[0-5][0-9]$""")
    val counter = lines.filter { line ->
        val box = line.boundingBox ?: return@filter false
        line.confidence >= 0.85f && box.centerX().toDouble() in (width * 0.60)..(width * 0.78) &&
            box.centerY() > asset.third && box.centerY() < height * 0.72 && timerFormat.matches(line.text.trim())
    }.singleOrNull() ?: return DemoReading("ERROR_OCR_TIMER")
    val timer = counter.text.trim().split(":").let { it[0].toInt() * 60 + it[1].toInt() }
    if (timer > 999) return DemoReading("ERROR_OCR_TIMER")
    val centerY = counter.boundingBox!!.centerY()
    val priceFormat = Regex("""^(?:[0-9]{1,12}|[0-9]{1,3}(?:,[0-9]{3})+)\.[0-9]{2,10}$""")
    val price = lines.mapNotNull { line ->
        val box = line.boundingBox ?: return@mapNotNull null
        val value = line.text.filterNot(Char::isWhitespace)
        value.takeIf { line.confidence >= 0.85f && box.centerX() >= width * 0.85 && kotlin.math.abs(box.centerY() - centerY) <= height * 0.008 &&
            priceFormat.matches(it) }?.replace(",", "")?.takeIf { (it.toDoubleOrNull() ?: 0.0) > 0 }
            ?.let { it to line.confidence }
    }.distinctBy { it.first }.singleOrNull() ?: return DemoReading("ERROR_OCR_PRICE")
    return DemoReading("MONITORING", asset.first, timer, price.first, minOf(asset.second, counter.confidence, price.second))
}
