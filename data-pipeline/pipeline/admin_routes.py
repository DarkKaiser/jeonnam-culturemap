"""관리자 HTTP 서버 도메인별 라우트 핸들러 믹스인 및 로그 스트리밍 헬퍼."""

from __future__ import annotations

import collections
from dataclasses import replace
import json
import logging
import math
import os
import re
import secrets
import time
from datetime import datetime
from http import HTTPStatus
from pathlib import Path
from typing import Any, Optional
from urllib.parse import unquote

from pipeline.admin_auth import SESSION_COOKIE_NAME
from pipeline.builder import KST
from pipeline.categories import CARD_BOTH
from pipeline.excel_importer import parse_spreadsheet_bytes
from pipeline.merger import (
    ImportOptions,
    MERGE_MODE_UPSERT,
    SIGUNGU_SCOPE_FILE,
    build_import_plan,
    build_preview_response,
)
from pipeline.normalizer import NormalizedStore

logger = logging.getLogger(__name__)

_LOG_FILE_NAME_RE = re.compile(r"^[A-Za-z0-9._-]+\.log(?:\.\d{4}-\d{2}-\d{2}(?:\.\d+)?)?$")
_LOG_LEVEL_LINE_RE = re.compile(
    r"^\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\s+\[(DEBUG|INFO|WARNING|ERROR|CRITICAL)\]"
)
_LOG_TAIL_CHUNK_BYTES = 65536


class BadQueryParamError(ValueError):
    """잘못된 쿼리 파라미터 전달 시 400 응답으로 변환되는 예외."""


def parse_bool_flag(value: Any, default: bool = False) -> bool:
    if isinstance(value, bool):
        return value
    if value is None:
        return default
    return str(value).strip().lower() in ("1", "true", "yes", "on")


def parse_int_query(
    qs: dict[str, list[str]],
    key: str,
    default: int,
    *,
    min_value: Optional[int] = None,
    max_value: Optional[int] = None,
) -> int:
    raw = (qs.get(key, [""])[0] or "").strip()
    if not raw:
        val = default
    else:
        try:
            val = int(raw)
        except ValueError as exc:
            raise BadQueryParamError(f"유효하지 않은 정수 파라미터입니다 ({key}): {raw}") from exc
    if min_value is not None:
        val = max(min_value, val)
    if max_value is not None:
        val = min(max_value, val)
    return val


def extract_import_options(data: dict[str, Any]) -> ImportOptions:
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
        exclude_outside_jeonnam=parse_bool_flag(data.get("excludeOutsideJeonnam"), True),
        source_note=str(data.get("sourceNote") or "").strip(),
    )
    opts.validate()
    return opts


def _parse_optional_coord(body: dict[str, Any], key: str) -> Optional[float]:
    val = body.get(key)
    if val is None or val == "":
        return None
    if isinstance(val, bool):
        raise ValueError(f"유효한 숫자 좌표가 아닙니다 ({key}).")
    fval = float(val)
    if not math.isfinite(fval):
        raise ValueError(f"유효한 유한 숫자 좌표가 아닙니다 ({key}).")
    return fval


def read_log_tail(
    target: Path,
    *,
    level_filter: str = "ALL",
    keyword: str = "",
    tail_lines: int = 300,
) -> tuple[list[str], int]:
    """메모리 효율적으로 로그 파일에서 필터링된 최근 N줄과 매칭 건수를 읽는다."""
    # 필터·키워드가 없으면 파일 끝에서 역방향 청크로 tail_lines만 읽기 (10MB 전체 로드 방지)
    if level_filter == "ALL" and not keyword:
        file_size = target.stat().st_size
        if file_size == 0:
            return [], 0
        # 512KB 이하 소용량 파일은 정확 totalMatched 집계를 위해 스트리밍 스캔
        if file_size > 512 * 1024:
            chunks: list[bytes] = []
            newline_count = 0
            with target.open("rb") as fp:
                pos = file_size
                while pos > 0 and newline_count <= tail_lines:
                    read_size = min(_LOG_TAIL_CHUNK_BYTES, pos)
                    pos -= read_size
                    fp.seek(pos)
                    buf = fp.read(read_size)
                    chunks.append(buf)
                    newline_count += buf.count(b"\n")
            data = b"".join(reversed(chunks))
            text = data.decode("utf-8", errors="replace")
            lines = text.splitlines()
            if pos > 0 and len(lines) > tail_lines:
                lines = lines[-tail_lines:]
            elif pos > 0 and lines:
                lines = lines[1:]
            result = lines[-tail_lines:]
            return result, len(result)

    # 스트리밍 라인 단위 필터링 + deque(maxlen=tail_lines)로 메모리 O(tail_lines) 유지
    tail_buf: collections.deque[str] = collections.deque(maxlen=tail_lines)
    total_matched = 0
    keep_cur = True
    with target.open("r", encoding="utf-8", errors="replace") as fp:
        for raw_line in fp:
            line = raw_line.rstrip("\r\n")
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
            total_matched += 1
            tail_buf.append(line)
    return list(tail_buf), total_matched


