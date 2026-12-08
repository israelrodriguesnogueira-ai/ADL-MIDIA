package br.com.adl.aion

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import java.security.MessageDigest
import java.security.SecureRandom
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: AionViewModel by viewModels()

    private val captureConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val consent = result.data
        val owner = model.ownerIdentity()
        val ticket = model.takeBrowserTicket()
        if (result.resultCode == Activity.RESULT_OK && consent != null && (owner != null || ticket != null)) {
            @Suppress("DEPRECATION")
            val metrics = android.util.DisplayMetrics().also { windowManager.defaultDisplay.getRealMetrics(it) }
            val service = Intent(this, DemoCaptureService::class.java)
                .putExtra("consent", consent)
                .putExtra("owner", owner)
                .putExtra("width", metrics.widthPixels)
                .putExtra("height", metrics.heightPixels)
                .putExtra("density", metrics.densityDpi)
            ticket?.let {
                service.putExtra("ticketId", it.id)
                    .putExtra("ticketToken", it.token)
                    .putExtra("ticketExpires", it.expires)
            }
            startForegroundService(service)
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://iqoption.com/"))
                    .setPackage("com.android.chrome"))
            } catch (_: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(this, "Abra a IQ Option na Conta demo.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startDemoCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)!!
        val request = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else manager.createScreenCaptureIntent()
        captureConsent.launch(request)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                AionScreen(
                    model, { model.signIn(this) }, ::startDemoCapture,
                    stopDemo = { stopService(Intent(this, DemoCaptureService::class.java)) },
                    openAuthorization = {
                        val challenge = model.prepareBrowserApproval()
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                                "https://aion-galaxy-homologacao.israelrodriguesnogueira.workers.dev/?android_demo=" + challenge
                            )))
                        } catch (_: android.content.ActivityNotFoundException) {
                            model.browserUnavailable()
                        }
                    },
                    resumeAuthorization = { model.redeemBrowserApproval(::startDemoCapture) },
                )
            }
        }
    }
}

internal class AionViewModel : ViewModel() {
    private val api = AionApi()
    private var token: String? = null
    var authenticated by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var feedback by mutableStateOf<String?>(null)
        private set
    var messages by mutableStateOf(emptyList<Message>())
        private set
    var draft by mutableStateOf("")

    private var browserSecret: String? = null
    private var browserTicket: DemoTicket? = null
    var browserPending by mutableStateOf(false)
        private set

    fun prepareBrowserApproval(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val secret = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
        browserSecret = secret
        browserPending = true
        feedback = "Autorize no navegador e volte ao AION."
        return MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun browserUnavailable() {
        browserSecret = null
        browserPending = false
        feedback = "O Galaxy não conseguiu abrir o navegador."
    }

    fun redeemBrowserApproval(startCapture: () -> Unit) {
        val secret = browserSecret ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                val ticket = api.redeemNativeDemo(secret)
                if (ticket == null) {
                    feedback = "A autorização ainda não chegou. Confirme no painel pelo navegador."
                } else {
                    browserTicket = ticket
                    browserSecret = null
                    browserPending = false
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

    fun takeBrowserTicket(): DemoTicket? = browserTicket.also { browserTicket = null }

    fun ownerIdentity(): String? = token

    fun signIn(activity: ComponentActivity) {
        if (busy) return
        val clientId = BuildConfig.GOOGLE_CLIENT_ID
        if (clientId.isEmpty()) {
            feedback = "Esta compilação ainda precisa da configuração de login do Aion."
            return
        }
        busy = true
        feedback = "Confirmando acesso do proprietário…"
        viewModelScope.launch {
            try {
                val option = GetSignInWithGoogleOption.Builder(clientId).build()
                val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
                val result = CredentialManager.create(activity).getCredential(activity, request).credential
                if (result !is CustomCredential ||
                    result.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    feedback = "Escolha a conta Google principal."
                    return@launch
                }
                val identity = GoogleIdTokenCredential.createFrom(result.data)
                api.verifyOwner(identity.idToken)
                token = identity.idToken
                authenticated = true
                feedback = null
            } catch (error: CancellationException) {
                throw error
            } catch (_: GetCredentialCancellationException) {
                feedback = "Se a janela do Google fechar, use a autorização pelo navegador."
            } catch (_: OwnerAccessDenied) {
                feedback = "Entre com a conta Google principal autorizada."
            } catch (_: Exception) {
                feedback = "Não foi possível confirmar seu acesso. Confira a conexão e tente novamente."
            } finally {
                busy = false
            }
        }
    }

    fun send() {
        val identity = token ?: return
        val text = draft.trim()
        if (busy || text.isEmpty()) return
        val pending = messages + Message("user", text)
        busy = true
        feedback = "Aguardando resposta do Aion…"
        viewModelScope.launch {
            try {
                val response = api.reply(identity, pending)
                messages = pending + Message("assistant", response)
                if (draft.trim() == text) draft = ""
                feedback = null
            } catch (error: CancellationException) {
                throw error
            } catch (_: OwnerAccessDenied) {
                token = null
                authenticated = false
                feedback = "Sessão encerrada. Entre de novo com a conta principal."
            } catch (_: Exception) {
                feedback = "A resposta não chegou. Sua mensagem continua na caixa para tentar de novo."
            } finally {
                busy = false
            }
        }
    }

    fun signOut() {
        if (busy) return
        token = null
        authenticated = false
        messages = emptyList()
        draft = ""
        feedback = null
    }
}

@Composable
private fun AionScreen(
    model: AionViewModel, signIn: () -> Unit, startDemo: () -> Unit, stopDemo: () -> Unit,
    openAuthorization: () -> Unit, resumeAuthorization: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val conversation = rememberLazyListState()
    LaunchedEffect(model.messages.size) {
        if (model.messages.isNotEmpty()) conversation.scrollToItem(model.messages.lastIndex)
    }
    Scaffold(modifier = Modifier.imePadding()) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Aion", style = MaterialTheme.typography.headlineMedium)
                if (model.authenticated) {
                    TextButton(onClick = { stopDemo(); model.signOut() }, enabled = !model.busy) { Text("Sair") }
                }
            }
            if (model.authenticated) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Button(onClick = startDemo) { Text("Monitorar Conta demo") }
                    TextButton(onClick = stopDemo) { Text("Parar monitor") }
                }
                LazyColumn(
                    state = conversation,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(model.messages) { message ->
                        Column {
                            Text(if (message.role == "user") "Você" else "Aion",
                                style = MaterialTheme.typography.labelLarge)
                            Text(message.text, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                model.feedback?.let { Text(it) }
                OutlinedTextField(
                    value = model.draft,
                    onValueChange = { if (it.length <= 2000) model.draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Mensagem para o Aion") },
                    minLines = if (expanded) 4 else 1,
                    maxLines = if (expanded) 9 else 4,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "Recolher" else "Expandir")
                    }
                    Button(onClick = model::send, enabled = !model.busy && model.draft.isNotBlank()) {
                        Text("Enviar")
                    }
                }
            } else {
                Button(onClick = signIn, enabled = !model.busy) { Text("Entrar com Google") }
                Button(onClick = openAuthorization, enabled = !model.busy) { Text("Autorizar monitor pelo navegador") }
                if (model.browserPending) {
                    Button(onClick = resumeAuthorization, enabled = !model.busy) { Text("Continuar após autorizar") }
                }
                TextButton(onClick = stopDemo) { Text("Parar monitor") }
                model.feedback?.let { Text(it) }
            }
        }
    }
}
