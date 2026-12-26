# Google Play 내부 테스트용 릴리스 준비

## 현재 상태

- GitHub Actions 기본 빌드: Stable / Experimental 디버그 APK
- Play Console 업로드 파일: 서명된 Stable Android App Bundle(AAB)
- 서명 키와 GitHub Actions Secrets 설정 후에만 릴리스 빌드 가능
- 실제 카카오톡 답장 동작은 Android 기기에서 별도 검증 필요
- Play Protect의 판정은 Google 측 검사에 따라 달라지며, 내부 테스트 배포가 경고 제거를 보장하지는 않습니다.

## 1. 업로드 키 생성 및 보관

Android 릴리스용 JKS 업로드 키를 생성합니다. 키 저장소와 비밀번호는 GitHub 저장소에 커밋하거나 공개하면 안 됩니다.

JDK가 설치된 환경에서 실행:

```bash
keytool -genkeypair -v \
  -keystore studio-upload.jks \
  -alias studio-upload \
  -keyalg RSA -keysize 2048 -validity 10000
```

키 저장소 파일과 비밀번호를 안전한 별도 장소에 백업합니다. 이 키는 Google Play App Signing 등록 시 업로드 키로 사용됩니다. 키를 잃어버리면 업로드 키 재설정 절차가 필요할 수 있습니다.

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
base64 -w 0 studio-upload.jks
```

Windows PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("studio-upload.jks"))
```

Base64는 암호화가 아닙니다. 결과 문자열도 비밀번호와 동일하게 비밀로 취급해야 합니다.

## 3. 서명된 APK와 AAB 생성

4개 Secrets가 모두 설정된 뒤 버전 태그를 푸시합니다.

```bash
git tag v1.0.0
git push origin v1.0.0
```

GitHub Actions가 Stable 릴리스 APK와 AAB를 빌드해 workflow artifact와 GitHub Release에 첨부합니다. Play Console에는 `app-stable-release.aab`를 업로드합니다.

## 4. Play Console 내부 테스트

1. Play Console에서 앱을 생성합니다.
2. 패키지 이름 `com.studio.autoreply`를 확인합니다. 첫 업로드 이후 패키지 이름은 변경할 수 없으므로 신중히 확인하세요.
3. 첫 AAB를 내부 테스트 트랙에 업로드하고 Play App Signing 절차를 완료합니다.
4. 테스터 목록에 본인의 Google 계정을 추가합니다.
5. 내부 테스트 변경사항을 저장하고 게시한 뒤 테스터 참여 링크로 Play 스토어에서 설치합니다.

내부 테스트는 최대 100명의 테스터를 관리할 수 있습니다. 내부 테스트는 빠른 QA 배포 경로이지만, Play Protect의 검사나 앱 정책 검토 결과를 우회하거나 경고가 사라진다고 보장하지 않습니다.

## 5. 개인정보 처리방침

GitHub Pages를 활성화해야 합니다.

- 저장소 Settings → Pages
- Source: Deploy from a branch
- Branch: `main`
- Folder: `/docs`
- 저장 후 `https://aaai-code539.github.io/studio-auto-reply/privacy-policy.html` 접속 확인

현재 정책 문서는 실제 코드의 데이터 흐름을 기준으로 작성했습니다. Play Console 제출 전 운영자의 법적 표시명, 문의 이메일, 실제 운영 방식이 정확한지 확인하고 필요한 내용을 보완하세요. 앱 내에도 정책 링크를 제공하고, Play Console의 정책 URL에도 같은 공개 페이지를 입력해야 합니다.

## 6. 배포 전 기기 테스트

- APK 또는 Play 내부 테스트 버전 설치 및 실행
- 알림 접근 권한 허용/해제 확인
- API 키 저장 및 앱 재실행 후 유지 확인
- 자동 답장 기본값이 OFF인지 확인
- 개인 테스트 대화에서 RemoteInput 답장 확인
- 답장 액션이 없는 알림은 무시되는지 확인
- 동일 알림 중복 답장 여부 확인
- 네트워크 오류 및 API 오류에서 앱이 중단되지 않는지 확인
- 동의 철회 후 새 AI 요청이 전송되지 않는지 확인

실제 기기 테스트가 끝나기 전에는 Stable을 검증 완료된 제품으로 안내하지 않습니다.
