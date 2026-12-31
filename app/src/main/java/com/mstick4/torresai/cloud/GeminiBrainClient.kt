package com.mstick4.torresai.cloud

import android.util.Base64
import com.mstick4.torresai.data.ActionData
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Google Gemini REST API 클라이언트 (generateContent).
 * - ask(): 자유 발화 → 구조화된 ActionData(JSON)
 * - transcribe(): Groq를 못 쓸 때 Gemini 오디오 입력으로 받아쓰기 대체
 * - testConnection(): 연결 테스트
 * API 키는 x-goog-api-key 헤더로만 전송합니다.
 */
class GeminiBrainClient(private val apiKey: String, private val model: String) {

    fun ask(userText: String): ActionData {
        val body = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", buildSystemPrompt())))
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", userText)))
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("responseMimeType", "application/json")
                    put("maxOutputTokens", 512)
                }
            )
        }
        val raw = postGenerateContent(body)
        return ActionData.parse(raw) ?: ActionData(action = ActionData.ACTION_ANSWER, reply = "다시 한 번 말씀해 주세요.")
    }

    fun transcribe(wav: ByteArray): String {
        val base64 = Base64.encodeToString(wav, Base64.NO_WRAP)
        val body = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put(
                            "parts",
                            JSONArray().apply {
                                put(
                                    JSONObject().put(
                                        "inlineData",
                                        JSONObject().apply {
                                            put("mimeType", "audio/wav")
                                            put("data", base64)
                                        }
                                    )
                                )
                                put(
                                    JSONObject().put(
                                        "text",
                                        "차 안에서 한 한국어 음성 명령을 받아쓰기만 해줘. 설명, 인사, 따옴표 없이 들린 문장만 그대로 출력해."
                                    )
                                )
                            }
                        )
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("maxOutputTokens", 128)
                }
            )
        }
        return postGenerateContent(body).trim().trim('"').trim()
    }

    fun testConnection(): String {
        val body = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", "연결 테스트입니다. '연결 정상'이라고만 답하세요.")))
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("maxOutputTokens", 32)
                }
            )
        }
        val reply = postGenerateContent(body).trim()
        return if (reply.isEmpty()) "응답은 비어 있지만 연결 성공" else reply.take(80)
    }

    private fun postGenerateContent(body: JSONObject): String {
        if (apiKey.isBlank()) throw IOException("Gemini API 키가 비어 있습니다.")
        val modelId = model.trim().removePrefix("models/").ifBlank { DEFAULT_MODEL }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 25_000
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
                throw IOException("Gemini HTTP $code: ${(msg.ifBlank { text }).take(300)}")
            }
            return extractText(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun extractText(json: String): String {
        val root = JSONObject(json)
        val candidates = root.optJSONArray("candidates") ?: return ""
        if (candidates.length() == 0) return ""
        val content = candidates.getJSONObject(0).optJSONObject("content") ?: return ""
        val parts = content.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val t = part.optString("text", "")
            if (t.isNotEmpty()) sb.append(t)
        }
        if (sb.isEmpty()) {
            for (i in 0 until parts.length()) {
                val t = parts.optJSONObject(i)?.optString("text", "") ?: ""
                if (t.isNotEmpty()) sb.append(t)
            }
        }
        return sb.toString().trim()
    }

    private fun buildSystemPrompt(): String = """
너는 KGM 토레스 EVX 차 안의 음성 비서 '토레스'다. 사용자의 한국어 발화를 듣고 반드시 JSON 객체 하나만 출력한다.
출력 형식: {"action":"...", "target":"...", "text":"...", "reply":"..."}

허용 action (반드시 이 중 하나만):
- open_app: 앱 실행. target에 앱 이름(카카오내비, 티맵, 네이버지도, 유튜브, 유튜브 뮤직, 멜론, 설정) 또는 패키지명
- navigate: 내비 앱으로 목적지 길안내. target에 목적지 이름 또는 주소를 넣는다. 사용자가 "티맵으로", "카카오내비로", "네이버지도로"처럼 앱을 지정했으면 text에 그 앱 이름(티맵 / 카카오내비 / 네이버지도)을 넣고, 지정하지 않았으면 text를 비운다(설정의 기본 내비 앱 사용).
- volume_up, volume_down, volume_max, volume_min: 음량 조절
- volume_set: 음량을 특정 값으로. target에 0~100 숫자
- mute, unmute: 음소거 / 음소거 해제
- media_play, media_pause, media_next, media_prev: 미디어 재생 제어
- home, back, recents, notifications, split_screen: 화면/시스템 제어
- scroll_up, scroll_down: 화면 스크롤
- tap_text: 지금 화면에 보이는 글자(target)를 누름
- answer: 앱 조작 없이 질문에만 답변. reply에 답변 내용
- none: 할 일 없음

규칙:
- 앱 조작이 필요 없는 질문이면 action은 "answer"로 하고 reply에 질문 답을 넣는다.
- reply는 차 안에서 음성으로 읽히므로 한국어 25자 이내로 짧고 명확하게.
- 모르는 사실, 확인되지 않은 숫자는 지어내지 않는다.
- text에는 사용자의 말을 짧게 요약해 넣어도 되고 비워도 된다. 단, navigate일 때는 text를 내비 앱 이름 지정에만 사용한다.
""".trimIndent()

    companion object {
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
    }
}
