package com.mstick4.torresai.service

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import com.mstick4.torresai.data.ActionData
import com.mstick4.torresai.local.AppLauncher
import com.mstick4.torresai.nav.NavLauncher
import kotlin.math.roundToInt

/**
 * 화이트리스트에 포함된 ActionData를 실제 기기 동작으로 실행합니다.
 * 반드시 메인 스레드에서 호출하세요.
 */
class ActionExecutor(private val context: Context) {

    data class Outcome(val success: Boolean, val message: String)

    private val audioManager: AudioManager
        get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun execute(action: ActionData): Outcome {
        return when (action.action) {
            ActionData.ACTION_OPEN_APP -> launchApp(action.target)
            ActionData.ACTION_NAVIGATE -> navigate(action.target, action.text)
            ActionData.ACTION_VOLUME_UP -> adjustVolume(AudioManager.ADJUST_RAISE, "볼륨을 올렸습니다.")
            ActionData.ACTION_VOLUME_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER, "볼륨을 내렸습니다.")
            ActionData.ACTION_VOLUME_MAX -> setVolumePercent(100, "볼륨을 최대로 했습니다.")
            ActionData.ACTION_VOLUME_MIN -> setVolumePercent(0, "볼륨을 최소로 했습니다.")
            ActionData.ACTION_VOLUME_SET -> {
                val percent = action.target.toIntOrNull() ?: 50
                setVolumePercent(percent, "볼륨을 ${percent}%로 설정했습니다.")
            }
            ActionData.ACTION_MUTE -> adjustVolume(AudioManager.ADJUST_MUTE, "음소거했습니다.")
            ActionData.ACTION_UNMUTE -> adjustVolume(AudioManager.ADJUST_UNMUTE, "음소거를 해제했습니다.")
            ActionData.ACTION_MEDIA_PLAY -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY, "재생합니다.")
            ActionData.ACTION_MEDIA_PAUSE -> mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "일시정지했습니다.")
            ActionData.ACTION_MEDIA_NEXT -> mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, "다음 곡으로 넘겼습니다.")
            ActionData.ACTION_MEDIA_PREV -> mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "이전 곡으로 돌렸습니다.")
            ActionData.ACTION_HOME -> accessibilityAction("홈으로 이동했습니다.") { it.goHome() }
            ActionData.ACTION_BACK -> accessibilityAction("뒤로 이동했습니다.") { it.goBack() }
            ActionData.ACTION_RECENTS -> accessibilityAction("최근 앱을 열었습니다.") { it.openRecents() }
            ActionData.ACTION_NOTIFICATIONS -> accessibilityAction("알림을 열었습니다.") { it.openNotifications() }
            ActionData.ACTION_SPLIT_SCREEN -> accessibilityAction("화면을 분할했습니다.") { it.toggleSplitScreen() }
            ActionData.ACTION_SCROLL_DOWN -> accessibilityAction("아래로 스크롤했습니다.") { it.scrollContent(true) }
            ActionData.ACTION_SCROLL_UP -> accessibilityAction("위로 스크롤했습니다.") { it.scrollContent(false) }
            ActionData.ACTION_TAP_TEXT -> tapText(action.target)
            ActionData.ACTION_STOP -> Outcome(true, "")
            ActionData.ACTION_ANSWER, ActionData.ACTION_NONE -> Outcome(true, action.reply)
            else -> Outcome(true, action.reply)
        }
    }

    private fun launchApp(target: String): Outcome {
        val (ok, message) = AppLauncher.launchByTarget(context, target)
        return Outcome(ok, message)
    }

    /** target = 목적지 이름/주소, preferredAppText = 발화에서 지정한 내비 앱(비어 있으면 설정의 기본 앱) */
    private fun navigate(target: String, preferredAppText: String): Outcome {
        val result = NavLauncher.launchByQuery(context, target, preferredAppText)
        return Outcome(result.launched, result.message)
    }

    private fun adjustVolume(direction: Int, message: String): Outcome {
        return try {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            Outcome(true, message)
        } catch (t: Throwable) {
            try {
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                val next = if (direction == AudioManager.ADJUST_RAISE) {
                    (current + 1).coerceAtMost(max)
                } else {
                    (current - 1).coerceAtLeast(0)
                }
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                Outcome(true, message)
            } catch (t2: Throwable) {
                Outcome(false, "볼륨을 조절하지 못했습니다.")
            }
        }
    }

    private fun setVolumePercent(percent: Int, message: String): Outcome {
        return try {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val value = (max * (percent.coerceIn(0, 100) / 100.0)).roundToInt().coerceIn(0, max)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, value, AudioManager.FLAG_SHOW_UI)
            Outcome(true, message)
        } catch (t: Throwable) {
            Outcome(false, "볼륨을 설정하지 못했습니다.")
        }
    }

    private fun mediaKey(keyCode: Int, message: String): Outcome {
        return try {
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            Outcome(true, message)
        } catch (t: Throwable) {
            Outcome(false, "미디어 키를 보내지 못했습니다.")
        }
    }

    private fun accessibilityAction(successMessage: String, block: (TorresAccessibilityService) -> Boolean): Outcome {
        val service = TorresAccessibilityService.instance
        if (service == null) {
            val message = if (TorresAccessibilityService.isEnabled(context)) {
                "접근성 서비스에 연결 중입니다. 잠시 후 다시 시도해 주세요."
            } else {
                "접근성 서비스가 꺼져 있습니다. 설정에서 켜 주세요."
            }
            return Outcome(false, message)
        }
        return try {
            if (block(service)) Outcome(true, successMessage) else Outcome(false, "화면 제어에 실패했습니다.")
        } catch (t: Throwable) {
            Outcome(false, "화면 제어 중 오류가 발생했습니다.")
        }
    }

    private fun tapText(target: String): Outcome {
        if (target.isBlank()) return Outcome(false, "누를 글자가 없습니다.")
        val service = TorresAccessibilityService.instance
            ?: return Outcome(false, "접근성 서비스가 꺼져 있습니다.")
        return try {
            if (service.tapText(target)) {
                Outcome(true, "'$target'을(를) 눌렀습니다.")
            } else {
                Outcome(false, "화면에서 '$target'을(를) 찾지 못했습니다.")
            }
        } catch (t: Throwable) {
            Outcome(false, "탭에 실패했습니다.")
        }
    }
}
