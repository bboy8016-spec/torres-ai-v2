# 🎙️ 토레스 AI v2 (Torres Voice AI v2) — M-Stick 4 차량용 음성 비서

KGM 토레스 EVX에 꽂아 쓰는 **M-Stick 4(안드로이드 AI 박스)**에서 손 안 대고 쓰는 한국어 음성 비서 앱입니다.

- **깨우기 단어 기본값: `토레스`** (설정에서 무엇이든 바꿀 수 있음 · 기본 별칭 `토레스, 또레스, 토레쓰, 툴레스, 토래스, 도레스, 포레스, 토레수`)
- 깨우기 단어를 말하거나 **화면 위 떠 있는 마이크 버튼**을 한 번 누르면 → 짧게 듣고 → 앱 실행·볼륨·화면 제어·길안내는 **0.1초 로컬 명령**으로 즉시 처리, 나머지 자유 질문은 **Groq Whisper(음성 인식) + Google Gemini(두뇌)** 로 처리해 **목소리로 대답**합니다.
- **v2 답변 목소리**: 기본이 **Gemini AI TTS(밝고 맑은 한국어 여성 목소리, `Zephyr`)** 이며, 키가 없거나 오류가 나면 자동으로 Android 기본 TTS로 대체됩니다.

> ⚠️ 이 프로젝트는 **코드/빌드 설정을 모두 갖춘 "빌드 준비 완료" 소스**입니다. 이 작업 환경에는 Java/Android SDK가 없어 **APK 컴파일과 실기기 테스트는 수행하지 않았습니다.** GitHub Actions 또는 Android Studio에서 빌드한 뒤 M-Stick 4에 설치해 주세요. (맨 아래 "검증하지 못한 항목" 참고)

### ✨ v1 → v2 변경 사항 (효성님 제보 3가지 반영)

| 제보 | v2 수정 내용 |
|---|---|
| ① 깨우기 뒤 **말 알아듣기가 됐다 안 됐다** | ㆍ깨우기 감지기(`wakeDetector.pause()`)를 멈춘 뒤 **600ms** 기다려 SpeechRecognizer가 마이크를 완전히 놓게 함 (v1은 250ms) ㆍ삐 소리가 **끝난 뒤 200ms 더** 기다렸다가 녹음 시작(삐 소리를 말소리로 오인하지 않게) ㆍ마이크 초기화/읽기 실패일 때만 **350ms 뒤 1회 재시도**(진짜 무음일 때는 재시도하지 않음) ㆍ녹음 첫 **300ms**로 차량 실내 소음 바닥을 측정해 말 시작/끝 문턱값을 자동 조절(고속도로 소음에 녹음이 10초까지 열려 있지 않고, 작은 말소리도 감지) |
| ② v1 삭제 후 재설치 시 **"앱이 설치되지 않았습니다"** | ㆍ**새 패키지 ID `com.mstick4.torresai2`** 로 v1과 완전히 다른 앱으로 인식 → 설치 충돌 없음 ㆍ앱 이름 **`토레스 AI v2`**, 버전 `2.0.0`(versionCode 2) ㆍ알림/채널/인텐트도 새 앱 안에서만 동작하며 v1과 겹치는 authority(ContentProvider) 없음 |
| ③ 기본 TTS 목소리가 **기계음** | ㆍ**Gemini AI TTS** 추가(기본 켜짐): Google 공식 문서에서 확인한 `gemini-3.8-flash-lite-tts` 모델, 밝고 맑은 여성 **`Zephyr`** 기본 ㆍ설정에서 목소리 5종(Zephyr · Leda · Kore · Aoede · Autonoe) 선택 ㆍAPI 키 없음/HTTP 오류/타임아웃/빈 오디오 시 **자동으로 Android 기본 TTS로 대체**되어 절대 침묵하지 않음 ㆍ설정에 **"목소리 테스트"** 버튼 추가 |

> 💡 v2는 패키지가 달라 **v1과 별도 앱**입니다. v1의 API 키는 넘어오지 않으므로 v2 설정에서 키를 다시 입력해 주세요. (v1은 지우거나 그대로 둬도 됩니다)

---

## 1. 주요 기능

