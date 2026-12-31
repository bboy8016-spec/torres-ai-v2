package com.mstick4.torresai.wake

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.mstick4.torresai.data.AppPrefs
import java.util.Locale

/**
 * Vosk 모델이 없을 때 쓰는 대체 깨우기 단어 감지기.
 * Android 기본 SpeechRecognizer를 "한국어 부분 결과" 모드로 반복 실행하며
 * 매 결과(부분/최종)에서 깨우기 단어를 찾습니다. (기기의 Google 음성인식 서비스 사용)
 */
class SpeechRecognizerWakeDetector(
    private val context: Context,
    private val prefs: AppPrefs,
    private val onWake: () -> Unit,
    private val onError: (String) -> Unit = {}
) : WakeWordDetector, RecognitionListener {

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var paused = false
    private var lastWakeAt = 0L

    private val restartRunnable = Runnable {
        if (active && !paused) startListeningInternal()
    }

    override fun start() {
        active = true
        paused = false
        runOnMain {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onError("이 기기에서는 Android 음성 인식 서비스를 사용할 수 없습니다.")
                return@runOnMain
            }
            ensureRecognizer()
            startListeningInternal()
        }
    }

    private fun ensureRecognizer() {
        if (recognizer != null) return
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(this)
        }
    }

    private fun startListeningInternal() {
        if (!active || paused) return
        val r = recognizer ?: return
        try {
            r.startListening(buildIntent())
        } catch (t: Throwable) {
            Log.e(TAG, "SpeechRecognizer start failed", t)
            scheduleRestart(1200)
        }
    }

    private fun buildIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.KOREAN.toLanguageTag())
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale.KOREAN.toLanguageTag())
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!active || paused) return
        handler.removeCallbacks(restartRunnable)
        handler.postDelayed(restartRunnable, delayMs)
    }

    override fun pause() {
        paused = true
        runOnMain {
            handler.removeCallbacks(restartRunnable)
            runCatching { recognizer?.cancel() }
        }
    }

    override fun resume() {
        if (!active) return
        paused = false
        runOnMain { scheduleRestart(350) }
    }

    override fun release() {
        active = false
        paused = true
        runOnMain {
            handler.removeCallbacks(restartRunnable)
            val r = recognizer
            recognizer = null
            if (r != null) {
                runCatching { r.cancel() }
                runCatching { r.destroy() }
            }
        }
    }

    private fun handleResults(results: Bundle?) {
        if (paused || !active) return
        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
        for (text in matches) {
            if (text.isNullOrBlank()) continue
            if (WakeWordMatcher.matches(text, prefs.wakeWord, prefs.wakeAliasList, prefs.sensitivity)) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastWakeAt < prefs.cooldownMs) continue
                lastWakeAt = now
                onWake()
                return
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post { block() }
    }

    // ---------- android.speech.RecognitionListener ----------

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}

    override fun onError(error: Int) {
        Log.d(TAG, "SpeechRecognizer error=$error")
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            onError("마이크 권한이 없습니다.")
            return
        }
        if (error == SpeechRecognizer.ERROR_CLIENT) return
        scheduleRestart(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1200 else 300)
    }

    override fun onResults(results: Bundle?) {
        handleResults(results)
        scheduleRestart(250)
    }

    override fun onPartialResults(partialResults: Bundle?) {
        handleResults(partialResults)
    }

    override fun onEvent(eventType: Int, params: Bundle?) {}

    companion object {
        private const val TAG = "TorresSpeechWake"
    }
}
