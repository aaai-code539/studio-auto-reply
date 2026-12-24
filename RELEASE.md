# STUDIO 정식 APK 서명 및 업데이트

## 목표

Stable APK는 매 빌드마다 같은 개인 릴리스 키로 서명합니다. 같은 패키지명과 같은 서명 인증서를 유지하면 기존 설치본을 삭제하지 않고 업데이트할 수 있습니다.

Google Play 프로텍트의 앱 검사 자체를 끄거나 우회하지는 않습니다. 서명키를 고정해 업데이트 때마다 새 앱처럼 취급되는 문제를 줄이는 것이 목적입니다.

## 1. Android/Termux에서 서명 키 만들기

PC 없이 Android의 Termux에서 생성할 수 있습니다.

```bash
pkg update
pkg install openjdk-21 coreutils
mkdir -p ~/studio-signing
cd ~/studio-signing
keytool -genkeypair -v \
  -keystore studio-release.jks \
  -alias studio-release \
  -keyalg RSA -keysize 2048 -validity 10000
```

keytool이 요청하는 키 저장소 비밀번호와 인증서 정보를 입력합니다. 비밀번호는 안전한 곳에 별도로 보관합니다.

Base64 문자열을 생성합니다.

```bash
base64 -w 0 studio-release.jks
```

출력된 문자열은 비밀정보입니다. 채팅, 이슈, 커밋, 공개 저장소에 붙여 넣지 마세요. Termux의 키 파일도 안전한 별도 위치에 백업하세요. 키를 잃으면 같은 인증서로 업데이트할 수 없습니다.

## 2. GitHub Secrets 등록

저장소의 Settings → Secrets and variables → Actions → New repository secret에서 아래 4개를 등록합니다.

| Secret 이름 | 값 |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | 위에서 생성한 Base64 문자열 전체 |
| `ANDROID_KEY_ALIAS` | `studio-release` |
| `ANDROID_KEYSTORE_PASSWORD` | keytool에서 지정한 키 저장소 비밀번호 |
| `ANDROID_KEY_PASSWORD` | keytool에서 지정한 키 비밀번호 |

키 저장소 비밀번호와 키 비밀번호를 동일하게 설정했다면 같은 값을 각각 등록합니다.

## 3. 서명 APK 빌드

GitHub Actions의 Android APK Build를 실행합니다.

- 서명 Secrets가 없으면 Stable/Experimental 디버그 APK만 생성합니다.
- 네 개의 Secrets가 모두 있으면 Stable/Experimental 릴리스 APK도 추가 생성합니다.
- 릴리스 서명 설정이 빠진 상태에서 Release 빌드를 실행하면 빌드를 실패시켜 무서명 APK가 배포용으로 오인되지 않게 합니다.

빌드 산출물에서 다음 경로를 확인합니다.

- `app/build/outputs/apk/stable/release/`
- `app/build/outputs/apk/experimental/release/`

## 4. 업데이트 호환성

- Stable 패키지명은 `com.studio.autoreply`입니다.
- Experimental 패키지명은 `com.studio.autoreply.experimental`입니다.
- 기존 설치본을 업데이트하려면 해당 채널의 패키지명과 릴리스 서명키가 계속 같아야 합니다.
- 버전 코드도 이전 설치본보다 높아야 합니다.
- 기존에 디버그 키로 설치한 앱은 첫 릴리스 서명 APK 업데이트가 서명 불일치로 거부될 수 있습니다. 이 경우 최초 한 번만 앱을 삭제하고 릴리스 APK를 설치해야 하며, 앱 데이터는 삭제됩니다. 이후에는 같은 릴리스 키로 업데이트합니다.

## 5. Google Play 프로텍트

외부 APK 설치 시 Play 프로텍트 검사는 Android의 보안 절차입니다. STUDIO가 이를 끄거나 검사 화면을 숨길 수는 없습니다. 고정된 릴리스 서명은 업데이트 신뢰성을 높이지만, Play 프로텍트의 최초 설치 검사나 경고가 반드시 사라지는 것은 아닙니다.

## 배포 전 확인

- Stable 릴리스 APK 설치 및 실행
- 같은 서명으로 버전 업데이트 설치
- 앱 데이터 유지 여부 확인
- Experimental은 Stable과 별도 설치 가능 여부 확인
- Android 기기에서 실제 권한과 자동화 동작 검증
