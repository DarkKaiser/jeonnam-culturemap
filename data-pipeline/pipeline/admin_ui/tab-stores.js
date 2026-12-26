import { $, MAX_BATCH_REGEOCODE, hooks, state } from "./admin-state.js";
import { api, downloadFile, isAbortError, nextSignal } from "./admin-api.js";
import {
  bindCoordPaste,
  bindPaginationJump,
  bindShiftRangeSelect,
  esc,
  formatShortDate,
  openConfirmModal,
  showJobResultBanner,
  showToast,
  syncActiveRowHighlight,
  syncJobLockUI,
  syncUrlState,
  validateCardSelection,
  validateManualCoords,
  withBusy,
} from "./admin-ui.js";

function storeFilterQuery() {
  const params = new URLSearchParams();
  if ($("stQuery").value.trim()) params.set("q", $("stQuery").value.trim());
  if ($("stSigungu").value) params.set("sigungu", $("stSigungu").value);
  if ($("stCategory").value) params.set("category", $("stCategory").value);
  if ($("stCardType").value) params.set("cardType", $("stCardType").value);
  if ($("stStatus").value) params.set("status", $("stStatus").value);
  if ($("stGeocode").value) params.set("geocodeStatus", $("stGeocode").value);
  if ($("stManualLocked").value) params.set("manualLocked", $("stManualLocked").value);
  return params;
}

function renderActiveStoreFilterChips() {
  const chips = [];
  const q = $("stQuery").value.trim();
  if (q) chips.push({ label: `검색: ${q}`, clear: () => { $("stQuery").value = ""; } });
  if ($("stSigungu").value) {
    chips.push({
      label: `시·군: ${$("stSigungu").value}`,
      clear: () => { $("stSigungu").value = ""; },
    });
  }
  if ($("stCategory").value) {
    const txt = $("stCategory").selectedOptions[0]?.textContent || $("stCategory").value;
    chips.push({ label: `업종: ${txt}`, clear: () => { $("stCategory").value = ""; } });
  }
  if ($("stCardType").value) {
    const txt = $("stCardType").selectedOptions[0]?.textContent || $("stCardType").value;
    chips.push({ label: `카드사: ${txt}`, clear: () => { $("stCardType").value = ""; } });
  }
  if ($("stStatus").value && $("stStatus").value !== "active") {
    const txt = $("stStatus").selectedOptions[0]?.textContent || $("stStatus").value;
    chips.push({ label: `상태: ${txt}`, clear: () => { $("stStatus").value = "active"; } });
  }
  if ($("stGeocode").value) {
    const txt = $("stGeocode").selectedOptions[0]?.textContent || $("stGeocode").value;
    chips.push({ label: `위치: ${txt}`, clear: () => { $("stGeocode").value = ""; } });
  }
  if ($("stManualLocked").value) {
    const txt = $("stManualLocked").selectedOptions[0]?.textContent || $("stManualLocked").value;
    chips.push({ label: `보호: ${txt}`, clear: () => { $("stManualLocked").value = ""; } });
  }

  const wrap = $("stActiveFilters");
  if (!chips.length) {
    wrap.classList.add("hidden");
    wrap.innerHTML = "";
    return;
  }
  wrap.classList.remove("hidden");
  wrap.innerHTML = chips
    .map(
      (c, idx) =>
        `<span class="filter-chip">${esc(c.label)} <button type="button" data-fchip-idx="${idx}" aria-label="${esc(c.label)} 해제">×</button></span>`
    )
    .join("");
  wrap.querySelectorAll("button[data-fchip-idx]").forEach((btn) => {
    btn.addEventListener("click", () => {
      chips[Number(btn.dataset.fchipIdx)].clear();
      state.storesPage = 1;
      loadStores();
    });
  });
}

