import { $, MAX_BATCH_REGEOCODE, hooks, state } from "./admin-state.js";
import { api, downloadFile, isAbortError, nextSignal } from "./admin-api.js";
import {
  bindPaginationJump,
  bindShiftRangeSelect,
  esc,
  openConfirmModal,
  showJobResultBanner,
  showToast,
  syncActiveRowHighlight,
  syncJobLockUI,
  syncUrlState,
  withBusy,
} from "./admin-ui.js";

function updateFailureSelectionUI() {
  const allChecks = Array.from(document.querySelectorAll(".fl-chk"));
  const checkedCount = allChecks.filter((c) => c.checked).length;
  const btn = $("batchRegeocodeBtn");
  if (btn && btn.dataset.busy !== "1") {
    btn.textContent =
      checkedCount > 0 ? `선택 ${checkedCount}건 일괄 재시도` : "선택 항목 일괄 재시도 (0건)";
    btn.disabled = checkedCount === 0 || state.jobRunning;
  }

  const delBtn = $("batchDeleteFailuresBtn");
  if (delBtn && delBtn.dataset.busy !== "1") {
    delBtn.textContent =
      checkedCount > 0 ? `선택 ${checkedCount}건 일괄 삭제` : "선택 일괄 삭제 (0건)";
    delBtn.disabled = checkedCount === 0;
  }

  const selectAll = $("flSelectAll");
  selectAll.checked = allChecks.length > 0 && checkedCount === allChecks.length;
  selectAll.indeterminate = checkedCount > 0 && checkedCount < allChecks.length;

  const notice = $("flSelectionNotice");
  if (checkedCount > MAX_BATCH_REGEOCODE) {
    notice.textContent = `일괄 재지오코딩은 1회 최대 ${MAX_BATCH_REGEOCODE}건까지 처리됩니다. 현재 ${checkedCount}건 선택되어 상위 ${MAX_BATCH_REGEOCODE}건만 실행됩니다.`;
    notice.classList.remove("hidden");
  } else {
    notice.classList.add("hidden");
  }
  syncJobLockUI();
}

function failureFilterQuery() {
  const p = new URLSearchParams();
  if (state.failureReasonFilter) p.set("reasonCode", state.failureReasonFilter);
  if ($("flSigungu").value) p.set("sigungu", $("flSigungu").value);
  if ($("flQuery").value.trim()) p.set("q", $("flQuery").value.trim());
  return p;
}