| 구분 | 내용 |
|---|---|
| 깨우기 단어 | 기본 **토레스**. 설정에서 단어·별칭·감도·쿨다운(재호출 간격) 조절, 일시정지 스위치 |
| 깨우기 엔진 3가지 | ① **Vosk 오프라인**(한국어 모델 배치 시, 완전 오프라인) ② **SpeechRecognizer 대기**(Android 기본 음성인식을 반복 실행, 모델 불필요 — 모델이 없을 때 자동 대체) ③ **버튼 전용** |
| 화면 위 버튼 | 드래그 가능한 원형 마이크 버튼. 짧게 누르면 바로 듣기, 길게 누르면 일시정지/재개. 상태별 색상(대기=파랑, 듣는중=초록, 생각중=주황, 말하는중=보라, 정지=회색, 오류=빨강) |
| 0.1초 로컬 명령 | 앱 실행, 볼륨/음소거, 미디어 재생 제어, 홈/뒤로/최근 앱/알림/화면 분할/스크롤/화면 글자 누르기, 길안내 — **API 비용 0원, 즉시 실행** |
| 클라우드 AI | ① STT: **Groq `whisper-large-v3-turbo`** (한국어) ② LLM: **Google Gemini REST** (`gemini-3.5-flash-lite` 기본, 설정에서 모델명 변경 가능) ③ 응답: **Gemini AI TTS `gemini-3.8-flash-lite-tts`**(기본 목소리 `Zephyr`, 밝고 맑은 여성) 또는 Android 기본 TTS — 말하는 중 다시 부르면 즉시 끊고 듣기(바지인) |
| 내비게이션 | **티맵 · 카카오내비 · 네이버지도** 길안내 모듈(`NavLauncher.kt`). 기본 내비 앱을 설정에서 선택(기본 티맵) |
| 개인정보 | API 키는 **기기에만** EncryptedSharedPreferences(AES-256)로 저장. 코드에 키를 넣지 않습니다 |
| 미래 확장 훅 | `NavLauncher.launchByCoords(이름, 위도, 경도)` — 나중에 "배민 주소를 휴대폰에서 M-Stick 4로 전달" 기능이 붙으면 이 함수만 호출하면 됩니다 |
| 화면 | 가로/세로 모두 대응하는 다크 대시보드, 큰 터치 버튼(≥ 52~64dp), 고대비 색상 |

---

## 2. 폴더 구조

```
mstick4-torres-voice-ai/
├── .github/workflows/build-apk.yml       # GitHub에서 자동으로 debug APK 빌드 + 아티팩트 업로드
├── README_KO.md                          # 이 문서
├── build.gradle.kts / settings.gradle.kts / gradle.properties
├── gradle/wrapper/gradle-wrapper.properties
└── app/
    ├── build.gradle.kts                  # minSdk 26 / targetSdk 34 / compileSdk 34, Kotlin + ViewBinding
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/mstick4/torresai/                     # namespace(코드 패키지)는 v1과 동일 · 설치 패키지 ID만 torresai2
        │   ├── MainActivity.kt                 # 메인 대시보드
        │   ├── SettingsActivity.kt             # API 키·깨우기 단어·목소리(TTS)·권한·테스트 설정 화면
        │   ├── data/AppPrefs.kt                # EncryptedSharedPreferences 설정 저장소
        │   ├── data/ActionData.kt              # {"action","target","text","reply"} 스키마 + 화이트리스트
        │   ├── util/TextUtil.kt                # 한글 정규화/자모 분해/편집 거리
        │   ├── wake/WakeWordMatcher.kt         # 퍼지 깨우기 단어 매칭
        │   ├── wake/WakeWordDetector.kt        # 감지기 공통 인터페이스
        │   ├── wake/VoskWakeWordDetector.kt    # Vosk 오프라인 감지기
        │   ├── wake/SpeechRecognizerWakeDetector.kt  # Android 음성인식 대체 감지기
        │   ├── audio/WavAudioRecorder.kt       # 16kHz 모노 WAV 녹음 + 300ms 소음 바닥 적응형 무음 감지(최대 10초)
        │   ├── audio/TtsSpeaker.kt             # Gemini TTS(AudioTrack 재생) + Android TTS 자동 대체
        │   ├── cloud/GroqSttClient.kt          # Groq Whisper multipart 업로드
        │   ├── cloud/GeminiBrainClient.kt      # Gemini REST(generateContent) JSON 액션/대체 STT
        │   ├── cloud/GeminiTtsClient.kt        # Gemini TTS REST(음성 합성, WAV/PCM 파싱)
        │   ├── local/LocalCommandRouter.kt     # 0.1초 로컬 명령 라우터
        │   ├── local/AppLauncher.kt            # 앱 별칭 + 설치 앱 라벨 동적 조회 실행
        │   ├── nav/NavLauncher.kt              # 티맵 / 카카오내비 / 네이버지도 호출
        │   └── service/
        │       ├── VoiceAssistantService.kt    # 포그라운드 서비스(마이크) + 전체 파이프라인
        │       ├── TorresAccessibilityService.kt  # 접근성 서비스(홈/뒤로/알림/분할/스크롤/글자 탭)
        │       ├── ActionExecutor.kt           # 화이트리스트 액션 실행기
        │       ├── OverlayController.kt        # 떠 있는 마이크 버튼
        │       └── BootReceiver.kt             # 부팅 후 자동 시작(선택)
        └── res/                                # 레이아웃·테마·아이콘·접근성 설정 XML (목소리 선택용 item_spinner.xml 포함)
```

