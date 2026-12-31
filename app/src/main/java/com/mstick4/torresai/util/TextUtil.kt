package com.mstick4.torresai.util

/** 한국어 음성 명령 매칭용 텍스트 유틸 */
object TextUtil {

    /** 공백/문장부호를 제거하고 소문자로 정규화합니다. (한글·영문·숫자만 유지) */
    fun compact(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.lowercase()) {
            if (ch.isLetterOrDigit()) sb.append(ch)
        }
        return sb.toString()
    }

    /** 한글 음절을 초성/중성/종성 자모로 분해합니다. (발음 차이를 흡수하는 퍼지 매칭용) */
    fun hangulToJamo(text: String): String {
        val sb = StringBuilder(text.length * 3)
        for (ch in text) {
            val code = ch.code
            if (code in HANGUL_START..HANGUL_END) {
                val offset = code - HANGUL_START
                val initial = offset / (21 * 28)
                val medial = (offset % (21 * 28)) / 28
                val final = offset % 28
                sb.append(JAMO_INITIAL[initial])
                sb.append(JAMO_MEDIAL[medial])
                if (final > 0) sb.append(JAMO_FINAL[final - 1])
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** 편집 거리(레벤슈타인) 계산 */
    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[b.length]
    }

    private const val HANGUL_START = 0xAC00
    private const val HANGUL_END = 0xD7A3

    private const val JAMO_INITIAL = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private const val JAMO_MEDIAL = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    private const val JAMO_FINAL = "ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"
}
