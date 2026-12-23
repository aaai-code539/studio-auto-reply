# 정식 APK 릴리스 준비

## 현재 상태

- GitHub Actions 기본 빌드: Stable / Experimental 디버그 APK
- 서명된 릴리스 APK: 서명 키와 GitHub Actions Secrets 설정 후 생성
- 실제 카카오톡 답장 동작: Android 기기에서 별도 검증 필요
- 릴리스 태그를 푸시해도 서명 Secrets가 없으면 이 워크플로는 릴리스를 생성하지 않고 경고와 함께 종료됩니다.

## 1. 서명 키 생성

개발자가 직접 보관할 Android 릴리스 키 저장소(JKS)를 생성합니다. 키 저장소와 비밀번호는 GitHub 저장소에 커밋하거나 공개하면 안 됩니다.

로컬에 Android JDK의 `keytool`이 있다면 다음 명령을 사용합니다.

```bash
keytool -genkeypair -v \
  -keystore studio-release.jks \
  -alias studio-release \
  -keyalg RSA -keysize 2048 -validity 10000
```

키 저장소 파일과 비밀번호는 안전한 별도 장소에 백업합니다. 키를 잃어버리면 같은 서명 인증서로 업데이트를 배포하기 어려울 수 있습니다.

## 2. GitHub Actions Secrets 등록

저장소의 Settings → Secrets and variables → Actions → New repository secret에서 아래 4개를 등록합니다.

| Secret 이름 | 값 |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | JKS 파일 전체를 Base64로 인코딩한 값 |
| `ANDROID_KEY_ALIAS` | 위에서 지정한 alias |
| `ANDROID_KEYSTORE_PASSWORD` | 키 저장소 비밀번호 |
| `ANDROID_KEY_PASSWORD` | 키 비밀번호 |

Base64 인코딩 예시:

```bash
base64 -w 0 studio-release.jks
```

Windows PowerShell에서는:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("studio-release.jks"))
```

Base64는 암호화가 아닙니다. 결과 문자열도 비밀번호와 동일하게 비밀로 취급해야 합니다.

## 3. 릴리스 생성

4개 Secrets가 모두 설정된 뒤 버전 태그를 푸시합니다.

- 안정판: `v1.0.0`
- 실험판: `v1.1.0-experimental`

태그가 푸시되면 서명 APK 두 개를 빌드해 GitHub Release에 첨부합니다. `experimental`이 포함된 태그는 사전 릴리스로 표시됩니다.

## 4. 배포 전 기기 테스트

- APK 설치 및 앱 실행
- 알림 접근 권한 허용/해제 확인
- API 키 저장 및 앱 재실행 후 유지 확인
- 자동 답장 기본값이 OFF인지 확인
- 개인 대화 테스트 계정으로 RemoteInput 답장 확인
- 답장 액션이 없는 알림은 무시되는지 확인
- 동일 알림 중복 답장 여부 확인
- 네트워크 오류 및 API 오류에서 앱이 중단되지 않는지 확인

실제 기기 테스트가 끝나기 전에는 Stable을 검증 완료된 제품으로 안내하지 않습니다.
