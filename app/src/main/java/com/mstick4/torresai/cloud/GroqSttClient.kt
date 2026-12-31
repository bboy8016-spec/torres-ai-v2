package com.mstick4.torresai.cloud

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Groq Audio Transcriptions API (OpenAI 호환) 클라이언트.
 * POST https://api.groq.com/openai/v1/audio/transcriptions
 * multipart/form-data: file=audio.wav, model=whisper-large-v3-turbo, language=ko
 */
class GroqSttClient(private val apiKey: String) {

    fun transcribe(wav: ByteArray, language: String = "ko"): String {
        if (apiKey.isBlank()) throw IOException("Groq API 키가 비어 있습니다.")
        val url = URL(TRANSCRIPTIONS_URL)
        val boundary = "----TorresVoiceBoundary" + System.currentTimeMillis()
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("Accept", "application/json")
        }
        try {
            conn.outputStream.use { out ->
                writeField(out, boundary, "model", MODEL)
                writeField(out, boundary, "language", language)
                writeField(out, boundary, "response_format", "json")
                writeField(out, boundary, "temperature", "0")
                writeFile(out, boundary, "file", "audio.wav", "audio/wav", wav)
                out.write("--$boundary--\r\n".toByteArray(Charsets.UTF_8))
                out.flush()
            }
            val code = conn.responseCode
            val body = if (code in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            }
            if (code !in 200..299) {
                throw IOException("Groq STT HTTP $code: ${extractErrorMessage(body).take(300)}")
            }
            return JSONObject(body).optString("text", "").trim()
        } finally {
            conn.disconnect()
        }
    }

    /** API 키 유효성과 whisper 모델 사용 가능 여부를 확인합니다. (음성 전송 없음) */
    fun testConnection(): String {
        if (apiKey.isBlank()) throw IOException("Groq API 키가 비어 있습니다.")
        val conn = (URL(MODELS_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val body = if (code in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            }
            if (code !in 200..299) {
                throw IOException("Groq HTTP $code: ${extractErrorMessage(body).take(200)}")
            }
            val ids = mutableListOf<String>()
            val data = JSONObject(body).optJSONArray("data")
            if (data != null) {
                for (i in 0 until data.length()) {
                    val id = data.optJSONObject(i)?.optString("id", "") ?: ""
                    if (id.isNotEmpty()) ids.add(id)
                }
            }
            return if (ids.contains(MODEL)) {
                "정상 (키 유효 · $MODEL 사용 가능)"
            } else {
                "키는 유효하지만 $MODEL 모델이 목록에 없습니다. (사용 가능: ${ids.take(5).joinToString(", ")})"
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractErrorMessage(body: String): String {
        return try {
            val obj = JSONObject(body)
            val err = obj.optJSONObject("error")
            if (err != null) err.optString("message", body) else body
        } catch (t: Throwable) {
            body
        }
    }

    private fun writeField(out: OutputStream, boundary: String, name: String, value: String) {
        out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(Charsets.UTF_8))
        out.write(value.toByteArray(Charsets.UTF_8))
        out.write("\r\n".toByteArray(Charsets.UTF_8))
    }

    private fun writeFile(
        out: OutputStream,
        boundary: String,
        name: String,
        fileName: String,
        mime: String,
        data: ByteArray
    ) {
        out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Disposition: form-data; name=\"$name\"; filename=\"$fileName\"\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Type: $mime\r\n\r\n".toByteArray(Charsets.UTF_8))
        out.write(data)
        out.write("\r\n".toByteArray(Charsets.UTF_8))
    }

    companion object {
        const val MODEL = "whisper-large-v3-turbo"
        private const val TRANSCRIPTIONS_URL = "https://api.groq.com/openai/v1/audio/transcriptions"
        private const val MODELS_URL = "https://api.groq.com/openai/v1/models"
    }
}
