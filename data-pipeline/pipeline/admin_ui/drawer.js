import { $, ACTION_BADGES, hooks, state } from "./admin-state.js";
import { abortSlot, api, isAbortError, nextSignal } from "./admin-api.js";
import {
  bindCoordPaste,
  closeConfirmModal,
  copyToClipboard,
  esc,
  formatShortDate,
  openConfirmModal,
  showToast,
  syncActiveRowHighlight,
  validateCardSelection,
  validateManualCoords,
  withBusy,
} from "./admin-ui.js";

function getDrawerBasicSnapshot() {
  return JSON.stringify({
    name: $("drName").value.trim(),
    sigungu: $("drSigungu").value,
    category: $("drCategory").value,
    rawCategory: $("drRawCategory").value.trim(),
    address: $("drAddress").value.trim(),
    phone: $("drPhone").value.trim(),
    businessNo: $("drBizNo").value.trim(),
    gj: $("drGj").checked,
    nh: $("drNh").checked,
    locked: $("drLocked").checked,
  });
}

function getDrawerCoordSnapshot() {
  return JSON.stringify({
    lat: $("drLat").value.trim(),
    lng: $("drLng").value.trim(),
    memo: $("drCoordMemo").value.trim(),
  });
}

function isDrawerBasicDirty() {
  if ($("drawerOverlay").classList.contains("hidden") || !state.currentStore) return false;
  return getDrawerBasicSnapshot() !== state.drawerInitialBasic;
}

function isDrawerCoordDirty() {
  if ($("drawerOverlay").classList.contains("hidden") || !state.currentStore) return false;
  return getDrawerCoordSnapshot() !== state.drawerInitialCoord;
}

export function isDrawerDirty() {
  return isDrawerBasicDirty() || isDrawerCoordDirty();
}

function isSameOpenDrawer(targetStoreId) {
  return (
    Boolean(targetStoreId) &&
    state.currentStore?.id === targetStoreId &&
    !$("drawerOverlay").classList.contains("hidden")
  );
}

function updateDrawerDirtyUI() {
  const basicDirty = isDrawerBasicDirty();
  const coordDirty = isDrawerCoordDirty();
  $("drDirtyBadge").classList.toggle("hidden", !(basicDirty || coordDirty));
  $("drUnifiedSaveBar").classList.toggle("hidden", !(basicDirty && coordDirty));
  const resetBasicBtn = $("drResetBasicBtn");
  if (resetBasicBtn) resetBasicBtn.disabled = !basicDirty;
  const resetCoordBtn = $("drResetCoordBtn");
  if (resetCoordBtn) resetCoordBtn.disabled = !coordDirty;
}

function syncClearCoordButton() {
  const clearCoordBtn = $("drClearCoordBtn");
  if (!clearCoordBtn || clearCoordBtn.dataset.busy === "1") return;
  const hasManual = Boolean(state.currentStore && state.currentStore.isManualCoord);
  clearCoordBtn.disabled = !hasManual;
  clearCoordBtn.title = hasManual
    ? "수동으로 지정한 좌표를 해제합니다."
    : "수동 지정 좌표가 있는 매장에서만 해제할 수 있습니다.";
}

function confirmDiscardDrawer() {
  if (!isDrawerDirty()) return true;
  return confirm("저장하지 않은 변경 사항이 있습니다. 변경 내용을 버리고 이동/닫기 하시겠습니까?");
}

export function updateDrawerNav() {
  const ids = state.currentListIds || [];
  const idx = state.currentStore ? ids.indexOf(state.currentStore.id) : -1;
  const hasNav = idx >= 0 && ids.length > 1;
  $("drPrevBtn").classList.toggle("hidden", !hasNav);
  $("drNextBtn").classList.toggle("hidden", !hasNav);
  $("drNavPos").classList.toggle("hidden", !hasNav);
  if (hasNav) {
    $("drNavPos").textContent = `${idx + 1} / ${ids.length}`;
    $("drPrevBtn").disabled = idx <= 0;
    $("drNextBtn").disabled = idx >= ids.length - 1;
  }
}

async function reloadActiveStoreList() {
  if (state.activeTab === "stores") return hooks.loadStores();
  if (state.activeTab === "failures") return hooks.loadFailures();
  return null;
}

