package com.mstick4.torresai.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mstick4.torresai.MainActivity
import com.mstick4.torresai.R
import com.mstick4.torresai.audio.TtsSpeaker
import com.mstick4.torresai.audio.WavAudioRecorder
import com.mstick4.torresai.cloud.GeminiBrainClient
import com.mstick4.torresai.cloud.GroqSttClient
import com.mstick4.torresai.data.ActionData
import com.mstick4.torresai.data.AppPrefs
import com.mstick4.torresai.local.LocalCommandRouter
import com.mstick4.torresai.wake.SpeechRecognizerWakeDetector
import com.mstick4.torresai.wake.VoskWakeWordDetector
import com.mstick4.torresai.wake.WakeWordDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AssistantState { IDLE, LISTENING, THINKING, SPEAKING, PAUSED, ERROR }

/**
 * 토레스 AI 핵심 서비스.
 * 1) 깨우기 단어("토레스") 또는 화면 위 마이크 버튼으로 호출
 * 2) 짧은 발화 녹음(WAV 16kHz) → Groq Whisper STT (실패/키 없음 시 Gemini로 대체)
 * 3) 0.1초 로컬 명령 라우터 → 매칭 시 즉시 실행(비용 없음)
 * 4) 매칭 안 되면 Gemini → JSON 액션 실행 → 한국어 TTS 답변
 */
class VoiceAssistantService : Service() {

    private lateinit var prefs: AppPrefs
    private lateinit var executor: ActionExecutor
    private var tts: TtsSpeaker? = null
    private var overlay: OverlayController? = null
    private var wakeDetector: WakeWordDetector? = null
    private var wakeEngineLabel: String = ""
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pipelineJob: Job? = null
    private var lastWakeAt = 0L
    private var speakingWatchdog: Runnable? = null

    @Volatile
    private var errorMessage: String? = null

