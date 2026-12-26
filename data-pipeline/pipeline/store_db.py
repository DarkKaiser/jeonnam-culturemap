"""SQLite(WAL) 기반 전남청년 문화복지카드 사용처 마스터·업로드 이력·정책 설정 저장소."""

from __future__ import annotations

from contextlib import contextmanager
import copy
import csv
import io
import json
import math
import sqlite3
import threading
from datetime import datetime
from pathlib import Path
from typing import Any, Iterator, Optional
from urllib.parse import urlparse

from pipeline.builder import DEFAULT_POLICY_INFO, KST, merge_policy_info
from pipeline.categories import CATEGORY_BY_CODE
from pipeline.geocoder import (
    FAIL_REASON_AUTH_ERROR,
    FAIL_REASON_LABELS,
    FAIL_REASON_NOOP_GEOCODER,
    FAIL_REASON_TRANSIENT_ERROR,
    GeocodeResult,
)
from pipeline.normalizer import (
    NormalizedStore,
    clean_text,
    generate_stable_store_id,
    normalize_address,
    normalize_business_no,
    normalize_phone,
    normalize_sigungu,
)

DEFAULT_DB_FILENAME = "culturemap.db"

_CSV_FORMULA_PREFIXES = ("=", "+", "-", "@", "\t", "\r")


def _sanitize_cell(value: object) -> object:
    """Excel/CSV 수식 인젝션 방지를 위해 위험 접두사 문자열 앞에 ' 를 붙인다."""
    if isinstance(value, str) and value and value[0] in _CSV_FORMULA_PREFIXES:
        return "'" + value
    return value


def _now_kst_iso(now: Optional[datetime] = None) -> str:
    dt = (now or datetime.now(KST)).astimezone(KST)
    return dt.isoformat(timespec="seconds")


def _escape_like(value: str) -> str:
    return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")


def _validate_lat_lng(
    latitude: Optional[float],
    longitude: Optional[float],
    *,
    allow_none: bool = False,
) -> tuple[Optional[float], Optional[float]]:
    if latitude is None and longitude is None:
        if allow_none:
            return None, None
        raise ValueError("위도와 경도를 모두 입력해 주세요.")
    if latitude is None or longitude is None:
        raise ValueError("수동 좌표는 위도와 경도를 함께 입력하거나 모두 비워 주세요.")
    if isinstance(latitude, bool) or isinstance(longitude, bool):
        raise ValueError("유효한 위도/경도 숫자를 입력해 주세요.")
    try:
        lat = float(latitude)
        lng = float(longitude)
    except (TypeError, ValueError) as exc:
        raise ValueError("유효한 위도/경도 숫자를 입력해 주세요.") from exc
    if not (math.isfinite(lat) and math.isfinite(lng)):
        raise ValueError("유효한 위도/경도 숫자를 입력해 주세요.")
    if not (-90.0 <= lat <= 90.0 and -180.0 <= lng <= 180.0):
        raise ValueError("유효하지 않은 위도/경도 범위입니다.")
    return lat, lng


def _validate_policy_updates(merged: dict) -> dict:
    raw_year = merged.get("programYear")
    if isinstance(raw_year, bool):
        raise ValueError("사업 연도는 정수여야 합니다.")
    try:
        year = int(raw_year)
    except (TypeError, ValueError) as exc:
        raise ValueError("사업 연도는 정수여야 합니다.") from exc
    if not (2020 <= year <= 2100):
        raise ValueError("사업 연도는 2020~2100 범위여야 합니다.")
    merged["programYear"] = year

    deadline = str(merged.get("deadlineDate") or "").strip()
    if deadline:
        try:
            datetime.strptime(deadline, "%Y-%m-%d")
        except ValueError as exc:
            raise ValueError("마감일은 YYYY-MM-DD 형식이어야 합니다.") from exc
    merged["deadlineDate"] = deadline

    for url_key in ("gov24Url", "gwangjuBankUrl", "nhCardUrl"):
        val = str(merged.get(url_key) or "").strip()
        if val:
            parsed = urlparse(val)
            if parsed.scheme not in ("http", "https") or not parsed.netloc:
                raise ValueError(f"유효하지 않은 URL입니다 ({url_key}).")
        merged[url_key] = val

    for text_key in (
        "annualAmountText",
        "applicationPeriodText",
        "noticeBanner",
        "gwangjuBankPhone",
        "nhCardPhone",
    ):
        merged[text_key] = str(merged.get(text_key) or "").strip()
    return merged


SCHEMA_SQL = """
CREATE TABLE IF NOT EXISTS stores_master (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    category TEXT NOT NULL,
    raw_category TEXT NOT NULL DEFAULT '',
    sigungu TEXT NOT NULL,
    address TEXT NOT NULL DEFAULT '',
    phone TEXT,
    business_no TEXT,
    support_gwangju INTEGER NOT NULL DEFAULT 0,
    support_nh INTEGER NOT NULL DEFAULT 0,
    latitude REAL,
    longitude REAL,
    status TEXT NOT NULL DEFAULT 'active',
    is_manual_locked INTEGER NOT NULL DEFAULT 0,
    source_note TEXT NOT NULL DEFAULT '',
    geocode_status TEXT NOT NULL DEFAULT 'pending',
    geocode_stage TEXT,
    geocode_matched_query TEXT,
    geocode_fail_reason_code TEXT,
    geocode_fail_reason_detail TEXT,
    first_seen_at TEXT NOT NULL,
    last_updated_at TEXT NOT NULL,
    deleted_at TEXT
);

CREATE TABLE IF NOT EXISTS manual_coordinates (
    store_id TEXT PRIMARY KEY,
    latitude REAL NOT NULL,
    longitude REAL NOT NULL,
    memo TEXT NOT NULL DEFAULT '',
    updated_by TEXT NOT NULL DEFAULT 'admin',
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS import_runs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    run_type TEXT NOT NULL,
    started_at TEXT NOT NULL,
    finished_at TEXT,
    status TEXT NOT NULL DEFAULT 'running',
    filename TEXT NOT NULL DEFAULT '',
    card_scope TEXT NOT NULL DEFAULT '',
    merge_mode TEXT NOT NULL DEFAULT '',
    sigungu_scope TEXT NOT NULL DEFAULT '',
    added_count INTEGER NOT NULL DEFAULT 0,
    updated_count INTEGER NOT NULL DEFAULT 0,
    merged_card_count INTEGER NOT NULL DEFAULT 0,
    removed_count INTEGER NOT NULL DEFAULT 0,
    skipped_count INTEGER NOT NULL DEFAULT 0,
    total_active_count INTEGER NOT NULL DEFAULT 0,
    geocoded_count INTEGER NOT NULL DEFAULT 0,
    geocode_failed_count INTEGER NOT NULL DEFAULT 0,
    geocode_api_calls INTEGER NOT NULL DEFAULT 0,
    geocode_cache_hits INTEGER NOT NULL DEFAULT 0,
    published_version TEXT,
    error_message TEXT
);

CREATE TABLE IF NOT EXISTS import_run_changes (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    run_id INTEGER NOT NULL,
    store_id TEXT NOT NULL,
    change_type TEXT NOT NULL,
    name TEXT NOT NULL,
    category TEXT NOT NULL,
    sigungu TEXT NOT NULL,
    address TEXT NOT NULL DEFAULT '',
    card_summary TEXT NOT NULL DEFAULT '',
    detail TEXT NOT NULL DEFAULT '',
    FOREIGN KEY (run_id) REFERENCES import_runs(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS geocode_failures (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    run_id INTEGER,
    store_id TEXT NOT NULL,
    sigungu TEXT NOT NULL,
    name TEXT NOT NULL,
    category TEXT NOT NULL,
    address TEXT NOT NULL DEFAULT '',
    reason_code TEXT NOT NULL,
    reason_detail TEXT NOT NULL DEFAULT '',
    attempted_queries TEXT NOT NULL DEFAULT '[]',
    occurred_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS app_settings (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_stores_status_sigungu ON stores_master(status, sigungu);
CREATE INDEX IF NOT EXISTS idx_stores_status_category ON stores_master(status, category);
CREATE INDEX IF NOT EXISTS idx_stores_status_cards ON stores_master(status, support_gwangju, support_nh);
CREATE INDEX IF NOT EXISTS idx_stores_status_geo ON stores_master(status, geocode_status);
CREATE INDEX IF NOT EXISTS idx_stores_business_no ON stores_master(business_no) WHERE business_no IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_run_changes_run_type ON import_run_changes(run_id, change_type);
CREATE INDEX IF NOT EXISTS idx_run_changes_store ON import_run_changes(store_id, id DESC);
CREATE INDEX IF NOT EXISTS idx_geo_fail_store ON geocode_failures(store_id, id DESC);
"""