---

## 3. 방법 A — Android Studio 없이 GitHub에서 APK 받기 (추천)

1. GitHub에 새 저장소를 하나 만듭니다(Public/Private 모두 가능).
2. 이 프로젝트 폴더(`mstick4-torres-voice-ai`)의 **안쪽 내용 전체**를 저장소 최상위에 올립니다.
   - 웹에서 올리기: 저장소 페이지 → **Add file → Upload files** → 폴더째 드래그 앤 드롭 → Commit.
   - 또는 PC에서:
     ```bash
     cd mstick4-torres-voice-ai
     git init
     git add .
     git commit -m "토레스 AI v2.0.0"
     git branch -M main
     git remote add origin https://github.com/<내아이디>/<저장소>.git
     git push -u origin main
     ```
3. 저장소 상단 **Actions** 탭 → 왼쪽 **Build Debug APK** 워크플로 선택 → **Run workflow** 버튼을 누릅니다. (push하면 자동으로도 실행됩니다)
4. 3~6분 뒤 실행이 초록색 ✓로 끝나면, 실행 결과 페이지 맨 아래 **Artifacts**에서 **`torres-voice-ai-v2-debug-apk`** 를 다운로드합니다.
5. zip을 풀면 안에 **`app-debug.apk`** 가 들어 있습니다. 이 파일을 M-Stick 4에 설치합니다(아래 5장).
6. APK를 받은 뒤에는 저장소를 지워도 됩니다.

> 워크플로 내용: JDK 17 + Gradle 8.7 + `gradle assembleDebug --no-daemon` → `app/build/outputs/apk/debug/app-debug.apk` 업로드. (서명 키·비밀 값 없음)

---

## 4. 방법 B — Android Studio에서 직접 빌드하기

1. **Android Studio** (Ladybug 2024.2 이상 권장) 설치, SDK Platform **Android 14 (API 34)** 설치.
2. **Open** → `mstick4-torres-voice-ai` 폴더 선택.
3. Gradle Sync가 끝날 때까지 기다립니다. (Gradle 8.7 / Android Gradle Plugin 8.5.2 / Kotlin 2.0.20, JDK 17)
   - 이 zip에는 `gradlew` 스크립트와 `gradle-wrapper.jar`가 포함되어 있지 않습니다. Android Studio가 열 때 자동으로 Gradle을 잡아주며, 터미널 빌드를 원하면 폴더에서 한 번 `gradle wrapper --gradle-version 8.7` 을 실행해 `gradlew`를 만든 뒤 `./gradlew assembleDebug` 를 쓰세요.
4. **Build → Build Bundle(s)/APK(s) → Build APK(s)** → 완료 알림에서 **locate** → `app/build/outputs/apk/debug/app-debug.apk` 생성.
5. M-Stick 4를 USB(ADB)로 연결했다면 툴바의 ▶ Run, 또는 `adb install -r app-debug.apk`.

---

## 5. M-Stick 4 설치 및 권한 설정

### 5-1. APK 설치
- M-Stick 4에서 **설정 → 보안 → 출처를 알 수 없는 앱 설치 허용**을 켠 뒤, APK 파일을 USB/다운로드 폴더에 복사해 파일 관리자에서 눌러 설치합니다.
- PC에서 ADB가 되면: `adb install -r app-debug.apk`
- **v1 삭제 후 재설치가 "앱이 설치되지 않았습니다"로 막혔던 문제**: v2는 패키지 ID가 `com.mstick4.torresai2`라 v1과 다른 앱입니다. v1이 남아 있어도 그대로 설치되고, v1을 지운 뒤에도 정상 설치됩니다. (v1과 v2를 둘 다 둘 수 있으니 확인 후 v1을 지우면 됩니다)

### 5-2. 앱 설정 → "5. 권한 체크리스트"에서 하나씩 허용 (상태 ✓ 표시됨)

