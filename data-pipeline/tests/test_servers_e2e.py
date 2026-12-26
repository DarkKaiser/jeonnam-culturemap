"""관리자 HTTP 서버(인증/CSRF/업로드/배포) 및 공개 번들 HTTP 서버(ETag/304/503) 통합 테스트."""

import threading
from pathlib import Path

import requests

from pipeline.admin_auth import AdminAuthConfig, AdminAuthenticator, hash_password
from pipeline.admin_server import AdminHTTPServer
from pipeline.geocoder import NoOpGeocoderClient, StoreGeocoder
from pipeline.server import CultureMapPublicServer
from pipeline.store_db import CultureStoreDB


def test_admin_and_public_servers_e2e(tmp_path: Path):
    db = CultureStoreDB(tmp_path / "history" / "culturemap.db")
    public_dir = tmp_path / "public"
    log_dir = tmp_path / "logs"
    public_dir.mkdir(parents=True)
    log_dir.mkdir(parents=True)
    (log_dir / "jeonnam-culturemap-server.log").write_text(
        "2026-12-26 17:59:00 [ERROR] test: 과거 오류 로그\n"
        + "".join(f"2026-12-26 18:00:{i:02d} [INFO] test: 일반 로그 {i}\n" for i in range(60)),
        encoding="utf-8",
    )

    pw_hash = hash_password("test-secret-pw", iterations=10_000)
    auth = AdminAuthenticator(
        AdminAuthConfig(username="admin", password_hash=pw_hash, max_failed_attempts=3)
    )
    geocoder = StoreGeocoder(NoOpGeocoderClient())

    admin_srv = AdminHTTPServer(
        ("127.0.0.1", 0),
        db=db,
        geocoder=geocoder,
        public_dir=public_dir,
        log_dir=log_dir,
        authenticator=auth,
        build_meta={"appVersion": "test"},
        notify_on_publish=False,
    )
    pub_srv = CultureMapPublicServer(
        ("127.0.0.1", 0),
        public_dir=public_dir,
        build_meta={"appVersion": "test"},
    )
    t_admin = threading.Thread(target=admin_srv.serve_forever, daemon=True)
    t_pub = threading.Thread(target=pub_srv.serve_forever, daemon=True)
    t_admin.start()
    t_pub.start()

    admin_url = f"http://127.0.0.1:{admin_srv.server_address[1]}"
    pub_url = f"http://127.0.0.1:{pub_srv.server_address[1]}"

    try:
        sess = requests.Session()
        sess.trust_env = False

        # 1. 배포 전 공개 서버는 503, /health는 200(bundleReady=False)
        h0 = sess.get(f"{pub_url}/health", timeout=5)
        assert h0.status_code == 200
        assert h0.json()["bundleReady"] is False
        assert sess.get(f"{pub_url}/manifest.json", timeout=5).status_code == 503

        # 2. 미인증 관리자 API 차단
        assert sess.get(f"{admin_url}/api/status", timeout=5).status_code == 401

        # 3. 관리자 로그인
        login_res = sess.post(
            f"{admin_url}/api/login",
            json={"username": "admin", "password": "test-secret-pw"},
            timeout=5,
        )
        assert login_res.status_code == 200
        csrf = login_res.json()["csrfToken"]

        # CSRF 없이 POST 차단
        assert sess.post(f"{admin_url}/api/publish", timeout=5).status_code == 403

        # 4. CSV 멀티파트 업로드 미리보기 -> 동기 커밋
        csv_bytes = (
            "시군,상호명,업종,주소,전화번호\n"
            "순천시,순천 중앙서점,서점,전남 순천시 중앙로 10,061-744-1111\n"
        ).encode("utf-8-sig")
        prev_res = sess.post(
            f"{admin_url}/api/uploads/preview",
            headers={"X-CSRF-Token": csrf},
            files={"file": ("suncheon.csv", csv_bytes, "text/csv")},
            data={"cardScope": "GWANGJU_BANK", "mergeMode": "upsert"},
            timeout=5,
        )
        assert prev_res.status_code == 200
        preview_token = prev_res.json()["previewToken"]
        assert prev_res.json()["plan"]["addedCount"] == 1

        commit_res = sess.post(
            f"{admin_url}/api/uploads/commit",
            headers={"X-CSRF-Token": csrf},
            json={"previewToken": preview_token, "synchronous": True, "publishAfter": False},
            timeout=5,
        )
        assert commit_res.status_code == 200
        commit_last = commit_res.json()["job"]["lastResult"]
        assert commit_last["addedCount"] == 1
        assert commit_last["geocodeFailedInRun"] == 1
        assert len(commit_last["failedItems"]) == 1
        assert commit_last["failedItems"][0]["name"] == "순천 중앙서점"

        # 미배포 변경 카운트 및 /api/status의 csrfToken·jobId 동기화 응답 확인
        st_res = sess.get(f"{admin_url}/api/status", timeout=5).json()
        assert st_res["stats"]["pendingChangesCount"] >= 1
        assert st_res["csrfToken"] == csrf
        assert st_res["username"] == "admin"
        assert st_res["job"]["jobId"] >= 1
        first_job_id = st_res["job"]["jobId"]

        # 손상된 엑셀 및 잘못된 columnMapping 업로드 시 500이 아닌 400 반환 및 preview_store 미잔류 검증
        bad_xlsx = sess.post(
            f"{admin_url}/api/uploads/preview",
            headers={"X-CSRF-Token": csrf},
            files={"file": ("corrupt.xlsx", b"not-a-zip", "application/octet-stream")},
            data={"cardScope": "GWANGJU_BANK", "mergeMode": "upsert"},
            timeout=5,
        )
        assert bad_xlsx.status_code == 400
        assert len(admin_srv.preview_store._items) == 0
        bad_map = sess.post(
            f"{admin_url}/api/uploads/preview",
            headers={"X-CSRF-Token": csrf},
            files={"file": ("ok.csv", csv_bytes, "text/csv")},
            data={"cardScope": "GWANGJU_BANK", "mergeMode": "upsert", "columnMapping": "[1, 2]"},
            timeout=5,
        )
        assert bad_map.status_code == 400
        assert len(admin_srv.preview_store._items) == 0

        # 5. 정책·공지 수정 후 앱 번들 배포
        pol_res = sess.put(
            f"{admin_url}/api/policy",
            headers={"X-CSRF-Token": csrf},
            json={"noticeBanner": "테스트 공지"},
            timeout=5,
        )
        assert pol_res.status_code == 200

        pub_res = sess.post(
            f"{admin_url}/api/publish",
            headers={"X-CSRF-Token": csrf},
            timeout=5,
        )
        assert pub_res.status_code == 200
        assert pub_res.json()["manifest"]["totalCount"] == 1

        # 6. 공개 서버에서 manifest.json, stores.json.gz 및 ETag 304 확인
        m1 = sess.get(f"{pub_url}/manifest.json", timeout=5)
        assert m1.status_code == 200
        assert m1.json()["policyInfo"]["noticeBanner"] == "테스트 공지"
        etag = m1.headers["ETag"]
        m2 = sess.get(
            f"{pub_url}/manifest.json", headers={"If-None-Match": etag}, timeout=5
        )
        assert m2.status_code == 304

        gz_res = sess.get(f"{pub_url}/stores.json.gz", timeout=5)
        assert gz_res.status_code == 200
        assert len(gz_res.content) > 20

        # 7. 로그 조회 (필터 먼저 적용 후 tail_lines 반환) 및 경로 탐색 차단 확인
        logs_res = sess.get(f"{admin_url}/api/logs?lines=50", timeout=5)
        assert logs_res.status_code == 200
        assert len(logs_res.json()["lines"]) == 50
        err_logs_res = sess.get(f"{admin_url}/api/logs?level=ERROR&lines=50", timeout=5)
        assert err_logs_res.status_code == 200
        assert len(err_logs_res.json()["lines"]) == 1
        assert "과거 오류 로그" in err_logs_res.json()["lines"][0]
        assert err_logs_res.json()["totalMatched"] == 1
        assert sess.get(f"{admin_url}/api/logs/download?file=../secret.env", timeout=5).status_code == 404

        # 8. 수동편집 보호 필터(true/1), 정렬, 일괄 처리 API 및 일괄 재지오코딩 실패 리포트 확인
        stores_res = sess.get(
            f"{admin_url}/api/stores?sortBy=name&sortDir=asc", timeout=5
        )
        assert stores_res.status_code == 200
        store_id = stores_res.json()["items"][0]["id"]

        # 일괄 수동보호 켜기 및 지원 카드사 일괄 변경
        bulk_res = sess.post(
            f"{admin_url}/api/stores/bulk",
            headers={"X-CSRF-Token": csrf},
            json={"storeIds": [store_id, "missing-id"], "action": "set_lock", "value": True},
            timeout=5,
        )
        assert bulk_res.status_code == 200
        assert bulk_res.json()["succeeded"] == 1
        assert bulk_res.json()["failed"] == 1

        bulk_cards_res = sess.post(
            f"{admin_url}/api/stores/bulk",
            headers={"X-CSRF-Token": csrf},
            json={"storeIds": [store_id], "action": "set_cards", "value": "BOTH"},
            timeout=5,
        )
        assert bulk_cards_res.status_code == 200
        assert bulk_cards_res.json()["succeeded"] == 1
        updated_store = sess.get(f"{admin_url}/api/stores/{store_id}", timeout=5).json()["store"]
        assert updated_store["supportGwangju"] is True and updated_store["supportNh"] is True

        # manualLocked=true / manualLocked=1 모두 조회 일치
        assert sess.get(f"{admin_url}/api/stores?manualLocked=true", timeout=5).json()["total"] == 1
        assert sess.get(f"{admin_url}/api/stores?manualLocked=1", timeout=5).json()["total"] == 1

        # 일괄 재지오코딩 동기 실행 시 failedItems 상세 반환 확인 (NoOpGeocoder -> api_key_missing 실패)
        retry_res = sess.post(
            f"{admin_url}/api/geocode-failures/retry",
            headers={"X-CSRF-Token": csrf},
            json={"storeIds": [store_id], "synchronous": True},
            timeout=5,
        )
        assert retry_res.status_code == 200
        last_result = retry_res.json()["job"]["lastResult"]
        assert retry_res.json()["job"]["jobId"] > first_job_id
        assert last_result["failed"] == 1
        assert len(last_result["failedItems"]) == 1
        assert last_result["failedItems"][0]["storeId"] == store_id
        assert last_result["failedItems"][0]["name"] == "순천 중앙서점"

        # 9. 매장 상세의 attemptedQueries·recentChanges 포함, 수동 좌표 미존재 시 해제 400 방어, 지오코딩 실패 전용 내보내기 검증
        detail_store = sess.get(f"{admin_url}/api/stores/{store_id}", timeout=5).json()["store"]
        assert isinstance(detail_store["attemptedQueries"], list)
        assert isinstance(detail_store["recentChanges"], list)
        assert len(detail_store["recentChanges"]) == 1
        assert detail_store["recentChanges"][0]["changeType"] == "add"
        assert detail_store["recentChanges"][0]["filename"] == "suncheon.csv"
        assert sess.delete(
            f"{admin_url}/api/stores/{store_id}/coordinates",
            headers={"X-CSRF-Token": csrf},
            timeout=5,
        ).status_code == 400

        fl_csv_res = sess.get(f"{admin_url}/api/geocode-failures/export?format=csv", timeout=5)
        assert fl_csv_res.status_code == 200
        assert "실패사유" in fl_csv_res.content.decode("utf-8-sig")
        fl_xlsx_res = sess.get(f"{admin_url}/api/geocode-failures/export?format=xlsx", timeout=5)
        assert fl_xlsx_res.status_code == 200
        assert len(fl_xlsx_res.content) > 1000

        # 지오코딩 실패 목록에 isManualLocked 포함 여부 및 후보 검색 API 검증
        fl_list_res = sess.get(f"{admin_url}/api/geocode-failures", timeout=5)
        assert fl_list_res.status_code == 200
        fl_items = fl_list_res.json()["items"]
        assert len(fl_items) == 1
        assert fl_items[0]["storeId"] == store_id
        assert fl_items[0]["isManualLocked"] is True

        assert sess.get(f"{admin_url}/api/geocode/candidates?q=", timeout=5).status_code == 400
        cand_res = sess.get(
            f"{admin_url}/api/geocode/candidates?q=순천 중앙서점&sigungu=순천시",
            timeout=5,
        )
        assert cand_res.status_code == 200
        assert cand_res.json()["available"] is False
        assert cand_res.json()["items"] == []

        # 10. 다중 시트 엑셀 미리보기에서 시트 변경 시 headerRowIndex/columnMapping=None 자동 재탐지 복구 검증
        import io
        import openpyxl

        wb = openpyxl.Workbook()
        ws1 = wb.active
        ws1.title = "안내"
        ws1.append(["안내문"])
        ws1.append(["2번 시트를 확인하세요"])
        ws2 = wb.create_sheet("가맹점목록")
        ws2.append(["전남청년 문화복지카드 가맹점 안내"])
        ws2.append(["시군", "가맹점명", "업종", "소재지"])
        ws2.append(["여수시", "여수 바다서점", "서점", "전남 여수시 중앙로 20"])
        xlsx_buf = io.BytesIO()
        wb.save(xlsx_buf)
        wb.close()

        mp_res = sess.post(
            f"{admin_url}/api/uploads/preview",
            headers={"X-CSRF-Token": csrf},
            files={"file": ("multi.xlsx", xlsx_buf.getvalue(), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")},
            data={"cardScope": "GWANGJU_BANK", "mergeMode": "upsert"},
            timeout=5,
        )
        assert mp_res.status_code == 200
        mp_token = mp_res.json()["previewToken"]
        assert mp_res.json()["selectedSheet"] == "안내"

        # 1번 시트에서 오버라이드를 한 번 걸어둔 뒤
        ov_res = sess.post(
            f"{admin_url}/api/uploads/preview",
            headers={"X-CSRF-Token": csrf},
            json={
                "previewToken": mp_token,
                "sheetName": "안내",
                "headerRowIndex": 0,
                "columnMapping": {"name": 0, "address": None},
                "cardScope": "GWANGJU_BANK",
                "mergeMode": "upsert",
            },
            timeout=5,
        )
        assert ov_res.status_code == 200

        # 2번 시트로 전환하면서 None 전달 시 자동 헤더 탐지(1행) 및 컬럼 매핑 복구
        sw_res = sess.post(
            f"{admin_url}/api/uploads/preview",
            headers={"X-CSRF-Token": csrf},
            json={
                "previewToken": mp_token,
                "sheetName": "가맹점목록",
                "headerRowIndex": None,
                "columnMapping": None,
                "cardScope": "GWANGJU_BANK",
                "mergeMode": "upsert",
            },
            timeout=5,
        )
        assert sw_res.status_code == 200
        sw_json = sw_res.json()
        assert sw_json["selectedSheet"] == "가맹점목록"
        assert sw_json["headerRowIndex"] == 1
        assert sw_json["columnMapping"]["name"] == 1
        assert sw_json["columnMapping"]["address"] == 3
        assert sw_json["plan"]["addedCount"] == 1

        # 잘못된 재계산 요청(400) 시 기존 preview_store의 정상 시트/옵션이 오염되지 않아야 함
        bad_recalc = sess.post(
            f"{admin_url}/api/uploads/preview",
            headers={"X-CSRF-Token": csrf},
            json={
                "previewToken": mp_token,
                "sheetName": "안내",
                "columnMapping": {"name": "not-an-int"},
                "cardScope": "NH_CARD",
                "mergeMode": "upsert",
            },
            timeout=5,
        )
        assert bad_recalc.status_code == 400
        preserved = admin_srv.preview_store.get(mp_token)
        assert preserved is not None
        assert preserved.sheet_name == "가맹점목록"
        assert preserved.options.card_scope == "GWANGJU_BANK"

        # 11. 잘못된 쿼리 파라미터 400 방어, 좌표/정책 입력 검증, 미지원 메서드 405, ES 모듈 정적 파일 서빙 검증
        assert sess.get(f"{admin_url}/api/stores?page=abc", timeout=5).status_code == 400
        assert sess.get(f"{admin_url}/api/runs?pageSize=bad", timeout=5).status_code == 400
        assert sess.get(f"{admin_url}/api/logs?lines=xyz", timeout=5).status_code == 400
        assert sess.patch(f"{admin_url}/api/stores", timeout=5).status_code == 405

        bad_coord_res = sess.post(
            f"{admin_url}/api/stores",
            headers={"X-CSRF-Token": csrf},
            json={
                "name": "범위이탈 매장",
                "sigungu": "순천시",
                "address": "전남 순천시 중앙로 1",
                "latitude": 999.0,
                "longitude": 127.4,
            },
            timeout=5,
        )
        assert bad_coord_res.status_code == 400

        bad_pol_res = sess.put(
            f"{admin_url}/api/policy",
            headers={"X-CSRF-Token": csrf},
            json={"programYear": "invalid"},
            timeout=5,
        )
        assert bad_pol_res.status_code == 400

        for mod_name in (
            "app.js",
            "admin-state.js",
            "admin-api.js",
            "admin-ui.js",
            "drawer.js",
            "tab-upload.js",
            "tab-stores.js",
            "tab-failures.js",
            "tab-policy.js",
            "tab-logs.js",
        ):
            mod_res = sess.get(f"{admin_url}/static/{mod_name}", timeout=5)
            assert mod_res.status_code == 200
            assert "javascript" in mod_res.headers.get("Content-Type", "")

        # 대용량(>512KB) 로그 파일 역방향 tail 조회 및 스트리밍 다운로드 검증
        big_log = log_dir / "big-tail.log"
        big_log.write_text(
            "".join(
                f"2026-12-26 19:00:00 [INFO] test: {'X' * 120} line-{i:05d}\n"
                for i in range(4500)
            ),
            encoding="utf-8",
        )
        big_tail = sess.get(f"{admin_url}/api/logs?file=big-tail.log&lines=50", timeout=5)
        assert big_tail.status_code == 200
        tail_lines = big_tail.json()["lines"]
        assert len(tail_lines) == 50
        assert "line-04499" in tail_lines[-1]

        dl_res = sess.get(f"{admin_url}/api/logs/download?file=big-tail.log", timeout=5)
        assert dl_res.status_code == 200
        assert len(dl_res.content) == big_log.stat().st_size

        # 12. Keep-Alive 유휴 점유 방지(Connection: close), 미인증 /static/*.html 차단, 프리뷰 삭제, 공개 서버 405 검증
        assert m1.headers.get("Connection", "").lower() == "close"
        assert stores_res.headers.get("Connection", "").lower() == "close"
        assert sess.patch(f"{pub_url}/manifest.json", timeout=5).status_code == 405
        assert sess.options(f"{pub_url}/manifest.json", timeout=5).status_code == 405

        anon_sess = requests.Session()
        anon_sess.trust_env = False
        assert anon_sess.get(f"{admin_url}/static/index.html", timeout=5).status_code == 404
        assert anon_sess.get(f"{admin_url}/static/login.html", timeout=5).status_code == 404
        anon_sess.close()

        del_prev = sess.delete(
            f"{admin_url}/api/uploads/preview/{mp_token}",
            headers={"X-CSRF-Token": csrf},
            timeout=5,
        )
        assert del_prev.status_code == 200
        assert del_prev.json()["deleted"] is True
        assert admin_srv.preview_store.get(mp_token) is None

        # 13. 동일 호스트 타 포트 비표준 쿠키(bad[key]=1)가 앞에 혼재해도 세션 인증이 정상 통과해야 함
        raw_token = sess.cookies.get("culturemap_admin_session")
        assert raw_token
        cookie_sess = requests.Session()
        cookie_sess.trust_env = False
        try:
            mixed_cookie_res = cookie_sess.get(
                f"{admin_url}/api/status",
                headers={"Cookie": f"bad[key]=1; culturemap_admin_session={raw_token}"},
                timeout=5,
            )
            assert mixed_cookie_res.status_code == 200
            assert mixed_cookie_res.json()["username"] == "admin"
        finally:
            cookie_sess.close()
    finally:
        admin_srv.shutdown()
        admin_srv.server_close()
        pub_srv.shutdown()
        pub_srv.server_close()


def test_notifier_shutdown_executor_respects_timeout():
    import time
    from pipeline.notifier import BaseNotifier

    started = threading.Event()
    release = threading.Event()

    class _SlowNotifier(BaseNotifier):
        def notify(self, message: str) -> bool:
            started.set()
            release.wait(timeout=5.0)
            return True

        def notify_error(self, message: str) -> bool:
            return True

    n = _SlowNotifier()
    n.notify_async("slow-msg")
    assert started.wait(timeout=2.0)

    t0 = time.monotonic()
    BaseNotifier.shutdown_executor(wait=True, timeout=0.15)
    elapsed = time.monotonic() - t0
    release.set()
    assert elapsed < 1.5


def test_batch_regeocode_stops_on_auth_error_and_consecutive_transient(tmp_path: Path):
    from pipeline.geocoder import BaseGeocoderClient, GeocodeAuthError

    db = CultureStoreDB(tmp_path / "batch_cb.db")
    ids = [
        db.create_manual_store(
            name=f"순천 매장 {i}",
            category="BOOK_STATIONERY",
            sigungu="순천시",
            address=f"전라남도 순천시 중앙로 {i}",
        )["id"]
        for i in range(1, 6)
    ]

    class _AuthFailClient(BaseGeocoderClient):
        def __init__(self) -> None:
            self.calls = 0

        def search_address(self, query: str):
            self.calls += 1
            raise GeocodeAuthError("HTTP 401")

        def search_keyword(self, query: str, *, expected_sigungu: str):
            self.calls += 1
            raise GeocodeAuthError("HTTP 401")

    auth_client = _AuthFailClient()
    auth = AdminAuthenticator(AdminAuthConfig(username="admin", password="pw"))
    srv = AdminHTTPServer(
        ("127.0.0.1", 0),
        db=db,
        geocoder=StoreGeocoder(auth_client, max_consecutive_transient_errors=2),
        public_dir=tmp_path / "pub",
        log_dir=tmp_path / "logs",
        authenticator=auth,
        build_meta={},
        notify_on_publish=False,
    )
    try:
        job = srv.start_batch_regeocode_job(ids, synchronous=True)
        assert job["running"] is False
        assert "401" in job["lastError"]
        assert auth_client.calls == 1
    finally:
        srv.server_close()


def test_send_file_stream_respects_initial_content_length_when_file_grows(tmp_path: Path):
    import io
    from pipeline.admin_server import AdminRequestHandler

    log_file = tmp_path / "active.log"
    initial_data = b"A" * 70_000
    log_file.write_bytes(initial_data)

    sent_headers: dict[str, int] = {}
    appended = False

    class _AppendingWriter(io.BytesIO):
        def write(self, b):
            nonlocal appended
            if not appended:
                appended = True
                with log_file.open("ab") as afp:
                    afp.write(b"EXTRA_APPENDED_LOG_LINE\n" * 100)
            return super().write(b)

    handler = object.__new__(AdminRequestHandler)
    handler.wfile = _AppendingWriter()

    def _fake_headers(status, content_type, content_length, extra_headers=None):
        sent_headers["content_length"] = content_length

    handler._send_headers_common = _fake_headers  # type: ignore[method-assign]
    handler._send_file_stream(log_file, "text/plain; charset=utf-8")

    body = handler.wfile.getvalue()
    assert sent_headers["content_length"] == len(initial_data)
    assert len(body) == len(initial_data)
    assert body == initial_data