def _row_to_store_dict(row: sqlite3.Row, manual_coord: Optional[tuple[float, float, str]] = None) -> dict[str, Any]:
    cat_code = row["category"]
    cat_obj = CATEGORY_BY_CODE.get(cat_code)
    support_gj = bool(row["support_gwangju"])
    support_nh = bool(row["support_nh"])
    card_types: list[str] = []
    if support_gj:
        card_types.append("GWANGJU_BANK")
    if support_nh:
        card_types.append("NH_CARD")
    if support_gj and support_nh:
        card_label = "공통 (광주·농협)"
    elif support_gj:
        card_label = "광주은행"
    elif support_nh:
        card_label = "농협카드"
    else:
        card_label = "미지정"

    fail_code = row["geocode_fail_reason_code"] or ""
    return {
        "id": row["id"],
        "name": row["name"],
        "category": cat_code,
        "categoryName": cat_obj.display_name if cat_obj else cat_code,
        "rawCategory": row["raw_category"],
        "sigungu": row["sigungu"],
        "address": row["address"],
        "phone": row["phone"],
        "businessNo": row["business_no"],
        "supportGwangju": support_gj,
        "supportNh": support_nh,
        "cardTypes": card_types,
        "cardLabel": card_label,
        "latitude": row["latitude"],
        "longitude": row["longitude"],
        "status": row["status"],
        "isManualLocked": bool(row["is_manual_locked"]),
        "sourceNote": row["source_note"],
        "geocodeStatus": row["geocode_status"],
        "geocodeStage": row["geocode_stage"],
        "geocodeMatchedQuery": row["geocode_matched_query"],
        "geocodeFailReasonCode": fail_code,
        "geocodeFailReasonLabel": FAIL_REASON_LABELS.get(fail_code, fail_code),
        "geocodeFailReasonDetail": row["geocode_fail_reason_detail"] or "",
        "isManualCoord": manual_coord is not None,
        "manualCoordMemo": manual_coord[2] if manual_coord is not None else "",
        "firstSeenAt": row["first_seen_at"],
        "lastUpdatedAt": row["last_updated_at"],
        "deletedAt": row["deleted_at"],
    }


