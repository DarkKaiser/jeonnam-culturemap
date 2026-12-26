"""시·군청 엑셀 업로드 Dry-Run 미리보기, 카드사 중복 병합 및 선택 범위 동기화 엔진."""

from __future__ import annotations

import json
import re
import threading
from collections import Counter
from dataclasses import dataclass, field
from typing import Any, Callable, Optional

from pipeline.categories import (
    CARD_BOTH,
    CARD_GWANGJU_BANK,
    CARD_NH_CARD,
    CATEGORY_BY_CODE,
    JEONNAM_22_SIGUNGU,
    VALID_CARD_SCOPES,
)
from pipeline.excel_importer import ParsedSheetInfo
from pipeline.geocoder import (
    FAIL_REASON_AUTH_ERROR,
    FAIL_REASON_LABELS,
    FAIL_REASON_NOOP_GEOCODER,
    FAIL_REASON_TRANSIENT_ERROR,
    GeocodeResult,
    StoreGeocoder,
)
from pipeline.normalizer import (
    NormalizedStore,
    RawImportRow,
    _extract_address_fingerprint,
    normalize_import_row,
)
from pipeline.store_db import CultureStoreDB, _now_kst_iso

MERGE_MODE_UPSERT = "upsert"
MERGE_MODE_SCOPED_SYNC = "scoped_sync"
VALID_MERGE_MODES: frozenset[str] = frozenset({MERGE_MODE_UPSERT, MERGE_MODE_SCOPED_SYNC})

SIGUNGU_SCOPE_ALL = "ALL_JEONNAM"
SIGUNGU_SCOPE_FILE = "FILE_SIGUNGU"
SIGUNGU_SCOPE_SELECTED = "SELECTED_SIGUNGU"


@dataclass(frozen=True)
class ImportOptions:
    card_scope: str = CARD_BOTH  # GWANGJU_BANK | NH_CARD | BOTH
    merge_mode: str = MERGE_MODE_UPSERT  # upsert | scoped_sync
    sigungu_scope: str = SIGUNGU_SCOPE_FILE  # ALL_JEONNAM | FILE_SIGUNGU | SELECTED_SIGUNGU
    selected_sigungu: tuple[str, ...] = ()
    default_sigungu: str = ""
    exclude_outside_jeonnam: bool = True
    source_note: str = ""

    def validate(self) -> None:
        if self.card_scope not in VALID_CARD_SCOPES:
            raise ValueError(f"유효하지 않은 카드사 범위입니다: {self.card_scope}")
        if self.merge_mode not in VALID_MERGE_MODES:
            raise ValueError(f"유효하지 않은 반영 모드입니다: {self.merge_mode}")
        if self.sigungu_scope not in (
            SIGUNGU_SCOPE_ALL,
            SIGUNGU_SCOPE_FILE,
            SIGUNGU_SCOPE_SELECTED,
        ):
            raise ValueError(f"유효하지 않은 시·군 범위입니다: {self.sigungu_scope}")
        if self.merge_mode == MERGE_MODE_SCOPED_SYNC and self.sigungu_scope == SIGUNGU_SCOPE_SELECTED:
            if not self.selected_sigungu:
                raise ValueError("특정 시·군 선택 동기화에서는 시·군을 1개 이상 선택해야 합니다.")
            invalid = [s for s in self.selected_sigungu if s not in JEONNAM_22_SIGUNGU]
            if invalid:
                raise ValueError(f"유효하지 않은 시·군명입니다: {', '.join(invalid)}")

    @property
    def incoming_gwangju(self) -> bool:
        return self.card_scope in (CARD_GWANGJU_BANK, CARD_BOTH)

    @property
    def incoming_nh(self) -> bool:
        return self.card_scope in (CARD_NH_CARD, CARD_BOTH)


@dataclass
class PlannedStoreAction:
    action: str  # add | update | merge_card | restore | skip | remove | card_strip
    store_id: str
    store: NormalizedStore
    needs_geocode: bool = False
    detail: str = ""
    expected_updated_at: Optional[str] = None
    expected_had_coord: bool = False
    address_changed: bool = False
    location_changed: bool = False


