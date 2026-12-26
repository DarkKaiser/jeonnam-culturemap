"""내부 LAN 전용 전남청년 문화복지카드 관리자 웹 대시보드 HTTP 서버 (:18091)."""

from __future__ import annotations

import email.parser
import email.policy
import json
import logging
import mimetypes
import os
import re
import secrets
import threading
import time
from dataclasses import dataclass, field
from datetime import datetime
from http import HTTPStatus
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Optional
from urllib.parse import parse_qs, unquote, urlsplit

from pipeline.admin_auth import (
    SESSION_COOKIE_NAME,
    AdminAuthenticator,
    AdminSession,
    SessionManager,
)
from pipeline.builder import KST, build_atomic_bundle
from pipeline.categories import (
    CARD_BOTH,
    CARD_LABELS,
    CULTURE_CATEGORIES,
    JEONNAM_22_SIGUNGU,
    JEONNAM_CITY_SIGUNGU,
    JEONNAM_COUNTY_SIGUNGU,
)
from pipeline.excel_importer import parse_spreadsheet_bytes
from pipeline.geocoder import FAIL_REASON_LABELS, StoreGeocoder
from pipeline.merger import (
    ImportOptions,
    MERGE_MODE_UPSERT,
    SIGUNGU_SCOPE_FILE,
    build_import_plan,
    build_preview_response,
    commit_import_plan,
)
from pipeline.normalizer import NormalizedStore
from pipeline.notifier import BaseNotifier, NoOpNotifier
from pipeline.store_db import CultureStoreDB

logger = logging.getLogger(__name__)

ADMIN_UI_DIR = Path(__file__).resolve().parent / "admin_ui"
DEFAULT_ADMIN_MAX_WORKERS = 16
DEFAULT_MAX_UPLOAD_MB = 20
_LOG_FILE_NAME_RE = re.compile(r"^[A-Za-z0-9._-]+\.log(?:\.\d{4}-\d{2}-\d{2}(?:\.\d+)?)?$")
_LOG_LEVEL_LINE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\s+\[(DEBUG|INFO|WARNING|ERROR|CRITICAL)\]")
_MAX_BATCH_REGEOCODE = 50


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
    """미리보기(Dry-Run) 중인 업로드 파일을 TTL 기반으로 안전 보관한다."""

    def __init__(self, *, ttl_seconds: float = 1800.0, max_items: int = 10) -> None:
        self.ttl_seconds = ttl_seconds
        self.max_items = max_items
        self._lock = threading.Lock()
        self._items: dict[str, StagedUpload] = {}

    def _purge_locked(self, now: float) -> None:
        expired = [k for k, v in self._items.items() if now - v.created_at > self.ttl_seconds]
        for k in expired:
            del self._items[k]

    def put(self, item: StagedUpload) -> StagedUpload:
        now = time.monotonic()
        with self._lock:
            self._purge_locked(now)
            while len(self._items) >= self.max_items:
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
            if item is not None:
                item.created_at = now
            return item

    def pop(self, token: str) -> Optional[StagedUpload]:
        with self._lock:
            return self._items.pop(token, None)


@dataclass
class BackgroundJobState:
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
    raw_msg = (
        f"Content-Type: {content_type}\r\nMIME-Version: 1.0\r\n\r\n".encode("latin-1")
        + body
    )
    msg = email.parser.BytesParser(policy=email.policy.default).parsebytes(raw_msg)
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


def _parse_bool_flag(value: Any, default: bool = False) -> bool:
    if isinstance(value, bool):
        return value
    if value is None:
        return default
    return str(value).strip().lower() in ("1", "true", "yes", "on")


