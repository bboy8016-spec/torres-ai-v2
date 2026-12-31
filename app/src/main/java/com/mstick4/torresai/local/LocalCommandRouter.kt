package com.mstick4.torresai.local

import com.mstick4.torresai.data.ActionData
import com.mstick4.torresai.util.TextUtil

/**
 * 0.1초 로컬 명령 라우터 (API 호출 비용 없음, 즉시 실행).
 * - 앱 실행, 볼륨/음소거, 미디어 키, 홈/뒤로/최근앱/알림/분할화면/스크롤, 길안내
 * - 매칭되지 않으면 null을 반환해 클라우드 AI(Gemini) 파이프라인으로 넘깁니다.
 */
object LocalCommandRouter {

    private val NAV_REGEX = Regex(
        "^(.+?)(?:으로|로)?(?:길안내해줘|길안내해|길안내|길찾아줘|길찾아|길찾기|안내해줘|안내해|안내시켜줘|내비켜줘|내비해줘|가줘|가자)$"
    )

    private val STOP_WORDS = setOf(
        "멈춰", "그만", "그만해", "조용히", "조용히해", "조용히해줘", "스탑", "정지", "쉿"
    )

    fun route(rawText: String): ActionData? {
        val text = TextUtil.compact(rawText)
        if (text.isEmpty()) return null

        // 0) 말하는 중이면 멈춤
        if (text in STOP_WORDS) return ActionData(ActionData.ACTION_STOP)

        // 1) 볼륨/음소거
        if (containsAny(text, "음소거해제", "음소거풀", "무음해제", "무음풀")) {
            return ActionData(ActionData.ACTION_UNMUTE, reply = "음소거를 해제했습니다.")
        }
        if (hasVolumeWord(text) && text.contains("최대")) {
            return ActionData(ActionData.ACTION_VOLUME_MAX, reply = "볼륨을 최대로 했습니다.")
        }
        if (hasVolumeWord(text) && text.contains("최소")) {
            return ActionData(ActionData.ACTION_VOLUME_MIN, reply = "볼륨을 최소로 했습니다.")
        }
        if (text.contains("볼륨업") || containsAny(
                text, "볼륨올", "볼륨높", "볼륨키", "소리올", "소리높", "소리키", "소리좀",
                "음량올", "음량높", "음량키"
            )
        ) {
            return ActionData(ActionData.ACTION_VOLUME_UP, reply = "볼륨을 올렸습니다.")
        }
        if (text.contains("볼륨다운") || containsAny(
                text, "볼륨내", "볼륨줄", "볼륨낮", "소리줄", "소리내", "소리작",
                "음량줄", "음량내", "음량작"
            )
        ) {
            return ActionData(ActionData.ACTION_VOLUME_DOWN, reply = "볼륨을 내렸습니다.")
        }
        if (text.contains("음소거") || text.contains("무음")) {
            return ActionData(ActionData.ACTION_MUTE, reply = "음소거했습니다.")
        }

        // 2) 미디어 제어
        if (containsAny(text, "다음곡", "다음노래", "넥스트", "다음트랙")) {
            return ActionData(ActionData.ACTION_MEDIA_NEXT, reply = "다음 곡으로 넘겼습니다.")
        }
        if (containsAny(text, "이전곡", "이전노래", "이전트랙", "앞곡")) {
            return ActionData(ActionData.ACTION_MEDIA_PREV, reply = "이전 곡으로 돌렸습니다.")
        }
        if (containsAny(
                text, "일시정지", "일시멈춤", "재생멈춰", "노래멈춰", "음악멈춰",
                "재생정지", "멈춰줘", "정지해줘"
            )
        ) {
            return ActionData(ActionData.ACTION_MEDIA_PAUSE, reply = "일시정지했습니다.")
        }
        if (text.contains("재생") || containsAny(text, "노래틀어", "음악틀어")) {
            return ActionData(ActionData.ACTION_MEDIA_PLAY, reply = "재생합니다.")
        }

        // 3) 화면/시스템 제어
        if (containsAny(text, "분할화면", "화면분할", "분할모드", "화면나눠")) {
            return ActionData(ActionData.ACTION_SPLIT_SCREEN, reply = "화면을 분할합니다.")
        }
        if (containsAny(text, "홈으로", "홈화면", "홈가줘") || text == "홈") {
            return ActionData(ActionData.ACTION_HOME, reply = "홈으로 갑니다.")
        }
        if (containsAny(text, "최근앱", "최근사용앱", "앱목록")) {
            return ActionData(ActionData.ACTION_RECENTS, reply = "최근 앱 목록을 엽니다.")
        }
        if (containsAny(text, "알림창", "알림열", "알림보", "알림패널", "알림화면")) {
            return ActionData(ActionData.ACTION_NOTIFICATIONS, reply = "알림을 엽니다.")
        }
        if (text.contains("뒤로")) {
            return ActionData(ActionData.ACTION_BACK, reply = "뒤로 갑니다.")
        }
        if (text.contains("스크롤")) {
            if (containsAny(text, "올", "위", "업")) {
                return ActionData(ActionData.ACTION_SCROLL_UP, reply = "위로 스크롤합니다.")
            }
            if (containsAny(text, "내", "아래", "다운")) {
                return ActionData(ActionData.ACTION_SCROLL_DOWN, reply = "아래로 스크롤합니다.")
            }
        }

        // 4) 길안내 ("청주시청으로 가줘", "카카오내비로 청주시청 가줘")
        tryNavigate(rawText)?.let { return it }

        // 5) 앱 실행 ("카카오내비 켜줘", "유튜브 뮤직 틀어줘", "설정 열어")
        val app = AppLauncher.findByAliasInText(text)
        if (app != null) {
            val aliasHit = app.aliases.any { text.contains(TextUtil.compact(it)) }
            val hasVerb = containsAny(text, "켜", "열어", "실행", "틀어", "띄워", "시작", "호출")
            val exactCall = app.aliases.any { TextUtil.compact(it) == text }
            if (aliasHit && (hasVerb || exactCall)) {
                return ActionData(ActionData.ACTION_OPEN_APP, target = app.name, reply = "${app.name}을(를) 실행합니다.")
            }
        }

        return null
    }

