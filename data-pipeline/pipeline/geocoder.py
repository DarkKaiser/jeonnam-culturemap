"""카카오 로컬 API 기반 다단계 폴백 지오코더 및 SQLite WAL 영속 캐시."""

from __future__ import annotations

from contextlib import contextmanager
import json
import logging
import re
import sqlite3
import threading
import time
import weakref
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Callable, Iterable, Iterator, Optional

import requests

from pipeline.normalizer import (
    OFFICIAL_METRO_PREFIX,
    NormalizedStore,
    _strip_metro_prefixes,
    clean_text,
)

logger = logging.getLogger(__name__)

_KST = timezone(timedelta(hours=9))
DEFAULT_GEOCODE_CACHE_DB_NAME = "geocode_cache.db"

JEONNAM_LAT_MIN = 33.8
JEONNAM_LAT_MAX = 35.6
JEONNAM_LNG_MIN = 125.0
JEONNAM_LNG_MAX = 128.0

FAIL_REASON_EMPTY_ADDRESS = "empty_address"
FAIL_REASON_NO_RESULT = "no_result"
FAIL_REASON_TRANSIENT_ERROR = "transient_error"
FAIL_REASON_AUTH_ERROR = "auth_error"
FAIL_REASON_NOOP_GEOCODER = "noop_geocoder"
FAIL_REASON_OUT_OF_BOUNDS = "out_of_bounds"

FAIL_REASON_LABELS: dict[str, str] = {
    FAIL_REASON_EMPTY_ADDRESS: "주소 없음",
    FAIL_REASON_NO_RESULT: "검색 결과 없음",
    FAIL_REASON_TRANSIENT_ERROR: "일시 API 오류",
    FAIL_REASON_AUTH_ERROR: "API 인증/권한 오류",
    FAIL_REASON_NOOP_GEOCODER: "지오코더 비활성",
    FAIL_REASON_OUT_OF_BOUNDS: "전남 좌표 범위 이탈",
}

DEFAULT_MAX_CONSECUTIVE_TRANSIENT_ERRORS = 10
_MAX_TRANSIENT_PER_STORE = 2


class GeocodeAuthError(RuntimeError):
    """카카오 로컬 API 인증/권한 오류(401/403)로 즉시 중단이 필요함을 나타내는 예외."""

_PAREN_RE = re.compile(r"\([^)]*\)")
_FLOOR_UNIT_RE = re.compile(
    r"(?:(?:^|\s|(?<=[가-힣A-Za-z]))지하\s*\d+층"
    r"|(?:^|\s|(?<=[가-힣]))[Bb]\d+(?:,\d+)*층"
    r"|(?<!\d)\d+(?:,\d+)*층"
    r"|(?<![\d-])\d+(?:,\d+)*호(?:실)?(?=$|[\s,.)/])"
    r"|(?<![\d-])\d+동\s*\d+호(?:실)?(?=$|[\s,.)/])"
    r"|외\s*\d+필지|외\s*\d+-\d+).*$"
)
_ROAD_CORE_RE = re.compile(
    r"([가-힣0-9]+(?:시|군)(?:\s+[가-힣0-9]+(?:읍|면))?\s+[가-힣A-Za-z0-9·\s]+?(?:(?:대로|로)\s*\d+번?길|(?:대로|로|길))\s*\d+(?:-\d+)?)"
)
_LOT_CORE_RE = re.compile(
    r"([가-힣0-9]+(?:시|군)(?:\s+[가-힣0-9]+(?:읍|면))?\s+[가-힣0-9]+(?:동|리|가)\s+(?:산\s*)?\d+(?:-\d+)?)"
)
_CORP_PREFIX_RE = re.compile(
    r"^(?:\(주\)|\(사\)|\(유\)|\(재\)|주식회사|유한회사|사단법인|재단법인)\s*"
)
_KNOWN_ADDRESS_TYPOS: tuple[tuple[str, str], ...] = (
    ("무안군 상향읍", "무안군 삼향읍"),
    ("강진군 성전명", "강진군 성전면"),
    ("여수시 웅천 중앙로", "여수시 웅천중앙로"),
    ("무안군 일로읍 오룡교율고", "무안군 일로읍 오룡교육로"),
    ("진도군 진동남동1길", "진도군 진도읍 남동1길"),
    ("보성군 조성읍", "보성군 조성면"),
    ("장성군 삼계면 능선올", "장성군 삼계면 능성로"),
)


@dataclass(frozen=True)
class GeocodeResult:
    latitude: Optional[float]
    longitude: Optional[float]
    stage: str
    matched_query: str = ""
    from_cache: bool = False
    fail_reason_code: str = ""
    fail_reason_detail: str = ""
    attempted_queries: tuple[str, ...] = ()

    @property
    def ok(self) -> bool:
        return self.latitude is not None and self.longitude is not None