@dataclass
class ImportPlan:
    options: ImportOptions
    incoming_unique_count: int
    duplicate_in_file_count: int
    excluded_outside_count: int
    locked_protected_count: int
    target_sigungu_set: tuple[str, ...]
    actions: list[PlannedStoreAction] = field(default_factory=list)
    sigungu_counts: dict[str, int] = field(default_factory=dict)
    category_counts: dict[str, int] = field(default_factory=dict)

    def summary_dict(self) -> dict[str, Any]:
        counts = Counter(a.action for a in self.actions)
        non_skip = [a for a in self.actions if a.action != "skip"]
        destructive = [a for a in non_skip if a.action in ("remove", "card_strip")]
        normal = [a for a in non_skip if a.action not in ("remove", "card_strip")]

        def _serialize_change(a: PlannedStoreAction) -> dict[str, Any]:
            return {
                "action": a.action,
                "storeId": a.store_id,
                "sigungu": a.store.sigungu,
                "name": a.store.name,
                "category": a.store.category,
                "categoryName": CATEGORY_BY_CODE[a.store.category].display_name
                if a.store.category in CATEGORY_BY_CODE
                else a.store.category,
                "rawCategory": a.store.raw_category,
                "address": a.store.address,
                "cardTypes": a.store.card_types,
                "cardLabel": _card_summary_text(
                    a.store.support_gwangju, a.store.support_nh
                ),
                "detail": a.detail,
            }

        dest_take = destructive[:10]
        norm_take = normal[: max(0, 20 - len(dest_take))]
        sample_changes = [_serialize_change(a) for a in (dest_take + norm_take)]
        destructive_samples = [_serialize_change(a) for a in destructive[:20]]

        return {
            "incomingUniqueCount": self.incoming_unique_count,
            "duplicateInFileCount": self.duplicate_in_file_count,
            "excludedOutsideCount": self.excluded_outside_count,
            "lockedProtectedCount": self.locked_protected_count,
            "targetSigungu": list(self.target_sigungu_set),
            "addedCount": counts["add"] + counts["restore"],
            "updatedCount": counts["update"],
            "mergedCardCount": counts["merge_card"],
            "skippedCount": counts["skip"],
            "removedCount": counts["remove"],
            "cardStrippedCount": counts["card_strip"],
            "totalChangeCount": len(non_skip),
            "needsGeocodeCount": sum(1 for a in self.actions if a.needs_geocode),
            "sigunguCounts": self.sigungu_counts,
            "categoryCounts": [
                {
                    "category": code,
                    "categoryName": CATEGORY_BY_CODE[code].display_name
                    if code in CATEGORY_BY_CODE
                    else code,
                    "count": cnt,
                }
                for code, cnt in sorted(
                    self.category_counts.items(), key=lambda x: (-x[1], x[0])
                )
            ],
            "sampleChanges": sample_changes,
            "destructiveSamples": destructive_samples,
        }


def _card_summary_text(support_gj: bool, support_nh: bool) -> str:
    if support_gj and support_nh:
        return "공통(광주·농협)"
    if support_gj:
        return "광주은행"
    if support_nh:
        return "농협카드"
    return "없음"


def _same_business_and_place(existing_row, incoming: NormalizedStore) -> bool:
    """동일 시·군 내 사업자등록번호 일치 시 프랜차이즈 다지점 오병합을 막기 위해 상호/주소 근접성을 확인한다."""
    if not incoming.business_no or existing_row["business_no"] != incoming.business_no:
        return False
    if existing_row["sigungu"] != incoming.sigungu:
        return False
    ex_fp = _extract_address_fingerprint(existing_row["address"])
    in_fp = _extract_address_fingerprint(incoming.address)
    if ex_fp and in_fp and ex_fp == in_fp:
        return True
    ex_name = re.sub(r"[^0-9A-Za-z가-힣]+", "", existing_row["name"]).lower()
    in_name = re.sub(r"[^0-9A-Za-z가-힣]+", "", incoming.name).lower()
    return bool(ex_name and in_name and (ex_name == in_name or ex_name in in_name or in_name in ex_name))


