"""라즈베리파이 단일 Docker 컨테이너용 공개 번들 HTTP 서버(:18090) 및 메인 엔트리포인트."""

from __future__ import annotations

import hashlib
import json
import logging
import os
import signal
import socket
import threading
import time
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Optional
from urllib.parse import urlsplit

from pipeline.admin_auth import AdminAuthenticator, load_admin_auth_config_from_env
from pipeline.admin_server import AdminHTTPServer, DEFAULT_MAX_UPLOAD_MB
from pipeline.builder import DATA_FILE_NAME, MANIFEST_FILE_NAME, load_existing_manifest
from pipeline.geocoder import (
    DEFAULT_GEOCODE_CACHE_DB_NAME,
    BaseGeocoderClient,
    GeocodeCache,
    KakaoGeocoderClient,
    NoOpGeocoderClient,
    StoreGeocoder,
)
from pipeline.logging_config import configure_logging
from pipeline.notifier import BaseNotifier, NoOpNotifier, create_notifier_from_env
from pipeline.store_db import CultureStoreDB, DEFAULT_DB_FILENAME

logger = logging.getLogger(__name__)

DEFAULT_MAX_WORKERS = 32
_BUSY_503_RESPONSE = (
    b"HTTP/1.1 503 Service Unavailable\r\n"
    b"Content-Type: application/json; charset=utf-8\r\n"
    b"Content-Length: 25\r\n"
    b"Retry-After: 5\r\n"
    b"Connection: close\r\n"
    b"Cache-Control: no-cache\r\n"
    b"X-Content-Type-Options: nosniff\r\n\r\n"
    b'{"error":"server_busy"}\r\n'
)


class CultureMapPublicServer(ThreadingHTTPServer):
    """공개 정적 번들(/manifest.json, /stores.json.gz) 및 /health 서빙 서버."""

    allow_reuse_address = True
    daemon_threads = True
    request_queue_size = 64

    def __init__(
        self,
        server_address: tuple[str, int],
        *,
        public_dir: Path,
        build_meta: dict[str, str],
        notifier: Optional[BaseNotifier] = None,
        max_workers: int = DEFAULT_MAX_WORKERS,
    ) -> None:
        self.public_dir = public_dir
        self.build_meta = build_meta
        self.notifier = notifier or NoOpNotifier()
        self.max_workers = max(1, int(max_workers))
        self._worker_semaphore = threading.BoundedSemaphore(self.max_workers)
        self._reject_semaphore = threading.BoundedSemaphore(16)
        self._etag_lock = threading.Lock()
        self._etag_cache: dict[str, tuple[int, int, int, str]] = {}
        self._error_notify_lock = threading.Lock()
        self._error_notify_last: dict[tuple[str, str], float] = {}
        super().__init__(server_address, CultureMapPublicHandler)

    def _reject_busy_async(self, request) -> None:
        if not self._reject_semaphore.acquire(blocking=False):
            self.close_request(request)
            return

        def _runner() -> None:
            try:
                request.settimeout(0.02)
                try:
                    request.recv(4096)
                except OSError:
                    pass
                request.sendall(_BUSY_503_RESPONSE)
                try:
                    request.shutdown(socket.SHUT_WR)
                except OSError:
                    pass
            except OSError:
                pass
            finally:
                self.close_request(request)
                self._reject_semaphore.release()

        threading.Thread(target=_runner, name="culturemap-busy-503", daemon=True).start()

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
            self._worker_semaphore.release()

    def notify_error_with_cooldown(
        self,
        key: tuple[str, str],
        message: str,
        *,
        cooldown_seconds: float = 60.0,
    ) -> bool:
        now = time.monotonic()
        with self._error_notify_lock:
            last = self._error_notify_last.get(key)
            if last is not None and (now - last) < cooldown_seconds:
                return False
            if len(self._error_notify_last) >= 256:
                expired = [
                    k
                    for k, ts in self._error_notify_last.items()
                    if (now - ts) >= cooldown_seconds
                ]
                for k in expired:
                    del self._error_notify_last[k]
                while len(self._error_notify_last) >= 256:
                    del self._error_notify_last[next(iter(self._error_notify_last))]
            self._error_notify_last[key] = now
        self.notifier.notify_error_async(message)
        return True

    def get_file_etag_from_fp(
        self,
        file_path: Path,
        fp,
        st_mtime_ns: int,
        st_size: int,
        st_ino: int = 0,
    ) -> str:
        key = str(file_path)
        with self._etag_lock:
            cached = self._etag_cache.get(key)
            if cached and cached[:3] == (st_ino, st_mtime_ns, st_size):
                return cached[3]
        fp.seek(0)
        digest = hashlib.sha256()
        for chunk in iter(lambda: fp.read(65536), b""):
            digest.update(chunk)
        fp.seek(0)
        etag = f'"{digest.hexdigest()[:16]}"'
        with self._etag_lock:
            self._etag_cache[key] = (st_ino, st_mtime_ns, st_size, etag)
        return etag


