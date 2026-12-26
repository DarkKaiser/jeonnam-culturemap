import { $, MAX_BATCH_REGEOCODE, VALID_TABS, hooks, state } from "./admin-state.js";
import { api } from "./admin-api.js";

export function showToast(msg, variant = "info") {
  const el = $("toast");
  el.textContent = msg;
  el.className = `toast toast-${variant}`;
  clearTimeout(el._t);
  const duration = variant === "error" ? 6000 : 3500;
  el._t = setTimeout(() => el.classList.add("hidden"), duration);
}

export function esc(str) {
  return String(str ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

export function escapeRegExp(str) {
  return String(str).replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

export function formatCardLabel(cardTypes, cardLabel) {
  if (cardLabel) return cardLabel;
  const set = new Set(cardTypes || []);
  const hasGj = set.has("GWANGJU_BANK");
  const hasNh = set.has("NH_CARD");
  if (hasGj && hasNh) return "공통(광주·농협)";
  if (hasGj) return "광주은행";
  if (hasNh) return "농협카드";
  return "-";
}

export function formatShortDate(isoStr) {
  if (!isoStr) return "";
  const s = String(isoStr);
  return s.length >= 16 ? `${s.slice(5, 10)} ${s.slice(11, 16)}` : s;
}

/**
 * 중복 클릭 방지 래퍼.
 * onFinally 콜백을 전달하면 prevDisabled 강제 복원 대신 도메인 최신 상태에 맞게 버튼을 동기화한다.
 */
export async function withBusy(btn, busyText, fn, { onFinally } = {}) {
  if (!btn) return fn();
  if (btn.dataset.busy === "1") return;
  const prevText = btn.textContent;
  const prevDisabled = btn.disabled;
  btn.dataset.busy = "1";
  btn.disabled = true;
  if (busyText) btn.textContent = busyText;
  try {
    return await fn();
  } finally {
    btn.dataset.busy = "0";
    if (busyText && btn.textContent === busyText) {
      btn.textContent = prevText;
    }
    if (typeof onFinally === "function") {
      onFinally();
    } else {
      btn.disabled = prevDisabled;
    }
    syncJobLockUI();
  }
}

export async function copyToClipboard(text, label) {
  const value = String(text || "").trim();
  if (!value) {
    showToast(`복사할 ${label} 값이 없습니다.`, "warn");
    return;
  }
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      await navigator.clipboard.writeText(value);
    } else {
      const ta = document.createElement("textarea");
      ta.value = value;
      ta.style.position = "fixed";
      ta.style.opacity = "0";
      document.body.appendChild(ta);
      ta.select();
      document.execCommand("copy");
      document.body.removeChild(ta);
    }
    const isMultilineOrLong = value.includes("\n") || value.length > 80;
    showToast(
      isMultilineOrLong ? `${label} 복사되었습니다.` : `${label} 복사됨: ${value}`,
      "success"
    );
  } catch (_) {
    showToast(`${label} 복사에 실패했습니다.`, "error");
  }
}

let confirmResolver = null;

export function closeConfirmModal(accepted) {
  $("confirmOverlay").classList.add("hidden");
  const resolve = confirmResolver;
  confirmResolver = null;
  if (resolve) resolve(Boolean(accepted));
}

export function openConfirmModal({
  title = "작업 확인",
  message = "",
  alertText = "",
  alertVariant = "alert-warn",
  summaryItems = [],
  okText = "확인",
  okVariant = "btn-primary",
} = {}) {
  if (confirmResolver) closeConfirmModal(false);
  $("confirmTitle").textContent = title;
  $("confirmMessage").textContent = message;

  const alertBox = $("confirmAlertBox");
  if (alertText) {
    alertBox.className = `alert ${alertVariant}`;
    alertBox.textContent = alertText;
    alertBox.classList.remove("hidden");
  } else {
    alertBox.classList.add("hidden");
  }

  const grid = $("confirmSummaryGrid");
  if (Array.isArray(summaryItems) && summaryItems.length > 0) {
    grid.innerHTML = summaryItems
      .map((it) => {
        const valCls = it.tone ? `confirm-summary-val is-${it.tone}` : "confirm-summary-val";
        return `<div class="confirm-summary-item">
          <div class="confirm-summary-label">${esc(it.label)}</div>
          <div class="${valCls}">${esc(it.value)}</div>
        </div>`;
      })
      .join("");
    grid.classList.remove("hidden");
  } else {
    grid.innerHTML = "";
    grid.classList.add("hidden");
  }

  const okBtn = $("confirmOkBtn");
  okBtn.textContent = okText;
  okBtn.className = `btn ${okVariant}`;
  $("confirmOverlay").classList.remove("hidden");
  okBtn.focus();

  return new Promise((resolve) => {
    confirmResolver = resolve;
  });
}

export function bindCoordPaste(latInput, lngInput, onParsed) {
  if (!latInput || !lngInput) return;
  latInput.addEventListener("paste", (e) => {
    const text = (e.clipboardData || window.clipboardData)?.getData("text") || "";
    const m = text.trim().match(/^(-?\d+(?:\.\d+)?)\s*[,/\s]+\s*(-?\d+(?:\.\d+)?)$/);
    if (!m) return;
    e.preventDefault();
    latInput.value = m[1];
    lngInput.value = m[2];
    if (typeof onParsed === "function") onParsed();
    showToast(`위도(${m[1]})와 경도(${m[2]})가 자동으로 분리 입력되었습니다.`, "info");
  });
}

export function validateManualCoords(rawLat, rawLng, { allowEmpty = false } = {}) {
  const latStr = String(rawLat || "").trim();
  const lngStr = String(rawLng || "").trim();
  if (!latStr && !lngStr) {
    if (allowEmpty) return { ok: true, lat: null, lng: null };
    showToast("위도와 경도를 모두 입력해 주세요.", "warn");
    return { ok: false };
  }
  if (!latStr || !lngStr) {
    showToast("수동 좌표는 위도와 경도를 모두 입력하거나 모두 비워 주세요.", "warn");
    return { ok: false };
  }
  const lat = Number(latStr);
  const lng = Number(lngStr);
  if (
    !Number.isFinite(lat) ||
    !Number.isFinite(lng) ||
    lat < -90 ||
    lat > 90 ||
    lng < -180 ||
    lng > 180
  ) {
    showToast("유효한 위도/경도 숫자를 입력해 주세요.", "warn");
    return { ok: false };
  }
  if (lat < 33.0 || lat > 39.0 || lng < 124.0 || lng > 132.0) {
    if (
      !confirm(`입력한 좌표(${lat}, ${lng})가 대한민국 영역을 벗어납니다. 그래도 저장하시겠습니까?`)
    ) {
      return { ok: false };
    }
  }
  return { ok: true, lat, lng };
}

export function validateCardSelection(gjChecked, nhChecked) {
  if (!gjChecked && !nhChecked) {
    showToast("최소 1개 이상의 지원 카드사(광주은행 또는 농협카드)를 선택해 주세요.", "warn");
    return false;
  }
  return true;
}

export function syncActiveRowHighlight({ scrollIntoView = false } = {}) {
  const targetId = state.activeStoreId;
  document
    .querySelectorAll(
      "#storesTableBody tr[data-store-id], #failuresTableBody tr[data-store-id], #runChangesBody tr[data-store-id], #jobFailListBody tr[data-store-id]"
    )
    .forEach((tr) => {
      const isActive = Boolean(targetId) && tr.dataset.storeId === targetId;
      tr.classList.toggle("row-active", isActive);
      if (isActive && scrollIntoView) {
        tr.scrollIntoView({ block: "nearest" });
      }
    });
}

export function showJobResultBanner(
  message,
  variant,
  failedItems = [],
  { showRetry = true, showFailuresLink = false, truncatedNote = "" } = {}
) {
  const banner = $("jobResultBanner");
  banner.className = `job-result-banner alert ${variant || "alert-info"}`;
  $("jobResultText").textContent = message;
  state.lastJobFailedItems = Array.isArray(failedItems) ? failedItems : [];

  const hasFailList = state.lastJobFailedItems.length > 0;
  const toggleBtn = $("toggleJobFailBtn");
  const retryBtn = $("retryJobFailBtn");
  const goFailuresBtn = $("goFailuresTabBtn");
  const listWrap = $("jobFailListWrap");
  const truncNoteEl = $("jobFailTruncatedNote");

  toggleBtn.classList.toggle("hidden", !hasFailList);
  retryBtn.classList.toggle("hidden", !(hasFailList && showRetry));
  goFailuresBtn.classList.toggle("hidden", !showFailuresLink);
  listWrap.classList.add("hidden");

  if (truncatedNote) {
    truncNoteEl.textContent = truncatedNote;
    truncNoteEl.classList.remove("hidden");
  } else {
    truncNoteEl.textContent = "";
    truncNoteEl.classList.add("hidden");
  }

  if (hasFailList) {
    toggleBtn.textContent = `실패 ${state.lastJobFailedItems.length}건 보기`;
    retryBtn.textContent = `실패 ${state.lastJobFailedItems.length}건 재시도`;
    const failIds = state.lastJobFailedItems.map((it) => it.storeId).filter(Boolean);
    $("jobFailListBody").innerHTML = state.lastJobFailedItems
      .map((it) => {
        const hasStore = Boolean(it.storeId);
        return `<tr class="${hasStore ? "clickable" : ""}" data-store-id="${esc(it.storeId || "")}">
          <td>${esc(it.sigungu || "-")}</td>
          <td><strong>${esc(it.name || it.storeId || "-")}</strong></td>
          <td><span class="badge badge-danger">${esc(it.reasonLabel || it.reasonCode || "실패")}</span></td>
          <td class="muted cell-ellipsis" title="${esc(it.detail || it.reason || "")}">${esc(it.detail || it.reason || "-")}</td>
        </tr>`;
      })
      .join("");
    $("jobFailListBody")
      .querySelectorAll("tr[data-store-id]")
      .forEach((tr) => {
        if (!tr.dataset.storeId) return;
        tr.addEventListener("click", () => {
          hooks.openStoreDrawer(tr.dataset.storeId, failIds);
        });
      });
    syncActiveRowHighlight();
  }
  banner.classList.remove("hidden");
  syncJobLockUI();
}

export function bindShiftRangeSelect(containerEl, selector, onChanged) {
  if (!containerEl) return;
  let lastCheckedIdx = null;
  const boxes = Array.from(containerEl.querySelectorAll(selector));
  boxes.forEach((chk, idx) => {
    chk.addEventListener("click", (e) => {
      e.stopPropagation();
      if (e.shiftKey && lastCheckedIdx !== null && lastCheckedIdx !== idx) {
        const [start, end] =
          lastCheckedIdx < idx ? [lastCheckedIdx, idx] : [idx, lastCheckedIdx];
        const targetState = chk.checked;
        for (let i = start; i <= end; i++) {
          boxes[i].checked = targetState;
        }
      }
      lastCheckedIdx = idx;
      if (typeof onChanged === "function") onChanged();
    });
  });
}

export function bindPaginationJump({
  firstBtnId,
  lastBtnId,
  inputId,
  getPage,
  getTotalPages,
  setPage,
  onLoad,
}) {
  const firstBtn = $(firstBtnId);
  const lastBtn = $(lastBtnId);
  const inputEl = $(inputId);
  if (firstBtn) {
    firstBtn.addEventListener("click", () => {
      if (getPage() > 1) {
        setPage(1);
        onLoad();
      }
    });
  }
  if (lastBtn) {
    lastBtn.addEventListener("click", () => {
      const total = getTotalPages();
      if (getPage() < total) {
        setPage(total);
        onLoad();
      }
    });
  }
  if (inputEl) {
    const jump = () => {
      const total = Math.max(1, getTotalPages());
      const raw = Number(inputEl.value);
      const target = Number.isFinite(raw)
        ? Math.min(total, Math.max(1, Math.trunc(raw)))
        : getPage();
      inputEl.value = String(target);
      if (target !== getPage()) {
        setPage(target);
        onLoad();
      }
    };
    inputEl.addEventListener("keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        jump();
      }
    });
    inputEl.addEventListener("change", jump);
  }
}