class AdminAuthRoutesMixin:
    """인증(/api/login, /api/logout, /api/me) 라우트 믹스인."""

    def _route_login(self) -> None:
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

    def _route_logout(self) -> None:
        sess = self._require_auth(check_csrf=True)
        if not sess:
            return
        self.server.authenticator.sessions.revoke_session(sess.token)
        secure_flag = "; Secure" if self.server.authenticator.config.cookie_secure else ""
        self._send_json(
            HTTPStatus.OK,
            {"ok": True},
            extra_headers=[
                (
                    "Set-Cookie",
                    f"{SESSION_COOKIE_NAME}=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0{secure_flag}",
                )
            ],
        )


class AdminUploadRoutesMixin:
    """업로드 미리보기·커밋·배포·회차 이력 라우트 믹스인."""

    def _route_list_runs(self, qs: dict[str, list[str]]) -> None:
        if not self._require_auth():
            return
        res = self.server.db.list_runs(
            page=parse_int_query(qs, "page", 1, min_value=1),
            page_size=parse_int_query(qs, "pageSize", 20, min_value=1, max_value=100),
        )
        self._send_json(HTTPStatus.OK, res)

    def _route_list_run_changes(self, run_id: int, qs: dict[str, list[str]]) -> None:
        if not self._require_auth():
            return
        res = self.server.db.list_run_changes(
            run_id,
            change_type=qs.get("changeType", [""])[0],
            page=parse_int_query(qs, "page", 1, min_value=1),
            page_size=parse_int_query(qs, "pageSize", 50, min_value=1, max_value=200),
        )
        self._send_json(HTTPStatus.OK, res)

    def _route_upload_preview(self) -> None:
        from pipeline.admin_server import StagedUpload, parse_multipart_form_data

        if not self._require_auth(check_csrf=True):
            return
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
                options = extract_import_options(fields)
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
                if col_map is not None and not isinstance(col_map, dict):
                    raise ValueError("columnMapping은 JSON 객체여야 합니다.")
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
                parsed = parse_spreadsheet_bytes(
                    staged.filename,
                    staged.raw_bytes,
                    sheet_name=staged.sheet_name,
                    header_row_override=staged.header_row_override,
                    column_mapping_override=staged.column_mapping_override,
                )
                plan = build_import_plan(self.server.db, parsed.rows, staged.options)
                self.server.preview_store.put(staged)
            else:
                body = self._read_json()
                if body is None:
                    return
                token = str(body.get("previewToken") or "").strip()
                options = extract_import_options(body)
                sheet_name_set = "sheetName" in body
                sheet_name_val = (body["sheetName"] or None) if sheet_name_set else None
                header_row_set = "headerRowIndex" in body
                raw_header_row = body.get("headerRowIndex")
                if not header_row_set or raw_header_row is None or raw_header_row == "":
                    header_row_val = None
                elif isinstance(raw_header_row, bool):
                    raise ValueError("headerRowIndex는 정수여야 합니다.")
                else:
                    header_row_val = int(raw_header_row)
                col_map_set = "columnMapping" in body
                col_map_val: Optional[dict[str, Optional[int]]] = None
                if col_map_set:
                    if body["columnMapping"] is None:
                        col_map_val = None
                    elif isinstance(body["columnMapping"], dict):
                        col_map_val = dict(body["columnMapping"])
                    else:
                        raise ValueError("columnMapping은 객체 또는 null이어야 합니다.")

                existing = self.server.preview_store.get(token)
                if existing is None:
                    raise ValueError("미리보기 세션이 만료되었습니다. 파일을 다시 선택해 주세요.")
                candidate = replace(
                    existing,
                    options=options,
                    sheet_name=sheet_name_val if sheet_name_set else existing.sheet_name,
                    header_row_override=(
                        header_row_val if header_row_set else existing.header_row_override
                    ),
                    column_mapping_override=(
                        col_map_val if col_map_set else existing.column_mapping_override
                    ),
                )
                parsed = parse_spreadsheet_bytes(
                    candidate.filename,
                    candidate.raw_bytes,
                    sheet_name=candidate.sheet_name,
                    header_row_override=candidate.header_row_override,
                    column_mapping_override=candidate.column_mapping_override,
                )
                plan = build_import_plan(self.server.db, parsed.rows, candidate.options)
                staged = self.server.preview_store.update_and_clone(
                    token,
                    options=options,
                    sheet_name_set=sheet_name_set,
                    sheet_name=sheet_name_val,
                    header_row_set=header_row_set,
                    header_row_override=header_row_val,
                    col_map_set=col_map_set,
                    column_mapping_override=col_map_val,
                )
                if staged is None:
                    raise ValueError("미리보기 세션이 만료되었습니다. 파일을 다시 선택해 주세요.")

            resp = build_preview_response(
                parsed, plan, preview_token=staged.token, filename=staged.filename
            )
            self._send_json(HTTPStatus.OK, resp)
        except (ValueError, KeyError, TypeError, json.JSONDecodeError) as exc:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "preview_failed", "message": str(exc)},
            )
        except Exception as exc:
            logger.exception("엑셀 미리보기 오류: %s", exc)
            self._send_json(
                HTTPStatus.INTERNAL_SERVER_ERROR,
                {
                    "error": "preview_internal_error",
                    "message": "엑셀 미리보기 처리 중 서버 오류가 발생했습니다.",
                },
            )

    def _route_delete_preview(self, raw_token: str) -> None:
        if not self._require_auth(check_csrf=True):
            return
        removed = self.server.preview_store.delete(unquote(raw_token))
        self._send_json(HTTPStatus.OK, {"deleted": removed})

    def _route_upload_commit(self) -> None:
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
                {
                    "error": "preview_expired",
                    "message": "미리보기 세션이 만료되었습니다. 파일을 다시 업로드해 주세요.",
                },
            )
            return
        publish_after = parse_bool_flag(body.get("publishAfter"), False)
        sync_mode = parse_bool_flag(body.get("synchronous"), False)
        try:
            job = self.server.start_commit_job(
                staged, publish_after=publish_after, synchronous=sync_mode
            )
        except RuntimeError as exc:
            self.server.preview_store.put(staged)
            self._send_json(HTTPStatus.CONFLICT, {"error": "job_running", "message": str(exc)})
            return
        self._send_json(HTTPStatus.ACCEPTED if not sync_mode else HTTPStatus.OK, {"job": job})

    def _route_publish(self) -> None:
        if not self._require_auth(check_csrf=True):
            return
        try:
            pub = self.server.publish_bundle_manual()
        except RuntimeError as exc:
            self._send_json(
                HTTPStatus.CONFLICT,
                {"error": "job_running", "message": str(exc)},
            )
            return
        except Exception as exc:
            logger.exception("번들 배포 실패: %s", exc)
            self._send_json(
                HTTPStatus.INTERNAL_SERVER_ERROR,
                {
                    "error": "publish_failed",
                    "message": "번들 배포 중 서버 오류가 발생했습니다.",
                },
            )
            return
        self._send_json(HTTPStatus.OK, pub)


