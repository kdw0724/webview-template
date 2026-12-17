# SPEC (프로젝트 지도) — webview-template v1.3
완료 단계: [v1.3 완료] 만능 베이스(헤더 3버튼, storage.js, 조건부 APK 빌드)

## 파일 역할
- index.html: 헤더(#bar: btnUpdate=버전+새로고침, btnSettings, btnClose) + 빈 컨테이너 `<main id="app-root">` + 설정 모달
- style.css: Charm 테마 디자인 토큰. 카드/레이아웃 선택자는 `#app-root` 기준
- app.js: 템플릿 공통 로직(설정·시크릿·업데이트·오프라인·종료). `<main id="app-root">` 내부는 앱마다 자유롭게 채움
- storage.js: window.Storage {read,write,sync} — kdw0724/my-secrets의 data/<저장소명>/ 경로와 동기화(설정의 토큰 사용)
- config.json: appName/appId/url(빈값=Pages)
- version.json: {"version"}, 수정 시 +0.1
- android/, .github/workflows/build.yml: 아래 "빌드 조건" 참고, CLAUDE.md 규칙 없이 임의 수정 금지

## 빌드 조건
- web 잡(Pages): 매 푸시마다 실행(최초 생성 포함)
- apk 잡(빌드+릴리스+텔레그램): 설정 모달의 [📦 APK 빌드] 버튼(workflow_dispatch) 또는 커밋메시지 `[apk]`일 때만

## DOM 주요 ID
- bar(btnUpdate/btnSettings/btnClose), settings(모달)
- settings 안: syncForm > repo, token, btnSync, btnBuildApk, btnDownloadApk, apkBuildStatus / secretForm > secretName, secretValue / btnExport, importText, btnImport
- app-root(앱별 자유 영역), toast, offline