export function syncJobLockUI() {
  const lockedReason = "백그라운드 반영/지오코딩 작업이 끝난 뒤 실행할 수 있습니다.";

  const publishBtn = $("publishBtn");
  if (publishBtn && publishBtn.dataset.busy !== "1") {
    publishBtn.disabled = state.jobRunning;
    publishBtn.title = state.jobRunning ? lockedReason : "";
  }

  const quickPubBtn = $("policyQuickPublishBtn");
  if (quickPubBtn && quickPubBtn.dataset.busy !== "1") {
    quickPubBtn.disabled = state.jobRunning;
    quickPubBtn.title = state.jobRunning ? lockedReason : "";
  }

  const commitBtn = $("commitUploadBtn");
  if (commitBtn && commitBtn.dataset.busy !== "1") {
    commitBtn.disabled = state.previewStale || state.jobRunning;
    if (state.jobRunning) {
      commitBtn.title = lockedReason;
    } else if (state.previewStale) {
      commitBtn.title = "옵션 또는 컬럼 매핑이 변경되었습니다. 먼저 [매핑/옵션 재계산]을 실행하세요.";
    } else {
      commitBtn.title = "";
    }
  }

  const batchBtn = $("batchRegeocodeBtn");
  if (batchBtn && batchBtn.dataset.busy !== "1") {
    const checkedCount = document.querySelectorAll(".fl-chk:checked").length;
    batchBtn.disabled = checkedCount === 0 || state.jobRunning;
    batchBtn.title = state.jobRunning ? lockedReason : "";
  }

  const retryFailBtn = $("retryJobFailBtn");
  if (retryFailBtn && retryFailBtn.dataset.busy !== "1") {
    retryFailBtn.disabled = state.jobRunning;
    retryFailBtn.title = state.jobRunning ? lockedReason : "";
  }

  const stBulkRegeoBtn = $("stBulkRegeocodeBtn");
  if (stBulkRegeoBtn && stBulkRegeoBtn.dataset.busy !== "1") {
    const stCheckedCount = document.querySelectorAll(".st-chk:checked").length;
    stBulkRegeoBtn.disabled = stCheckedCount === 0 || state.jobRunning;
    stBulkRegeoBtn.title = state.jobRunning
      ? lockedReason
      : stCheckedCount === 0
      ? "재지오코딩할 매장을 선택해 주세요."
      : "선택한 매장의 좌표를 다시 조회합니다 (1회 최대 50건).";
  }
}

