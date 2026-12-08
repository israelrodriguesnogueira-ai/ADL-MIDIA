package br.com.adl.aion

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: AionViewModel by viewModels()
    private var askingForCapture by mutableStateOf(false)

    private val captureConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        askingForCapture = false
        val consent = result.data
        if (result.resultCode != Activity.RESULT_OK || consent == null) {
            model.captureCancelled()
            return@registerForActivityResult
        }
        val ticket = model.takeCaptureTicket() ?: return@registerForActivityResult
        @Suppress("DEPRECATION")
        val metrics = android.util.DisplayMetrics().also { windowManager.defaultDisplay.getRealMetrics(it) }
        val service = Intent(this, DemoCaptureService::class.java)
            .putExtra("consent", consent)
            .putExtra("width", metrics.widthPixels)
            .putExtra("height", metrics.heightPixels)
            .putExtra("density", metrics.densityDpi)
            .putExtra("ticketId", ticket.id)
            .putExtra("ticketToken", ticket.token)
            .putExtra("ticketExpires", ticket.expires)
        startForegroundService(service)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://iqoption.com/"))
                .setPackage("com.android.chrome"))
        } catch (_: ActivityNotFoundException) {
            model.showFeedback("Abra a IQ Option no navegador e selecione a Conta demo.")
        }
    }

    private fun requestCapture() {
        if (askingForCapture || DemoCaptureService.isCapturing.value || !model.hasValidTicket()) return
        val manager = getSystemService(MediaProjectionManager::class.java)!!
        val request = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else manager.createScreenCaptureIntent()
        try {
            askingForCapture = true
            captureConsent.launch(request)
        } catch (_: ActivityNotFoundException) {
            askingForCapture = false
            model.showFeedback("O Android não disponibilizou a autorização de captura.")
        }
    }

    private fun openAuthorization() {
        val challenge = model.prepareBrowserApproval()
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                "https://aion-galaxy-homologacao.israelrodriguesnogueira.workers.dev/?android_demo=" + challenge
            )))
        } catch (_: ActivityNotFoundException) {
            model.browserUnavailable()
        }
    }

    override fun onResume() {
        super.onResume()
        model.redeemBrowserApproval(::requestCapture)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val capturing by DemoCaptureService.isCapturing.collectAsState()
            MaterialTheme {
                Scaffold { padding ->
                    Column(
                        Modifier.fillMaxSize().padding(padding).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Aion Monitor Demo", style = MaterialTheme.typography.headlineMedium)
                        when {
                            capturing -> {
                                Text("Captura em andamento")
                                Button(onClick = { stopService(Intent(this@MainActivity, DemoCaptureService::class.java)) }) {
                                    Text("Parar captura")
                                }
                            }
                            model.ticket != null -> {
                                Button(onClick = ::requestCapture, enabled = !askingForCapture) {
                                    Text("Autorizar captura")
                                }
                            }
                            model.browserPending -> {
                                Button(onClick = { model.redeemBrowserApproval(::requestCapture) }, enabled = !model.busy) {
                                    Text("Verificar autorização")
                                }
                                Button(onClick = ::openAuthorization, enabled = !model.busy) {
                                    Text("Abrir nova autorização")
                                }
                            }
                            else -> {
                                Button(onClick = ::openAuthorization) { Text("Autorizar monitor pelo navegador") }
                            }
                        }
                        model.feedback?.let { Text(it) }
                    }
                }
            }
        }
    }
}

internal class AionViewModel : ViewModel() {
    private val api = AionApi()
    private var browserSecret by mutableStateOf<String?>(null)
    val browserPending: Boolean get() = browserSecret != null

    var ticket by mutableStateOf<DemoTicket?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var feedback by mutableStateOf<String?>(null)
        private set

    fun prepareBrowserApproval(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val secret = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
        browserSecret = secret
        feedback = "Autorize no navegador e volte ao Aion."
        return MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun browserUnavailable() {
        browserSecret = null
        feedback = "O Galaxy não conseguiu abrir o navegador."
    }

    fun redeemBrowserApproval(startCapture: () -> Unit) {
        val secret = browserSecret ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val approved = api.redeemNativeDemo(secret)
                if (approved == null) {
                    feedback = "Confirme a autorização no painel do navegador."
                } else {
                    ticket = approved
                    browserSecret = null
                    feedback = null
                    startCapture()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                feedback = "Não foi possível verificar a autorização. Tente novamente."
            } finally {
                busy = false
            }
        }
    }

    fun hasValidTicket(): Boolean {
        val approved = ticket ?: return false
        if (approved.expires > System.currentTimeMillis()) return true
        ticket = null
        feedback = "A autorização venceu. Abra uma nova autorização no navegador."
        return false
    }

    fun takeCaptureTicket(): DemoTicket? {
        if (!hasValidTicket()) return null
        return ticket.also {
            ticket = null
            feedback = null
        }
    }

    fun captureCancelled() {
        feedback = "A captura foi cancelada. Você pode autorizar novamente."
    }

    fun showFeedback(text: String) {
        feedback = text
    }
}