class CultureStoreDB:
    """스레드 안전 SQLite WAL 사용처 마스터 및 관리 이력 저장소."""

    def __init__(self, db_path: Path) -> None:
        self.db_path = db_path
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._stats_cache: Optional[dict[str, Any]] = None
        self._init_schema()

    def invalidate_stats_cache(self) -> None:
        with self._lock:
            self._stats_cache = None

    @contextmanager
    def _connect(self) -> Iterator[sqlite3.Connection]:
        conn = sqlite3.connect(str(self.db_path), timeout=30.0)
        try:
            conn.row_factory = sqlite3.Row
            conn.execute("PRAGMA foreign_keys=ON")
            conn.execute("PRAGMA synchronous=NORMAL")
            with conn:
                yield conn
        finally:
            conn.close()

    def _init_schema(self) -> None:
        with self._lock, self._connect() as conn:
            conn.execute("PRAGMA journal_mode=WAL")
            conn.executescript(SCHEMA_SQL)
            now = _now_kst_iso()
            defaults = {
                "policy_info": json.dumps(DEFAULT_POLICY_INFO, ensure_ascii=False),
                "pending_changes_count": "0",
                "last_published_version": "",
                "last_published_at": "",
            }
            for k, v in defaults.items():
                conn.execute(
                    "INSERT OR IGNORE INTO app_settings(key, value, updated_at) VALUES (?, ?, ?)",
                    (k, v, now),
                )
            # 이전 프로세스의 비정상 종료로 고착된 running 이력을 failed로 안전 복구
            conn.execute(
                """
                UPDATE import_runs
                SET status = 'failed',
                    finished_at = COALESCE(finished_at, ?),
                    error_message = COALESCE(NULLIF(error_message, ''), '서버 재시작으로 작업이 중단되었습니다.')
                WHERE status = 'running'
                """,
                (now,),
            )

    # ------------------------------------------------------------------
    # 설정 / 정책·공지 / 배포 상태
    # ------------------------------------------------------------------
    def _get_setting(self, conn: sqlite3.Connection, key: str, default: str = "") -> str:
        row = conn.execute("SELECT value FROM app_settings WHERE key = ?", (key,)).fetchone()
        return row["value"] if row else default

    def _set_setting(self, conn: sqlite3.Connection, key: str, value: str, now: Optional[str] = None) -> None:
        ts = now or _now_kst_iso()
        conn.execute(
            """
            INSERT INTO app_settings(key, value, updated_at) VALUES (?, ?, ?)
            ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at
            """,
            (key, value, ts),
        )

    def get_policy_info(self) -> dict:
        with self._lock, self._connect() as conn:
            raw = self._get_setting(conn, "policy_info", "{}")
        try:
            parsed = json.loads(raw)
        except json.JSONDecodeError:
            parsed = {}
        return merge_policy_info(parsed)

    def save_policy_info(self, updates: dict) -> dict:
        if not isinstance(updates, dict):
            raise ValueError("정책 설정은 JSON 객체여야 합니다.")
        now = _now_kst_iso()
        with self._lock, self._connect() as conn:
            raw = self._get_setting(conn, "policy_info", "{}")
            try:
                current = json.loads(raw)
            except json.JSONDecodeError:
                current = {}
            merged = merge_policy_info({**merge_policy_info(current), **updates})
            merged = _validate_policy_updates(merged)
            self._set_setting(
                conn, "policy_info", json.dumps(merged, ensure_ascii=False, allow_nan=False), now
            )
            pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0) + 1
            self._set_setting(conn, "pending_changes_count", str(pending), now)
            self._stats_cache = None
        return merged

    def get_publish_state(self) -> dict[str, Any]:
        with self._lock, self._connect() as conn:
            pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0)
            version = self._get_setting(conn, "last_published_version", "")
            published_at = self._get_setting(conn, "last_published_at", "")
        return {
            "pendingChangesCount": pending,
            "lastPublishedVersion": version,
            "lastPublishedAt": published_at,
        }

    def increment_pending_changes(self, delta: int = 1) -> int:
        if delta <= 0:
            return self.get_publish_state()["pendingChangesCount"]
        now = _now_kst_iso()
        with self._lock, self._connect() as conn:
            current = int(self._get_setting(conn, "pending_changes_count", "0") or 0)
            new_val = current + delta
            self._set_setting(conn, "pending_changes_count", str(new_val), now)
            self._stats_cache = None
            return new_val

    def mark_published(
        self,
        *,
        version: str,
        total_active: int,
        geocoded_count: int,
        geocode_failed_count: int,
        snapshot_pending_count: Optional[int] = None,
        now: Optional[datetime] = None,
    ) -> int:
        ts = _now_kst_iso(now)
        with self._lock, self._connect() as conn:
            if snapshot_pending_count is None:
                next_pending = 0
            else:
                cur_pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0)
                next_pending = max(0, cur_pending - max(0, int(snapshot_pending_count)))
            self._set_setting(conn, "pending_changes_count", str(next_pending), ts)
            self._set_setting(conn, "last_published_version", version, ts)
            self._set_setting(conn, "last_published_at", ts, ts)
            cur = conn.execute(
                """
                INSERT INTO import_runs (
                    run_type, started_at, finished_at, status, filename,
                    total_active_count, geocoded_count, geocode_failed_count, published_version
                ) VALUES ('publish', ?, ?, 'success', '앱 번들 배포', ?, ?, ?, ?)
                """,
                (ts, ts, total_active, geocoded_count, geocode_failed_count, version),
            )
            self._stats_cache = None
            return int(cur.lastrowid)

    def get_publish_snapshot(self) -> tuple[int, list[NormalizedStore], dict]:
        """단일 읽기 트랜잭션으로 pending 건수, 활성 매장 목록, 정책 설정을 원자적으로 조회한다."""
        with self._lock, self._connect() as conn:
            pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0)
            raw_policy = self._get_setting(conn, "policy_info", "{}")
            rows = conn.execute(
                """
                SELECT id, name, category, raw_category, sigungu, address, phone,
                       business_no, support_gwangju, support_nh, latitude, longitude
                FROM stores_master
                WHERE status = 'active'
                ORDER BY sigungu ASC, name ASC, id ASC
                """
            ).fetchall()
        try:
            parsed_policy = json.loads(raw_policy)
        except json.JSONDecodeError:
            parsed_policy = {}
        stores = [
            NormalizedStore(
                id=r["id"],
                name=r["name"],
                category=r["category"],
                raw_category=r["raw_category"],
                sigungu=r["sigungu"],
                address=r["address"],
                phone=r["phone"],
                business_no=r["business_no"],
                support_gwangju=bool(r["support_gwangju"]),
                support_nh=bool(r["support_nh"]),
                latitude=r["latitude"],
                longitude=r["longitude"],
            )
            for r in rows
        ]
        return pending, stores, merge_policy_info(parsed_policy)

    # ------------------------------------------------------------------
    # 수동 좌표 관리
    # ------------------------------------------------------------------
    def get_all_manual_coordinates(self) -> dict[str, tuple[float, float]]:
        with self._lock, self._connect() as conn:
            rows = conn.execute(
                "SELECT store_id, latitude, longitude FROM manual_coordinates"
            ).fetchall()
        return {r["store_id"]: (float(r["latitude"]), float(r["longitude"])) for r in rows}

    def set_manual_coordinate(
        self,
        store_id: str,
        latitude: float,
        longitude: float,
        *,
        memo: str = "",
        updated_by: str = "admin",
    ) -> Optional[dict[str, Any]]:
        lat, lng = _validate_lat_lng(latitude, longitude, allow_none=False)
        assert lat is not None and lng is not None
        now = _now_kst_iso()
        with self._lock, self._connect() as conn:
            exists = conn.execute(
                "SELECT id FROM stores_master WHERE id = ?", (store_id,)
            ).fetchone()
            if not exists:
                return None
            conn.execute(
                """
                INSERT INTO manual_coordinates(store_id, latitude, longitude, memo, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(store_id) DO UPDATE SET
                    latitude = excluded.latitude,
                    longitude = excluded.longitude,
                    memo = excluded.memo,
                    updated_by = excluded.updated_by,
                    updated_at = excluded.updated_at
                """,
                (store_id, lat, lng, clean_text(memo), updated_by, now),
            )
            conn.execute(
                """
                UPDATE stores_master
                SET latitude = ?, longitude = ?,
                    geocode_status = 'manual',
                    geocode_stage = 'manual',
                    geocode_matched_query = '수동 지정 좌표',
                    geocode_fail_reason_code = '',
                    geocode_fail_reason_detail = '',
                    last_updated_at = ?
                WHERE id = ?
                """,
                (lat, lng, now, store_id),
            )
            conn.execute("DELETE FROM geocode_failures WHERE store_id = ?", (store_id,))
            pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0) + 1
            self._set_setting(conn, "pending_changes_count", str(pending), now)
            self._stats_cache = None
        return self.get_store(store_id)

    def clear_manual_coordinate(self, store_id: str) -> Optional[dict[str, Any]]:
        now = _now_kst_iso()
        with self._lock, self._connect() as conn:
            exists = conn.execute(
                "SELECT id FROM stores_master WHERE id = ?", (store_id,)
            ).fetchone()
            if not exists:
                return None
            mc_exists = conn.execute(
                "SELECT 1 FROM manual_coordinates WHERE store_id = ?", (store_id,)
            ).fetchone()
            if not mc_exists:
                raise ValueError("수동으로 지정된 좌표가 없는 매장입니다.")
            conn.execute("DELETE FROM manual_coordinates WHERE store_id = ?", (store_id,))
            conn.execute(
                """
                UPDATE stores_master
                SET latitude = NULL, longitude = NULL,
                    geocode_status = 'pending',
                    geocode_stage = NULL,
                    geocode_matched_query = NULL,
                    last_updated_at = ?
                WHERE id = ?
                """,
                (now, store_id),
            )
            pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0) + 1
            self._set_setting(conn, "pending_changes_count", str(pending), now)
            self._stats_cache = None
        return self.get_store(store_id)

    # ------------------------------------------------------------------
    # 사용처 CRUD
    # ------------------------------------------------------------------
    def get_store(self, store_id: str) -> Optional[dict[str, Any]]:
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT * FROM stores_master WHERE id = ?", (store_id,)
            ).fetchone()
            if row is None:
                return None
            mc_row = conn.execute(
                "SELECT latitude, longitude, memo FROM manual_coordinates WHERE store_id = ?",
                (store_id,),
            ).fetchone()
            gf_row = conn.execute(
                """
                SELECT attempted_queries FROM geocode_failures
                WHERE store_id = ?
                ORDER BY id DESC
                LIMIT 1
                """,
                (store_id,),
            ).fetchone()
            change_rows = conn.execute(
                """
                SELECT c.run_id, c.change_type, c.card_summary, c.detail,
                       r.filename, r.finished_at, r.started_at
                FROM import_run_changes c
                LEFT JOIN import_runs r ON r.id = c.run_id
                WHERE c.store_id = ?
                ORDER BY c.id DESC
                LIMIT 10
                """,
                (store_id,),
            ).fetchall()
        mc = (float(mc_row["latitude"]), float(mc_row["longitude"]), mc_row["memo"]) if mc_row else None
        store = _row_to_store_dict(row, mc)
        attempted_queries: list[str] = []
        if gf_row and gf_row["attempted_queries"]:
            try:
                parsed = json.loads(gf_row["attempted_queries"])
                if isinstance(parsed, list):
                    attempted_queries = [str(x) for x in parsed if str(x).strip()]
            except json.JSONDecodeError:
                attempted_queries = []
        store["attemptedQueries"] = attempted_queries
        store["recentChanges"] = [
            {
                "runId": int(cr["run_id"]),
                "changeType": cr["change_type"],
                "cardSummary": cr["card_summary"] or "",
                "detail": cr["detail"] or "",
                "filename": cr["filename"] or "",
                "changedAt": cr["finished_at"] or cr["started_at"] or "",
            }
            for cr in change_rows
        ]
        return store

    def get_all_active_normalized_stores(self) -> list[NormalizedStore]:
        """배포 번들 생성용 active 매장 전체 목록을 반환한다."""
        with self._lock, self._connect() as conn:
            rows = conn.execute(
                """
                SELECT id, name, category, raw_category, sigungu, address, phone,
                       business_no, support_gwangju, support_nh, latitude, longitude
                FROM stores_master
                WHERE status = 'active'
                ORDER BY sigungu ASC, name ASC, id ASC
                """
            ).fetchall()
        return [
            NormalizedStore(
                id=r["id"],
                name=r["name"],
                category=r["category"],
                raw_category=r["raw_category"],
                sigungu=r["sigungu"],
                address=r["address"],
                phone=r["phone"],
                business_no=r["business_no"],
                support_gwangju=bool(r["support_gwangju"]),
                support_nh=bool(r["support_nh"]),
                latitude=r["latitude"],
                longitude=r["longitude"],
            )
            for r in rows
        ]

    def get_all_stores_map(self) -> dict[str, sqlite3.Row]:
        with self._lock, self._connect() as conn:
            rows = conn.execute("SELECT * FROM stores_master").fetchall()
        return {r["id"]: r for r in rows}

    def create_manual_store(
        self,
        *,
        name: str,
        category: str,
        raw_category: str = "",
        sigungu: str = "",
        address: str = "",
        phone: Optional[str] = None,
        business_no: Optional[str] = None,
        support_gwangju: bool = True,
        support_nh: bool = True,
        latitude: Optional[float] = None,
        longitude: Optional[float] = None,
        is_manual_locked: bool = True,
        source_note: str = "관리자 수동 등록",
    ) -> dict[str, Any]:
        cleaned_name = clean_text(name)
        if not cleaned_name:
            raise ValueError("상호명은 필수입니다.")
        if not support_gwangju and not support_nh:
            raise ValueError("최소 1개 이상의 지원 카드사(광주은행 또는 농협카드)를 선택해야 합니다.")
        if category not in CATEGORY_BY_CODE:
            category = "OTHER"

        norm_sigungu = normalize_sigungu(sigungu, address)
        norm_addr, _ = normalize_address(address, norm_sigungu)
        norm_phone = normalize_phone(phone)
        norm_biz = normalize_business_no(business_no)
        store_id = generate_stable_store_id(norm_sigungu, cleaned_name, norm_addr)
        now = _now_kst_iso()

        val_lat, val_lng = _validate_lat_lng(latitude, longitude, allow_none=True)
        has_manual_coord = val_lat is not None and val_lng is not None
        geo_status = "manual" if has_manual_coord else "pending"
        latitude = val_lat
        longitude = val_lng

        with self._lock, self._connect() as conn:
            existing = conn.execute(
                "SELECT id FROM stores_master WHERE id = ?", (store_id,)
            ).fetchone()
            if existing:
                raise ValueError(f"동일한 매장(시·군+상호명+주소)이 이미 존재합니다 (ID: {store_id}).")

            conn.execute(
                """
                INSERT INTO stores_master (
                    id, name, category, raw_category, sigungu, address, phone, business_no,
                    support_gwangju, support_nh, latitude, longitude, status, is_manual_locked,
                    source_note, geocode_status, geocode_stage, geocode_matched_query,
                    first_seen_at, last_updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'active', ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    store_id,
                    cleaned_name,
                    category,
                    clean_text(raw_category),
                    norm_sigungu,
                    norm_addr,
                    norm_phone,
                    norm_biz,
                    1 if support_gwangju else 0,
                    1 if support_nh else 0,
                    latitude if has_manual_coord else None,
                    longitude if has_manual_coord else None,
                    1 if is_manual_locked else 0,
                    clean_text(source_note),
                    geo_status,
                    "manual" if has_manual_coord else None,
                    "수동 지정 좌표" if has_manual_coord else None,
                    now,
                    now,
                ),
            )
            if has_manual_coord:
                conn.execute(
                    """
                    INSERT OR REPLACE INTO manual_coordinates(store_id, latitude, longitude, memo, updated_by, updated_at)
                    VALUES (?, ?, ?, '수동 등록 좌표', 'admin', ?)
                    """,
                    (store_id, float(latitude), float(longitude), now),
                )
            pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0) + 1
            self._set_setting(conn, "pending_changes_count", str(pending), now)
            self._stats_cache = None

        created = self.get_store(store_id)
        assert created is not None
        return created

    def update_store(self, store_id: str, payload: dict[str, Any]) -> Optional[dict[str, Any]]:
        now = _now_kst_iso()
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT * FROM stores_master WHERE id = ?", (store_id,)
            ).fetchone()
            if row is None:
                return None

            name = clean_text(payload["name"]) if "name" in payload else row["name"]
            if not name:
                raise ValueError("상호명은 비어 있을 수 없습니다.")
            category = str(payload.get("category") or row["category"])
            if category not in CATEGORY_BY_CODE:
                category = row["category"]
            raw_category = (
                clean_text(payload["rawCategory"])
                if "rawCategory" in payload
                else row["raw_category"]
            )
            sigungu_in = payload["sigungu"] if "sigungu" in payload else row["sigungu"]
            addr_in = payload["address"] if "address" in payload else row["address"]
            norm_sigungu = normalize_sigungu(sigungu_in, addr_in)
            norm_addr, _ = normalize_address(addr_in, norm_sigungu)
            phone = (
                normalize_phone(payload["phone"]) if "phone" in payload else row["phone"]
            )
            business_no = (
                normalize_business_no(payload["businessNo"])
                if "businessNo" in payload
                else row["business_no"]
            )
            support_gj = (
                bool(payload["supportGwangju"])
                if "supportGwangju" in payload
                else bool(row["support_gwangju"])
            )
            support_nh = (
                bool(payload["supportNh"])
                if "supportNh" in payload
                else bool(row["support_nh"])
            )
            if not support_gj and not support_nh:
                raise ValueError("최소 1개 이상의 지원 카드사를 선택해야 합니다.")
            is_locked = (
                bool(payload["isManualLocked"])
                if "isManualLocked" in payload
                else bool(row["is_manual_locked"])
            )
            source_note = (
                clean_text(payload["sourceNote"])
                if "sourceNote" in payload
                else row["source_note"]
            )

            address_changed = norm_addr != row["address"]
            mc_exists = conn.execute(
                "SELECT 1 FROM manual_coordinates WHERE store_id = ?", (store_id,)
            ).fetchone()
            new_lat = row["latitude"]
            new_lng = row["longitude"]
            new_geo_status = row["geocode_status"]
            new_geo_stage = row["geocode_stage"]
            new_geo_matched = row["geocode_matched_query"]
            new_fail_code = row["geocode_fail_reason_code"]
            new_fail_detail = row["geocode_fail_reason_detail"]
            reset_geo_meta = address_changed and not mc_exists
            if reset_geo_meta:
                new_lat = None
                new_lng = None
                new_geo_status = "pending"
                new_geo_stage = None
                new_geo_matched = ""
                new_fail_code = ""
                new_fail_detail = ""

            conn.execute(
                """
                UPDATE stores_master
                SET name = ?, category = ?, raw_category = ?, sigungu = ?, address = ?,
                    phone = ?, business_no = ?, support_gwangju = ?, support_nh = ?,
                    is_manual_locked = ?, source_note = ?,
                    latitude = ?, longitude = ?, geocode_status = ?,
                    geocode_stage = ?, geocode_matched_query = ?,
                    geocode_fail_reason_code = ?, geocode_fail_reason_detail = ?,
                    last_updated_at = ?
                WHERE id = ?
                """,
                (
                    name,
                    category,
                    raw_category,
                    norm_sigungu,
                    norm_addr,
                    phone,
                    business_no,
                    1 if support_gj else 0,
                    1 if support_nh else 0,
                    1 if is_locked else 0,
                    source_note,
                    new_lat,
                    new_lng,
                    new_geo_status,
                    new_geo_stage,
                    new_geo_matched,
                    new_fail_code,
                    new_fail_detail,
                    now,
                    store_id,
                ),
            )
            if reset_geo_meta:
                conn.execute("DELETE FROM geocode_failures WHERE store_id = ?", (store_id,))
            pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0) + 1
            self._set_setting(conn, "pending_changes_count", str(pending), now)
            self._stats_cache = None
        return self.get_store(store_id)

    def delete_store(self, store_id: str) -> Optional[dict[str, Any]]:
        now = _now_kst_iso()
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT id FROM stores_master WHERE id = ?", (store_id,)
            ).fetchone()
            if row is None:
                return None
            conn.execute(
                """
                UPDATE stores_master
                SET status = 'deleted', deleted_at = ?, last_updated_at = ?
                WHERE id = ?
                """,
                (now, now, store_id),
            )
            pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0) + 1
            self._set_setting(conn, "pending_changes_count", str(pending), now)
            self._stats_cache = None
        return self.get_store(store_id)

    def restore_store(self, store_id: str) -> Optional[dict[str, Any]]:
        now = _now_kst_iso()
        with self._lock, self._connect() as conn:
            row = conn.execute(
                "SELECT support_gwangju, support_nh FROM stores_master WHERE id = ?",
                (store_id,),
            ).fetchone()
            if row is None:
                return None
            gj = row["support_gwangju"]
            nh = row["support_nh"]
            if not gj and not nh:
                gj = 1
                nh = 1
            conn.execute(
                """
                UPDATE stores_master
                SET status = 'active', deleted_at = NULL,
                    support_gwangju = ?, support_nh = ?, last_updated_at = ?
                WHERE id = ?
                """,
                (gj, nh, now, store_id),
            )
            pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0) + 1
            self._set_setting(conn, "pending_changes_count", str(pending), now)
            self._stats_cache = None
        return self.get_store(store_id)

    def apply_geocode_result(
        self,
        store_id: str,
        result: GeocodeResult,
        *,
        run_id: Optional[int] = None,
    ) -> Optional[dict[str, Any]]:
        now = _now_kst_iso()
        with self._lock, self._connect() as conn:
            row = conn.execute(
                """
                SELECT id, sigungu, name, category, address,
                       latitude, longitude, geocode_status, geocode_fail_reason_code
                FROM stores_master WHERE id = ?
                """,
                (store_id,),
            ).fetchone()
            if row is None:
                return None

            had_manual = (
                conn.execute(
                    "SELECT 1 FROM manual_coordinates WHERE store_id = ?",
                    (store_id,),
                ).fetchone()
                is not None
            )
            has_existing_coord = row["latitude"] is not None and row["longitude"] is not None
            # 일시 API 오류, 인증 오류, 지오코더 비활성 상태에서는 기존 정상·수동 좌표를 삭제하지 않고 보존한다.
            if (
                not result.ok
                and result.fail_reason_code
                in (FAIL_REASON_TRANSIENT_ERROR, FAIL_REASON_AUTH_ERROR, FAIL_REASON_NOOP_GEOCODER)
                and (had_manual or has_existing_coord)
            ):
                return self.get_store(store_id)

            cleared_manual = False
            if result.stage != "manual" and had_manual:
                conn.execute("DELETE FROM manual_coordinates WHERE store_id = ?", (store_id,))
                cleared_manual = True

            if result.ok:
                geo_status = "manual" if result.stage == "manual" else "geocoded"
                changed = (
                    row["latitude"] != result.latitude
                    or row["longitude"] != result.longitude
                    or row["geocode_status"] != geo_status
                    or cleared_manual
                )
                conn.execute(
                    """
                    UPDATE stores_master
                    SET latitude = ?, longitude = ?,
                        geocode_status = ?, geocode_stage = ?, geocode_matched_query = ?,
                        geocode_fail_reason_code = '', geocode_fail_reason_detail = '',
                        last_updated_at = ?
                    WHERE id = ?
                    """,
                    (
                        result.latitude,
                        result.longitude,
                        geo_status,
                        result.stage,
                        result.matched_query,
                        now,
                        store_id,
                    ),
                )
                conn.execute("DELETE FROM geocode_failures WHERE store_id = ?", (store_id,))
            else:
                changed = (
                    row["latitude"] is not None
                    or row["longitude"] is not None
                    or row["geocode_status"] != "failed"
                    or (row["geocode_fail_reason_code"] or "") != (result.fail_reason_code or "")
                    or cleared_manual
                )
                conn.execute(
                    """
                    UPDATE stores_master
                    SET latitude = NULL, longitude = NULL,
                        geocode_status = 'failed', geocode_stage = ?,
                        geocode_matched_query = '',
                        geocode_fail_reason_code = ?, geocode_fail_reason_detail = ?,
                        last_updated_at = ?
                    WHERE id = ?
                    """,
                    (
                        result.stage,
                        result.fail_reason_code,
                        result.fail_reason_detail,
                        now,
                        store_id,
                    ),
                )
                conn.execute("DELETE FROM geocode_failures WHERE store_id = ?", (store_id,))
                conn.execute(
                    """
                    INSERT INTO geocode_failures (
                        run_id, store_id, sigungu, name, category, address,
                        reason_code, reason_detail, attempted_queries, occurred_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        run_id,
                        store_id,
                        row["sigungu"],
                        row["name"],
                        row["category"],
                        row["address"],
                        result.fail_reason_code,
                        result.fail_reason_detail,
                        json.dumps(list(result.attempted_queries), ensure_ascii=False),
                        now,
                    ),
                )
            if changed:
                pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0) + 1
                self._set_setting(conn, "pending_changes_count", str(pending), now)
            self._stats_cache = None
        return self.get_store(store_id)

    # ------------------------------------------------------------------
    # 조회 / 필터 / 통계 / 내보내기
    # ------------------------------------------------------------------
    def _build_store_where(
        self,
        *,
        q: str = "",
        sigungu: str = "",
        category: str = "",
        card_type: str = "",
        status: str = "active",
        geocode_status: str = "",
        manual_locked: str = "",
    ) -> tuple[str, list[Any]]:
        clauses: list[str] = []
        params: list[Any] = []

        if status in ("active", "deleted"):
            clauses.append("s.status = ?")
            params.append(status)

        if sigungu:
            clauses.append("s.sigungu = ?")
            params.append(sigungu)

        if category:
            clauses.append("s.category = ?")
            params.append(category)

        if card_type == "GWANGJU_BANK":
            clauses.append("s.support_gwangju = 1")
        elif card_type == "NH_CARD":
            clauses.append("s.support_nh = 1")
        elif card_type == "BOTH":
            clauses.append("s.support_gwangju = 1 AND s.support_nh = 1")
        elif card_type == "GWANGJU_ONLY":
            clauses.append("s.support_gwangju = 1 AND s.support_nh = 0")
        elif card_type == "NH_ONLY":
            clauses.append("s.support_gwangju = 0 AND s.support_nh = 1")

        if geocode_status == "success":
            clauses.append("s.latitude IS NOT NULL AND s.longitude IS NOT NULL")
        elif geocode_status == "manual":
            clauses.append("mc.store_id IS NOT NULL")
        elif geocode_status == "failed":
            clauses.append("(s.latitude IS NULL OR s.longitude IS NULL)")

        ml_norm = str(manual_locked or "").strip().lower()
        if ml_norm in ("true", "1"):
            clauses.append("s.is_manual_locked = 1")
        elif ml_norm in ("false", "0"):
            clauses.append("s.is_manual_locked = 0")

        if q and q.strip():
            like = f"%{_escape_like(q.strip())}%"
            clauses.append(
                "(s.name LIKE ? ESCAPE '\\' OR s.address LIKE ? ESCAPE '\\' "
                "OR s.raw_category LIKE ? ESCAPE '\\' OR s.phone LIKE ? ESCAPE '\\' "
                "OR s.id = ?)"
            )
            params.extend([like, like, like, like, q.strip()])

        where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
        return where_sql, params

    def bulk_update_stores(
        self,
        store_ids: list[str],
        *,
        action: str,
        value: Any = None,
    ) -> dict[str, Any]:
        unique_ids = list(dict.fromkeys(str(s).strip() for s in store_ids if str(s).strip()))[:200]
        if not unique_ids:
            raise ValueError("일괄 처리할 매장을 1곳 이상 선택해 주세요.")
        act = str(action or "").strip().lower()
        if act not in ("delete", "restore", "set_lock", "set_category", "set_cards"):
            raise ValueError(f"지원하지 않는 일괄 작업입니다: {action}")
        if act == "set_category":
            cat_val = str(value or "").strip()
            if cat_val not in CATEGORY_BY_CODE:
                raise ValueError(f"유효하지 않은 대표 업종 코드입니다: {cat_val}")
        card_val = ""
        if act == "set_cards":
            card_val = str(value or "").strip().upper()
            if card_val not in ("GWANGJU_BANK", "NH_CARD", "BOTH"):
                raise ValueError(f"유효하지 않은 지원 카드사 값입니다: {value}")

        now = _now_kst_iso()
        succeeded = 0
        failed_items: list[dict[str, str]] = []

        with self._lock, self._connect() as conn:
            for sid in unique_ids:
                row = conn.execute(
                    "SELECT id, name, support_gwangju, support_nh FROM stores_master WHERE id = ?",
                    (sid,),
                ).fetchone()
                if row is None:
                    failed_items.append({"storeId": sid, "reason": "매장을 찾을 수 없습니다."})
                    continue

                if act == "delete":
                    conn.execute(
                        "UPDATE stores_master SET status = 'deleted', deleted_at = ?, last_updated_at = ? WHERE id = ?",
                        (now, now, sid),
                    )
                elif act == "restore":
                    gj = row["support_gwangju"]
                    nh = row["support_nh"]
                    if not gj and not nh:
                        gj = 1
                        nh = 1
                    conn.execute(
                        """
                        UPDATE stores_master
                        SET status = 'active', deleted_at = NULL,
                            support_gwangju = ?, support_nh = ?, last_updated_at = ?
                        WHERE id = ?
                        """,
                        (gj, nh, now, sid),
                    )
                elif act == "set_lock":
                    locked_int = 1 if bool(value) else 0
                    conn.execute(
                        "UPDATE stores_master SET is_manual_locked = ?, last_updated_at = ? WHERE id = ?",
                        (locked_int, now, sid),
                    )
                elif act == "set_category":
                    conn.execute(
                        "UPDATE stores_master SET category = ?, last_updated_at = ? WHERE id = ?",
                        (str(value).strip(), now, sid),
                    )
                elif act == "set_cards":
                    gj = 1 if card_val in ("GWANGJU_BANK", "BOTH") else 0
                    nh = 1 if card_val in ("NH_CARD", "BOTH") else 0
                    conn.execute(
                        "UPDATE stores_master SET support_gwangju = ?, support_nh = ?, last_updated_at = ? WHERE id = ?",
                        (gj, nh, now, sid),
                    )
                succeeded += 1

            if succeeded > 0:
                pending = int(self._get_setting(conn, "pending_changes_count", "0") or 0) + succeeded
                self._set_setting(conn, "pending_changes_count", str(pending), now)
                self._stats_cache = None

        return {
            "action": act,
            "total": len(unique_ids),
            "succeeded": succeeded,
            "failed": len(failed_items),
            "failedItems": failed_items,
        }

    def list_stores(
        self,
        *,
        q: str = "",
        sigungu: str = "",
        category: str = "",
        card_type: str = "",
        status: str = "active",
        geocode_status: str = "",
        manual_locked: str = "",
        sort_by: str = "",
        sort_dir: str = "",
        page: int = 1,
        page_size: int = 50,
    ) -> dict[str, Any]:
        page = max(1, int(page))
        page_size = max(1, min(200, int(page_size)))
        where_sql, params = self._build_store_where(
            q=q,
            sigungu=sigungu,
            category=category,
            card_type=card_type,
            status=status,
            geocode_status=geocode_status,
            manual_locked=manual_locked,
        )
        sort_key = str(sort_by or "").strip()
        raw_dir = str(sort_dir or "").strip().lower()
        if sort_key == "sigungu":
            direction = "DESC" if raw_dir == "desc" else "ASC"
            order_sql = f"s.sigungu {direction}, s.name ASC"
        elif sort_key == "name":
            direction = "DESC" if raw_dir == "desc" else "ASC"
            order_sql = f"s.name {direction}, s.sigungu ASC"
        elif sort_key == "category":
            direction = "DESC" if raw_dir == "desc" else "ASC"
            order_sql = f"s.category {direction}, s.sigungu ASC, s.name ASC"
        elif sort_key == "geocode":
            direction = "DESC" if raw_dir == "desc" else "ASC"
            order_sql = (
                f"(CASE WHEN mc.store_id IS NOT NULL THEN 2 WHEN s.latitude IS NOT NULL THEN 1 ELSE 0 END) "
                f"{direction}, s.sigungu ASC, s.name ASC"
            )
        elif sort_key == "updatedAt":
            direction = "ASC" if raw_dir == "asc" else "DESC"
            order_sql = f"s.last_updated_at {direction}, s.sigungu ASC, s.name ASC"
        else:
            order_sql = "s.status ASC, s.last_updated_at DESC, s.sigungu ASC, s.name ASC"

        offset = (page - 1) * page_size
        with self._lock, self._connect() as conn:
            total = conn.execute(
                f"SELECT COUNT(*) AS cnt FROM stores_master s "
                f"LEFT JOIN manual_coordinates mc ON mc.store_id = s.id {where_sql}",
                params,
            ).fetchone()["cnt"]
            rows = conn.execute(
                f"""
                SELECT s.*, mc.latitude AS mc_lat, mc.longitude AS mc_lng, mc.memo AS mc_memo
                FROM stores_master s
                LEFT JOIN manual_coordinates mc ON mc.store_id = s.id
                {where_sql}
                ORDER BY {order_sql}
                LIMIT ? OFFSET ?
                """,
                [*params, page_size, offset],
            ).fetchall()

        items = [
            _row_to_store_dict(
                r,
                (float(r["mc_lat"]), float(r["mc_lng"]), r["mc_memo"] or "")
                if r["mc_lat"] is not None
                else None,
            )
            for r in rows
        ]
        return {
            "items": items,
            "total": int(total),
            "page": page,
            "pageSize": page_size,
            "totalPages": max(1, (int(total) + page_size - 1) // page_size),
        }

    def get_summary_stats(self) -> dict[str, Any]:
        with self._lock:
            if self._stats_cache is not None:
                return copy.deepcopy(self._stats_cache)
            with self._connect() as conn:
                agg = conn.execute(
                    """
                    SELECT
                        COUNT(*) AS all_count,
                        SUM(CASE WHEN status = 'active' THEN 1 ELSE 0 END) AS active_count,
                        SUM(CASE WHEN status = 'deleted' THEN 1 ELSE 0 END) AS deleted_count,
                        SUM(CASE WHEN status = 'active' AND latitude IS NOT NULL AND longitude IS NOT NULL THEN 1 ELSE 0 END) AS geocoded_count,
                        SUM(CASE WHEN status = 'active' AND (latitude IS NULL OR longitude IS NULL) THEN 1 ELSE 0 END) AS failed_count,
                        SUM(CASE WHEN status = 'active' AND support_gwangju = 1 THEN 1 ELSE 0 END) AS gwangju_count,
                        SUM(CASE WHEN status = 'active' AND support_nh = 1 THEN 1 ELSE 0 END) AS nh_count,
                        SUM(CASE WHEN status = 'active' AND support_gwangju = 1 AND support_nh = 1 THEN 1 ELSE 0 END) AS both_count,
                        SUM(CASE WHEN status = 'active' AND is_manual_locked = 1 THEN 1 ELSE 0 END) AS locked_count
                    FROM stores_master
                    """
                ).fetchone()
                manual_coord_count = conn.execute(
                    """
                    SELECT COUNT(*) AS cnt
                    FROM manual_coordinates mc
                    JOIN stores_master s ON s.id = mc.store_id
                    WHERE s.status = 'active'
                    """
                ).fetchone()["cnt"]
                sg_rows = conn.execute(
                    "SELECT sigungu, COUNT(*) AS cnt FROM stores_master WHERE status = 'active' GROUP BY sigungu ORDER BY cnt DESC, sigungu ASC"
                ).fetchall()
                cat_rows = conn.execute(
                    "SELECT category, COUNT(*) AS cnt FROM stores_master WHERE status = 'active' GROUP BY category ORDER BY cnt DESC"
                ).fetchall()
                publish_state = {
                    "pendingChangesCount": int(
                        self._get_setting(conn, "pending_changes_count", "0") or 0
                    ),
                    "lastPublishedVersion": self._get_setting(conn, "last_published_version", ""),
                    "lastPublishedAt": self._get_setting(conn, "last_published_at", ""),
                }

            active_count = int(agg["active_count"] or 0)
            geocoded_count = int(agg["geocoded_count"] or 0)
            rate = round((geocoded_count / active_count) * 100.0, 2) if active_count > 0 else 0.0
            summary = {
                "allCount": int(agg["all_count"] or 0),
                "activeCount": active_count,
                "deletedCount": int(agg["deleted_count"] or 0),
                "geocodedCount": geocoded_count,
                "ungeocodedCount": int(agg["failed_count"] or 0),
                "geocodeSuccessRate": rate,
                "manualCoordCount": int(manual_coord_count or 0),
                "manualLockedCount": int(agg["locked_count"] or 0),
                "cardCounts": {
                    "GWANGJU_BANK": int(agg["gwangju_count"] or 0),
                    "NH_CARD": int(agg["nh_count"] or 0),
                    "BOTH": int(agg["both_count"] or 0),
                },
                "sigunguCounts": [{"sigungu": r["sigungu"], "count": int(r["cnt"])} for r in sg_rows],
                "categoryCounts": [
                    {
                        "category": r["category"],
                        "categoryName": CATEGORY_BY_CODE[r["category"]].display_name
                        if r["category"] in CATEGORY_BY_CODE
                        else r["category"],
                        "count": int(r["cnt"]),
                    }
                    for r in cat_rows
                ],
                **publish_state,
            }
            self._stats_cache = summary
            return copy.deepcopy(summary)

    def list_runs(self, *, page: int = 1, page_size: int = 20) -> dict[str, Any]:
        page = max(1, int(page))
        page_size = max(1, min(100, int(page_size)))
        offset = (page - 1) * page_size
        with self._lock, self._connect() as conn:
            total = conn.execute("SELECT COUNT(*) AS cnt FROM import_runs").fetchone()["cnt"]
            rows = conn.execute(
                "SELECT * FROM import_runs ORDER BY id DESC LIMIT ? OFFSET ?",
                (page_size, offset),
            ).fetchall()
        return {
            "items": [dict(r) for r in rows],
            "total": int(total),
            "page": page,
            "pageSize": page_size,
            "totalPages": max(1, (int(total) + page_size - 1) // page_size),
        }

    def list_run_changes(
        self,
        run_id: int,
        *,
        change_type: str = "",
        page: int = 1,
        page_size: int = 50,
    ) -> dict[str, Any]:
        page = max(1, int(page))
        page_size = max(1, min(200, int(page_size)))
        offset = (page - 1) * page_size
        clauses = ["run_id = ?"]
        params: list[Any] = [run_id]
        if change_type:
            clauses.append("change_type = ?")
            params.append(change_type)
        where_sql = f"WHERE {' AND '.join(clauses)}"
        with self._lock, self._connect() as conn:
            total = conn.execute(
                f"SELECT COUNT(*) AS cnt FROM import_run_changes {where_sql}", params
            ).fetchone()["cnt"]
            rows = conn.execute(
                f"SELECT * FROM import_run_changes {where_sql} ORDER BY id ASC LIMIT ? OFFSET ?",
                [*params, page_size, offset],
            ).fetchall()
        return {
            "items": [dict(r) for r in rows],
            "total": int(total),
            "page": page,
            "pageSize": page_size,
            "totalPages": max(1, (int(total) + page_size - 1) // page_size),
        }

    def _build_geocode_failure_where(
        self,
        *,
        reason_code: str = "",
        sigungu: str = "",
        q: str = "",
    ) -> tuple[str, list[Any]]:
        clauses = ["s.status = 'active'", "(s.latitude IS NULL OR s.longitude IS NULL)"]
        params: list[Any] = []
        if reason_code:
            clauses.append("COALESCE(NULLIF(s.geocode_fail_reason_code, ''), 'pending') = ?")
            params.append(reason_code)
        if sigungu:
            clauses.append("s.sigungu = ?")
            params.append(sigungu)
        if q and q.strip():
            like = f"%{_escape_like(q.strip())}%"
            clauses.append(
                "(s.name LIKE ? ESCAPE '\\' OR s.address LIKE ? ESCAPE '\\')"
            )
            params.extend([like, like])
        return f"WHERE {' AND '.join(clauses)}", params

    def list_geocode_failures(
        self,
        *,
        reason_code: str = "",
        sigungu: str = "",
        q: str = "",
        page: int = 1,
        page_size: int = 50,
    ) -> dict[str, Any]:
        page = max(1, int(page))
        page_size = max(1, min(200, int(page_size)))
        offset = (page - 1) * page_size
        where_sql, params = self._build_geocode_failure_where(
            reason_code=reason_code,
            sigungu=sigungu,
            q=q,
        )

        with self._lock, self._connect() as conn:
            total = conn.execute(
                f"SELECT COUNT(*) AS cnt FROM stores_master s {where_sql}", params
            ).fetchone()["cnt"]
            reason_rows = conn.execute(
                """
                SELECT COALESCE(NULLIF(geocode_fail_reason_code, ''), 'pending') AS code, COUNT(*) AS cnt
                FROM stores_master
                WHERE status = 'active' AND (latitude IS NULL OR longitude IS NULL)
                GROUP BY code
                ORDER BY cnt DESC
                """
            ).fetchall()
            rows = conn.execute(
                f"""
                SELECT s.id, s.sigungu, s.name, s.category, s.address,
                       s.is_manual_locked,
                       s.geocode_fail_reason_code, s.geocode_fail_reason_detail,
                       s.last_updated_at,
                       (SELECT gf.attempted_queries FROM geocode_failures gf
                        WHERE gf.store_id = s.id ORDER BY gf.id DESC LIMIT 1) AS attempted_queries
                FROM stores_master s
                {where_sql}
                ORDER BY s.sigungu ASC, s.name ASC
                LIMIT ? OFFSET ?
                """,
                [*params, page_size, offset],
            ).fetchall()

        items = []
        for r in rows:
            rc = r["geocode_fail_reason_code"] or "pending"
            try:
                queries = json.loads(r["attempted_queries"] or "[]")
            except json.JSONDecodeError:
                queries = []
            cat = CATEGORY_BY_CODE.get(r["category"])
            items.append(
                {
                    "storeId": r["id"],
                    "sigungu": r["sigungu"],
                    "name": r["name"],
                    "category": r["category"],
                    "categoryName": cat.display_name if cat else r["category"],
                    "address": r["address"],
                    "isManualLocked": bool(r["is_manual_locked"]),
                    "reasonCode": rc,
                    "reasonLabel": FAIL_REASON_LABELS.get(rc, "대기 중" if rc == "pending" else rc),
                    "reasonDetail": r["geocode_fail_reason_detail"] or "",
                    "attemptedQueries": queries,
                    "updatedAt": r["last_updated_at"],
                }
            )
        reason_summary = [
            {
                "code": r["code"],
                "label": FAIL_REASON_LABELS.get(
                    r["code"], "대기 중" if r["code"] == "pending" else r["code"]
                ),
                "count": int(r["cnt"]),
            }
            for r in reason_rows
        ]
        return {
            "items": items,
            "total": int(total),
            "page": page,
            "pageSize": page_size,
            "totalPages": max(1, (int(total) + page_size - 1) // page_size),
            "reasonSummary": reason_summary,
        }

    def export_stores_csv(self, **filters: Any) -> bytes:
        where_sql, params = self._build_store_where(**filters)
        with self._lock, self._connect() as conn:
            rows = conn.execute(
                f"""
                SELECT s.*
                FROM stores_master s
                LEFT JOIN manual_coordinates mc ON mc.store_id = s.id
                {where_sql}
                ORDER BY s.sigungu ASC, s.name ASC
                """,
                params,
            ).fetchall()

        buf = io.StringIO()
        writer = csv.writer(buf)
        writer.writerow(
            [
                "ID",
                "시군",
                "상호명",
                "대표업종",
                "원본업종",
                "소재지",
                "전화번호",
                "광주은행",
                "농협카드",
                "위도",
                "경도",
                "상태",
                "수동보호",
            ]
        )
        for r in rows:
            cat = CATEGORY_BY_CODE.get(r["category"])
            writer.writerow(
                [
                    _sanitize_cell(r["id"]),
                    _sanitize_cell(r["sigungu"]),
                    _sanitize_cell(r["name"]),
                    _sanitize_cell(cat.display_name if cat else r["category"]),
                    _sanitize_cell(r["raw_category"]),
                    _sanitize_cell(r["address"]),
                    _sanitize_cell(r["phone"] or ""),
                    "Y" if r["support_gwangju"] else "N",
                    "Y" if r["support_nh"] else "N",
                    r["latitude"] if r["latitude"] is not None else "",
                    r["longitude"] if r["longitude"] is not None else "",
                    "등록" if r["status"] == "active" else "삭제",
                    "Y" if r["is_manual_locked"] else "N",
                ]
            )
        return ("\ufeff" + buf.getvalue()).encode("utf-8")

    def export_stores_xlsx(self, **filters: Any) -> bytes:
        import openpyxl

        where_sql, params = self._build_store_where(**filters)
        with self._lock, self._connect() as conn:
            rows = conn.execute(
                f"""
                SELECT s.*
                FROM stores_master s
                LEFT JOIN manual_coordinates mc ON mc.store_id = s.id
                {where_sql}
                ORDER BY s.sigungu ASC, s.name ASC
                """,
                params,
            ).fetchall()

        wb = openpyxl.Workbook(write_only=True)
        ws = wb.create_sheet(title="전남청년문화복지카드_사용처")
        headers = [
            "ID",
            "시군",
            "상호명",
            "대표업종",
            "원본업종",
            "소재지",
            "전화번호",
            "광주은행",
            "농협카드",
            "위도",
            "경도",
            "상태",
            "수동보호",
        ]
        ws.append(headers)
        for r in rows:
            cat = CATEGORY_BY_CODE.get(r["category"])
            ws.append(
                [
                    _sanitize_cell(r["id"]),
                    _sanitize_cell(r["sigungu"]),
                    _sanitize_cell(r["name"]),
                    _sanitize_cell(cat.display_name if cat else r["category"]),
                    _sanitize_cell(r["raw_category"]),
                    _sanitize_cell(r["address"]),
                    _sanitize_cell(r["phone"] or ""),
                    "Y" if r["support_gwangju"] else "N",
                    "Y" if r["support_nh"] else "N",
                    r["latitude"] if r["latitude"] is not None else None,
                    r["longitude"] if r["longitude"] is not None else None,
                    "등록" if r["status"] == "active" else "삭제",
                    "Y" if r["is_manual_locked"] else "N",
                ]
            )
        out = io.BytesIO()
        wb.save(out)
        wb.close()
        return out.getvalue()

    def _query_geocode_failure_export_rows(
        self,
        *,
        reason_code: str = "",
        sigungu: str = "",
        q: str = "",
    ) -> list[list[object]]:
        where_sql, params = self._build_geocode_failure_where(
            reason_code=reason_code,
            sigungu=sigungu,
            q=q,
        )
        with self._lock, self._connect() as conn:
            rows = conn.execute(
                f"""
                SELECT s.id, s.sigungu, s.name, s.category, s.address,
                       s.geocode_fail_reason_code, s.geocode_fail_reason_detail,
                       s.last_updated_at,
                       (SELECT gf.attempted_queries FROM geocode_failures gf
                        WHERE gf.store_id = s.id ORDER BY gf.id DESC LIMIT 1) AS attempted_queries
                FROM stores_master s
                {where_sql}
                ORDER BY s.sigungu ASC, s.name ASC
                """,
                params,
            ).fetchall()

        out_rows: list[list[object]] = []
        for r in rows:
            rc = r["geocode_fail_reason_code"] or "pending"
            reason_label = FAIL_REASON_LABELS.get(rc, "대기 중" if rc == "pending" else rc)
            try:
                queries = json.loads(r["attempted_queries"] or "[]")
                if not isinstance(queries, list):
                    queries = []
            except json.JSONDecodeError:
                queries = []
            cat = CATEGORY_BY_CODE.get(r["category"])
            out_rows.append(
                [
                    _sanitize_cell(r["id"]),
                    _sanitize_cell(r["sigungu"]),
                    _sanitize_cell(r["name"]),
                    _sanitize_cell(cat.display_name if cat else r["category"]),
                    _sanitize_cell(r["address"]),
                    _sanitize_cell(reason_label),
                    _sanitize_cell(r["geocode_fail_reason_detail"] or ""),
                    _sanitize_cell(" / ".join(str(x) for x in queries)),
                    _sanitize_cell(r["last_updated_at"] or ""),
                ]
            )
        return out_rows

    def export_geocode_failures_csv(
        self,
        *,
        reason_code: str = "",
        sigungu: str = "",
        q: str = "",
    ) -> bytes:
        rows = self._query_geocode_failure_export_rows(
            reason_code=reason_code,
            sigungu=sigungu,
            q=q,
        )
        buf = io.StringIO()
        writer = csv.writer(buf)
        writer.writerow(
            [
                "ID",
                "시군",
                "상호명",
                "대표업종",
                "소재지",
                "실패사유",
                "실패상세",
                "시도쿼리",
                "최종수정일",
            ]
        )
        for row in rows:
            writer.writerow(row)
        return ("\ufeff" + buf.getvalue()).encode("utf-8")

    def export_geocode_failures_xlsx(
        self,
        *,
        reason_code: str = "",
        sigungu: str = "",
        q: str = "",
    ) -> bytes:
        import openpyxl

        rows = self._query_geocode_failure_export_rows(
            reason_code=reason_code,
            sigungu=sigungu,
            q=q,
        )
        wb = openpyxl.Workbook(write_only=True)
        ws = wb.create_sheet(title="지오코딩_실패목록")
        ws.append(
            [
                "ID",
                "시군",
                "상호명",
                "대표업종",
                "소재지",
                "실패사유",
                "실패상세",
                "시도쿼리",
                "최종수정일",
            ]
        )
        for row in rows:
            ws.append(row)
        out = io.BytesIO()
        wb.save(out)
        wb.close()
        return out.getvalue()