export function syncUrlState() {
  const p = new URLSearchParams();
  if (state.activeTab && state.activeTab !== "upload") p.set("tab", state.activeTab);
  if (state.activeTab === "upload" && state.runsPage > 1) {
    p.set("runsPage", String(state.runsPage));
  }
  if (state.activeTab === "stores") {
    if ($("stQuery").value.trim()) p.set("q", $("stQuery").value.trim());
    if ($("stSigungu").value) p.set("sigungu", $("stSigungu").value);
    if ($("stCategory").value) p.set("category", $("stCategory").value);
    if ($("stCardType").value) p.set("cardType", $("stCardType").value);
    if ($("stStatus").value && $("stStatus").value !== "active") p.set("status", $("stStatus").value);
    if ($("stGeocode").value) p.set("geocodeStatus", $("stGeocode").value);
    if ($("stManualLocked").value) p.set("manualLocked", $("stManualLocked").value);
    if (state.storesSortBy) p.set("sortBy", state.storesSortBy);
    if (state.storesSortDir) p.set("sortDir", state.storesSortDir);
    if (state.storesPage > 1) p.set("page", String(state.storesPage));
    if ($("stPageSize").value !== "50") p.set("pageSize", $("stPageSize").value);
  }
  if (state.activeTab === "failures") {
    if (state.failureReasonFilter) p.set("flReason", state.failureReasonFilter);
    if ($("flSigungu").value) p.set("flSigungu", $("flSigungu").value);
    if ($("flQuery").value.trim()) p.set("flQ", $("flQuery").value.trim());
    if (state.failuresPage > 1) p.set("flPage", String(state.failuresPage));
  }
  const qs = p.toString();
  const nextUrl = qs ? `${window.location.pathname}?${qs}` : window.location.pathname;
  window.history.replaceState(null, "", nextUrl);
}

