---
trigger: always_on
---

# 프로젝트 개요 (`jeonnam-culturemap`)

전남 22개 시·군청의 **전남청년 문화복지카드** 가맹점 목록을 관리자 웹에서 업로드·병합·지오코딩·배포하고, 청년 사용자가 안드로이드 지도 앱에서 카드사(시: 광주은행 / 군: NH농협카드)·업종·지역별로 조회하는 모노레포 프로젝트입니다.

## 기술 스택 및 주요 버전
- **Android (`app/`)**: Kotlin `2.2.10`, AGP `9.5.3`, KSP `2.3.6`, Java 17, `minSdk 26` / `targetSdk 35`
  - UI/DI: Jetpack Compose (`compose-bom 2025.02.00`), Material 3, Hilt `2.60.1`
  - 데이터/지도: Room `2.8.5`, DataStore `1.1.2`, OkHttp `4.12.0`, `kotlinx-serialization-json 1.7.3`, Kakao Maps SDK v2 `2.15.2`, `play-services-location 21.3.0`
  - 테스트: JUnit `4.13.2`, `kotlinx-coroutines-test 1.9.0`, Turbine `1.2.0`, OkHttp MockWebServer
- **Data Pipeline & Admin Web (`data-pipeline/`)**: Python `3.12` (표준 `http.server` 기반, 웹 프레임워크 미사용), SQLite WAL, Vanilla HTML/CSS/JS
  - 의존성: `requests 2.32.5`, `openpyxl 3.1.5`, `xlrd 2.0.2` / 개발: `pytest 8.4.2`, `pytest-cov 7.0.0`
- **CI/CD (`.github/workflows/deploy.yml`)**: `main` 푸시 시 ARM64 Docker `builder` 스테이지 pytest → GHCR 푸시 → 라즈베리파이 SSH 배포 및 `/health` 헬스체크

## 핵심 디렉토리 및 민감 설정 경로
- `app/`: 안드로이드 앱 (`com.darkkaiser.jeonnamculturemap`), `app/schemas/`(Room 스키마), `app/src/main/assets/seed_stores.json`(초기 내장 시드)
- `data-pipeline/pipeline/`: 공개 번들 서버(`server.py`, `:18090`), 관리자 웹 서버(`admin_server.py`, `:18091`), 파서·병합·지오코더·SQLite DB·번들 빌더·알림
- `data-pipeline/pipeline/admin_ui/`: 5개 탭 내부 관리자 대시보드 정적 파일
- `data-pipeline/scripts/generate_seed.py`: SQLite 마스터 DB → 안드로이드 `seed_stores.json` 생성 CLI
- `secrets/`: Private Git 서브모듈 (`DarkKaiser/jeonnam-culturemap-secrets`). 민감 설정 파일 보관
- **민감 설정 파일 (키 이름과 상대 경로만 참조)**:
  - Android: `secrets/android/local.secrets.properties` 또는 루트 `local.properties` (로드 우선순위: `local.properties` → `secrets/android/local.secrets.properties` → 환경변수, 예시: `local.properties.example` — `KAKAO_NATIVE_APP_KEY`, `DATA_MANIFEST_URL`, 릴리스 서명용 선택 키 `RELEASE_STORE_FILE`·`RELEASE_STORE_PASSWORD`·`RELEASE_KEY_ALIAS`·`RELEASE_KEY_PASSWORD`), 키스토어 `secrets/android/release.jks` (`RELEASE_STORE_FILE` 상대 경로 시 `secrets/android/` 우선 탐색)
  - Data Server: `secrets/jeonnam-culturemap-server.운영.env` / `secrets/jeonnam-culturemap-server.개발.env` 및 `secrets/docker-compose.yml` (Docker 운영 시 라즈베리파이 호스트 `/usr/local/docker/jeonnam-culturemap/jeonnam-culturemap-server.env`에 배치되어 `docker-entrypoint.sh`가 자동 로드; 예시: `data-pipeline/jeonnam-culturemap-server.env.example` — `KAKAO_REST_API_KEY`, `ADMIN_PASSWORD_HASH`, `NOTIFY_API_URL`, `NOTIFY_APP_KEY`)

## 실제 실행·빌드·테스트 명령어
- **Android 단위 테스트 및 디버그 빌드** (루트에서 실행):
  ```powershell
  .\gradlew.bat testDebugUnitTest assembleDebug
  ```
  - **Windows 실행 주의**: `.\gradlew.bat` 명령은 Gradle 홈(`%USERPROFILE%\.gradle`)·Android SDK·로컬 소켓 접근 제한으로 표준 터미널 샌드박스에서 출력 없이 멈춤(Hang)이 발생합니다. 새 세션에서도 샌드박스에서 먼저 시도하지 말고 처음부터 `BypassSandbox: true`로 실행하며, 출력 확인을 위해 필요 시 `--console=plain` 옵션을 함께 사용합니다.
  - **APK/AAB 파일명 및 조건부 릴리스 서명**: `base.archivesName` 설정으로 `jeonnam-culturemap-v<versionName>-b<versionCode>-<debug|release>.apk/.aab` 단일 파일이 생성되며, `assembleRelease` 및 `bundleRelease`는 서명 키 4종과 키스토어 파일이 모두 존재할 때만 자동 서명되고 미설정 시 unsigned로 빌드됩니다.
- **Data Pipeline pytest 및 커버리지** (`data-pipeline/`에서 실행):
  ```powershell
  .\.venv\Scripts\python.exe -m pytest tests -v --cov=pipeline
  ```
- **Data Server 로컬 실행** (`data-pipeline/`에서 실행, `:18090` 공개 / `:18091` 관리자):
  ```powershell
  $env:DATA_DIR = ".\data"; $env:ADMIN_PASSWORD = "dev-password"
  .\.venv\Scripts\python.exe -m pipeline.server
  ```
- **관리자 비밀번호 해시 생성** (`data-pipeline/`에서 실행): `.\.venv\Scripts\python.exe -m pipeline.admin_auth --hash-password`
- **안드로이드 시드 재생성** (`data-pipeline/`에서 실행): `.\.venv\Scripts\python.exe -m scripts.generate_seed --db <DB경로> --output ../app/src/main/assets/seed_stores.json`
- **Docker 빌드 테스트** (루트 컨텍스트 필수): `docker build -f data-pipeline/Dockerfile .`