@dataclass
class GeocodeStats:
    total: int = 0
    geocoded: int = 0
    failed: int = 0
    cache_hits: int = 0
    api_calls: int = 0
    manual_used: int = 0
    transient_errors: int = 0
    failures: list[dict] = field(default_factory=list)


class GeocodeCache:
    """SQLite WAL 영속 지오코딩 캐시 (성공 좌표 + 영구 실패 쿨다운 관리)."""

    def __init__(self, db_path: Path) -> None:
        self.db_path = db_path
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()
        self._init_db()

    @contextmanager
    def _connect(self) -> Iterator[sqlite3.Connection]:
        conn = sqlite3.connect(str(self.db_path), timeout=30.0)
        try:
            conn.execute("PRAGMA synchronous=NORMAL")
            with conn:
                yield conn
        finally:
            conn.close()

    def _init_db(self) -> None:
        try:
            with self._connect() as conn:
                conn.execute("PRAGMA journal_mode=WAL")
                conn.execute(
                    """
                    CREATE TABLE IF NOT EXISTS geocode_cache (
                        cache_key TEXT PRIMARY KEY,
                        latitude REAL,
                        longitude REAL,
                        stage TEXT NOT NULL DEFAULT '',
                        matched_query TEXT NOT NULL DEFAULT '',
                        fail_reason_code TEXT NOT NULL DEFAULT '',
                        updated_at TEXT NOT NULL
                    )
                    """
                )
        except sqlite3.DatabaseError as exc:
            logger.warning("지오코딩 캐시 DB 손상 감지(%s) — 백업 후 재생성합니다.", exc)
            backup = self.db_path.with_suffix(
                f".corrupt.{datetime.now(_KST).strftime('%Y%m%d%H%M%S')}"
            )
            try:
                if self.db_path.exists():
                    self.db_path.replace(backup)
            except OSError:
                pass
            for sidecar_suffix in ("-wal", "-shm"):
                sidecar = Path(f"{self.db_path}{sidecar_suffix}")
                try:
                    if sidecar.exists():
                        sidecar.unlink()
                except OSError:
                    pass
            with self._connect() as conn:
                conn.execute("PRAGMA journal_mode=WAL")
                conn.execute(
                    """
                    CREATE TABLE IF NOT EXISTS geocode_cache (
                        cache_key TEXT PRIMARY KEY,
                        latitude REAL,
                        longitude REAL,
                        stage TEXT NOT NULL DEFAULT '',
                        matched_query TEXT NOT NULL DEFAULT '',
                        fail_reason_code TEXT NOT NULL DEFAULT '',
                        updated_at TEXT NOT NULL
                    )
                    """
                )

    @staticmethod
    def _row_to_result(
        row: tuple,
        *,
        retry_failed_days: int,
        now_kst: datetime,
    ) -> Optional[GeocodeResult]:
        lat, lng, stage, matched_query, fail_code, updated_at = row
        if lat is not None and lng is not None:
            return GeocodeResult(
                latitude=float(lat),
                longitude=float(lng),
                stage=stage or "cache",
                matched_query=matched_query or "",
                from_cache=True,
            )
        if retry_failed_days <= 0:
            return None
        try:
            dt = datetime.fromisoformat(updated_at)
            if dt.tzinfo is None:
                dt = dt.replace(tzinfo=_KST)
            if now_kst - dt >= timedelta(days=retry_failed_days):
                return None
        except ValueError:
            return None
        return GeocodeResult(
            latitude=None,
            longitude=None,
            stage=stage or "failed_cache",
            matched_query=matched_query or "",
            from_cache=True,
            fail_reason_code=fail_code or FAIL_REASON_NO_RESULT,
            fail_reason_detail="실패 캐시 쿨다운 적용",
        )

    def get(
        self,
        cache_key: str,
        *,
        retry_failed_days: int = 14,
    ) -> Optional[GeocodeResult]:
        with self._lock, self._connect() as conn:
            row = conn.execute(
                """
                SELECT latitude, longitude, stage, matched_query, fail_reason_code, updated_at
                FROM geocode_cache
                WHERE cache_key = ?
                """,
                (cache_key,),
            ).fetchone()
        if row is None:
            return None
        return self._row_to_result(
            row, retry_failed_days=retry_failed_days, now_kst=datetime.now(_KST)
        )

    def get_many(
        self,
        cache_keys: Iterable[str],
        *,
        retry_failed_days: int = 14,
    ) -> dict[str, GeocodeResult]:
        unique_keys = list(dict.fromkeys(k for k in cache_keys if k))
        if not unique_keys:
            return {}
        now_kst = datetime.now(_KST)
        found: dict[str, GeocodeResult] = {}
        chunk_size = 500
        with self._lock, self._connect() as conn:
            for idx in range(0, len(unique_keys), chunk_size):
                chunk = unique_keys[idx : idx + chunk_size]
                placeholders = ",".join("?" for _ in chunk)
                rows = conn.execute(
                    f"""
                    SELECT cache_key, latitude, longitude, stage, matched_query, fail_reason_code, updated_at
                    FROM geocode_cache
                    WHERE cache_key IN ({placeholders})
                    """,
                    chunk,
                ).fetchall()
                for row in rows:
                    res = self._row_to_result(
                        row[1:], retry_failed_days=retry_failed_days, now_kst=now_kst
                    )
                    if res is not None:
                        found[row[0]] = res
        return found

    def put_batch(self, items: list[tuple[str, GeocodeResult]]) -> None:
        if not items:
            return
        now_iso = datetime.now(_KST).isoformat(timespec="seconds")
        rows = [
            (
                key,
                res.latitude,
                res.longitude,
                res.stage,
                res.matched_query,
                res.fail_reason_code,
                now_iso,
            )
            for key, res in items
        ]
        with self._lock, self._connect() as conn:
            conn.executemany(
                """
                INSERT INTO geocode_cache (
                    cache_key, latitude, longitude, stage, matched_query, fail_reason_code, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(cache_key) DO UPDATE SET
                    latitude = excluded.latitude,
                    longitude = excluded.longitude,
                    stage = excluded.stage,
                    matched_query = excluded.matched_query,
                    fail_reason_code = excluded.fail_reason_code,
                    updated_at = excluded.updated_at
                """,
                rows,
            )