function maybeAutoAdvanceDrawer({
  prevId = "",
  prevIdx = -1,
  reloadedIds = null,
  ignoreBasicDirty = false,
} = {}) {
  if (!$("drAutoNext").checked) return;
  if (!ignoreBasicDirty && isDrawerBasicDirty()) {
    showToast("미저장 기본 정보가 있어 다음 매장 자동 이동을 보류했습니다.", "info");
    return;
  }
  const targetId = prevId || state.currentStore?.id || "";
  if (Array.isArray(reloadedIds)) {
    if (!reloadedIds.length) {
      showToast("현재 목록의 남은 매장을 모두 처리했습니다.", "success");
      return;
    }
    const curIdx = reloadedIds.indexOf(targetId);
    if (curIdx >= 0) {
      if (curIdx < reloadedIds.length - 1) {
        openStoreDrawer(reloadedIds[curIdx + 1], reloadedIds, { scrollRow: true });
      } else {
        showToast("현재 목록의 마지막 매장입니다.", "info");
      }
    } else {
      const nextIdx = Math.min(Math.max(prevIdx, 0), reloadedIds.length - 1);
      openStoreDrawer(reloadedIds[nextIdx], reloadedIds, { scrollRow: true });
    }
    return;
  }

  const ids = state.currentListIds || [];
  const idx = targetId ? ids.indexOf(targetId) : -1;
  if (idx >= 0 && idx < ids.length - 1) {
    openStoreDrawer(ids[idx + 1], null, { scrollRow: true });
  } else if (idx >= 0 && idx === ids.length - 1) {
    showToast("현재 목록의 마지막 매장입니다.", "info");
  }
}

function setDrawerHistoryExpanded(expanded) {
  $("drHistoryWrap").classList.toggle("hidden", !expanded);
  $("drHistoryToggleBtn").setAttribute("aria-expanded", String(expanded));
  $("drHistoryToggleBtn").textContent = expanded ? "이력 접기" : "이력 펼치기";
  localStorage.setItem("culturemap_admin_dr_history_open", expanded ? "1" : "0");
}

function renderDrawerHistory(changes) {
  const list = Array.isArray(changes) ? changes : [];
  const badge = $("drHistoryCountBadge");
  badge.textContent = `${list.length}건`;
  badge.className = list.length > 0 ? "badge badge-info" : "badge badge-neutral";

  const listEl = $("drHistoryList");
  if (!list.length) {
    listEl.innerHTML = `<div class="muted" style="padding:6px 2px;">기록된 업로드 변동 이력이 없습니다.</div>`;
    return;
  }
  listEl.innerHTML = list
    .map((item) => {
      const [label, cls] = ACTION_BADGES[item.changeType] || [item.changeType, "badge-neutral"];
      const metaParts = [];
      if (item.filename) metaParts.push(item.filename);
      if (item.cardSummary) metaParts.push(`카드: ${item.cardSummary}`);
      const detailHtml = item.detail
        ? `<div class="drawer-history-meta">${esc(item.detail)}</div>`
        : "";
      return `<div class="drawer-history-item">
        <div class="drawer-history-head">
          <div class="row-wrap" style="gap:6px;">
            <span class="badge ${cls}">${esc(label)}</span>
            <strong>회차 #${Number(item.runId)}</strong>
          </div>
          <span class="muted" style="font-size:11px;">${esc(formatShortDate(item.changedAt) || item.changedAt || "-")}</span>
        </div>
        ${metaParts.length ? `<div class="drawer-history-meta">${esc(metaParts.join(" · "))}</div>` : ""}
        ${detailHtml}
      </div>`;
    })
    .join("");
}

function resetDrawerCandidateSearch(s) {
  abortSlot("candidates");
  const qInput = $("drCandidateQuery");
  if (qInput) {
    qInput.value = s ? `${s.sigungu || ""} ${s.name || ""}`.trim() : "";
  }
  $("drCandidateStatus").classList.add("hidden");
  $("drCandidateStatus").textContent = "";
  $("drCandidateList").classList.add("hidden");
  $("drCandidateList").innerHTML = "";
}

function applyCandidateCoordMemo(candidate) {
  const memoEl = $("drCoordMemo");
  const curVal = memoEl.value.trim();
  const prevAuto = memoEl.dataset.autoValue || "";
  if (!curVal || (prevAuto && curVal === prevAuto)) {
    const nextMemo = `카카오 후보 적용 (${candidate.placeName || candidate.address})`;
    memoEl.value = nextMemo;
    memoEl.dataset.autoValue = nextMemo;
  }
}

