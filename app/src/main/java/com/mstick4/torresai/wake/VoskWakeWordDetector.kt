package com.mstick4.torresai.wake

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.mstick4.torresai.data.AppPrefs
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File

/**
 * Vosk 오프라인 연속 깨우기 단어 감지기.
 * 한국어 소형 모델(vosk-model-small-ko-0.22)을 기기에 배치하면 완전 오프라인으로 동작합니다.
 * 모델 위치: /Android/data/com.mstick4.torresai2/files/vosk-model-small-ko-0.22/
 *          또는 앱 내부 filesDir/vosk-model-small-ko-0.22/
 */
class VoskWakeWordDetector(
    context: Context,
    private val prefs: AppPrefs,
    private val onWake: () -> Unit,
    private val onError: (String) -> Unit
) : WakeWordDetector, RecognitionListener {

    private val appContext: Context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var speechService: SpeechService? = null
    private var loading = false

    @Volatile
    private var paused = false

    @Volatile
    private var released = false

    private var lastWakeAt = 0L

    override fun start() {
        paused = false
        if (model != null) {
            beginListening()
        } else {
            loadModelAsync()
        }
    }

    private fun loadModelAsync() {
        if (loading || released) return
        loading = true
        Thread {
            try {
                val dir = findModelDir(appContext)
                    ?: throw IllegalStateException("Vosk 한국어 모델(vosk-model-small-ko-0.22) 폴더를 찾을 수 없습니다.")
                val loaded = Model(dir.absolutePath)
                handler.post {
                    loading = false
                    if (released) {
                        runCatching { loaded.close() }
                        return@post
                    }
                    model = loaded
                    if (!paused) beginListening()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Vosk model load failed", t)
                handler.post {
                    loading = false
                    if (!released) onError(t.message ?: "Vosk 모델 로드 실패")
                }
            }
        }.start()
    }

    private fun beginListening() {
        if (released || paused) return
        val m = model ?: return
        stopEngine()
        try {
            val rec = Recognizer(m, SAMPLE_RATE)
            val service = SpeechService(rec, SAMPLE_RATE)
            recognizer = rec
            speechService = service
            service.startListening(this)
        } catch (t: Throwable) {
            Log.e(TAG, "Vosk start failed", t)
            onError(t.message ?: "Vosk 음성 인식 시작 실패")
        }
    }

    private fun stopEngine() {
        val service = speechService
        val rec = recognizer
        speechService = null
        recognizer = null
        if (service != null) {
            runCatching { service.stop() }
            runCatching { service.shutdown() }
        }
        if (rec != null) {
            runCatching { rec.close() }
        }
    }

    override fun pause() {
        paused = true
        runOnMain { stopEngine() }
    }

    override fun resume() {
        if (released) return
        paused = false
        runOnMain {
            if (!paused) {
                if (model != null) beginListening() else loadModelAsync()
            }
        }
    }

    override fun release() {
        released = true
        paused = true
        runOnMain {
            stopEngine()
            val m = model
            model = null
            if (m != null) runCatching { m.close() }
        }
    }

    // ---------- org.vosk.android.RecognitionListener ----------

    override fun onPartialResult(hypothesis: String?) {
        handleHypothesis(hypothesis, "partial")
    }

    override fun onResult(hypothesis: String?) {
        handleHypothesis(hypothesis, "text")
    }

    override fun onFinalResult(hypothesis: String?) {
        handleHypothesis(hypothesis, "text")
    }

    override fun onError(exception: Exception?) {
        if (!released && !paused) {
            onError(exception?.message ?: "Vosk 인식 오류")
        }
    }

    override fun onTimeout() {
        if (!released && !paused) beginListening()
    }

    private fun handleHypothesis(hypothesis: String?, key: String) {
        if (released || paused || hypothesis.isNullOrBlank()) return
        val text = try {
            JSONObject(hypothesis).optString(key, "")
        } catch (t: Throwable) {
            hypothesis
        }
        if (text.isBlank()) return
        if (!WakeWordMatcher.matches(text, prefs.wakeWord, prefs.wakeAliasList, prefs.sensitivity)) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeAt < prefs.cooldownMs) return
        lastWakeAt = now
        onWake()
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            handler.post { block() }
        }
    }

    companion object {
        private const val TAG = "TorresVoskWake"
        const val SAMPLE_RATE = 16000.0f
        const val MODEL_DIR_NAME = "vosk-model-small-ko-0.22"

        /** 기기에 배치된 Vosk 모델 폴더를 찾습니다. */
        fun findModelDir(context: Context): File? {
            val candidates = mutableListOf<File>()
            val external = context.getExternalFilesDir(null)
            if (external != null) {
                candidates.add(File(external, MODEL_DIR_NAME))
                external.listFiles()
                    ?.filter { it.isDirectory && it.name.startsWith("vosk-model") }
                    ?.forEach { candidates.add(it) }
            }
            candidates.add(File(context.filesDir, MODEL_DIR_NAME))
            context.filesDir.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("vosk-model") }
                ?.forEach { candidates.add(it) }
            return candidates.firstOrNull { isValidModelDir(it) }
        }

        private fun isValidModelDir(dir: File): Boolean {
            if (!dir.isDirectory) return false
            val names = dir.list()?.toSet() ?: return false
            return names.contains("conf") || names.contains("am") || names.contains("graph")
        }
    }
}
