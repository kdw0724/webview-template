# 작업 절대 규칙 (토큰 절약 & 초경량 유지)
1. 부연 설명, 인사말, 코드 해설을 일절 생략하고 즉시 파일 수정 및 커밋만 수행할 것.
2. 작업 지시 시 전체 저장소 파일을 탐색하지 말고, 요청과 직접 관련된 파일 1~2개만 최소한으로 읽어 수정할 것.
3. GitHub Actions 빌드 에러 수정 요청 시: 가장 최근 실패 로그의 마지막 부분만 조회하여 에러가 발생한 파일 1개만 특정한 뒤, 오직 그 파일만 열어 에러 라인만 최소 수정할 것.
4. 기존 우측 상단 컨트롤 바, 설정 모달, 뒤로가기 제어, 만능 권한 코드는 명시적 요청 없이는 절대 건드리지 말 것.
5. 기능이나 디자인 수정 커밋 시 version.json의 버전 숫자를 자동으로 +0.1 올려서 함께 커밋할 것.
6. 앞으로 모든 UI는 style.css의 Charm 테마(따뜻한 배경, 실선 없는 부드러운 카드 그림자, 20px 둥근 모서리)를 따를 것.
7. `.github/workflows/build.yml`은 변경 파일에 따라 자동으로 나뉜다(아래 "빌드 조건" 참고). 웹 화면(HTML/JS/CSS/version.json)만 수정할 때는 커밋·푸시만 하면 되고, APK 빌드·텔레그램 전송은 애초에 실행되지 않으므로 완료를 기다리거나 확인할 필요가 없다.

# 빌드 조건 (.github/workflows/build.yml)
- `web` 잡(Pages 배포)은 모든 푸시에서 항상 실행된다(최초 생성, `android/**`·`config.json` 변경 포함).
- `apk` 잡(APK 빌드·릴리스·텔레그램 전송)은 다음 중 하나일 때만 실행된다: 설정 모달의 `[📦 APK 빌드]` 버튼(workflow_dispatch), 또는 커밋 메시지에 `[apk]` 포함.
- APK가 필요하면 커밋 메시지에 `[apk]`를 넣거나, 배포 후 앱의 설정 모달에서 버튼을 눌러 수동 실행할 것.

# 새 앱 복제 규칙 (이 템플릿으로 새 저장소를 만들 때마다 적용)
1. 새 저장소에 원본과 동일한 `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID` 시크릿을 등록할 것. 원본 저장소에서 읽으려 하지 말고(GitHub 시크릿은 다시 읽을 수 없음), 로컬 Windows 사용자 환경변수의 같은 이름 값을 아래 명령으로 등록할 것. 이 저장소는 공개이므로 실제 값은 이 파일·커밋·로그에 절대 적지 말 것.
   ```powershell
   foreach ($n in 'TELEGRAM_BOT_TOKEN','TELEGRAM_CHAT_ID') { gh secret set $n --repo 소유자/새저장소 --body ([Environment]::GetEnvironmentVariable($n,'User')) }
   ```
2. 새 저장소의 Settings → Pages → Source를 GitHub Actions로 설정할 것.
3. 새 프로젝트 목적에 맞게 교체할 것:
   - 앱 이름·패키지명·웹뷰 주소: `config.json`의 `appName`, `appId`, `url` (`url`은 비움 = GitHub Pages, `https://...` = 외부 서버, `file:///android_asset/index.html` = APK 내장)
   - 아이콘: `android/src/main/res/drawable/ic_fg.xml`, `ic_bg.xml`
   - 웹 에셋: `index.html`(`<main id="app-root">` 안에 내용 구성), `style.css`, `app.js` (저장소 최상단에 추가한 파일은 자동 포함)
   - 설정 모달의 "비공개 저장소 동기화"는 기본값이 `kdw0724/my-secrets`이며, 토큰 입력 시 `secrets.json`을 자동 동기화한다. 그 외 자유 형식 데이터는 `storage.js`(`window.Storage.read/write/sync`)로 같은 저장소의 `data/<저장소명>/` 경로에 저장한다.
4. 저장소 최초 생성 커밋은 Pages만 배포되고 APK는 자동 빌드되지 않는다. 최초 APK가 필요하면 커밋 메시지에 `[apk]`를 넣거나 Pages 배포 완료 후 앱의 설정 모달에서 `[📦 APK 빌드]` 버튼을 누를 것. 시크릿 설정 전에 실행된 빌드는 텔레그램 전송을 건너뛰므로 다시 실행할 것.