class BaseGeocoderClient:
    """지오코딩 API 클라이언트 인터페이스."""

    def search_address(self, query: str) -> tuple[Optional[tuple[float, float]], bool]:
        """((lat, lng) 또는 None, transient_error 여부) 반환."""
        raise NotImplementedError

    def search_keyword(
        self, query: str, *, expected_sigungu: str
    ) -> tuple[Optional[tuple[float, float]], bool]:
        raise NotImplementedError

    def search_candidates(
        self, query: str, *, sigungu: str = "", limit: int = 5
    ) -> tuple[list[dict[str, Any]], bool]:
        """관리자 UI 좌표 보정용 후보 목록((후보 리스트, transient_error 여부)) 반환."""
        return [], False

    def close_current_thread_session(self) -> None:
        """현재 스레드에 바인딩된 HTTP 세션 리소스를 정리한다."""

    def close(self) -> None:
        """클라이언트가 보유한 모든 HTTP 세션 리소스를 정리한다."""


class NoOpGeocoderClient(BaseGeocoderClient):
    def search_address(self, query: str) -> tuple[Optional[tuple[float, float]], bool]:
        return None, False

    def search_keyword(
        self, query: str, *, expected_sigungu: str
    ) -> tuple[Optional[tuple[float, float]], bool]:
        return None, False


