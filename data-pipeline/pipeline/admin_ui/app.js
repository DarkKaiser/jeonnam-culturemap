(function () {
  const MAX_BATCH_REGEOCODE = 50;
  const VALID_TABS = new Set(["upload", "stores", "failures", "policy", "logs"]);
  const ACTION_BADGES = {
    add: ["신규", "badge-success"],
    restore: ["복구", "badge-success"],
    merge_card: ["카드병합", "badge-info"],
    update: ["수정", "badge-info"],
    card_strip: ["카드해제", "badge-warn"],
    remove: ["삭제", "badge-danger"],
  };
  const CARD_SCOPE_LABELS = {
    BOTH: "공통(광주·농협)",
    GWANGJU_BANK: "광주은행",
    NH_CARD: "농협카드",
  };
  const MERGE_MODE_LABELS = {
    upsert: "누적 병합",
    scoped_sync: "범위 동기화",
  };

  const state = {
    csrfToken: "",
    username: "",
    meta: { sigunguList: [], citySigungu: [], countySigungu: [], categories: [] },
    activeTab: "upload",
    previewToken: "",
    previewData: null,
    previewStale: false,
    previewFilterMode: "all",
    runsPage: 1,
    runsTotalPages: 1,
    runsById: new Map(),
    runChangesRunId: null,
    runChangesPage: 1,
    runChangesTotalPages: 1,
    runChangesType: "",
    storesPage: 1,
    storesTotalPages: 1,
    storesSortBy: "",
    storesSortDir: "",
    failuresPage: 1,
    failuresTotalPages: 1,
    failureReasonFilter: "",
    currentStore: null,
    activeStoreId: "",
    currentListIds: [],
    drawerInitialBasic: "",
    drawerInitialCoord: "",
    policyInitialSnapshot: "",
    policyLoaded: false,
    latestStats: null,
    uploading: false,
    logTimer: null,
    logLoadedOnce: false,
    lastLogLines: [],
    lastLogFilesSignature: "",
    statusTimer: null,
    jobRunning: false,
    lastJobType: "",
    lastJobFailedItems: [],
    connFailureCount: 0,
    sessionExpired: false,
    initialized: false,
  };

  const $ = (id) => document.getElementById(id);

  function showToast(msg, variant = "info") {
    const el = $("toast");
    el.textContent = msg;
    el.className = `toast toast-${variant}`;
    clearTimeout(el._t);
    const duration = variant === "error" ? 6000 : 3500;
    el._t = setTimeout(() => el.classList.add("hidden"), duration);
  }

  $("toast").addEventListener("click", () => {
    $("toast").classList.add("hidden");
  });

  function esc(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  function formatCardLabel(cardTypes, cardLabel) {
    if (cardLabel) return cardLabel;
    const set = new Set(cardTypes || []);
    const hasGj = set.has("GWANGJU_BANK");
    const hasNh = set.has("NH_CARD");
    if (hasGj && hasNh) return "공통(광주·농협)";
    if (hasGj) return "광주은행";
    if (hasNh) return "농협카드";
    return "-";
  }

  function formatShortDate(isoStr) {
    if (!isoStr) return "";
    const s = String(isoStr);
    return s.length >= 16 ? `${s.slice(5, 10)} ${s.slice(11, 16)}` : s;
  }

  async function withBusy(btn, busyText, fn) {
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
      btn.disabled = prevDisabled;
      syncJobLockUI();
    }
  }

  async function copyToClipboard(text, label) {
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

  function escapeRegExp(str) {
    return String(str).replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  }

  let confirmResolver = null;

  function closeConfirmModal(accepted) {
    $("confirmOverlay").classList.add("hidden");
    const resolve = confirmResolver;
    confirmResolver = null;
    if (resolve) resolve(Boolean(accepted));
  }

  function openConfirmModal({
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

  $("confirmCloseBtn").addEventListener("click", () => closeConfirmModal(false));
  $("confirmCancelBtn").addEventListener("click", () => closeConfirmModal(false));
  $("confirmOkBtn").addEventListener("click", () => closeConfirmModal(true));
  $("confirmOverlay").addEventListener("click", (e) => {
    if (e.target === $("confirmOverlay")) closeConfirmModal(false);
  });

  function bindCoordPaste(latInput, lngInput, onParsed) {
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

  function validateManualCoords(rawLat, rawLng, { allowEmpty = false } = {}) {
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
    if (!Number.isFinite(lat) || !Number.isFinite(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180) {
      showToast("유효한 위도/경도 숫자를 입력해 주세요.", "warn");
      return { ok: false };
    }
    if (lat < 33.0 || lat > 39.0 || lng < 124.0 || lng > 132.0) {
      if (!confirm(`입력한 좌표(${lat}, ${lng})가 대한민국 영역을 벗어납니다. 그래도 저장하시겠습니까?`)) {
        return { ok: false };
      }
    }
    return { ok: true, lat, lng };
  }

  function validateCardSelection(gjChecked, nhChecked) {
    if (!gjChecked && !nhChecked) {
      showToast("최소 1개 이상의 지원 카드사(광주은행 또는 농협카드)를 선택해 주세요.", "warn");
      return false;
    }
    return true;
  }

  function syncActiveRowHighlight({ scrollIntoView = false } = {}) {
    const targetId = state.activeStoreId;
    document
      .querySelectorAll("#storesTableBody tr[data-store-id], #failuresTableBody tr[data-store-id], #runChangesBody tr[data-store-id], #jobFailListBody tr[data-store-id]")
      .forEach((tr) => {
        const isActive = Boolean(targetId) && tr.dataset.storeId === targetId;
        tr.classList.toggle("row-active", isActive);
        if (isActive && scrollIntoView) {
          tr.scrollIntoView({ block: "nearest" });
        }
      });
  }

  function showJobResultBanner(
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
      $("jobFailListBody").querySelectorAll("tr[data-store-id]").forEach((tr) => {
        if (!tr.dataset.storeId) return;
        tr.addEventListener("click", () => {
          openStoreDrawer(tr.dataset.storeId, failIds);
        });
      });
      syncActiveRowHighlight();
    }
    banner.classList.remove("hidden");
    syncJobLockUI();
  }

  $("closeJobResultBtn").addEventListener("click", () => {
    $("jobResultBanner").classList.add("hidden");
    $("jobFailListWrap").classList.add("hidden");
  });

  $("goFailuresTabBtn").addEventListener("click", () => {
    state.failuresPage = 1;
    activateTab("failures");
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
        await api("/api/geocode-failures/retry", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ storeIds: ids }),
        });
        showToast(`실패 ${Math.min(ids.length, MAX_BATCH_REGEOCODE)}건 재지오코딩을 시작했습니다.`, "info");
        await refreshStatus();
      } catch (e) {
        showToast(e.message, "error");
      }
    });
  });

  function showConnBanner(mode, message) {
    const banner = $("connStatusBanner");
    const isAuth = mode === "auth";
    banner.className = `conn-banner alert ${isAuth ? "alert-error" : "alert-warn"}`;
    $("connStatusText").textContent = message;
    $("connReloginLink").classList.toggle("hidden", !isAuth);
    banner.classList.remove("hidden");
  }

  function hideConnBanner() {
    $("connStatusBanner").classList.add("hidden");
    $("connReloginLink").classList.add("hidden");
  }

  function handleSessionExpired(message) {
    state.sessionExpired = true;
    clearTimeout(state.statusTimer);
    if (state.logTimer) {
      clearInterval(state.logTimer);
      state.logTimer = null;
    }
    showConnBanner(
      "auth",
      message ||
        "관리자 세션이 만료되었습니다. 새 탭에서 다시 로그인한 뒤 [연결 다시 확인]을 누르면 편집 중인 내용을 잃지 않고 이어서 저장할 수 있습니다."
    );
  }

  $("connRetryBtn").addEventListener("click", async () => {
    await withBusy($("connRetryBtn"), "확인 중...", async () => {
      const ok = await refreshStatus();
      if (ok) {
        showToast("서버 연결이 정상 복구되었습니다.", "success");
        scheduleStatusPoll();
        if ($("logAutoFollow").checked && !state.logTimer) {
          state.logTimer = setInterval(() => {
            if (state.activeTab === "logs") loadLogs({ isAutoTick: true });
          }, 3000);
        }
      } else if (state.sessionExpired) {
        showToast("아직 로그인이 필요합니다. 새 탭에서 로그인 후 다시 확인해 주세요.", "warn");
      } else {
        showToast("아직 서버에 연결할 수 없습니다.", "error");
      }
    });
  });

  async function api(url, opts = {}) {
    const { redirectOn401, ...fetchOpts } = opts;
    const shouldRedirectOn401 =
      typeof redirectOn401 === "boolean" ? redirectOn401 : !state.initialized;
    const headers = Object.assign({}, fetchOpts.headers || {});
    if (fetchOpts.method && fetchOpts.method !== "GET" && state.csrfToken) {
      headers["X-CSRF-Token"] = state.csrfToken;
    }
    const resp = await fetch(url, Object.assign({}, fetchOpts, { headers }));
    if (resp.status === 401) {
      if (shouldRedirectOn401) {
        window.location.href = "/login";
      } else {
        handleSessionExpired();
      }
      const err = new Error(
        shouldRedirectOn401
          ? "인증 만료"
          : "세션이 만료되었습니다. 상단 배너에서 새 탭 로그인 후 [연결 다시 확인]을 눌러 다시 시도해 주세요."
      );
      err.status = 401;
      throw err;
    }
    const data = await resp.json().catch(() => ({}));
    if (!resp.ok) {
      const err = new Error(data.message || data.error || `요청 실패 (${resp.status})`);
      err.status = resp.status;
      throw err;
    }
    return data;
  }

  function extractFilenameFromDisposition(disposition, fallback) {
    if (!disposition) return fallback;
    const utfMatch = disposition.match(/filename\*=UTF-8''([^;]+)/i);
    if (utfMatch) {
      try { return decodeURIComponent(utfMatch[1]); } catch (_) {}
    }
    const plainMatch = disposition.match(/filename="([^"]+)"/i) || disposition.match(/filename=([^;\s]+)/i);
    return plainMatch ? plainMatch[1] : fallback;
  }

  async function downloadFile(url, btn, fallbackFilename) {
    await withBusy(btn, "다운로드 중...", async () => {
      try {
        const resp = await fetch(url);
        if (resp.status === 401) {
          handleSessionExpired(
            "세션이 만료되어 다운로드할 수 없습니다. 새 탭에서 로그인한 뒤 [연결 다시 확인] 후 다시 시도해 주세요."
          );
          showToast("세션이 만료되었습니다. 상단 배너에서 다시 로그인해 주세요.", "error");
          return;
        }
        if (!resp.ok) {
          const data = await resp.json().catch(() => ({}));
          throw new Error(data.message || data.error || `다운로드 실패 (${resp.status})`);
        }
        const blob = await resp.blob();
        const filename = extractFilenameFromDisposition(
          resp.headers.get("Content-Disposition") || "",
          fallbackFilename
        );
        const objUrl = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = objUrl;
        a.download = filename;
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        setTimeout(() => URL.revokeObjectURL(objUrl), 5000);
        showToast(`파일 다운로드 시작: ${filename}`, "success");
      } catch (e) {
        showToast(`다운로드 오류: ${e.message}`, "error");
      }
    });
  }

  function bindShiftRangeSelect(containerEl, selector, onChanged) {
    if (!containerEl) return;
    let lastCheckedIdx = null;
    const boxes = Array.from(containerEl.querySelectorAll(selector));
    boxes.forEach((chk, idx) => {
      chk.addEventListener("click", (e) => {
        if (e.shiftKey && lastCheckedIdx !== null && lastCheckedIdx !== idx) {
          const [start, end] = lastCheckedIdx < idx ? [lastCheckedIdx, idx] : [idx, lastCheckedIdx];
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

  function bindPaginationJump({ firstBtnId, lastBtnId, inputId, getPage, getTotalPages, setPage, onLoad }) {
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
        const target = Number.isFinite(raw) ? Math.min(total, Math.max(1, Math.trunc(raw))) : getPage();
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

  // ---------------- 백그라운드 작업 충돌 버튼 잠금 ----------------
  function syncJobLockUI() {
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
        : (stCheckedCount === 0 ? "재지오코딩할 매장을 선택해 주세요." : "선택한 매장의 좌표를 다시 조회합니다 (1회 최대 50건).");
    }
  }

  // ---------------- URL 상태 동기화 ----------------
  function syncUrlState() {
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

  function restoreUrlState() {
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

  function activateTab(tab, { skipUrlSync = false, skipDirtyCheck = false } = {}) {
    if (!VALID_TABS.has(tab)) return;
    if (!skipDirtyCheck && state.activeTab === "policy" && tab !== "policy" && isPolicyDirty()) {
      if (!confirm("정책·공지 설정에 저장하지 않은 변경 사항이 있습니다. 이동하시겠습니까?")) {
        return;
      }
    }
    state.activeTab = tab;
    document.querySelectorAll("#mainTabs .tab-btn").forEach((b) => b.classList.toggle("active", b.dataset.tab === tab));
    document.querySelectorAll(".tab-panel").forEach((p) => p.classList.toggle("hidden", p.id !== `tab-${tab}`));
    if (!skipUrlSync) syncUrlState();
    if (tab === "upload") loadRuns();
    if (tab === "stores") loadStores();
    if (tab === "failures") loadFailures();
    if (tab === "policy") loadPolicy();
    if (tab === "logs") loadLogs();
  }

  // ---------------- 상단 바 액션 ----------------
  $("themeToggleBtn").addEventListener("click", () => {
    const cur = document.documentElement.getAttribute("data-theme") === "dark" ? "dark" : "light";
    const next = cur === "dark" ? "light" : "dark";
    document.documentElement.setAttribute("data-theme", next);
    localStorage.setItem("culturemap_admin_theme", next);
  });

  $("logoutBtn").addEventListener("click", async () => {
    try { await api("/api/logout", { method: "POST" }); } catch (_) {}
    window.location.href = "/login";
  });

  $("notifyTestBtn").addEventListener("click", () =>
    withBusy($("notifyTestBtn"), "전송 중...", async () => {
      try {
        const res = await api("/api/notify/test", { method: "POST" });
        showToast(res.message, res.sent ? "success" : "warn");
      } catch (e) { showToast(e.message, "error"); }
    })
  );

  async function executePublishBundle(triggerBtn) {
    if (state.jobRunning) {
      showToast("백그라운드 반영/지오코딩 작업이 끝난 뒤 배포해 주세요.", "warn");
      return;
    }

    let stats = state.latestStats;
    let bannerText = "";
    try {
      const [statusData, policyData] = await Promise.all([
        api("/api/status"),
        api("/api/policy"),
      ]);
      stats = statusData.stats || stats;
      state.latestStats = stats;
      bannerText = (policyData.policyInfo?.noticeBanner || "").trim();
    } catch (_) {}

    const activeCnt = stats?.activeCount ?? 0;
    const ungeocodedCnt = stats?.ungeocodedCount ?? 0;
    const pendingCnt = stats?.pendingChangesCount ?? 0;
    const ok = await openConfirmModal({
      title: "앱 번들 배포 확인",
      message: "현재 등록된 사용처와 정책 설정으로 앱 번들(stores.json.gz / manifest.json)을 즉시 배포합니다.",
      alertText: ungeocodedCnt > 0
        ? `위치 미확인 매장 ${ungeocodedCnt.toLocaleString()}곳은 목록에는 노출되지만 지도 마커로 표시되지 않습니다.`
        : "",
      alertVariant: "alert-warn",
      summaryItems: [
        { label: "배포 대상 사용처", value: `${activeCnt.toLocaleString()}곳` },
        {
          label: "위치 미확인 (지도 미표시)",
          value: `${ungeocodedCnt.toLocaleString()}곳`,
          tone: ungeocodedCnt > 0 ? "warn" : "",
        },
        {
          label: "미배포 변경 건수",
          value: `${pendingCnt.toLocaleString()}건`,
          tone: pendingCnt > 0 ? "warn" : "",
        },
        { label: "앱 상단 공지 배너", value: bannerText || "(배너 없음)" },
      ],
      okText: "앱 번들 배포 실행",
      okVariant: "btn-primary",
    });
    if (!ok) return;

    await withBusy(triggerBtn, "배포 중...", async () => {
      try {
        const res = await api("/api/publish", { method: "POST" });
        showToast(`배포 완료: ${res.manifest.version} (${res.manifest.totalCount.toLocaleString()}곳)`, "success");
        $("policyPublishAlert").classList.add("hidden");
        await refreshStatus();
        if (state.activeTab === "upload") await loadRuns();
      } catch (e) {
        showToast(`배포 실패: ${e.message}`, "error");
      }
    });
  }

  $("publishBtn").addEventListener("click", () => executePublishBundle($("publishBtn")));
  $("policyQuickPublishBtn").addEventListener("click", () => executePublishBundle($("policyQuickPublishBtn")));

  // KPI 카드 드릴다운
  function openStoresWithFilters(overrides) {
    ["stQuery", "stSigungu", "stCategory", "stCardType", "stGeocode", "stManualLocked"].forEach((id) => {
      $(id).value = "";
    });
    $("stStatus").value = "active";
    Object.entries(overrides || {}).forEach(([id, val]) => {
      if ($(id)) $(id).value = val;
    });
    state.storesPage = 1;
    activateTab("stores");
  }

  function bindClickableCard(el, handler) {
    el.addEventListener("click", handler);
    el.addEventListener("keydown", (e) => {
      if (e.key === "Enter" || e.key === " ") {
        e.preventDefault();
        handler();
      }
    });
  }

  bindClickableCard($("kpiCardActive"), () => openStoresWithFilters({ stStatus: "active" }));
  bindClickableCard($("kpiCardGeo"), () => {
    state.failuresPage = 1;
    activateTab("failures");
  });
  bindClickableCard($("kpiCardVersion"), () => {
    state.runsPage = 1;
    activateTab("upload");
  });
  bindClickableCard($("kpiCardProtected"), () => openStoresWithFilters({ stStatus: "active", stManualLocked: "true" }));
  $("kpiDeletedSub").addEventListener("click", (e) => {
    e.stopPropagation();
    openStoresWithFilters({ stStatus: "deleted" });
  });

  // 지역·업종 현황 요약 패널 토글
  function setDistExpanded(expanded) {
    $("distBody").classList.toggle("hidden", !expanded);
    $("distToggleBtn").setAttribute("aria-expanded", String(expanded));
    $("distToggleBtn").textContent = expanded ? "현황 접기" : "현황 펼치기";
    localStorage.setItem("culturemap_admin_dist_open", expanded ? "1" : "0");
  }
  $("distToggleBtn").addEventListener("click", () => {
    const isHidden = $("distBody").classList.contains("hidden");
    setDistExpanded(isHidden);
  });
  if (localStorage.getItem("culturemap_admin_dist_open") === "1") {
    setDistExpanded(true);
  }

  function renderDistributionPanel(stats) {
    const sgMap = new Map((stats.sigunguCounts || []).map((x) => [x.sigungu, x.count]));
    const allSg = state.meta.sigunguList || [];
    let zeroCount = 0;
    const sgHtml = allSg.map((sg) => {
      const cnt = sgMap.get(sg) || 0;
      if (cnt === 0) zeroCount++;
      const cls = cnt === 0 ? "dist-chip dist-chip-zero" : "dist-chip";
      return `<button type="button" class="${cls}" data-dist-sg="${esc(sg)}" title="${esc(sg)} 사용처 목록 보기">
        <span>${esc(sg)}</span><span class="dist-chip-count">${cnt.toLocaleString()}</span>
      </button>`;
    }).join("");
    $("distSigunguGrid").innerHTML = sgHtml;
    $("distSigunguGrid").querySelectorAll("button[data-dist-sg]").forEach((btn) => {
      btn.addEventListener("click", () => {
        openStoresWithFilters({ stStatus: "active", stSigungu: btn.dataset.distSg });
      });
    });

    const catMap = new Map((stats.categoryCounts || []).map((x) => [x.category, x.count]));
    const catHtml = (state.meta.categories || []).map((c) => {
      const cnt = catMap.get(c.code) || 0;
      return `<button type="button" class="dist-chip" data-dist-cat="${esc(c.code)}" title="${esc(c.displayName)} 사용처 목록 보기">
        <span>${esc(c.displayName)}</span><span class="dist-chip-count">${cnt.toLocaleString()}</span>
      </button>`;
    }).join("");
    $("distCategoryGrid").innerHTML = catHtml;
    $("distCategoryGrid").querySelectorAll("button[data-dist-cat]").forEach((btn) => {
      btn.addEventListener("click", () => {
        openStoresWithFilters({ stStatus: "active", stCategory: btn.dataset.distCat });
      });
    });

    const registeredSg = allSg.length - zeroCount;
    const otherCnt = catMap.get("OTHER") || 0;
    $("distSummaryText").textContent = zeroCount > 0
      ? `22개 시·군 중 ${registeredSg}곳 등록 · 미등록 ${zeroCount}곳 · 기타 업종 ${otherCnt.toLocaleString()}곳`
      : `22개 시·군 모두 등록됨 · 기타 업종 ${otherCnt.toLocaleString()}곳`;
  }

  // 탭 전환
  document.querySelectorAll("#mainTabs .tab-btn").forEach((btn) => {
    btn.addEventListener("click", () => activateTab(btn.dataset.tab));
  });

  // ---------------- 초기화 및 상태 폴링 ----------------
  function scheduleStatusPoll() {
    clearTimeout(state.statusTimer);
    if (state.sessionExpired) return;
    const delay = state.jobRunning ? 1500 : 5000;
    state.statusTimer = setTimeout(async () => {
      await refreshStatus();
      scheduleStatusPoll();
    }, delay);
  }

  async function init() {
    const me = await api("/api/me");
    state.csrfToken = me.csrfToken;
    state.username = me.username;
    state.meta = await api("/api/meta");
    populateMetaSelects();
    syncUploadModeUI();
    restoreUrlState();
    await refreshStatus();
    state.initialized = true;
    activateTab(state.activeTab, { skipUrlSync: true, skipDirtyCheck: true });
    scheduleStatusPoll();
  }

  function updateSelectedSigunguCount() {
    const cnt = document.querySelectorAll("#upSelectedSigunguGrid input:checked").length;
    $("upSelectedSigunguCount").textContent = `${cnt}개`;
  }

  function populateMetaSelects() {
    const sgIds = ["upDefaultSigungu", "stSigungu", "flSigungu", "drSigungu", "addSigungu"];
    sgIds.forEach((id) => {
      const el = $(id);
      if (!el) return;
      state.meta.sigunguList.forEach((sg) => {
        const opt = document.createElement("option");
        opt.value = sg;
        opt.textContent = sg;
        el.appendChild(opt);
      });
    });

    const multiGrid = $("upSelectedSigunguGrid");
    multiGrid.innerHTML = "";
    state.meta.sigunguList.forEach((sg) => {
      const label = document.createElement("label");
      label.className = "checkbox-row";
      const chk = document.createElement("input");
      chk.type = "checkbox";
      chk.value = sg;
      chk.addEventListener("change", () => {
        updateSelectedSigunguCount();
        markPreviewStaleIfOpen();
      });
      const sp = document.createElement("span");
      sp.textContent = sg;
      label.appendChild(chk);
      label.appendChild(sp);
      multiGrid.appendChild(label);
    });
    updateSelectedSigunguCount();

    const catIds = ["stCategory", "drCategory", "addCategory", "stBulkCategorySelect"];
    catIds.forEach((id) => {
      const el = $(id);
      if (!el) return;
      state.meta.categories.forEach((c) => {
        const opt = document.createElement("option");
        opt.value = c.code;
        opt.textContent = c.displayName;
        el.appendChild(opt);
      });
    });
  }

  function formatJobCompletionMessage(job) {
    const r = job.lastResult || {};
    const jobType = job.jobType || state.lastJobType;
    if (jobType === "batch_regeocode") {
      return `일괄 재지오코딩 완료 — 총 ${r.total ?? 0}건 중 성공 ${r.succeeded ?? 0}건 · 실패 ${r.failed ?? 0}건`;
    }
    if (jobType === "upload_commit") {
      const parts = [
        `신규 ${r.addedCount ?? 0}`,
        `수정 ${r.updatedCount ?? 0}`,
        `카드병합 ${r.mergedCardCount ?? 0}`,
        `삭제 ${r.removedCount ?? 0}`,
      ];
      if ((r.geocodeFailedInRun ?? 0) > 0) {
        parts.push(`지오코딩 실패 ${r.geocodeFailedInRun}건`);
      }
      if (r.publishedVersion) {
        parts.push(`번들 배포(${r.publishedVersion})`);
      }
      return `업로드 반영 완료 — ${parts.join(" · ")}`;
    }
    return "백그라운드 작업이 완료되었습니다.";
  }

  async function refreshStatus() {
    try {
      const data = await api("/api/status", { redirectOn401: false });
      const wasDisconnected = state.connFailureCount >= 2 || state.sessionExpired;
      if (wasDisconnected) {
        const me = await api("/api/me", { redirectOn401: false });
        state.csrfToken = me.csrfToken;
        state.username = me.username;
      }
      state.connFailureCount = 0;
      state.sessionExpired = false;
      if (wasDisconnected) {
        hideConnBanner();
      }
      const st = data.stats;
      const job = data.job;
      state.latestStats = st;
      $("topMetaText").textContent = `로그인: ${state.username} · 빌드 ${data.build.appVersion || "dev"}`;
      $("kpiActive").textContent = `${st.activeCount.toLocaleString()}곳`;
      $("kpiCardsSub").textContent = `광주 ${st.cardCounts.GWANGJU_BANK.toLocaleString()} · 농협 ${st.cardCounts.NH_CARD.toLocaleString()} · 공통 ${st.cardCounts.BOTH.toLocaleString()}`;
      $("kpiGeoRate").textContent = `${st.geocodeSuccessRate}%`;
      $("kpiGeoSub").textContent = `성공 ${st.geocodedCount.toLocaleString()} · 미확인 ${st.ungeocodedCount.toLocaleString()} · 수동 ${st.manualCoordCount.toLocaleString()}`;
      $("kpiVersion").textContent = st.lastPublishedVersion || "미배포";
      $("kpiPublishedAt").textContent = st.lastPublishedAt ? `배포: ${st.lastPublishedAt}` : "아직 배포되지 않음";
      $("kpiProtected").textContent = `${st.manualLockedCount.toLocaleString()}곳`;
      $("kpiDeletedSub").textContent = `삭제 매장 ${st.deletedCount.toLocaleString()}곳`;

      const badge = $("pendingBadge");
      badge.textContent = `미배포 변경 ${st.pendingChangesCount}건`;
      badge.className = st.pendingChangesCount > 0 ? "badge badge-warn" : "badge badge-success";
      if (st.pendingChangesCount === 0) {
        $("policyPublishAlert").classList.add("hidden");
      }

      renderDistributionPanel(st);

      const banner = $("jobBanner");
      const wasRunning = state.jobRunning;
      state.jobRunning = Boolean(job.running);
      syncJobLockUI();

      if (job.running) {
        state.lastJobType = job.jobType || state.lastJobType;
        banner.classList.remove("hidden");
        $("jobPhaseText").textContent = job.phase || "작업 중...";
        $("jobProgressText").textContent = `${job.processed} / ${job.total} (${job.percent}%)`;
        $("jobProgressFill").style.width = `${job.percent}%`;
      } else {
        banner.classList.add("hidden");
        if (wasRunning) {
          if (job.lastError) {
            const msg = `작업 오류: ${job.lastError}`;
            showToast(msg, "error");
            showJobResultBanner(msg, "alert-error", []);
          } else if (job.lastResult) {
            const summary = formatJobCompletionMessage(job);
            const failedItems = Array.isArray(job.lastResult.failedItems) ? job.lastResult.failedItems : [];
            const geoFailCount = job.lastResult.geocodeFailedInRun ?? job.lastResult.failed ?? 0;
            const hasFailures = geoFailCount > 0;
            const truncatedNote = job.lastResult.failedItemsTruncated
              ? `총 ${geoFailCount.toLocaleString()}건의 지오코딩 실패 중 상위 ${failedItems.length}건만 표시합니다. 전체 목록은 [지오코딩 실패] 탭에서 확인하세요.`
              : "";
            showToast(summary, hasFailures ? "warn" : "success");
            showJobResultBanner(summary, hasFailures ? "alert-warn" : "alert-info", failedItems, {
              showRetry: failedItems.length > 0,
              showFailuresLink: hasFailures,
              truncatedNote,
            });
          }
          if (state.activeTab === "upload") loadRuns();
          if (state.activeTab === "stores") loadStores();
          if (state.activeTab === "failures") loadFailures();
        }
      }
      return true;
    } catch (err) {
      if (err && err.status === 401) {
        handleSessionExpired();
      } else {
        state.connFailureCount += 1;
        if (state.connFailureCount >= 2) {
          showConnBanner(
            "network",
            "서버와 연결이 일시적으로 끊겼습니다. 자동 재연결을 시도 중이며, 복구 전 저장 작업이 실패할 수 있습니다."
          );
        }
      }
      return false;
    }
  }

  // ---------------- 탭 1: 엑셀 업로드 & 미리보기 ----------------
  function syncUploadModeUI() {
    const isSync = $("upMergeMode").value === "scoped_sync";
    $("upSigunguScope").disabled = !isSync;
    $("upSigunguScopeHint").classList.toggle("hidden", isSync);
    $("upScopedSyncWarn").classList.toggle("hidden", !isSync);
    $("upSelectedSigunguWrap").classList.toggle(
      "hidden",
      !(isSync && $("upSigunguScope").value === "SELECTED_SIGUNGU")
    );
  }

  function validateUploadOptions() {
    const isSync = $("upMergeMode").value === "scoped_sync";
    if (isSync && $("upSigunguScope").value === "SELECTED_SIGUNGU") {
      const cnt = document.querySelectorAll("#upSelectedSigunguGrid input:checked").length;
      if (cnt === 0) {
        showToast("특정 시·군 직접 선택 모드에서는 동기화할 시·군을 1개 이상 선택해 주세요.", "warn");
        return false;
      }
    }
    return true;
  }

  function markPreviewStale(isStale) {
    state.previewStale = Boolean(isStale);
    $("previewStaleAlert").classList.toggle("hidden", !state.previewStale);
    syncJobLockUI();
  }

  function markPreviewStaleIfOpen() {
    if (state.previewToken && !$("previewCard").classList.contains("hidden")) {
      markPreviewStale(true);
    }
  }

  $("upMergeMode").addEventListener("change", () => {
    syncUploadModeUI();
    markPreviewStaleIfOpen();
  });
  $("upSigunguScope").addEventListener("change", () => {
    syncUploadModeUI();
    markPreviewStaleIfOpen();
  });

  ["upCardScope", "upDefaultSigungu", "upExcludeOutside"].forEach((id) => {
    $(id).addEventListener("change", markPreviewStaleIfOpen);
  });
  $("upSourceNote").addEventListener("input", markPreviewStaleIfOpen);
  $("prevSheetSelect").addEventListener("change", () => {
    if (state.previewToken && state.previewData && $("prevSheetSelect").value !== state.previewData.selectedSheet) {
      recalcPreview({ forceAutoMapping: true, triggerBtn: $("recalcPreviewBtn") });
    } else {
      markPreviewStaleIfOpen();
    }
  });
  $("prevHeaderRow").addEventListener("input", markPreviewStaleIfOpen);

  function applySelectedSigunguSet(allowedSet) {
    document.querySelectorAll("#upSelectedSigunguGrid input[type='checkbox']").forEach((c) => {
      c.checked = allowedSet ? allowedSet.has(c.value) : false;
    });
    updateSelectedSigunguCount();
    markPreviewStaleIfOpen();
  }

  $("upSelectCitiesBtn").addEventListener("click", () => {
    applySelectedSigunguSet(new Set(state.meta.citySigungu || []));
  });
  $("upSelectCountiesBtn").addEventListener("click", () => {
    applySelectedSigunguSet(new Set(state.meta.countySigungu || []));
  });
  $("upSelectAllSigunguBtn").addEventListener("click", () => {
    applySelectedSigunguSet(new Set(state.meta.sigunguList || []));
  });
  $("upClearSigunguBtn").addEventListener("click", () => {
    applySelectedSigunguSet(null);
  });

  const dropzone = $("dropzone");
  const fileInput = $("uploadFileInput");
  dropzone.addEventListener("click", () => {
    if (state.uploading) return;
    fileInput.click();
  });
  dropzone.addEventListener("dragover", (e) => {
    e.preventDefault();
    if (!state.uploading) dropzone.classList.add("dragover");
  });
  dropzone.addEventListener("dragleave", () => dropzone.classList.remove("dragover"));
  dropzone.addEventListener("drop", (e) => {
    e.preventDefault();
    dropzone.classList.remove("dragover");
    if (state.uploading) return;
    if (e.dataTransfer.files.length > 0) handleFileUpload(e.dataTransfer.files[0]);
  });
  fileInput.addEventListener("change", () => {
    if (fileInput.files.length > 0) handleFileUpload(fileInput.files[0]);
    fileInput.value = "";
  });

  function gatherUploadOptions() {
    const isSync = $("upMergeMode").value === "scoped_sync";
    const sigunguScope = isSync ? $("upSigunguScope").value : "FILE_SIGUNGU";
    const selectedSigungu = isSync && sigunguScope === "SELECTED_SIGUNGU"
      ? Array.from(document.querySelectorAll("#upSelectedSigunguGrid input:checked")).map((c) => c.value)
      : [];
    return {
      cardScope: $("upCardScope").value,
      mergeMode: $("upMergeMode").value,
      sigunguScope,
      selectedSigungu,
      defaultSigungu: $("upDefaultSigungu").value,
      excludeOutsideJeonnam: $("upExcludeOutside").checked,
      sourceNote: $("upSourceNote").value.trim(),
    };
  }

  async function handleFileUpload(file) {
    if (state.uploading) {
      showToast("이전 파일을 분석 중입니다. 잠시 후 다시 시도해 주세요.", "warn");
      return;
    }
    if (!validateUploadOptions()) return;
    state.uploading = true;
    dropzone.classList.add("is-loading");
    $("selectedFileLabel").textContent = `분석 중: ${file.name} (${(file.size / 1024).toFixed(1)} KB)`;
    const fd = new FormData();
    fd.append("file", file);
    const opts = gatherUploadOptions();
    Object.entries(opts).forEach(([k, v]) => fd.append(k, Array.isArray(v) ? v.join(",") : String(v)));
    try {
      const data = await api("/api/uploads/preview", { method: "POST", body: fd });
      state.previewFilterMode = "all";
      renderPreview(data);
      $("selectedFileLabel").textContent = `선택된 파일: ${file.name} (${(file.size / 1024).toFixed(1)} KB)`;
      showToast("미리보기 계산이 완료되었습니다.", "success");
    } catch (e) {
      $("selectedFileLabel").textContent = `오류: ${e.message}`;
      showToast(e.message, "error");
    } finally {
      state.uploading = false;
      dropzone.classList.remove("is-loading");
    }
  }

  function renderPreviewSampleTable() {
    const p = state.previewData?.plan;
    const tbody = $("previewSampleBody");
    if (!p) return;

    const allSamples = p.sampleChanges || [];
    const destSamples = p.destructiveSamples || [];
    const showingDest = state.previewFilterMode === "destructive" && destSamples.length > 0;
    const rows = showingDest ? destSamples : allSamples;
    const totalChanges = p.totalChangeCount ?? allSamples.length;
    const destTotal = (p.removedCount || 0) + (p.cardStrippedCount || 0);

    $("prevFilterAllBtn").classList.toggle("btn-primary", !showingDest);
    const destBtn = $("prevFilterDestructiveBtn");
    destBtn.classList.toggle("hidden", destSamples.length === 0);
    destBtn.classList.toggle("btn-primary", showingDest);
    if (destSamples.length > 0) {
      destBtn.textContent = `삭제·카드해제 예정만 (${destTotal.toLocaleString()}건)`;
    }

    if (showingDest) {
      $("prevSampleMeta").textContent = `삭제·카드해제 예정 ${destTotal.toLocaleString()}건 중 상위 ${rows.length}건 표시`;
    } else if (totalChanges > rows.length) {
      $("prevSampleMeta").textContent = destTotal > 0
        ? `전체 변동 ${totalChanges.toLocaleString()}건 중 상위 ${rows.length}건 샘플 표시 (삭제·카드해제 우선 포함)`
        : `전체 변동 ${totalChanges.toLocaleString()}건 중 상위 ${rows.length}건 샘플 표시`;
    } else {
      $("prevSampleMeta").textContent = `전체 변동 예정 ${totalChanges.toLocaleString()}건`;
    }

    if (!rows.length) {
      tbody.innerHTML = `<tr><td colspan="7" class="muted" style="text-align:center;">변동 예정 항목이 없습니다.</td></tr>`;
      return;
    }

    tbody.innerHTML = rows
      .map((c) => {
        const [t, cls] = ACTION_BADGES[c.action] || [c.action, "badge-neutral"];
        const cardText = formatCardLabel(c.cardTypes, c.cardLabel);
        return `<tr>
          <td><span class="badge ${cls}">${esc(t)}</span></td>
          <td>${esc(c.sigungu)}</td>
          <td><strong>${esc(c.name)}</strong></td>
          <td>${esc(c.categoryName)} <span class="muted">(${esc(c.rawCategory || "-")})</span></td>
          <td class="cell-ellipsis" title="${esc(c.address)}">${esc(c.address)}</td>
          <td><span class="badge badge-info">${esc(cardText)}</span></td>
          <td class="muted cell-ellipsis" title="${esc(c.detail)}">${esc(c.detail)}</td>
        </tr>`;
      })
      .join("");
  }

  $("prevFilterAllBtn").addEventListener("click", () => {
    state.previewFilterMode = "all";
    renderPreviewSampleTable();
  });
  $("prevFilterDestructiveBtn").addEventListener("click", () => {
    state.previewFilterMode = "destructive";
    renderPreviewSampleTable();
  });

  function renderPreviewRawSamples(data) {
    const rawRows = Array.isArray(data.sampleRawRows) ? data.sampleRawRows : [];
    const headers = Array.isArray(data.headers) ? data.headers : [];
    const colCount = Math.max(headers.length, ...rawRows.map((r) => (Array.isArray(r) ? r.length : 0)), 0);
    const headEl = $("prevRawSampleHead");
    const bodyEl = $("prevRawSampleBody");
    const startRowNo = Number(data.headerRowIndex || 0) + 2;

    if (!rawRows.length || colCount === 0) {
      headEl.innerHTML = "";
      bodyEl.innerHTML = `<tr><td class="muted" style="text-align:center;">표시할 원본 데이터 행이 없습니다.</td></tr>`;
      return;
    }

    const headCells = [`<th class="num">엑셀 행</th>`];
    for (let i = 0; i < colCount; i++) {
      const label = headers[i] ? `[${i}] ${headers[i]}` : `[${i}]`;
      headCells.push(`<th>${esc(label)}</th>`);
    }
    headEl.innerHTML = `<tr>${headCells.join("")}</tr>`;

    bodyEl.innerHTML = rawRows
      .map((row, rIdx) => {
        const cells = [`<td class="num muted">${startRowNo + rIdx}</td>`];
        for (let i = 0; i < colCount; i++) {
          const val = Array.isArray(row) && i < row.length ? row[i] : "";
          cells.push(`<td class="cell-ellipsis" title="${esc(val)}">${esc(val || "-")}</td>`);
        }
        return `<tr>${cells.join("")}</tr>`;
      })
      .join("");
  }

  $("toggleRawSampleBtn").addEventListener("click", () => {
    const wrap = $("prevRawSampleWrap");
    const nextHidden = !wrap.classList.contains("hidden");
    wrap.classList.toggle("hidden", nextHidden);
    $("toggleRawSampleBtn").setAttribute("aria-expanded", String(!nextHidden));
    $("toggleRawSampleBtn").textContent = nextHidden
      ? "원본 시트 미리보기 (상위 10행)"
      : "원본 시트 미리보기 접기";
  });

  function renderPreview(data) {
    state.previewToken = data.previewToken;
    state.previewData = data;
    $("previewCard").classList.remove("hidden");
    $("prevFilename").textContent = data.filename;
    $("prevHeaderRow").value = data.headerRowIndex;
    $("prevRowSummary").value = `데이터 ${data.totalDataRows}행 · 유효 ${data.plan.incomingUniqueCount}곳 · 파일내 중복 ${data.plan.duplicateInFileCount}건`;

    const emptyRows = Number(data.emptyNameRows || 0);
    const emptyBadge = $("prevEmptyNameBadge");
    if (emptyRows > 0) {
      emptyBadge.textContent = `상호 누락 스킵 ${emptyRows.toLocaleString()}행`;
      emptyBadge.title = "상호명 컬럼이 비어 있어 제외된 행 수입니다. 헤더 행이나 상호명 매핑을 확인해 주세요.";
      emptyBadge.classList.remove("hidden");
    } else {
      emptyBadge.classList.add("hidden");
    }
    renderPreviewRawSamples(data);

    const shSel = $("prevSheetSelect");
    shSel.innerHTML = "";
    data.sheetNames.forEach((s) => {
      const opt = document.createElement("option");
      opt.value = s;
      opt.textContent = s;
      if (s === data.selectedSheet) opt.selected = true;
      shSel.appendChild(opt);
    });

    const fieldDefs = [
      ["name", "상호명 *"],
      ["address", "소재지 (주소)"],
      ["address_detail", "상세주소 (보조)"],
      ["sigungu", "시·군"],
      ["raw_category", "업종"],
      ["phone", "전화번호"],
      ["business_no", "사업자등록번호"],
    ];
    const grid = $("colMappingGrid");
    grid.innerHTML = "";
    fieldDefs.forEach(([key, label]) => {
      const wrap = document.createElement("label");
      wrap.className = "field";
      const sp = document.createElement("span");
      sp.textContent = label;
      const sel = document.createElement("select");
      sel.dataset.colField = key;
      const noneOpt = document.createElement("option");
      noneOpt.value = "";
      noneOpt.textContent = "(매핑 안 함)";
      sel.appendChild(noneOpt);
      data.headers.forEach((h, idx) => {
        const opt = document.createElement("option");
        opt.value = String(idx);
        opt.textContent = `[${idx}] ${h}`;
        if (data.columnMapping[key] === idx) opt.selected = true;
        sel.appendChild(opt);
      });
      sel.addEventListener("change", markPreviewStaleIfOpen);
      wrap.appendChild(sp);
      wrap.appendChild(sel);
      grid.appendChild(wrap);
    });

    const p = data.plan;
    const kpis = [
      ["신규 등록", p.addedCount],
      ["카드사 병합", p.mergedCardCount],
      ["정보 수정", p.updatedCount],
      ["삭제 예정", p.removedCount],
      ["카드해제 예정", p.cardStrippedCount || 0],
      ["지오코딩 대상", p.needsGeocodeCount],
      ["중복/동일 스킵", p.skippedCount + p.duplicateInFileCount],
      ["관외 제외", p.excludedOutsideCount],
      ["수동편집 보호", p.lockedProtectedCount],
    ];
    $("previewKpis").innerHTML = kpis
      .map(([lbl, val]) => `<div class="kpi-card"><div class="kpi-label">${esc(lbl)}</div><div class="kpi-value">${Number(val).toLocaleString()}</div></div>`)
      .join("");

    const targetSg = p.targetSigungu || [];
    const targetBar = $("prevTargetSigunguBar");
    if (targetSg.length > 0) {
      const isSync = $("upMergeMode").value === "scoped_sync";
      targetBar.className = `alert ${isSync ? "alert-warn" : "alert-info"}`;
      targetBar.innerHTML = isSync
        ? `<strong>동기화 적용 대상 시·군 (${targetSg.length}곳):</strong> ${esc(targetSg.join(", "))}`
        : `<strong>파일 포함 시·군 (${targetSg.length}곳):</strong> ${esc(targetSg.join(", "))}`;
      targetBar.classList.remove("hidden");
    } else {
      targetBar.classList.add("hidden");
    }

    const sgCountsEntries = Object.entries(p.sigunguCounts || {}).sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0], "ko"));
    const catCounts = Array.isArray(p.categoryCounts) ? p.categoryCounts : [];
    const distBox = $("prevDistBox");
    if (sgCountsEntries.length > 0 || catCounts.length > 0) {
      $("prevSigunguChips").innerHTML = sgCountsEntries.length > 0
        ? sgCountsEntries
            .map(([sg, cnt]) => `<span class="dist-chip dist-chip-static"><span>${esc(sg)}</span><span class="dist-chip-count">${Number(cnt).toLocaleString()}</span></span>`)
            .join("")
        : `<span class="muted">유입 시·군 없음</span>`;

      const incomingTotal = Math.max(0, Number(p.incomingUniqueCount || 0));
      let otherCnt = 0;
      $("prevCategoryChips").innerHTML = catCounts.length > 0
        ? catCounts
            .map((c) => {
              const cnt = Number(c.count || 0);
              const isOther = c.category === "OTHER";
              if (isOther) otherCnt = cnt;
              const pct = incomingTotal > 0 ? Math.round((cnt / incomingTotal) * 100) : 0;
              const warnCls = isOther && incomingTotal >= 5 && pct >= 20 ? " dist-chip-warn" : "";
              return `<span class="dist-chip dist-chip-static${warnCls}"><span>${esc(c.categoryName || c.category)}</span><span class="dist-chip-count">${cnt.toLocaleString()} (${pct}%)</span></span>`;
            })
            .join("")
        : `<span class="muted">분류된 업종 없음</span>`;

      const otherPct = incomingTotal > 0 ? Math.round((otherCnt / incomingTotal) * 100) : 0;
      const otherWarnBadge = $("prevOtherWarnBadge");
      if (incomingTotal >= 5 && otherPct >= 20) {
        otherWarnBadge.textContent = `기타(OTHER) 비중 ${otherPct}% (${otherCnt.toLocaleString()}곳) — 업종 컬럼 매핑 확인 권장`;
        otherWarnBadge.classList.remove("hidden");
      } else {
        otherWarnBadge.classList.add("hidden");
      }
      distBox.classList.remove("hidden");
    } else {
      distBox.classList.add("hidden");
    }

    const mismatchWarn = $("prevCardMismatchWarn");
    const cardScope = $("upCardScope").value;
    const citySet = new Set(state.meta.citySigungu || []);
    const countySet = new Set(state.meta.countySigungu || []);
    if (cardScope === "GWANGJU_BANK") {
      const wrongCounties = targetSg.filter((sg) => countySet.has(sg));
      if (wrongCounties.length > 0) {
        mismatchWarn.innerHTML = `<strong>카드사↔시·군 불일치 주의:</strong> 파일 카드사가 <strong>광주은행 (시 지역)</strong>으로 선택되어 있으나, 군 지역(${wrongCounties.length}곳: ${esc(wrongCounties.join(", "))}) 매장이 포함되어 있습니다. 카드사 구분을 다시 확인해 주세요.`;
        mismatchWarn.classList.remove("hidden");
      } else {
        mismatchWarn.classList.add("hidden");
      }
    } else if (cardScope === "NH_CARD") {
      const wrongCities = targetSg.filter((sg) => citySet.has(sg));
      if (wrongCities.length > 0) {
        mismatchWarn.innerHTML = `<strong>카드사↔시·군 불일치 주의:</strong> 파일 카드사가 <strong>농협카드 (군 지역)</strong>로 선택되어 있으나, 시 지역(${wrongCities.length}곳: ${esc(wrongCities.join(", "))}) 매장이 포함되어 있습니다. 카드사 구분을 다시 확인해 주세요.`;
        mismatchWarn.classList.remove("hidden");
      } else {
        mismatchWarn.classList.add("hidden");
      }
    } else {
      mismatchWarn.classList.add("hidden");
    }

    renderPreviewSampleTable();
    markPreviewStale(false);
  }

  async function recalcPreview({ forceAutoMapping = false, triggerBtn = null } = {}) {
    if (!state.previewToken) return;
    if (!validateUploadOptions()) {
      markPreviewStaleIfOpen();
      return;
    }
    const targetBtn = triggerBtn || $("recalcPreviewBtn");
    await withBusy(targetBtn, "재계산 중...", async () => {
      const selectedSheet = $("prevSheetSelect").value;
      const curHeaderRow = Number($("prevHeaderRow").value || 0);
      const sheetChanged = Boolean(state.previewData && selectedSheet !== state.previewData.selectedSheet);
      const headerRowChanged = Boolean(
        state.previewData && curHeaderRow !== Number(state.previewData.headerRowIndex || 0)
      );

      let headerRowIndex = curHeaderRow;
      let columnMapping = {};
      if (forceAutoMapping || sheetChanged) {
        headerRowIndex = null;
        columnMapping = null;
      } else if (headerRowChanged) {
        columnMapping = null;
      } else {
        document.querySelectorAll("#colMappingGrid select").forEach((sel) => {
          columnMapping[sel.dataset.colField] = sel.value === "" ? null : Number(sel.value);
        });
      }

      const payload = Object.assign(gatherUploadOptions(), {
        previewToken: state.previewToken,
        sheetName: selectedSheet,
        headerRowIndex,
        columnMapping,
      });
      try {
        const data = await api("/api/uploads/preview", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload),
        });
        state.previewFilterMode = "all";
        renderPreview(data);
        if (forceAutoMapping || sheetChanged) {
          showToast("시트 헤더와 컬럼 매핑을 자동 탐지해 재계산했습니다.", "success");
        } else if (headerRowChanged) {
          showToast("변경된 헤더 행 기준으로 컬럼 매핑을 자동 재탐지했습니다.", "success");
        } else {
          showToast("미리보기가 재계산되었습니다.", "success");
        }
      } catch (e) {
        markPreviewStaleIfOpen();
        showToast(e.message, "error");
      }
    });
  }

  $("recalcPreviewBtn").addEventListener("click", () => {
    recalcPreview({ forceAutoMapping: false, triggerBtn: $("recalcPreviewBtn") });
  });
  $("resetMappingBtn").addEventListener("click", () => {
    recalcPreview({ forceAutoMapping: true, triggerBtn: $("resetMappingBtn") });
  });

  $("cancelPreviewBtn").addEventListener("click", () => {
    state.previewToken = "";
    state.previewData = null;
    $("commitPublishAfter").checked = false;
    $("prevRawSampleWrap").classList.add("hidden");
    $("prevDistBox").classList.add("hidden");
    $("prevCardMismatchWarn").classList.add("hidden");
    $("toggleRawSampleBtn").setAttribute("aria-expanded", "false");
    $("toggleRawSampleBtn").textContent = "원본 시트 미리보기 (상위 10행)";
    markPreviewStale(false);
    $("previewCard").classList.add("hidden");
  });

  $("commitUploadBtn").addEventListener("click", async () => {
    if (!state.previewToken) return;
    if (state.jobRunning) {
      showToast("진행 중인 작업이 끝난 뒤 실행해 주세요.", "warn");
      return;
    }
    if (state.previewStale) {
      showToast("옵션 또는 매핑이 변경되었습니다. 먼저 [매핑/옵션 재계산]을 실행하세요.", "warn");
      return;
    }
    const plan = state.previewData?.plan;
    const removed = plan?.removedCount || 0;
    const stripped = plan?.cardStrippedCount || 0;
    const publishAfter = $("commitPublishAfter").checked;
    const isNoOp = (plan?.totalChangeCount || 0) === 0 && (plan?.needsGeocodeCount || 0) === 0;
    if (removed > 0 || stripped > 0 || publishAfter) {
      const targetSg = Array.isArray(plan?.targetSigungu) ? plan.targetSigungu : [];
      const summaryItems = [
        { label: "신규 / 수정 / 카드병합", value: `${(plan?.addedCount || 0).toLocaleString()} / ${(plan?.updatedCount || 0).toLocaleString()} / ${(plan?.mergedCardCount || 0).toLocaleString()}건` },
      ];
      if (removed > 0) {
        summaryItems.push({ label: "삭제 예정 매장", value: `${removed.toLocaleString()}곳`, tone: "danger" });
      }
      if (stripped > 0) {
        summaryItems.push({ label: "지원 카드사 해제 예정", value: `${stripped.toLocaleString()}곳`, tone: "warn" });
      }
      if (targetSg.length > 0) {
        summaryItems.push({ label: `대상 시·군 (${targetSg.length}곳)`, value: targetSg.join(", ") });
      }
      if (publishAfter) {
        summaryItems.push({ label: "자동 앱 번들 배포", value: "반영 직후 즉시 배포", tone: "warn" });
      }
      const ok = await openConfirmModal({
        title: removed > 0 || stripped > 0 ? "파괴적 변경 포함 DB 반영 확인" : "DB 반영 및 즉시 배포 확인",
        message: "아래 변동 요약으로 마스터 DB 반영 및 지오코딩을 실행하시겠습니까?",
        alertText: removed > 0 || stripped > 0
          ? "선택 범위 동기화로 기존 매장이 삭제되거나 지원 카드사가 해제됩니다. (수동편집 보호 매장은 유지)"
          : "반영 및 지오코딩이 완료되면 앱 번들이 자동으로 배포됩니다.",
        alertVariant: removed > 0 ? "alert-error" : "alert-warn",
        summaryItems,
        okText: publishAfter ? "반영 및 즉시 배포 실행" : "DB 반영 실행",
        okVariant: removed > 0 ? "btn-danger" : "btn-primary",
      });
      if (!ok) return;
    } else if (isNoOp) {
      const ok = await openConfirmModal({
        title: "변동 사항 없음 확인",
        message: "신규·수정·카드병합·삭제 및 지오코딩 대상이 모두 0건입니다.\n그래도 빈 업로드 이력을 기록하시겠습니까?",
        alertText: "동일 파일을 중복 업로드했거나 컬럼 매핑이 비어 있을 수 있습니다.",
        alertVariant: "alert-warn",
        summaryItems: [
          { label: "유효 유입 매장", value: `${(plan?.incomingUniqueCount || 0).toLocaleString()}곳` },
          { label: "중복/동일 스킵", value: `${((plan?.skippedCount || 0) + (plan?.duplicateInFileCount || 0)).toLocaleString()}건` },
        ],
        okText: "빈 이력으로 실행",
        okVariant: "btn-primary",
      });
      if (!ok) return;
    }
    await withBusy($("commitUploadBtn"), "반영 요청 중...", async () => {
      try {
        await api("/api/uploads/commit", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            previewToken: state.previewToken,
            publishAfter,
          }),
        });
        state.previewToken = "";
        state.previewData = null;
        $("commitPublishAfter").checked = false;
        $("prevRawSampleWrap").classList.add("hidden");
        $("prevDistBox").classList.add("hidden");
        $("prevCardMismatchWarn").classList.add("hidden");
        $("toggleRawSampleBtn").setAttribute("aria-expanded", "false");
        $("toggleRawSampleBtn").textContent = "원본 시트 미리보기 (상위 10행)";
        markPreviewStale(false);
        $("previewCard").classList.add("hidden");
        showToast("반영 및 지오코딩 작업이 시작되었습니다.", "info");
        await refreshStatus();
        scheduleStatusPoll();
      } catch (e) { showToast(e.message, "error"); }
    });
  });

  function formatSigunguScopeSummary(rawScope) {
    const items = String(rawScope || "")
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);
    if (!items.length) return "";
    if (items.length <= 3) return items.join(", ");
    return `${items.slice(0, 3).join(", ")} 외 ${items.length - 3}곳`;
  }

  async function loadRuns({ _retried = false } = {}) {
    const tbody = $("runsTableBody");
    tbody.innerHTML = `<tr><td colspan="10" class="muted" style="text-align:center;">이력을 불러오는 중...</td></tr>`;
    syncUrlState();
    try {
      const data = await api(`/api/runs?page=${state.runsPage}&pageSize=20`);
      state.runsTotalPages = data.totalPages || 1;
      if (!_retried && data.total > 0 && state.runsPage > state.runsTotalPages) {
        state.runsPage = state.runsTotalPages;
        return loadRuns({ _retried: true });
      }
      state.runsById = new Map((data.items || []).map((r) => [Number(r.id), r]));
      $("runsPageInput").value = String(data.page);
      $("runsPageInput").max = String(state.runsTotalPages);
      $("runsPageInfo").textContent = `/ ${state.runsTotalPages} (총 ${(data.total || 0).toLocaleString()}건)`;
      $("runsFirstBtn").disabled = data.page <= 1;
      $("runsPrevBtn").disabled = data.page <= 1;
      $("runsNextBtn").disabled = data.page >= state.runsTotalPages;
      $("runsLastBtn").disabled = data.page >= state.runsTotalPages;

      if (!data.items.length) {
        tbody.innerHTML = `<tr><td colspan="10" class="muted" style="text-align:center;">이력이 없습니다.</td></tr>`;
        return;
      }
      tbody.innerHTML = data.items
        .map((r) => {
          const typeBadge = r.run_type === "publish"
            ? `<span class="badge badge-success">배포</span>`
            : `<span class="badge badge-info">업로드</span>`;
          const statusBadge = r.status === "failed"
            ? ` <span class="badge badge-danger" title="${esc(r.error_message || "작업 실패")}">실패</span>`
            : (r.status === "running" ? ` <span class="badge badge-warn">진행중</span>` : "");
          const scopeLabel = CARD_SCOPE_LABELS[r.card_scope] || r.card_scope || "-";
          const modeLabel = MERGE_MODE_LABELS[r.merge_mode] || r.merge_mode || "-";
          const subParts = [];
          if (r.status === "failed" && r.error_message) {
            subParts.push(`오류: ${r.error_message}`);
          } else if (r.run_type === "upload") {
            const sgSummary = formatSigunguScopeSummary(r.sigungu_scope);
            if (sgSummary) subParts.push(`대상: ${sgSummary}`);
            const geoFail = Number(r.geocode_failed_count || 0);
            const apiCalls = Number(r.geocode_api_calls || 0);
            const cacheHits = Number(r.geocode_cache_hits || 0);
            if (geoFail > 0 || apiCalls > 0 || cacheHits > 0) {
              subParts.push(`미확인 ${geoFail.toLocaleString()} · API ${apiCalls.toLocaleString()} / 캐시 ${cacheHits.toLocaleString()}`);
            }
          } else if (r.run_type === "publish") {
            subParts.push(
              `활성 ${Number(r.total_active_count || 0).toLocaleString()}곳 · 지도 ${Number(r.geocoded_count || 0).toLocaleString()} / 미확인 ${Number(r.geocode_failed_count || 0).toLocaleString()}`
            );
          }
          const subText = subParts.join(" · ");
          const subHtml = subText
            ? `<div class="cell-sub" title="${esc(subText)}">${esc(subText)}</div>`
            : "";
          return `<tr>
            <td class="num">#${r.id}</td>
            <td style="white-space:nowrap;">${typeBadge}${statusBadge}</td>
            <td><div class="run-file-row"><span class="run-file-name" title="${esc(r.filename)}">${esc(r.filename)}</span>${r.published_version ? `<span class="badge badge-neutral">${esc(r.published_version)}</span>` : ""}</div>${subHtml}</td>
            <td class="muted">${esc(scopeLabel)} / ${esc(modeLabel)}</td>
            <td class="num">+${Number(r.added_count).toLocaleString()}</td>
            <td class="num">${Number(r.updated_count).toLocaleString()}</td>
            <td class="num">${Number(r.merged_card_count).toLocaleString()}</td>
            <td class="num">-${Number(r.removed_count).toLocaleString()}</td>
            <td class="muted" style="white-space:nowrap;">${esc(r.finished_at || r.started_at)}</td>
            <td>${r.run_type === "upload" ? `<button class="btn btn-sm" data-run-id="${r.id}">변동 보기</button>` : "-"}</td>
          </tr>`;
        })
        .join("");
      tbody.querySelectorAll("button[data-run-id]").forEach((b) => {
        b.addEventListener("click", () => {
          state.runChangesRunId = Number(b.dataset.runId);
          state.runChangesPage = 1;
          state.runChangesType = "";
          loadRunChanges({ scrollToBox: true });
        });
      });
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="10" class="muted" style="text-align:center;">이력 조회 실패: ${esc(e.message)}</td></tr>`;
      showToast(`이력 조회 오류: ${e.message}`, "error");
    }
  }

  function renderRunChangeTypeChips() {
    const types = [
      ["", "전체"],
      ["add", "신규"],
      ["restore", "복구"],
      ["merge_card", "카드병합"],
      ["update", "수정"],
      ["card_strip", "카드해제"],
      ["remove", "삭제"],
    ];
    const box = $("runChangeTypeChips");
    box.innerHTML = types
      .map(([code, label]) => `<button type="button" class="btn btn-sm ${state.runChangesType === code ? "btn-primary" : ""}" data-rct="${esc(code)}">${esc(label)}</button>`)
      .join("");
    box.querySelectorAll("button[data-rct]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.runChangesType = btn.dataset.rct;
        state.runChangesPage = 1;
        loadRunChanges();
      });
    });
  }

  async function loadRunChanges({ scrollToBox = false, _retried = false } = {}) {
    if (!state.runChangesRunId) return;
    const runId = state.runChangesRunId;
    const tbody = $("runChangesBody");
    $("runChangesBox").classList.remove("hidden");
    renderRunChangeTypeChips();
    tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">변동 내역을 불러오는 중...</td></tr>`;
    if (scrollToBox) {
      $("runChangesBox").scrollIntoView({ behavior: "smooth", block: "nearest" });
    }
    try {
      const p = new URLSearchParams({
        page: String(state.runChangesPage),
        pageSize: "50",
      });
      if (state.runChangesType) p.set("changeType", state.runChangesType);
      const data = await api(`/api/runs/${runId}/changes?${p.toString()}`);
      state.runChangesTotalPages = data.totalPages || 1;
      if (!_retried && data.total > 0 && state.runChangesPage > state.runChangesTotalPages) {
        state.runChangesPage = state.runChangesTotalPages;
        return loadRunChanges({ scrollToBox: false, _retried: true });
      }
      const runMeta = state.runsById.get(runId);
      const sgMeta = runMeta ? formatSigunguScopeSummary(runMeta.sigungu_scope) : "";
      const metaSuffix = sgMeta ? ` · 대상: ${sgMeta}` : "";
      $("runChangesTitle").textContent = `회차 #${runId} 변동 내역 (${data.total.toLocaleString()}건${metaSuffix})`;
      $("runChangesPageInfo").textContent = `${data.page} / ${state.runChangesTotalPages}`;
      $("runChangesPrevBtn").disabled = data.page <= 1;
      $("runChangesNextBtn").disabled = data.page >= state.runChangesTotalPages;

      if (!data.items.length) {
        tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">해당 조건의 변동 내역이 없습니다.</td></tr>`;
        return;
      }
      const listIds = data.items.map((c) => c.store_id).filter(Boolean);
      tbody.innerHTML = data.items
        .map((c) => {
          const [t, cls] = ACTION_BADGES[c.change_type] || [c.change_type, "badge-neutral"];
          return `<tr class="clickable" data-store-id="${esc(c.store_id)}">
            <td><span class="badge ${cls}">${esc(t)}</span></td>
            <td>${esc(c.sigungu)}</td>
            <td><strong>${esc(c.name)}</strong></td>
            <td class="cell-ellipsis" title="${esc(c.address)}">${esc(c.address)}</td>
            <td>${esc(c.card_summary)}</td>
            <td class="muted cell-ellipsis" title="${esc(c.detail)}">${esc(c.detail)}</td>
          </tr>`;
        })
        .join("");
      tbody.querySelectorAll("tr[data-store-id]").forEach((tr) => {
        tr.addEventListener("click", () => {
          if (tr.dataset.storeId) openStoreDrawer(tr.dataset.storeId, listIds);
        });
      });
      syncActiveRowHighlight();
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">변동 내역 조회 실패: ${esc(e.message)}</td></tr>`;
      showToast(`변동 내역 조회 오류: ${e.message}`, "error");
    }
  }

  $("closeRunChangesBtn").addEventListener("click", () => {
    $("runChangesBox").classList.add("hidden");
    state.runChangesRunId = null;
  });
  $("runChangesPrevBtn").addEventListener("click", () => {
    if (state.runChangesPage > 1) { state.runChangesPage--; loadRunChanges(); }
  });
  $("runChangesNextBtn").addEventListener("click", () => {
    if (state.runChangesPage < state.runChangesTotalPages) { state.runChangesPage++; loadRunChanges(); }
  });
  $("refreshRunsBtn").addEventListener("click", loadRuns);
  $("runsPrevBtn").addEventListener("click", () => { if (state.runsPage > 1) { state.runsPage--; loadRuns(); } });
  $("runsNextBtn").addEventListener("click", () => { if (state.runsPage < state.runsTotalPages) { state.runsPage++; loadRuns(); } });
  bindPaginationJump({
    firstBtnId: "runsFirstBtn",
    lastBtnId: "runsLastBtn",
    inputId: "runsPageInput",
    getPage: () => state.runsPage,
    getTotalPages: () => state.runsTotalPages,
    setPage: (p) => { state.runsPage = p; },
    onLoad: loadRuns,
  });

  // ---------------- 탭 2: 사용처 관리 ----------------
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
      chips.push({ label: `시·군: ${$("stSigungu").value}`, clear: () => { $("stSigungu").value = ""; } });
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
      .map((c, idx) => `<span class="filter-chip">${esc(c.label)} <button type="button" data-fchip-idx="${idx}" aria-label="${esc(c.label)} 해제">×</button></span>`)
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

  function updateStoreBulkUI() {
    const allChecks = Array.from(document.querySelectorAll(".st-chk"));
    const checked = allChecks.filter((c) => c.checked);
    const checkedCount = checked.length;
    const bar = $("stBulkBar");
    bar.classList.toggle("hidden", checkedCount === 0);
    $("stBulkCount").textContent = `현재 페이지 ${checkedCount}건 선택됨`;

    const activeSelected = checked.filter((c) => c.closest("tr")?.dataset.status === "active").length;
    const deletedSelected = checked.filter((c) => c.closest("tr")?.dataset.status === "deleted").length;
    const delBtn = $("stBulkDeleteBtn");
    const restoreBtn = $("stBulkRestoreBtn");
    if (delBtn && delBtn.dataset.busy !== "1") {
      delBtn.disabled = activeSelected === 0;
      delBtn.title = activeSelected === 0 ? "선택한 항목 중 등록(Active) 상태 매장이 없습니다." : "";
    }
    if (restoreBtn && restoreBtn.dataset.busy !== "1") {
      restoreBtn.disabled = deletedSelected === 0;
      restoreBtn.title = deletedSelected === 0 ? "선택한 항목 중 삭제(Deleted) 상태 매장이 없습니다." : "";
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
        summaryItems.push({
          label: skippedReason,
          value: `${skippedCount.toLocaleString()}건`,
        });
      }
      if (lockedCount > 0) {
        summaryItems.push({
          label: "수동편집 보호(🔒) 포함",
          value: `${lockedCount.toLocaleString()}건`,
          tone: "warn",
        });
      }
      if (confirmOpts.targetLabel) {
        summaryItems.push({
          label: "변경 값",
          value: confirmOpts.targetLabel,
        });
      }
      const ok = await openConfirmModal({
        title: confirmOpts.title || "일괄 처리 확인",
        message: confirmOpts.message || `선택한 ${ids.length}개 사용처에 일괄 작업을 실행하시겠습니까?`,
        alertText: typeof confirmOpts.alertText === "function"
          ? confirmOpts.alertText({ count: ids.length, lockedCount, skippedCount })
          : (confirmOpts.alertText || ""),
        alertVariant: confirmOpts.alertVariant || "alert-warn",
        summaryItems,
        okText: confirmOpts.okText || "일괄 실행",
        okVariant: confirmOpts.okVariant || "btn-primary",
      });
      if (!ok) return;
    }

    await withBusy(btn, "처리 중...", async () => {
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
        await Promise.all([refreshStatus(), loadStores()]);
      } catch (e) {
        showToast(`일괄 처리 오류: ${e.message}`, "error");
      }
    });
  }

  $("stSelectAll").addEventListener("change", () => {
    document.querySelectorAll(".st-chk").forEach((c) => { c.checked = $("stSelectAll").checked; });
    updateStoreBulkUI();
  });
  $("stBulkClearBtn").addEventListener("click", () => {
    document.querySelectorAll(".st-chk").forEach((c) => { c.checked = false; });
    updateStoreBulkUI();
  });
  $("stBulkCategorySelect").addEventListener("change", updateStoreBulkUI);
  $("stBulkCardSelect").addEventListener("change", updateStoreBulkUI);

  $("stBulkDeleteBtn").addEventListener("click", () =>
    runStoreBulkAction($("stBulkDeleteBtn"), "delete", null, {
      title: "사용처 일괄 삭제 확인",
      message: "선택한 등록(Active) 사용처를 삭제 처리합니다. 삭제된 매장은 다음 번들 배포 시 앱에서 제외됩니다.",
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
      alertText: "수동편집 보호를 끄면 이후 시·군청 엑셀 동기화 업로드 시 수작업으로 수정한 정보가 덮어씌워지거나 삭제될 수 있습니다.",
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
      alertText: ids.length > MAX_BATCH_REGEOCODE
        ? `일괄 재지오코딩은 1회 최대 ${MAX_BATCH_REGEOCODE}건까지 실행됩니다. 선택 ${ids.length}건 중 상위 ${effCount}건만 처리됩니다.`
        : "",
      alertVariant: "alert-warn",
      summaryItems: [
        { label: "선택 매장", value: `${ids.length.toLocaleString()}건` },
        { label: "실제 실행 건수", value: `${effCount.toLocaleString()}건` },
      ],
      okText: `${effCount}건 재지오코딩 시작`,
      okVariant: "btn-primary",
    });
    if (!ok) return;
    await withBusy($("stBulkRegeocodeBtn"), "요청 중...", async () => {
      try {
        await api("/api/geocode-failures/retry", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ storeIds: ids }),
        });
        showToast(`${effCount}건 일괄 재지오코딩을 시작했습니다.`, "info");
        await refreshStatus();
        scheduleStatusPoll();
      } catch (e) {
        showToast(e.message, "error");
      }
    });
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

  async function loadStores({ _retried = false } = {}) {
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
      const data = await api(`/api/stores?${params.toString()}`);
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
          updateDrawerNav();
        }
        tbody.innerHTML = `<tr><td colspan="8" class="muted" style="text-align:center;">검색 결과가 없습니다.</td></tr>`;
        updateStoreBulkUI();
        return [];
      }
      const listIds = data.items.map((s) => s.id);
      if (state.activeTab === "stores" && !$("drawerOverlay").classList.contains("hidden")) {
        state.currentListIds = listIds;
        updateDrawerNav();
      }
      tbody.innerHTML = data.items
        .map((s) => {
          const geoBadge = s.latitude != null
            ? (s.isManualCoord ? `<span class="badge badge-info">수동좌표</span>` : `<span class="badge badge-success">확인</span>`)
            : `<span class="badge badge-danger">미확인</span>`;
          const stBadge = s.status === "active"
            ? `<span class="badge badge-success">등록</span>`
            : `<span class="badge badge-neutral">삭제</span>`;
          const lockIcon = s.isManualLocked ? " 🔒" : "";
          const updatedShort = formatShortDate(s.lastUpdatedAt);
          const rawCatHtml = s.rawCategory && s.rawCategory !== s.categoryName
            ? `<div class="cell-sub" title="원본 업종: ${esc(s.rawCategory)}">${esc(s.rawCategory)}</div>`
            : "";
          const phoneHtml = s.phone
            ? `<div class="cell-sub" title="전화번호: ${esc(s.phone)}">☎ ${esc(s.phone)}</div>`
            : "";
          return `<tr class="clickable" data-store-id="${esc(s.id)}" data-status="${esc(s.status)}" data-locked="${s.isManualLocked ? "1" : "0"}">
            <td onclick="event.stopPropagation()"><input type="checkbox" class="st-chk" value="${esc(s.id)}"></td>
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
      tbody.querySelectorAll("tr[data-store-id]").forEach((tr) => {
        tr.addEventListener("click", () => openStoreDrawer(tr.dataset.storeId, listIds));
      });
      bindShiftRangeSelect(tbody, ".st-chk", updateStoreBulkUI);
      updateStoreBulkUI();
      syncActiveRowHighlight();
      return listIds;
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="8" class="muted" style="text-align:center;">사용처 조회 실패: ${esc(e.message)}</td></tr>`;
      showToast(`사용처 조회 오류: ${e.message}`, "error");
      updateStoreBulkUI();
      return null;
    }
  }

  $("stSearchBtn").addEventListener("click", () => { state.storesPage = 1; loadStores(); });
  $("stQuery").addEventListener("keydown", (e) => { if (e.key === "Enter") { state.storesPage = 1; loadStores(); } });
  ["stSigungu", "stCategory", "stCardType", "stStatus", "stGeocode", "stManualLocked"].forEach((id) => {
    $(id).addEventListener("change", () => { state.storesPage = 1; loadStores(); });
  });
  $("stResetBtn").addEventListener("click", () => {
    ["stQuery", "stSigungu", "stCategory", "stCardType", "stGeocode", "stManualLocked"].forEach((id) => { $(id).value = ""; });
    $("stStatus").value = "active";
    state.storesSortBy = "";
    state.storesSortDir = "";
    state.storesPage = 1;
    loadStores();
  });
  $("stPrevBtn").addEventListener("click", () => { if (state.storesPage > 1) { state.storesPage--; loadStores(); } });
  $("stNextBtn").addEventListener("click", () => { if (state.storesPage < state.storesTotalPages) { state.storesPage++; loadStores(); } });
  $("stPageSize").addEventListener("change", () => { state.storesPage = 1; loadStores(); });
  bindPaginationJump({
    firstBtnId: "stFirstBtn",
    lastBtnId: "stLastBtn",
    inputId: "stPageInput",
    getPage: () => state.storesPage,
    getTotalPages: () => state.storesTotalPages,
    setPage: (p) => { state.storesPage = p; },
    onLoad: loadStores,
  });

  $("exportCsvBtn").addEventListener("click", () => {
    const p = storeFilterQuery();
    p.set("format", "csv");
    downloadFile(`/api/stores/export?${p.toString()}`, $("exportCsvBtn"), "jeonnam_culture_stores.csv");
  });
  $("exportXlsxBtn").addEventListener("click", () => {
    const p = storeFilterQuery();
    p.set("format", "xlsx");
    downloadFile(`/api/stores/export?${p.toString()}`, $("exportXlsxBtn"), "jeonnam_culture_stores.xlsx");
  });

  // 사용처 직접 추가 모달
  function isAddModalDirty() {
    if ($("addStoreOverlay").classList.contains("hidden")) return false;
    return ["addName", "addRawCategory", "addAddress", "addPhone", "addBizNo", "addLat", "addLng"]
      .some((id) => $(id).value.trim() !== "");
  }

  function closeAddModal({ force = false } = {}) {
    if (!force && isAddModalDirty()) {
      if (!confirm("입력 중인 사용처 정보가 있습니다. 창을 닫으시겠습니까?")) return;
    }
    $("addStoreOverlay").classList.add("hidden");
  }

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
    const coordCheck = validateManualCoords($("addLat").value, $("addLng").value, { allowEmpty: true });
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
        await Promise.all([refreshStatus(), loadStores()]);
        if (createdStore && createdStore.latitude == null) {
          showToast(
            "사용처가 등록되었으나 자동 지오코딩에 실패했습니다. 드로어에서 주소·좌표를 보정해 주세요.",
            "warn"
          );
          openStoreDrawer(createdStore.id, [createdStore.id]);
        } else {
          showToast("사용처가 등록되었습니다. (위치 좌표 확인 완료)", "success");
        }
      } catch (err) { showToast(err.message, "error"); }
    });
  });

  // ---------------- 우측 상세/편집 드로어 ----------------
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

  function isDrawerDirty() {
    return isDrawerBasicDirty() || isDrawerCoordDirty();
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

  function confirmDiscardDrawer() {
    if (!isDrawerDirty()) return true;
    return confirm("저장하지 않은 변경 사항이 있습니다. 변경 내용을 버리고 이동/닫기 하시겠습니까?");
  }

  [
    "drName", "drSigungu", "drCategory", "drRawCategory", "drAddress",
    "drPhone", "drBizNo", "drGj", "drNh", "drLocked",
    "drLat", "drLng", "drCoordMemo",
  ].forEach((id) => {
    const el = $(id);
    if (!el) return;
    el.addEventListener("input", updateDrawerDirtyUI);
    el.addEventListener("change", updateDrawerDirtyUI);
  });

  function updateDrawerNav() {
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

  if (localStorage.getItem("culturemap_admin_dr_autonext") === "1") {
    $("drAutoNext").checked = true;
  }
  $("drAutoNext").addEventListener("change", () => {
    localStorage.setItem("culturemap_admin_dr_autonext", $("drAutoNext").checked ? "1" : "0");
  });

  async function reloadActiveStoreList() {
    if (state.activeTab === "stores") return loadStores();
    if (state.activeTab === "failures") return loadFailures();
    return null;
  }

  function maybeAutoAdvanceDrawer({ prevId = "", prevIdx = -1, reloadedIds = null, ignoreBasicDirty = false } = {}) {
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
  $("drHistoryToggleBtn").addEventListener("click", () => {
    const isHidden = $("drHistoryWrap").classList.contains("hidden");
    setDrawerHistoryExpanded(isHidden);
  });
  if (localStorage.getItem("culturemap_admin_dr_history_open") === "1") {
    setDrawerHistoryExpanded(true);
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

  $("drCoordMemo").addEventListener("input", () => {
    const memoEl = $("drCoordMemo");
    if (memoEl.dataset.autoValue && memoEl.value.trim() !== memoEl.dataset.autoValue) {
      delete memoEl.dataset.autoValue;
    }
  });

  async function searchDrawerCandidates() {
    if (!state.currentStore) return;
    const query = $("drCandidateQuery").value.trim();
    if (!query) {
      showToast("검색할 상호명 또는 주소를 입력해 주세요.", "warn");
      $("drCandidateQuery").focus();
      return;
    }
    const statusEl = $("drCandidateStatus");
    const listEl = $("drCandidateList");
    await withBusy($("drCandidateSearchBtn"), "검색 중...", async () => {
      try {
        const p = new URLSearchParams({
          q: query,
          sigungu: $("drSigungu").value || state.currentStore.sigungu || "",
          limit: "5",
        });
        const data = await api(`/api/geocode/candidates?${p.toString()}`);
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
            const srcBadge = item.source === "address"
              ? `<span class="badge badge-neutral">주소</span>`
              : `<span class="badge badge-info">장소</span>`;
            const outBadge = item.inJeonnam
              ? ""
              : ` <span class="badge badge-warn">전남 범위 밖</span>`;
            const addrLine = item.roadAddress || item.lotAddress || item.address || "-";
            const subLot = item.roadAddress && item.lotAddress && item.roadAddress !== item.lotAddress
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
            const c = items[Number(btn.dataset.candApplyBoth)];
            if (!c) return;
            $("drLat").value = String(c.latitude);
            $("drLng").value = String(c.longitude);
            if (c.address) $("drAddress").value = c.address;
            applyCandidateCoordMemo(c);
            updateDrawerDirtyUI();
            showToast("후보 좌표와 주소가 입력되었습니다. [변경 전체 저장]으로 한 번에 저장하세요.", "info");
          });
        });
        listEl.classList.remove("hidden");
      } catch (err) {
        statusEl.textContent = `후보 검색 오류: ${err.message}`;
        statusEl.classList.remove("hidden");
        listEl.classList.add("hidden");
        showToast(err.message, "error");
      }
    });
  }

  $("drCandidateSearchBtn").addEventListener("click", searchDrawerCandidates);
  $("drCandidateQuery").addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      e.preventDefault();
      searchDrawerCandidates();
    }
  });

  async function openStoreDrawer(storeId, listIds, { scrollRow = false } = {}) {
    if (Array.isArray(listIds)) state.currentListIds = listIds;
    try {
      const data = await api(`/api/stores/${encodeURIComponent(storeId)}`);
      state.activeStoreId = data.store.id;
      $("drAddressChangedAlert").classList.add("hidden");
      $("drManualCoordKeepAlert").classList.add("hidden");
      resetDrawerCandidateSearch(data.store);
      fillDrawer(data.store);
      $("drawerOverlay").classList.remove("hidden");
      updateDrawerDirtyUI();
      syncActiveRowHighlight({ scrollIntoView: scrollRow });
    } catch (e) {
      showToast(`상세 조회 오류: ${e.message}`, "error");
    }
  }

  function fillDrawer(s, { preserveBasic = false, preserveCoord = false } = {}) {
    state.currentStore = s;
    $("drTitle").textContent = s.name;
    $("drSubMeta").textContent = `ID: ${s.id} · 등록: ${s.firstSeenAt} · 출처: ${s.sourceNote || "-"}`;

    if (!preserveBasic) {
      $("drName").value = s.name;
      $("drSigungu").value = s.sigungu;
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

    $("drGeoInfo").textContent = s.latitude != null
      ? `좌표 확인됨 (${s.geocodeStage || "geocoded"} · ${s.geocodeMatchedQuery || ""})`
      : `위치 미확인 (${s.geocodeFailReasonLabel || "대기 중"}: ${s.geocodeFailReasonDetail || ""})`;

    const queries = Array.isArray(s.attemptedQueries) ? s.attemptedQueries : [];
    const qBox = $("drAttemptedQueriesBox");
    const qList = $("drAttemptedQueriesList");
    if (queries.length > 0 && s.latitude == null) {
      qList.innerHTML = queries
        .map((q) => `<button type="button" class="attempted-query-chip" data-copy-q="${esc(q)}" title="클릭하여 복사: ${esc(q)}">${esc(q)}</button>`)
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

    const clearCoordBtn = $("drClearCoordBtn");
    if (clearCoordBtn && clearCoordBtn.dataset.busy !== "1") {
      clearCoordBtn.disabled = !s.isManualCoord;
      clearCoordBtn.title = s.isManualCoord
        ? "수동으로 지정한 좌표를 해제합니다."
        : "수동 지정 좌표가 있는 매장에서만 해제할 수 있습니다.";
    }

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

  function closeDrawer() {
    if (!confirmDiscardDrawer()) return;
    $("drawerOverlay").classList.add("hidden");
    $("drAddressChangedAlert").classList.add("hidden");
    $("drManualCoordKeepAlert").classList.add("hidden");
    state.currentStore = null;
    state.drawerInitialBasic = "";
    state.drawerInitialCoord = "";
    updateDrawerDirtyUI();
  }

  $("drCloseBtn").addEventListener("click", closeDrawer);
  $("drawerOverlay").addEventListener("click", (e) => {
    if (e.target === $("drawerOverlay")) closeDrawer();
  });

  function navigateDrawer(delta) {
    const idx = state.currentListIds.indexOf(state.currentStore?.id);
    const nextIdx = idx + delta;
    if (idx < 0 || nextIdx < 0 || nextIdx >= state.currentListIds.length) return;
    if (confirmDiscardDrawer()) {
      openStoreDrawer(state.currentListIds[nextIdx], null, { scrollRow: true });
    }
  }

  $("drPrevBtn").addEventListener("click", () => navigateDrawer(-1));
  $("drNextBtn").addEventListener("click", () => navigateDrawer(1));

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      if (!$("confirmOverlay").classList.contains("hidden")) {
        closeConfirmModal(false);
      } else if (!$("addStoreOverlay").classList.contains("hidden")) {
        closeAddModal();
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
    if (isDrawerDirty() || isPolicyDirty() || isAddModalDirty()) {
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

  // "34.9506, 127.4872" 형태 좌표 붙여넣기 자동 분리
  bindCoordPaste($("drLat"), $("drLng"), updateDrawerDirtyUI);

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
    const prevAddress = state.currentStore.address || "";
    const hadCoord = state.currentStore.latitude != null;
    const coordDirty = isDrawerCoordDirty();
    let result = { ok: false };

    await withBusy($("drSaveBasicBtn"), "저장 중...", async () => {
      try {
        const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}`, {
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
        fillDrawer(res.store, { preserveCoord: coordDirty });

        const addressChanged = res.store.address !== prevAddress;
        const addressChangedAndCleared =
          addressChanged &&
          res.store.latitude == null &&
          !res.store.isManualCoord;
        const addressChangedWithManualCoord =
          addressChanged && Boolean(res.store.isManualCoord);

        if (!silentSuccess) {
          $("drManualCoordKeepAlert").classList.toggle("hidden", !addressChangedWithManualCoord);
          if (addressChangedAndCleared) {
            $("drAddressChangedAlert").classList.remove("hidden");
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
              coordDirty
                ? "기본 정보가 저장되었습니다. 입력 중인 수동 좌표는 유지되었습니다."
                : "기본 정보가 저장되었습니다.",
              "success"
            );
          }
        }

        if (!skipReload) {
          refreshStatus();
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
  } = {}) {
    if (!state.currentStore) return { ok: false };
    const coordCheck = preValidatedCoords || validateManualCoords($("drLat").value, $("drLng").value, { allowEmpty: false });
    if (!coordCheck.ok) return { ok: false };
    const basicDirty = isDrawerBasicDirty();
    const prevId = state.currentStore.id;
    const prevIdx = state.currentListIds.indexOf(prevId);
    let result = { ok: false };

    await withBusy($("drSaveCoordBtn"), "저장 중...", async () => {
      try {
        const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}/coordinates`, {
          method: "PUT",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            latitude: coordCheck.lat,
            longitude: coordCheck.lng,
            memo: $("drCoordMemo").value.trim(),
          }),
        });
        $("drAddressChangedAlert").classList.add("hidden");
        $("drManualCoordKeepAlert").classList.add("hidden");
        fillDrawer(res.store, { preserveBasic: basicDirty });
        if (!silentSuccess) {
          showToast(
            basicDirty
              ? "수동 좌표가 저장되었습니다. 수정 중인 기본 정보는 유지되었습니다."
              : "수동 좌표가 저장되었습니다.",
            "success"
          );
        }
        let reloadedIds = null;
        if (!skipReload) {
          refreshStatus();
          reloadedIds = await reloadActiveStoreList();
        }
        if (!skipAutoNext) {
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
    const coordCheck = validateManualCoords($("drLat").value, $("drLng").value, { allowEmpty: false });
    if (!coordCheck.ok) return;

    const prevId = state.currentStore.id;
    const prevIdx = state.currentListIds.indexOf(prevId);
    await withBusy($("drSaveAllBtn"), "전체 저장 중...", async () => {
      const basicRes = await saveDrawerBasicInfo({ silentSuccess: true, skipReload: true });
      if (!basicRes.ok) return;
      const coordRes = await saveDrawerCoord({
        silentSuccess: true,
        skipReload: true,
        skipAutoNext: true,
        preValidatedCoords: coordCheck,
      });
      refreshStatus();
      const reloadedIds = await reloadActiveStoreList();
      if (!coordRes.ok) {
        showToast("기본 정보는 저장되었으나 수동 좌표 저장에 실패했습니다.", "warn");
        return;
      }
      showToast("기본 정보와 수동 좌표가 모두 저장되었습니다.", "success");
      maybeAutoAdvanceDrawer({ prevId, prevIdx, reloadedIds });
    });
  }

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
    const isDelete = state.currentStore.status === "active";
    if (isDelete) {
      const ok = await openConfirmModal({
        title: "사용처 삭제 확인",
        message: `'${state.currentStore.name}' 사용처를 삭제 처리하시겠습니까?`,
        alertText: state.currentStore.isManualLocked
          ? "수동편집 보호(🔒)가 설정된 매장입니다. 삭제 후에도 목록에서 복구할 수 있습니다."
          : "",
        alertVariant: "alert-warn",
        okText: "삭제 처리",
        okVariant: "btn-danger",
      });
      if (!ok) return;
    }
    const sid = state.currentStore.id;
    const prevIdx = state.currentListIds.indexOf(sid);
    const basicDirty = isDrawerBasicDirty();
    const coordDirty = isDrawerCoordDirty();
    await withBusy($("drDeleteRestoreBtn"), isDelete ? "삭제 중..." : "복구 중...", async () => {
      try {
        const res = isDelete
          ? await api(`/api/stores/${encodeURIComponent(sid)}`, { method: "DELETE" })
          : await api(`/api/stores/${encodeURIComponent(sid)}/restore`, { method: "POST" });
        fillDrawer(res.store, { preserveBasic: basicDirty, preserveCoord: coordDirty });
        showToast(res.store.status === "active" ? "사용처가 복구되었습니다." : "사용처가 삭제 처리되었습니다.", "success");
        refreshStatus();
        const reloadedIds = await reloadActiveStoreList();
        if (isDelete && state.activeTab === "failures" && !basicDirty && !coordDirty) {
          maybeAutoAdvanceDrawer({ prevId: sid, prevIdx, reloadedIds });
        }
      } catch (err) { showToast(err.message, "error"); }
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
    const ok = await openConfirmModal({
      title: "수동 좌표 해제 확인",
      message: `'${state.currentStore.name}'의 수동 지정 좌표를 해제하시겠습니까?`,
      alertText: "해제 후 위치 미확인 상태로 변경되며, 필요 시 재지오코딩을 실행해야 합니다.",
      alertVariant: "alert-warn",
      okText: "수동 좌표 해제",
      okVariant: "btn-danger",
    });
    if (!ok) return;
    const basicDirty = isDrawerBasicDirty();
    await withBusy($("drClearCoordBtn"), "해제 중...", async () => {
      try {
        const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}/coordinates`, { method: "DELETE" });
        $("drManualCoordKeepAlert").classList.add("hidden");
        fillDrawer(res.store, { preserveBasic: basicDirty });
        showToast("수동 좌표가 해제되었습니다.", "info");
        refreshStatus();
        if (state.activeTab === "stores") loadStores();
        if (state.activeTab === "failures") loadFailures();
      } catch (err) { showToast(err.message, "error"); }
    });
    if (state.currentStore) {
      $("drClearCoordBtn").disabled = !state.currentStore.isManualCoord;
      $("drClearCoordBtn").title = state.currentStore.isManualCoord
        ? "수동으로 지정한 좌표를 해제합니다."
        : "수동 지정 좌표가 있는 매장에서만 해제할 수 있습니다.";
    }
  });

  async function executeSingleRegeocode(triggerBtn) {
    if (!state.currentStore) return;
    if (isDrawerBasicDirty()) {
      const saveFirst = await openConfirmModal({
        title: "미저장 기본 정보 확인",
        message: "수정 중인 기본 정보(주소·상호명 등)가 아직 저장되지 않았습니다.\n먼저 저장한 뒤 수정된 정보로 재지오코딩을 실행할까요?",
        alertText: "저장하지 않고 재지오코딩하면 변경 전 DB 주소로 조회됩니다.",
        alertVariant: "alert-warn",
        okText: "저장 후 재지오코딩",
        okVariant: "btn-primary",
      });
      if (!saveFirst) return;
      const saved = await saveDrawerBasicInfo({ silentSuccess: true, skipReload: true });
      if (!saved.ok) return;
    }
    const basicDirty = isDrawerBasicDirty();
    const prevId = state.currentStore.id;
    const prevIdx = state.currentListIds.indexOf(prevId);
    await withBusy(triggerBtn, "지오코딩 중...", async () => {
      try {
        const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}/regeocode`, { method: "POST" });
        fillDrawer(res.store, { preserveBasic: basicDirty });
        showToast(
          res.geocoded ? `지오코딩 성공 (${res.stage})` : `지오코딩 실패: ${res.detail}`,
          res.geocoded ? "success" : "warn"
        );
        refreshStatus();
        const reloadedIds = await reloadActiveStoreList();
        if (res.geocoded) {
          maybeAutoAdvanceDrawer({ prevId, prevIdx, reloadedIds });
        }
      } catch (err) { showToast(err.message, "error"); }
    });
  }

  $("drRegeocodeBtn").addEventListener("click", () => executeSingleRegeocode($("drRegeocodeBtn")));
  $("drQuickRegeocodeBtn").addEventListener("click", () => executeSingleRegeocode($("drQuickRegeocodeBtn")));

  // ---------------- 탭 3: 지오코딩 실패 ----------------
  function updateFailureSelectionUI() {
    const allChecks = Array.from(document.querySelectorAll(".fl-chk"));
    const checkedCount = allChecks.filter((c) => c.checked).length;
    const btn = $("batchRegeocodeBtn");
    btn.textContent = checkedCount > 0
      ? `선택 ${checkedCount}건 일괄 재시도`
      : "선택 항목 일괄 재시도 (0건)";
    btn.disabled = checkedCount === 0 || state.jobRunning;

    const delBtn = $("batchDeleteFailuresBtn");
    if (delBtn && delBtn.dataset.busy !== "1") {
      delBtn.textContent = checkedCount > 0
        ? `선택 ${checkedCount}건 일괄 삭제`
        : "선택 일괄 삭제 (0건)";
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

  async function loadFailures({ _retried = false } = {}) {
    const tbody = $("failuresTableBody");
    tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">지오코딩 실패 목록을 불러오는 중...</td></tr>`;
    $("flSelectAll").checked = false;
    $("flSelectAll").indeterminate = false;
    syncUrlState();
    try {
      const p = new URLSearchParams();
      if (state.failureReasonFilter) p.set("reasonCode", state.failureReasonFilter);
      if ($("flSigungu").value) p.set("sigungu", $("flSigungu").value);
      if ($("flQuery").value.trim()) p.set("q", $("flQuery").value.trim());
      p.set("page", String(state.failuresPage));
      const data = await api(`/api/geocode-failures?${p.toString()}`);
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
      chips.innerHTML = `<button class="btn btn-sm ${!state.failureReasonFilter ? "btn-primary" : ""}" data-rc="">전체</button>` +
        data.reasonSummary.map((r) => `<button class="btn btn-sm ${state.failureReasonFilter === r.code ? "btn-primary" : ""}" data-rc="${esc(r.code)}">${esc(r.label)} (${r.count})</button>`).join("");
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
          updateDrawerNav();
        }
        tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">지오코딩 실패 항목이 없습니다.</td></tr>`;
        updateFailureSelectionUI();
        return [];
      }
      const listIds = data.items.map((f) => f.storeId);
      if (state.activeTab === "failures" && !$("drawerOverlay").classList.contains("hidden")) {
        state.currentListIds = listIds;
        updateDrawerNav();
      }
      tbody.innerHTML = data.items
        .map((f) => {
          const allQueries = (f.attemptedQueries || []).join(" / ");
          const displayQueries = (f.attemptedQueries || []).slice(0, 2).join(" / ");
          const extraQueryCount = Math.max(0, (f.attemptedQueries || []).length - 2);
          const querySummary = extraQueryCount > 0 ? `${displayQueries} (+${extraQueryCount})` : displayQueries;
          const lockIcon = f.isManualLocked ? " 🔒" : "";
          const reasonDetailHtml = f.reasonDetail
            ? `<div class="muted cell-ellipsis" style="font-size:11px; max-width:220px;" title="${esc(f.reasonDetail)}">${esc(f.reasonDetail)}</div>`
            : "";
          return `<tr class="clickable" data-store-id="${esc(f.storeId)}" data-locked="${f.isManualLocked ? "1" : "0"}">
            <td onclick="event.stopPropagation()"><input type="checkbox" class="fl-chk" value="${esc(f.storeId)}"></td>
            <td>${esc(f.sigungu)}</td>
            <td><strong>${esc(f.name)}</strong>${lockIcon}</td>
            <td class="cell-ellipsis" title="${esc(f.address)}">${esc(f.address)}</td>
            <td><span class="badge badge-danger" title="${esc(f.reasonDetail || f.reasonLabel)}">${esc(f.reasonLabel)}</span>${reasonDetailHtml}</td>
            <td class="muted cell-ellipsis" title="${esc(allQueries || "-")}">${esc(querySummary || "-")}</td>
          </tr>`;
        })
        .join("");
      tbody.querySelectorAll("tr[data-store-id]").forEach((tr) => {
        tr.addEventListener("click", () => openStoreDrawer(tr.dataset.storeId, listIds));
      });
      bindShiftRangeSelect(tbody, ".fl-chk", updateFailureSelectionUI);
      updateFailureSelectionUI();
      syncActiveRowHighlight();
      return listIds;
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">실패 목록 조회 오류: ${esc(e.message)}</td></tr>`;
      showToast(`지오코딩 실패 조회 오류: ${e.message}`, "error");
      updateFailureSelectionUI();
      return null;
    }
  }

  $("flSelectAll").addEventListener("change", () => {
    document.querySelectorAll(".fl-chk").forEach((c) => { c.checked = $("flSelectAll").checked; });
    updateFailureSelectionUI();
  });
  $("flSearchBtn").addEventListener("click", () => { state.failuresPage = 1; loadFailures(); });
  $("flResetBtn").addEventListener("click", () => {
    $("flQuery").value = "";
    $("flSigungu").value = "";
    state.failureReasonFilter = "";
    state.failuresPage = 1;
    loadFailures();
  });
  $("flQuery").addEventListener("keydown", (e) => { if (e.key === "Enter") { state.failuresPage = 1; loadFailures(); } });
  $("flSigungu").addEventListener("change", () => { state.failuresPage = 1; loadFailures(); });
  function failureFilterQuery() {
    const p = new URLSearchParams();
    if (state.failureReasonFilter) p.set("reasonCode", state.failureReasonFilter);
    if ($("flSigungu").value) p.set("sigungu", $("flSigungu").value);
    if ($("flQuery").value.trim()) p.set("q", $("flQuery").value.trim());
    return p;
  }

  $("flExportCsvBtn").addEventListener("click", () => {
    const p = failureFilterQuery();
    p.set("format", "csv");
    downloadFile(
      `/api/geocode-failures/export?${p.toString()}`,
      $("flExportCsvBtn"),
      "jeonnam_culture_geocode_failures.csv"
    );
  });
  $("flExportXlsxBtn").addEventListener("click", () => {
    const p = failureFilterQuery();
    p.set("format", "xlsx");
    downloadFile(
      `/api/geocode-failures/export?${p.toString()}`,
      $("flExportXlsxBtn"),
      "jeonnam_culture_geocode_failures.xlsx"
    );
  });

  $("refreshFailuresBtn").addEventListener("click", loadFailures);
  $("flPrevBtn").addEventListener("click", () => { if (state.failuresPage > 1) { state.failuresPage--; loadFailures(); } });
  $("flNextBtn").addEventListener("click", () => { if (state.failuresPage < state.failuresTotalPages) { state.failuresPage++; loadFailures(); } });
  bindPaginationJump({
    firstBtnId: "flFirstBtn",
    lastBtnId: "flLastBtn",
    inputId: "flPageInput",
    getPage: () => state.failuresPage,
    getTotalPages: () => state.failuresTotalPages,
    setPage: (p) => { state.failuresPage = p; },
    onLoad: loadFailures,
  });

  $("batchRegeocodeBtn").addEventListener("click", async () => {
    if (state.jobRunning) {
      showToast("이미 다른 작업이 실행 중입니다.", "warn");
      return;
    }
    const ids = Array.from(document.querySelectorAll(".fl-chk:checked")).map((c) => c.value);
    if (!ids.length) { showToast("재시도할 매장을 먼저 선택하세요.", "warn"); return; }
    const effCount = Math.min(ids.length, MAX_BATCH_REGEOCODE);
    await withBusy($("batchRegeocodeBtn"), "요청 중...", async () => {
      try {
        await api("/api/geocode-failures/retry", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ storeIds: ids }),
        });
        showToast(`${effCount}건 일괄 재지오코딩을 시작했습니다.`, "info");
        await refreshStatus();
        scheduleStatusPoll();
      } catch (e) { showToast(e.message, "error"); }
    });
    updateFailureSelectionUI();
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
      alertText: lockedCount > 0
        ? `수동편집 보호(🔒) 매장 ${lockedCount}건이 포함되어 있습니다. 일괄 삭제 시 해당 매장도 삭제 상태로 변경됩니다.`
        : "폐업·관외·오타 매장을 일괄 정리할 때 사용하세요.",
      alertVariant: "alert-error",
      summaryItems,
      okText: `${ids.length}건 일괄 삭제`,
      okVariant: "btn-danger",
    });
    if (!ok) return;

    await withBusy($("batchDeleteFailuresBtn"), "삭제 중...", async () => {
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
        await Promise.all([refreshStatus(), loadFailures()]);
      } catch (e) {
        showToast(`일괄 삭제 오류: ${e.message}`, "error");
      }
    });
    updateFailureSelectionUI();
  });

  // ---------------- 탭 4: 정책·공지 설정 ----------------
  function getPolicySnapshot() {
    return JSON.stringify({
      year: $("polYear").value,
      amount: $("polAmount").value.trim(),
      deadline: $("polDeadline").value,
      period: $("polPeriod").value.trim(),
      banner: $("polBanner").value.trim(),
      gov24: $("polGov24").value.trim(),
      gjUrl: $("polGjUrl").value.trim(),
      gjPhone: $("polGjPhone").value.trim(),
      nhUrl: $("polNhUrl").value.trim(),
      nhPhone: $("polNhPhone").value.trim(),
    });
  }

  function isPolicyDirty() {
    if (!state.policyLoaded) return false;
    return getPolicySnapshot() !== state.policyInitialSnapshot;
  }

  function updatePolicyDirtyUI() {
    $("policyDirtyBadge").classList.toggle("hidden", !isPolicyDirty());
    renderPolicyPreview();
  }

  function renderPolicyPreview() {
    const deadlineStr = $("polDeadline").value;
    const ddayEl = $("polPreviewDday");
    if (deadlineStr) {
      const m = deadlineStr.match(/^(\d{4})-(\d{2})-(\d{2})$/);
      if (m) {
        const target = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]));
        const now = new Date();
        const today = new Date(now.getFullYear(), now.getMonth(), now.getDate());
        const diffDays = Math.round((target.getTime() - today.getTime()) / 86400000);
        if (diffDays > 14) {
          ddayEl.textContent = `마감 D-${diffDays}일 (${deadlineStr})`;
          ddayEl.className = "badge badge-info";
        } else if (diffDays > 0) {
          ddayEl.textContent = `마감 임박 D-${diffDays}일 (${deadlineStr})`;
          ddayEl.className = "badge badge-warn";
        } else if (diffDays === 0) {
          ddayEl.textContent = `오늘 마감 D-Day (${deadlineStr})`;
          ddayEl.className = "badge badge-warn";
        } else {
          ddayEl.textContent = `마감 ${Math.abs(diffDays)}일 경과 (${deadlineStr})`;
          ddayEl.className = "badge badge-danger";
        }
      }
    } else {
      ddayEl.textContent = "마감일 미입력";
      ddayEl.className = "badge badge-neutral";
    }

    const year = $("polYear").value || "-";
    const amount = $("polAmount").value.trim() || "(지원금 미입력)";
    const period = $("polPeriod").value.trim() || "(신청 기간 문구 없음)";
    $("polPreviewSummary").textContent = `${year}년 사업 · ${amount} · ${period}`;

    const banner = $("polBanner").value.trim();
    const bannerEl = $("polPreviewBanner");
    if (banner) {
      const lenWarn = banner.length > 60 ? " · 문구가 길어 모바일에서 2줄 이상으로 표시될 수 있습니다" : "";
      bannerEl.textContent = `📢 ${banner} (${banner.length}자${lenWarn})`;
      bannerEl.classList.remove("is-empty");
    } else {
      bannerEl.textContent = "상단 공지 배너가 비어 있습니다. (앱에서 배너 숨김)";
      bannerEl.classList.add("is-empty");
    }
  }

  function bindPolicyUrlTest(btnId, inputId) {
    const btn = $(btnId);
    const input = $(inputId);
    if (!btn || !input) return;
    btn.addEventListener("click", () => {
      const url = input.value.trim();
      if (!/^https?:\/\//i.test(url)) {
        showToast("http:// 또는 https://로 시작하는 유효한 URL을 입력해 주세요.", "warn");
        input.focus();
        return;
      }
      window.open(url, "_blank", "noopener,noreferrer");
    });
  }
  bindPolicyUrlTest("polGov24TestBtn", "polGov24");
  bindPolicyUrlTest("polGjUrlTestBtn", "polGjUrl");
  bindPolicyUrlTest("polNhUrlTestBtn", "polNhUrl");

  ["polYear", "polAmount", "polDeadline", "polPeriod", "polBanner", "polGov24", "polGjUrl", "polGjPhone", "polNhUrl", "polNhPhone"]
    .forEach((id) => {
      const el = $(id);
      if (!el) return;
      el.addEventListener("input", updatePolicyDirtyUI);
      el.addEventListener("change", updatePolicyDirtyUI);
    });

  async function loadPolicy() {
    try {
      const data = await api("/api/policy");
      const p = data.policyInfo;
      $("polYear").value = p.programYear;
      $("polAmount").value = p.annualAmountText || "";
      $("polDeadline").value = p.deadlineDate || "";
      $("polPeriod").value = p.applicationPeriodText || "";
      $("polBanner").value = p.noticeBanner || "";
      $("polGov24").value = p.gov24Url || "";
      $("polGjUrl").value = p.gwangjuBankUrl || "";
      $("polGjPhone").value = p.gwangjuBankPhone || "";
      $("polNhUrl").value = p.nhCardUrl || "";
      $("polNhPhone").value = p.nhCardPhone || "";
      state.policyLoaded = true;
      state.policyInitialSnapshot = getPolicySnapshot();
      updatePolicyDirtyUI();
    } catch (e) {
      showToast(`정책 설정 조회 오류: ${e.message}`, "error");
    }
  }

  $("policyForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const submitBtn = $("policyForm").querySelector('button[type="submit"]');
    await withBusy(submitBtn, "저장 중...", async () => {
      try {
        await api("/api/policy", {
          method: "PUT",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            programYear: Number($("polYear").value),
            annualAmountText: $("polAmount").value.trim(),
            deadlineDate: $("polDeadline").value,
            applicationPeriodText: $("polPeriod").value.trim(),
            noticeBanner: $("polBanner").value.trim(),
            gov24Url: $("polGov24").value.trim(),
            gwangjuBankUrl: $("polGjUrl").value.trim(),
            gwangjuBankPhone: $("polGjPhone").value.trim(),
            nhCardUrl: $("polNhUrl").value.trim(),
            nhCardPhone: $("polNhPhone").value.trim(),
          }),
        });
        state.policyInitialSnapshot = getPolicySnapshot();
        updatePolicyDirtyUI();
        $("policyPublishAlert").classList.remove("hidden");
        showToast("정책·공지 설정이 저장되었습니다. 번들 배포 시 앱에 반영됩니다.", "success");
        refreshStatus();
      } catch (err) { showToast(err.message, "error"); }
    });
  });

  // ---------------- 탭 5: 서버 로그 ----------------
  function hasLogSelection() {
    const sel = window.getSelection ? window.getSelection() : null;
    if (!sel || sel.isCollapsed || !sel.toString().trim()) return false;
    const viewer = $("logViewer");
    return viewer.contains(sel.anchorNode) || viewer.contains(sel.focusNode);
  }

  document.addEventListener("selectionchange", () => {
    if (!$("logAutoFollow").checked) {
      $("logPausedBadge").classList.add("hidden");
      return;
    }
    $("logPausedBadge").classList.toggle("hidden", !hasLogSelection());
  });

  function renderLogLines(lines, keyword = "") {
    if (!lines.length) {
      return `<span class="log-line">(표시할 로그가 없습니다)</span>`;
    }
    const kw = String(keyword || "").trim();
    const kwEsc = kw ? esc(kw) : "";
    const kwRe = kwEsc ? new RegExp(`(${escapeRegExp(kwEsc)})`, "gi") : null;
    return lines
      .map((line) => {
        let cls = "log-line";
        if (/\[(ERROR|CRITICAL)\]/.test(line)) {
          cls += " log-line-error";
        } else if (/\[(WARNING|WARN)\]/.test(line)) {
          cls += " log-line-warn";
        }
        let html = esc(line);
        if (kwRe) {
          html = html.replace(kwRe, "<mark>$1</mark>");
        }
        return `<span class="${cls}">${html}</span>`;
      })
      .join("\n");
  }

  async function loadLogs({ forceBottom = false, isAutoTick = false } = {}) {
    if (isAutoTick && hasLogSelection()) {
      $("logPausedBadge").classList.remove("hidden");
      return;
    }
    $("logPausedBadge").classList.add("hidden");
    const viewer = $("logViewer");
    const wasNearBottom =
      !state.logLoadedOnce ||
      forceBottom ||
      (viewer.scrollHeight - viewer.scrollTop - viewer.clientHeight < 48);
    try {
      const p = new URLSearchParams();
      const keyword = $("logKeyword").value.trim();
      if ($("logFileSelect").value) p.set("file", $("logFileSelect").value);
      p.set("level", $("logLevelSelect").value);
      p.set("lines", $("logLinesSelect").value);
      if (keyword) p.set("q", keyword);
      const data = await api(`/api/logs?${p.toString()}`);

      const sel = $("logFileSelect");
      const prevVal = sel.value;
      const filesList = Array.isArray(data.files) ? data.files : [];
      const filesSig = filesList.map((f) => `${f.name}:${f.size}`).join("|");
      const isSelectingFile = document.activeElement === sel;
      if (
        !isSelectingFile &&
        (filesSig !== state.lastLogFilesSignature || sel.options.length !== filesList.length)
      ) {
        sel.innerHTML = "";
        filesList.forEach((f) => {
          const opt = document.createElement("option");
          opt.value = f.name;
          opt.textContent = `${f.name} (${(f.size / 1024).toFixed(1)} KB)`;
          if (f.name === (prevVal || data.selectedFile)) opt.selected = true;
          sel.appendChild(opt);
        });
        state.lastLogFilesSignature = filesSig;
      }
      const lines = data.lines || [];
      const totalMatched = Number(data.totalMatched ?? lines.length);
      state.lastLogLines = lines;
      $("logCountBadge").textContent = totalMatched > lines.length
        ? `매칭 ${totalMatched.toLocaleString()}줄 중 최근 ${lines.length.toLocaleString()}줄`
        : `${lines.length.toLocaleString()}줄 표시`;
      viewer.innerHTML = renderLogLines(lines, keyword);
      state.logLoadedOnce = true;
      if (forceBottom || ($("logAutoFollow").checked && wasNearBottom)) {
        viewer.scrollTop = viewer.scrollHeight;
      }
    } catch (e) {
      viewer.textContent = `로그 조회 실패: ${e.message}`;
      showToast(`로그 조회 오류: ${e.message}`, "error");
    }
  }

  $("logRefreshBtn").addEventListener("click", () => loadLogs());
  $("logCopyBtn").addEventListener("click", () => {
    if (!state.lastLogLines.length) {
      showToast("복사할 로그가 없습니다.", "warn");
      return;
    }
    copyToClipboard(state.lastLogLines.join("\n"), `표시 로그 (${state.lastLogLines.length}줄)`);
  });
  $("logSearchBtn").addEventListener("click", () => loadLogs({ forceBottom: true }));
  $("logFileSelect").addEventListener("change", () => loadLogs({ forceBottom: true }));
  $("logLevelSelect").addEventListener("change", () => loadLogs({ forceBottom: true }));
  $("logLinesSelect").addEventListener("change", () => loadLogs({ forceBottom: true }));
  $("logKeyword").addEventListener("keydown", (e) => { if (e.key === "Enter") loadLogs({ forceBottom: true }); });
  $("logDownloadBtn").addEventListener("click", () => {
    const file = $("logFileSelect").value;
    if (file) {
      downloadFile(
        `/api/logs/download?file=${encodeURIComponent(file)}`,
        $("logDownloadBtn"),
        file
      );
    }
  });
  $("logAutoFollow").addEventListener("change", () => {
    clearInterval(state.logTimer);
    $("logPausedBadge").classList.add("hidden");
    if ($("logAutoFollow").checked) {
      loadLogs({ forceBottom: true });
      state.logTimer = setInterval(() => {
        if (state.activeTab === "logs") loadLogs({ isAutoTick: true });
      }, 3000);
    }
  });

  init().catch((e) => showToast(`초기화 오류: ${e.message}`, "error"));
})();
