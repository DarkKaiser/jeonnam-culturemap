# 전남청년 문화복지맵 (`jeonnam-culturemap`)

전라남도 22개 시·군청 홈페이지에 게시되는 **전남청년 문화복지카드** 가맹점 엑셀/CSV 목록을 관리자가 내부 웹 대시보드에서 업로드·중복 병합·지오코딩·편집·배포하고, 청년 사용자가 안드로이드 지도 앱에서 본인 발급 카드사(**시 지역: 광주은행 / 군 지역: NH농협카드**)와 업종·지역별로 빠르고 직관적으로 조회할 수 있는 모노레포 프로젝트입니다.

---

## 프로젝트 구성

| 디렉토리 | 설명 |
| --- | --- |
| `app/` | 안드로이드 네이티브 앱 (`com.darkkaiser.jeonnamculturemap`, Kotlin 2.2 + Jetpack Compose + Kakao Maps SDK v2 `2.15.2` + Room + Hilt, `minSdk 26` / `targetSdk 35`) |
| `data-pipeline/` | 라즈베리파이 단일 Docker 컨테이너 데이터 서버 (`ghcr.io/darkkaiser/jeonnam-culturemap-server`, Python 3.12 + 공개 번들 API `:18090` + 내부 LAN 전용 관리자 웹 대시보드 `:18091` + SQLite WAL 마스터 DB + `notify-server` 알림) |
| `secrets/` | Private Git 서브모듈 (`DarkKaiser/jeonnam-culturemap-secrets`, 안드로이드 로컬 키·릴리스 키스토어 및 데이터 서버 운영/개발 `.env`·`docker-compose.yml` 관리) |
| `.github/workflows/` | GitHub Actions ARM64 테스트·Docker 빌드·GHCR 푸시·라즈베리파이 SSH 자동 배포 |

---

## 전체 아키텍처

```text
전남 22개 시·군청 공지 엑셀(.xlsx/.xls/.csv)
        │  관리자 웹 업로드 -> 자동 헤더 탐지 · Dry-Run 미리보기 · 카드사 중복 병합 · 카카오 지오코딩
        ▼
라즈베리파이 Docker 컨테이너 (jeonnam-culturemap-server)
  ├── 공개 HTTP 서버 (:18090) ──▶ Nginx Proxy Manager (HTTPS) ──▶ Android 앱 (ETag/버전 기반 Room DB 원격 동기화)
  │     · /health, /manifest.json (원격 policyInfo 포함), /stores.json.gz (ETag/304)
  ├── 내부 관리자 대시보드 (:18091, LAN 전용)
  │     · 엑셀 업로드 & 이력 / 사용처 CRUD + CSV·Excel 다운로드 / 지오코딩 실패 추적 / 정책·공지 설정 / 서버 로그
  └── notify-server 연동 ──▶ 텔레그램 알림 (번들 배포 요약 · 오류 알림)
```

---

## 주요 기능

### 안드로이드 앱 (`app/`)
- **내 카드사 필터 & 지원 배지**: `전체 / 광주은행(시) / 농협카드(군)` 필터를 상단·검색·메뉴에 제공하고, 매장별로 `광주은행`, `농협카드`, `광주·농협 공통` 배지 표시
- **청년 문화복지 특화 8개 대표 업종**: `문화·공연`, `도서·문구`, `학원·자기계발`, `체육·피트니스`, `스포츠·취미용품`, `숙박`, `관광·레저`, `기타` 전용 핀 아이콘·색상 + 엑셀 원본 세부 업종명 병기
- **3단계 적응형 카카오맵**: 광역 시·군 개수 배지 → 거리 클러스터 → 개별 업종 핀 / 동일 건물 `N곳` 묶음 핀 (250ms debounce 자동 재조회)
- **정부24 신청·이용 안내 시트**: 연간 사용 마감 D-Day, 원격 `manifest.json` 공지·신청기간 반영, 정부24(`https://www.gov.kr/portal/rcvfvrSvc/dtlEx/646000000202`)·광주은행·농협카드 바로가기 및 콜센터 연결, 결제 주의사항 안내
- **오프라인 고속 검색 & 조건부 원격 동기화**: 내장 시드(`seed_stores.json`)로 즉시 실행되며, `manifest.json` ETag/버전 변경 시 `stores.json.gz`를 SHA-256 검증 후 Room DB에 전체 반영