| 항목 | 왜 필요한가 | 허용 방법 |
|---|---|---|
| **마이크** (RECORD_AUDIO) | 깨우기 단어 감지·명령 녹음 | 앱에서 [허용] 버튼 |
| **다른 앱 위에 표시** (SYSTEM_ALERT_WINDOW) | 떠 있는 마이크 버튼 | [설정 열기] → 토레스 AI v2 허용 |
| **접근성 서비스** | 홈/뒤로/최근 앱/알림/화면 분할/스크롤/화면 글자 누르기 | [설정 열기] → 토레스 AI v2 화면 제어 → 사용 |
| **배터리 최적화 제외** | M-Stick 4가 서비스를 죽이지 않게 | [요청] → 허용. (안 되면 설정 → 앱 → 토레스 AI v2 → 배터리 → 제한 없음) |
| **알림** (Android 13+) | 상시 대기 상태 표시(포그라운드 서비스) | [허용] |

> 💡 M-Stick 4의 OS별 설정 메뉴 이름은 조금 다를 수 있습니다. "배터리 최적화 제외"는 **꼭** 켜 두세요. 안 그러면 화면이 꺼지거나 앱이 백그라운드로 내려갈 때 서비스가 종료될 수 있습니다.

### 5-3. 시작
1. 메인 화면에서 **서비스 시작** 버튼 → 상태 "서비스 실행 중" 확인.
2. "토레스"라고 말하거나 화면 위 파란 마이크 버튼을 누릅니다. **삐** 소리 후 명령을 말하면 됩니다.
3. 잠시 멈추려면 설정의 "깨우기 단어 대기 일시정지" 스위치를 켜거나, 화면 위 버튼을 **길게** 누릅니다.

---

## 6. API 키 발급 (기기에만 저장)

| 용도 | 서비스 | 발급 링크 | 무료 한도 개요 (2026-12 기준, 변동 가능) |
|---|---|---|---|
| 음성 인식(STT) | **Groq** — `whisper-large-v3-turbo` | <https://console.groq.com> → API Keys | 무료 등급 제공. 오디오 처리량 한도·요청 수 제한이 있으며, 유료 전환 시 시간당 $0.04 수준. **요청 최소 10초 과금** 규칙이 있습니다 |
| 두뇌(LLM) | **Google Gemini API** | <https://aistudio.google.com> → Get API key | AI Studio 무료 등급(분당 요청 수 제한, 학습 이용 가능)과 유료(PAYG, 유료 등급은 학습 미사용)가 있습니다. 사용량·약관은 해당 콘솔에서 확인하세요 |
| 목소리(TTS) | **Google Gemini TTS** (`gemini-3.8-flash-lite-tts`) | 위와 **같은 Gemini API 키** 사용 | 2027-01 문서 기준: 무료 등급은 무료, 유료 등급은 출력 오디오 100만 토큰당 $12(2027-01-01부터, 10초 음성 ≈ $0.003). 무료 등급 한도를 넘거나 막히면 자동으로 Android 기본 TTS로 대체됩니다 |

- **Groq 키를 비워 두면** 자동으로 **Gemini 오디오 입력**으로 받아쓰기 대체(`GeminiBrainClient.transcribe`), 그것도 없으면 "API 키가 없습니다"라고 안내합니다.
- **Gemini 키만 있어도 동작**합니다(음성 인식 + 두뇌 + 목소리 모두 Gemini). 두 키를 넣으면 음성 인식은 Groq(빠름), 질문 답변과 목소리는 Gemini로 나눠 씁니다.
- **Gemini 모델 기본값은 `gemini-3.5-flash-lite`** (2026년 7월 정식 출시, 2027년 7월 이후까지 제공 예정, 저지연 고처리 모델). 설정 화면에서 모델 문자열을 바꿀 수 있습니다.
  - 더 똑똑한 답이 필요하면 `gemini-3.8-flash` (2026년 9월 출시), 가장 가벼운 저지연은 `gemini-3.1-flash-lite` 를 시도해 보세요.
  - `gemini-2.5-flash` 는 2026년 10월 20일 폐기 예정/은퇴 모델이므로 기본값으로 쓰지 않았습니다.
- **Gemini TTS 모델은 `gemini-3.8-flash-lite-tts`** (2026년 9월 공개, GA, v1beta 경로 필요)로 고정해 두었습니다. `gemini-3.8-flash-tts`(고품질)도 같은 형식이라 `GeminiTtsClient.kt` 의 `DEFAULT_MODEL` 한 줄만 바꾸면 됩니다.
  - 2026-12-28 이전 모델(`gemini-3.1-flash-tts-preview`)은 퇴역 예정이라 쓰지 않았습니다.
