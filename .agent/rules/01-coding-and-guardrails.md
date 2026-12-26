---
trigger: always_on
---

# 공통 작업 규칙 및 보안 가드레일

## 언어 및 커뮤니케이션
- 모든 설명, 작업 요약, 코드 리뷰, 주요 주석 및 사용자 노출 메시지는 **한국어**로 작성합니다.
- 코드 식별자, 파일 경로, 명령어, 설정 키 이름 등 기술 용어만 원문을 유지합니다.

## 변경 범위 및 사전 승인 원칙
- 기존 아키텍처·네이밍·포맷팅 스타일(`kotlin.code.style=official`, Python `from __future__ import annotations` + 타입 힌트)을 유지하며, 요청 범위 밖의 대규모 리팩토링이나 파일 이동을 임의로 수행하지 않습니다.
- 아래 작업은 실행 전 반드시 사용자에게 영향 범위를 설명하고 **사전 승인**을 받습니다:
  1. 새 외부 라이브러리·Gradle 의존성(`gradle/libs.versions.toml`)·Python 패키지(`data-pipeline/requirements*.txt`) 추가
  2. Room DB 스키마 버전/컬럼 변경(`AppDatabase`, `UserActivityDatabase`) 또는 SQLite 마스터 테이블(`stores_master` 등) 스키마 변경
  3. 앱↔서버 간 번들 JSON(`manifest.json`, `stores.json.gz`) 스키마 버전(`schemaVersion`) 변경

## 민감 정보 및 보안 가드레일
- `local.properties`, `secrets/android/local.secrets.properties`, `data-pipeline/*.env`, 키스토어(`*.jks`, `*.keystore`)의 실제 값(API 키, 비밀번호, 해시, 토큰, 내부 IP/호스트)은 절대 출력·로그·커밋·하드코딩하지 않습니다.
- 문서·지침·코드 주석에는 상대 경로와 키 이름만 기재하며, 개인 PC의 절대 경로를 남기지 않습니다.
- 공개 HTTP 서버(`:18090`)와 내부 LAN 전용 관리자 서버(`:18091`)의 역할 분리를 유지합니다. 관리자 엔드포인트나 내부 마스터 DB(`business_no` 포함)가 공개 서버로 노출되지 않도록 합니다.

## 앱 ↔ 데이터 서버 공유 계약 준수
- 8개 대표 업종 코드(`CULTURE_ARTS`, `BOOK_STATIONERY`, `ACADEMY_EDU`, `SPORTS_FITNESS`, `HOBBY_GOODS`, `ACCOMMODATION`, `TOUR_LEISURE`, `OTHER`)와 카드사 코드(`GWANGJU_BANK`, `NH_CARD`)는 `app/.../domain/model/Store.kt`와 `data-pipeline/pipeline/categories.py`가 동일하게 공유합니다. 한쪽만 수정하지 않습니다.
- `manifest.json`의 `policyInfo` 필드와 `stores.json.gz`의 레코드 필드(`to_bundle_dict()` ↔ `StoreJsonDto`) 변경 시 앱과 파이프라인 양쪽을 함께 동기화합니다.
- `stores.json.gz` 및 `seed_stores.json`에는 `business_no`(사업자등록번호)를 절대 포함하지 않습니다.

## 자동 생성 파일 보호 및 수정 후 검증
- Room 자동 생성 스키마(`app/schemas/**/*.json`), Gradle/KSP 빌드 산출물(`app/build/`), `data-pipeline/data/` 내 런타임 생성 파일은 수동 편집하지 않습니다.
- `app/src/main/assets/seed_stores.json`을 대량 갱신할 때는 수동 편집 대신 `data-pipeline/scripts/generate_seed.py`로 재생성합니다.
- 코드 수정 후 영향 영역에 맞는 검증 명령을 실행해 통과를 확인합니다:
  - `app/` 수정 시: `.\gradlew.bat testDebugUnitTest` (가능하면 `assembleDebug` 포함)
  - `data-pipeline/` 수정 시: `.\.venv\Scripts\python.exe -m pytest tests -v`
