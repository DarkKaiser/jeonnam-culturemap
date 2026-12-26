"""내부 LAN 전용 전남청년 문화복지카드 관리자 웹 대시보드 HTTP 서버 (:18091)."""

from __future__ import annotations

import email.parser
import email.policy
import json
import logging
import mimetypes
import os
import re
import socket
import threading
import time
from dataclasses import dataclass, field, replace
from datetime import datetime
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Callable, Optional
from urllib.parse import parse_qs, urlsplit

from pipeline.admin_auth import (
    SESSION_COOKIE_NAME,
    AdminAuthenticator,
    AdminSession,
    SessionManager,
)
from pipeline.admin_routes import (
    AdminAuthRoutesMixin,
    AdminLogRoutesMixin,
    AdminStoreRoutesMixin,
    AdminUploadRoutesMixin,
    BadQueryParamError,
    extract_import_options as _extract_options,
    parse_bool_flag as _parse_bool_flag,
)
from pipeline.builder import KST, build_atomic_bundle
from pipeline.categories import (
    CARD_LABELS,
    CULTURE_CATEGORIES,
    JEONNAM_22_SIGUNGU,
    JEONNAM_CITY_SIGUNGU,
    JEONNAM_COUNTY_SIGUNGU,
)
from pipeline.excel_importer import parse_spreadsheet_bytes
from pipeline.geocoder import (
    FAIL_REASON_AUTH_ERROR,
    FAIL_REASON_LABELS,
    FAIL_REASON_TRANSIENT_ERROR,
    GeocodeAuthError,
    StoreGeocoder,
)
from pipeline.merger import (
    ImportOptions,
    build_import_plan,
    commit_import_plan,
)
from pipeline.normalizer import NormalizedStore
from pipeline.notifier import BaseNotifier, NoOpNotifier
from pipeline.store_db import CultureStoreDB

logger = logging.getLogger(__name__)

ADMIN_UI_DIR = Path(__file__).resolve().parent / "admin_ui"
DEFAULT_ADMIN_MAX_WORKERS = 16
DEFAULT_MAX_UPLOAD_MB = 20
DEFAULT_PREVIEW_MAX_TOTAL_BYTES = 60 * 1024 * 1024
_MAX_BATCH_REGEOCODE = 50
_ADMIN_BUSY_503_RESPONSE = (
    b"HTTP/1.1 503 Service Unavailable\r\n"
    b"Content-Type: application/json; charset=utf-8\r\n"
    b"Content-Length: 25\r\n"
    b"Retry-After: 3\r\n"
    b"Connection: close\r\n"
    b"Cache-Control: no-store\r\n"
    b"X-Content-Type-Options: nosniff\r\n\r\n"
    b'{"error":"server_busy"}\r\n'
)


@dataclass
class StagedUpload:
    token: str
    filename: str
    raw_bytes: bytes
    created_at: float
    sheet_name: Optional[str] = None
    header_row_override: Optional[int] = None
    column_mapping_override: Optional[dict[str, Optional[int]]] = None
    options: ImportOptions = field(default_factory=ImportOptions)