### 라즈베리파이 데이터 서버 & 관리자 웹 (`data-pipeline/`)
- **엑셀(.xlsx/.xls)·CSV 자동 파싱 & Dry-Run 미리보기**: 상단 제목 행 건너뛰기, 컬럼 별칭 자동 매핑·수동 조정, 반영 전 신규/카드사병합/수정/삭제 예정 건수 확인
- **시(광주은행)·군(농협카드) 통합 중복 병합**: 사업자등록번호·정규화 주소 기반 중복 제거 및 `support_gwangju`/`support_nh` OR 병합, `선택 범위 동기화` 시 타 카드사 가맹점 및 수동편집 보호 매장 안전 보존
- **스테이징 → 수동 일괄 배포**: 여러 시·군청 엑셀 업로드와 좌표 보정을 DB에 누적(`미배포 변경 N건`)한 뒤 `[앱 번들 배포]` 버튼으로 원자적 배포 (`업로드 후 즉시 배포` 체크 옵션 병행)
- **원격 정책·공지 관리**: 정부24 링크, 지원 금액, 마감일, 신청 기간, 공지 배너를 웹에서 수정해 앱 업데이트 없이 반영

---

## 시작하기

### 1. 저장소 클론 (서브모듈 포함)

```bash
git clone --recursive <저장소 URL>
# 이미 클론한 경우 서브모듈 초기화
git submodule update --init --recursive
```

### 2. 데이터 서버 로컬 실행 및 테스트

```powershell
cd data-pipeline
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements-dev.txt
.\.venv\Scripts\python.exe -m pytest tests -v --cov=pipeline
```

로컬 서버 실행 (예시):
```powershell
$env:DATA_DIR = ".\data"
$env:ADMIN_PASSWORD = "dev-password"
.\.venv\Scripts\python.exe -m pipeline.server
# 공개 API: http://localhost:18090/health
# 관리자 웹: http://localhost:18091 (admin / dev-password)
```

### 3. 안드로이드 앱 (`app/`)

1. `secrets/android/local.secrets.properties` (또는 루트 `local.properties`, 템플릿: `local.properties.example`)에 아래 키를 입력합니다.
   - `KAKAO_NATIVE_APP_KEY`: 카카오 디벨로퍼스 네이티브 앱 키 (패키지명 `com.darkkaiser.jeonnamculturemap` 등록)
   - `DATA_MANIFEST_URL`: 데이터 서버 `manifest.json` HTTPS URL
   - `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD` (선택): 릴리스 APK/AAB 자동 서명용 설정 (상대 경로는 `secrets/android/` 우선 탐색, 4개 값과 키스토어 파일이 모두 준비된 경우에만 서명 적용되며 미설정 시 unsigned 빌드)
   - 로드 우선순위: `local.properties` → `secrets/android/local.secrets.properties` → 환경변수
   - 새 환경에서 CLI 빌드를 실행하려면 Android Studio로 프로젝트를 1회 열어 `local.properties`에 `sdk.dir`을 자동 생성하거나 `ANDROID_HOME` 환경변수를 설정합니다.
2. 빌드 및 단위 테스트 (`outputs/apk/<buildType>/`에 `jeonnam-culturemap-v<versionName>-b<versionCode>-<debug|release>.apk` 단일 파일 생성):
   ```powershell
   .\gradlew.bat testDebugUnitTest assembleDebug
   # 릴리스 APK / Google Play용 AAB 빌드 (서명 설정 시 자동 서명)
   .\gradlew.bat assembleRelease
   .\gradlew.bat bundleRelease
   ```

라즈베리파이 Docker 배포, Nginx Proxy Manager 연결, `notify-server` 설정 가이드는 [data-pipeline/README.md](data-pipeline/README.md)를 참고하세요.