function updateStoreSortIndicators() {
  document.querySelectorAll("#tab-stores thead th.sortable").forEach((th) => {
    const key = th.dataset.sort;
    const ind = th.querySelector(".sort-ind");
    if (!ind) return;
    if (state.storesSortBy === key) {
      ind.textContent = state.storesSortDir === "desc" ? "▼" : "▲";
    } else {
      ind.textContent = "";
    }
  });
}

function updateStoreBulkUI() {
  const allChecks = Array.from(document.querySelectorAll(".st-chk"));
  const checked = allChecks.filter((c) => c.checked);
  const checkedCount = checked.length;
  const bar = $("stBulkBar");
  bar.classList.toggle("hidden", checkedCount === 0);
  $("stBulkCount").textContent = `현재 페이지 ${checkedCount}건 선택됨`;

  const activeSelected = checked.filter(
    (c) => c.closest("tr")?.dataset.status === "active"
  ).length;
  const deletedSelected = checked.filter(
    (c) => c.closest("tr")?.dataset.status === "deleted"
  ).length;
  const delBtn = $("stBulkDeleteBtn");
  const restoreBtn = $("stBulkRestoreBtn");
  if (delBtn && delBtn.dataset.busy !== "1") {
    delBtn.disabled = activeSelected === 0;
    delBtn.title = activeSelected === 0 ? "선택한 항목 중 등록(Active) 상태 매장이 없습니다." : "";
  }
  if (restoreBtn && restoreBtn.dataset.busy !== "1") {
    restoreBtn.disabled = deletedSelected === 0;
    restoreBtn.title =
      deletedSelected === 0 ? "선택한 항목 중 삭제(Deleted) 상태 매장이 없습니다." : "";
  }

  const catBtn = $("stBulkCategoryBtn");
  const hasCatVal = Boolean($("stBulkCategorySelect").value);
  if (catBtn && catBtn.dataset.busy !== "1") {
    catBtn.disabled = checkedCount === 0 || !hasCatVal;
    catBtn.title = !hasCatVal ? "변경할 대표 업종을 먼저 선택해 주세요." : "";
  }

  const cardBtn = $("stBulkCardBtn");
  const hasCardVal = Boolean($("stBulkCardSelect").value);
  if (cardBtn && cardBtn.dataset.busy !== "1") {
    cardBtn.disabled = checkedCount === 0 || !hasCardVal;
    cardBtn.title = !hasCardVal ? "변경할 지원 카드사를 먼저 선택해 주세요." : "";
  }

  const selectAll = $("stSelectAll");
  selectAll.checked = allChecks.length > 0 && checkedCount === allChecks.length;
  selectAll.indeterminate = checkedCount > 0 && checkedCount < allChecks.length;
  syncJobLockUI();
}

