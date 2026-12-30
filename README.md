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
- GitHub Actions에서 디버그 APK 빌드

> 주의: 카카오톡의 모든 알림이 답장 액션을 제공하는 것은 아닙니다. 답장 버튼이 없는 알림, 앱이 알림 내용을 숨긴 경우, 그룹/특수 알림 등은 처리할 수 없습니다. Android 설정에서 사용자가 직접 알림 접근 권한을 허용해야 합니다. 이 앱은 카카오톡 내부 데이터베이스나 비공개 API를 사용하지 않습니다.

## 배포 채널

| 채널 | 버전 | 용도 |
|---|---:|---|
| Stable | v1.0 | 기본 기능 중심의 안정판 |
| Experimental | v1.1-experimental | 최신 기능 및 실험 기능 검증 |

Experimental은 별도 applicationId(`com.studio.autoreply.experimental`)를 사용하므로 Stable과 함께 설치할 수 있습니다.

## 빌드

Android Studio에서 저장소를 열고 Gradle 동기화 후 빌드합니다.

- Stable 디버그: `:app:assembleStableDebug`
- Experimental 디버그: `:app:assembleExperimentalDebug`
- Stable 릴리스 APK: `:app:assembleStableRelease`
- Stable 릴리스 AAB: `:app:bundleStableRelease`
- Experimental 릴리스: `:app:assembleExperimentalRelease`

GitHub Actions의 기본 빌드는 디버그 APK를 생성합니다. Play Console 업로드용 AAB는 별도 Android 업로드 키와 GitHub Actions Secrets가 설정된 뒤 `v*` 태그로 릴리스 워크플로를 실행하면 생성됩니다. 자세한 절차는 [RELEASE.md](RELEASE.md)를 참고하세요.

## 개인정보 처리방침

- 정책 원본: [docs/privacy-policy.html](docs/privacy-policy.html)
- GitHub Pages 활성화 후 공개 URL: `https://aaai-code539.github.io/studio-auto-reply/privacy-policy.html`

GitHub 저장소 Settings → Pages에서 배포 소스를 `Deploy from a branch`, 브랜치를 `main`, 폴더를 `/docs`로 설정해야 위 URL이 공개됩니다. 공개된 뒤 실제 페이지가 열리는지 확인하고 Play Console에 등록하세요. 운영자의 법적 표시명과 문의 이메일은 Play Console 제출 전에 정책에 추가해야 할 수 있습니다.

## API 설정

앱 설정 화면에서 공급자, 모델, API 키를 입력합니다.

기본값:
- Groq endpoint: https://api.groq.com/openai/v1/chat/completions
- Groq model: openai/gpt-oss-120b
- NVIDIA endpoint: https://integrate.api.nvidia.com/v1/chat/completions
- NVIDIA model: nvidia/nemotron-3-ultra-550b-a55b

NVIDIA 계정/엔드포인트에서 해당 모델을 사용할 수 없는 경우, NVIDIA 개발자 콘솔에서 발급받은 실제 모델 ID로 변경해야 합니다. 모델 가용성은 계정과 API 정책에 따라 달라질 수 있습니다.

API 키는 GitHub에 저장하지 않습니다. 기기 내부 Android Keystore 키로 암호화해 앱 전용 저장소에 보관합니다.

## 여러 사용자의 독립 사용

- 각 사용자는 자신의 Android 기기에 앱을 설치하고 자신의 AI 공급자 API 키를 입력해 사용합니다.
- 회원가입이나 STUDIO 중앙 계정은 필요하지 않습니다. 설정, 자동 답장 상태, 동의 여부는 각 설치본의 앱 전용 저장공간에 분리되어 보관됩니다.
- API 키는 해당 기기의 Android Keystore 키로 암호화합니다. 다른 설치 사용자가 이 앱의 로컬 설정을 공유받는 구조가 아닙니다.
- Groq/NVIDIA API 키와 사용 요금은 각 사용자가 자신의 공급자 계정에서 관리합니다. STUDIO는 사용자의 API 요금을 대신 부담하지 않습니다.
- 자동 답장을 처음 켤 때 알림의 상대 표시 이름과 메시지 내용이 선택한 AI 공급자에게 전송된다는 안내를 표시하고 명시적 동의를 받습니다. 동의는 앱에서 철회할 수 있습니다.

## 개인정보 및 안전

- 알림 내용은 답변 생성을 위해 선택한 AI 공급자에게 전송됩니다.
- 민감한 대화가 있는 방에서는 자동 답장을 끄십시오.
- API 키를 GitHub 이슈, 소스 코드, 스크린샷에 올리지 마십시오.
- 알림 중복 처리를 위한 중복 방지 로직이 적용됩니다. 현재 구현은 API 실패 시 자동 재시도를 보장하지 않습니다.
- 자동 답장은 기본적으로 꺼져 있으며, 사용자가 권한을 허용하고 직접 켜야 합니다.

## 테스트 상태

GitHub Actions에서 두 채널의 디버그 APK 빌드가 성공한 상태입니다. 실제 Android 기기에서 카카오톡 알림 수신, RemoteInput 답장 전송, 중복 방지 동작까지 검증된 것은 아니므로 정식 안정판 배포 전 기기 테스트가 필요합니다.

## 기술

- Kotlin / Android SDK
- Min SDK 26
- Target SDK 35
- Android Keystore AES/GCM
- HttpURLConnection + OpenAI 호환 Chat Completions API


## STUDIO Model Gateway (experimental)

A separate Node.js backend for the STUDIO Nexus-99 and Studio Code-X model aliases is being introduced under [backend/](backend/). It does not change the Android notification listener or current direct-provider configuration.

See [backend/README.md](backend/README.md) for the API contract, environment variables, provider routing, and current limitations. The gateway is not connected to the Android client yet; direct-provider behavior remains unchanged until an explicit integration change is made.
