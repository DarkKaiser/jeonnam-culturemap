import { $, VALID_TABS, hooks, state } from "./admin-state.js";
import { api, handleSessionExpired, hideConnBanner, showConnBanner } from "./admin-api.js";
import {
  esc,
  initCommonUIEvents,
  openConfirmModal,
  restoreUrlState,
  showJobResultBanner,
  showToast,
  syncJobLockUI,
  syncUrlState,
  withBusy,
} from "./admin-ui.js";
import {
  initUploadTab,
  markPreviewStaleIfOpen,
  syncUploadModeUI,
  updateSelectedSigunguCount,
} from "./tab-upload.js";
import { initStoresTab } from "./tab-stores.js";
import { initDrawer } from "./drawer.js";
import { initFailuresTab } from "./tab-failures.js";
import { initPolicyTab } from "./tab-policy.js";
import { initLogsTab } from "./tab-logs.js";

function activateTab(tab, { skipUrlSync = false, skipDirtyCheck = false } = {}) {
  if (!VALID_TABS.has(tab)) return;
  if (!skipDirtyCheck && state.activeTab === "policy" && hooks.isPolicyDirty()) {
    if (tab === "policy") return;
    if (!confirm("정책·공지 설정에 저장하지 않은 변경 사항이 있습니다. 이동하시겠습니까?")) {
      return;
    }
  }
  state.activeTab = tab;
  document
    .querySelectorAll("#mainTabs .tab-btn")
    .forEach((b) => b.classList.toggle("active", b.dataset.tab === tab));
  document
    .querySelectorAll(".tab-panel")
    .forEach((p) => p.classList.toggle("hidden", p.id !== `tab-${tab}`));
  if (!skipUrlSync) syncUrlState();
  if (tab === "upload") hooks.loadRuns();
  if (tab === "stores") hooks.loadStores();
  if (tab === "failures") hooks.loadFailures();
  if (tab === "policy") hooks.loadPolicy();
  if (tab === "logs") hooks.loadLogs();
}