- 🔒 키는 **EncryptedSharedPreferences(AES-256, Android Keystore)** 에만 저장되고 코드 어디에도 하드코딩되어 있지 않습니다. 기기 키스토어를 못 쓰는 일반 ROM에서는 일반 SharedPreferences로 자동 대체되며, 설정 저장 시 토스트로 알려줍니다.
- 🌐 전송 정보: Groq — 녹음된 짧은 발화 WAV(최대 10초)만. Gemini — 인식된 텍스트(질문/답변 문장), Groq를 못 쓸 때만 오디오, 그리고 답변을 목소리로 읽기 위한 **답변 문장**. 화면 내용은 접근성 서비스가 화면 위에서만 읽고 외부로 보내지 않습니다.

---

## 7. 깨우기 단어 설정 — 기본 `토레스`

- 기본값: **깨우기 단어 `토레스`**, 별칭 `토레스, 또레스, 토레쓰, 툴레스, 토래스, 도레스, 포레스, 토레수` (한국어 받아쓰기에서 흔한 오인식을 기본으로 포함).
- 설정 화면 "2. 깨우기 단어"에서 **다른 어떤 단어로든 바꿀 수 있습니다.** 별칭도 쉼표로 자유롭게 추가/삭제하세요. (예: 내가 부르고 싶은 애칭, `토레스야`, `토레스 콜` 등)
- 별칭은 **완전 일치가 아니라 "포함" + 퍼지 매칭**이라, 별칭을 2~3개 넣어 두면 발음 차이(`토래스`, `또레쓰`, `도레스` 등)를 흡수합니다.
  - 감도(기본 60): 75 이상이면 음절 1글자 치환 허용, 85 이상이면 자모 단위 오차 2개까지 허용.
- **쿨다운**(기본 1.5초): 한 번 호출된 뒤 같은 시간 안에 다시 깨우지 않음.
- 설정을 저장하면 실행 중인 서비스에 즉시 반영됩니다.

---

## 8. (선택) Vosk 한국어 오프라인 모델 설치

기본 설정은 `Vosk 오프라인`이지만, **모델 폴더가 없으면 자동으로 `SpeechRecognizer 대기` 모드로 대체**됩니다. 모델 없이도 테스트할 수 있습니다.

쓰고 싶다면:
1. <https://alphacephei.com/vosk/models> 에서 **`vosk-model-small-ko-0.22`** (약 40MB) 다운로드 후 압축 해제.
2. 압축을 푼 폴더(`vosk-model-small-ko-0.22` 안에 `am`, `conf`, `graph` 등)를 아래 중 한 곳에 배치:
   - `/sdcard/Android/data/com.mstick4.torresai2/files/vosk-model-small-ko-0.22/`
   - 앱 내부 저장소 `files/vosk-model-small-ko-0.22/`
   - ADB 예시:
     ```bash
     adb push vosk-model-small-ko-0.22 /sdcard/Android/data/com.mstick4.torresai2/files/
     ```
3. 설정 화면 맨 위 상태줄 또는 테스트 결과에 `Vosk 모델: 발견 (...) ✓` 가 표시되는지 확인 → 서비스 재시작.

> 모델 폴더 이름이 `vosk-model` 로 시작하면 다른 이름(de: `vosk-model-small-ko-0.22`)이어도 인식합니다.

---

## 9. 음성 명령 예시

### 9-1. 0.1초 로컬 명령 (AI 호출 없음)

| 발화 예 | 동작 |
|---|---|
| "유튜브 틀어줘", "카카오내비 켜줘", "유튜브 뮤직 실행해줘", "멜론 열어", "설정 열어", "티맵 켜줘", "네이버지도 띄워줘" | 해당 앱 실행 (설치된 다른 앱은 **앱 라벨을 동적으로 조회**해서 "카카오톡 열어줘" 같은 것도 실행) |
| "볼륨 올려", "소리 키워", "볼륨 내려", "소리 줄여", "볼륨 최대로", "볼륨 최소로", "음소거", "음소거 해제" | 미디어 볼륨 조절 |
| "다음 곡", "이전 곡", "일시정지", "재생해", "노래 틀어줘" | 미디어 키 전송 (현재 재생 앱 제어) |
| "홈으로", "뒤로", "최근 앱", "알림창", "화면 분할", "스크롤 올려", "스크롤 내려" | 접근성 서비스 제어 |
| "멈춰", "조용히 해" | 말하는 중이면 즉시 중단 |
| "청주시청으로 가줘", "티맵으로 청주시청 가줘", "카카오내비로 강남역 안내해줘", "네이버지도로 대전대학교 가줘" | 내비게이션 길안내 (`NavLauncher`) |