class AdminStoreRoutesMixin:
    """사용처 CRUD·내보내기·지오코딩·정책 라우트 믹스인."""

    def _route_export_stores(self, qs: dict[str, list[str]]) -> None:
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

    def _route_list_stores(self, qs: dict[str, list[str]]) -> None:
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
            page=parse_int_query(qs, "page", 1, min_value=1),
            page_size=parse_int_query(qs, "pageSize", 50, min_value=1, max_value=200),
        )
        self._send_json(HTTPStatus.OK, res)

    def _route_get_store(self, raw_store_id: str) -> None:
        if not self._require_auth():
            return
        store = self.server.db.get_store(unquote(raw_store_id))
        if store is None:
            self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
            return
        self._send_json(HTTPStatus.OK, {"store": store})

    def _route_create_store(self) -> None:
        if not self._require_auth(check_csrf=True):
            return
        body = self._read_json()
        if body is None:
            return
        try:
            lat = _parse_optional_coord(body, "latitude")
            lng = _parse_optional_coord(body, "longitude")
            created = self.server.db.create_manual_store(
                name=str(body.get("name") or ""),
                category=str(body.get("category") or "OTHER"),
                raw_category=str(body.get("rawCategory") or ""),
                sigungu=str(body.get("sigungu") or ""),
                address=str(body.get("address") or ""),
                phone=body.get("phone"),
                business_no=body.get("businessNo"),
                support_gwangju=parse_bool_flag(body.get("supportGwangju"), True),
                support_nh=parse_bool_flag(body.get("supportNh"), True),
                latitude=lat,
                longitude=lng,
                is_manual_locked=parse_bool_flag(body.get("isManualLocked"), True),
                source_note=str(body.get("sourceNote") or "관리자 수동 등록"),
            )
        except (ValueError, TypeError) as exc:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "invalid_input", "message": str(exc)},
            )
            return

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

    def _route_bulk_stores(self) -> None:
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

    def _route_update_store(self, raw_store_id: str) -> None:
        if not self._require_auth(check_csrf=True):
            return
        body = self._read_json()
        if body is None:
            return
        try:
            updated = self.server.db.update_store(unquote(raw_store_id), body)
        except ValueError as exc:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "invalid_input", "message": str(exc)},
            )
            return
        if updated is None:
            self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
            return
        self._send_json(HTTPStatus.OK, {"store": updated})

    def _route_delete_store(self, raw_store_id: str) -> None:
        if not self._require_auth(check_csrf=True):
            return
        updated = self.server.db.delete_store(unquote(raw_store_id))
        if updated is None:
            self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
            return
        self._send_json(HTTPStatus.OK, {"store": updated})

    def _route_restore_store(self, raw_store_id: str) -> None:
        if not self._require_auth(check_csrf=True):
            return
        store = self.server.db.restore_store(unquote(raw_store_id))
        if store is None:
            self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
            return
        self._send_json(HTTPStatus.OK, {"store": store})

    def _route_regeocode_store(self, raw_store_id: str) -> None:
        if not self._require_auth(check_csrf=True):
            return
        sid = unquote(raw_store_id)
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
        had_existing_coord = item["latitude"] is not None and item["longitude"] is not None
        updated = self.server.db.apply_geocode_result(sid, res)
        preserved_existing = (
            not res.ok
            and had_existing_coord
            and updated is not None
            and updated["latitude"] is not None
            and updated["longitude"] is not None
        )
        self._send_json(
            HTTPStatus.OK,
            {
                "store": updated,
                "geocoded": res.ok,
                "stage": res.stage,
                "detail": res.fail_reason_detail,
                "preservedExisting": preserved_existing,
            },
        )

    def _route_set_coordinates(self, raw_store_id: str) -> None:
        sess = self._require_auth(check_csrf=True)
        if not sess:
            return
        body = self._read_json()
        if body is None:
            return
        try:
            lat = _parse_optional_coord(body, "latitude")
            lng = _parse_optional_coord(body, "longitude")
            if lat is None or lng is None:
                raise ValueError("위도와 경도를 모두 입력해 주세요.")
            updated = self.server.db.set_manual_coordinate(
                unquote(raw_store_id),
                lat,
                lng,
                memo=str(body.get("memo") or ""),
                updated_by=sess.username,
            )
        except (KeyError, TypeError, ValueError) as exc:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "invalid_coords", "message": str(exc)},
            )
            return
        if updated is None:
            self._send_json(HTTPStatus.NOT_FOUND, {"error": "store_not_found"})
            return
        self._send_json(HTTPStatus.OK, {"store": updated})

    def _route_clear_coordinates(self, raw_store_id: str) -> None:
        if not self._require_auth(check_csrf=True):
            return
        try:
            updated = self.server.db.clear_manual_coordinate(unquote(raw_store_id))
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

    def _route_geocode_candidates(self, qs: dict[str, list[str]]) -> None:
        if not self._require_auth():
            return
        q = (qs.get("q", [""])[0] or "").strip()
        sigungu = (qs.get("sigungu", [""])[0] or "").strip()
        limit = parse_int_query(qs, "limit", 5, min_value=1, max_value=10)
        try:
            res = self.server.geocoder.search_candidates(q, sigungu=sigungu, limit=limit)
        except ValueError as exc:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "invalid_query", "message": str(exc)},
            )
            return
        self._send_json(HTTPStatus.OK, res)

    def _route_list_geocode_failures(self, qs: dict[str, list[str]]) -> None:
        if not self._require_auth():
            return
        res = self.server.db.list_geocode_failures(
            reason_code=qs.get("reasonCode", [""])[0],
            sigungu=qs.get("sigungu", [""])[0],
            q=qs.get("q", [""])[0],
            page=parse_int_query(qs, "page", 1, min_value=1),
            page_size=parse_int_query(qs, "pageSize", 50, min_value=1, max_value=200),
        )
        self._send_json(HTTPStatus.OK, res)

    def _route_export_geocode_failures(self, qs: dict[str, list[str]]) -> None:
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

    def _route_retry_geocode_failures(self) -> None:
        if not self._require_auth(check_csrf=True):
            return
        body = self._read_json()
        if body is None:
            return
        ids = body.get("storeIds") or []
        if not isinstance(ids, list):
            self._send_json(HTTPStatus.BAD_REQUEST, {"error": "invalid_store_ids"})
            return
        sync_mode = parse_bool_flag(body.get("synchronous"), False)
        try:
            job = self.server.start_batch_regeocode_job(
                [str(x) for x in ids], synchronous=sync_mode
            )
        except ValueError as exc:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "retry_failed", "message": str(exc)},
            )
            return
        except RuntimeError as exc:
            self._send_json(
                HTTPStatus.CONFLICT,
                {"error": "job_running", "message": str(exc)},
            )
            return
        self._send_json(HTTPStatus.ACCEPTED if not sync_mode else HTTPStatus.OK, {"job": job})

    def _route_update_policy(self) -> None:
        if not self._require_auth(check_csrf=True):
            return
        body = self._read_json()
        if body is None:
            return
        try:
            saved = self.server.db.save_policy_info(body)
        except ValueError as exc:
            self._send_json(
                HTTPStatus.BAD_REQUEST,
                {"error": "invalid_policy", "message": str(exc)},
            )
            return
        self._send_json(HTTPStatus.OK, {"policyInfo": saved})


