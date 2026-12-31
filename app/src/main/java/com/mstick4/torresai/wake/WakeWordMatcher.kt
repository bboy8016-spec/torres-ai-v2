package com.mstick4.torresai.wake

import com.mstick4.torresai.util.TextUtil

/**
 * 깨우기 단어 매칭기.
 * - 기본: 공백/문장부호 제거 후 부분 문자열 포함 여부
 * - 감도(sensitivity)가 높아지면 음절 1글자 치환, 자모 단위 오차까지 허용
 */
object WakeWordMatcher {

    fun matches(transcript: String, wakeWord: String, aliases: List<String>, sensitivity: Int): Boolean {
        val norm = TextUtil.compact(transcript)
        if (norm.isEmpty()) return false

        val candidates = (listOf(wakeWord) + aliases)
            .map { TextUtil.compact(it) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (candidates.isEmpty()) return false

        for (c in candidates) {
            if (norm.contains(c)) return true
        }

        val syllableDist = if (sensitivity >= 75) 1 else 0
        val jamoDist = when {
            sensitivity >= 85 -> 2
            sensitivity >= 30 -> 1
            else -> 0
        }

        if (syllableDist > 0) {
            for (c in candidates) {
                if (containsFuzzy(norm, c, syllableDist, 0)) return true
            }
        }
        if (jamoDist > 0) {
            val normJamo = TextUtil.hangulToJamo(norm)
            for (c in candidates) {
                val candidateJamo = TextUtil.hangulToJamo(c)
                if (containsFuzzy(normJamo, candidateJamo, jamoDist, 1)) return true
            }
        }
        return false
    }

    private fun containsFuzzy(text: String, pattern: String, maxDist: Int, lengthSlack: Int): Boolean {
        if (pattern.isEmpty() || text.isEmpty()) return false
        val minLen = maxOf(1, pattern.length - lengthSlack)
        val maxLen = pattern.length + lengthSlack
        for (len in minLen..maxLen) {
            if (len > text.length) break
            for (start in 0..(text.length - len)) {
                val window = text.substring(start, start + len)
                if (TextUtil.levenshtein(window, pattern) <= maxDist) return true
            }
        }
        return false
    }
}