def build_import_plan(
    db: CultureStoreDB,
    rows: list[RawImportRow],
    options: ImportOptions,
) -> ImportPlan:
    """업로드된 원본 행들과 기존 DB를 대조해 Dry-Run 반영 계획을 계산한다."""
    options.validate()
    existing_map = db.get_all_stores_map()
    manual_coords = db.get_all_manual_coordinates()

    # 사업자번호 보조 인덱스 (sigungu, business_no) -> list[row]
    biz_index: dict[tuple[str, str], list[Any]] = {}
    for ex_row in existing_map.values():
        bno = ex_row["business_no"]
        if bno:
            biz_index.setdefault((ex_row["sigungu"], bno), []).append(ex_row)

    deduped_incoming: dict[str, NormalizedStore] = {}
    duplicate_in_file = 0
    excluded_outside = 0

    for raw in rows:
        store = normalize_import_row(
            raw,
            support_gwangju=options.incoming_gwangju,
            support_nh=options.incoming_nh,
            default_sigungu=options.default_sigungu,
        )
        if store is None:
            continue
        if options.exclude_outside_jeonnam and store.is_outside_jeonnam:
            excluded_outside += 1
            continue

        # 기존 DB에 사업자번호로 매칭되는 동일 매장이 있으면 해당 ID로 통일
        matched_id = store.id
        if matched_id not in existing_map and store.business_no:
            candidates = biz_index.get((store.sigungu, store.business_no), [])
            for cand in candidates:
                if _same_business_and_place(cand, store):
                    matched_id = cand["id"]
                    store.id = matched_id
                    break

        if matched_id in deduped_incoming:
            duplicate_in_file += 1
            prev = deduped_incoming[matched_id]
            prev.support_gwangju = prev.support_gwangju or store.support_gwangju
            prev.support_nh = prev.support_nh or store.support_nh
            if not prev.phone and store.phone:
                prev.phone = store.phone
            if not prev.business_no and store.business_no:
                prev.business_no = store.business_no
            if not prev.raw_category and store.raw_category:
                prev.raw_category = store.raw_category
            continue

        deduped_incoming[matched_id] = store

    sigungu_counts = dict(
        sorted(Counter(s.sigungu for s in deduped_incoming.values()).items())
    )
    category_counts = dict(
        Counter(s.category for s in deduped_incoming.values())
    )

    if options.sigungu_scope == SIGUNGU_SCOPE_ALL:
        target_sigungu_set = set(JEONNAM_22_SIGUNGU)
    elif options.sigungu_scope == SIGUNGU_SCOPE_SELECTED and options.selected_sigungu:
        target_sigungu_set = set(options.selected_sigungu)
    else:
        target_sigungu_set = set(sigungu_counts.keys())

    actions: list[PlannedStoreAction] = []
    locked_protected = 0

    # 1. 유입 매장별 추가 / 병합 / 수정 / 복구 판정
    for store_id, incoming in deduped_incoming.items():
        ex = existing_map.get(store_id)
        if ex is None:
            actions.append(
                PlannedStoreAction(
                    action="add",
                    store_id=store_id,
                    store=incoming,
                    needs_geocode=bool(incoming.address),
                    detail="신규 등록",
                )
            )
            continue

        # 수동 편집 보호 매장은 기존 정보 유지, 삭제+보호 매장은 자동 부활 방지
        if ex["is_manual_locked"]:
            locked_protected += 1
            if ex["status"] == "deleted":
                actions.append(
                    PlannedStoreAction(
                        action="skip",
                        store_id=store_id,
                        store=incoming,
                        needs_geocode=False,
                        detail="삭제·수동보호 유지(자동 부활 차단)",
                        expected_updated_at=ex["last_updated_at"],
                    )
                )
                continue
            new_gj = bool(ex["support_gwangju"]) or incoming.support_gwangju
            new_nh = bool(ex["support_nh"]) or incoming.support_nh
            if new_gj != bool(ex["support_gwangju"]) or new_nh != bool(ex["support_nh"]):
                merged = NormalizedStore(
                    id=store_id,
                    name=ex["name"],
                    category=ex["category"],
                    raw_category=ex["raw_category"],
                    sigungu=ex["sigungu"],
                    address=ex["address"],
                    phone=ex["phone"],
                    business_no=ex["business_no"] or incoming.business_no,
                    support_gwangju=new_gj,
                    support_nh=new_nh,
                    latitude=ex["latitude"],
                    longitude=ex["longitude"],
                )
                actions.append(
                    PlannedStoreAction(
                        action="merge_card",
                        store_id=store_id,
                        store=merged,
                        needs_geocode=False,
                        detail=f"수동보호 유지 · 카드사 확장({_card_summary_text(new_gj, new_nh)})",
                        expected_updated_at=ex["last_updated_at"],
                    )
                )
            else:
                actions.append(
                    PlannedStoreAction(
                        action="skip",
                        store_id=store_id,
                        store=incoming,
                        needs_geocode=False,
                        detail="수동편집 보호(변경 생략)",
                        expected_updated_at=ex["last_updated_at"],
                    )
                )
            continue

        ex_gj = bool(ex["support_gwangju"])
        ex_nh = bool(ex["support_nh"])
        merged_gj = ex_gj or incoming.support_gwangju
        merged_nh = ex_nh or incoming.support_nh
        card_changed = (merged_gj != ex_gj) or (merged_nh != ex_nh)

        eff_phone = incoming.phone or ex["phone"]
        eff_raw_cat = incoming.raw_category or ex["raw_category"]
        eff_biz = incoming.business_no or ex["business_no"]
        eff_cat = incoming.category if incoming.category != "OTHER" else ex["category"]
        eff_addr = incoming.address or ex["address"]

        has_manual_coord = store_id in manual_coords
        addr_changed = eff_addr != ex["address"]
        ex_addr_fp = _extract_address_fingerprint(ex["address"])
        eff_addr_fp = _extract_address_fingerprint(eff_addr)
        location_changed = bool(
            addr_changed and (not ex_addr_fp or not eff_addr_fp or ex_addr_fp != eff_addr_fp)
        )
        has_coord = ex["latitude"] is not None and ex["longitude"] is not None
        needs_geo = (not has_manual_coord) and (addr_changed or not has_coord) and bool(eff_addr)

        merged_store = NormalizedStore(
            id=store_id,
            name=incoming.name,
            category=eff_cat,
            raw_category=eff_raw_cat,
            sigungu=incoming.sigungu,
            address=eff_addr,
            phone=eff_phone,
            business_no=eff_biz,
            support_gwangju=merged_gj,
            support_nh=merged_nh,
            latitude=manual_coords[store_id][0] if has_manual_coord else (None if addr_changed else ex["latitude"]),
            longitude=manual_coords[store_id][1] if has_manual_coord else (None if addr_changed else ex["longitude"]),
        )

        if ex["status"] == "deleted":
            actions.append(
                PlannedStoreAction(
                    action="restore",
                    store_id=store_id,
                    store=merged_store,
                    needs_geocode=needs_geo,
                    detail="삭제 매장 재등록 복구",
                    expected_updated_at=ex["last_updated_at"],
                    expected_had_coord=has_coord,
                    address_changed=addr_changed,
                    location_changed=location_changed,
                )
            )
            continue

        meta_changed = (
            merged_store.name != ex["name"]
            or merged_store.category != ex["category"]
            or merged_store.raw_category != ex["raw_category"]
            or merged_store.address != ex["address"]
            or merged_store.phone != ex["phone"]
            or merged_store.business_no != ex["business_no"]
        )

        if card_changed:
            detail_parts = [
                f"카드사 병합: {_card_summary_text(ex_gj, ex_nh)} → {_card_summary_text(merged_gj, merged_nh)}"
            ]
            if meta_changed:
                detail_parts.append("매장정보 갱신")
            actions.append(
                PlannedStoreAction(
                    action="merge_card",
                    store_id=store_id,
                    store=merged_store,
                    needs_geocode=needs_geo,
                    detail=" · ".join(detail_parts),
                    expected_updated_at=ex["last_updated_at"],
                    expected_had_coord=has_coord,
                    address_changed=addr_changed,
                    location_changed=location_changed,
                )
            )
        elif meta_changed:
            actions.append(
                PlannedStoreAction(
                    action="update",
                    store_id=store_id,
                    store=merged_store,
                    needs_geocode=needs_geo,
                    detail="매장정보 갱신",
                    expected_updated_at=ex["last_updated_at"],
                    expected_had_coord=has_coord,
                    address_changed=addr_changed,
                    location_changed=location_changed,
                )
            )
        else:
            actions.append(
                PlannedStoreAction(
                    action="skip",
                    store_id=store_id,
                    store=merged_store,
                    needs_geocode=needs_geo,
                    detail="기존과 동일",
                    expected_updated_at=ex["last_updated_at"],
                    expected_had_coord=has_coord,
                    address_changed=addr_changed,
                    location_changed=location_changed,
                )
            )

    # 2. 선택 범위 동기화(scoped_sync) 시 누락 매장 카드사 해제 또는 삭제
    if options.merge_mode == MERGE_MODE_SCOPED_SYNC:
        for store_id, ex in existing_map.items():
            if ex["status"] != "active":
                continue
            if store_id in deduped_incoming:
                continue
            if ex["sigungu"] not in target_sigungu_set:
                continue
            if ex["is_manual_locked"]:
                locked_protected += 1
                continue

            ex_gj = bool(ex["support_gwangju"])
            ex_nh = bool(ex["support_nh"])
            new_gj = False if options.incoming_gwangju else ex_gj
            new_nh = False if options.incoming_nh else ex_nh
            if new_gj == ex_gj and new_nh == ex_nh:
                continue

            next_store = NormalizedStore(
                id=store_id,
                name=ex["name"],
                category=ex["category"],
                raw_category=ex["raw_category"],
                sigungu=ex["sigungu"],
                address=ex["address"],
                phone=ex["phone"],
                business_no=ex["business_no"],
                support_gwangju=new_gj,
                support_nh=new_nh,
                latitude=ex["latitude"],
                longitude=ex["longitude"],
            )
            if not new_gj and not new_nh:
                actions.append(
                    PlannedStoreAction(
                        action="remove",
                        store_id=store_id,
                        store=next_store,
                        needs_geocode=False,
                        detail=f"범위 동기화 누락 삭제({options.card_scope})",
                        expected_updated_at=ex["last_updated_at"],
                    )
                )
            else:
                actions.append(
                    PlannedStoreAction(
                        action="card_strip",
                        store_id=store_id,
                        store=next_store,
                        needs_geocode=False,
                        detail=f"카드사 해제: {_card_summary_text(ex_gj, ex_nh)} → {_card_summary_text(new_gj, new_nh)}",
                        expected_updated_at=ex["last_updated_at"],
                    )
                )

    return ImportPlan(
        options=options,
        incoming_unique_count=len(deduped_incoming),
        duplicate_in_file_count=duplicate_in_file,
        excluded_outside_count=excluded_outside,
        locked_protected_count=locked_protected,
        target_sigungu_set=tuple(sorted(target_sigungu_set)),
        actions=actions,
        sigungu_counts=sigungu_counts,
        category_counts=category_counts,
    )


