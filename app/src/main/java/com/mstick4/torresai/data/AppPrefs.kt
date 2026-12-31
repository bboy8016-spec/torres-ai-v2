package com.mstick4.torresai.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 앱 설정 저장소.
 * API 키는 EncryptedSharedPreferences(AES-256)에만 저장하고,
 * 기기 키스토어를 쓸 수 없는 환경에서는 일반 SharedPreferences로 자동 대체합니다.
 */
class AppPrefs private constructor(context: Context) {

    private val prefs: SharedPreferences

    var usingFallbackStorage: Boolean = false
        private set

    init {
        val created = createPrefs(context.applicationContext)
        prefs = created.first
        usingFallbackStorage = created.second
    }

    var groqApiKey: String
        get() = prefs.getString(KEY_GROQ, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GROQ, value.trim()).apply()

    var geminiApiKey: String
        get() = prefs.getString(KEY_GEMINI, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GEMINI, value.trim()).apply()

    var geminiModel: String
        get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL)?.ifBlank { DEFAULT_MODEL } ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString(KEY_MODEL, value.trim().ifBlank { DEFAULT_MODEL }).apply()

    var wakeWord: String
        get() = prefs.getString(KEY_WAKE_WORD, DEFAULT_WAKE_WORD)?.ifBlank { DEFAULT_WAKE_WORD } ?: DEFAULT_WAKE_WORD
        set(value) = prefs.edit().putString(KEY_WAKE_WORD, value.trim().ifBlank { DEFAULT_WAKE_WORD }).apply()

    var wakeAliasesRaw: String
        get() = prefs.getString(KEY_WAKE_ALIASES, DEFAULT_WAKE_ALIASES) ?: DEFAULT_WAKE_ALIASES
        set(value) = prefs.edit().putString(KEY_WAKE_ALIASES, value).apply()

    val wakeAliasList: List<String>
        get() = wakeAliasesRaw
            .split(",", "，", "/", "\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    var wakeEngine: String
        get() = prefs.getString(KEY_ENGINE, ENGINE_VOSK) ?: ENGINE_VOSK
        set(value) = prefs.edit().putString(KEY_ENGINE, value).apply()

    var sensitivity: Int
        get() = prefs.getInt(KEY_SENSITIVITY, 60).coerceIn(0, 100)
        set(value) = prefs.edit().putInt(KEY_SENSITIVITY, value.coerceIn(0, 100)).apply()

    var cooldownMs: Int
        get() = prefs.getInt(KEY_COOLDOWN_MS, 1500).coerceIn(300, 6000)
        set(value) = prefs.edit().putInt(KEY_COOLDOWN_MS, value.coerceIn(300, 6000)).apply()

    var silenceTimeoutMs: Int
        get() = prefs.getInt(KEY_SILENCE_MS, 1200).coerceIn(400, 4000)
        set(value) = prefs.edit().putInt(KEY_SILENCE_MS, value.coerceIn(400, 4000)).apply()

    var ttsSpeed: Float
        get() = prefs.getFloat(KEY_TTS_SPEED, 1.0f).coerceIn(0.5f, 1.6f)
        set(value) = prefs.edit().putFloat(KEY_TTS_SPEED, value.coerceIn(0.5f, 1.6f)).apply()

    var paused: Boolean
        get() = prefs.getBoolean(KEY_PAUSED, false)
        set(value) = prefs.edit().putBoolean(KEY_PAUSED, value).apply()

    var autoStart: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_START, value).apply()

    var localTts: Boolean
        get() = prefs.getBoolean(KEY_LOCAL_TTS, true)
        set(value) = prefs.edit().putBoolean(KEY_LOCAL_TTS, value).apply()

    /** 답변 목소리 엔진: gemini(Gemini AI TTS, 기본) / android(Android 기본 TTS) */
    var ttsEngine: String
        get() = prefs.getString(KEY_TTS_ENGINE, TTS_ENGINE_GEMINI)?.ifBlank { TTS_ENGINE_GEMINI }
            ?: TTS_ENGINE_GEMINI
        set(value) = prefs.edit()
            .putString(KEY_TTS_ENGINE, if (value == TTS_ENGINE_ANDROID) TTS_ENGINE_ANDROID else TTS_ENGINE_GEMINI)
            .apply()

    /** Gemini TTS 사전 설정 목소리 이름(예: Zephyr). 허용 목록 밖의 값은 기본값으로 대체 */
    var geminiVoice: String
        get() {
            val saved = prefs.getString(KEY_GEMINI_VOICE, DEFAULT_GEMINI_VOICE) ?: DEFAULT_GEMINI_VOICE
            return if (GEMINI_VOICE_IDS.contains(saved)) saved else DEFAULT_GEMINI_VOICE
        }
        set(value) = prefs.edit()
            .putString(KEY_GEMINI_VOICE, if (GEMINI_VOICE_IDS.contains(value)) value else DEFAULT_GEMINI_VOICE)
            .apply()

    /** 기본 내비 앱: tmap(티맵) / kakao(카카오내비) / naver(네이버지도) */
    var defaultNavApp: String
        get() = prefs.getString(KEY_DEFAULT_NAV, NAV_TMAP)?.ifBlank { NAV_TMAP } ?: NAV_TMAP
        set(value) = prefs.edit().putString(KEY_DEFAULT_NAV, value.trim().ifBlank { NAV_TMAP }).apply()

    companion object {
        private const val TAG = "TorresPrefs"
        private const val SECURE_FILE = "torres_secure_prefs"
        private const val FALLBACK_FILE = "torres_fallback_prefs"

        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_WAKE_WORD = "토레스"
        // 한국어 받아쓰기에서 흔히 잘못 들리는 표현까지 기본 별칭에 포함
        const val DEFAULT_WAKE_ALIASES = "토레스, 또레스, 토레쓰, 툴레스, 토래스, 도레스, 포레스, 토레수"

        const val ENGINE_VOSK = "vosk"
        const val ENGINE_SPEECH = "speech"
        const val ENGINE_BUTTON = "button"

        const val NAV_TMAP = "tmap"
        const val NAV_KAKAO = "kakao"
        const val NAV_NAVER = "naver"

        const val TTS_ENGINE_GEMINI = "gemini"
        const val TTS_ENGINE_ANDROID = "android"

        /** Gemini 3.8 TTS 사전 설정 목소리(여성 위주). 첫 항목이 기본값(밝고 맑은 톤) */
        val GEMINI_VOICE_IDS = listOf("Zephyr", "Leda", "Kore", "Aoede", "Autonoe")
        const val DEFAULT_GEMINI_VOICE = "Zephyr"

        private const val KEY_GROQ = "groq_api_key"
        private const val KEY_GEMINI = "gemini_api_key"
        private const val KEY_MODEL = "gemini_model"
        private const val KEY_WAKE_WORD = "wake_word"
        private const val KEY_WAKE_ALIASES = "wake_aliases"
        private const val KEY_ENGINE = "wake_engine"
        private const val KEY_SENSITIVITY = "sensitivity"
        private const val KEY_COOLDOWN_MS = "cooldown_ms"
        private const val KEY_SILENCE_MS = "silence_timeout_ms"
        private const val KEY_TTS_SPEED = "tts_speed"
        private const val KEY_PAUSED = "paused"
        private const val KEY_AUTO_START = "auto_start"
        private const val KEY_LOCAL_TTS = "local_tts"
        private const val KEY_DEFAULT_NAV = "default_nav_app"
        private const val KEY_TTS_ENGINE = "tts_engine"
        private const val KEY_GEMINI_VOICE = "gemini_voice"

        @Volatile
        private var instance: AppPrefs? = null

        fun get(context: Context): AppPrefs {
            val existing = instance
            if (existing != null) return existing
            synchronized(this) {
                val again = instance
                if (again != null) return again
                val created = AppPrefs(context.applicationContext)
                instance = created
                return created
            }
        }

        private fun createPrefs(context: Context): Pair<SharedPreferences, Boolean> {
            return try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                val secure = EncryptedSharedPreferences.create(
                    context,
                    SECURE_FILE,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
                Pair(secure, false)
            } catch (t: Throwable) {
                Log.w(TAG, "EncryptedSharedPreferences 사용 불가, 일반 저장소로 대체", t)
                Pair(context.getSharedPreferences(FALLBACK_FILE, Context.MODE_PRIVATE), true)
            }
        }
    }
}
