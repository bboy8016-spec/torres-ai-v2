package com.mstick4.torresai.data

import org.json.JSONObject

/**
 * 음성 명령 하나를 나타내는 구조화된 액션.
 * Gemini가 반환하는 JSON 스키마: {"action":"...", "target":"...", "text":"...", "reply":"..."}
 */
data class ActionData(
    val action: String,
    val target: String = "",
    val text: String = "",
    val reply: String = ""
) {
    companion object {
        const val ACTION_OPEN_APP = "open_app"
        const val ACTION_NAVIGATE = "navigate"
        const val ACTION_VOLUME_UP = "volume_up"
        const val ACTION_VOLUME_DOWN = "volume_down"
        const val ACTION_VOLUME_MAX = "volume_max"
        const val ACTION_VOLUME_MIN = "volume_min"
        const val ACTION_VOLUME_SET = "volume_set"
        const val ACTION_MUTE = "mute"
        const val ACTION_UNMUTE = "unmute"
        const val ACTION_MEDIA_PLAY = "media_play"
        const val ACTION_MEDIA_PAUSE = "media_pause"
        const val ACTION_MEDIA_NEXT = "media_next"
        const val ACTION_MEDIA_PREV = "media_prev"
        const val ACTION_HOME = "home"
        const val ACTION_BACK = "back"
        const val ACTION_RECENTS = "recents"
        const val ACTION_NOTIFICATIONS = "notifications"
        const val ACTION_SPLIT_SCREEN = "split_screen"
        const val ACTION_SCROLL_UP = "scroll_up"
        const val ACTION_SCROLL_DOWN = "scroll_down"
        const val ACTION_TAP_TEXT = "tap_text"
        const val ACTION_ANSWER = "answer"
        const val ACTION_NONE = "none"
        const val ACTION_STOP = "stop"

        /** AI가 반환해도 실행을 허용하는 액션 화이트리스트 */
        val WHITELIST: Set<String> = setOf(
            ACTION_OPEN_APP,
            ACTION_NAVIGATE,
            ACTION_VOLUME_UP,
            ACTION_VOLUME_DOWN,
            ACTION_VOLUME_MAX,
            ACTION_VOLUME_MIN,
            ACTION_VOLUME_SET,
            ACTION_MUTE,
            ACTION_UNMUTE,
            ACTION_MEDIA_PLAY,
            ACTION_MEDIA_PAUSE,
            ACTION_MEDIA_NEXT,
            ACTION_MEDIA_PREV,
            ACTION_HOME,
            ACTION_BACK,
            ACTION_RECENTS,
            ACTION_NOTIFICATIONS,
            ACTION_SPLIT_SCREEN,
            ACTION_SCROLL_UP,
            ACTION_SCROLL_DOWN,
            ACTION_TAP_TEXT,
            ACTION_ANSWER,
            ACTION_NONE,
            ACTION_STOP
        )

        /**
         * Gemini 응답 텍스트에서 JSON 객체를 추출해 ActionData로 변환.
         * JSON이 아니거나 화이트리스트 밖의 action이면 "answer"로 안전하게 처리합니다.
         */
        fun parse(raw: String): ActionData? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            if (start < 0 || end <= start) {
                return ActionData(action = ACTION_ANSWER, reply = trimmed.take(120))
            }
            val jsonPart = trimmed.substring(start, end + 1)
            return try {
                val obj = JSONObject(jsonPart)
                val parsedAction = obj.optString("action", ACTION_ANSWER).trim().lowercase()
                val safeAction = if (WHITELIST.contains(parsedAction)) parsedAction else ACTION_ANSWER
                ActionData(
                    action = safeAction,
                    target = obj.optString("target", "").trim(),
                    text = obj.optString("text", "").trim(),
                    reply = obj.optString("reply", "").trim()
                )
            } catch (t: Throwable) {
                ActionData(action = ACTION_ANSWER, reply = trimmed.take(120))
            }
        }
    }
}
