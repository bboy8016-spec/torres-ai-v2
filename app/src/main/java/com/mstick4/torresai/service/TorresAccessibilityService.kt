package com.mstick4.torresai.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 음성 명령으로 홈/뒤로/최근앱/알림/화면분할/스크롤/화면 글자 누르기를 수행하는 접근성 서비스.
 * 화면 내용은 읽어서 명령 대상 노드를 찾는 데만 사용하며 외부로 전송하지 않습니다.
 */
class TorresAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    fun goHome(): Boolean = performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)

    fun goBack(): Boolean = performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)

    fun openRecents(): Boolean = performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)

    fun openNotifications(): Boolean = performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)

    fun toggleSplitScreen(): Boolean = performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)

    /** down = true 이면 아래쪽 콘텐츠로 스크롤 */
    fun scrollContent(down: Boolean): Boolean {
        val root = rootInActiveWindow
        if (root != null) {
            val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (root.performAction(action)) return true
        }
        return swipe(down)
    }

    private fun swipe(down: Boolean): Boolean {
        val dm = resources.displayMetrics
        if (dm.widthPixels <= 0 || dm.heightPixels <= 0) return false
        val cx = dm.widthPixels / 2f
        val path = Path()
        if (down) {
            // 손가락을 위로 밀면 화면은 아래로 스크롤됨
            path.moveTo(cx, dm.heightPixels * 0.75f)
            path.lineTo(cx, dm.heightPixels * 0.25f)
        } else {
            path.moveTo(cx, dm.heightPixels * 0.25f)
            path.lineTo(cx, dm.heightPixels * 0.75f)
        }
        return try {
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
                .build()
            dispatchGesture(gesture, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "swipe 실패", t)
            false
        }
    }

    /** 화면에 보이는 글자(text 또는 contentDescription)를 찾아 클릭 */
    fun tapText(target: String): Boolean {
        val wanted = target.trim().lowercase()
        if (wanted.isEmpty()) return false
        val root = rootInActiveWindow ?: return false
        val node = findNodeByText(root, wanted, 0) ?: return false
        val clickable = findClickableAncestor(node)
        if (clickable != null) {
            return clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.width() > 0 && bounds.height() > 0) {
            return try {
                val path = Path()
                path.moveTo(bounds.exactCenterX(), bounds.exactCenterY())
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
                    .build()
                dispatchGesture(gesture, null, null)
            } catch (t: Throwable) {
                Log.w(TAG, "탭 제스처 실패", t)
                false
            }
        }
        return false
    }

    private fun findNodeByText(node: AccessibilityNodeInfo?, wanted: String, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 30) return null
        val text = node.text?.toString()?.lowercase() ?: ""
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        if (text.contains(wanted) || desc.contains(wanted)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNodeByText(child, wanted, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var current = node
        var hops = 0
        while (current != null && hops < 6) {
            if (current.isClickable) return current
            current = current.parent
            hops++
        }
        return null
    }

    companion object {
        private const val TAG = "TorresAccessibility"

        @Volatile
        var instance: TorresAccessibilityService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val expected = ComponentName(context, TorresAccessibilityService::class.java)
            return enabledServices.split(':').any { entry ->
                val cn = ComponentName.unflattenFromString(entry.trim())
                cn != null && cn.packageName == expected.packageName && cn.className == expected.className
            }
        }
    }
}