async function searchDrawerCandidates() {
  if (!state.currentStore) return;
  const query = $("drCandidateQuery").value.trim();
  if (!query) {
    showToast("검색할 상호명 또는 주소를 입력해 주세요.", "warn");
    $("drCandidateQuery").focus();
    return;
  }
  const targetStoreId = state.currentStore.id;
  const signal = nextSignal("candidates");
  const statusEl = $("drCandidateStatus");
  const listEl = $("drCandidateList");
  await withBusy($("drCandidateSearchBtn"), "검색 중...", async () => {
    try {
      const p = new URLSearchParams({
        q: query,
        sigungu: $("drSigungu").value || state.currentStore.sigungu || "",
        limit: "5",
      });
      const data = await api(`/api/geocode/candidates?${p.toString()}`, { signal });
      if (!state.currentStore || state.currentStore.id !== targetStoreId) return;
      if (!data.available) {
        statusEl.textContent = data.message || "카카오 API 키가 설정되지 않았습니다.";
        statusEl.classList.remove("hidden");
        listEl.classList.add("hidden");
        listEl.innerHTML = "";
        return;
      }
      if (data.transientError) {
        statusEl.textContent = data.message || "카카오 API 일시 오류가 발생했습니다.";
        statusEl.classList.remove("hidden");
        listEl.classList.add("hidden");
        listEl.innerHTML = "";
        return;
      }
      const items = Array.isArray(data.items) ? data.items : [];
      if (!items.length) {
        statusEl.textContent = `"${query}"에 일치하는 카카오 장소·주소 후보가 없습니다.`;
        statusEl.classList.remove("hidden");
        listEl.classList.add("hidden");
        listEl.innerHTML = "";
        return;
      }
      statusEl.textContent = `후보 ${items.length}건 — 원하는 항목을 클릭해 좌표를 적용하세요.`;
      statusEl.classList.remove("hidden");
      listEl.innerHTML = items
        .map((item, idx) => {
          const srcBadge =
            item.source === "address"
              ? `<span class="badge badge-neutral">주소</span>`
              : `<span class="badge badge-info">장소</span>`;
          const outBadge = item.inJeonnam
            ? ""
            : ` <span class="badge badge-warn">전남 범위 밖</span>`;
          const addrLine = item.roadAddress || item.lotAddress || item.address || "-";
          const subLot =
            item.roadAddress && item.lotAddress && item.roadAddress !== item.lotAddress
              ? ` (지번: ${item.lotAddress})`
              : "";
          return `<div class="candidate-item">
            <div class="candidate-item-head">
              <div class="row-wrap" style="gap:5px;">
                ${srcBadge}${outBadge}
                <strong>${esc(item.placeName || addrLine)}</strong>
              </div>
              <span class="muted" style="font-size:11px; font-variant-numeric:tabular-nums;">${esc(item.latitude)}, ${esc(item.longitude)}</span>
            </div>
            <div class="candidate-item-meta">${esc(addrLine + subLot)}</div>
            <div class="row-wrap" style="gap:6px;">
              <button type="button" class="btn btn-sm btn-accent" data-cand-apply-coord="${idx}">좌표 적용</button>
              ${item.address ? `<button type="button" class="btn btn-sm" data-cand-apply-both="${idx}">좌표 + 주소 적용</button>` : ""}
            </div>
          </div>`;
        })
        .join("");
      listEl.querySelectorAll("button[data-cand-apply-coord]").forEach((btn) => {
        btn.addEventListener("click", () => {
          if (!state.currentStore || state.currentStore.id !== targetStoreId) return;
          const c = items[Number(btn.dataset.candApplyCoord)];
          if (!c) return;
          $("drLat").value = String(c.latitude);
          $("drLng").value = String(c.longitude);
          applyCandidateCoordMemo(c);
          updateDrawerDirtyUI();
          showToast(`후보 좌표가 입력되었습니다 (${c.latitude}, ${c.longitude}).`, "info");
        });
      });
      listEl.querySelectorAll("button[data-cand-apply-both]").forEach((btn) => {
        btn.addEventListener("click", () => {
          if (!state.currentStore || state.currentStore.id !== targetStoreId) return;
          const c = items[Number(btn.dataset.candApplyBoth)];
          if (!c) return;
          $("drLat").value = String(c.latitude);
          $("drLng").value = String(c.longitude);
          if (c.address) $("drAddress").value = c.address;
          applyCandidateCoordMemo(c);
          updateDrawerDirtyUI();
          showToast(
            "후보 좌표와 주소가 입력되었습니다. [변경 전체 저장]으로 한 번에 저장하세요.",
            "info"
          );
        });
      });
      listEl.classList.remove("hidden");
    } catch (err) {
      if (isAbortError(err)) return;
      if (!state.currentStore || state.currentStore.id !== targetStoreId) return;
      statusEl.textContent = `후보 검색 오류: ${err.message}`;
      statusEl.classList.remove("hidden");
      listEl.classList.add("hidden");
      showToast(err.message, "error");
    }
  });
}

let drawerOpenSeq = 0;
let regeocodeInFlight = false;

export async function openStoreDrawer(storeId, listIds, { scrollRow = false } = {}) {
  if (Array.isArray(listIds)) state.currentListIds = listIds;
  abortSlot("candidates");
  const signal = nextSignal("drawer");
  const mySeq = ++drawerOpenSeq;
  try {
    const data = await api(`/api/stores/${encodeURIComponent(storeId)}`, { signal });
    if (mySeq !== drawerOpenSeq) return;
    state.activeStoreId = data.store.id;
    $("drAddressChangedAlert").classList.add("hidden");
    $("drManualCoordKeepAlert").classList.add("hidden");
    resetDrawerCandidateSearch(data.store);
    fillDrawer(data.store);
    $("drawerOverlay").classList.remove("hidden");
    updateDrawerDirtyUI();
    syncActiveRowHighlight({ scrollIntoView: scrollRow });
  } catch (e) {
    if (isAbortError(e)) return;
    showToast(`상세 조회 오류: ${e.message}`, "error");
  }
}