def _extract_options(data: dict[str, Any]) -> ImportOptions:
    raw_selected = data.get("selectedSigungu") or []
    if isinstance(raw_selected, str):
        selected = tuple(s.strip() for s in raw_selected.split(",") if s.strip())
    elif isinstance(raw_selected, list):
        selected = tuple(str(s).strip() for s in raw_selected if str(s).strip())
    else:
        selected = ()
    opts = ImportOptions(
        card_scope=str(data.get("cardScope") or CARD_BOTH).strip().upper(),
        merge_mode=str(data.get("mergeMode") or MERGE_MODE_UPSERT).strip().lower(),
        sigungu_scope=str(data.get("sigunguScope") or SIGUNGU_SCOPE_FILE).strip().upper(),
        selected_sigungu=selected,
        default_sigungu=str(data.get("defaultSigungu") or "").strip(),
        exclude_outside_jeonnam=_parse_bool_flag(data.get("excludeOutsideJeonnam"), True),
        source_note=str(data.get("sourceNote") or "").strip(),
    )
    opts.validate()
    return opts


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
        self.max_upload_bytes = max(1024 * 1024, int(max_upload_bytes))
        self._worker_semaphore = threading.BoundedSemaphore(max(1, int(max_workers)))
        self.preview_store = UploadPreviewStore()
        self._job_lock = threading.Lock()
        self.job_state = BackgroundJobState()
        super().__init__(server_address, AdminRequestHandler)

    def process_request(self, request, client_address) -> None:
        if not self._worker_semaphore.acquire(blocking=False):
            self.close_request(request)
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
            self._worker_semaphore.release()

    def get_job_snapshot(self) -> dict[str, Any]:
        with self._job_lock:
            return self.job_state.to_dict()

    def publish_bundle(self, *, trigger: str = "manual") -> dict[str, Any]:
        """현재 DB의 active 매장과 policyInfo로 원자적 앱 번들을 생성·배포한다."""
        stores = self.db.get_all_active_normalized_stores()
        policy = self.db.get_policy_info()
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

    def start_commit_job(
        self,
        staged: StagedUpload,
        *,
        publish_after: bool = False,
        synchronous: bool = False,
    ) -> dict[str, Any]:
        with self._job_lock:
            if self.job_state.running:
                raise RuntimeError("이미 다른 반영/지오코딩 작업이 실행 중입니다.")
            self.job_state = BackgroundJobState(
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
                )
                if publish_after:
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

        if synchronous:
            _worker()
            return self.get_job_snapshot()

        threading.Thread(target=_worker, name="culturemap-commit", daemon=True).start()
        return self.get_job_snapshot()

    def start_batch_regeocode_job(
        self,
        store_ids: list[str],
        *,
        synchronous: bool = False,
    ) -> dict[str, Any]:
        unique_ids = list(dict.fromkeys(s.strip() for s in store_ids if s.strip()))[:_MAX_BATCH_REGEOCODE]
        if not unique_ids:
            raise ValueError("재시도할 매장을 1곳 이상 선택해 주세요.")

        with self._job_lock:
            if self.job_state.running:
                raise RuntimeError("이미 다른 작업이 실행 중입니다.")
            self.job_state = BackgroundJobState(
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
            try:
                for idx, sid in enumerate(unique_ids, start=1):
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
                        else:
                            failed += 1
                            rc = res.fail_reason_code or "no_result"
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
                with self._job_lock:
                    self.job_state.running = False
                    self.job_state.phase = "오류"
                    self.job_state.finished_at = datetime.now(KST).isoformat(timespec="seconds")
                    self.job_state.last_error = str(exc)

        if synchronous:
            _worker()
            return self.get_job_snapshot()
        threading.Thread(target=_worker, name="culturemap-regeocode", daemon=True).start()
        return self.get_job_snapshot()


class AdminRequestHandler(BaseHTTPRequestHandler):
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
        cookie = SimpleCookie()
        try:
            cookie.load(raw_cookie)
        except Exception:
            return None
        morsel = cookie.get(SESSION_COOKIE_NAME)
        return morsel.value if morsel else None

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
        raw_len = self.headers.get("Content-Length")
        if raw_len is None:
            return b""
        try:
            length = int(raw_len)
        except ValueError:
            self._send_json(HTTPStatus.BAD_REQUEST, {"error": "invalid_content_length"})
            return None
        if length < 0 or length > max_bytes:
            self._send_json(
                HTTPStatus.REQUEST_ENTITY_TOO_LARGE,
                {"error": "payload_too_large", "message": f"최대 허용 크기({max_bytes // (1024 * 1024)}MB)를 초과했습니다."},
            )
            return None
        return self.rfile.read(length) if length > 0 else b""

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
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(content_length))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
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

    def _redirect(self, location: str) -> None:
        self.send_response(HTTPStatus.FOUND)
        self.send_header("Location", location)
        self.send_header("Content-Length", "0")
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

    # ------------------------------------------------------------------
    # HTTP Methods Routing
    # ------------------------------------------------------------------
    def do_GET(self) -> None:
        parsed = urlsplit(self.path)
        path = parsed.path
        qs = parse_qs(parsed.query)

        # 정적 UI 및 로그인 페이지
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
            self._serve_static(path[len("/static/") :])
            return

        # 인증 필수 API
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
            if not self._require_auth():
                return
            self._send_json(
                HTTPStatus.OK,
                {
                    "stats": self.server.db.get_summary_stats(),
                    "job": self.server.get_job_snapshot(),
                    "build": self.server.build_meta,
                },
            )
            return

        if path == "/api/stores/export":
            if not self._require_auth():
                return
            fmt = (qs.get("format", ["csv"])[0] or "csv").lower()
            filters = {
                "q": qs.get("q", [""])[0],
                "sigungu": qs.get("sigungu", [""])[0],
                "category": qs.get("category", [""])[0],
                "card_type": qs.get("cardType", [""])[0],
                "status": qs.get("status", ["active"])[0],
                "geocode_status": qs.get("geocodeStatus", [""])[0],
                "manual_locked": qs.get("manualLocked", [""])[0],
            }
            ts = datetime.now(KST).strftime("%Y%m%d_%H%M%S")
            if fmt == "xlsx":
                data = self.server.db.export_stores_xlsx(**filters)
                self._send_bytes(
                    HTTPStatus.OK,
                    data,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    extra_headers=[
                        (
                            "Content-Disposition",
                            f'attachment; filename="jeonnam_culture_stores_{ts}.xlsx"',
                        )
                    ],
                )
            else:
                data = self.server.db.export_stores_csv(**filters)
                self._send_bytes(
                    HTTPStatus.OK,
                    data,
                    "text/csv; charset=utf-8",
                    extra_headers=[
                        (
                            "Content-Disposition",
                            f'attachment; filename="jeonnam_culture_stores_{ts}.csv"',
                        )
                    ],
                )
            return

        if path == "/api/stores":
            if not self._require_auth():
                return
            res = self.server.db.list_stores(
                q=qs.get("q", [""])[0],
                sigungu=qs.get("sigungu", [""])[0],
                category=qs.get("category", [""])[0],
                card_type=qs.get("cardType", [""])[0],
                status=qs.get("status", ["active"])[0],
                geocode_status=qs.get("geocodeStatus", [""])[0],
                manual_locked=qs.get("manualLocked", [""])[0],
                sort_by=qs.get("sortBy", [""])[0],
                sort_dir=qs.get("sortDir", [""])[0],
                page=int(qs.get("page", ["1"])[0] or 1),
                page_size=int(qs.get("pageSize", ["50"])[0] or 50),
            )
            self._send_json(HTTPStatus.OK, res)
            return

        m_store = re.match(r"^/api/stores/([^/]+)$", path)
        if m_store:
            if not self._require_auth():
                return
            store = self.server.db.get_store(unquote(m_store.group(1)))
            if store is None:
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
                return
            self._send_json(HTTPStatus.OK, {"store": store})
            return

        if path == "/api/runs":
            if not self._require_auth():
                return
            res = self.server.db.list_runs(
                page=int(qs.get("page", ["1"])[0] or 1),
                page_size=int(qs.get("pageSize", ["20"])[0] or 20),
            )
            self._send_json(HTTPStatus.OK, res)
            return

        m_run_ch = re.match(r"^/api/runs/(\d+)/changes$", path)
        if m_run_ch:
            if not self._require_auth():
                return
            res = self.server.db.list_run_changes(
                int(m_run_ch.group(1)),
                change_type=qs.get("changeType", [""])[0],
                page=int(qs.get("page", ["1"])[0] or 1),
                page_size=int(qs.get("pageSize", ["50"])[0] or 50),
            )
            self._send_json(HTTPStatus.OK, res)
            return

        if path == "/api/geocode-failures/export":
            if not self._require_auth():
                return
            fmt = (qs.get("format", ["csv"])[0] or "csv").lower()
            filters = {
                "reason_code": qs.get("reasonCode", [""])[0],
                "sigungu": qs.get("sigungu", [""])[0],
                "q": qs.get("q", [""])[0],
            }
            ts = datetime.now(KST).strftime("%Y%m%d_%H%M%S")
            if fmt == "xlsx":
                data = self.server.db.export_geocode_failures_xlsx(**filters)
                self._send_bytes(
                    HTTPStatus.OK,
                    data,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    extra_headers=[
                        (
                            "Content-Disposition",
                            f'attachment; filename="jeonnam_culture_geocode_failures_{ts}.xlsx"',
                        )
                    ],
                )
            else:
                data = self.server.db.export_geocode_failures_csv(**filters)
                self._send_bytes(
                    HTTPStatus.OK,
                    data,
                    "text/csv; charset=utf-8",
                    extra_headers=[
                        (
                            "Content-Disposition",
                            f'attachment; filename="jeonnam_culture_geocode_failures_{ts}.csv"',
                        )
                    ],
                )
            return

        if path == "/api/geocode/candidates":
            if not self._require_auth():
                return
            q = (qs.get("q", [""])[0] or "").strip()
            sigungu = (qs.get("sigungu", [""])[0] or "").strip()
            try:
                limit = max(1, min(10, int(qs.get("limit", ["5"])[0] or 5)))
            except ValueError:
                limit = 5
            try:
                res = self.server.geocoder.search_candidates(q, sigungu=sigungu, limit=limit)
            except ValueError as exc:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {"error": "invalid_query", "message": str(exc)},
                )
                return
            self._send_json(HTTPStatus.OK, res)
            return

        if path == "/api/geocode-failures":
            if not self._require_auth():
                return
            res = self.server.db.list_geocode_failures(
                reason_code=qs.get("reasonCode", [""])[0],
                sigungu=qs.get("sigungu", [""])[0],
                q=qs.get("q", [""])[0],
                page=int(qs.get("page", ["1"])[0] or 1),
                page_size=int(qs.get("pageSize", ["50"])[0] or 50),
            )
            self._send_json(HTTPStatus.OK, res)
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
        path = urlsplit(self.path).path

        if path == "/api/login":
            ctype = (self.headers.get("Content-Type") or "").lower()
            if "application/json" not in ctype:
                self._send_json(
                    HTTPStatus.UNSUPPORTED_MEDIA_TYPE,
                    {"error": "unsupported_media_type"},
                )
                return
            body = self._read_json(64 * 1024)
            if body is None:
                return
            result = self.server.authenticator.authenticate(
                username=str(body.get("username") or ""),
                password=str(body.get("password") or ""),
                client_key=self._client_ip(),
            )
            if not result.ok or result.session is None:
                status = (
                    HTTPStatus.TOO_MANY_REQUESTS
                    if result.locked
                    else HTTPStatus.UNAUTHORIZED
                )
                extra = (
                    [("Retry-After", str(result.retry_after_seconds))]
                    if result.locked
                    else None
                )
                self._send_json(
                    status,
                    {"error": "auth_failed", "message": result.error_message},
                    extra_headers=extra,
                )
                return
            secure_flag = "; Secure" if self.server.authenticator.config.cookie_secure else ""
            cookie_val = (
                f"{SESSION_COOKIE_NAME}={result.session.token}; "
                f"HttpOnly; SameSite=Strict; Path=/; "
                f"Max-Age={self.server.authenticator.config.session_ttl_seconds}{secure_flag}"
            )
            self._send_json(
                HTTPStatus.OK,
                {
                    "username": result.session.username,
                    "csrfToken": result.session.csrf_token,
                },
                extra_headers=[("Set-Cookie", cookie_val)],
            )
            return

        if path == "/api/logout":
            sess = self._require_auth(check_csrf=True)
            if not sess:
                return
            self.server.authenticator.sessions.revoke_session(sess.token)
            self._send_json(
                HTTPStatus.OK,
                {"ok": True},
                extra_headers=[
                    (
                        "Set-Cookie",
                        f"{SESSION_COOKIE_NAME}=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0",
                    )
                ],
            )
            return

        if path == "/api/uploads/preview":
            if not self._require_auth(check_csrf=True):
                return
            self._handle_upload_preview()
            return

        if path == "/api/uploads/commit":
            if not self._require_auth(check_csrf=True):
                return
            body = self._read_json()
            if body is None:
                return
            token = str(body.get("previewToken") or "").strip()
            staged = self.server.preview_store.pop(token)
            if staged is None:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {"error": "preview_expired", "message": "미리보기 세션이 만료되었습니다. 파일을 다시 업로드해 주세요."},
                )
                return
            publish_after = _parse_bool_flag(body.get("publishAfter"), False)
            sync_mode = _parse_bool_flag(body.get("synchronous"), False)
            try:
                job = self.server.start_commit_job(
                    staged, publish_after=publish_after, synchronous=sync_mode
                )
            except RuntimeError as exc:
                self.server.preview_store.put(staged)
                self._send_json(HTTPStatus.CONFLICT, {"error": "job_running", "message": str(exc)})
                return
            self._send_json(HTTPStatus.ACCEPTED if not sync_mode else HTTPStatus.OK, {"job": job})
            return

        if path == "/api/publish":
            if not self._require_auth(check_csrf=True):
                return
            if self.server.get_job_snapshot()["running"]:
                self._send_json(
                    HTTPStatus.CONFLICT,
                    {"error": "job_running", "message": "반영 또는 지오코딩 작업이 끝난 후 배포해 주세요."},
                )
                return
            try:
                pub = self.server.publish_bundle(trigger="manual")
            except Exception as exc:
                logger.exception("번들 배포 실패: %s", exc)
                self._send_json(
                    HTTPStatus.INTERNAL_SERVER_ERROR,
                    {"error": "publish_failed", "message": str(exc)},
                )
                return
            self._send_json(HTTPStatus.OK, pub)
            return

        if path == "/api/stores/bulk":
            if not self._require_auth(check_csrf=True):
                return
            body = self._read_json()
            if body is None:
                return
            ids = body.get("storeIds") or []
            if not isinstance(ids, list):
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {"error": "invalid_store_ids", "message": "storeIds는 배열이어야 합니다."},
                )
                return
            try:
                res = self.server.db.bulk_update_stores(
                    [str(x) for x in ids],
                    action=str(body.get("action") or ""),
                    value=body.get("value"),
                )
            except ValueError as exc:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {"error": "invalid_input", "message": str(exc)},
                )
                return
            self._send_json(HTTPStatus.OK, res)
            return

        if path == "/api/stores":
            if not self._require_auth(check_csrf=True):
                return
            body = self._read_json()
            if body is None:
                return
            try:
                created = self.server.db.create_manual_store(
                    name=str(body.get("name") or ""),
                    category=str(body.get("category") or "OTHER"),
                    raw_category=str(body.get("rawCategory") or ""),
                    sigungu=str(body.get("sigungu") or ""),
                    address=str(body.get("address") or ""),
                    phone=body.get("phone"),
                    business_no=body.get("businessNo"),
                    support_gwangju=_parse_bool_flag(body.get("supportGwangju"), True),
                    support_nh=_parse_bool_flag(body.get("supportNh"), True),
                    latitude=float(body["latitude"]) if body.get("latitude") not in (None, "") else None,
                    longitude=float(body["longitude"]) if body.get("longitude") not in (None, "") else None,
                    is_manual_locked=_parse_bool_flag(body.get("isManualLocked"), True),
                    source_note=str(body.get("sourceNote") or "관리자 수동 등록"),
                )
            except (ValueError, TypeError) as exc:
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "invalid_input", "message": str(exc)})
                return
            # 좌표가 없고 주소가 있으면 즉시 지오코딩 시도
            if created["latitude"] is None and created["address"]:
                ns = NormalizedStore(
                    id=created["id"],
                    name=created["name"],
                    category=created["category"],
                    raw_category=created["rawCategory"],
                    sigungu=created["sigungu"],
                    address=created["address"],
                    phone=created["phone"],
                    support_gwangju=created["supportGwangju"],
                    support_nh=created["supportNh"],
                )
                geo_res, _ = self.server.geocoder.geocode_one(ns)
                updated = self.server.db.apply_geocode_result(created["id"], geo_res)
                if updated is not None:
                    created = updated
            self._send_json(HTTPStatus.CREATED, {"store": created})
            return

        m_restore = re.match(r"^/api/stores/([^/]+)/restore$", path)
        if m_restore:
            if not self._require_auth(check_csrf=True):
                return
            store = self.server.db.restore_store(unquote(m_restore.group(1)))
            if store is None:
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
                return
            self._send_json(HTTPStatus.OK, {"store": store})
            return

        m_regeo = re.match(r"^/api/stores/([^/]+)/regeocode$", path)
        if m_regeo:
            if not self._require_auth(check_csrf=True):
                return
            sid = unquote(m_regeo.group(1))
            item = self.server.db.get_store(sid)
            if item is None:
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
                return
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
            res, _ = self.server.geocoder.geocode_one(ns, bypass_cache=True)
            updated = self.server.db.apply_geocode_result(sid, res)
            self._send_json(
                HTTPStatus.OK,
                {
                    "store": updated,
                    "geocoded": res.ok,
                    "stage": res.stage,
                    "detail": res.fail_reason_detail,
                },
            )
            return

        if path == "/api/geocode-failures/retry":
            if not self._require_auth(check_csrf=True):
                return
            body = self._read_json()
            if body is None:
                return
            ids = body.get("storeIds") or []
            if not isinstance(ids, list):
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "invalid_store_ids"})
                return
            sync_mode = _parse_bool_flag(body.get("synchronous"), False)
            try:
                job = self.server.start_batch_regeocode_job(
                    [str(x) for x in ids], synchronous=sync_mode
                )
            except (ValueError, RuntimeError) as exc:
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "retry_failed", "message": str(exc)})
                return
            self._send_json(HTTPStatus.ACCEPTED if not sync_mode else HTTPStatus.OK, {"job": job})
            return

        if path == "/api/notify/test":
            if not self._require_auth(check_csrf=True):
                return
            ok = self.server.notifier.notify("전남청년 문화복지맵 관리자 대시보드 알림 테스트 메시지입니다.")
            self._send_json(
                HTTPStatus.OK,
                {
                    "sent": ok,
                    "message": "알림 전송 성공" if ok else "notify-server가 미설정되었거나 전송에 실패했습니다.",
                },
            )
            return

        self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})

    def do_PUT(self) -> None:
        path = urlsplit(self.path).path

        if path == "/api/policy":
            if not self._require_auth(check_csrf=True):
                return
            body = self._read_json()
            if body is None:
                return
            saved = self.server.db.save_policy_info(body)
            self._send_json(HTTPStatus.OK, {"policyInfo": saved})
            return

        m_coord = re.match(r"^/api/stores/([^/]+)/coordinates$", path)
        if m_coord:
            sess = self._require_auth(check_csrf=True)
            if not sess:
                return
            body = self._read_json()
            if body is None:
                return
            try:
                lat = float(body["latitude"])
                lng = float(body["longitude"])
                if not (-90.0 <= lat <= 90.0 and -180.0 <= lng <= 180.0):
                    raise ValueError("유효하지 않은 위도/경도 범위입니다.")
            except (KeyError, TypeError, ValueError) as exc:
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "invalid_coords", "message": str(exc)})
                return
            updated = self.server.db.set_manual_coordinate(
                unquote(m_coord.group(1)),
                lat,
                lng,
                memo=str(body.get("memo") or ""),
                updated_by=sess.username,
            )
            if updated is None:
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
                return
            self._send_json(HTTPStatus.OK, {"store": updated})
            return

        m_store = re.match(r"^/api/stores/([^/]+)$", path)
        if m_store:
            if not self._require_auth(check_csrf=True):
                return
            body = self._read_json()
            if body is None:
                return
            try:
                updated = self.server.db.update_store(unquote(m_store.group(1)), body)
            except ValueError as exc:
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "invalid_input", "message": str(exc)})
                return
            if updated is None:
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
                return
            self._send_json(HTTPStatus.OK, {"store": updated})
            return

        self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})

    def do_DELETE(self) -> None:
        path = urlsplit(self.path).path

        m_coord = re.match(r"^/api/stores/([^/]+)/coordinates$", path)
        if m_coord:
            if not self._require_auth(check_csrf=True):
                return
            try:
                updated = self.server.db.clear_manual_coordinate(unquote(m_coord.group(1)))
            except ValueError as exc:
                self._send_json(
                    HTTPStatus.BAD_REQUEST,
                    {"error": "no_manual_coordinate", "message": str(exc)},
                )
                return
            if updated is None:
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
                return
            self._send_json(HTTPStatus.OK, {"store": updated})
            return

        m_store = re.match(r"^/api/stores/([^/]+)$", path)
        if m_store:
            if not self._require_auth(check_csrf=True):
                return
            updated = self.server.db.delete_store(unquote(m_store.group(1)))
            if updated is None:
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
                return
            self._send_json(HTTPStatus.OK, {"store": updated})
            return

        self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})

    # ------------------------------------------------------------------
    # 업로드 미리보기 / 로그 조회 헬퍼
    # ------------------------------------------------------------------
    def _handle_upload_preview(self) -> None:
        ctype = (self.headers.get("Content-Type") or "").lower()
        try:
            if "multipart/form-data" in ctype:
                raw_body = self._read_body(self.server.max_upload_bytes)
                if raw_body is None:
                    return
                fields, files = parse_multipart_form_data(
                    self.headers.get("Content-Type") or "", raw_body
                )
                if "file" not in files:
                    raise ValueError("업로드 파일(file)이 누락되었습니다.")
                filename, file_bytes = files["file"]
                options = _extract_options(fields)
                sheet_name = fields.get("sheetName") or None
                header_row = (
                    int(fields["headerRowIndex"])
                    if fields.get("headerRowIndex", "").strip().isdigit()
                    else None
                )
                col_map = (
                    json.loads(fields["columnMapping"])
                    if fields.get("columnMapping")
                    else None
                )
                staged = StagedUpload(
                    token=secrets.token_urlsafe(18),
                    filename=Path(filename).name,
                    raw_bytes=file_bytes,
                    created_at=time.monotonic(),
                    sheet_name=sheet_name,
                    header_row_override=header_row,
                    column_mapping_override=col_map,
                    options=options,
                )
                self.server.preview_store.put(staged)
            else:
                body = self._read_json()
                if body is None:
                    return
                token = str(body.get("previewToken") or "").strip()
                staged = self.server.preview_store.get(token)
                if staged is None:
                    raise ValueError("미리보기 세션이 만료되었습니다. 파일을 다시 선택해 주세요.")
                staged.options = _extract_options(body)
                if "sheetName" in body:
                    staged.sheet_name = body["sheetName"] or None
                if "headerRowIndex" in body:
                    staged.header_row_override = (
                        None if body["headerRowIndex"] is None else int(body["headerRowIndex"])
                    )
                if "columnMapping" in body:
                    if body["columnMapping"] is None:
                        staged.column_mapping_override = None
                    elif isinstance(body["columnMapping"], dict):
                        staged.column_mapping_override = body["columnMapping"]

            parsed = parse_spreadsheet_bytes(
                staged.filename,
                staged.raw_bytes,
                sheet_name=staged.sheet_name,
                header_row_override=staged.header_row_override,
                column_mapping_override=staged.column_mapping_override,
            )
            plan = build_import_plan(self.server.db, parsed.rows, staged.options)
            resp = build_preview_response(
                parsed, plan, preview_token=staged.token, filename=staged.filename
            )
            self._send_json(HTTPStatus.OK, resp)
        except (ValueError, KeyError, json.JSONDecodeError) as exc:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "preview_failed", "message": str(exc)},
            )
        except Exception as exc:
            logger.exception("엑셀 미리보기 오류: %s", exc)
            self._send_json(
                HTTPStatus.INTERNAL_SERVER_ERROR,
                {"error": "preview_internal_error", "message": str(exc)},
            )

    def _safe_log_path(self, filename: str) -> Optional[Path]:
        if not filename or not _LOG_FILE_NAME_RE.match(filename):
            return None
        base = self.server.log_dir.resolve()
        candidate = (base / filename).resolve()
        if candidate.parent != base or not candidate.is_file():
            return None
        return candidate

    def _handle_list_or_read_logs(self, qs: dict[str, list[str]]) -> None:
        log_dir = self.server.log_dir
        files_info = []
        if log_dir.exists():
            for p in sorted(log_dir.iterdir(), key=lambda x: x.stat().st_mtime, reverse=True):
                if p.is_file() and _LOG_FILE_NAME_RE.match(p.name):
                    st = p.stat()
                    files_info.append(
                        {
                            "name": p.name,
                            "size": st.st_size,
                            "modifiedAt": datetime.fromtimestamp(st.st_mtime, tz=KST).isoformat(
                                timespec="seconds"
                            ),
                        }
                    )

        target_name = qs.get("file", [""])[0] or (files_info[0]["name"] if files_info else "")
        level_filter = (qs.get("level", ["ALL"])[0] or "ALL").upper()
        keyword = (qs.get("q", [""])[0] or "").strip().lower()
        tail_lines = max(50, min(2000, int(qs.get("lines", ["300"])[0] or 300)))

        lines_out: list[str] = []
        total_matched = 0
        if target_name:
            target = self._safe_log_path(target_name)
            if target is not None:
                raw_text = target.read_text(encoding="utf-8", errors="replace")
                all_lines = raw_text.splitlines()
                matched_lines: list[str] = []
                keep_cur = True
                for line in all_lines:
                    m = _LOG_LEVEL_LINE_RE.match(line)
                    if m:
                        lv = m.group(1)
                        if level_filter == "ERROR":
                            keep_cur = lv in ("ERROR", "CRITICAL")
                        elif level_filter == "WARN+":
                            keep_cur = lv in ("WARNING", "ERROR", "CRITICAL")
                        else:
                            keep_cur = True
                    if not keep_cur:
                        continue
                    if keyword and keyword not in line.lower():
                        continue
                    matched_lines.append(line)
                total_matched = len(matched_lines)
                lines_out = matched_lines[-tail_lines:]

        self._send_json(
            HTTPStatus.OK,
            {
                "files": files_info,
                "selectedFile": target_name,
                "lines": lines_out,
                "totalMatched": total_matched,
            },
        )

    def _handle_download_log(self, qs: dict[str, list[str]]) -> None:
        name = qs.get("file", [""])[0]
        target = self._safe_log_path(name)
        if target is None:
            self._send_json(HTTPStatus.NOT_FOUND, {"error": "log_not_found"})
            return
        data = target.read_bytes()
        self._send_bytes(
            HTTPStatus.OK,
            data,
            "text/plain; charset=utf-8",
            extra_headers=[("Content-Disposition", f'attachment; filename="{target.name}"')],
        )