class UploadPreviewStore:
    """미리보기(Dry-Run) 중인 업로드 파일을 TTL·총 메모리 상한 기반으로 안전 보관한다."""

    def __init__(
        self,
        *,
        ttl_seconds: float = 1800.0,
        max_items: int = 10,
        max_total_bytes: int = DEFAULT_PREVIEW_MAX_TOTAL_BYTES,
    ) -> None:
        self.ttl_seconds = ttl_seconds
        self.max_items = max(1, int(max_items))
        self.max_total_bytes = max(1024 * 1024, int(max_total_bytes))
        self._lock = threading.Lock()
        self._items: dict[str, StagedUpload] = {}

    def _purge_locked(self, now: float) -> None:
        expired = [k for k, v in self._items.items() if now - v.created_at > self.ttl_seconds]
        for k in expired:
            del self._items[k]

    def _total_bytes_locked(self) -> int:
        return sum(len(v.raw_bytes) for v in self._items.values())

    def put(self, item: StagedUpload) -> StagedUpload:
        now = time.monotonic()
        with self._lock:
            self._purge_locked(now)
            self._items.pop(item.token, None)
            item_size = len(item.raw_bytes)
            while self._items and (
                len(self._items) >= self.max_items
                or (self._total_bytes_locked() + item_size) > self.max_total_bytes
            ):
                del self._items[next(iter(self._items))]
            self._items[item.token] = item
        return item

    def get(self, token: str) -> Optional[StagedUpload]:
        if not token:
            return None
        now = time.monotonic()
        with self._lock:
            self._purge_locked(now)
            item = self._items.get(token)
            if item is None:
                return None
            item.created_at = now
            return replace(
                item,
                column_mapping_override=(
                    dict(item.column_mapping_override)
                    if item.column_mapping_override is not None
                    else None
                ),
            )

    def update_and_clone(
        self,
        token: str,
        *,
        options: ImportOptions,
        sheet_name_set: bool = False,
        sheet_name: Optional[str] = None,
        header_row_set: bool = False,
        header_row_override: Optional[int] = None,
        col_map_set: bool = False,
        column_mapping_override: Optional[dict[str, Optional[int]]] = None,
    ) -> Optional[StagedUpload]:
        if not token:
            return None
        now = time.monotonic()
        with self._lock:
            self._purge_locked(now)
            item = self._items.get(token)
            if item is None:
                return None
            item.created_at = now
            item.options = options
            if sheet_name_set:
                item.sheet_name = sheet_name
            if header_row_set:
                item.header_row_override = header_row_override
            if col_map_set:
                item.column_mapping_override = (
                    dict(column_mapping_override)
                    if column_mapping_override is not None
                    else None
                )
            return replace(
                item,
                column_mapping_override=(
                    dict(item.column_mapping_override)
                    if item.column_mapping_override is not None
                    else None
                ),
            )

    def pop(self, token: str) -> Optional[StagedUpload]:
        with self._lock:
            return self._items.pop(token, None)

    def delete(self, token: str) -> bool:
        if not token:
            return False
        with self._lock:
            return self._items.pop(token, None) is not None


@dataclass
class BackgroundJobState:
    job_id: int = 0
    running: bool = False
    job_type: str = ""
    phase: str = ""
    processed: int = 0
    total: int = 0
    started_at: str = ""
    finished_at: str = ""
    last_result: Optional[dict[str, Any]] = None
    last_error: str = ""

    def to_dict(self) -> dict[str, Any]:
        pct = round((self.processed / self.total) * 100.0, 1) if self.total > 0 else 0.0
        return {
            "jobId": self.job_id,
            "running": self.running,
            "jobType": self.job_type,
            "phase": self.phase,
            "processed": self.processed,
            "total": self.total,
            "percent": min(100.0, pct),
            "startedAt": self.started_at,
            "finishedAt": self.finished_at,
            "lastResult": self.last_result,
            "lastError": self.last_error,
        }


def parse_multipart_form_data(
    content_type: str, body: bytes
) -> tuple[dict[str, str], dict[str, tuple[str, bytes]]]:
    """표준 email.parser 기반 multipart/form-data 파서 (Python 3.12~3.15 호환)."""
    safe_ctype = (content_type or "").replace("\r", "").replace("\n", "")
    header_bytes = (
        f"Content-Type: {safe_ctype}\r\nMIME-Version: 1.0\r\n\r\n".encode(
            "latin-1", errors="ignore"
        )
    )
    parser = email.parser.BytesFeedParser(policy=email.policy.default)
    parser.feed(header_bytes)
    parser.feed(body)
    msg = parser.close()
    if not msg.is_multipart():
        raise ValueError("multipart/form-data 형식이 아닙니다.")

    fields: dict[str, str] = {}
    files: dict[str, tuple[str, bytes]] = {}
    for part in msg.iter_parts():
        name = part.get_param("name", header="content-disposition")
        if not name:
            continue
        filename = part.get_filename()
        payload = part.get_payload(decode=True) or b""
        if filename is not None:
            files[name] = (filename, payload)
        else:
            charset = part.get_content_charset() or "utf-8"
            fields[name] = payload.decode(charset, errors="replace")
    return fields, files