    override fun onCreate() {
        super.onCreate()
        prefs = AppPrefs.get(this)
        executor = ActionExecutor(this)
        createChannel()
        tts = TtsSpeaker(context = this, prefs = prefs, onDone = { onTtsFinished() })
        overlay = OverlayController(
            context = this,
            onTap = { triggerListening() },
            onLongPress = { togglePause() }
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        if (action == ACTION_STOP) {
            stopEverything()
            stopSelf()
            return START_NOT_STICKY
        }
        val wasRunning = _running.value
        if (!ensureForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_PAUSE -> setPaused(true)
            ACTION_RESUME -> setPaused(false)
            ACTION_LISTEN -> triggerListening()
            ACTION_RELOAD -> applyConfiguration()
            else -> {
                if (!wasRunning) applyConfiguration() else updateNotification()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        pipelineJob?.cancel()
        stopWakeDetector()
        speakingWatchdog?.let { mainHandler.removeCallbacks(it) }
        speakingWatchdog = null
        tts?.release()
        overlay?.release()
        scope.cancel()
        _running.value = false
        super.onDestroy()
    }

    // ---------- 포그라운드/알림 ----------

    private fun ensureForeground(): Boolean {
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasMic) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(_state.value), type)
            _running.value = true
            true
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground 실패", t)
            false
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(CHANNEL_ID, "토레스 AI 상시 대기", NotificationManager.IMPORTANCE_LOW)
            channel.description = "음성 비서 대기 상태 표시"
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(state: AssistantState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VoiceAssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val statusText = "${stateLabel(state)} · 깨우기 '${prefs.wakeWord}' · $wakeEngineLabel"
        val error = errorMessage
        val bigText = if (error.isNullOrBlank()) statusText else "$statusText\n$error"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "중지", stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification() {
        if (!_running.value) return
        runCatching {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(_state.value))
        }
    }

    // ---------- 설정 적용 / 깨우기 엔진 ----------

    private fun applyConfiguration() {
        if (overlay?.canOverlay() == true) overlay?.show()
        pipelineJob?.cancel()
        pipelineJob = null
        speakingWatchdog?.let { mainHandler.removeCallbacks(it) }
        speakingWatchdog = null
        if (prefs.paused) {
            stopWakeDetector()
            setState(AssistantState.PAUSED)
            return
        }
        startWakeDetector()
        setState(AssistantState.IDLE)
    }

    private fun startWakeDetector() {
        stopWakeDetector()
        errorMessage = null
        val mode = prefs.wakeEngine
        if (mode == AppPrefs.ENGINE_BUTTON) {
            wakeEngineLabel = "버튼 전용"
            wakeDetector = null
            updateNotification()
            return
        }
        val useVosk = mode == AppPrefs.ENGINE_VOSK && VoskWakeWordDetector.findModelDir(this) != null
        if (mode == AppPrefs.ENGINE_VOSK && !useVosk) {
            errorMessage = "Vosk 모델이 없어 Android 음성인식 대기로 대체했습니다."
            wakeEngineLabel = "SpeechRecognizer 대기(대체)"
        } else {
            wakeEngineLabel = if (useVosk) "Vosk 오프라인" else "SpeechRecognizer 대기"
        }
        wakeDetector = if (useVosk) {
            VoskWakeWordDetector(
                context = this,
                prefs = prefs,
                onWake = { onWake() },
                onError = { message -> onVoskError(message) }
            )
        } else {
            SpeechRecognizerWakeDetector(
                context = this,
                prefs = prefs,
                onWake = { onWake() },
                onError = { message ->
                    errorMessage = message
                    updateNotification()
                }
            )
        }
        wakeDetector?.start()
        updateNotification()
    }

    private fun onVoskError(message: String) {
        Log.w(TAG, "Vosk 오류: $message")
        if (prefs.paused) return
        errorMessage = "Vosk 오류로 Android 음성인식 대기로 전환했습니다."
        stopWakeDetector()
        wakeEngineLabel = "SpeechRecognizer 대기(대체)"
        wakeDetector = SpeechRecognizerWakeDetector(
            context = this,
            prefs = prefs,
            onWake = { onWake() },
            onError = { msg ->
                errorMessage = msg
                updateNotification()
            }
        )
        wakeDetector?.start()
        updateNotification()
    }

    private fun stopWakeDetector() {
        val detector = wakeDetector
        wakeDetector = null
        runCatching { detector?.release() }
    }

    private fun onWake() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { onWake() }
            return
        }
        if (prefs.paused) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeAt < prefs.cooldownMs) return
        lastWakeAt = now
        triggerListening()
    }

    private fun triggerListening() {
        val current = _state.value
        if (current == AssistantState.LISTENING || current == AssistantState.THINKING) return
        lastWakeAt = SystemClock.elapsedRealtime()
        pipelineJob?.cancel()
        pipelineJob = scope.launch { runPipeline() }
    }

    // ---------- 메인 파이프라인 ----------

    private suspend fun runPipeline() {
        // 말하는 중 호출되면 바지인(즉시 중단)
        if (_state.value == AssistantState.SPEAKING) {
            setState(AssistantState.IDLE)
            tts?.stop()
            delay(200)
        }

        if (!WavAudioRecorder.hasPermission(this)) {
            errorMessage = "마이크 권한이 필요합니다. 설정에서 허용해 주세요."
            setState(AssistantState.ERROR)
            return
        }

        val hadWakeDetector = wakeDetector != null
        wakeDetector?.pause()
        // M-Stick 4에서 SpeechRecognizer/Vosk가 마이크 하드웨어를 완전히 놓을 때까지 600ms 대기
        // (버튼 전용 모드처럼 깨우기 감지기가 없을 때는 짧게만 대기)
        delay(if (hadWakeDetector) MIC_RELEASE_DELAY_MS else LISTEN_PRE_DELAY_MS)
        setState(AssistantState.LISTENING)
        playPromptBeep()
        // 삐 소리가 끝난 뒤 200ms 더 기다려, 삐 소리가 말소리로 오인되지 않게 함
        delay(BEEP_TONE_MS + BEEP_SETTLE_MS)

        val firstResult = recordOnce()
        val recordResult: WavAudioRecorder.RecordResult = if (firstResult is WavAudioRecorder.RecordResult.Failure) {
            // 마이크가 아직 다른 앱에 점유돼 있는 경우에만 1회 재시도 (진짜 무음일 때는 재시도하지 않음)
            Log.w(TAG, "마이크 녹음 실패 → 350ms 뒤 1회 재시도: ${firstResult.reason}")
            delay(RECORD_RETRY_DELAY_MS)
            if (prefs.paused) return
            recordOnce()
        } else {
            firstResult
        }
        val wav: ByteArray = when (recordResult) {
            is WavAudioRecorder.RecordResult.Audio -> recordResult.wav
            is WavAudioRecorder.RecordResult.Silence -> {
                speakOrFinish("다시 한 번 말씀해 주세요.")
                return
            }
            is WavAudioRecorder.RecordResult.Failure -> {
                Log.w(TAG, "마이크 녹음 실패(재시도 후): ${recordResult.reason}")
                speakOrFinish("마이크를 잡지 못했어요. 잠시 후 다시 불러 주세요.")
                return
            }
        }

        setState(AssistantState.THINKING)
        val stt = withContext(Dispatchers.IO) {
            try {
                Pair(transcribe(wav), null as String?)
            } catch (t: Throwable) {
                Log.e(TAG, "STT 실패", t)
                Pair("", t.message ?: "음성 인식에 실패했습니다.")
            }
        }
        val text = stt.first
        if (text.isBlank()) {
            speakOrFinish(stt.second ?: "잘 듣지 못했어요.")
            return
        }
        Log.d(TAG, "인식 결과: $text")
        errorMessage = null

        // 0.1초 로컬 라우터 (비용 없음)
        val local = LocalCommandRouter.route(text)
        if (local != null) {
            if (local.action == ActionData.ACTION_STOP) {
                tts?.stop()
                finishTurn()
                return
            }
            val outcome = executor.execute(local)
            val reply = if (!outcome.success && outcome.message.isNotBlank()) {
                outcome.message
            } else {
                local.reply.ifBlank { outcome.message }
            }
            if (prefs.localTts && reply.isNotBlank()) speakOrFinish(reply) else finishTurn()
            return
        }

        // 클라우드 AI (Gemini)
        val brain = withContext(Dispatchers.IO) {
            try {
                Pair(askBrain(text), null as String?)
            } catch (t: Throwable) {
                Log.e(TAG, "Gemini 요청 실패", t)
                Pair(null, t.message ?: "AI 요청에 실패했습니다.")
            }
        }
        val action = brain.first
        if (action == null) {
            speakOrFinish(brain.second ?: "AI 연결에 실패했습니다.")
            return
        }
        if (action.action == ActionData.ACTION_STOP) {
            tts?.stop()
            finishTurn()
            return
        }
        val outcome = executor.execute(action)
        val reply = if (!outcome.success && outcome.message.isNotBlank()) {
            outcome.message
        } else {
            action.reply.ifBlank { outcome.message }
        }
        if (reply.isNotBlank()) speakOrFinish(reply) else finishTurn()
    }

    private suspend fun recordOnce(): WavAudioRecorder.RecordResult = withContext(Dispatchers.IO) {
        WavAudioRecorder.recordUtterance(
            context = this@VoiceAssistantService,
            sensitivity = prefs.sensitivity,
            silenceTimeoutMs = prefs.silenceTimeoutMs
        )
    }

    private fun transcribe(wav: ByteArray): String {
        val groqKey = prefs.groqApiKey
        if (groqKey.isNotBlank()) {
            try {
                val text = GroqSttClient(groqKey).transcribe(wav, "ko")
                if (text.isNotBlank()) return text
            } catch (t: Throwable) {
                Log.w(TAG, "Groq STT 실패 → Gemini 대체 시도", t)
            }
        }
        val geminiKey = prefs.geminiApiKey
        if (geminiKey.isNotBlank()) {
            val text = GeminiBrainClient(geminiKey, prefs.geminiModel).transcribe(wav)
            if (text.isNotBlank()) return text
        }
        val message = if (groqKey.isBlank() && geminiKey.isBlank()) {
            "API 키가 없습니다. 설정에서 Groq 또는 Gemini 키를 입력해 주세요."
        } else {
            "음성 인식에 실패했습니다."
        }
        throw IllegalStateException(message)
    }

    private fun askBrain(text: String): ActionData {
        val geminiKey = prefs.geminiApiKey
        if (geminiKey.isBlank()) {
            throw IllegalStateException("Gemini API 키가 없습니다. 설정에서 입력해 주세요.")
        }
        return GeminiBrainClient(geminiKey, prefs.geminiModel).ask(text)
    }

    private fun speakOrFinish(text: String) {
        if (text.isBlank()) {
            finishTurn()
            return
        }
        setState(AssistantState.SPEAKING)
        tts?.speak(text, prefs.ttsSpeed)
        speakingWatchdog?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (_state.value == AssistantState.SPEAKING) finishTurn()
        }
        speakingWatchdog = runnable
        // Gemini TTS는 네트워크 왕복(최대 연결 5초 + 응답 10초)이 있으므로 감시 시간을 넓게 잡음
        val geminiTts = prefs.ttsEngine == AppPrefs.TTS_ENGINE_GEMINI && prefs.geminiApiKey.isNotBlank()
        val baseTimeoutMs = if (geminiTts) 9_000L else 2_500L
        val timeout = (baseTimeoutMs + text.length * 220L).coerceAtMost(30_000L)
        mainHandler.postDelayed(runnable, timeout)
    }

    private fun onTtsFinished() {
        if (_state.value == AssistantState.SPEAKING) {
            speakingWatchdog?.let { mainHandler.removeCallbacks(it) }
            speakingWatchdog = null
            finishTurn()
        }
    }

    private fun finishTurn() {
        speakingWatchdog?.let { mainHandler.removeCallbacks(it) }
        speakingWatchdog = null
        if (prefs.paused) {
            setState(AssistantState.PAUSED)
            return
        }
        setState(AssistantState.IDLE)
        if (_running.value) wakeDetector?.resume()
    }

    private fun playPromptBeep() {
        runCatching {
            val toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            mainHandler.postDelayed({ runCatching { toneGen.release() } }, 400)
        }
    }

    // ---------- 일시정지 / 종료 ----------

    private fun togglePause() {
        setPaused(!prefs.paused)
    }

    private fun setPaused(paused: Boolean) {
        prefs.paused = paused
        if (paused) {
            pipelineJob?.cancel()
            tts?.stop()
            stopWakeDetector()
            setState(AssistantState.PAUSED)
        } else {
            errorMessage = null
            startWakeDetector()
            setState(AssistantState.IDLE)
        }
        updateNotification()
    }

    private fun stopEverything() {
        pipelineJob?.cancel()
        speakingWatchdog?.let { mainHandler.removeCallbacks(it) }
        speakingWatchdog = null
        stopWakeDetector()
        tts?.stop()
        _state.value = AssistantState.IDLE
        overlay?.updateState(AssistantState.IDLE)
        _running.value = false
    }

    private fun setState(newState: AssistantState) {
        _state.value = newState
        overlay?.updateState(newState)
        updateNotification()
    }

    companion object {
        private const val TAG = "TorresVoiceService"
        const val CHANNEL_ID = "torres_ai_service"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.mstick4.torresai.action.START"
        const val ACTION_STOP = "com.mstick4.torresai.action.STOP"
        const val ACTION_PAUSE = "com.mstick4.torresai.action.PAUSE"
        const val ACTION_RESUME = "com.mstick4.torresai.action.RESUME"
        const val ACTION_LISTEN = "com.mstick4.torresai.action.LISTEN"
        const val ACTION_RELOAD = "com.mstick4.torresai.action.RELOAD"

        private const val MIC_RELEASE_DELAY_MS = 600L
        private const val LISTEN_PRE_DELAY_MS = 150L
        private const val BEEP_TONE_MS = 120L
        private const val BEEP_SETTLE_MS = 200L
        private const val RECORD_RETRY_DELAY_MS = 350L

        private val _state = MutableStateFlow(AssistantState.IDLE)
        val state: StateFlow<AssistantState> = _state.asStateFlow()

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun stateLabel(state: AssistantState): String = when (state) {
            AssistantState.IDLE -> "대기 중"
            AssistantState.LISTENING -> "듣는 중"
            AssistantState.THINKING -> "생각 중"
            AssistantState.SPEAKING -> "말하는 중"
            AssistantState.PAUSED -> "일시정지"
            AssistantState.ERROR -> "오류"
        }
    }
}
