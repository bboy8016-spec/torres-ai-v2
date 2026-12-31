package com.mstick4.torresai.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * 한 번의 짧은 발화를 WAV(16kHz mono 16-bit PCM)로 녹음합니다.
 *
 * v2 개선점(차량 실내 소음 대응):
 * - 녹음 첫 300ms(100ms 프레임 3개)를 샘플링해 주행 중 실내 소음 바닥(noiseRms)을 측정
 * - 말 시작 문턱값 = maxOf(기본문턱 * 0.65, noiseRms * 2.2)  → 작은 말소리도 잡고, 도로 소음은 무시
 * - 말 끝 침묵 문턱값 = maxOf(기본문턱 * 0.45, noiseRms * 1.45) → 시끄러운 도로에서도 녹음이 10초까지 열려 있지 않음
 * - 문턱값은 상·하한으로 제한(clamp)해 너무 둔감하거나 너무 예민해지지 않게 함
 * - 결과를 [RecordResult]로 돌려 무음(정상 동작)과 마이크 초기화/읽기 실패를 구분
 */
object WavAudioRecorder {

    private const val TAG = "TorresRecorder"
    const val SAMPLE_RATE = 16000
    private const val FRAME_SAMPLES = 1600 // 100ms @ 16kHz
    private const val NOISE_FRAMES = 3 // 300ms 소음 바닥 샘플링

    /** 녹음 결과. 무음과 마이크 장애를 구분하기 위해 사용합니다. */
    sealed class RecordResult {
        class Audio(val wav: ByteArray) : RecordResult()
        object Silence : RecordResult()
        class Failure(val reason: String) : RecordResult()
    }

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun recordUtterance(
        context: Context,
        sensitivity: Int,
        silenceTimeoutMs: Int,
        startTimeoutMs: Int = 4000,
        maxDurationMs: Int = 10000,
        minSpeechMs: Int = 350
    ): RecordResult {
        if (!hasPermission(context)) {
            Log.w(TAG, "RECORD_AUDIO 권한이 없어 녹음을 시작할 수 없습니다.")
            return RecordResult.Failure("RECORD_AUDIO 권한 없음")
        }

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            Log.e(TAG, "AudioRecord 버퍼 크기 계산 실패 minBuf=$minBuf")
            return RecordResult.Failure("AudioRecord 버퍼 크기 계산 실패($minBuf)")
        }
        val bufferSize = maxOf(minBuf, FRAME_SAMPLES * 2 * 4)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (t: Throwable) {
            Log.e(TAG, "AudioRecord 생성 실패", t)
            return RecordResult.Failure("AudioRecord 생성 실패: ${t.message ?: "알 수 없음"}")
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            val state = recorder.state
            runCatching { recorder.release() }
            Log.e(TAG, "AudioRecord 초기화 실패 state=$state (마이크가 다른 앱에 점유 중일 수 있음)")
            return RecordResult.Failure("AudioRecord 초기화 실패(state=$state)")
        }

        val pcm = ByteArrayOutputStream()
        val frame = ShortArray(FRAME_SAMPLES)
        // 감도 0~100 → 기본 RMS 문턱값 1600~400 (높을수록 작은 소리도 말로 인식)
        val baseThreshold = (1600 - sensitivity * 12).coerceIn(350, 2000).toDouble()
        val silenceLimit = silenceTimeoutMs.coerceIn(400, 4000)

        var speechStarted = false
        var speechStartElapsed = 0
        var silenceMs = 0
        var elapsedMs = 0
        var readError = false
        var startThreshold = baseThreshold
        var endThreshold = baseThreshold * 0.85