class AdminHTTPServer(ThreadingHTTPServer):
    allow_reuse_address = True
    daemon_threads = True
    request_queue_size = 32

    def __init__(
        self,
        server_address: tuple[str, int],
        *,
        db: CultureStoreDB,
        geocoder: StoreGeocoder,
        public_dir: Path,
        log_dir: Path,
        authenticator: AdminAuthenticator,
        build_meta: dict[str, str],
        notifier: Optional[BaseNotifier] = None,
        notify_on_publish: bool = True,
        notify_geocode_fail_rate_threshold: float = 0.10,
        max_upload_bytes: int = DEFAULT_MAX_UPLOAD_MB * 1024 * 1024,
        max_workers: int = DEFAULT_ADMIN_MAX_WORKERS,
    ) -> None:
        self.db = db
        self.geocoder = geocoder
        self.public_dir = public_dir
        self.log_dir = log_dir
        self.authenticator = authenticator
        self.build_meta = build_meta
        self.notifier = notifier or NoOpNotifier()
        self.notify_on_publish = notify_on_publish
        self.notify_geocode_fail_rate_threshold = max(
            0.0, min(1.0, float(notify_geocode_fail_rate_threshold))
        )
        self.max_upload_bytes = max(1024 * 1024, int(max_upload_bytes))
        self._worker_semaphore = threading.BoundedSemaphore(max(1, int(max_workers)))
        self._reject_semaphore = threading.BoundedSemaphore(8)
        self.preview_store = UploadPreviewStore()
        self._job_lock = threading.Lock()
        self._publish_lock = threading.Lock()
        self._shutdown_event = threading.Event()
        self._publishing = False
        self._active_job_thread: Optional[threading.Thread] = None
        self._next_job_id = 0
        self.job_state = BackgroundJobState()
        super().__init__(server_address, AdminRequestHandler)

    def _reject_busy_async(self, request) -> None:
        if not self._reject_semaphore.acquire(blocking=False):
            self.close_request(request)
            return

        def _runner() -> None:
            try:
                request.settimeout(0.05)
                try:
                    request.recv(4096)
                except OSError:
                    pass
                request.sendall(_ADMIN_BUSY_503_RESPONSE)
                try:
                    request.shutdown(socket.SHUT_WR)
                except OSError:
                    pass
            except OSError:
                pass
            finally:
                self.close_request(request)
                self._reject_semaphore.release()

        threading.Thread(target=_runner, name="culturemap-admin-busy-503", daemon=True).start()

    def process_request(self, request, client_address) -> None:
        if not self._worker_semaphore.acquire(blocking=False):
            self._reject_busy_async(request)
            return
        try:
            super().process_request(request, client_address)
        except Exception:
            self._worker_semaphore.release()
            raise

    def process_request_thread(self, request, client_address) -> None:
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.geocoder.close_current_thread_session()
            self.notifier.close_current_thread_session()
            self._worker_semaphore.release()

    def get_job_snapshot(self) -> dict[str, Any]:
        with self._job_lock:
            return self.job_state.to_dict()

    def request_shutdown(self) -> None:
        """진행 중인 백그라운드 지오코딩/반영 작업에 즉시 중단 신호를 전달한다."""
        self._shutdown_event.set()

    def wait_for_active_job(self, timeout: float = 5.0) -> None:
        """종료 시 실행 중인 백그라운드 작업/배포 스레드에 중단 신호를 보내고 정리 대기한다."""
        self._shutdown_event.set()
        with self._job_lock:
            t = self._active_job_thread
        if t is not None and t.is_alive():
            logger.info("진행 중인 백그라운드 작업 완료 대기 중 (최대 %.1f초)...", timeout)
            t.join(timeout=timeout)
        # 진행 중인 번들 배포가 있으면 잠깐 대기
        if self._publish_lock.acquire(timeout=timeout):
            self._publish_lock.release()

    def publish_bundle(self, *, trigger: str = "manual") -> dict[str, Any]:
        """현재 DB의 active 매장과 policyInfo로 원자적 앱 번들을 생성·배포한다."""
        with self._publish_lock:
            snapshot_pending, stores, policy = self.db.get_publish_snapshot()
            artifact = build_atomic_bundle(
                stores,
                self.public_dir,
                policy_info=policy,
            )
            manifest = artifact.manifest
            run_id = self.db.mark_published(
                version=manifest["version"],
                total_active=manifest["totalCount"],
                geocoded_count=manifest["geocodedCount"],
                geocode_failed_count=manifest["ungeocodedCount"],
                snapshot_pending_count=snapshot_pending,
            )
        logger.info(
            "앱 번들 배포 완료 (trigger=%s, version=%s, total=%d, geocoded=%d, failed=%d)",
            trigger,
            manifest["version"],
            manifest["totalCount"],
            manifest["geocodedCount"],
            manifest["ungeocodedCount"],
        )
        if self.notify_on_publish:
            msg = (
                f"전남청년 문화복지맵 앱 번들 배포 완료\n"
                f"• 버전: {manifest['version']}\n"
                f"• 총 사용처: {manifest['totalCount']:,}곳 "
                f"(지도 표시 {manifest['geocodedCount']:,} / 미확인 {manifest['ungeocodedCount']:,})\n"
                f"• 카드사: 광주은행 {manifest['cardTypeCounts']['GWANGJU_BANK']:,} / "
                f"농협카드 {manifest['cardTypeCounts']['NH_CARD']:,} / "
                f"공통 {manifest['cardTypeCounts']['BOTH']:,}"
            )
            self.notifier.notify_async(msg)
        return {"runId": run_id, "manifest": manifest}

    def publish_bundle_manual(self) -> dict[str, Any]:
        """백그라운드 작업·동시 배포와 원자적으로 상호 배제하며 수동 번들 배포를 수행한다."""
        with self._job_lock:
            if self.job_state.running:
                raise RuntimeError("반영 또는 지오코딩 작업이 끝난 후 배포해 주세요.")
            if self._publishing:
                raise RuntimeError("이미 앱 번들 배포가 진행 중입니다.")
            self._publishing = True
        try:
            return self.publish_bundle(trigger="manual")
        finally:
            with self._job_lock:
                self._publishing = False

    def start_commit_job(
        self,
        staged: StagedUpload,
        *,
        publish_after: bool = False,
        synchronous: bool = False,
    ) -> dict[str, Any]:
        with self._job_lock:
            if self.job_state.running or self._publishing:
                raise RuntimeError("이미 다른 반영/지오코딩 또는 배포 작업이 실행 중입니다.")
            self._next_job_id += 1
            self.job_state = BackgroundJobState(
                job_id=self._next_job_id,
                running=True,
                job_type="upload_commit",
                phase="엑셀 파싱 및 반영 계획 계산 중...",
                processed=0,
                total=0,
                started_at=datetime.now(KST).isoformat(timespec="seconds"),
            )

        def _worker() -> None:
            try:
                parsed = parse_spreadsheet_bytes(
                    staged.filename,
                    staged.raw_bytes,
                    sheet_name=staged.sheet_name,
                    header_row_override=staged.header_row_override,
                    column_mapping_override=staged.column_mapping_override,
                )
                plan = build_import_plan(self.db, parsed.rows, staged.options)

                def _progress(phase: str, done: int, total: int) -> None:
                    with self._job_lock:
                        self.job_state.phase = phase
                        self.job_state.processed = done
                        self.job_state.total = total

                result = commit_import_plan(
                    self.db,
                    plan,
                    filename=staged.filename,
                    geocoder=self.geocoder,
                    progress_callback=_progress,
                    stop_event=self._shutdown_event,
                )
                geo_targets = sum(1 for a in plan.actions if a.needs_geocode)
                geo_failed = int(result.get("geocodeFailedInRun") or 0)
                if (
                    geo_targets > 0
                    and self.notify_geocode_fail_rate_threshold > 0
                    and (geo_failed / geo_targets) >= self.notify_geocode_fail_rate_threshold
                ):
                    fail_pct = (geo_failed / geo_targets) * 100.0
                    self.notifier.notify_error_async(
                        f"전남청년 문화복지맵 업로드 지오코딩 실패율 경고 ({staged.filename})\n"
                        f"• 대상 {geo_targets:,}건 중 {geo_failed:,}건 실패 ({fail_pct:.1f}%)"
                    )
                if publish_after:
                    if self._shutdown_event.is_set():
                        raise RuntimeError("서버 종료로 자동 번들 배포가 중단되었습니다.")
                    with self._job_lock:
                        self.job_state.phase = "앱 번들 배포 중..."
                    pub = self.publish_bundle(trigger="upload_auto_publish")
                    result["publishedVersion"] = pub["manifest"]["version"]

                with self._job_lock:
                    self.job_state.running = False
                    self.job_state.phase = "완료"
                    self.job_state.finished_at = datetime.now(KST).isoformat(timespec="seconds")
                    self.job_state.last_result = result
                    self.job_state.last_error = ""
            except Exception as exc:
                logger.exception("업로드 반영 작업 실패: %s", exc)
                self.notifier.notify_error_async(f"전남청년 문화복지맵 업로드 반영 실패: {exc}")
                with self._job_lock:
                    self.job_state.running = False
                    self.job_state.phase = "오류"
                    self.job_state.finished_at = datetime.now(KST).isoformat(timespec="seconds")
                    self.job_state.last_error = str(exc)
            finally:
                self.geocoder.close_current_thread_session()

        if synchronous:
            _worker()
            return self.get_job_snapshot()

        t = threading.Thread(target=_worker, name="culturemap-commit", daemon=True)
        with self._job_lock:
            self._active_job_thread = t
        t.start()
        return self.get_job_snapshot()

    def start_batch_regeocode_job(
        self,
        store_ids: list[str],
        *,
        synchronous: bool = False,
    ) -> dict[str, Any]:
        unique_ids = list(dict.fromkeys(s.strip() for s in store_ids if s.strip()))[
            :_MAX_BATCH_REGEOCODE
        ]
        if not unique_ids:
            raise ValueError("재시도할 매장을 1곳 이상 선택해 주세요.")

        with self._job_lock:
            if self.job_state.running or self._publishing:
                raise RuntimeError("이미 다른 작업이 실행 중입니다.")
            self._next_job_id += 1
            self.job_state = BackgroundJobState(
                job_id=self._next_job_id,
                running=True,
                job_type="batch_regeocode",
                phase="일괄 재지오코딩 중...",
                processed=0,
                total=len(unique_ids),
                started_at=datetime.now(KST).isoformat(timespec="seconds"),
            )

        def _worker() -> None:
            succeeded = 0
            failed = 0
            failed_items: list[dict[str, str]] = []
            consecutive_transient = 0
            max_transient = self.geocoder.max_consecutive_transient_errors
            try:
                for idx, sid in enumerate(unique_ids, start=1):
                    if self._shutdown_event.is_set():
                        raise RuntimeError("서버 종료로 일괄 재지오코딩이 중단되었습니다.")
                    item = self.db.get_store(sid)
                    if item is not None:
                        ns = NormalizedStore(
                            id=item["id"],
                            name=item["name"],
                            category=item["category"],
                            raw_category=item["rawCategory"],
                            sigungu=item["sigungu"],
                            address=item["address"],
                            phone=item["phone"],
                            support_gwangju=item["supportGwangju"],
                            support_nh=item["supportNh"],
                        )
                        res, _ = self.geocoder.geocode_one(ns, bypass_cache=True)
                        self.db.apply_geocode_result(sid, res)
                        if res.ok:
                            succeeded += 1
                            consecutive_transient = 0
                        else:
                            failed += 1
                            rc = res.fail_reason_code or "no_result"
                            if rc == FAIL_REASON_AUTH_ERROR:
                                raise GeocodeAuthError(
                                    res.fail_reason_detail
                                    or "카카오 로컬 API 인증/권한 오류로 일괄 재지오코딩을 중단했습니다."
                                )
                            if rc == FAIL_REASON_TRANSIENT_ERROR:
                                consecutive_transient += 1
                                if max_transient > 0 and consecutive_transient >= max_transient:
                                    raise RuntimeError(
                                        f"지오코딩 API 일시 오류가 {consecutive_transient}건 연속 발생하여 일괄 재지오코딩을 조기 중단했습니다."
                                    )
                            else:
                                consecutive_transient = 0
                            failed_items.append(
                                {
                                    "storeId": sid,
                                    "name": item["name"],
                                    "sigungu": item["sigungu"],
                                    "reasonCode": rc,
                                    "reasonLabel": FAIL_REASON_LABELS.get(rc, rc),
                                    "detail": res.fail_reason_detail or "",
                                }
                            )
                    else:
                        failed += 1
                        failed_items.append(
                            {
                                "storeId": sid,
                                "name": sid,
                                "sigungu": "",
                                "reasonCode": "not_found",
                                "reasonLabel": "매장 없음",
                                "detail": "삭제되었거나 존재하지 않는 매장입니다.",
                            }
                        )
                    with self._job_lock:
                        self.job_state.processed = idx
                with self._job_lock:
                    self.job_state.running = False
                    self.job_state.phase = "완료"
                    self.job_state.finished_at = datetime.now(KST).isoformat(timespec="seconds")
                    self.job_state.last_result = {
                        "total": len(unique_ids),
                        "succeeded": succeeded,
                        "failed": failed,
                        "failedItems": failed_items,
                    }
            except Exception as exc:
                logger.exception("일괄 재지오코딩 실패: %s", exc)
                self.notifier.notify_error_async(f"전남청년 문화복지맵 일괄 재지오코딩 실패: {exc}")
                with self._job_lock:
                    self.job_state.running = False
                    self.job_state.phase = "오류"
                    self.job_state.finished_at = datetime.now(KST).isoformat(timespec="seconds")
                    self.job_state.last_error = str(exc)
            finally:
                self.geocoder.close_current_thread_session()

        if synchronous:
            _worker()
            return self.get_job_snapshot()

        t = threading.Thread(target=_worker, name="culturemap-regeocode", daemon=True)
        with self._job_lock:
            self._active_job_thread = t
        t.start()
        return self.get_job_snapshot()