def _was_modified_during_job(
    live,
    act: PlannedStoreAction,
    started_at: str,
) -> bool:
    if live is None:
        return False
    live_ts = live["last_updated_at"] or ""
    if act.expected_updated_at is not None and live_ts != act.expected_updated_at:
        return True
    return live_ts > started_at


def commit_import_plan(
    db: CultureStoreDB,
    plan: ImportPlan,
    *,
    filename: str,
    geocoder: StoreGeocoder,
    progress_callback: Optional[Callable[[str, int, int], None]] = None,
    stop_event: Optional[threading.Event] = None,
) -> dict[str, Any]:
    """ImportPlan을 실제 DB에 반영하고 신규/변경 매장을 지오코딩한 뒤 회차 이력을 기록한다."""
    started_at = _now_kst_iso()
    manual_coords = db.get_all_manual_coordinates()

    # 0. 회차 이력(running)을 별도 트랜잭션으로 선기록 (중간 실패 시에도 이력 보존)
    with db._lock, db._connect() as conn:
        cur = conn.execute(
            """
            INSERT INTO import_runs (
                run_type, started_at, status, filename, card_scope, merge_mode, sigungu_scope
            ) VALUES ('upload', ?, 'running', ?, ?, ?, ?)
            """,
            (
                started_at,
                filename,
                plan.options.card_scope,
                plan.options.merge_mode,
                ",".join(plan.target_sigungu_set),
            ),
        )
        run_id = int(cur.lastrowid)

    try:
        # 1. 지오코딩 대상 추출 및 실행
        to_geocode = [a.store for a in plan.actions if a.needs_geocode]
        geo_results: dict[str, GeocodeResult] = {}
        geo_api_calls = 0
        geo_cache_hits = 0
        geo_failed_in_run = 0
        failed_items: list[dict[str, str]] = []
        max_failed_items = 50

        if to_geocode:
            def _on_geo_progress(done: int, total: int) -> None:
                if progress_callback is not None:
                    progress_callback("지오코딩 중...", done, total)

            geo_results, geo_stats = geocoder.geocode_stores(
                to_geocode,
                manual_coords=manual_coords,
                progress_callback=_on_geo_progress,
                stop_event=stop_event,
            )
            if stop_event is not None and stop_event.is_set():
                raise RuntimeError("서버 종료로 업로드 지오코딩 작업이 중단되었습니다.")
            geo_api_calls = geo_stats.api_calls
            geo_cache_hits = geo_stats.cache_hits
            geo_failed_in_run = geo_stats.failed
            for s in to_geocode:
                res = geo_results.get(s.id)
                if res is not None and not res.ok:
                    if len(failed_items) < max_failed_items:
                        rc = res.fail_reason_code or "no_result"
                        failed_items.append(
                            {
                                "storeId": s.id,
                                "name": s.name,
                                "sigungu": s.sigungu,
                                "reasonCode": rc,
                                "reasonLabel": FAIL_REASON_LABELS.get(rc, rc),
                                "detail": res.fail_reason_detail or "",
                            }
                        )

        if progress_callback is not None:
            progress_callback("DB 반영 중...", len(to_geocode), max(1, len(to_geocode)))

        now = _now_kst_iso()
        source_note = plan.options.source_note or f"업로드: {filename}"

        added_cnt = 0
        updated_cnt = 0
        merged_card_cnt = 0
        removed_cnt = 0
        skipped_cnt = 0
        geo_recovered_on_skip = 0

        with db._lock, db._connect() as conn:
            # 지오코딩 도중 발생한 동시 편집·수동좌표·신규추가와의 충돌을 막기 위해 최신 상태 재조회
            live_rows = {
                r["id"]: r
                for r in conn.execute(
                    """
                    SELECT id, status, is_manual_locked, support_gwangju, support_nh,
                           latitude, longitude, last_updated_at
                    FROM stores_master
                    """
                ).fetchall()
            }
            live_manual_coords = {
                r["store_id"]
                for r in conn.execute("SELECT store_id FROM manual_coordinates").fetchall()
            }

            change_rows: list[tuple] = []

            for act in plan.actions:
                s = act.store
                geo_res = geo_results.get(s.id)
                live = live_rows.get(s.id)
                has_live_manual = s.id in live_manual_coords

                if act.action == "skip":
                    skipped_cnt += 1
                    modified_during_job = _was_modified_during_job(live, act, started_at)
                    if (
                        geo_res is not None
                        and live is not None
                        and live["status"] == "active"
                        and not has_live_manual
                        and not modified_during_job
                    ):
                        had_coord = live["latitude"] is not None and live["longitude"] is not None
                        # skip 재지오코딩 도중 이미 좌표가 확보된 매장은 실패 결과로 덮어쓰지 않는다.
                        if had_coord and not geo_res.ok:
                            continue
                        _apply_geo_in_tx(
                            conn, run_id, s, geo_res, now, existing_has_coord=had_coord
                        )
                        if geo_res.ok and not had_coord:
                            geo_recovered_on_skip += 1
                    continue

                if act.action == "add":
                    if live is not None:
                        # 지오코딩 도중 동일 매장이 수동 추가된 경우 충돌 대신 안전 병합
                        if live["is_manual_locked"]:
                            if live["status"] == "deleted":
                                skipped_cnt += 1
                                continue
                            new_gj = bool(live["support_gwangju"]) or s.support_gwangju
                            new_nh = bool(live["support_nh"]) or s.support_nh
                            if new_gj != bool(live["support_gwangju"]) or new_nh != bool(live["support_nh"]):
                                merged_card_cnt += 1
                                conn.execute(
                                    """
                                    UPDATE stores_master
                                    SET support_gwangju = ?, support_nh = ?, last_updated_at = ?
                                    WHERE id = ?
                                    """,
                                    (1 if new_gj else 0, 1 if new_nh else 0, now, s.id),
                                )
                                change_rows.append(
                                    (
                                        run_id,
                                        s.id,
                                        "merge_card",
                                        s.name,
                                        s.category,
                                        s.sigungu,
                                        s.address,
                                        _card_summary_text(new_gj, new_nh),
                                        "동시 등록 매장 카드사 병합(수동보호 유지)",
                                    )
                                )
                            else:
                                skipped_cnt += 1
                            continue
                        new_gj = bool(live["support_gwangju"]) or s.support_gwangju
                        new_nh = bool(live["support_nh"]) or s.support_nh
                        updated_cnt += 1
                        conn.execute(
                            """
                            UPDATE stores_master
                            SET name = ?, category = ?, raw_category = ?, sigungu = ?, address = ?,
                                phone = COALESCE(?, phone), business_no = COALESCE(?, business_no),
                                support_gwangju = ?, support_nh = ?,
                                status = 'active', deleted_at = NULL, source_note = ?,
                                last_updated_at = ?
                            WHERE id = ?
                            """,
                            (
                                s.name,
                                s.category,
                                s.raw_category,
                                s.sigungu,
                                s.address,
                                s.phone,
                                s.business_no,
                                1 if new_gj else 0,
                                1 if new_nh else 0,
                                source_note,
                                now,
                                s.id,
                            ),
                        )
                        if geo_res is not None and not has_live_manual:
                            had_live_coord = (
                                live["latitude"] is not None and live["longitude"] is not None
                            )
                            if not (had_live_coord and not geo_res.ok):
                                _apply_geo_in_tx(
                                    conn,
                                    run_id,
                                    s,
                                    geo_res,
                                    now,
                                    existing_has_coord=had_live_coord,
                                )
                        change_rows.append(
                            (
                                run_id,
                                s.id,
                                "update",
                                s.name,
                                s.category,
                                s.sigungu,
                                s.address,
                                _card_summary_text(new_gj, new_nh),
                                "동시 등록 매장 안전 병합",
                            )
                        )
                        continue

                    added_cnt += 1
                    lat = s.latitude
                    lng = s.longitude
                    geo_status = "geocoded" if (lat is not None and lng is not None) else ("failed" if geo_res else "pending")
                    conn.execute(
                        """
                        INSERT INTO stores_master (
                            id, name, category, raw_category, sigungu, address, phone, business_no,
                            support_gwangju, support_nh, latitude, longitude, status, is_manual_locked,
                            source_note, geocode_status, geocode_stage, geocode_matched_query,
                            geocode_fail_reason_code, geocode_fail_reason_detail,
                            first_seen_at, last_updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'active', 0, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        (
                            s.id,
                            s.name,
                            s.category,
                            s.raw_category,
                            s.sigungu,
                            s.address,
                            s.phone,
                            s.business_no,
                            1 if s.support_gwangju else 0,
                            1 if s.support_nh else 0,
                            lat,
                            lng,
                            source_note,
                            geo_status,
                            geo_res.stage if geo_res else None,
                            geo_res.matched_query if geo_res else None,
                            geo_res.fail_reason_code if (geo_res and not geo_res.ok) else "",
                            geo_res.fail_reason_detail if (geo_res and not geo_res.ok) else "",
                            now,
                            now,
                        ),
                    )
                    if geo_res is not None and not geo_res.ok:
                        _insert_geo_failure_in_tx(conn, run_id, s, geo_res, now)

                elif act.action in ("update", "merge_card", "restore", "card_strip"):
                    # 지오코딩 도중 수동편집 보호가 새로 켜졌거나 수동 수정·삭제된 매장은 Lost Update 차단
                    modified_during_job = _was_modified_during_job(live, act, started_at)
                    if live is not None and (live["is_manual_locked"] or modified_during_job):
                        if act.action in ("update", "restore", "card_strip") or live["status"] == "deleted":
                            skipped_cnt += 1
                            continue
                        new_gj = bool(live["support_gwangju"]) or s.support_gwangju
                        new_nh = bool(live["support_nh"]) or s.support_nh
                        if new_gj == bool(live["support_gwangju"]) and new_nh == bool(live["support_nh"]):
                            skipped_cnt += 1
                            continue
                        merged_card_cnt += 1
                        conn.execute(
                            """
                            UPDATE stores_master
                            SET support_gwangju = ?, support_nh = ?, last_updated_at = ?
                            WHERE id = ?
                            """,
                            (1 if new_gj else 0, 1 if new_nh else 0, now, s.id),
                        )
                        change_rows.append(
                            (
                                run_id,
                                s.id,
                                "merge_card",
                                s.name,
                                s.category,
                                s.sigungu,
                                s.address,
                                _card_summary_text(new_gj, new_nh),
                                act.detail,
                            )
                        )
                        continue

                    if act.action == "restore":
                        added_cnt += 1
                    elif act.action == "merge_card":
                        merged_card_cnt += 1
                    else:
                        updated_cnt += 1

                    conn.execute(
                        """
                        UPDATE stores_master
                        SET name = ?, category = ?, raw_category = ?, sigungu = ?, address = ?,
                            phone = ?, business_no = ?, support_gwangju = ?, support_nh = ?,
                            status = 'active', deleted_at = NULL, source_note = ?,
                            last_updated_at = ?
                        WHERE id = ?
                        """,
                        (
                            s.name,
                            s.category,
                            s.raw_category,
                            s.sigungu,
                            s.address,
                            s.phone,
                            s.business_no,
                            1 if s.support_gwangju else 0,
                            1 if s.support_nh else 0,
                            source_note,
                            now,
                            s.id,
                        ),
                    )
                    if geo_res is not None and not has_live_manual:
                        had_live_coord = bool(
                            live is not None
                            and live["latitude"] is not None
                            and live["longitude"] is not None
                        )
                        # 주소가 바뀌지 않았거나 도중 새 좌표가 확보된 경우 실패 결과로 좌표를 삭제하지 않는다.
                        newly_geocoded_during_job = had_live_coord and not act.expected_had_coord
                        if not geo_res.ok and had_live_coord and (
                            not act.address_changed or newly_geocoded_during_job
                        ):
                            pass
                        else:
                            # 건물 위치 자체가 다른 주소로 변경된 경우 일시 오류/비활성이라도 옛 좌표를 유지하지 않는다.
                            _apply_geo_in_tx(
                                conn,
                                run_id,
                                s,
                                geo_res,
                                now,
                                existing_has_coord=(had_live_coord and not act.location_changed),
                            )

                elif act.action == "remove":
                    if (
                        live is None
                        or live["status"] != "active"
                        or live["is_manual_locked"]
                        or _was_modified_during_job(live, act, started_at)
                    ):
                        skipped_cnt += 1
                        continue
                    removed_cnt += 1
                    conn.execute(
                        """
                        UPDATE stores_master
                        SET status = 'deleted', support_gwangju = 0, support_nh = 0,
                            deleted_at = ?, last_updated_at = ?
                        WHERE id = ?
                        """,
                        (now, now, s.id),
                    )

                change_rows.append(
                    (
                        run_id,
                        s.id,
                        act.action,
                        s.name,
                        s.category,
                        s.sigungu,
                        s.address,
                        _card_summary_text(s.support_gwangju, s.support_nh),
                        act.detail,
                    )
                )

            if change_rows:
                conn.executemany(
                    """
                    INSERT INTO import_run_changes (
                        run_id, store_id, change_type, name, category, sigungu, address, card_summary, detail
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    change_rows,
                )

            totals = conn.execute(
                """
                SELECT
                    COUNT(*) AS active_cnt,
                    SUM(CASE WHEN latitude IS NOT NULL AND longitude IS NOT NULL THEN 1 ELSE 0 END) AS geo_cnt
                FROM stores_master
                WHERE status = 'active'
                """
            ).fetchone()
            active_cnt = int(totals["active_cnt"] or 0)
            geo_cnt = int(totals["geo_cnt"] or 0)
            fail_cnt = active_cnt - geo_cnt

            changed_total = (
                added_cnt + updated_cnt + merged_card_cnt + removed_cnt + geo_recovered_on_skip
            )
            if changed_total > 0:
                cur_pending = int(db._get_setting(conn, "pending_changes_count", "0") or 0)
                db._set_setting(conn, "pending_changes_count", str(cur_pending + changed_total), now)

            finished_at = _now_kst_iso()
            conn.execute(
                """
                UPDATE import_runs
                SET finished_at = ?, status = 'success',
                    added_count = ?, updated_count = ?, merged_card_count = ?,
                    removed_count = ?, skipped_count = ?,
                    total_active_count = ?, geocoded_count = ?, geocode_failed_count = ?,
                    geocode_api_calls = ?, geocode_cache_hits = ?
                WHERE id = ?
                """,
                (
                    finished_at,
                    added_cnt,
                    updated_cnt,
                    merged_card_cnt,
                    removed_cnt,
                    skipped_cnt,
                    active_cnt,
                    geo_cnt,
                    fail_cnt,
                    geo_api_calls,
                    geo_cache_hits,
                    run_id,
                ),
            )
            db.invalidate_stats_cache()
    except Exception as exc:
        err_ts = _now_kst_iso()
        err_msg = str(exc)[:500]
        with db._lock, db._connect() as conn:
            conn.execute(
                """
                UPDATE import_runs
                SET finished_at = ?, status = 'failed', error_message = ?
                WHERE id = ?
                """,
                (err_ts, err_msg, run_id),
            )
        raise

    return {
        "runId": run_id,
        "status": "success",
        "addedCount": added_cnt,
        "updatedCount": updated_cnt,
        "mergedCardCount": merged_card_cnt,
        "removedCount": removed_cnt,
        "skippedCount": skipped_cnt,
        "totalActiveCount": active_cnt,
        "geocodedCount": geo_cnt,
        "geocodeFailedCount": fail_cnt,
        "geocodeApiCalls": geo_api_calls,
        "geocodeCacheHits": geo_cache_hits,
        "geocodeFailedInRun": geo_failed_in_run,
        "failedItems": failed_items,
        "failedItemsTruncated": geo_failed_in_run > len(failed_items),
    }


def _apply_geo_in_tx(
    conn,
    run_id: int,
    store: NormalizedStore,
    geo_res: GeocodeResult,
    now: str,
    *,
    existing_has_coord: bool = False,
) -> None:
    if (
        not geo_res.ok
        and existing_has_coord
        and geo_res.fail_reason_code
        in (FAIL_REASON_TRANSIENT_ERROR, FAIL_REASON_AUTH_ERROR, FAIL_REASON_NOOP_GEOCODER)
    ):
        return
    if geo_res.ok:
        geo_status = "manual" if geo_res.stage == "manual" else "geocoded"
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
                geo_res.latitude,
                geo_res.longitude,
                geo_status,
                geo_res.stage,
                geo_res.matched_query,
                now,
                store.id,
            ),
        )
        conn.execute("DELETE FROM geocode_failures WHERE store_id = ?", (store.id,))
    else:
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
                geo_res.stage,
                geo_res.fail_reason_code,
                geo_res.fail_reason_detail,
                now,
                store.id,
            ),
        )
        _insert_geo_failure_in_tx(conn, run_id, store, geo_res, now)