function fillDrawer(s, { preserveBasic = false, preserveCoord = false } = {}) {
  state.currentStore = s;
  $("drTitle").textContent = s.name;
  $("drSubMeta").textContent = `ID: ${s.id} · 등록: ${s.firstSeenAt} · 출처: ${s.sourceNote || "-"}`;

  if (!preserveBasic) {
    $("drName").value = s.name;
    const sgSel = $("drSigungu");
    if (
      s.sigungu &&
      !Array.from(sgSel.options).some((opt) => opt.value === s.sigungu)
    ) {
      const extraOpt = document.createElement("option");
      extraOpt.value = s.sigungu;
      extraOpt.textContent = s.sigungu;
      sgSel.appendChild(extraOpt);
    }
    sgSel.value = s.sigungu;
    $("drCategory").value = s.category;
    $("drRawCategory").value = s.rawCategory || "";
    $("drAddress").value = s.address || "";
    $("drPhone").value = s.phone || "";
    $("drBizNo").value = s.businessNo || "";
    $("drGj").checked = s.supportGwangju;
    $("drNh").checked = s.supportNh;
    $("drLocked").checked = s.isManualLocked;
    state.drawerInitialBasic = getDrawerBasicSnapshot();
  }

  const delBtn = $("drDeleteRestoreBtn");
  delBtn.textContent = s.status === "active" ? "삭제 처리" : "사용처 복구";
  delBtn.className = s.status === "active" ? "btn btn-danger btn-sm" : "btn btn-accent btn-sm";

  $("drGeoInfo").textContent =
    s.latitude != null
      ? `좌표 확인됨 (${s.geocodeStage || "geocoded"} · ${s.geocodeMatchedQuery || ""})`
      : `위치 미확인 (${s.geocodeFailReasonLabel || "대기 중"}: ${s.geocodeFailReasonDetail || ""})`;

  const queries = Array.isArray(s.attemptedQueries) ? s.attemptedQueries : [];
  const qBox = $("drAttemptedQueriesBox");
  const qList = $("drAttemptedQueriesList");
  if (queries.length > 0 && s.latitude == null) {
    qList.innerHTML = queries
      .map(
        (q) =>
          `<button type="button" class="attempted-query-chip" data-copy-q="${esc(q)}" title="클릭하여 복사: ${esc(q)}">${esc(q)}</button>`
      )
      .join("");
    qList.querySelectorAll("button[data-copy-q]").forEach((btn) => {
      btn.addEventListener("click", () => copyToClipboard(btn.dataset.copyQ, "시도 쿼리"));
    });
    qBox.classList.remove("hidden");
  } else {
    qList.innerHTML = "";
    qBox.classList.add("hidden");
  }

  if (s.latitude != null) {
    $("drAddressChangedAlert").classList.add("hidden");
  }

  syncClearCoordButton();

  if (!preserveCoord) {
    $("drLat").value = s.latitude != null ? s.latitude : "";
    $("drLng").value = s.longitude != null ? s.longitude : "";
    $("drCoordMemo").value = s.manualCoordMemo || "";
    delete $("drCoordMemo").dataset.autoValue;
    state.drawerInitialCoord = getDrawerCoordSnapshot();
  }

  const mapQuery = encodeURIComponent(`${s.sigungu} ${s.name}`);
  const kakaoMapLink = $("drKakaoMapLink");
  const kakaoAddrLink = $("drKakaoAddrLink");
  if (s.latitude != null) {
    kakaoMapLink.href = `https://map.kakao.com/link/map/${encodeURIComponent(s.name)},${s.latitude},${s.longitude}`;
    kakaoMapLink.textContent = "카카오맵 위치 보기";
    kakaoAddrLink.classList.add("hidden");
  } else {
    kakaoMapLink.href = `https://map.kakao.com/link/search/${mapQuery}`;
    kakaoMapLink.textContent = "카카오맵 상호 검색";
    const addrQuery = (s.address || "").trim();
    if (addrQuery) {
      kakaoAddrLink.href = `https://map.kakao.com/link/search/${encodeURIComponent(addrQuery)}`;
      kakaoAddrLink.classList.remove("hidden");
    } else {
      kakaoAddrLink.classList.add("hidden");
    }
  }

  renderDrawerHistory(s.recentChanges);
  updateDrawerNav();
  updateDrawerDirtyUI();
}

export function closeDrawer() {
  if (!confirmDiscardDrawer()) return;
  abortSlot("drawer");
  abortSlot("candidates");
  $("drawerOverlay").classList.add("hidden");
  $("drAddressChangedAlert").classList.add("hidden");
  $("drManualCoordKeepAlert").classList.add("hidden");
  state.currentStore = null;
  state.drawerInitialBasic = "";
  state.drawerInitialCoord = "";
  updateDrawerDirtyUI();
}