export async function loadFailures({ _retried = false } = {}) {
  const signal = nextSignal("failures");
  const tbody = $("failuresTableBody");
  tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">지오코딩 실패 목록을 불러오는 중...</td></tr>`;
  $("flSelectAll").checked = false;
  $("flSelectAll").indeterminate = false;
  syncUrlState();
  try {
    const p = failureFilterQuery();
    p.set("page", String(state.failuresPage));
    const data = await api(`/api/geocode-failures?${p.toString()}`, { signal });
    state.failuresTotalPages = data.totalPages || 1;
    if (!_retried && data.total > 0 && state.failuresPage > state.failuresTotalPages) {
      state.failuresPage = state.failuresTotalPages;
      return loadFailures({ _retried: true });
    }
    $("flPageInput").value = String(data.page);
    $("flPageInput").max = String(state.failuresTotalPages);
    $("flPageInfo").textContent = `/ ${state.failuresTotalPages} (총 ${data.total.toLocaleString()}건)`;
    $("flFirstBtn").disabled = data.page <= 1;
    $("flPrevBtn").disabled = data.page <= 1;
    $("flNextBtn").disabled = data.page >= state.failuresTotalPages;
    $("flLastBtn").disabled = data.page >= state.failuresTotalPages;

    const chips = $("failureReasonChips");
    chips.innerHTML =
      `<button class="btn btn-sm ${!state.failureReasonFilter ? "btn-primary" : ""}" data-rc="">전체</button>` +
      data.reasonSummary
        .map(
          (r) =>
            `<button class="btn btn-sm ${state.failureReasonFilter === r.code ? "btn-primary" : ""}" data-rc="${esc(r.code)}">${esc(r.label)} (${r.count})</button>`
        )
        .join("");
    chips.querySelectorAll("button[data-rc]").forEach((b) => {
      b.addEventListener("click", () => {
        state.failureReasonFilter = b.dataset.rc;
        state.failuresPage = 1;
        loadFailures();
      });
    });

    if (!data.items.length) {
      if (state.activeTab === "failures") {
        state.currentListIds = [];
        hooks.updateDrawerNav();
      }
      tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">지오코딩 실패 항목이 없습니다.</td></tr>`;
      updateFailureSelectionUI();
      return [];
    }
    const listIds = data.items.map((f) => f.storeId);
    if (state.activeTab === "failures" && !$("drawerOverlay").classList.contains("hidden")) {
      state.currentListIds = listIds;
      hooks.updateDrawerNav();
    }
    tbody.innerHTML = data.items
      .map((f) => {
        const allQueries = (f.attemptedQueries || []).join(" / ");
        const displayQueries = (f.attemptedQueries || []).slice(0, 2).join(" / ");
        const extraQueryCount = Math.max(0, (f.attemptedQueries || []).length - 2);
        const querySummary =
          extraQueryCount > 0 ? `${displayQueries} (+${extraQueryCount})` : displayQueries;
        const lockIcon = f.isManualLocked ? " 🔒" : "";
        const reasonDetailHtml = f.reasonDetail
          ? `<div class="muted cell-ellipsis" style="font-size:11px; max-width:220px;" title="${esc(f.reasonDetail)}">${esc(f.reasonDetail)}</div>`
          : "";
        return `<tr class="clickable" data-store-id="${esc(f.storeId)}" data-locked="${f.isManualLocked ? "1" : "0"}">
          <td class="chk-cell"><input type="checkbox" class="fl-chk" value="${esc(f.storeId)}"></td>
          <td>${esc(f.sigungu)}</td>
          <td><strong>${esc(f.name)}</strong>${lockIcon}</td>
          <td class="cell-ellipsis" title="${esc(f.address)}">${esc(f.address)}</td>
          <td><span class="badge badge-danger" title="${esc(f.reasonDetail || f.reasonLabel)}">${esc(f.reasonLabel)}</span>${reasonDetailHtml}</td>
          <td class="muted cell-ellipsis" title="${esc(allQueries || "-")}">${esc(querySummary || "-")}</td>
        </tr>`;
      })
      .join("");
    tbody.querySelectorAll("td.chk-cell").forEach((td) => {
      td.addEventListener("click", (e) => e.stopPropagation());
    });
    tbody.querySelectorAll("tr[data-store-id]").forEach((tr) => {
      tr.addEventListener("click", () => hooks.openStoreDrawer(tr.dataset.storeId, listIds));
    });
    bindShiftRangeSelect(tbody, ".fl-chk", updateFailureSelectionUI);
    updateFailureSelectionUI();
    syncActiveRowHighlight();
    return listIds;
  } catch (e) {
    if (isAbortError(e)) return null;
    tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">실패 목록 조회 오류: ${esc(e.message)}</td></tr>`;
    showToast(`지오코딩 실패 조회 오류: ${e.message}`, "error");
    updateFailureSelectionUI();
    return null;
  }
}