def _insert_geo_failure_in_tx(
    conn,
    run_id: int,
    store: NormalizedStore,
    geo_res: GeocodeResult,
    now: str,
) -> None:
    conn.execute("DELETE FROM geocode_failures WHERE store_id = ?", (store.id,))
    conn.execute(
        """
        INSERT INTO geocode_failures (
            run_id, store_id, sigungu, name, category, address,
            reason_code, reason_detail, attempted_queries, occurred_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        (
            run_id,
            store.id,
            store.sigungu,
            store.name,
            store.category,
            store.address,
            geo_res.fail_reason_code,
            geo_res.fail_reason_detail,
            json.dumps(list(geo_res.attempted_queries), ensure_ascii=False),
            now,
        ),
    )


def build_preview_response(
    parsed: ParsedSheetInfo,
    plan: ImportPlan,
    *,
    preview_token: str,
    filename: str,
) -> dict[str, Any]:
    return {
        "previewToken": preview_token,
        "filename": filename,
        "sheetNames": list(parsed.sheet_names),
        "selectedSheet": parsed.selected_sheet,
        "headerRowIndex": parsed.header_row_index,
        "headers": list(parsed.headers),
        "columnMapping": parsed.column_mapping,
        "totalDataRows": parsed.total_data_rows,
        "emptyNameRows": parsed.empty_name_rows,
        "sampleRawRows": parsed.sample_raw_rows,
        "plan": plan.summary_dict(),
    }