function navigateDrawer(delta) {
  const idx = state.currentListIds.indexOf(state.currentStore?.id);
  const nextIdx = idx + delta;
  if (idx < 0 || nextIdx < 0 || nextIdx >= state.currentListIds.length) return;
  if (confirmDiscardDrawer()) {
    openStoreDrawer(state.currentListIds[nextIdx], null, { scrollRow: true });
  }
}

async function saveDrawerBasicInfo({ silentSuccess = false, skipReload = false } = {}) {
  if (!state.currentStore) return { ok: false };
  const name = $("drName").value.trim();
  if (!name) {
    showToast("상호명은 필수입니다.", "warn");
    $("drName").focus();
    return { ok: false };
  }
  if (!validateCardSelection($("drGj").checked, $("drNh").checked)) {
    return { ok: false };
  }
  const targetStoreId = state.currentStore.id;
  const prevAddress = state.currentStore.address || "";
  const hadCoord = state.currentStore.latitude != null;
  const coordDirty = isDrawerCoordDirty();
  let result = { ok: false };

  await withBusy($("drSaveBasicBtn"), "저장 중...", async () => {
    try {
      const res = await api(`/api/stores/${encodeURIComponent(targetStoreId)}`, {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          name,
          sigungu: $("drSigungu").value,
          category: $("drCategory").value,
          rawCategory: $("drRawCategory").value.trim(),
          address: $("drAddress").value.trim(),
          phone: $("drPhone").value.trim(),
          businessNo: $("drBizNo").value.trim(),
          supportGwangju: $("drGj").checked,
          supportNh: $("drNh").checked,
          isManualLocked: $("drLocked").checked,
        }),
      });
      const stillOpen = isSameOpenDrawer(targetStoreId);
      if (stillOpen) {
        fillDrawer(res.store, { preserveCoord: coordDirty });
      }

      const addressChanged = res.store.address !== prevAddress;
      const addressChangedAndCleared =
        addressChanged && res.store.latitude == null && !res.store.isManualCoord;
      const addressChangedWithManualCoord = addressChanged && Boolean(res.store.isManualCoord);

      if (!silentSuccess) {
        if (stillOpen) {
          $("drManualCoordKeepAlert").classList.toggle("hidden", !addressChangedWithManualCoord);
          if (addressChangedAndCleared) {
            $("drAddressChangedAlert").classList.remove("hidden");
          }
        }
        if (addressChangedAndCleared) {
          showToast(
            hadCoord
              ? "기본 정보가 저장되었으며 주소 변경으로 좌표가 초기화되었습니다. 재지오코딩을 실행해 주세요."
              : "기본 정보가 저장되었습니다. 아래에서 [지금 바로 재지오코딩]을 실행할 수 있습니다.",
            "warn"
          );
        } else if (addressChangedWithManualCoord) {
          showToast(
            "기본 정보가 저장되었으나 기존 수동 지정 좌표가 유지 중입니다. 새 주소에 맞게 좌표를 확인해 주세요.",
            "warn"
          );
        } else {
          showToast(
            coordDirty && stillOpen
              ? "기본 정보가 저장되었습니다. 입력 중인 수동 좌표는 유지되었습니다."
              : "기본 정보가 저장되었습니다.",
            "success"
          );
        }
      }

      if (!skipReload) {
        hooks.refreshStatus();
        await reloadActiveStoreList();
      }
      result = { ok: true, store: res.store };
    } catch (err) {
      showToast(err.message, "error");
      result = { ok: false };
    }
  });
  return result;
}

async function saveDrawerCoord({
  silentSuccess = false,
  skipReload = false,
  skipAutoNext = false,
  preValidatedCoords = null,
  targetStoreId = "",
} = {}) {
  const prevId = targetStoreId || state.currentStore?.id || "";
  if (!prevId || !isSameOpenDrawer(prevId)) return { ok: false };
  const coordCheck =
    preValidatedCoords ||
    validateManualCoords($("drLat").value, $("drLng").value, { allowEmpty: false });
  if (!coordCheck.ok) return { ok: false };
  const basicDirty = isDrawerBasicDirty();
  const prevIdx = state.currentListIds.indexOf(prevId);
  let result = { ok: false };

  await withBusy($("drSaveCoordBtn"), "저장 중...", async () => {
    try {
      const res = await api(
        `/api/stores/${encodeURIComponent(prevId)}/coordinates`,
        {
          method: "PUT",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            latitude: coordCheck.lat,
            longitude: coordCheck.lng,
            memo: $("drCoordMemo").value.trim(),
          }),
        }
      );
      const stillOpen = isSameOpenDrawer(prevId);
      if (stillOpen) {
        $("drAddressChangedAlert").classList.add("hidden");
        $("drManualCoordKeepAlert").classList.add("hidden");
        fillDrawer(res.store, { preserveBasic: basicDirty });
      }
      if (!silentSuccess) {
        showToast(
          basicDirty && stillOpen
            ? "수동 좌표가 저장되었습니다. 수정 중인 기본 정보는 유지되었습니다."
            : "수동 좌표가 저장되었습니다.",
          "success"
        );
      }
      let reloadedIds = null;
      if (!skipReload) {
        hooks.refreshStatus();
        reloadedIds = await reloadActiveStoreList();
      }
      if (!skipAutoNext && isSameOpenDrawer(prevId)) {
        maybeAutoAdvanceDrawer({ prevId, prevIdx, reloadedIds });
      }
      result = { ok: true, store: res.store };
    } catch (err) {
      showToast(err.message, "error");
      result = { ok: false };
    }
  });
  return result;
}