### 9-2. 클라우드 AI (Gemini)

로컬에 없는 명령/질문은 자동으로 Gemini가 받아 **JSON 액션**으로 실행합니다.

```json
{"action":"open_app","target":"유튜브","text":"","reply":"유튜브를 실행합니다."}
{"action":"navigate","target":"서울특별시청","text":"티맵","reply":"티맵으로 길안내를 시작합니다."}
{"action":"volume_set","target":"40","text":"","reply":"볼륨을 40%로 맞췄어요."}
{"action":"answer","target":"","text":"","reply":"오늘 청주 최고 3도, 맑고 추워요."}
```

허용 액션(화이트리스트): `open_app, navigate, volume_up, volume_down, volume_max, volume_min, volume_set, mute, unmute, media_play, media_pause, media_next, media_prev, home, back, recents, notifications, split_screen, scroll_up, scroll_down, tap_text, answer, none, stop`.

---

## 10. 🧭 내비게이션(티맵 · 카카오내비 · 네이버지도) 상세 — **꼭 읽어주세요**

설정 "기본 내비 앱"에서 **티맵(기본) / 카카오내비 / 네이버지도**를 고릅니다. 발화에서 "티맵으로…", "카카오내비로…", "네이버지도로…"라고 말하면 그 앱을 우선 사용합니다.

### 동작 방식과 한계 (정직하게)

| 앱 | 검색어만 말했을 때 (예: "청주시청으로 가줘") | 좌표(위도·경도)까지 있을 때 (`NavLauncher.launchByCoords`) |
|---|---|---|
| **티맵** (`com.skt.tmap.ku`) | `tmap://search?name=청주시청` → **티맵 검색 결과 화면**이 열림. 결과를 눌러야 경로 안내 시작 | `tmap://route?referrer=com.skt.Tmap&goalname=…&goalx=경도&goaly=위도` → **경로 안내 화면** 시도 |
| **네이버지도** (`com.nhn.android.nmap`) | `nmap://search?query=청주시청&appname=com.mstick4.torresai2` → **검색 결과 화면** (공식 스킴) | `nmap://route/car?dlat=위도&dlng=경도&dname=…&appname=…` → **자동차 길찾기 화면** |
| **카카오내비** (`com.locnall.KimGiSa`) | 검색어 자동 입력 URL 스킴이 **공식 지원되지 않음**(카카오모빌리티 2025년 안내) → **카카오내비 앱만 열림**, 목적지는 앱 검색창에서 입력 | `kakaonavi-sdk://navigate?param={"destination":{...},"option":{...}}` 시도 (구 SDL 방식, 앱 버전에 따라 거부될 수 있음) |

- ⚠️ **"주소를 말하면 곧바로 턴바이턴 주행 안내가 시작되는 것"은 앱마다 다릅니다.** 티맵·네이버지도는 **좌표(x·y / dlat·dlng)가 있어야** 바로 경로 화면을 띄울 수 있고, 검색어만으로는 **검색 결과 화면 → 사용자가 목적지 탭**이 필요합니다. 카카오내비는 공식 URL 스킴 자체가 없어 확인 화면이 더 필요합니다.
- 실패하면 **자동 대체**: 선택 앱이 없거나 인텐트가 실패하면 → 설치된 다른 내비 앱(티맵→네이버) 검색 → 그래도 실패하면 `geo:` 기본 지도 앱 검색 → 그래도 실패하면 "길안내를 실행하지 못했습니다" 음성 안내.
- 📱 **앞으로의 확장(설계됨)**: 휴대폰에서 받은 배달 주소를 M-Stick 4로 넘길 때 주소의 **위도·경도**를 함께 전달하면 `NavLauncher.launchByCoords(context, "주소 이름", 위도, 경도, "티맵")` 한 줄로 **바로 경로 안내 화면**까지 띄울 수 있습니다. (주소→좌표 변환은 추후 휴대폰 쪽 또는 지오코딩 API로 처리)
- 스킴 형식은 2026-12 기준 공개 자료(네이버 지도 공식 URL Scheme 문서, 개발자 커뮤니티의 티맵 스킴 자료, 카카오 데브톡)를 참고했습니다. **실기기에서 각 앱 버전별 동작 확인이 필요합니다.** 설정의 **"내비 테스트 (청주시청)"** 버튼으로 바로 시험해 볼 수 있습니다.

---

## 11. 설정 화면 테스트 버튼