async function runStoreBulkAction(btn, action, value, confirmOpts = null) {
  const checkedEls = Array.from(document.querySelectorAll(".st-chk:checked"));
  if (!checkedEls.length) {
    showToast("일괄 처리할 매장을 먼저 선택해 주세요.", "warn");
    return;
  }

  let targetEls = checkedEls;
  let skippedReason = "";
  if (action === "delete") {
    targetEls = checkedEls.filter((c) => c.closest("tr")?.dataset.status === "active");
    skippedReason = "이미 삭제된 매장 제외";
  } else if (action === "restore") {
    targetEls = checkedEls.filter((c) => c.closest("tr")?.dataset.status === "deleted");
    skippedReason = "이미 등록된 매장 제외";
  }

  if (!targetEls.length) {
    showToast(
      action === "delete"
        ? "선택한 항목 중 삭제할 등록(Active) 매장이 없습니다."
        : "선택한 항목 중 복구할 삭제(Deleted) 매장이 없습니다.",
      "warn"
    );
    return;
  }

  const ids = targetEls.map((c) => c.value);
  const skippedCount = checkedEls.length - targetEls.length;
  const lockedCount = targetEls.filter((c) => c.closest("tr")?.dataset.locked === "1").length;

  if (confirmOpts) {
    const summaryItems = [
      {
        label: "실제 적용 대상",
        value: `${ids.length.toLocaleString()}건`,
        tone: confirmOpts.okVariant === "btn-danger" ? "danger" : "",
      },
    ];
    if (skippedCount > 0) {
      summaryItems.push({ label: skippedReason, value: `${skippedCount.toLocaleString()}건` });
    }
    if (lockedCount > 0) {
      summaryItems.push({
        label: "수동편집 보호(🔒) 포함",
        value: `${lockedCount.toLocaleString()}건`,
        tone: "warn",
      });
    }
    if (confirmOpts.targetLabel) {
      summaryItems.push({ label: "변경 값", value: confirmOpts.targetLabel });
    }
    const ok = await openConfirmModal({
      title: confirmOpts.title || "일괄 처리 확인",
      message: confirmOpts.message || `선택한 ${ids.length}개 사용처에 일괄 작업을 실행하시겠습니까?`,
      alertText:
        typeof confirmOpts.alertText === "function"
          ? confirmOpts.alertText({ count: ids.length, lockedCount, skippedCount })
          : confirmOpts.alertText || "",
      alertVariant: confirmOpts.alertVariant || "alert-warn",
      summaryItems,
      okText: confirmOpts.okText || "일괄 실행",
      okVariant: confirmOpts.okVariant || "btn-primary",
    });
    if (!ok) return;
  }

  await withBusy(
    btn,
    "처리 중...",
    async () => {
      try {
        const res = await api("/api/stores/bulk", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ storeIds: ids, action, value }),
        });
        if (res.failed > 0) {
          const msg = `일괄 처리 완료: 성공 ${res.succeeded}건 · 실패 ${res.failed}건`;
          showToast(msg, "warn");
          const failedItems = (res.failedItems || []).map((it) => ({
            storeId: it.storeId || "",
            name: it.storeId || "-",
            sigungu: "-",
            reasonLabel: "처리 실패",
            detail: it.reason || "알 수 없는 오류",
          }));
          showJobResultBanner(msg, "alert-warn", failedItems, {
            showRetry: false,
            showFailuresLink: false,
          });
        } else {
          const skipSuffix = skippedCount > 0 ? ` (${skippedReason} ${skippedCount}건)` : "";
          showToast(`${res.succeeded}건 일괄 처리가 완료되었습니다.${skipSuffix}`, "success");
        }
        await Promise.all([hooks.refreshStatus(), loadStores()]);
      } catch (e) {
        showToast(`일괄 처리 오류: ${e.message}`, "error");
      }
    },
    { onFinally: updateStoreBulkUI }
  );
}