function openStoresWithFilters(overrides) {
  ["stQuery", "stSigungu", "stCategory", "stCardType", "stGeocode", "stManualLocked"].forEach(
    (id) => {
      $(id).value = "";
    }
  );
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

function setDistExpanded(expanded) {
  $("distBody").classList.toggle("hidden", !expanded);
  $("distToggleBtn").setAttribute("aria-expanded", String(expanded));
  $("distToggleBtn").textContent = expanded ? "현황 접기" : "현황 펼치기";
  localStorage.setItem("culturemap_admin_dist_open", expanded ? "1" : "0");
}

function renderDistributionPanel(stats) {
  const sgMap = new Map((stats.sigunguCounts || []).map((x) => [x.sigungu, x.count]));
  const catMap = new Map((stats.categoryCounts || []).map((x) => [x.category, x.count]));
  const allSg = state.meta.sigunguList || [];
  const allCats = state.meta.categories || [];
  const sig = JSON.stringify({
    sg: allSg.map((sg) => [sg, sgMap.get(sg) || 0]),
    cat: allCats.map((c) => [c.code, catMap.get(c.code) || 0]),
  });
  if (sig === state.lastDistSignature) {
    return;
  }
  state.lastDistSignature = sig;

  let zeroCount = 0;
  const sgHtml = allSg
    .map((sg) => {
      const cnt = sgMap.get(sg) || 0;
      if (cnt === 0) zeroCount++;
      const cls = cnt === 0 ? "dist-chip dist-chip-zero" : "dist-chip";
      return `<button type="button" class="${cls}" data-dist-sg="${esc(sg)}" title="${esc(sg)} 사용처 목록 보기">
        <span>${esc(sg)}</span><span class="dist-chip-count">${cnt.toLocaleString()}</span>
      </button>`;
    })
    .join("");
  $("distSigunguGrid").innerHTML = sgHtml;

  const catHtml = allCats
    .map((c) => {
      const cnt = catMap.get(c.code) || 0;
      return `<button type="button" class="dist-chip" data-dist-cat="${esc(c.code)}" title="${esc(c.displayName)} 사용처 목록 보기">
        <span>${esc(c.displayName)}</span><span class="dist-chip-count">${cnt.toLocaleString()}</span>
      </button>`;
    })
    .join("");
  $("distCategoryGrid").innerHTML = catHtml;

  const registeredSg = allSg.length - zeroCount;
  const otherCnt = catMap.get("OTHER") || 0;
  $("distSummaryText").textContent =
    zeroCount > 0
      ? `22개 시·군 중 ${registeredSg}곳 등록 · 미등록 ${zeroCount}곳 · 기타 업종 ${otherCnt.toLocaleString()}곳`
      : `22개 시·군 모두 등록됨 · 기타 업종 ${otherCnt.toLocaleString()}곳`;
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

function scheduleStatusPoll() {
  clearTimeout(state.statusTimer);
  if (state.sessionExpired) return;
  const delay = state.jobRunning ? 1500 : 5000;
  state.statusTimer = setTimeout(async () => {
    await refreshStatus();
    scheduleStatusPoll();
  }, delay);
}

function trackStartedJob(job) {
  const jid = Number(job?.jobId || 0);
  if (jid > 0) {
    state.trackedJobId = jid;
  }
  if (job?.jobType) {
    state.lastJobType = job.jobType;
  }
}

async function refreshStatus() {
  if (state.statusInFlight) return true;
  state.statusInFlight = true;
  try {
    const data = await api("/api/status", { redirectOn401: false });
    const wasDisconnected = state.connFailureCount >= 2 || state.sessionExpired;
    if (data.csrfToken) state.csrfToken = data.csrfToken;
    if (data.username) state.username = data.username;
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
    $("kpiPublishedAt").textContent = st.lastPublishedAt
      ? `배포: ${st.lastPublishedAt}`
      : "아직 배포되지 않음";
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
    const jobId = Number(job.jobId || 0);
    state.jobRunning = Boolean(job.running);
    syncJobLockUI();

    if (job.running) {
      if (jobId > 0) state.trackedJobId = jobId;
      state.lastJobType = job.jobType || state.lastJobType;
      banner.classList.remove("hidden");
      $("jobPhaseText").textContent = job.phase || "작업 중...";
      $("jobProgressText").textContent = `${job.processed} / ${job.total} (${job.percent}%)`;
      $("jobProgressFill").style.width = `${job.percent}%`;
    } else {
      banner.classList.add("hidden");
      if (!state.initialized && jobId > 0 && jobId !== state.trackedJobId) {
        state.lastReportedJobId = Math.max(state.lastReportedJobId, jobId);
      }
      const completedTrackedJob =
        jobId > 0 &&
        (wasRunning || jobId === state.trackedJobId) &&
        jobId !== state.lastReportedJobId;
      const completedFallback = wasRunning && jobId === 0;
      if (completedTrackedJob || completedFallback) {
        if (jobId > 0) state.lastReportedJobId = jobId;
        if (job.lastError) {
          const msg = `작업 오류: ${job.lastError}`;
          showToast(msg, "error");
          showJobResultBanner(msg, "alert-error", []);
        } else if (job.lastResult) {
          const summary = formatJobCompletionMessage(job);
          const failedItems = Array.isArray(job.lastResult.failedItems)
            ? job.lastResult.failedItems
            : [];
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
        if (state.activeTab === "upload") hooks.loadRuns();
        if (state.activeTab === "stores") hooks.loadStores();
        if (state.activeTab === "failures") hooks.loadFailures();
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
  } finally {
    state.statusInFlight = false;
  }
}

async function executePublishBundle(triggerBtn) {
  if (state.publishFlowActive) return;
  if (state.jobRunning) {
    showToast("백그라운드 반영/지오코딩 작업이 끝난 뒤 배포해 주세요.", "warn");
    return;
  }
  state.publishFlowActive = true;
  try {
    let stats = state.latestStats;
    let bannerText = "";
    try {
      const [statusData, policyData] = await Promise.all([api("/api/status"), api("/api/policy")]);
      stats = statusData.stats || stats;
      state.latestStats = stats;
      bannerText = (policyData.policyInfo?.noticeBanner || "").trim();
    } catch (_) {}
    if (state.sessionExpired) return;

    const activeCnt = stats?.activeCount ?? 0;
    const ungeocodedCnt = stats?.ungeocodedCount ?? 0;
    const pendingCnt = stats?.pendingChangesCount ?? 0;
    const ok = await openConfirmModal({
      title: "앱 번들 배포 확인",
      message:
        "현재 등록된 사용처와 정책 설정으로 앱 번들(stores.json.gz / manifest.json)을 즉시 배포합니다.",
      alertText:
        ungeocodedCnt > 0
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
        showToast(
          `배포 완료: ${res.manifest.version} (${res.manifest.totalCount.toLocaleString()}곳)`,
          "success"
        );
        $("policyPublishAlert").classList.add("hidden");
        await refreshStatus();
        if (state.activeTab === "upload") await hooks.loadRuns();
      } catch (e) {
        showToast(`배포 실패: ${e.message}`, "error");
      }
    });
  } finally {
    state.publishFlowActive = false;
  }
}

function populateMetaSelects() {
  const sgIds = ["upDefaultSigungu", "stSigungu", "flSigungu", "drSigungu", "addSigungu"];
  const outsideEnabledIds = new Set(["stSigungu", "flSigungu", "drSigungu", "addSigungu"]);
  sgIds.forEach((id) => {
    const el = $(id);
    if (!el) return;
    state.meta.sigunguList.forEach((sg) => {
      const opt = document.createElement("option");
      opt.value = sg;
      opt.textContent = sg;
      el.appendChild(opt);
    });
    if (outsideEnabledIds.has(id)) {
      const opt = document.createElement("option");
      opt.value = "전남 외";
      opt.textContent = "전남 외";
      el.appendChild(opt);
    }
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

function initTopbarAndKpi() {
  hooks.activateTab = activateTab;
  hooks.refreshStatus = refreshStatus;
  hooks.scheduleStatusPoll = scheduleStatusPoll;
  hooks.trackStartedJob = trackStartedJob;
  hooks.executePublishBundle = executePublishBundle;

  $("themeToggleBtn").addEventListener("click", () => {
    const cur = document.documentElement.getAttribute("data-theme") === "dark" ? "dark" : "light";
    const next = cur === "dark" ? "light" : "dark";
    document.documentElement.setAttribute("data-theme", next);
    localStorage.setItem("culturemap_admin_theme", next);
  });

  $("logoutBtn").addEventListener("click", async () => {
    try {
      await api("/api/logout", { method: "POST" });
    } catch (_) {}
    window.location.href = "/login";
  });

  $("notifyTestBtn").addEventListener("click", () =>
    withBusy($("notifyTestBtn"), "전송 중...", async () => {
      try {
        const res = await api("/api/notify/test", { method: "POST" });
        showToast(res.message, res.sent ? "success" : "warn");
      } catch (e) {
        showToast(e.message, "error");
      }
    })
  );

  $("publishBtn").addEventListener("click", () => executePublishBundle($("publishBtn")));
  $("policyQuickPublishBtn").addEventListener("click", () =>
    executePublishBundle($("policyQuickPublishBtn"))
  );

  bindClickableCard($("kpiCardActive"), () => openStoresWithFilters({ stStatus: "active" }));
  bindClickableCard($("kpiCardGeo"), () => {
    state.failuresPage = 1;
    activateTab("failures");
  });
  bindClickableCard($("kpiCardVersion"), () => {
    state.runsPage = 1;
    activateTab("upload");
  });
  bindClickableCard($("kpiCardProtected"), () =>
    openStoresWithFilters({ stStatus: "active", stManualLocked: "true" })
  );
  $("kpiDeletedSub").addEventListener("click", (e) => {
    e.stopPropagation();
    openStoresWithFilters({ stStatus: "deleted" });
  });

  $("distToggleBtn").addEventListener("click", () => {
    const isHidden = $("distBody").classList.contains("hidden");
    setDistExpanded(isHidden);
  });
  $("distSigunguGrid").addEventListener("click", (e) => {
    const btn = e.target.closest("button[data-dist-sg]");
    if (!btn) return;
    openStoresWithFilters({ stStatus: "active", stSigungu: btn.dataset.distSg });
  });
  $("distCategoryGrid").addEventListener("click", (e) => {
    const btn = e.target.closest("button[data-dist-cat]");
    if (!btn) return;
    openStoresWithFilters({ stStatus: "active", stCategory: btn.dataset.distCat });
  });
  if (localStorage.getItem("culturemap_admin_dist_open") === "1") {
    setDistExpanded(true);
  }

  document.querySelectorAll("#mainTabs .tab-btn").forEach((btn) => {
    btn.addEventListener("click", () => activateTab(btn.dataset.tab));
  });
}

async function init() {
  initCommonUIEvents();
  initTopbarAndKpi();
  initUploadTab();
  initStoresTab();
  initDrawer();
  initFailuresTab();
  initPolicyTab();
  initLogsTab();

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

init().catch((e) => showToast(`초기화 오류: ${e.message}`, "error"));