class CultureMapPublicHandler(BaseHTTPRequestHandler):
    server: CultureMapPublicServer  # type: ignore[assignment]
    protocol_version = "HTTP/1.1"
    timeout = 15.0

    def version_string(self) -> str:
        return "jeonnam-culturemap"

    def log_message(self, format: str, *args) -> None:  # noqa: A002
        path = urlsplit(getattr(self, "path", "") or "").path
        if path == "/health" and len(args) >= 2 and str(args[1]) == "200":
            logger.debug("%s - %s", self.address_string(), format % args)
        else:
            logger.info("%s - %s", self.address_string(), format % args)

    def do_HEAD(self) -> None:
        self._handle(head_only=True)

    def do_GET(self) -> None:
        self._handle(head_only=False)

    def _method_not_allowed(self) -> None:
        self.close_connection = True
        self._send_json(
            HTTPStatus.METHOD_NOT_ALLOWED,
            {"error": "method_not_allowed"},
            extra_headers=[("Allow", "GET, HEAD")],
        )

    def do_POST(self) -> None:
        self._method_not_allowed()

    def do_PUT(self) -> None:
        self._method_not_allowed()

    def do_DELETE(self) -> None:
        self._method_not_allowed()

    def do_PATCH(self) -> None:
        self._method_not_allowed()

    def do_OPTIONS(self) -> None:
        self._method_not_allowed()

    def _handle(self, *, head_only: bool) -> None:
        self.close_connection = True
        try:
            path = urlsplit(self.path).path
            if path == "/health":
                self._serve_health(head_only=head_only)
            elif path == f"/{MANIFEST_FILE_NAME}":
                self._serve_file(
                    self.server.public_dir / MANIFEST_FILE_NAME,
                    "application/json; charset=utf-8",
                    head_only=head_only,
                )
            elif path == f"/{DATA_FILE_NAME}":
                self._serve_file(
                    self.server.public_dir / DATA_FILE_NAME,
                    "application/gzip",
                    head_only=head_only,
                )
            else:
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"}, head_only=head_only)
        except (BrokenPipeError, ConnectionResetError, TimeoutError):
            logger.debug("공개 서버 클라이언트 연결 종료: %s", urlsplit(self.path).path)
        except Exception as exc:
            clean_path = urlsplit(self.path).path or "/"
            logger.exception("공개 서버 요청 처리 중 오류 (%s): %s", clean_path, exc)
            self.server.notify_error_with_cooldown(
                (clean_path, type(exc).__name__),
                f"전남청년 문화복지맵 공개 서버 5xx 오류 ({clean_path}): {type(exc).__name__}",
            )
            try:
                self._send_json(
                    HTTPStatus.INTERNAL_SERVER_ERROR,
                    {"error": "internal_server_error"},
                    head_only=head_only,
                )
            except OSError:
                pass

    def _serve_health(self, *, head_only: bool) -> None:
        manifest = load_existing_manifest(self.server.public_dir)
        payload = {
            "status": "ok",
            "bundleReady": manifest is not None,
            "version": manifest.get("version") if manifest else None,
            "totalCount": manifest.get("totalCount", 0) if manifest else 0,
            "geocodedCount": manifest.get("geocodedCount", 0) if manifest else 0,
            "build": self.server.build_meta,
        }
        self._send_json(HTTPStatus.OK, payload, head_only=head_only)

    def _serve_file(self, file_path: Path, content_type: str, *, head_only: bool) -> None:
        if not file_path.is_file():
            self._send_json(
                HTTPStatus.SERVICE_UNAVAILABLE,
                {"error": "bundle_not_published", "message": "아직 배포된 사용처 번들이 없습니다."},
                head_only=head_only,
            )
            return

        with file_path.open("rb") as fp:
            st = os.fstat(fp.fileno())
            etag = self.server.get_file_etag_from_fp(
                file_path, fp, st.st_mtime_ns, st.st_size, st_ino=st.st_ino
            )
            inm = (self.headers.get("If-None-Match") or "").strip()
            if inm and (
                inm == "*"
                or etag in [t.strip().removeprefix("W/").removeprefix("w/") for t in inm.split(",")]
            ):
                self.send_response(HTTPStatus.NOT_MODIFIED)
                self.send_header("ETag", etag)
                self.send_header("Cache-Control", "no-cache")
                self.send_header("X-Content-Type-Options", "nosniff")
                self.send_header("Connection", "close")
                self.end_headers()
                return

            self.send_response(HTTPStatus.OK)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(st.st_size))
            self.send_header("ETag", etag)
            self.send_header("Cache-Control", "no-cache")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Connection", "close")
            self.end_headers()
            if not head_only:
                for chunk in iter(lambda: fp.read(65536), b""):
                    self.wfile.write(chunk)

    def _send_json(
        self,
        status: int,
        payload: dict,
        *,
        head_only: bool = False,
        extra_headers: Optional[list[tuple[str, str]]] = None,
    ) -> None:
        raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-cache")
        self.send_header("X-Content-Type-Options", "nosniff")
        if self.close_connection:
            self.send_header("Connection", "close")
        if extra_headers:
            for k, v in extra_headers:
                self.send_header(k, v)
        self.end_headers()
        if not head_only:
            self.wfile.write(raw)