class AdminLogRoutesMixin:
    """서버 로그 조회·다운로드 라우트 믹스인."""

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
            entries = []
            for p in log_dir.iterdir():
                if not (p.is_file() and _LOG_FILE_NAME_RE.match(p.name)):
                    continue
                try:
                    st = p.stat()
                except OSError:
                    continue
                entries.append((st.st_mtime, st.st_size, p.name))
            entries.sort(key=lambda item: item[0], reverse=True)
            for mtime, size, name in entries:
                files_info.append(
                    {
                        "name": name,
                        "size": size,
                        "modifiedAt": datetime.fromtimestamp(mtime, tz=KST).isoformat(
                            timespec="seconds"
                        ),
                    }
                )

        target_name = qs.get("file", [""])[0] or (files_info[0]["name"] if files_info else "")
        level_filter = (qs.get("level", ["ALL"])[0] or "ALL").upper()
        keyword = (qs.get("q", [""])[0] or "").strip().lower()
        tail_lines = parse_int_query(qs, "lines", 300, min_value=50, max_value=2000)

        lines_out: list[str] = []
        total_matched = 0
        if target_name:
            target = self._safe_log_path(target_name)
            if target is not None:
                lines_out, total_matched = read_log_tail(
                    target,
                    level_filter=level_filter,
                    keyword=keyword,
                    tail_lines=tail_lines,
                )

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
        self._send_file_stream(
            target,
            "text/plain; charset=utf-8",
            extra_headers=[("Content-Disposition", f'attachment; filename="{target.name}"')],
        )