export async function loadStores({ _retried = false } = {}) {
  const signal = nextSignal("stores");
  const tbody = $("storesTableBody");
  tbody.innerHTML = `<tr><td colspan="8" class="muted" style="text-align:center;">사용처 목록을 불러오는 중...</td></tr>`;
  $("stSelectAll").checked = false;
  $("stSelectAll").indeterminate = false;
  $("stBulkBar").classList.add("hidden");
  renderActiveStoreFilterChips();
  updateStoreSortIndicators();
  syncUrlState();
  try {
    const params = storeFilterQuery();
    if (state.storesSortBy) params.set("sortBy", state.storesSortBy);
    if (state.storesSortDir) params.set("sortDir", state.storesSortDir);
    params.set("page", String(state.storesPage));
    params.set("pageSize", $("stPageSize").value);
    const data = await api(`/api/stores?${params.toString()}`, { signal });
    state.storesTotalPages = data.totalPages || 1;
    if (!_retried && data.total > 0 && state.storesPage > state.storesTotalPages) {
      state.storesPage = state.storesTotalPages;
      return loadStores({ _retried: true });
    }
    $("stTotalLabel").textContent = `총 ${data.total.toLocaleString()}건`;
    $("stPageInput").value = String(data.page);
    $("stPageInput").max = String(state.storesTotalPages);
    $("stPageInfo").textContent = `/ ${state.storesTotalPages}`;
    $("stFirstBtn").disabled = data.page <= 1;
    $("stPrevBtn").disabled = data.page <= 1;
    $("stNextBtn").disabled = data.page >= state.storesTotalPages;
    $("stLastBtn").disabled = data.page >= state.storesTotalPages;

    if (!data.items.length) {
      if (state.activeTab === "stores") {
        state.currentListIds = [];
        hooks.updateDrawerNav();
      }
      tbody.innerHTML = `<tr><td colspan="8" class="muted" style="text-align:center;">검색 결과가 없습니다.</td></tr>`;
      updateStoreBulkUI();
      return [];
    }
    const listIds = data.items.map((s) => s.id);
    if (state.activeTab === "stores" && !$("drawerOverlay").classList.contains("hidden")) {
      state.currentListIds = listIds;
      hooks.updateDrawerNav();
    }
    tbody.innerHTML = data.items
      .map((s) => {
        const geoBadge =
          s.latitude != null
            ? s.isManualCoord
              ? `<span class="badge badge-info">수동좌표</span>`
              : `<span class="badge badge-success">확인</span>`
            : `<span class="badge badge-danger">미확인</span>`;
        const stBadge =
          s.status === "active"
            ? `<span class="badge badge-success">등록</span>`
            : `<span class="badge badge-neutral">삭제</span>`;
        const lockIcon = s.isManualLocked ? " 🔒" : "";
        const updatedShort = formatShortDate(s.lastUpdatedAt);
        const rawCatHtml =
          s.rawCategory && s.rawCategory !== s.categoryName
            ? `<div class="cell-sub" title="원본 업종: ${esc(s.rawCategory)}">${esc(s.rawCategory)}</div>`
            : "";
        const phoneHtml = s.phone
          ? `<div class="cell-sub" title="전화번호: ${esc(s.phone)}">☎ ${esc(s.phone)}</div>`
          : "";
        return `<tr class="clickable" data-store-id="${esc(s.id)}" data-status="${esc(s.status)}" data-locked="${s.isManualLocked ? "1" : "0"}">
          <td class="chk-cell"><input type="checkbox" class="st-chk" value="${esc(s.id)}"></td>
          <td>${esc(s.sigungu)}</td>
          <td><strong>${esc(s.name)}</strong>${lockIcon}</td>
          <td><div>${esc(s.categoryName)}</div>${rawCatHtml}</td>
          <td><span class="badge badge-info">${esc(s.cardLabel)}</span></td>
          <td><div class="cell-ellipsis" title="${esc(s.address)}">${esc(s.address)}</div>${phoneHtml}</td>
          <td>${geoBadge}</td>
          <td style="white-space:nowrap;">${stBadge} <span class="muted" style="font-size:11px;" title="${esc(s.lastUpdatedAt)}">${esc(updatedShort)}</span></td>
        </tr>`;
      })
      .join("");
    tbody.querySelectorAll("td.chk-cell").forEach((td) => {
      td.addEventListener("click", (e) => e.stopPropagation());
    });
    tbody.querySelectorAll("tr[data-store-id]").forEach((tr) => {
      tr.addEventListener("click", () => hooks.openStoreDrawer(tr.dataset.storeId, listIds));
    });
    bindShiftRangeSelect(tbody, ".st-chk", updateStoreBulkUI);
    updateStoreBulkUI();
    syncActiveRowHighlight();
    return listIds;
  } catch (e) {
    if (isAbortError(e)) return null;
    tbody.innerHTML = `<tr><td colspan="8" class="muted" style="text-align:center;">사용처 조회 실패: ${esc(e.message)}</td></tr>`;
    showToast(`사용처 조회 오류: ${e.message}`, "error");
    updateStoreBulkUI();
    return null;
  }
}

