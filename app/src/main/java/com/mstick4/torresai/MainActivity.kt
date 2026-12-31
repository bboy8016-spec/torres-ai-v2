package com.mstick4.torresai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.mstick4.torresai.data.AppPrefs
import com.mstick4.torresai.databinding.ActivityMainBinding
import com.mstick4.torresai.service.TorresAccessibilityService
import com.mstick4.torresai.service.VoiceAssistantService
import com.mstick4.torresai.wake.VoskWakeWordDetector
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: AppPrefs

    private val requestMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startAssistantService()
        } else {
            Toast.makeText(this, "마이크 권한이 필요합니다.", Toast.LENGTH_SHORT).show()
        }
        refreshUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = AppPrefs.get(this)

        binding.btnStart.setOnClickListener { ensureMicThenStart() }
        binding.btnStop.setOnClickListener {
            if (VoiceAssistantService.running.value) {
                startService(Intent(this, VoiceAssistantService::class.java).setAction(VoiceAssistantService.ACTION_STOP))
            } else {
                Toast.makeText(this, "서비스가 이미 중지되어 있습니다.", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnListen.setOnClickListener { requestInstantListen() }
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.btnPerms.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    VoiceAssistantService.running.collect { running ->
                        binding.tvServiceStatus.text = if (running) "서비스 실행 중" else "서비스 중지됨"
                        binding.tvServiceStatus.setTextColor(
                            ContextCompat.getColor(this@MainActivity, if (running) R.color.accent_green else R.color.accent_amber)
                        )
                        binding.btnStart.isEnabled = !running
                        binding.btnStop.isEnabled = running
                    }
                }
                launch {
                    VoiceAssistantService.state.collect { state ->
                        binding.tvStateStatus.text = "상태: ${VoiceAssistantService.stateLabel(state)}"
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        binding.tvWakeSummary.text = "깨우기 단어: '${prefs.wakeWord}' (별칭: ${prefs.wakeAliasList.joinToString(", ")})"

        val engine = when (prefs.wakeEngine) {
            AppPrefs.ENGINE_VOSK -> {
                if (VoskWakeWordDetector.findModelDir(this) != null) {
                    "Vosk 오프라인 (모델 있음)"
                } else {
                    "Vosk 설정됨 · 모델 없음 → SpeechRecognizer 대체"
                }
            }
            AppPrefs.ENGINE_SPEECH -> "SpeechRecognizer 대기"
            else -> "버튼 전용"
        }
        binding.tvEngineSummary.text = "깨우기 엔진: $engine"

        val groqState = if (prefs.groqApiKey.isBlank()) "미설정" else "설정됨"
        val geminiState = if (prefs.geminiApiKey.isBlank()) "미설정" else "설정됨"
        val navLabel = com.mstick4.torresai.nav.NavLauncher.labelOf(prefs.defaultNavApp)
        val ttsSummary = if (prefs.ttsEngine == AppPrefs.TTS_ENGINE_ANDROID) {
            "Android 기본 TTS"
        } else if (prefs.geminiApiKey.isBlank()) {
            "Gemini ${prefs.geminiVoice} (키 없음 → Android 대체)"
        } else {
            "Gemini ${prefs.geminiVoice}"
        }
        binding.tvKeySummary.text =
            "Groq 키: $groqState · Gemini 키: $geminiState · 모델: ${prefs.geminiModel} · 목소리: $ttsSummary · 기본 내비: $navLabel"

        binding.tvPermSummary.text = buildPermissionSummary()
        binding.tvPauseSummary.text = if (prefs.paused) "호출 대기: 일시정지됨 (설정에서 재개)" else "호출 대기: 켜짐"
    }

    private fun buildPermissionSummary(): String {
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val overlay = Settings.canDrawOverlays(this)
        val access = TorresAccessibilityService.isEnabled(this)
        fun mark(ok: Boolean) = if (ok) "✓" else "✗"
        return "권한 · 마이크 ${mark(mic)} · 화면 위 버튼 ${mark(overlay)} · 접근성 ${mark(access)}"
    }

    private fun ensureMicThenStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startAssistantService()
        } else {
            requestMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startAssistantService() {
        val intent = Intent(this, VoiceAssistantService::class.java)
            .setAction(VoiceAssistantService.ACTION_START)
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (t: Throwable) {
            Toast.makeText(this, "서비스를 시작하지 못했습니다: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun requestInstantListen() {
        if (!VoiceAssistantService.running.value) {
            ensureMicThenStart()
            Toast.makeText(this, "서비스를 먼저 시작합니다.", Toast.LENGTH_SHORT).show()
            return
        }
        startService(
            Intent(this, VoiceAssistantService::class.java).setAction(VoiceAssistantService.ACTION_LISTEN)
        )
    }
}