async function saveDrawerAll() {
  if (!state.currentStore) return;
  const name = $("drName").value.trim();
  if (!name) {
    showToast("상호명은 필수입니다.", "warn");
    $("drName").focus();
    return;
  }
  if (!validateCardSelection($("drGj").checked, $("drNh").checked)) return;
  const coordCheck = validateManualCoords($("drLat").value, $("drLng").value, {
    allowEmpty: false,
  });
  if (!coordCheck.ok) return;

  const prevId = state.currentStore.id;
  const prevIdx = state.currentListIds.indexOf(prevId);
  await withBusy($("drSaveAllBtn"), "전체 저장 중...", async () => {
    const basicRes = await saveDrawerBasicInfo({ silentSuccess: true, skipReload: true });
    if (!basicRes.ok) return;
    if (!isSameOpenDrawer(prevId)) {
      hooks.refreshStatus();
      await reloadActiveStoreList();
      showToast("기본 정보는 저장되었으나 매장 전환으로 좌표 저장이 취소되었습니다.", "warn");
      return;
    }
    const coordRes = await saveDrawerCoord({
      silentSuccess: true,
      skipReload: true,
      skipAutoNext: true,
      preValidatedCoords: coordCheck,
      targetStoreId: prevId,
    });
    hooks.refreshStatus();
    const reloadedIds = await reloadActiveStoreList();
    if (!coordRes.ok) {
      showToast("기본 정보는 저장되었으나 수동 좌표 저장에 실패했습니다.", "warn");
      return;
    }
    showToast("기본 정보와 수동 좌표가 모두 저장되었습니다.", "success");
    if (isSameOpenDrawer(prevId)) {
      maybeAutoAdvanceDrawer({ prevId, prevIdx, reloadedIds });
    }
  });
}

async function executeSingleRegeocode(triggerBtn) {
  if (!state.currentStore || regeocodeInFlight) return;
  const targetStoreId = state.currentStore.id;
  const targetStoreName = state.currentStore.name;
  const hadManualCoord = Boolean(state.currentStore.isManualCoord);
  regeocodeInFlight = true;
  try {
    if (isDrawerBasicDirty()) {
      const saveFirst = await openConfirmModal({
        title: "미저장 기본 정보 확인",
        message:
          "수정 중인 기본 정보(주소·상호명 등)가 아직 저장되지 않았습니다.\n먼저 저장한 뒤 수정된 정보로 재지오코딩을 실행할까요?",
        alertText: "저장하지 않고 재지오코딩하면 변경 전 DB 주소로 조회됩니다.",
        alertVariant: "alert-warn",
        okText: "저장 후 재지오코딩",
        okVariant: "btn-primary",
      });
      if (!saveFirst || !isSameOpenDrawer(targetStoreId)) return;
      const saved = await saveDrawerBasicInfo({ silentSuccess: true, skipReload: true });
      if (!saved.ok || !isSameOpenDrawer(targetStoreId)) return;
    } else if (hadManualCoord) {
      const ok = await openConfirmModal({
        title: "수동 좌표 교체 확인",
        message: `'${targetStoreName}' 매장에는 수동 지정 좌표가 등록되어 있습니다.\n단건 재지오코딩을 실행하면 기존 수동 좌표가 해제되고 자동 조회 결과로 교체됩니다.`,
        alertText: "자동 조회가 실패하면 위치 미확인 상태로 변경됩니다.",
        alertVariant: "alert-warn",
        okText: "재지오코딩 실행",
        okVariant: "btn-primary",
      });
      if (!ok || !isSameOpenDrawer(targetStoreId)) return;
    }
    const basicDirty = isDrawerBasicDirty();
    const prevIdx = state.currentListIds.indexOf(targetStoreId);
    await withBusy(triggerBtn, "지오코딩 중...", async () => {
      try {
        const res = await api(
          `/api/stores/${encodeURIComponent(targetStoreId)}/regeocode`,
          { method: "POST" }
        );
        if (isSameOpenDrawer(targetStoreId)) {
          fillDrawer(res.store, { preserveBasic: basicDirty });
        }
        if (res.geocoded) {
          showToast(`지오코딩 성공 (${res.stage})`, "success");
        } else if (res.preservedExisting) {
          showToast(
            `지오코딩 일시 실패(${res.detail || "API 오류"})로 기존 좌표를 유지했습니다.`,
            "warn"
          );
        } else {
          showToast(`지오코딩 실패: ${res.detail}`, "warn");
        }
        hooks.refreshStatus();
        const reloadedIds = await reloadActiveStoreList();
        if (res.geocoded && isSameOpenDrawer(targetStoreId)) {
          maybeAutoAdvanceDrawer({ prevId: targetStoreId, prevIdx, reloadedIds });
        }
      } catch (err) {
        showToast(err.message, "error");
      }
    });
  } finally {
    regeocodeInFlight = false;
  }
}