class AdminRequestHandler(
    AdminAuthRoutesMixin,
    AdminUploadRoutesMixin,
    AdminStoreRoutesMixin,
    AdminLogRoutesMixin,
    BaseHTTPRequestHandler,
):
    server: AdminHTTPServer  # type: ignore[assignment]
    protocol_version = "HTTP/1.1"
    timeout = 30.0

    def version_string(self) -> str:
        return "jeonnam-culturemap-admin"

    def log_message(self, format: str, *args) -> None:  # noqa: A002
        path = urlsplit(getattr(self, "path", "") or "").path
        if path.startswith("/api/status") or path.startswith("/api/logs"):
            logger.debug("[ADMIN] %s - %s", self.address_string(), format % args)
        else:
            logger.info("[ADMIN] %s - %s", self.address_string(), format % args)

    def _client_ip(self) -> str:
        return self.client_address[0] if self.client_address else "unknown"

    def _get_session_token(self) -> Optional[str]:
        raw_cookie = self.headers.get("Cookie", "")
        if not raw_cookie:
            return None
        for part in raw_cookie.split(";"):
            name, sep, value = part.strip().partition("=")
            if sep and name.strip() == SESSION_COOKIE_NAME:
                cleaned = value.strip()
                if len(cleaned) >= 2 and cleaned[0] == '"' and cleaned[-1] == '"':
                    cleaned = cleaned[1:-1]
                return cleaned or None
        return None

    def _require_auth(self, *, check_csrf: bool = False) -> Optional[AdminSession]:
        sess = self.server.authenticator.sessions.get_session(self._get_session_token())
        if sess is None:
            self._send_json(HTTPStatus.UNAUTHORIZED, {"error": "unauthorized"})
            return None
        if check_csrf:
            provided = self.headers.get("X-CSRF-Token", "")
            if not SessionManager.verify_csrf(sess, provided):
                self._send_json(
                    HTTPStatus.FORBIDDEN,
                    {"error": "invalid_csrf", "message": "CSRF 토큰 검증에 실패했습니다."},
                )
                return None
        return sess

    def _read_body(self, max_bytes: int) -> Optional[bytes]:
        if "chunked" in (self.headers.get("Transfer-Encoding") or "").lower():
            self.close_connection = True
            self._send_json(
                HTTPStatus.LENGTH_REQUIRED,
                {"error": "length_required", "message": "Content-Length 헤더가 필요합니다."},
            )
            return None
        raw_len = self.headers.get("Content-Length")
        if raw_len is None:
            return b""
        try:
            length = int(raw_len)
        except ValueError:
            self.close_connection = True
            self._send_json(HTTPStatus.BAD_REQUEST, {"error": "invalid_content_length"})
            return None
        if length < 0 or length > max_bytes:
            self.close_connection = True
            self._send_json(
                HTTPStatus.REQUEST_ENTITY_TOO_LARGE,
                {
                    "error": "payload_too_large",
                    "message": f"최대 허용 크기({max_bytes // (1024 * 1024)}MB)를 초과했습니다.",
                },
            )
            return None
        if length == 0:
            return b""
        data = self.rfile.read(length)
        if len(data) < length:
            self.close_connection = True
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "incomplete_body", "message": "요청 본문이 불완전합니다."},
            )
            return None
        return data

    def _read_json(self, max_bytes: int = 2 * 1024 * 1024) -> Optional[dict[str, Any]]:
        body = self._read_body(max_bytes)
        if body is None:
            return None
        if not body:
            return {}
        try:
            parsed = json.loads(body.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            self._send_json(HTTPStatus.BAD_REQUEST, {"error": "invalid_json"})
            return None
        if not isinstance(parsed, dict):
            self._send_json(HTTPStatus.BAD_REQUEST, {"error": "json_object_required"})
            return None
        return parsed

    def _send_headers_common(
        self,
        status: int,
        content_type: str,
        content_length: int,
        extra_headers: Optional[list[tuple[str, str]]] = None,
    ) -> None:
        self.close_connection = True
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(content_length))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Connection", "close")
        if extra_headers:
            for k, v in extra_headers:
                self.send_header(k, v)
        self.end_headers()

    def _send_json(
        self,
        status: int,
        payload: dict[str, Any],
        *,
        extra_headers: Optional[list[tuple[str, str]]] = None,
    ) -> None:
        raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self._send_headers_common(
            status, "application/json; charset=utf-8", len(raw), extra_headers
        )
        self.wfile.write(raw)

    def _send_bytes(
        self,
        status: int,
        data: bytes,
        content_type: str,
        *,
        extra_headers: Optional[list[tuple[str, str]]] = None,
    ) -> None:
        self._send_headers_common(status, content_type, len(data), extra_headers)
        self.wfile.write(data)

    def _send_file_stream(
        self,
        file_path: Path,
        content_type: str,
        *,
        extra_headers: Optional[list[tuple[str, str]]] = None,
    ) -> None:
        with file_path.open("rb") as fp:
            st = os.fstat(fp.fileno())
            remaining = st.st_size
            self._send_headers_common(HTTPStatus.OK, content_type, remaining, extra_headers)
            while remaining > 0:
                chunk = fp.read(min(65536, remaining))
                if not chunk:
                    break
                self.wfile.write(chunk)
                remaining -= len(chunk)

    def _redirect(self, location: str) -> None:
        self.close_connection = True
        self.send_response(HTTPStatus.FOUND)
        self.send_header("Location", location)
        self.send_header("Content-Length", "0")
        self.send_header("Connection", "close")
        self.end_headers()

    def _serve_static(self, rel_name: str) -> None:
        safe = Path(rel_name).name
        target = (ADMIN_UI_DIR / safe).resolve()
        if target.parent != ADMIN_UI_DIR.resolve() or not target.is_file():
            self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})
            return
        ctype, _ = mimetypes.guess_type(str(target))
        if safe.endswith(".js"):
            ctype = "application/javascript; charset=utf-8"
        elif safe.endswith(".css"):
            ctype = "text/css; charset=utf-8"
        elif safe.endswith(".html"):
            ctype = "text/html; charset=utf-8"
        elif safe.endswith(".svg"):
            ctype = "image/svg+xml"
        data = target.read_bytes()
        self._send_bytes(HTTPStatus.OK, data, ctype or "application/octet-stream")

    def _dispatch(self, handler_fn: Callable[[], None]) -> None:
        try:
            handler_fn()
        except BadQueryParamError as exc:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "invalid_query_param", "message": str(exc)},
            )
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, TimeoutError):
            logger.debug("[ADMIN] 클라이언트 연결 종료: %s", self.path)
        except Exception as exc:
            logger.exception("[ADMIN] 요청 처리 중 예외 (%s %s): %s", self.command, self.path, exc)
            self.close_connection = True
            try:
                self._send_json(
                    HTTPStatus.INTERNAL_SERVER_ERROR,
                    {
                        "error": "internal_server_error",
                        "message": "서버 내부 오류가 발생했습니다.",
                    },
                )
            except OSError:
                pass

    def _method_not_allowed(self) -> None:
        self.close_connection = True
        self._send_json(
            HTTPStatus.METHOD_NOT_ALLOWED,
            {"error": "method_not_allowed"},
            extra_headers=[("Allow", "GET, POST, PUT, DELETE")],
        )

    def do_HEAD(self) -> None:
        self._method_not_allowed()

    def do_OPTIONS(self) -> None:
        self._method_not_allowed()

    def do_PATCH(self) -> None:
        self._method_not_allowed()

    # ------------------------------------------------------------------
    # HTTP Methods Routing
    # ------------------------------------------------------------------
    def do_GET(self) -> None:
        self._dispatch(self._handle_get)

    def _handle_get(self) -> None:
        parsed = urlsplit(self.path)
        path = parsed.path
        qs = parse_qs(parsed.query)

        if path == "/login":
            self._serve_static("login.html")
            return
        if path in ("/", "/index.html"):
            sess = self.server.authenticator.sessions.get_session(self._get_session_token())
            if sess is None:
                self._redirect("/login")
                return
            self._serve_static("index.html")
            return
        if path.startswith("/static/"):
            rel_name = path[len("/static/") :]
            if Path(rel_name).suffix.lower() == ".html":
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})
                return
            self._serve_static(rel_name)
            return

        if path == "/api/me":
            sess = self._require_auth()
            if sess:
                self._send_json(
                    HTTPStatus.OK,
                    {"username": sess.username, "csrfToken": sess.csrf_token},
                )
            return

        if path == "/api/meta":
            if not self._require_auth():
                return
            self._send_json(
                HTTPStatus.OK,
                {
                    "sigunguList": list(JEONNAM_22_SIGUNGU),
                    "citySigungu": list(JEONNAM_CITY_SIGUNGU),
                    "countySigungu": list(JEONNAM_COUNTY_SIGUNGU),
                    "categories": [
                        {"code": c.code, "displayName": c.display_name}
                        for c in CULTURE_CATEGORIES
                    ],
                    "cardLabels": CARD_LABELS,
                },
            )
            return

        if path == "/api/status":
            sess = self._require_auth()
            if not sess:
                return
            self._send_json(
                HTTPStatus.OK,
                {
                    "username": sess.username,
                    "csrfToken": sess.csrf_token,
                    "stats": self.server.db.get_summary_stats(),
                    "job": self.server.get_job_snapshot(),
                    "build": self.server.build_meta,
                },
            )
            return

        if path == "/api/stores/export":
            self._route_export_stores(qs)
            return
        if path == "/api/stores":
            self._route_list_stores(qs)
            return

        m_store = re.match(r"^/api/stores/([^/]+)$", path)
        if m_store:
            self._route_get_store(m_store.group(1))
            return

        if path == "/api/runs":
            self._route_list_runs(qs)
            return

        m_run_ch = re.match(r"^/api/runs/(\d+)/changes$", path)
        if m_run_ch:
            self._route_list_run_changes(int(m_run_ch.group(1)), qs)
            return

        if path == "/api/geocode-failures/export":
            self._route_export_geocode_failures(qs)
            return
        if path == "/api/geocode/candidates":
            self._route_geocode_candidates(qs)
            return
        if path == "/api/geocode-failures":
            self._route_list_geocode_failures(qs)
            return
        if path == "/api/policy":
            if not self._require_auth():
                return
            self._send_json(HTTPStatus.OK, {"policyInfo": self.server.db.get_policy_info()})
            return
        if path == "/api/logs":
            if not self._require_auth():
                return
            self._handle_list_or_read_logs(qs)
            return
        if path == "/api/logs/download":
            if not self._require_auth():
                return
            self._handle_download_log(qs)
            return

        self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})

    def do_POST(self) -> None:
        self._dispatch(self._handle_post)

    def _handle_post(self) -> None:
        path = urlsplit(self.path).path

        if path == "/api/login":
            self._route_login()
            return
        if path == "/api/logout":
            self._route_logout()
            return
        if path == "/api/uploads/preview":
            self._route_upload_preview()
            return
        if path == "/api/uploads/commit":
            self._route_upload_commit()
            return
        if path == "/api/publish":
            self._route_publish()
            return
        if path == "/api/stores/bulk":
            self._route_bulk_stores()
            return
        if path == "/api/stores":
            self._route_create_store()
            return

        m_restore = re.match(r"^/api/stores/([^/]+)/restore$", path)
        if m_restore:
            self._route_restore_store(m_restore.group(1))
            return

        m_regeo = re.match(r"^/api/stores/([^/]+)/regeocode$", path)
        if m_regeo:
            self._route_regeocode_store(m_regeo.group(1))
            return

        if path == "/api/geocode-failures/retry":
            self._route_retry_geocode_failures()
            return

        if path == "/api/notify/test":
            if not self._require_auth(check_csrf=True):
                return
            ok = self.server.notifier.notify(
                "전남청년 문화복지맵 관리자 대시보드 알림 테스트 메시지입니다."
            )
            self._send_json(
                HTTPStatus.OK,
                {
                    "sent": ok,
                    "message": "알림 전송 성공"
                    if ok
                    else "notify-server가 미설정되었거나 전송에 실패했습니다.",
                },
            )
            return

        self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})

    def do_PUT(self) -> None:
        self._dispatch(self._handle_put)

    def _handle_put(self) -> None:
        path = urlsplit(self.path).path

        if path == "/api/policy":
            self._route_update_policy()
            return

        m_coord = re.match(r"^/api/stores/([^/]+)/coordinates$", path)
        if m_coord:
            self._route_set_coordinates(m_coord.group(1))
            return

        m_store = re.match(r"^/api/stores/([^/]+)$", path)
        if m_store:
            self._route_update_store(m_store.group(1))
            return

        self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})

    def do_DELETE(self) -> None:
        self._dispatch(self._handle_delete)

    def _handle_delete(self) -> None:
        path = urlsplit(self.path).path

        m_prev = re.match(r"^/api/uploads/preview/([^/]+)$", path)
        if m_prev:
            self._route_delete_preview(m_prev.group(1))
            return

        m_coord = re.match(r"^/api/stores/([^/]+)/coordinates$", path)
        if m_coord:
            self._route_clear_coordinates(m_coord.group(1))
            return

        m_store = re.match(r"^/api/stores/([^/]+)$", path)
        if m_store:
            self._route_delete_store(m_store.group(1))
            return

        self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})