- **연결 테스트**: Groq(`/openai/v1/models`) 키 유효성 + Gemini(`generateContent`) 연결을 실제로 확인하고 결과를 아래 상자에 표시합니다. (음성 전송 없음)
- **로컬 명령 테스트**: 입력한 문장이 로컬 라우터에 매칭되는지 `action / target / reply` 로 보여줍니다. (실제 실행은 하지 않음)
- **내비 테스트 (청주시청)**: 현재 선택한 기본 내비 앱으로 "청주시청" 검색/길안내를 실행해 봅니다.
- **목소리 테스트**: 설정 화면에 입력된 Gemini 키·선택한 엔진·목소리로 "안녕하세요, 토레스입니다. 오늘도 안전 운전하세요."를 바로 말해 봅니다. (저장 전 입력값으로도 시험 가능)

### 목소리(TTS) 설정 방법
- 설정 화면 **"3. 감도 · 타이밍 · 음성"** 안의 **답변 목소리 엔진**에서 고릅니다.
  - `Gemini AI 목소리 (추천)` — 기본값. Gemini 키가 있으면 밝고 맑은 한국어 여성 목소리로 읽습니다.
  - `Android 기본 TTS` — 기존 기계식 음성(오프라인).
- **Gemini 목소리** 목록(2027-01 공개 문서의 사전 설정 음성 기준, 모두 여성):
  - `Zephyr — 밝고 맑은 여성 (추천·기본값)`
  - `Leda — 젊고 활기찬 여성`
  - `Kore — 또렷하고 단단한 여성`
  - `Aoede — 산뜻하고 편안한 여성`
  - `Autonoe — 밝고 부드러운 여성`
- 아래 **TTS 말하기 속도** 슬라이더는 Android 기본 TTS에만 적용됩니다. Gemini 목소리는 자연 속도로 재생됩니다(피치를 망가뜨리지 않기 위해 속도 변경 미적용).
- Gemini TTS가 키 없음·네트워크 오류·타임아웃(연결 5초/응답 10초)·빈 오디오로 실패하면 로그에 경고를 남기고 **자동으로 Android 기본 TTS로 이어서 말합니다**.

---

## 12. 개인정보 · 보안 메모

- API 키는 EncryptedSharedPreferences(AES-256 / Android Keystore)에만 저장, 코드·저장소·로그 어디에도 키가 없습니다.
- `allowBackup="false"` — 앱 데이터(키 포함)가 클라우드 백업되지 않습니다.
- 접근성 서비스는 **명령 대상(글자 누르기)과 홈/뒤로 등 시스템 동작**에만 사용하며 화면 내용을 외부 서버로 보내지 않습니다.
- Groq/Gemini로 전송되는 것은 **명령 발화의 녹음(또는 받아쓴 텍스트)** 과, Gemini 목소리로 읽기 위한 **답변 문장** 뿐입니다. 화면 내용은 전송하지 않습니다.

---

## 13. ⚠️ 검증하지 못한 항목 (정직한 안내)

이 작업 환경에는 **Java/JDK, Gradle, Android SDK가 없어** 아래는 실제로 실행해 확인하지 못했습니다.