export function restoreUrlState() {
  const p = new URLSearchParams(window.location.search);
  const tab = p.get("tab");
  if (tab && VALID_TABS.has(tab)) state.activeTab = tab;

  const runsPage = Number(p.get("runsPage") || 1);
  if (Number.isInteger(runsPage) && runsPage >= 1) state.runsPage = runsPage;

  if (p.has("q")) $("stQuery").value = p.get("q") || "";
  if (p.has("sigungu")) $("stSigungu").value = p.get("sigungu") || "";
  if (p.has("category")) $("stCategory").value = p.get("category") || "";
  if (p.has("cardType")) $("stCardType").value = p.get("cardType") || "";
  if (p.has("status")) $("stStatus").value = p.get("status") || "active";
  if (p.has("geocodeStatus")) $("stGeocode").value = p.get("geocodeStatus") || "";
  if (p.has("manualLocked")) {
    const rawMl = (p.get("manualLocked") || "").trim().toLowerCase();
    if (rawMl === "1" || rawMl === "true") $("stManualLocked").value = "true";
    else if (rawMl === "0" || rawMl === "false") $("stManualLocked").value = "false";
    else $("stManualLocked").value = "";
  }
  if (p.has("sortBy")) state.storesSortBy = p.get("sortBy") || "";
  if (p.has("sortDir")) state.storesSortDir = p.get("sortDir") || "";

  const stPage = Number(p.get("page") || 1);
  if (Number.isInteger(stPage) && stPage >= 1) state.storesPage = stPage;
  if (p.has("pageSize") && ["30", "50", "100"].includes(p.get("pageSize"))) {
    $("stPageSize").value = p.get("pageSize");
  }

  if (p.has("flReason")) state.failureReasonFilter = p.get("flReason") || "";
  if (p.has("flSigungu")) $("flSigungu").value = p.get("flSigungu") || "";
  if (p.has("flQ")) $("flQuery").value = p.get("flQ") || "";
  const flPage = Number(p.get("flPage") || 1);
  if (Number.isInteger(flPage) && flPage >= 1) state.failuresPage = flPage;
}

