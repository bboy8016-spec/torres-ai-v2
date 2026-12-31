package com.mstick4.torresai.cloud

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Google Gemini TTS 클라이언트 (generateContent, API v1beta).
 *
 * 2027-01 공개 문서(ai.google.dev/gemini-api/docs/speech-generation, Google AI Studio 문서)에서 확인한 내용:
 *  - 모델: gemini-3.8-flash-lite-tts (저지연·저비용 실시간 음성 에이전트용, GA) /
 *          gemini-3.8-flash-tts (고품질). v1beta 경로가 필요합니다.
 *  - 요청: POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent
 *          generationConfig.responseModalities = ["AUDIO"]
 *          generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName = "Zephyr" 등
 *  - 응답: candidates[0].content.parts[].inlineData.data (base64)
 *          unary 요청의 기본 출력은 RIFF 헤더가 있는 WAV(audio/wav, 24kHz mono 16-bit PCM).
 *          이전 모델/스트리밍은 헤더 없는 raw PCM(audio/L16;rate=24000)을 줍니다.
 *          두 형식 모두 받아 순수 PCM + 샘플레이트로 돌려줍니다.
 *
 * API 키는 x-goog-api-key 헤더로만 전송하며 코드에 하드코딩하지 않습니다.
 */
class GeminiTtsClient(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL
) {
    /** 디코딩된 16-bit little-endian mono PCM과 샘플레이트 */
    data class TtsAudio(val pcm: ByteArray, val sampleRate: Int)

    fun synthesize(text: String, voiceName: String, style: String = DEFAULT_STYLE): TtsAudio {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) throw IOException("TTS 텍스트가 비어 있습니다.")
        if (apiKey.isBlank()) throw IOException("Gemini API 키가 비어 있습니다.")
        val modelId = model.trim().removePrefix("models/").ifBlank { DEFAULT_MODEL }
        val voice = voiceName.trim().ifBlank { DEFAULT_VOICE }

        val part = JSONObject().apply {
            put("text", cleanText)
            if (style.isNotBlank()) {
                put("speechMetadata", JSONObject().put("style", style))
            }
        }
        val body = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(part))
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    put(
                        "speechConfig",
                        JSONObject().apply {
                            put(
                                "voiceConfig",
                                JSONObject().apply {
                                    put(
                                        "prebuiltVoiceConfig",
                                        JSONObject().apply { put("voiceName", voice) }
                                    )
                                }
                            )
                        }
                    )
                }
            )
        }
        val json = postGenerateContent(modelId, body)
        return parseAudio(json)
    }

    private fun postGenerateContent(modelId: String, body: JSONObject): String {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = if (code in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            }
            if (code !in 200..299) {
                val msg = runCatching {
                    JSONObject(text).optJSONObject("error")?.optString("message", "")
                }.getOrNull().orEmpty()
                throw IOException("Gemini TTS HTTP $code: ${(msg.ifBlank { text }).take(300)}")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun parseAudio(json: String): TtsAudio {
        val root = JSONObject(json)
        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val block = root.optJSONObject("promptFeedback")?.optString("blockReason", "").orEmpty()
            val suffix = if (block.isNotBlank()) " (blockReason=$block)" else ""
            throw IOException("Gemini TTS 응답에 후보가 없습니다.$suffix")
        }
        val parts = candidates.getJSONObject(0)
            .optJSONObject("content")
            ?.optJSONArray("parts")
        if (parts == null || parts.length() == 0) {
            throw IOException("Gemini TTS 응답에 오디오 parts가 없습니다.")
        }

        var sampleRate = DEFAULT_SAMPLE_RATE
        var rateCaptured = false
        val pcmOut = ByteArrayOutputStream()

        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data") ?: continue
            val data = inline.optString("data", "")
            if (data.isBlank()) continue
            val mimeType = inline.optString("mimeType", inline.optString("mime_type", ""))
            val decoded = try {
                Base64.decode(data, Base64.DEFAULT)
            } catch (t: Throwable) {
                throw IOException("Gemini TTS 오디오 base64 디코딩 실패", t)
            }
            if (decoded.isEmpty()) continue
            val audio = extractPcm(decoded, mimeType)
            if (!rateCaptured) {
                sampleRate = audio.sampleRate
                rateCaptured = true
            }
            pcmOut.write(audio.pcm)
        }

        val pcm = pcmOut.toByteArray()
        if (pcm.isEmpty()) throw IOException("Gemini TTS 응답에 오디오가 없습니다.")
        return TtsAudio(pcm, sampleRate)
    }

    private fun extractPcm(data: ByteArray, mimeType: String): TtsAudio {
        if (data.size >= 12 && isRiffWave(data)) return parseWav(data)
        return TtsAudio(data, parseRate(mimeType, DEFAULT_SAMPLE_RATE))
    }

    private fun isRiffWave(data: ByteArray): Boolean =
        data[0] == 'R'.code.toByte() && data[1] == 'I'.code.toByte() &&
            data[2] == 'F'.code.toByte() && data[3] == 'F'.code.toByte() &&
            data[8] == 'W'.code.toByte() && data[9] == 'A'.code.toByte() &&
            data[10] == 'V'.code.toByte() && data[11] == 'E'.code.toByte()

    private fun parseWav(data: ByteArray): TtsAudio {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var sampleRate = DEFAULT_SAMPLE_RATE
        var channels = 1
        var bitsPerSample = 16
        var pcmOffset = -1
        var pcmLength = 0

        while (pos + 8 <= data.size) {
            val chunkId = String(data, pos, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(pos + 4)
            val body = pos + 8
            if (chunkSize < 0) break
            if (chunkId == "fmt " && body + 16 <= data.size) {
                channels = buf.getShort(body + 2).toInt() and 0xFFFF
                sampleRate = buf.getInt(body + 4)
                bitsPerSample = buf.getShort(body + 14).toInt() and 0xFFFF
            } else if (chunkId == "data") {
                pcmOffset = body
                pcmLength = minOf(chunkSize, data.size - body).coerceAtLeast(0)
                break
            }
            pos = body + chunkSize + (chunkSize and 1)
        }

        if (pcmOffset < 0 || pcmLength <= 0) {
            throw IOException("Gemini TTS WAV 헤더에서 data 청크를 찾지 못했습니다.")
        }
        if (bitsPerSample != 16 || channels != 1) {
            throw IOException("지원하지 않는 WAV 형식입니다(channels=$channels, bits=$bitsPerSample)")
        }
        return TtsAudio(data.copyOfRange(pcmOffset, pcmOffset + pcmLength), sampleRate)
    }

    private fun parseRate(mimeType: String, defaultRate: Int): Int {
        val match = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE).find(mimeType) ?: return defaultRate
        val rate = match.groupValues[1].toIntOrNull() ?: return defaultRate
        return if (rate in 8000..48000) rate else defaultRate
    }

    companion object {
        /** 실시간 차량 음성 비서에 맞는 저지연·저비용 Gemini 3.8 TTS 모델 (GA, 2026-09 출시) */
        const val DEFAULT_MODEL = "gemini-3.8-flash-lite-tts"
        /** 더 풍부한 표현이 필요할 때 쓸 수 있는 상위 TTS 모델 */
        const val FULL_MODEL = "gemini-3.8-flash-tts"
        /** 밝고 맑은 여성 톤(문서 표기: Bright) */
        const val DEFAULT_VOICE = "Zephyr"
        const val DEFAULT_STYLE = "clear, bright and friendly"
        const val DEFAULT_SAMPLE_RATE = 24000
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 10_000
    }
}
