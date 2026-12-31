package com.mstick4.torresai.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.mstick4.torresai.cloud.GeminiTtsClient
import com.mstick4.torresai.data.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 답변 목소리 출력기 (v2).
 *
 * - 설정의 TTS 엔진이 `gemini`이고 Gemini API 키가 있으면:
 *   백그라운드에서 Gemini TTS(gemini-3.8-flash-lite-tts)로 음성을 받아 PCM(24kHz mono 16-bit)을
 *   AudioTrack으로 재생합니다. 재생 중 다시 부르면(바지인) 즉시 멈춥니다.
 * - API 키 없음 / HTTP 오류 / 타임아웃 / 빈 오디오 / AudioTrack 준비 실패 시:
 *   경고 로그를 남기고 자동으로 Android 기본 TextToSpeech로 대체해 절대 침묵하지 않습니다.
 * - 완료되면 onDone 콜백을 메인 스레드에서 한 번 호출합니다.
 */
class TtsSpeaker(
    context: Context,
    private val prefs: AppPrefs,
    private val onDone: () -> Unit
) {
    /** 설정 화면의 "목소리 테스트"처럼 저장 전 입력값으로 한 번 말해 볼 때 쓰는 임시 옵션 */
    data class Options(val engine: String, val apiKey: String, val voice: String)

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Android 기본 TTS (필요할 때만 지연 초기화)
    private var tts: TextToSpeech? = null
    private var androidTtsReady = false
    private var androidTtsFailed = false
    private var pendingAndroidText: String? = null
    private var pendingAndroidRate: Float = 1.0f
    private var activeUtteranceId: String? = null
    private var androidCounter = 0L

    // Gemini TTS 재생 상태
    private var speakJob: Job? = null

    @Volatile
    private var pcmTrack: AudioTrack? = null

    /** 발화 세대 번호. 새 발화/중지 때마다 증가해 이전 요청·콜백을 무효화합니다. (메인 스레드에서만 증가) */
    @Volatile
    private var generation = 0L

    private var released = false

    fun speak(text: String, rate: Float, options: Options? = null) {
        mainHandler.post {
            if (released) return@post
            if (text.isBlank()) {
                onDone()
                return@post
            }
            cancelCurrent()
            val token = ++generation
            val engine = options?.engine ?: prefs.ttsEngine
            val apiKey = options?.apiKey ?: prefs.geminiApiKey
            val voice = options?.voice ?: prefs.geminiVoice
            if (engine == AppPrefs.TTS_ENGINE_ANDROID) {
                speakAndroid(text, rate)
            } else if (apiKey.isBlank()) {
                Log.w(TAG, "Gemini API 키가 없어 Android 기본 TTS로 대체합니다.")
                speakAndroid(text, rate)
            } else {
                speakGemini(text, rate, apiKey, voice, token)
            }
        }
    }

    fun stop() {
        mainHandler.post {
            generation++
            cancelCurrent()
        }
    }

    fun release() {
        mainHandler.post {
            released = true
            generation++
            cancelCurrent()
            activeUtteranceId = null
            androidTtsReady = false
            val engine = tts
            tts = null
            if (engine != null) {
                runCatching { engine.stop() }
                runCatching { engine.shutdown() }
            }
            scope.cancel()
        }
    }

    // ---------- 공통 정리 ----------

    private fun cancelCurrent() {
        activeUtteranceId = null
        pendingAndroidText = null
        speakJob?.cancel()
        speakJob = null
        stopPcmTrack()
        runCatching { tts?.stop() }
    }

    private fun stopPcmTrack() {
        val track = pcmTrack
        pcmTrack = null
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    // ---------- Gemini TTS 경로 ----------

    private fun speakGemini(text: String, rate: Float, apiKey: String, voice: String, token: Long) {
        speakJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { GeminiTtsClient(apiKey).synthesize(text, voice) }
            }
            if (token != generation || released) return@launch
            val audio = result.getOrNull()
            if (audio == null || audio.pcm.isEmpty()) {
                Log.w(TAG, "Gemini TTS 실패 → Android 기본 TTS로 대체: ${result.exceptionOrNull()?.message ?: "빈 오디오"}")
                speakAndroid(text, rate)
                return@launch
            }
            val started = startPcmPlayback(audio, token)
            if (!started) {
                Log.w(TAG, "Gemini TTS 오디오 재생 준비 실패 → Android 기본 TTS로 대체")
                speakAndroid(text, rate)
            }
        }
    }

    private fun startPcmPlayback(audio: GeminiTtsClient.TtsAudio, token: Long): Boolean {
        val track = createPcmTrack(audio.sampleRate) ?: return false
        pcmTrack = track
        speakJob = scope.launch {
            val completed = withContext(Dispatchers.IO) {
                playPcmBlocking(track, audio.pcm, token)
            }
            if (pcmTrack === track) pcmTrack = null
            if (completed && token == generation && !released) {
                onDone()
            }
        }
        return true
    }

    private fun playPcmBlocking(track: AudioTrack, pcm: ByteArray, token: Long): Boolean {
        var ok = false
        try {
            track.play()
            var offset = 0
            while (offset < pcm.size && token == generation) {
                val n = minOf(PCM_CHUNK_BYTES, pcm.size - offset)
                // NON_BLOCKING으로 써서 바지인/중지 때 루프가 바로 빠져나오게 합니다.
                val written = track.write(pcm, offset, n, AudioTrack.WRITE_NON_BLOCKING)
                if (written < 0) break
                if (written == 0) {
                    Thread.sleep(10)
                    continue
                }
                offset += written
            }
            if (token == generation && offset >= pcm.size) {
                // 버퍼에 남은 소리가 실제로 재생될 때까지 재생 헤드(프레임)를 확인합니다.
                val totalFrames = offset / 2
                val deadline = SystemClock.elapsedRealtime() + DRAIN_TIMEOUT_MS
                while (token == generation && SystemClock.elapsedRealtime() < deadline) {
                    if (track.playbackHeadPosition >= totalFrames) break
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) break
                    Thread.sleep(20)
                }
                ok = token == generation
            }
        } catch (t: Throwable) {
            // 바지인으로 메인 스레드가 track을 해제하는 순간 write가 예외를 던질 수 있음
            Log.d(TAG, "Gemini TTS PCM 재생 종료: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            if (pcmTrack === track) pcmTrack = null
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        return ok
    }

    private fun createPcmTrack(sampleRate: Int): AudioTrack? {
        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                Log.w(TAG, "AudioTrack 버퍼 크기 계산 실패 sampleRate=$sampleRate minBuf=$minBuf")
                return null
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf * 2, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                Log.w(TAG, "AudioTrack 초기화 실패 state=${track.state}")
                runCatching { track.release() }
                return null
            }
            track
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack 생성 실패", t)
            null
        }
    }

    // ---------- Android 기본 TTS 경로 (대체 포함) ----------

    private fun speakAndroid(text: String, rate: Float) {
        val engine = tts
        if (engine == null) {
            if (androidTtsFailed) {
                onDone()
                return
            }
            pendingAndroidText = text
            pendingAndroidRate = rate
            ensureAndroidTts()
            return
        }
        if (!androidTtsReady) {
            if (androidTtsFailed) {
                onDone()
                return
            }
            pendingAndroidText = text
            pendingAndroidRate = rate
            return
        }
        speakAndroidNow(engine, text, rate)
    }

    private fun ensureAndroidTts() {
        if (tts != null || released) return
        val listener = TextToSpeech.OnInitListener { status ->
            mainHandler.post {
                if (released) return@post
                val engine = tts
                if (status == TextToSpeech.SUCCESS && engine != null) {
                    val langResult = engine.setLanguage(Locale.KOREAN)
                    if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                        langResult == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        Log.w(TAG, "한국어 TTS 데이터 없음, 기본 언어로 시도")
                    }
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) { notifyAndroidUtteranceEnd(utteranceId) }
                        override fun onError(utteranceId: String?) { notifyAndroidUtteranceEnd(utteranceId) }
                        override fun onStop(utteranceId: String?, interrupted: Boolean) {
                            notifyAndroidUtteranceEnd(utteranceId)
                        }
                    })
                    androidTtsReady = true
                    androidTtsFailed = false
                    val text = pendingAndroidText
                    val rate = pendingAndroidRate
                    pendingAndroidText = null
                    if (!text.isNullOrBlank()) speakAndroidNow(engine, text, rate)
                } else {
                    androidTtsReady = false
                    androidTtsFailed = true
                    pendingAndroidText = null
                    if (engine != null) runCatching { engine.shutdown() }
                    tts = null
                    Log.e(TAG, "Android TTS 초기화 실패 status=$status")
                    onDone()
                }
            }
        }
        tts = try {
            TextToSpeech(appContext, listener)
        } catch (t: Throwable) {
            Log.e(TAG, "Android TTS 생성 실패", t)
            androidTtsFailed = true
            pendingAndroidText = null
            onDone()
            null
        }
    }

    private fun speakAndroidNow(engine: TextToSpeech, text: String, rate: Float) {
        engine.setSpeechRate(rate.coerceIn(0.5f, 1.6f))
        val id = "torres_" + (++androidCounter)
        activeUtteranceId = id
        val params = Bundle()
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
        if (result == TextToSpeech.ERROR) {
            activeUtteranceId = null
            Log.w(TAG, "Android TTS speak() 오류")
            onDone()
        }
    }

    private fun notifyAndroidUtteranceEnd(utteranceId: String?) {
        mainHandler.post {
            if (released) return@post
            val active = activeUtteranceId
            if (active != null && utteranceId == active) {
                activeUtteranceId = null
                onDone()
            }
        }
    }

    companion object {
        private const val TAG = "TorresTts"
        private const val PCM_CHUNK_BYTES = 4096
        private const val DRAIN_TIMEOUT_MS = 3000L
    }
}