export function isAddModalDirty() {
  if ($("addStoreOverlay").classList.contains("hidden")) return false;
  return [
    "addName",
    "addRawCategory",
    "addAddress",
    "addPhone",
    "addBizNo",
    "addLat",
    "addLng",
  ].some((id) => $(id).value.trim() !== "");
}

export function closeAddModal({ force = false } = {}) {
  if (!force && isAddModalDirty()) {
    if (!confirm("입력 중인 사용처 정보가 있습니다. 창을 닫으시겠습니까?")) return;
  }
  $("addStoreOverlay").classList.add("hidden");
}

export function initStoresTab() {
  hooks.loadStores = loadStores;
  hooks.isAddModalDirty = isAddModalDirty;
  hooks.closeAddModal = closeAddModal;

  document.querySelectorAll("#tab-stores thead th.sortable").forEach((th) => {
    th.addEventListener("click", () => {
      const key = th.dataset.sort;
      if (state.storesSortBy !== key) {
        state.storesSortBy = key;
        state.storesSortDir = key === "updatedAt" ? "desc" : "asc";
      } else if (state.storesSortDir === "asc") {
        state.storesSortDir = "desc";
      } else {
        state.storesSortBy = "";
        state.storesSortDir = "";
      }
      state.storesPage = 1;
      loadStores();
    });
  });

  $("stSelectAll").addEventListener("change", () => {
    document.querySelectorAll(".st-chk").forEach((c) => {
      c.checked = $("stSelectAll").checked;
    });
    updateStoreBulkUI();
  });
  $("stBulkClearBtn").addEventListener("click", () => {
    document.querySelectorAll(".st-chk").forEach((c) => {
      c.checked = false;
    });
    updateStoreBulkUI();
  });
  $("stBulkCategorySelect").addEventListener("change", updateStoreBulkUI);
  $("stBulkCardSelect").addEventListener("change", updateStoreBulkUI);

  $("stBulkDeleteBtn").addEventListener("click", () =>
    runStoreBulkAction($("stBulkDeleteBtn"), "delete", null, {
      title: "사용처 일괄 삭제 확인",
      message:
        "선택한 등록(Active) 사용처를 삭제 처리합니다. 삭제된 매장은 다음 번들 배포 시 앱에서 제외됩니다.",
      alertText: ({ lockedCount }) =>
        lockedCount > 0
          ? `수동편집 보호(🔒) 매장 ${lockedCount}건이 포함되어 있습니다. 일괄 삭제 시 해당 매장도 삭제 상태로 변경됩니다.`
          : "",
      alertVariant: "alert-error",
      okText: "일괄 삭제 실행",
      okVariant: "btn-danger",
    })
  );
  $("stBulkRestoreBtn").addEventListener("click", () =>
    runStoreBulkAction($("stBulkRestoreBtn"), "restore", null, {
      title: "사용처 일괄 복구 확인",
      message: "선택한 삭제(Deleted) 사용처를 등록(Active) 상태로 복구합니다.",
      okText: "일괄 복구 실행",
      okVariant: "btn-accent",
    })
  );
  $("stBulkLockBtn").addEventListener("click", () =>
    runStoreBulkAction($("stBulkLockBtn"), "set_lock", true, null)
  );
  $("stBulkUnlockBtn").addEventListener("click", () =>
    runStoreBulkAction($("stBulkUnlockBtn"), "set_lock", false, {
      title: "수동편집 보호 일괄 해제 확인",
      message: "선택한 사용처의 수동편집 보호를 해제합니다.",
      alertText:
        "수동편집 보호를 끄면 이후 시·군청 엑셀 동기화 업로드 시 수작업으로 수정한 정보가 덮어씌워지거나 삭제될 수 있습니다.",
      alertVariant: "alert-warn",
      okText: "수동보호 해제",
      okVariant: "btn-danger",
    })
  );
  $("stBulkRegeocodeBtn").addEventListener("click", async () => {
    if (state.jobRunning) {
      showToast("이미 다른 작업이 실행 중입니다.", "warn");
      return;
    }
    const ids = Array.from(document.querySelectorAll(".st-chk:checked")).map((c) => c.value);
    if (!ids.length) {
      showToast("재지오코딩할 매장을 먼저 선택해 주세요.", "warn");
      return;
    }
    const effCount = Math.min(ids.length, MAX_BATCH_REGEOCODE);
    const ok = await openConfirmModal({
      title: "선택 사용처 일괄 재지오코딩 확인",
      message: "선택한 매장의 주소를 카카오 API로 다시 조회해 좌표를 갱신합니다.",
      alertText:
        ids.length > MAX_BATCH_REGEOCODE
          ? `일괄 재지오코딩은 1회 최대 ${MAX_BATCH_REGEOCODE}건까지 실행됩니다. 선택 ${ids.length}건 중 상위 ${effCount}건만 처리됩니다.`
          : "수동 지정 좌표가 있는 매장이 포함된 경우 자동 지오코딩 결과로 교체됩니다.",
      alertVariant: "alert-warn",
      summaryItems: [
        { label: "선택 매장", value: `${ids.length.toLocaleString()}건` },
        { label: "실제 실행 건수", value: `${effCount.toLocaleString()}건` },
      ],
      okText: `${effCount}건 재지오코딩 시작`,
      okVariant: "btn-primary",
    });
    if (!ok) return;
    await withBusy(
      $("stBulkRegeocodeBtn"),
      "요청 중...",
      async () => {
        try {
          const res = await api("/api/geocode-failures/retry", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ storeIds: ids }),
          });
          hooks.trackStartedJob(res.job);
          showToast(`${effCount}건 일괄 재지오코딩을 시작했습니다.`, "info");
          await hooks.refreshStatus();
          hooks.scheduleStatusPoll();
        } catch (e) {
          showToast(e.message, "error");
        }
      },
      { onFinally: updateStoreBulkUI }
    );
  });
  $("stBulkCategoryBtn").addEventListener("click", () => {
    const catCode = $("stBulkCategorySelect").value;
    if (!catCode) {
      showToast("변경할 대표 업종을 먼저 선택해 주세요.", "warn");
      return;
    }
    const catLabel = $("stBulkCategorySelect").selectedOptions[0]?.textContent || catCode;
    runStoreBulkAction($("stBulkCategoryBtn"), "set_category", catCode, {
      title: "대표 업종 일괄 변경 확인",
      message: `선택한 사용처의 대표 업종을 '${catLabel}'(으)로 일괄 변경합니다.`,
      targetLabel: catLabel,
      okText: "업종 일괄 변경",
      okVariant: "btn-primary",
    });
  });
  $("stBulkCardBtn").addEventListener("click", () => {
    const cardCode = $("stBulkCardSelect").value;
    if (!cardCode) {
      showToast("변경할 지원 카드사를 먼저 선택해 주세요.", "warn");
      return;
    }
    const cardLabel = $("stBulkCardSelect").selectedOptions[0]?.textContent || cardCode;
    runStoreBulkAction($("stBulkCardBtn"), "set_cards", cardCode, {
      title: "지원 카드사 일괄 변경 확인",
      message: `선택한 사용처의 지원 카드사를 '${cardLabel}'(으)로 일괄 변경합니다.`,
      targetLabel: cardLabel,
      okText: "카드사 일괄 변경",
      okVariant: "btn-primary",
    });
  });

  $("stSearchBtn").addEventListener("click", () => {
    state.storesPage = 1;
    loadStores();
  });
  $("stQuery").addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      state.storesPage = 1;
      loadStores();
    }
  });
  ["stSigungu", "stCategory", "stCardType", "stStatus", "stGeocode", "stManualLocked"].forEach(
    (id) => {
      $(id).addEventListener("change", () => {
        state.storesPage = 1;
        loadStores();
      });
    }
  );
  $("stResetBtn").addEventListener("click", () => {
    ["stQuery", "stSigungu", "stCategory", "stCardType", "stGeocode", "stManualLocked"].forEach(
      (id) => {
        $(id).value = "";
      }
    );
    $("stStatus").value = "active";
    state.storesSortBy = "";
    state.storesSortDir = "";
    state.storesPage = 1;
    loadStores();
  });
  $("stPrevBtn").addEventListener("click", () => {
    if (state.storesPage > 1) {
      state.storesPage--;
      loadStores();
    }
  });
  $("stNextBtn").addEventListener("click", () => {
    if (state.storesPage < state.storesTotalPages) {
      state.storesPage++;
      loadStores();
    }
  });
  $("stPageSize").addEventListener("change", () => {
    state.storesPage = 1;
    loadStores();
  });
  bindPaginationJump({
    firstBtnId: "stFirstBtn",
    lastBtnId: "stLastBtn",
    inputId: "stPageInput",
    getPage: () => state.storesPage,
    getTotalPages: () => state.storesTotalPages,
    setPage: (p) => {
      state.storesPage = p;
    },
    onLoad: loadStores,
  });

  $("exportCsvBtn").addEventListener("click", () => {
    const p = storeFilterQuery();
    p.set("format", "csv");
    downloadFile(
      `/api/stores/export?${p.toString()}`,
      $("exportCsvBtn"),
      "jeonnam_culture_stores.csv",
      { withBusy, showToast }
    );
  });
  $("exportXlsxBtn").addEventListener("click", () => {
    const p = storeFilterQuery();
    p.set("format", "xlsx");
    downloadFile(
      `/api/stores/export?${p.toString()}`,
      $("exportXlsxBtn"),
      "jeonnam_culture_stores.xlsx",
      { withBusy, showToast }
    );
  });

  $("openAddStoreBtn").addEventListener("click", () => {
    $("addStoreOverlay").classList.remove("hidden");
    $("addName").focus();
  });
  $("closeAddModalBtn").addEventListener("click", () => closeAddModal());
  $("addStoreOverlay").addEventListener("click", (e) => {
    if (e.target === $("addStoreOverlay")) closeAddModal();
  });
  bindCoordPaste($("addLat"), $("addLng"));

  $("addStoreForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    if (!validateCardSelection($("addGj").checked, $("addNh").checked)) return;
    const coordCheck = validateManualCoords($("addLat").value, $("addLng").value, {
      allowEmpty: true,
    });
    if (!coordCheck.ok) return;
    const submitBtn = $("addStoreForm").querySelector('button[type="submit"]');
    await withBusy(submitBtn, "등록 중...", async () => {
      try {
        const payload = {
          name: $("addName").value.trim(),
          sigungu: $("addSigungu").value,
          category: $("addCategory").value,
          rawCategory: $("addRawCategory").value.trim(),
          address: $("addAddress").value.trim(),
          phone: $("addPhone").value.trim(),
          businessNo: $("addBizNo").value.trim(),
          latitude: coordCheck.lat,
          longitude: coordCheck.lng,
          supportGwangju: $("addGj").checked,
          supportNh: $("addNh").checked,
          isManualLocked: $("addLocked").checked,
        };
        const createdRes = await api("/api/stores", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload),
        });
        const createdStore = createdRes.store;
        $("addStoreForm").reset();
        $("addGj").checked = true;
        $("addNh").checked = true;
        $("addLocked").checked = true;
        closeAddModal({ force: true });
        await Promise.all([hooks.refreshStatus(), loadStores()]);
        if (createdStore && createdStore.latitude == null) {
          showToast(
            "사용처가 등록되었으나 자동 지오코딩에 실패했습니다. 드로어에서 주소·좌표를 보정해 주세요.",
            "warn"
          );
          hooks.openStoreDrawer(createdStore.id, [createdStore.id]);
        } else {
          showToast("사용처가 등록되었습니다. (위치 좌표 확인 완료)", "success");
        }
      } catch (err) {
        showToast(err.message, "error");
      }
    });
  });
}
