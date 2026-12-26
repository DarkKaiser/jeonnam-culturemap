"""notify-server REST API (POST /api/v1/notifications) 호환 텔레그램 알림 클라이언트."""

from __future__ import annotations

import logging
import threading
import time
import weakref
from concurrent.futures import Future, ThreadPoolExecutor, wait as wait_futures
from dataclasses import dataclass
from typing import Optional
from urllib.parse import urlparse

import requests

logger = logging.getLogger(__name__)

DEFAULT_APPLICATION_ID = "jeonnam-culturemap-server"
MAX_ERROR_BODY_CHARS = 256
_MAX_ASYNC_WORKERS = 2
_MAX_PENDING_ASYNC_TASKS = 32


@dataclass(frozen=True)
class NotifyConfig:
    url: str
    app_key: str
    application_id: str = DEFAULT_APPLICATION_ID
    timeout_seconds: float = 10.0
    max_retries: int = 1
    retry_delay_seconds: float = 1.0

    def validate(self) -> None:
        if not self.url.strip():
            raise ValueError("notify-server URL이 누락되었습니다.")
        parsed = urlparse(self.url.strip())
        if parsed.scheme not in ("http", "https") or not parsed.netloc:
            raise ValueError(f"유효하지 않은 notify-server URL입니다: {self.url}")
        if not self.app_key.strip():
            raise ValueError("notify-server AppKey가 누락되었습니다.")
        if not self.application_id.strip():
            raise ValueError("notify-server ApplicationID가 누락되었습니다.")


class BaseNotifier:
    _executor_lock = threading.Lock()
    _executor: Optional[ThreadPoolExecutor] = None
    _pending_semaphore = threading.BoundedSemaphore(_MAX_PENDING_ASYNC_TASKS)
    _active_futures: set[Future] = set()

    @classmethod
    def _get_executor(cls) -> ThreadPoolExecutor:
        with cls._executor_lock:
            if cls._executor is None:
                cls._executor = ThreadPoolExecutor(
                    max_workers=_MAX_ASYNC_WORKERS,
                    thread_name_prefix="culturemap-notifier",
                )
            return cls._executor

    @classmethod
    def shutdown_executor(
        cls, *, wait: bool = False, timeout: Optional[float] = None
    ) -> None:
        with cls._executor_lock:
            executor = cls._executor
            cls._executor = None
            cls._pending_semaphore = threading.BoundedSemaphore(_MAX_PENDING_ASYNC_TASKS)
            futures = list(cls._active_futures)
            cls._active_futures.clear()
        if executor is not None:
            if wait and timeout is not None:
                if futures:
                    wait_futures(futures, timeout=max(0.0, float(timeout)))
                executor.shutdown(wait=False, cancel_futures=True)
            else:
                executor.shutdown(wait=wait, cancel_futures=not wait)

    def _submit_async(self, fn, message: str) -> None:
        sem = self._pending_semaphore
        if not sem.acquire(blocking=False):
            logger.warning("비동기 알림 대기 큐가 가득 차서 전송을 생략합니다.")
            return

        def _task() -> None:
            try:
                fn(message)
            except Exception:
                logger.exception("비동기 알림 처리 중 오류가 발생했습니다.")
            finally:
                sem.release()

        try:
            with self._executor_lock:
                if self._executor is None:
                    self._executor = ThreadPoolExecutor(
                        max_workers=_MAX_ASYNC_WORKERS,
                        thread_name_prefix="culturemap-notifier",
                    )
                fut = self._executor.submit(_task)
                self._active_futures.add(fut)
            fut.add_done_callback(self._discard_future)
        except Exception:
            sem.release()

    @classmethod
    def _discard_future(cls, fut: Future) -> None:
        with cls._executor_lock:
            cls._active_futures.discard(fut)

    def notify(self, message: str) -> bool:
        raise NotImplementedError

    def notify_error(self, message: str) -> bool:
        raise NotImplementedError

    def notify_async(self, message: str) -> None:
        self._submit_async(self.notify, message)

    def notify_error_async(self, message: str) -> None:
        self._submit_async(self.notify_error, message)

    def close_current_thread_session(self) -> None:
        """현재 스레드에 바인딩된 HTTP 세션 리소스를 정리한다."""

    def close(self) -> None:
        """클라이언트가 보유한 모든 HTTP 세션 리소스를 정리한다."""


class NoOpNotifier(BaseNotifier):
    def notify(self, message: str) -> bool:
        logger.debug("[NoOpNotifier][INFO] %s", message)
        return False

    def notify_error(self, message: str) -> bool:
        logger.debug("[NoOpNotifier][ERROR] %s", message)
        return False


class NotifyClient(BaseNotifier):
    def __init__(
        self,
        config: NotifyConfig,
        session: Optional[requests.Session] = None,
    ) -> None:
        config.validate()
        self.config = NotifyConfig(
            url=config.url.strip(),
            app_key=config.app_key.strip(),
            application_id=config.application_id.strip(),
            timeout_seconds=config.timeout_seconds,
            max_retries=max(0, int(config.max_retries)),
            retry_delay_seconds=max(0.0, float(config.retry_delay_seconds)),
        )
        self._injected_session = session
        self._thread_local = threading.local()
        self._sessions_lock = threading.Lock()
        self._tracked_sessions: set[requests.Session] = set()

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

    def notify(self, message: str) -> bool:
        return self._send(message=message, error_occurred=False)

    def notify_error(self, message: str) -> bool:
        return self._send(message=message, error_occurred=True)

    def _send(self, message: str, error_occurred: bool) -> bool:
        trimmed = (message or "").strip()
        if not trimmed:
            return False
        payload = {
            "application_id": self.config.application_id,
            "message": trimmed,
            "error_occurred": error_occurred,
        }
        headers = {
            "Content-Type": "application/json",
            "Cache-Control": "no-cache",
            "X-App-Key": self.config.app_key,
            "X-Application-Id": self.config.application_id,
        }
        total_attempts = self.config.max_retries + 1
        for attempt in range(total_attempts):
            try:
                resp = self._get_session().post(
                    self.config.url,
                    json=payload,
                    headers=headers,
                    timeout=self.config.timeout_seconds,
                )
                if 200 <= resp.status_code < 300:
                    return True
                if resp.status_code >= 500 and attempt + 1 < total_attempts:
                    time.sleep(self.config.retry_delay_seconds)
                    continue
                body = (resp.text or "").strip()[:MAX_ERROR_BODY_CHARS]
                logger.warning("notify-server 비정상 응답 (status=%d, body=%s)", resp.status_code, body)
                return False
            except requests.RequestException as exc:
                if attempt + 1 < total_attempts:
                    time.sleep(self.config.retry_delay_seconds)
                    continue
                logger.warning("notify-server 전송 실패: %s", exc)
                return False
        return False


def create_notifier_from_env(
    url: str,
    app_key: str,
    application_id: str = DEFAULT_APPLICATION_ID,
    debug: bool = False,
) -> BaseNotifier:
    if not url.strip() or not app_key.strip():
        logger.info("NOTIFY_API_URL 또는 NOTIFY_APP_KEY 미설정 — 알림 비활성화로 기동합니다.")
        return NoOpNotifier()
    try:
        return NotifyClient(
            NotifyConfig(
                url=url,
                app_key=app_key,
                application_id=application_id or DEFAULT_APPLICATION_ID,
            )
        )
    except ValueError as exc:
        if debug:
            logger.warning("notify-server 설정 오류(디버그 우회): %s", exc)
            return NoOpNotifier()
        raise
