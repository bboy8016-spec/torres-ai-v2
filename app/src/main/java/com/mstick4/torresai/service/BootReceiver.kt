package com.mstick4.torresai.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.mstick4.torresai.data.AppPrefs

/**
 * 부팅 완료 시 자동 시작(설정에서 끌 수 있음).
 * Android 14+는 부팅 직후 마이크 타입 포그라운드 서비스 시작을 제한하므로 실패해도 조용히 넘어갑니다.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = AppPrefs.get(context)
        if (!prefs.autoStart || prefs.paused) return
        val launch = Intent(context, VoiceAssistantService::class.java)
            .setAction(VoiceAssistantService.ACTION_START)
        try {
            ContextCompat.startForegroundService(context, launch)
        } catch (t: Throwable) {
            Log.w("TorresBoot", "부팅 후 자동 시작 실패(Android 14+ 제한 가능): ${t.message}")
        }
    }
}
