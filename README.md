# Studio 자동 응답

Android 기반 AI 자동 응답 앱입니다. 카카오톡 알림의 답장 액션이 제공되는 경우, 알림을 읽고 Groq 또는 NVIDIA API로 답변을 생성해 회신합니다.

## 현재 구현 범위

- Android NotificationListenerService 기반 알림 수신
- 카카오톡(com.kakao.talk) 알림만 처리
- 알림에 직접 답장(RemoteInput) 액션이 있는 경우에만 회신
- Groq / NVIDIA 호환 Chat Completions API 설정
- API 키를 Android Keystore 기반 AES-GCM 암호화로 로컬 저장
- 자동 답장 ON/OFF 및 시스템 알림 접근 설정 바로가기
- Stable / Experimental 빌드 변형
- GitHub Actions에서 두 APK 빌드

> 주의: 카카오톡의 모든 알림이 답장 액션을 제공하는 것은 아닙니다. 답장 버튼이 없는 알림, 앱이 알림 내용을 숨긴 경우, 그룹/특수 알림 등은 처리할 수 없습니다. Android 설정에서 사용자가 직접 알림 접근 권한을 허용해야 합니다. 이 앱은 카카오톡 내부 데이터베이스나 비공개 API를 사용하지 않습니다.

## 빌드

Android Studio에서 저장소를 열고 Gradle 동기화 후 빌드합니다.

- Stable: :app:assembleStableDebug
- Experimental: :app:assembleExperimentalDebug

Experimental은 별도 applicationId(com.studio.autoreply.experimental)를 사용하므로 Stable과 함께 설치할 수 있습니다.

## API 설정

앱 설정 화면에서 공급자, 모델, API 키를 입력합니다.

기본값:
- Groq endpoint: https://api.groq.com/openai/v1/chat/completions
- Groq model: openai/gpt-oss-120b
- NVIDIA endpoint: https://integrate.api.nvidia.com/v1/chat/completions
- NVIDIA model: nvidia/nemotron-3-ultra-550b-a55b

NVIDIA 계정/엔드포인트에서 해당 모델을 사용할 수 없는 경우, NVIDIA 개발자 콘솔에서 발급받은 실제 모델 ID로 변경해야 합니다. 모델 가용성은 계정과 API 정책에 따라 달라질 수 있습니다.

API 키는 GitHub에 저장하지 않습니다. 기기 내부 Android Keystore 키로 암호화해 앱 전용 저장소에 보관합니다.

## 개인정보 및 안전

- 알림 내용은 답변 생성을 위해 선택한 AI 공급자에게 전송됩니다.
- 민감한 대화가 있는 방에서는 자동 답장을 끄십시오.
- API 키를 GitHub 이슈, 소스 코드, 스크린샷에 올리지 마십시오.
- 앱은 알림 수신 시 중복 답장 방지 및 간단한 재전송 제한을 적용합니다.

## 기술

- Kotlin / Android SDK
- Min SDK 26
- Target SDK 35
- Android Keystore AES/GCM
- HttpURLConnection + OpenAI 호환 Chat Completions API
