package com.mstick4.torresai.wake

/**
 * 깨우기 단어 감지 엔진 공통 인터페이스.
 * 구현체: VoskWakeWordDetector(오프라인), SpeechRecognizerWakeDetector(Android 음성인식 대체)
 */
interface WakeWordDetector {
    /** 깨우기 대기 시작 */
    fun start()

    /** 어시스턴트가 마이크를 써야 하는 동안 마이크 해제/인식 중지 */
    fun pause()

    /** 처리 완료 후 다시 깨우기 대기 */
    fun resume()

    /** 완전 종료 및 자원 해제 */
    fun release()
}