def _build_geocoder(data_dir: Path) -> StoreGeocoder:
    provider = (os.getenv("GEOCODER_PROVIDER") or "kakao").strip().lower()
    kakao_key = (os.getenv("KAKAO_REST_API_KEY") or "").strip()
    delay = float(os.getenv("GEOCODE_DELAY_SECONDS") or "0.08")
    checkpoint_every = int(os.getenv("CHECKPOINT_EVERY") or "100")
    retry_days = int(os.getenv("GEOCODE_FAILED_RETRY_DAYS") or "14")

    client: BaseGeocoderClient
    if provider == "kakao" and kakao_key:
        client = KakaoGeocoderClient(kakao_key, delay_seconds=delay)
    else:
        if provider != "none":
            logger.warning("KAKAO_REST_API_KEY가 비어 있어 NoOp 지오코더로 기동합니다.")
        client = NoOpGeocoderClient()

    cache = GeocodeCache(data_dir / "cache" / DEFAULT_GEOCODE_CACHE_DB_NAME)
    return StoreGeocoder(
        client=client,
        cache=cache,
        checkpoint_every=checkpoint_every,
        retry_failed_days=retry_days,
        typos_path=data_dir / "cache" / "address_typos.json",
    )


def main() -> int:
    data_dir = Path((os.getenv("DATA_DIR") or "/data").strip() or "/data")
    for sub in ("cache", "public", "logs", "history", "uploads"):
        (data_dir / sub).mkdir(parents=True, exist_ok=True)

    configure_logging(role="server", data_dir=data_dir)

    host = (os.getenv("SERVER_HOST") or "0.0.0.0").strip()
    port = int(os.getenv("SERVER_PORT") or "18090")
    admin_enabled = (os.getenv("ADMIN_ENABLED") or "true").strip().lower() in (
        "1",
        "true",
        "yes",
        "on",
    )
    admin_host = (os.getenv("ADMIN_HOST") or "0.0.0.0").strip()
    admin_port = int(os.getenv("ADMIN_PORT") or "18091")
    notify_on_publish = (os.getenv("NOTIFY_ON_PUBLISH") or "true").strip().lower() in (
        "1",
        "true",
        "yes",
        "on",
    )
    try:
        notify_geocode_fail_rate_threshold = max(
            0.0, min(1.0, float(os.getenv("NOTIFY_GEOCODE_FAIL_RATE_THRESHOLD") or "0.10"))
        )
    except ValueError:
        notify_geocode_fail_rate_threshold = 0.10
    max_upload_mb = int(os.getenv("ADMIN_MAX_UPLOAD_MB") or str(DEFAULT_MAX_UPLOAD_MB))

    build_meta = {
        "appVersion": os.getenv("APP_VERSION", "dev"),
        "gitCommit": os.getenv("GIT_COMMIT_HASH", "unknown"),
        "buildDate": os.getenv("BUILD_DATE", "unknown"),
        "buildNumber": os.getenv("BUILD_NUMBER", "local"),
    }

    notifier = create_notifier_from_env(
        url=os.getenv("NOTIFY_API_URL", ""),
        app_key=os.getenv("NOTIFY_APP_KEY", ""),
        application_id=os.getenv("NOTIFY_APPLICATION_ID", "jeonnam-culturemap-server"),
    )
    db = CultureStoreDB(data_dir / "history" / DEFAULT_DB_FILENAME)
    geocoder = _build_geocoder(data_dir)
    public_dir = data_dir / "public"

    public_server = CultureMapPublicServer(
        (host, port),
        public_dir=public_dir,
        build_meta=build_meta,
        notifier=notifier,
    )

    admin_server: Optional[AdminHTTPServer] = None
    admin_thread: Optional[threading.Thread] = None
    if admin_enabled:
        auth_cfg = load_admin_auth_config_from_env()
        authenticator = AdminAuthenticator(auth_cfg)
        admin_server = AdminHTTPServer(
            (admin_host, admin_port),
            db=db,
            geocoder=geocoder,
            public_dir=public_dir,
            log_dir=data_dir / "logs",
            authenticator=authenticator,
            build_meta=build_meta,
            notifier=notifier,
            notify_on_publish=notify_on_publish,
            notify_geocode_fail_rate_threshold=notify_geocode_fail_rate_threshold,
            max_upload_bytes=max_upload_mb * 1024 * 1024,
        )
        admin_thread = threading.Thread(
            target=admin_server.serve_forever,
            kwargs={"poll_interval": 0.5},
            name="culturemap-admin-http",
            daemon=True,
        )
        admin_thread.start()
        logger.info("내부 관리자 웹 대시보드 시작: http://%s:%d", admin_host, admin_port)

    shutdown_once = threading.Event()

    def _shutdown(signum, _frame) -> None:
        if shutdown_once.is_set():
            return
        shutdown_once.set()
        logger.info("종료 신호(%s) 수신 — 서버를 안전하게 중지합니다.", signum)
        if admin_server is not None:
            admin_server.request_shutdown()
        threading.Thread(target=public_server.shutdown, daemon=True).start()

    signal.signal(signal.SIGINT, _shutdown)
    signal.signal(signal.SIGTERM, _shutdown)

    logger.info("공개 번들 HTTP 서버 시작: http://%s:%d", host, port)
    try:
        public_server.serve_forever(poll_interval=0.5)
    finally:
        if admin_server is not None:
            admin_server.request_shutdown()
            admin_server.shutdown()
        if admin_thread is not None and admin_thread.is_alive():
            admin_thread.join(timeout=5.0)
        if admin_server is not None:
            admin_server.wait_for_active_job(timeout=5.0)
        public_server.server_close()
        if admin_server is not None:
            admin_server.server_close()
        BaseNotifier.shutdown_executor(wait=True, timeout=3.0)
        geocoder.close()
        notifier.close()
        logger.info("서버가 정상 종료되었습니다.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