class KakaoGeocoderClient(BaseGeocoderClient):
    """카카오 로컬 API 주소 검색 + 키워드 폴백 클라이언트."""

    ADDRESS_URL = "https://dapi.kakao.com/v2/local/search/address.json"
    KEYWORD_URL = "https://dapi.kakao.com/v2/local/search/keyword.json"

    def __init__(
        self,
        rest_api_key: str,
        *,
        timeout_seconds: float = 8.0,
        delay_seconds: float = 0.08,
        session: Optional[requests.Session] = None,
    ) -> None:
        self.rest_api_key = rest_api_key.strip()
        self.timeout_seconds = timeout_seconds
        self.delay_seconds = max(0.0, float(delay_seconds))
        self._injected_session = session
        self._thread_local = threading.local()
        self._sessions_lock = threading.Lock()
        self._tracked_sessions: set[requests.Session] = set()
        self._headers = {"Authorization": f"KakaoAK {self.rest_api_key}"}

    def _close_session_obj(self, sess: requests.Session) -> None:
        with self._sessions_lock:
            self._tracked_sessions.discard(sess)
        try:
            sess.close()
        except Exception:
            pass

    def _get_session(self) -> requests.Session:
        if self._injected_session is not None:
            return self._injected_session
        sess = getattr(self._thread_local, "session", None)
        if sess is None:
            sess = requests.Session()
            self._thread_local.session = sess
            with self._sessions_lock:
                self._tracked_sessions.add(sess)
            weakref.finalize(threading.current_thread(), self._close_session_obj, sess)
        return sess

    def close_current_thread_session(self) -> None:
        if self._injected_session is not None:
            return
        sess = getattr(self._thread_local, "session", None)
        if sess is not None:
            self._thread_local.session = None
            self._close_session_obj(sess)

    def close(self) -> None:
        if self._injected_session is not None:
            return
        with self._sessions_lock:
            sessions = list(self._tracked_sessions)
            self._tracked_sessions.clear()
        self._thread_local = threading.local()
        for sess in sessions:
            try:
                sess.close()
            except Exception:
                pass

    def _get_json(self, url: str, params: dict) -> tuple[Optional[dict], bool]:
        for attempt in range(2):
            if self.delay_seconds > 0:
                time.sleep(self.delay_seconds)
            try:
                resp = self._get_session().get(
                    url,
                    params=params,
                    headers=self._headers,
                    timeout=self.timeout_seconds,
                )
                if resp.status_code == 200:
                    return resp.json(), False
                if resp.status_code in (401, 403):
                    logger.error(
                        "카카오 로컬 API 인증/권한 오류 (status=%d) — KAKAO_REST_API_KEY 및 API 활성화 상태를 확인하세요.",
                        resp.status_code,
                    )
                    raise GeocodeAuthError(
                        f"카카오 로컬 API 인증/권한 오류 (HTTP {resp.status_code}) — KAKAO_REST_API_KEY 및 API 활성화 상태를 확인하세요."
                    )
                if resp.status_code >= 500 or resp.status_code == 429:
                    if attempt == 0:
                        time.sleep(0.5)
                        continue
                    return None, True
                logger.warning(
                    "카카오 로컬 API 비정상 응답 (status=%d, query=%s)",
                    resp.status_code,
                    params.get("query", ""),
                )
                return None, False
            except (requests.RequestException, ValueError) as exc:
                if attempt == 0:
                    time.sleep(0.4)
                    continue
                logger.warning("카카오 로컬 API 요청 실패: %s", exc)
                return None, True
        return None, True

    def search_address(self, query: str) -> tuple[Optional[tuple[float, float]], bool]:
        data, transient = self._get_json(self.ADDRESS_URL, {"query": query, "size": 5})
        if transient or not data:
            return None, transient
        docs = data.get("documents") or []
        for doc in docs:
            addr_type = str(doc.get("address_type") or "").upper()
            # 읍·면·동 중심점 오매핑(REGION) 차단
            if addr_type == "REGION":
                continue
            try:
                lat = float(doc["y"])
                lng = float(doc["x"])
            except (KeyError, TypeError, ValueError):
                continue
            return (lat, lng), False
        return None, False

    def search_keyword(
        self, query: str, *, expected_sigungu: str
    ) -> tuple[Optional[tuple[float, float]], bool]:
        data, transient = self._get_json(self.KEYWORD_URL, {"query": query, "size": 5})
        if transient or not data:
            return None, transient
        docs = data.get("documents") or []
        short_sg = expected_sigungu[:-1] if len(expected_sigungu) >= 2 else expected_sigungu
        for doc in docs:
            addr_text = " ".join(
                filter(
                    None,
                    [
                        str(doc.get("road_address_name") or ""),
                        str(doc.get("address_name") or ""),
                    ],
                )
            )
            if expected_sigungu and expected_sigungu != "전남 외":
                if expected_sigungu not in addr_text and f"전남 {short_sg}" not in addr_text:
                    continue
            try:
                lat = float(doc["y"])
                lng = float(doc["x"])
            except (KeyError, TypeError, ValueError):
                continue
            return (lat, lng), False
        return None, False

    def search_candidates(
        self, query: str, *, sigungu: str = "", limit: int = 5
    ) -> tuple[list[dict[str, Any]], bool]:
        q = clean_text(query)
        if not q:
            return [], False
        limit = max(1, min(10, int(limit)))

        candidates: list[dict[str, Any]] = []
        seen_keys: set[tuple[str, float, float]] = set()
        had_transient = False

        # 1. 키워드(장소) 검색 우선 — 상호명/건물명 검색 시 가장 직관적인 후보 제공
        kw_data, kw_transient = self._get_json(self.KEYWORD_URL, {"query": q, "size": limit})
        if kw_transient:
            had_transient = True
        elif kw_data:
            for doc in kw_data.get("documents") or []:
                try:
                    lat = round(float(doc["y"]), 7)
                    lng = round(float(doc["x"]), 7)
                except (KeyError, TypeError, ValueError):
                    continue
                road_addr = clean_text(str(doc.get("road_address_name") or ""))
                lot_addr = clean_text(str(doc.get("address_name") or ""))
                place_name = clean_text(str(doc.get("place_name") or "")) or road_addr or lot_addr
                addr = road_addr or lot_addr
                dedup_key = (place_name, round(lat, 5), round(lng, 5))
                if dedup_key in seen_keys:
                    continue
                seen_keys.add(dedup_key)
                candidates.append(
                    {
                        "source": "keyword",
                        "placeName": place_name,
                        "roadAddress": road_addr,
                        "lotAddress": lot_addr,
                        "address": addr,
                        "latitude": lat,
                        "longitude": lng,
                        "inJeonnam": _is_valid_jeonnam_coord(lat, lng, sigungu or ""),
                        "categoryName": clean_text(str(doc.get("category_name") or "")),
                    }
                )

        # 2. 주소 검색 보강 — 도로명/지번 주소 직접 입력 시 정확한 건물 좌표 확보
        addr_data, addr_transient = self._get_json(self.ADDRESS_URL, {"query": q, "size": limit})
        if addr_transient:
            had_transient = True
        elif addr_data:
            for doc in addr_data.get("documents") or []:
                addr_type = str(doc.get("address_type") or "").upper()
                if addr_type == "REGION":
                    continue
                try:
                    lat = round(float(doc["y"]), 7)
                    lng = round(float(doc["x"]), 7)
                except (KeyError, TypeError, ValueError):
                    continue
                road_obj = doc.get("road_address") or {}
                lot_obj = doc.get("address") or {}
                road_addr = clean_text(str(road_obj.get("address_name") or ""))
                lot_addr = clean_text(str(lot_obj.get("address_name") or doc.get("address_name") or ""))
                building = clean_text(str(road_obj.get("building_name") or ""))
                addr = road_addr or lot_addr
                place_name = building or addr
                dedup_key = (place_name, round(lat, 5), round(lng, 5))
                if dedup_key in seen_keys:
                    continue
                seen_keys.add(dedup_key)
                candidates.append(
                    {
                        "source": "address",
                        "placeName": place_name,
                        "roadAddress": road_addr,
                        "lotAddress": lot_addr,
                        "address": addr,
                        "latitude": lat,
                        "longitude": lng,
                        "inJeonnam": _is_valid_jeonnam_coord(lat, lng, sigungu or ""),
                        "categoryName": "도로명/지번 주소",
                    }
                )

        if not candidates:
            return [], had_transient

        short_sg = sigungu[:-1] if len(sigungu) >= 2 else sigungu

        def _rank(item: dict[str, Any]) -> tuple[int, int, int]:
            addr_text = f"{item['roadAddress']} {item['lotAddress']}"
            sg_match = 0
            if sigungu and (sigungu in addr_text or (short_sg and f"전남 {short_sg}" in addr_text)):
                sg_match = 1
            return (
                0 if sg_match else 1,
                0 if item["inJeonnam"] else 1,
                0 if item["source"] == "keyword" else 1,
            )

        candidates.sort(key=_rank)
        return candidates[:limit], False


