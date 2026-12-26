---
trigger: glob
globs: app/**
---

# Android 앱 (`app/`) 전용 규칙

## 패키지 및 계층 구조 (`com.darkkaiser.jeonnamculturemap`)
- `domain/`: 프레임워크 독립 도메인 모델(`Store`, `StoreCategory`, `CardIssuerFilter`, `PolicyInfo`, `JeonnamSigungu`), `StoreRepository` 인터페이스, 순수 유틸(`StoreClusterer`, `DistanceCalculator`, `CultureCardDeadlineCalculator`)
- `data/`: Room 로컬 DB(`local/`), DataStore 환경설정(`preferences/`), 원격 동기화(`sync/`), 저장소 구현(`repository/`)
- `di/`: Hilt `SingletonComponent` 모듈(`AppModule`, `RepositoryBindingsModule`)
- `ui/`: Jetpack Compose 화면(`main/`, `map/`, `search/`, `detail/`, `guide/`, `menu/`, `splash/`, `common/`, `theme/`)

## 로컬 DB 2중 분리 불변 규칙
- `AppDatabase` (`culture_stores.db`: `StoreEntity`)와 `UserActivityDatabase` (`culture_user_activity.db`: 북마크·최근검색·메모)는 반드시 분리 유지합니다.
- 원격 동기화는 `StoreDao.replaceAllStores()`로 `stores` 테이블을 통째로 교체하므로, 사용자 데이터를 `AppDatabase`에 합치면 동기화 시 유실됩니다.
- `StoreEntity` 검색은 정규화된 `searchIndex` 기반 `LIKE` 쿼리를 사용하며, 새 필드 추가 시 `StoreEntity.buildSearchIndex()`와 `app/schemas/` 변경 여부를 함께 점검합니다.

## 원격 동기화 및 보안·무결성 규칙 (`data/sync/`)
- `StoreSyncManager`의 3단계 방어 로직을 우회하거나 약화하지 않습니다:
  1. `manifest.json`의 `If-None-Match`(ETag/304) 및 `schemaVersion` 범위 검사
  2. `manifest`/`dataFile`의 리다이렉트 포함 동일 출처(scheme/host/port) 검증 및 크기 상한(`DEFAULT_MAX_MANIFEST_BYTES = 1MB`, `DEFAULT_MAX_BUNDLE_BYTES = 20MB`, GZIP 해제 `DEFAULT_MAX_UNCOMPRESSED_BYTES = 100MB`) 검사
  3. 다운로드 중 스트리밍 SHA-256 무결성 검증 및 빈 목록(`dtos.isEmpty()`) 방어 후 Room 반영
- `StoreSyncManager`는 `syncMutex`로 동시 실행을 직렬화하며, `CancellationException`은 절대 삼키지 않고 재전파합니다.
- `app/proguard-rules.pro`의 `data.sync.**` 및 `com.kakao.vectormap.**` keep 규칙을 유지합니다(릴리스 `isMinifyEnabled = true` 환경에서 직렬화/지도 크래시 방지).

## Compose, ViewModel 및 카카오맵 v2 규칙
- `MainActivity`는 `enableEdgeToEdge()`를 사용하므로 상단/하단 오버레이 및 시트 UI에 `statusBarsPadding()` / `navigationBarsPadding()` 등 WindowInsets 처리를 누락하지 않습니다.
- `MainMapViewModel`의 상태는 `StateFlow` + `SharingStarted.WhileSubscribed(5000)`로 노출하고, Compose에서는 `collectAsStateWithLifecycle()`으로 수집합니다.
- 지도 영역·줌 재조회(`_viewport.debounce(250)`, 광역 시·군 배지 줌에서 목록 시트 미표시 시 `observeStoreCountInBounds` 경량 COUNT 조회) 및 검색 디바운스(`_searchQuery.debounce(150)`) 패턴을 유지합니다.
- 카메라 이동/줌 제어는 `KakaoMapContainer`가 직접 ViewModel을 참조하지 않고 `CameraMoveCommand` / `ZoomStepCommand` 단발성 ID 커맨드와 `consume*Command(id)` 콜백으로 처리합니다.
- `KakaoMapContainer`에서는 `BuildConfig.KAKAO_NATIVE_APP_KEY`가 비어 있을 때 크래시 대신 `MissingMapKeyPlaceholder`를 표시하고, `LifecycleEventObserver` + `retryNonce` + `MapOverlayController` 생명주기 정리(`pause`/`finish`/`clear`) 순서를 유지합니다.