export function initCommonUIEvents() {
  $("toast").addEventListener("click", () => {
    $("toast").classList.add("hidden");
  });

  $("confirmCloseBtn").addEventListener("click", () => closeConfirmModal(false));
  $("confirmCancelBtn").addEventListener("click", () => closeConfirmModal(false));
  $("confirmOkBtn").addEventListener("click", () => closeConfirmModal(true));
  $("confirmOverlay").addEventListener("click", (e) => {
    if (e.target === $("confirmOverlay")) closeConfirmModal(false);
  });

  $("closeJobResultBtn").addEventListener("click", () => {
    $("jobResultBanner").classList.add("hidden");
    $("jobFailListWrap").classList.add("hidden");
  });

  $("goFailuresTabBtn").addEventListener("click", () => {
    state.failuresPage = 1;
    hooks.activateTab("failures");
  });

  $("toggleJobFailBtn").addEventListener("click", () => {
    const wrap = $("jobFailListWrap");
    const nextHidden = !wrap.classList.contains("hidden");
    wrap.classList.toggle("hidden", nextHidden);
    $("toggleJobFailBtn").textContent = nextHidden
      ? `실패 ${state.lastJobFailedItems.length}건 보기`
      : "실패 목록 접기";
  });

  $("retryJobFailBtn").addEventListener("click", async () => {
    const ids = state.lastJobFailedItems.map((it) => it.storeId).filter(Boolean);
    if (!ids.length) return;
    await withBusy($("retryJobFailBtn"), "요청 중...", async () => {
      try {
        const res = await api("/api/geocode-failures/retry", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ storeIds: ids }),
        });
        hooks.trackStartedJob(res.job);
        showToast(
          `실패 ${Math.min(ids.length, MAX_BATCH_REGEOCODE)}건 재지오코딩을 시작했습니다.`,
          "info"
        );
        await hooks.refreshStatus();
        hooks.scheduleStatusPoll();
      } catch (e) {
        showToast(e.message, "error");
      }
    });
  });

  $("connRetryBtn").addEventListener("click", async () => {
    await withBusy($("connRetryBtn"), "확인 중...", async () => {
      const ok = await hooks.refreshStatus();
      if (ok) {
        showToast("서버 연결이 정상 복구되었습니다.", "success");
        hooks.scheduleStatusPoll();
        if ($("logAutoFollow").checked) {
          hooks.scheduleLogPoll();
        }
      } else if (state.sessionExpired) {
        showToast("아직 로그인이 필요합니다. 새 탭에서 로그인 후 다시 확인해 주세요.", "warn");
      } else {
        showToast("아직 서버에 연결할 수 없습니다.", "error");
      }
    });
  });
}