        try {
            recorder.startRecording()

            // 1) 첫 300ms(3프레임)를 차량 실내 소음 바닥(noiseRms)으로 샘플링합니다.
            val preRoll = ArrayList<ShortArray>(NOISE_FRAMES)
            val preRollRms = ArrayList<Double>(NOISE_FRAMES)
            for (i in 0 until NOISE_FRAMES) {
                val read = recorder.read(frame, 0, frame.size)
                if (read <= 0) {
                    Log.w(TAG, "소음 측정 중 AudioRecord.read 실패 code=$read")
                    readError = true
                    break
                }
                val copy = frame.copyOf(read)
                preRoll.add(copy)
                preRollRms.add(rms(copy, read))
            }

            if (preRollRms.isNotEmpty()) {
                // 3프레임 중 중앙값 사용: 순간적인 큰 소리 하나에 소음 바닥이 휘둘리지 않게 함
                val sortedRms = preRollRms.sorted()
                val noiseRms = sortedRms[sortedRms.size / 2]
                startThreshold = maxOf(baseThreshold * 0.65, noiseRms * 2.2).coerceIn(300.0, 1800.0)
                endThreshold = maxOf(baseThreshold * 0.45, noiseRms * 1.45).coerceIn(200.0, 1200.0)
                endThreshold = minOf(endThreshold, startThreshold * 0.85)
                Log.d(
                    TAG,
                    "소음 바닥 측정 noiseRms=${"%.0f".format(noiseRms)} base=${"%.0f".format(baseThreshold)} " +
                        "start=${"%.0f".format(startThreshold)} end=${"%.0f".format(endThreshold)}"
                )
            }

            // 2) 프리롤(300ms) → 계속 읽기 순서로 같은 판정 로직을 적용합니다.
            var preIndex = 0
            var canRead = !readError
            while (true) {
                val chunk: ShortArray
                val count: Int
                if (preIndex < preRoll.size) {
                    chunk = preRoll[preIndex]
                    count = chunk.size
                    preIndex++
                } else {
                    if (!canRead || elapsedMs >= maxDurationMs) break
                    val read = recorder.read(frame, 0, frame.size)
                    if (read <= 0) {
                        Log.w(TAG, "AudioRecord.read 실패 code=$read (elapsedMs=$elapsedMs)")
                        if (!speechStarted) readError = true
                        break
                    }
                    chunk = frame
                    count = read
                }

                val stepMs = count * 1000 / SAMPLE_RATE
                elapsedMs += stepMs
                val level = rms(chunk, count)

                if (!speechStarted) {
                    if (level >= startThreshold) {
                        speechStarted = true
                        speechStartElapsed = elapsedMs
                        appendPcm(pcm, chunk, count)
                    } else if (elapsedMs >= startTimeoutMs) {
                        break
                    }
                } else {
                    appendPcm(pcm, chunk, count)
                    if (level < endThreshold) {
                        silenceMs += stepMs
                    } else {
                        silenceMs = 0
                    }
                    if (silenceMs >= silenceLimit) break
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "녹음 실패", t)
            readError = true
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }

        if (!speechStarted) {
            return if (readError) {
                RecordResult.Failure("마이크 입력을 읽지 못했습니다")
            } else {
                Log.d(TAG, "말소리가 감지되지 않았습니다(startTimeout)")
                RecordResult.Silence
            }
        }
        val spokenMs = elapsedMs - speechStartElapsed - silenceMs
        if (spokenMs < minSpeechMs) {
            Log.d(TAG, "발화가 너무 짧습니다 spokenMs=$spokenMs")
            return RecordResult.Silence
        }
        val raw = pcm.toByteArray()
        if (raw.size < 3200) {
            Log.d(TAG, "녹음 데이터가 너무 짧습니다 bytes=${raw.size}")
            return RecordResult.Silence
        }
        return RecordResult.Audio(wrapWav(raw))
    }

    private fun rms(frame: ShortArray, count: Int): Double {
        var sum = 0.0
        for (i in 0 until count) {
            val v = frame[i].toDouble()
            sum += v * v
        }
        return if (count > 0) sqrt(sum / count) else 0.0
    }

    private fun appendPcm(out: ByteArrayOutputStream, data: ShortArray, count: Int) {
        val bytes = ByteArray(count * 2)
        var j = 0
        for (i in 0 until count) {
            val v = data[i].toInt()
            bytes[j++] = (v and 0xFF).toByte()
            bytes[j++] = ((v shr 8) and 0xFF).toByte()
        }
        out.write(bytes)
    }

    private fun wrapWav(pcm: ByteArray): ByteArray {
        val totalSize = pcm.size + 44
        val out = ByteArrayOutputStream(totalSize)

        fun le32(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
            out.write((value shr 16) and 0xFF)
            out.write((value shr 24) and 0xFF)
        }

        fun le16(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
        }

        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        le32(totalSize - 8)
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        le32(16)
        le16(1) // PCM
        le16(1) // mono
        le32(SAMPLE_RATE)
        le32(SAMPLE_RATE * 2) // byte rate
        le16(2) // block align
        le16(16) // bits per sample
        out.write("data".toByteArray(Charsets.US_ASCII))
        le32(pcm.size)
        out.write(pcm)
        return out.toByteArray()
    }
}