1. **APK 컴파일 성공 여부**: Gradle/AGP 8.5.2 + Kotlin 2.0.20 + Vosk AAR 의존성 조합으로 실제 `assembleDebug` 를 돌려보지 않았습니다. GitHub Actions나 Android Studio에서 첫 빌드 시 사소한 문법/의존성 경고가 나올 수 있습니다.
2. **실제 M-Stick 4 동작**: 기기의 Android 버전, 마이크 입력 경로, 부팅 후 자동 시작(Android 14+는 부팅 직후 마이크 타입 포그라운드 서비스 시작이 제한됨), 배터리 최적화/메모리 킬러 동작, 화면 해상도·가로 UI 배치.
3. **도로 소음에서의 깨우기 단어 인식률**: Vosk `vosk-model-small-ko-0.22` 및 Android `SpeechRecognizer` 의 실제 인식률, 감도 기본값(60)/쿨다운(1.5초)의 적절성은 주행 환경에서 튜닝이 필요합니다.
4. **SpeechRecognizer 대체 모드**: 기기에 Google 음성인식 서비스가 있는지, 화면 꺼짐/백그라운드에서 반복 인식이 유지되는지는 기기 ROM에 따라 다릅니다.
5. **접근성 서비스 동작**: `GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN`, `dispatchGesture` 스크롤/탭, 노드 글자 찾기는 M-Stick 4의 OS 버전·런처에 따라 결과가 다를 수 있습니다.
6. **내비게이션 스킴**: 티맵 `tmap://search`, `tmap://route`(Android 파라미터 `goalname/goalx/goaly`), 네이버지도 `nmap://search`·`nmap://route/car`, 카카오내비 `kakaonavi-sdk://navigate?param=...` 는 공개 자료 기준이며, **설치된 앱 버전에 따라 검색 화면만 열리거나 거부될 수 있습니다.** (특히 카카오내비는 공식 URL 스킴 미지원 안내가 있음)
7. **Groq·Gemini 실제 API 호출**: 키가 없어 라이브 호출/응답 스키마 준수 여부를 직접 확인하지 못했습니다. 모델 ID(`whisper-large-v3-turbo`, `gemini-3.5-flash-lite`, `gemini-3.8-flash-lite-tts`)는 2027-01 공개 문서 기준으로 확인했지만 향후 바뀔 수 있습니다.
8. **앱 라벨 동적 조회**: Android 11+ 패키지 가시성(`<queries>` LAUNCHER) 범위 안에서 동작하며, 일부 앱은 라벨이 다를 수 있습니다.
9. **v2 변경 코드의 실기기 검증**: 마이크 대기 600ms·삐 소리 뒤 200ms·300ms 소음 바닥 적응형 문턱값은 M-Stick 4 실내 소음에서 최적값 조정이 필요할 수 있습니다. Gemini TTS 음성 품질·체감 지연 시간, AudioTrack 재생·바지인 끊김 동작도 실기기에서 확인이 필요합니다. (실패 시 Android TTS 자동 대체 경로가 있어 무음으로 남지는 않도록 설계)
10. **패키지 이전 영향**: v2는 새 패키지(`com.mstick4.torresai2`)라 v1 설정(API 키·깨우기 단어·Vosk 모델 폴더 위치)이 자동 이전되지 않습니다. Vosk 모델을 쓰면 새 경로(`Android/data/com.mstick4.torresai2/files/`)로 다시 복사해야 합니다.

---

## 14. 자주 생기는 문제

| 증상 | 확인할 것 |
|---|---|
| 앱이 설치되지 않음("앱이 설치되지 않았습니다") | v1이 남아 있을 때는 v1을 먼저 삭제. v2(`토레스 AI v2`)는 패키지가 달라 v1 삭제 후에도 정상 설치됩니다. 그래도 안 되면 설정 → 앱 → 토레스 AI (v1) 데이터 삭제 후 재시도 |
| 서비스가 바로 꺼짐 | 마이크 권한 허용 여부, 배터리 최적화 제외, 알림 권한 |
| "토레스"를 불러도 반응 없음 | 설정의 깨우기 엔진 모드(Vosk 모델 없음→SpeechRecognizer 자동 대체), 일시정지 스위치 OFF, 감도(기본 60) 올려보기, 마이크가 다른 앱에 점유되어 있지 않은지 |
| "API 키가 없습니다" | 설정에 Gemini 또는 Groq 키 입력 후 **저장** |
| Gemini 실패 HTTP 404 | 모델 이름 오타 또는 폐기 모델. `gemini-3.5-flash-lite` 로 되돌리기 |
| 목소리가 기계식으로 나옴 | 설정 → 답변 목소리 엔진이 `Gemini AI 목소리`인지, Gemini 키가 입력돼 있는지 확인. Gemini TTS 404/한도 초과 시 자동으로 Android TTS로 대체됩니다(앱 로그 태그 `TorresTts` 확인) |
| 목소리가 안 남 | 설정의 **목소리 테스트**로 먼저 확인. Android 기본 TTS 엔진이 기기에 있는지(설정 → 텍스트 음성 변환) 확인 |
| 앱이 안 열림 | 해당 앱이 M-Stick 4에 설치되어 있는지. "카카오내비 켜줘"는 패키지 `com.locnall.KimGiSa` |
| 내비가 검색 결과에서 멈춤 | 정상 동작일 수 있음(10장 참고). 좌표를 주면 경로 화면까지 시도 |
| 화면 위 버튼이 안 보임 | "다른 앱 위에 표시" 권한 허용 후 서비스 재시작 |
| 설정 저장 시 "일반 저장소 사용" 문구 | 기기 키스토어 문제로 평문 저장소 대체 — 해당 기기에서는 저장은 되지만 암호화 미적용 |

---

*버전 2.0.0 · 패키지명(ID) `com.mstick4.torresai2` · 앱 이름 **토레스 AI v2** · 최소 Android 8.0(API 26) / 대상 Android 14(API 34)*