def _apply_typos(text: str, extra_typos: tuple[tuple[str, str], ...] = ()) -> str:
    result = text
    for wrong, right in (*_KNOWN_ADDRESS_TYPOS, *extra_typos):
        if wrong in result:
            result = result.replace(wrong, right)
    return result


def _strip_floor_and_parens(address: str) -> str:
    cleaned = _PAREN_RE.sub(" ", address)
    cleaned = _FLOOR_UNIT_RE.sub("", cleaned)
    return clean_text(cleaned)


def _is_valid_jeonnam_coord(lat: float, lng: float, sigungu: str) -> bool:
    if sigungu == "전남 외":
        return 33.0 <= lat <= 38.7 and 124.5 <= lng <= 132.0
    return JEONNAM_LAT_MIN <= lat <= JEONNAM_LAT_MAX and JEONNAM_LNG_MIN <= lng <= JEONNAM_LNG_MAX


def load_extra_typos(typos_path: Optional[Path]) -> tuple[tuple[str, str], ...]:
    if not typos_path or not typos_path.exists():
        return ()
    try:
        data = json.loads(typos_path.read_text(encoding="utf-8"))
        if isinstance(data, dict):
            return tuple((str(k), str(v)) for k, v in data.items() if k and v)
    except (OSError, json.JSONDecodeError) as exc:
        logger.warning("외부 오타 사전(%s) 로드 실패: %s", typos_path, exc)
    return ()


