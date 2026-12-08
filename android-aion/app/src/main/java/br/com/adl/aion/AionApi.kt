package br.com.adl.aion

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal data class Message(val role: String, val text: String)

internal data class DemoTicket(val id: String, val token: String, val expires: Long)

internal class AionApi {
    suspend fun startNativeDemo(owner: String): DemoTicket {
        val session = request("/api/galaxy/monitor?client=android", owner, JSONObject(), demo = true)
        return DemoTicket(session.getString("id"), session.getString("token"), session.getLong("expires"))
    }

    suspend fun redeemNativeDemo(secret: String): DemoTicket? {
        val session = request("/api/galaxy/android-approval/redeem", null, JSONObject(), demo = true, challenge = secret)
        if (session.optBoolean("pending")) return null
        return DemoTicket(session.getString("id"), session.getString("token"), session.getLong("expires"))
    }

    suspend fun syncNativeDemo(ticket: DemoTicket, reading: JSONObject): JSONObject =
        request("/api/galaxy/monitor/" + ticket.id + "/sync", ticket.token, reading, demo = true)

    suspend fun verifyOwner(token: String) {
        val response = request("/verificar-acesso", token)
        if (response.optString("acesso") != "proprietario") {
            throw IOException("O Aion não confirmou o acesso de proprietário.")
        }
    }

    suspend fun reply(token: String, messages: List<Message>): String {
        val history = JSONArray()
        messages.takeLast(17).forEach { message ->
            history.put(JSONObject().put("role", message.role).put("content", message.text.take(2000)))
        }
        val response = request("/api/conversa", token, JSONObject().put("mensagens", history))
        return response.optString("texto").takeIf { it.isNotBlank() }
            ?: throw IOException("O Aion não retornou uma resposta de texto.")
    }

    private suspend fun request(path: String, token: String?, body: JSONObject? = null, demo: Boolean = false, challenge: String? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val connection =
                URL((if (demo) "https://aion-galaxy-homologacao.israelrodriguesnogueira.workers.dev"
                    else "https://ion-validacao.israelrodriguesnogueira.workers.dev") + path)
                    .openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 12_000
                connection.readTimeout = if (demo) 10_000 else 45_000
                connection.setRequestProperty("Accept", "application/json")
                if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
                if (challenge != null) connection.setRequestProperty("X-Aion-Android", challenge)
                if (body != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
                val status = connection.responseCode
                if (status == 401 || status == 403) throw OwnerAccessDenied()
                if (status !in 200..299) throw IOException("O Aion está indisponível no momento ($status).")
                val payload = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                JSONObject(payload)
            } finally {
                connection.disconnect()
            }
        }
}

internal class OwnerAccessDenied : IOException("Entre com a conta Google principal autorizada.")
