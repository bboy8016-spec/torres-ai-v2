# 토레스 AI - ProGuard 규칙
# 릴리스 빌드 시 minify를 켜지 않더라도 참고용으로 유지합니다.

# Vosk(JNA) 클래스 보호
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }

# org.json 사용
-keep class org.json.** { *; }

# Tink (EncryptedSharedPreferences 내부)
-keep class com.google.crypto.tink.** { *; }
