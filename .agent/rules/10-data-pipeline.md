---
trigger: glob
globs: data-pipeline/**
---

# Data Pipeline 및 관리자 웹 (`data-pipeline/`) 전용 규칙

## 서버 아키텍처 및 포트 분리
- 외부 웹 프레임워크(Flask/FastAPI 등) 없이 표준 라이브러리 `ThreadingHTTPServer` + `BaseHTTPRequestHandler`로 두 서버를 단일 프로세스(`pipeline/server.py`)에서 실행합니다.
  - 공개 번들 서버(`:18090`): `GET/HEAD` 전용(`/health`, `/manifest.json`, `/stores.json.gz`), ETag/304, `BoundedSemaphore` 워커 상한 초과 시 503 즉시 거절.
  - 내부 관리자 서버(`:18091`): LAN 전용 API 및 `pipeline/admin_ui/` 정적 파일 서빙.
- 모든 타임스탬프·로그 로테이션·번들 버전은 **KST (`UTC+9`)** 기준을 사용합니다.

## 데이터 정규화·병합·지오코딩 규칙
- 매장 ID는 `normalizer.generate_stable_store_id(sigungu, name, address)`(시·군 + 상호명 + 핵심 도로명/지번 지문 기반 12자리 SHA-1)를 유지합니다. ID 규칙을 임의로 변경하면 앱 북마크·메모 및 기존 DB 수동 좌표 매핑이 깨집니다.
- `merger.py`의 카드사 병합 및 보호 규칙을 반드시 준수합니다:
  - 시(5곳: 목포·여수·순천·나주·광양)=광주은행, 군(17곳)=NH농협카드이며, 중복 가맹점은 `support_gwangju` / `support_nh` OR 병합합니다.
  - 사업자등록번호 일치 매칭 시 프랜차이즈 다지점 오병합을 막기 위해 `_same_business_and_place()`(동일 시·군 + 주소 지문 또는 상호 근접성) 검증을 유지합니다.
  - `is_manual_locked = 1` 매장 및 `manual_coordinates` 수동 좌표는 엑셀 업로드·`scoped_sync` 시 덮어쓰거나 삭제하지 않습니다.
- `store_db.py`는 SQLite `PRAGMA journal_mode=WAL`, `foreign_keys=ON`, `threading.RLock()`을 유지하며, 모든 동적 `LIKE` 검색은 `_escape_like()`를 거칩니다.
- CSV/Excel 내보내기 시 수식 인젝션 방지를 위해 `_sanitize_cell()`(`=`, `+`, `-`, `@`, `\t`, `\r` 접두사 처리)을 반드시 적용합니다.

## 원자적 번들 빌드 및 배포 규칙 (`builder.py`)
- `build_atomic_bundle()`은 `stores.json.gz.<pid>.<tid>.<nonce>.tmp` 작성 → `fsync` → GZIP 복원 건수 검증 → `manifest.json.<pid>.<tid>.<nonce>.tmp` 작성 후 **`os.replace(data_tmp, data_path)`를 먼저, `os.replace(manifest_tmp, manifest_path)`를 마지막에** 수행하는 순서를 절대 바꾸지 않습니다.
- 번들 내 `stores.json.gz`는 `NormalizedStore.to_bundle_dict()`만 사용하며 `business_no`를 제외합니다.

## 관리자 인증·보안 및 프론트엔드(`admin_ui/`) 규칙
- 인증은 `admin_auth.py`의 PBKDF2-SHA256(`260,000`회) + `hmac.compare_digest` + 세션 쿠키(`culturemap_admin_session`) + 브루트포스 잠금을 유지합니다.
- 모든 상태 변경 API(`POST`/`PUT`/`DELETE`)는 세션 검증과 `X-CSRF-Token` 헤더 검증을 통과해야 합니다.
- `admin_ui/`는 빌드 도구 없는 바닐라 HTML/CSS/JS(ES Modules)로 유지합니다. 동적 문자열을 `innerHTML`에 삽입할 때는 반드시 `admin-ui.js`의 `esc()` 이스케이프를 적용하고, 모든 API 호출은 `admin-api.js`의 `api()` 헬퍼를 경유합니다.
- Docker 빌드는 프로젝트 루트 컨텍스트(`docker build -f data-pipeline/Dockerfile .`)를 기준으로 동작하며 `builder` 스테이지 pytest 통과가 필수이므로, 코드 변경 시 `tests/` 단위·E2E 테스트를 함께 갱신합니다.