class StoreGeocoder:
    """다단계 폴백(주소 정규화 -> 오타 보정 -> 핵심 도로/지번 -> 키워드 폴백) 지오코더."""

    def __init__(
        self,
        client: BaseGeocoderClient,
        cache: Optional[GeocodeCache] = None,
        *,
        checkpoint_every: int = 100,
        retry_failed_days: int = 14,
        typos_path: Optional[Path] = None,
        max_consecutive_transient_errors: int = DEFAULT_MAX_CONSECUTIVE_TRANSIENT_ERRORS,
    ) -> None:
        self.client = client
        self.cache = cache
        self.checkpoint_every = max(1, int(checkpoint_every))
        self.retry_failed_days = int(retry_failed_days)
        self.extra_typos = load_extra_typos(typos_path)
        self.max_consecutive_transient_errors = max(0, int(max_consecutive_transient_errors))

    @staticmethod
    def build_cache_key(sigungu: str, address: str, name: str) -> str:
        return f"{clean_text(sigungu)}|{clean_text(address)}|{clean_text(name)}"

    def close_current_thread_session(self) -> None:
        self.client.close_current_thread_session()

    def close(self) -> None:
        self.client.close()

    def geocode_one(
        self,
        store: NormalizedStore,
        *,
        bypass_cache: bool = False,
        retry_failed_days: Optional[int] = None,
        write_cache: bool = True,
    ) -> tuple[GeocodeResult, int]:
        """단건 지오코딩 수행 후 (GeocodeResult, API 호출 횟수) 반환."""
        if not store.address.strip():
            return (
                GeocodeResult(
                    latitude=None,
                    longitude=None,
                    stage="empty",
                    fail_reason_code=FAIL_REASON_EMPTY_ADDRESS,
                    fail_reason_detail="주소 정보가 비어 있습니다.",
                ),
                0,
            )

        if isinstance(self.client, NoOpGeocoderClient):
            return (
                GeocodeResult(
                    latitude=None,
                    longitude=None,
                    stage="noop",
                    fail_reason_code=FAIL_REASON_NOOP_GEOCODER,
                    fail_reason_detail="KAKAO_REST_API_KEY가 설정되지 않았습니다.",
                ),
                0,
            )

        cache_key = self.build_cache_key(store.sigungu, store.address, store.name)
        eff_retry_days = self.retry_failed_days if retry_failed_days is None else retry_failed_days
        if self.cache is not None and not bypass_cache:
            cached = self.cache.get(cache_key, retry_failed_days=eff_retry_days)
            if cached is not None:
                return cached, 0

        attempted: list[str] = []
        api_calls = 0
        had_transient = False
        transient_streak = 0
        had_out_of_bounds = False

        # 1단계: 정규화 주소 / 오타 보정 / 괄호·층수 제거 / 핵심 도로명·지번
        raw_addr = clean_text(store.address)
        fixed_addr = _apply_typos(raw_addr, self.extra_typos)
        stripped_addr = _strip_floor_and_parens(fixed_addr)
        body = _strip_metro_prefixes(stripped_addr)

        address_candidates: list[tuple[str, str]] = [
            ("stage1_official", raw_addr),
        ]
        if fixed_addr != raw_addr:
            address_candidates.append(("stage2_typo_fixed", fixed_addr))
        if stripped_addr and stripped_addr != fixed_addr:
            address_candidates.append(("stage3_stripped", stripped_addr))

        m_road = _ROAD_CORE_RE.search(body)
        if m_road:
            road_q = f"{OFFICIAL_METRO_PREFIX} {m_road.group(1)}"
            address_candidates.append(("stage3_core_road", road_q))
        m_lot = _LOT_CORE_RE.search(body)
        if m_lot:
            lot_q = f"{OFFICIAL_METRO_PREFIX} {m_lot.group(1)}"
            address_candidates.append(("stage3_core_lot", lot_q))

        seen_q: set[str] = set()
        for stage_name, query in address_candidates:
            q = clean_text(query)
            if not q or q in seen_q:
                continue
            seen_q.add(q)
            attempted.append(q)
            api_calls += 1
            try:
                coords, transient = self.client.search_address(q)
            except GeocodeAuthError as exc:
                return (
                    GeocodeResult(
                        latitude=None,
                        longitude=None,
                        stage="auth_error",
                        fail_reason_code=FAIL_REASON_AUTH_ERROR,
                        fail_reason_detail=str(exc),
                        attempted_queries=tuple(attempted),
                    ),
                    api_calls,
                )
            if transient:
                had_transient = True
                transient_streak += 1
                if transient_streak >= _MAX_TRANSIENT_PER_STORE:
                    break
                continue
            transient_streak = 0
            if coords is not None:
                lat, lng = coords
                if _is_valid_jeonnam_coord(lat, lng, store.sigungu):
                    res = GeocodeResult(
                        latitude=round(lat, 7),
                        longitude=round(lng, 7),
                        stage=stage_name,
                        matched_query=q,
                        attempted_queries=tuple(attempted),
                    )
                    if write_cache and self.cache is not None:
                        self.cache.put_batch([(cache_key, res)])
                    return res, api_calls
                had_out_of_bounds = True

        # 2단계: 키워드 폴백 (시·군 + 상호명)
        clean_name = clean_text(_CORP_PREFIX_RE.sub("", _PAREN_RE.sub(" ", store.name)))
        kw_candidates: list[str] = []
        if store.sigungu and store.sigungu != "전남 외":
            kw_candidates.append(f"{store.sigungu} {store.name}")
            if clean_name and clean_name != store.name:
                kw_candidates.append(f"{store.sigungu} {clean_name}")
        else:
            kw_candidates.append(store.name)

        if transient_streak < _MAX_TRANSIENT_PER_STORE:
            for kw_q in kw_candidates:
                q = clean_text(kw_q)
                if not q or q in seen_q:
                    continue
                seen_q.add(q)
                attempted.append(f"[KW] {q}")
                api_calls += 1
                try:
                    coords, transient = self.client.search_keyword(
                        q, expected_sigungu=store.sigungu
                    )
                except GeocodeAuthError as exc:
                    return (
                        GeocodeResult(
                            latitude=None,
                            longitude=None,
                            stage="auth_error",
                            fail_reason_code=FAIL_REASON_AUTH_ERROR,
                            fail_reason_detail=str(exc),
                            attempted_queries=tuple(attempted),
                        ),
                        api_calls,
                    )
                if transient:
                    had_transient = True
                    transient_streak += 1
                    if transient_streak >= _MAX_TRANSIENT_PER_STORE:
                        break
                    continue
                transient_streak = 0
                if coords is not None:
                    lat, lng = coords
                    if _is_valid_jeonnam_coord(lat, lng, store.sigungu):
                        res = GeocodeResult(
                            latitude=round(lat, 7),
                            longitude=round(lng, 7),
                            stage="stage4_keyword",
                            matched_query=q,
                            attempted_queries=tuple(attempted),
                        )
                        if write_cache and self.cache is not None:
                            self.cache.put_batch([(cache_key, res)])
                        return res, api_calls
                    had_out_of_bounds = True

        if had_transient:
            return (
                GeocodeResult(
                    latitude=None,
                    longitude=None,
                    stage="transient_error",
                    fail_reason_code=FAIL_REASON_TRANSIENT_ERROR,
                    fail_reason_detail="지오코딩 API 일시 오류가 발생했습니다.",
                    attempted_queries=tuple(attempted),
                ),
                api_calls,
            )

        if had_out_of_bounds:
            oob_res = GeocodeResult(
                latitude=None,
                longitude=None,
                stage="out_of_bounds",
                fail_reason_code=FAIL_REASON_OUT_OF_BOUNDS,
                fail_reason_detail="검색된 좌표가 전남 영역 범위를 벗어났습니다.",
                attempted_queries=tuple(attempted),
            )
            if write_cache and self.cache is not None:
                self.cache.put_batch([(cache_key, oob_res)])
            return oob_res, api_calls

        fail_res = GeocodeResult(
            latitude=None,
            longitude=None,
            stage="failed",
            fail_reason_code=FAIL_REASON_NO_RESULT,
            fail_reason_detail="주소 및 키워드 검색에서 일치하는 좌표를 찾지 못했습니다.",
            attempted_queries=tuple(attempted),
        )
        if write_cache and self.cache is not None:
            self.cache.put_batch([(cache_key, fail_res)])
        return fail_res, api_calls

    def search_candidates(
        self, query: str, *, sigungu: str = "", limit: int = 5
    ) -> dict[str, Any]:
        """관리자 드로어 좌표 보정용 카카오 주소·장소 후보를 조회한다."""
        q = clean_text(query)
        if not q:
            raise ValueError("검색할 상호명 또는 주소를 입력해 주세요.")
        if isinstance(self.client, NoOpGeocoderClient):
            return {
                "available": False,
                "transientError": False,
                "query": q,
                "message": "KAKAO_REST_API_KEY가 설정되지 않아 후보 검색을 사용할 수 없습니다.",
                "items": [],
            }
        try:
            items, transient = self.client.search_candidates(q, sigungu=sigungu, limit=limit)
        except GeocodeAuthError as exc:
            return {
                "available": True,
                "transientError": True,
                "query": q,
                "message": str(exc),
                "items": [],
            }
        if transient and not items:
            return {
                "available": True,
                "transientError": True,
                "query": q,
                "message": "카카오 로컬 API 일시 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.",
                "items": [],
            }
        return {
            "available": True,
            "transientError": False,
            "query": q,
            "message": "",
            "items": items,
        }

    def geocode_stores(
        self,
        stores: Iterable[NormalizedStore],
        *,
        manual_coords: Optional[dict[str, tuple[float, float]]] = None,
        bypass_cache: bool = False,
        progress_callback: Optional[Callable[[int, int], None]] = None,
        stop_event: Optional[threading.Event] = None,
    ) -> tuple[dict[str, GeocodeResult], GeocodeStats]:
        store_list = list(stores)
        stats = GeocodeStats(total=len(store_list))
        results: dict[str, GeocodeResult] = {}
        manual_map = manual_coords or {}

        prefetched_cache: dict[str, GeocodeResult] = {}
        did_prefetch = (
            self.cache is not None
            and not bypass_cache
            and not isinstance(self.client, NoOpGeocoderClient)
        )
        if did_prefetch and self.cache is not None:
            keys_to_lookup = [
                self.build_cache_key(s.sigungu, s.address, s.name)
                for s in store_list
                if s.id not in manual_map and s.address.strip()
            ]
            prefetched_cache = self.cache.get_many(
                keys_to_lookup, retry_failed_days=self.retry_failed_days
            )

        pending_cache: list[tuple[str, GeocodeResult]] = []
        consecutive_transient = 0

        def _flush_cache() -> None:
            if pending_cache and self.cache is not None:
                self.cache.put_batch(pending_cache)
                pending_cache.clear()

        try:
            for idx, store in enumerate(store_list, start=1):
                if stop_event is not None and stop_event.is_set():
                    logger.info(
                        "종료 신호 수신으로 배치 지오코딩을 안전 중단합니다 (%d/%d 처리 완료).",
                        idx - 1,
                        stats.total,
                    )
                    break
                if store.id in manual_map:
                    lat, lng = manual_map[store.id]
                    store.latitude = lat
                    store.longitude = lng
                    results[store.id] = GeocodeResult(
                        latitude=lat,
                        longitude=lng,
                        stage="manual",
                        matched_query="수동 지정 좌표",
                    )
                    stats.geocoded += 1
                    stats.manual_used += 1
                    consecutive_transient = 0
                else:
                    cache_key = self.build_cache_key(store.sigungu, store.address, store.name)
                    cached_hit = prefetched_cache.get(cache_key)
                    if cached_hit is not None:
                        res, calls = cached_hit, 0
                    else:
                        res, calls = self.geocode_one(
                            store,
                            bypass_cache=bypass_cache or did_prefetch,
                            write_cache=False,
                        )
                        if (
                            self.cache is not None
                            and not res.from_cache
                            and res.stage not in ("empty", "noop", "transient_error", "auth_error")
                        ):
                            pending_cache.append((cache_key, res))
                            if did_prefetch and (res.ok or self.retry_failed_days > 0):
                                prefetched_cache[cache_key] = GeocodeResult(
                                    latitude=res.latitude,
                                    longitude=res.longitude,
                                    stage=res.stage,
                                    matched_query=res.matched_query,
                                    from_cache=True,
                                    fail_reason_code=res.fail_reason_code,
                                    fail_reason_detail=res.fail_reason_detail,
                                )
                            if len(pending_cache) >= self.checkpoint_every:
                                _flush_cache()
                    results[store.id] = res
                    stats.api_calls += calls
                    if res.from_cache:
                        stats.cache_hits += 1
                    if res.ok:
                        store.latitude = res.latitude
                        store.longitude = res.longitude
                        stats.geocoded += 1
                        consecutive_transient = 0
                    else:
                        store.latitude = None
                        store.longitude = None
                        stats.failed += 1
                        if res.fail_reason_code == FAIL_REASON_AUTH_ERROR:
                            raise GeocodeAuthError(
                                res.fail_reason_detail
                                or "카카오 로컬 API 인증/권한 오류로 지오코딩을 즉시 중단했습니다."
                            )
                        if res.fail_reason_code == FAIL_REASON_TRANSIENT_ERROR:
                            stats.transient_errors += 1
                            consecutive_transient += 1
                            if (
                                self.max_consecutive_transient_errors > 0
                                and consecutive_transient >= self.max_consecutive_transient_errors
                            ):
                                raise RuntimeError(
                                    f"지오코딩 API 일시 오류가 {consecutive_transient}건 연속 발생하여 작업을 조기 중단했습니다."
                                )
                        else:
                            consecutive_transient = 0
                        stats.failures.append(
                            {
                                "store_id": store.id,
                                "sigungu": store.sigungu,
                                "name": store.name,
                                "category": store.category,
                                "address": store.address,
                                "reason_code": res.fail_reason_code,
                                "reason_detail": res.fail_reason_detail,
                                "attempted_queries": list(res.attempted_queries),
                            }
                        )

                if progress_callback is not None:
                    progress_callback(idx, stats.total)
        finally:
            _flush_cache()

        return results, stats