export function initFailuresTab() {
  hooks.loadFailures = loadFailures;

  $("flSelectAll").addEventListener("change", () => {
    document.querySelectorAll(".fl-chk").forEach((c) => {
      c.checked = $("flSelectAll").checked;
    });
    updateFailureSelectionUI();
  });
  $("flSearchBtn").addEventListener("click", () => {
    state.failuresPage = 1;
    loadFailures();
  });
  $("flResetBtn").addEventListener("click", () => {
    $("flQuery").value = "";
    $("flSigungu").value = "";
    state.failureReasonFilter = "";
    state.failuresPage = 1;
    loadFailures();
  });
  $("flQuery").addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      state.failuresPage = 1;
      loadFailures();
    }
  });
  $("flSigungu").addEventListener("change", () => {
    state.failuresPage = 1;
    loadFailures();
  });

  $("flExportCsvBtn").addEventListener("click", () => {
    const p = failureFilterQuery();
    p.set("format", "csv");
    downloadFile(
      `/api/geocode-failures/export?${p.toString()}`,
      $("flExportCsvBtn"),
      "jeonnam_culture_geocode_failures.csv",
      { withBusy, showToast }
    );
  });
  $("flExportXlsxBtn").addEventListener("click", () => {
    const p = failureFilterQuery();
    p.set("format", "xlsx");
    downloadFile(
      `/api/geocode-failures/export?${p.toString()}`,
      $("flExportXlsxBtn"),
      "jeonnam_culture_geocode_failures.xlsx",
      { withBusy, showToast }
    );
  });

  $("refreshFailuresBtn").addEventListener("click", loadFailures);
  $("flPrevBtn").addEventListener("click", () => {
    if (state.failuresPage > 1) {
      state.failuresPage--;
      loadFailures();
    }
  });
  $("flNextBtn").addEventListener("click", () => {
    if (state.failuresPage < state.failuresTotalPages) {
      state.failuresPage++;
      loadFailures();
    }
  });
  bindPaginationJump({
    firstBtnId: "flFirstBtn",
    lastBtnId: "flLastBtn",
    inputId: "flPageInput",
    getPage: () => state.failuresPage,
    getTotalPages: () => state.failuresTotalPages,
    setPage: (p) => {
      state.failuresPage = p;
    },
    onLoad: loadFailures,
  });

  $("batchRegeocodeBtn").addEventListener("click", async () => {
    if (state.jobRunning) {
      showToast("이미 다른 작업이 실행 중입니다.", "warn");
      return;
    }
    const ids = Array.from(document.querySelectorAll(".fl-chk:checked")).map((c) => c.value);
    if (!ids.length) {
      showToast("재시도할 매장을 먼저 선택하세요.", "warn");
      return;
    }
    const effCount = Math.min(ids.length, MAX_BATCH_REGEOCODE);
    await withBusy(
      $("batchRegeocodeBtn"),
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
      { onFinally: updateFailureSelectionUI }
    );
  });

  $("batchDeleteFailuresBtn").addEventListener("click", async () => {
    const checkedEls = Array.from(document.querySelectorAll(".fl-chk:checked"));
    const ids = checkedEls.map((c) => c.value);
    if (!ids.length) {
      showToast("삭제할 매장을 먼저 선택하세요.", "warn");
      return;
    }
    const lockedCount = checkedEls.filter((c) => c.closest("tr")?.dataset.locked === "1").length;
    const summaryItems = [
      { label: "일괄 삭제 대상", value: `${ids.length.toLocaleString()}곳`, tone: "danger" },
    ];
    if (lockedCount > 0) {
      summaryItems.push({
        label: "수동편집 보호(🔒) 포함",
        value: `${lockedCount.toLocaleString()}건`,
        tone: "warn",
      });
    }
    const ok = await openConfirmModal({
      title: "지오코딩 실패 매장 일괄 삭제 확인",
      message: `선택한 ${ids.length.toLocaleString()}개 매장을 삭제(Deleted) 상태로 변경합니다.\n삭제된 매장은 다음 번들 배포 시 앱에서 제외되며, 필요 시 [사용처 관리 > 삭제] 필터에서 복구할 수 있습니다.`,
      alertText:
        lockedCount > 0
          ? `수동편집 보호(🔒) 매장 ${lockedCount}건이 포함되어 있습니다. 일괄 삭제 시 해당 매장도 삭제 상태로 변경됩니다.`
          : "폐업·관외·오타 매장을 일괄 정리할 때 사용하세요.",
      alertVariant: "alert-error",
      summaryItems,
      okText: `${ids.length}건 일괄 삭제`,
      okVariant: "btn-danger",
    });
    if (!ok) return;

    await withBusy(
      $("batchDeleteFailuresBtn"),
      "삭제 중...",
      async () => {
        try {
          const res = await api("/api/stores/bulk", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ storeIds: ids, action: "delete", value: null }),
          });
          if (res.failed > 0) {
            const msg = `일괄 삭제 완료: 성공 ${res.succeeded}건 · 실패 ${res.failed}건`;
            showToast(msg, "warn");
            const failedItems = (res.failedItems || []).map((it) => ({
              storeId: it.storeId || "",
              name: it.storeId || "-",
              sigungu: "-",
              reasonLabel: "삭제 실패",
              detail: it.reason || "알 수 없는 오류",
            }));
            showJobResultBanner(msg, "alert-warn", failedItems, {
              showRetry: false,
              showFailuresLink: false,
            });
          } else {
            showToast(`지오코딩 실패 매장 ${res.succeeded}건이 일괄 삭제되었습니다.`, "success");
          }
          await Promise.all([hooks.refreshStatus(), loadFailures()]);
        } catch (e) {
          showToast(`일괄 삭제 오류: ${e.message}`, "error");
        }
      },
      { onFinally: updateFailureSelectionUI }
    );
  });
}