    private fun tryNavigate(rawText: String): ActionData? {
        val compactText = TextUtil.compact(rawText)
        if (NAV_REGEX.matchEntire(compactText) == null) return null

        // 주소의 띄어쓰기를 살리기 위해 원문(rawText)에서 목적지를 잘라냅니다.
        var raw = rawText.trim().trimEnd('.', '!', '?', '~', ' ', '。')

        // 1) 끝의 명령구 제거 ("...가줘", "...길안내해줘")
        val suffix = NAV_SUFFIXES.firstOrNull { TextUtil.compact(raw).endsWith(it) } ?: return null
        var cut = 0
        var idx = raw.length - 1
        while (idx >= 0 && cut < suffix.length) {
            if (!raw[idx].isWhitespace()) cut++
            idx--
        }
        raw = raw.substring(0, idx + 1).trimEnd()

        // 2) 끝의 조사 "으로/로" 제거
        raw = raw.removeSuffix("으로").removeSuffix("로").trimEnd()

        // 3) 앞부분의 내비 앱 지정 추출 ("티맵으로 ...", "카카오내비로 ...")
        var preferredApp = ""
        val rawNoSpace = raw.replace(" ", "")
        for ((prefix, appName) in NAV_APP_PREFIXES) {
            if (rawNoSpace.startsWith(prefix)) {
                preferredApp = appName
                var count = 0
                var i = 0
                while (i < raw.length && count < prefix.length) {
                    if (!raw[i].isWhitespace()) count++
                    i++
                }
                raw = raw.substring(i).trimStart()
                raw = raw.removePrefix("으로").removePrefix("로").trimStart()
                break
            }
        }

        val dest = raw.trim()
        val compactDest = TextUtil.compact(dest)
        if (compactDest.length < 2 || compactDest.length > 40) return null
        if (compactDest in IGNORED_DESTINATIONS) return null
        val appLabel = if (preferredApp.isEmpty()) "" else " ($preferredApp)"
        return ActionData(
            action = ActionData.ACTION_NAVIGATE,
            target = dest,
            text = preferredApp,
            reply = "$dest 길안내를 시작합니다.$appLabel"
        )
    }

    private fun hasVolumeWord(text: String): Boolean = containsAny(text, "볼륨", "소리", "음량")

    private fun containsAny(text: String, vararg keys: String): Boolean =
        keys.any { text.contains(it) }

    private val IGNORED_DESTINATIONS = setOf("여기", "이쪽", "저기", "그쪽", "우리집", "집에")

    /** 긴 접미어 우선 */
    private val NAV_SUFFIXES = listOf(
        "길안내해줘", "안내시켜줘", "안내해줘", "내비켜줘", "내비해줘",
        "길안내해", "길안내", "길찾아줘", "길찾아", "길찾기", "안내해", "가줘", "가자"
    )

    /** 긴 접두어 우선 */
    private val NAV_APP_PREFIXES = listOf(
        "카카오내비게이션" to "카카오내비",
        "카카오네비게이션" to "카카오내비",
        "카카오내비" to "카카오내비",
        "카카오네비" to "카카오내비",
        "네이버지도" to "네이버지도",
        "네이버맵" to "네이버지도",
        "티맵" to "티맵",
        "tmap" to "티맵",
        "t맵" to "티맵"
    )
}