export function initDrawer() {
  hooks.openStoreDrawer = openStoreDrawer;
  hooks.updateDrawerNav = updateDrawerNav;

  [
    "drName",
    "drSigungu",
    "drCategory",
    "drRawCategory",
    "drAddress",
    "drPhone",
    "drBizNo",
    "drGj",
    "drNh",
    "drLocked",
    "drLat",
    "drLng",
    "drCoordMemo",
  ].forEach((id) => {
    const el = $(id);
    if (!el) return;
    el.addEventListener("input", updateDrawerDirtyUI);
    el.addEventListener("change", updateDrawerDirtyUI);
  });

  if (localStorage.getItem("culturemap_admin_dr_autonext") === "1") {
    $("drAutoNext").checked = true;
  }
  $("drAutoNext").addEventListener("change", () => {
    localStorage.setItem("culturemap_admin_dr_autonext", $("drAutoNext").checked ? "1" : "0");
  });

  $("drHistoryToggleBtn").addEventListener("click", () => {
    const isHidden = $("drHistoryWrap").classList.contains("hidden");
    setDrawerHistoryExpanded(isHidden);
  });
  if (localStorage.getItem("culturemap_admin_dr_history_open") === "1") {
    setDrawerHistoryExpanded(true);
  }

  $("drCoordMemo").addEventListener("input", () => {
    const memoEl = $("drCoordMemo");
    if (memoEl.dataset.autoValue && memoEl.value.trim() !== memoEl.dataset.autoValue) {
      delete memoEl.dataset.autoValue;
    }
  });

  $("drCandidateSearchBtn").addEventListener("click", searchDrawerCandidates);
  $("drCandidateQuery").addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      searchDrawerCandidates();
    }
  });

  $("drCloseBtn").addEventListener("click", closeDrawer);
  $("drawerOverlay").addEventListener("click", (e) => {
    if (e.target === $("drawerOverlay")) closeDrawer();
  });
  $("drPrevBtn").addEventListener("click", () => navigateDrawer(-1));
  $("drNextBtn").addEventListener("click", () => navigateDrawer(1));

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      if (!$("confirmOverlay").classList.contains("hidden")) {
        closeConfirmModal(false);
      } else if (!$("addStoreOverlay").classList.contains("hidden")) {
        hooks.closeAddModal();
      } else if (!$("drawerOverlay").classList.contains("hidden")) {
        closeDrawer();
      }
      return;
    }
    if (
      (e.ctrlKey || e.metaKey) &&
      !e.altKey &&
      e.key.toLowerCase() === "s" &&
      $("confirmOverlay").classList.contains("hidden") &&
      $("addStoreOverlay").classList.contains("hidden") &&
      !$("drawerOverlay").classList.contains("hidden") &&
      state.currentStore
    ) {
      e.preventDefault();
      (async () => {
        const basicDirty = isDrawerBasicDirty();
        const coordDirty = isDrawerCoordDirty();
        if (!basicDirty && !coordDirty) {
          showToast("변경된 내용이 없습니다.", "info");
          return;
        }
        if (basicDirty && coordDirty) {
          await saveDrawerAll();
        } else if (basicDirty) {
          await saveDrawerBasicInfo();
        } else {
          await saveDrawerCoord();
        }
      })();
      return;
    }
    if (
      e.altKey &&
      !e.ctrlKey &&
      !e.metaKey &&
      $("confirmOverlay").classList.contains("hidden") &&
      $("addStoreOverlay").classList.contains("hidden") &&
      !$("drawerOverlay").classList.contains("hidden")
    ) {
      if (e.key === "ArrowLeft") {
        e.preventDefault();
        navigateDrawer(-1);
      } else if (e.key === "ArrowRight") {
        e.preventDefault();
        navigateDrawer(1);
      }
    }
  });

  window.addEventListener("beforeunload", (e) => {
    if (isDrawerDirty() || hooks.isPolicyDirty() || hooks.isAddModalDirty()) {
      e.preventDefault();
      e.returnValue = "";
    }
  });

  $("drCopyIdBtn").addEventListener("click", () => {
    if (state.currentStore) copyToClipboard(state.currentStore.id, "매장 ID");
  });
  $("drCopyAddrBtn").addEventListener("click", () => {
    copyToClipboard($("drAddress").value.trim(), "주소");
  });

  bindCoordPaste($("drLat"), $("drLng"), updateDrawerDirtyUI);

  $("drSaveAllBtn").addEventListener("click", saveDrawerAll);
  $("drEditForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    await saveDrawerBasicInfo();
  });
  $("drResetBasicBtn").addEventListener("click", () => {
    if (!state.currentStore || !isDrawerBasicDirty()) return;
    fillDrawer(state.currentStore, { preserveCoord: isDrawerCoordDirty() });
    showToast("기본 정보 입력을 원래 값으로 되돌렸습니다.", "info");
  });
  $("drResetCoordBtn").addEventListener("click", () => {
    if (!state.currentStore || !isDrawerCoordDirty()) return;
    fillDrawer(state.currentStore, { preserveBasic: isDrawerBasicDirty() });
    showToast("좌표 입력을 원래 값으로 되돌렸습니다.", "info");
  });

  $("drDeleteRestoreBtn").addEventListener("click", async () => {
    if (!state.currentStore) return;
    const sid = state.currentStore.id;
    const storeName = state.currentStore.name;
    const isDelete = state.currentStore.status === "active";
    const isLocked = Boolean(state.currentStore.isManualLocked);
    if (isDelete) {
      const ok = await openConfirmModal({
        title: "사용처 삭제 확인",
        message: `'${storeName}' 사용처를 삭제 처리하시겠습니까?`,
        alertText: isLocked
          ? "수동편집 보호(🔒)가 설정된 매장입니다. 삭제 후에도 목록에서 복구할 수 있습니다."
          : "",
        alertVariant: "alert-warn",
        okText: "삭제 처리",
        okVariant: "btn-danger",
      });
      if (!ok || !isSameOpenDrawer(sid)) return;
    }
    const prevIdx = state.currentListIds.indexOf(sid);
    const basicDirty = isDrawerBasicDirty();
    const coordDirty = isDrawerCoordDirty();
    await withBusy($("drDeleteRestoreBtn"), isDelete ? "삭제 중..." : "복구 중...", async () => {
      try {
        const res = isDelete
          ? await api(`/api/stores/${encodeURIComponent(sid)}`, { method: "DELETE" })
          : await api(`/api/stores/${encodeURIComponent(sid)}/restore`, { method: "POST" });
        if (isSameOpenDrawer(sid)) {
          fillDrawer(res.store, { preserveBasic: basicDirty, preserveCoord: coordDirty });
        }
        showToast(
          res.store.status === "active"
            ? "사용처가 복구되었습니다."
            : "사용처가 삭제 처리되었습니다.",
          "success"
        );
        hooks.refreshStatus();
        const reloadedIds = await reloadActiveStoreList();
        if (
          isDelete &&
          state.activeTab === "failures" &&
          !basicDirty &&
          !coordDirty &&
          isSameOpenDrawer(sid)
        ) {
          maybeAutoAdvanceDrawer({ prevId: sid, prevIdx, reloadedIds });
        }
      } catch (err) {
        showToast(err.message, "error");
      }
    });
  });

  $("drCoordForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    await saveDrawerCoord();
  });

  $("drClearCoordBtn").addEventListener("click", async () => {
    if (!state.currentStore || !state.currentStore.isManualCoord) {
      showToast("수동 지정 좌표가 있는 매장에서만 해제할 수 있습니다.", "warn");
      return;
    }
    const targetStoreId = state.currentStore.id;
    const targetStoreName = state.currentStore.name;
    const ok = await openConfirmModal({
      title: "수동 좌표 해제 확인",
      message: `'${targetStoreName}'의 수동 지정 좌표를 해제하시겠습니까?`,
      alertText: "해제 후 위치 미확인 상태로 변경되며, 필요 시 재지오코딩을 실행해야 합니다.",
      alertVariant: "alert-warn",
      okText: "수동 좌표 해제",
      okVariant: "btn-danger",
    });
    if (!ok || !isSameOpenDrawer(targetStoreId)) return;
    const basicDirty = isDrawerBasicDirty();
    await withBusy(
      $("drClearCoordBtn"),
      "해제 중...",
      async () => {
        try {
          const res = await api(
            `/api/stores/${encodeURIComponent(targetStoreId)}/coordinates`,
            { method: "DELETE" }
          );
          if (isSameOpenDrawer(targetStoreId)) {
            $("drManualCoordKeepAlert").classList.add("hidden");
            fillDrawer(res.store, { preserveBasic: basicDirty });
          }
          showToast("수동 좌표가 해제되었습니다.", "info");
          hooks.refreshStatus();
          if (state.activeTab === "stores") hooks.loadStores();
          if (state.activeTab === "failures") hooks.loadFailures();
        } catch (err) {
          showToast(err.message, "error");
        }
      },
      { onFinally: syncClearCoordButton }
    );
  });

  $("drRegeocodeBtn").addEventListener("click", () => executeSingleRegeocode($("drRegeocodeBtn")));
  $("drQuickRegeocodeBtn").addEventListener("click", () =>
    executeSingleRegeocode($("drQuickRegeocodeBtn"))
  );
}
