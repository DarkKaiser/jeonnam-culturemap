(function () {
  const MAX_BATCH_REGEOCODE = 50;
  const VALID_TABS = new Set(["upload", "stores", "failures", "policy", "logs"]);

  const state = {
    csrfToken: "",
    username: "",
    meta: { sigunguList: [], categories: [] },
    activeTab: "upload",
    previewToken: "",
    previewData: null,
    previewStale: false,
    runsPage: 1,
    runsTotalPages: 1,
    storesPage: 1,
    storesTotalPages: 1,
    failuresPage: 1,
    failuresTotalPages: 1,
    failureReasonFilter: "",
    currentStore: null,
    currentListIds: [],
    drawerInitialSnapshot: "",
    logTimer: null,
    lastJobType: "",
  };

  const $ = (id) => document.getElementById(id);

  function showToast(msg) {
    const el = $("toast");
    el.textContent = msg;
    el.classList.remove("hidden");
    clearTimeout(el._t);
    el._t = setTimeout(() => el.classList.add("hidden"), 3500);
  }

  function esc(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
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
    }
  }

  async function copyToClipboard(text, label) {
    const value = String(text || "").trim();
    if (!value) {
      showToast(`복사할 ${label} 값이 없습니다.`);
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
      showToast(`${label} 복사됨: ${value}`);
    } catch (_) {
      showToast(`${label} 복사에 실패했습니다.`);
    }
  }

  function showJobResultBanner(message, variant) {
    const banner = $("jobResultBanner");
    banner.className = `job-result-banner alert ${variant || "alert-info"}`;
    $("jobResultText").textContent = message;
    banner.classList.remove("hidden");
  }

  $("closeJobResultBtn").addEventListener("click", () => {
    $("jobResultBanner").classList.add("hidden");
  });

  async function api(url, opts = {}) {
    const headers = Object.assign({}, opts.headers || {});
    if (opts.method && opts.method !== "GET" && state.csrfToken) {
      headers["X-CSRF-Token"] = state.csrfToken;
    }
    const resp = await fetch(url, Object.assign({}, opts, { headers }));
    if (resp.status === 401) {
      window.location.href = "/login";
      throw new Error("인증 만료");
    }
    const data = await resp.json().catch(() => ({}));
    if (!resp.ok) {
      throw new Error(data.message || data.error || `요청 실패 (${resp.status})`);
    }
    return data;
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
    if (p.has("manualLocked")) $("stManualLocked").value = p.get("manualLocked") || "";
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

  function activateTab(tab, { skipUrlSync = false } = {}) {
    if (!VALID_TABS.has(tab)) return;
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
        showToast(res.message);
      } catch (e) { showToast(e.message); }
    })
  );

  $("publishBtn").addEventListener("click", async () => {
    if (!confirm("현재 등록된 사용처와 정책 설정으로 앱 번들(stores.json.gz / manifest.json)을 배포하시겠습니까?")) return;
    await withBusy($("publishBtn"), "배포 중...", async () => {
      try {
        const res = await api("/api/publish", { method: "POST" });
        showToast(`배포 완료: ${res.manifest.version} (${res.manifest.totalCount}곳)`);
        await refreshStatus();
        if (state.activeTab === "upload") await loadRuns();
      } catch (e) {
        showToast(`배포 실패: ${e.message}`);
      }
    });
  });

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
  bindClickableCard($("kpiCardProtected"), () => openStoresWithFilters({ stStatus: "active", stManualLocked: "1" }));
  $("kpiDeletedSub").addEventListener("click", (e) => {
    e.stopPropagation();
    openStoresWithFilters({ stStatus: "deleted" });
  });

  // 탭 전환
  document.querySelectorAll("#mainTabs .tab-btn").forEach((btn) => {
    btn.addEventListener("click", () => activateTab(btn.dataset.tab));
  });

  // ---------------- 초기화 및 상태 폴링 ----------------
  async function init() {
    const me = await api("/api/me");
    state.csrfToken = me.csrfToken;
    state.username = me.username;
    state.meta = await api("/api/meta");
    populateMetaSelects();
    restoreUrlState();
    await refreshStatus();
    activateTab(state.activeTab, { skipUrlSync: true });
    setInterval(refreshStatus, 5000);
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

    const catIds = ["stCategory", "drCategory", "addCategory"];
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
      const data = await api("/api/status");
      const st = data.stats;
      const job = data.job;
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

      const banner = $("jobBanner");
      if (job.running) {
        state.lastJobType = job.jobType || state.lastJobType;
        banner.classList.remove("hidden");
        $("jobPhaseText").textContent = job.phase || "작업 중...";
        $("jobProgressText").textContent = `${job.processed} / ${job.total} (${job.percent}%)`;
        $("jobProgressFill").style.width = `${job.percent}%`;
      } else {
        const wasRunning = !banner.classList.contains("hidden");
        banner.classList.add("hidden");
        if (wasRunning) {
          if (job.lastError) {
            const msg = `작업 오류: ${job.lastError}`;
            showToast(msg);
            showJobResultBanner(msg, "alert-error");
          } else if (job.lastResult) {
            const summary = formatJobCompletionMessage(job);
            const hasFailures =
              (job.lastResult.failed ?? 0) > 0 || (job.lastResult.geocodeFailedInRun ?? 0) > 0;
            showToast(summary);
            showJobResultBanner(summary, hasFailures ? "alert-warn" : "alert-info");
          }
          if (state.activeTab === "upload") loadRuns();
          if (state.activeTab === "stores") loadStores();
          if (state.activeTab === "failures") loadFailures();
        }
      }
    } catch (_) {}
  }

  // ---------------- 탭 1: 엑셀 업로드 & 미리보기 ----------------
  function markPreviewStale(isStale) {
    state.previewStale = Boolean(isStale);
    $("previewStaleAlert").classList.toggle("hidden", !state.previewStale);
    const commitBtn = $("commitUploadBtn");
    commitBtn.disabled = state.previewStale;
    commitBtn.title = state.previewStale
      ? "옵션 또는 컬럼 매핑이 변경되었습니다. 먼저 [매핑/옵션 재계산]을 실행하세요."
      : "";
  }

  function markPreviewStaleIfOpen() {
    if (state.previewToken && !$("previewCard").classList.contains("hidden")) {
      markPreviewStale(true);
    }
  }

  $("upSigunguScope").addEventListener("change", () => {
    $("upSelectedSigunguWrap").classList.toggle("hidden", $("upSigunguScope").value !== "SELECTED_SIGUNGU");
    markPreviewStaleIfOpen();
  });

  ["upCardScope", "upMergeMode", "upDefaultSigungu", "upExcludeOutside"].forEach((id) => {
    $(id).addEventListener("change", markPreviewStaleIfOpen);
  });
  $("upSourceNote").addEventListener("input", markPreviewStaleIfOpen);
  $("prevSheetSelect").addEventListener("change", markPreviewStaleIfOpen);
  $("prevHeaderRow").addEventListener("input", markPreviewStaleIfOpen);

  $("upSelectAllSigunguBtn").addEventListener("click", () => {
    document.querySelectorAll("#upSelectedSigunguGrid input[type='checkbox']").forEach((c) => { c.checked = true; });
    updateSelectedSigunguCount();
    markPreviewStaleIfOpen();
  });
  $("upClearSigunguBtn").addEventListener("click", () => {
    document.querySelectorAll("#upSelectedSigunguGrid input[type='checkbox']").forEach((c) => { c.checked = false; });
    updateSelectedSigunguCount();
    markPreviewStaleIfOpen();
  });

  const dropzone = $("dropzone");
  const fileInput = $("uploadFileInput");
  dropzone.addEventListener("click", () => fileInput.click());
  dropzone.addEventListener("dragover", (e) => { e.preventDefault(); dropzone.classList.add("dragover"); });
  dropzone.addEventListener("dragleave", () => dropzone.classList.remove("dragover"));
  dropzone.addEventListener("drop", (e) => {
    e.preventDefault();
    dropzone.classList.remove("dragover");
    if (e.dataTransfer.files.length > 0) handleFileUpload(e.dataTransfer.files[0]);
  });
  fileInput.addEventListener("change", () => {
    if (fileInput.files.length > 0) handleFileUpload(fileInput.files[0]);
    fileInput.value = "";
  });

  function gatherUploadOptions() {
    const selectedSigungu = $("upSigunguScope").value === "SELECTED_SIGUNGU"
      ? Array.from(document.querySelectorAll("#upSelectedSigunguGrid input:checked")).map((c) => c.value)
      : [];
    return {
      cardScope: $("upCardScope").value,
      mergeMode: $("upMergeMode").value,
      sigunguScope: $("upSigunguScope").value,
      selectedSigungu,
      defaultSigungu: $("upDefaultSigungu").value,
      excludeOutsideJeonnam: $("upExcludeOutside").checked,
      sourceNote: $("upSourceNote").value.trim(),
    };
  }

  async function handleFileUpload(file) {
    $("selectedFileLabel").textContent = `분석 중: ${file.name} (${(file.size / 1024).toFixed(1)} KB)`;
    const fd = new FormData();
    fd.append("file", file);
    const opts = gatherUploadOptions();
    Object.entries(opts).forEach(([k, v]) => fd.append(k, Array.isArray(v) ? v.join(",") : String(v)));
    try {
      const data = await api("/api/uploads/preview", { method: "POST", body: fd });
      renderPreview(data);
      $("selectedFileLabel").textContent = `선택된 파일: ${file.name} (${(file.size / 1024).toFixed(1)} KB)`;
      showToast("미리보기 계산이 완료되었습니다.");
    } catch (e) {
      $("selectedFileLabel").textContent = `오류: ${e.message}`;
      showToast(e.message);
    }
  }

  function renderPreview(data) {
    state.previewToken = data.previewToken;
    state.previewData = data;
    $("previewCard").classList.remove("hidden");
    $("prevFilename").textContent = data.filename;
    $("prevHeaderRow").value = data.headerRowIndex;
    $("prevRowSummary").value = `데이터 ${data.totalDataRows}행 · 유효 ${data.plan.incomingUniqueCount}곳 · 파일내 중복 ${data.plan.duplicateInFileCount}건`;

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

    const actLabels = {
      add: ["신규", "badge-success"],
      restore: ["복구", "badge-success"],
      merge_card: ["카드병합", "badge-info"],
      update: ["수정", "badge-info"],
      card_strip: ["카드해제", "badge-warn"],
      remove: ["삭제", "badge-danger"],
    };
    const tbody = $("previewSampleBody");
    if (!p.sampleChanges.length) {
      tbody.innerHTML = `<tr><td colspan="7" class="muted" style="text-align:center;">변동 예정 항목이 없습니다.</td></tr>`;
    } else {
      tbody.innerHTML = p.sampleChanges
        .map((c) => {
          const [t, cls] = actLabels[c.action] || [c.action, "badge-neutral"];
          return `<tr>
            <td><span class="badge ${cls}">${esc(t)}</span></td>
            <td>${esc(c.sigungu)}</td>
            <td><strong>${esc(c.name)}</strong></td>
            <td>${esc(c.categoryName)} <span class="muted">(${esc(c.rawCategory || "-")})</span></td>
            <td class="cell-ellipsis" title="${esc(c.address)}">${esc(c.address)}</td>
            <td>${esc((c.cardTypes || []).join(", "))}</td>
            <td class="muted cell-ellipsis" title="${esc(c.detail)}">${esc(c.detail)}</td>
          </tr>`;
        })
        .join("");
    }
    markPreviewStale(false);
  }

  $("recalcPreviewBtn").addEventListener("click", () =>
    withBusy($("recalcPreviewBtn"), "재계산 중...", async () => {
      if (!state.previewToken) return;
      const colMap = {};
      document.querySelectorAll("#colMappingGrid select").forEach((sel) => {
        colMap[sel.dataset.colField] = sel.value === "" ? null : Number(sel.value);
      });
      const payload = Object.assign(gatherUploadOptions(), {
        previewToken: state.previewToken,
        sheetName: $("prevSheetSelect").value,
        headerRowIndex: Number($("prevHeaderRow").value || 0),
        columnMapping: colMap,
      });
      try {
        const data = await api("/api/uploads/preview", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload),
        });
        renderPreview(data);
        showToast("미리보기가 재계산되었습니다.");
      } catch (e) { showToast(e.message); }
    })
  );

  $("cancelPreviewBtn").addEventListener("click", () => {
    state.previewToken = "";
    state.previewData = null;
    markPreviewStale(false);
    $("previewCard").classList.add("hidden");
  });

  $("commitUploadBtn").addEventListener("click", async () => {
    if (!state.previewToken) return;
    if (state.previewStale) {
      showToast("옵션 또는 매핑이 변경되었습니다. 먼저 [매핑/옵션 재계산]을 실행하세요.");
      return;
    }
    const plan = state.previewData?.plan;
    const removed = plan?.removedCount || 0;
    const stripped = plan?.cardStrippedCount || 0;
    const publishAfter = $("commitPublishAfter").checked;
    if (removed > 0 || stripped > 0 || publishAfter) {
      const lines = ["다음 내용으로 DB 반영을 진행하시겠습니까?"];
      if (removed > 0) lines.push(`• 삭제 예정 매장: ${removed.toLocaleString()}곳`);
      if (stripped > 0) lines.push(`• 지원 카드사 해제 예정: ${stripped.toLocaleString()}곳`);
      if (publishAfter) lines.push("• 반영 완료 후 즉시 앱 번들이 배포됩니다.");
      if (!confirm(lines.join("\n"))) return;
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
        markPreviewStale(false);
        $("previewCard").classList.add("hidden");
        showToast("반영 및 지오코딩 작업이 시작되었습니다.");
        await refreshStatus();
      } catch (e) { showToast(e.message); }
    });
  });

  async function loadRuns() {
    const tbody = $("runsTableBody");
    tbody.innerHTML = `<tr><td colspan="10" class="muted" style="text-align:center;">이력을 불러오는 중...</td></tr>`;
    syncUrlState();
    try {
      const data = await api(`/api/runs?page=${state.runsPage}&pageSize=20`);
      state.runsTotalPages = data.totalPages || 1;
      $("runsPageInfo").textContent = `${data.page} / ${state.runsTotalPages} (총 ${(data.total || 0).toLocaleString()}건)`;
      $("runsPrevBtn").disabled = data.page <= 1;
      $("runsNextBtn").disabled = data.page >= state.runsTotalPages;

      if (!data.items.length) {
        tbody.innerHTML = `<tr><td colspan="10" class="muted" style="text-align:center;">이력이 없습니다.</td></tr>`;
        return;
      }
      tbody.innerHTML = data.items
        .map((r) => {
          const typeBadge = r.run_type === "publish"
            ? `<span class="badge badge-success">배포</span>`
            : `<span class="badge badge-info">업로드</span>`;
          return `<tr>
            <td class="num">#${r.id}</td>
            <td>${typeBadge}</td>
            <td class="cell-ellipsis" title="${esc(r.filename)}">${esc(r.filename)} ${r.published_version ? `<span class="badge badge-neutral">${esc(r.published_version)}</span>` : ""}</td>
            <td class="muted">${esc(r.card_scope || "-")} / ${esc(r.merge_mode || "-")}</td>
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
        b.addEventListener("click", () => loadRunChanges(Number(b.dataset.runId)));
      });
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="10" class="muted" style="text-align:center;">이력 조회 실패: ${esc(e.message)}</td></tr>`;
      showToast(`이력 조회 오류: ${e.message}`);
    }
  }

  async function loadRunChanges(runId) {
    try {
      const data = await api(`/api/runs/${runId}/changes?page=1&pageSize=100`);
      $("runChangesTitle").textContent = `회차 #${runId} 변동 내역 (${data.total.toLocaleString()}건)`;
      $("runChangesBox").classList.remove("hidden");
      $("runChangesBody").innerHTML = data.items.length
        ? data.items.map((c) => `<tr>
            <td><span class="badge badge-info">${esc(c.change_type)}</span></td>
            <td>${esc(c.sigungu)}</td>
            <td>${esc(c.name)}</td>
            <td class="cell-ellipsis" title="${esc(c.address)}">${esc(c.address)}</td>
            <td>${esc(c.card_summary)}</td>
            <td class="muted cell-ellipsis" title="${esc(c.detail)}">${esc(c.detail)}</td>
          </tr>`).join("")
        : `<tr><td colspan="6" class="muted" style="text-align:center;">변동 내역 없음</td></tr>`;
    } catch (e) {
      showToast(`변동 내역 조회 오류: ${e.message}`);
    }
  }
  $("closeRunChangesBtn").addEventListener("click", () => $("runChangesBox").classList.add("hidden"));
  $("refreshRunsBtn").addEventListener("click", loadRuns);
  $("runsPrevBtn").addEventListener("click", () => { if (state.runsPage > 1) { state.runsPage--; loadRuns(); } });
  $("runsNextBtn").addEventListener("click", () => { if (state.runsPage < state.runsTotalPages) { state.runsPage++; loadRuns(); } });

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

  async function loadStores() {
    const tbody = $("storesTableBody");
    tbody.innerHTML = `<tr><td colspan="7" class="muted" style="text-align:center;">사용처 목록을 불러오는 중...</td></tr>`;
    syncUrlState();
    try {
      const params = storeFilterQuery();
      params.set("page", String(state.storesPage));
      params.set("pageSize", $("stPageSize").value);
      const data = await api(`/api/stores?${params.toString()}`);
      state.storesTotalPages = data.totalPages || 1;
      $("stTotalLabel").textContent = `총 ${data.total.toLocaleString()}건`;
      $("stPageInfo").textContent = `${data.page} / ${state.storesTotalPages}`;
      $("stPrevBtn").disabled = data.page <= 1;
      $("stNextBtn").disabled = data.page >= state.storesTotalPages;

      if (!data.items.length) {
        state.currentListIds = [];
        tbody.innerHTML = `<tr><td colspan="7" class="muted" style="text-align:center;">검색 결과가 없습니다.</td></tr>`;
        return;
      }
      const listIds = data.items.map((s) => s.id);
      tbody.innerHTML = data.items
        .map((s) => {
          const geoBadge = s.latitude != null
            ? (s.isManualCoord ? `<span class="badge badge-info">수동좌표</span>` : `<span class="badge badge-success">확인</span>`)
            : `<span class="badge badge-danger">미확인</span>`;
          const stBadge = s.status === "active"
            ? `<span class="badge badge-success">등록</span>`
            : `<span class="badge badge-neutral">삭제</span>`;
          const lockIcon = s.isManualLocked ? " 🔒" : "";
          return `<tr class="clickable" data-store-id="${esc(s.id)}">
            <td>${esc(s.sigungu)}</td>
            <td><strong>${esc(s.name)}</strong>${lockIcon}</td>
            <td>${esc(s.categoryName)}</td>
            <td><span class="badge badge-info">${esc(s.cardLabel)}</span></td>
            <td class="cell-ellipsis" title="${esc(s.address)}">${esc(s.address)}</td>
            <td>${geoBadge}</td>
            <td>${stBadge}</td>
          </tr>`;
        })
        .join("");
      tbody.querySelectorAll("tr[data-store-id]").forEach((tr) => {
        tr.addEventListener("click", () => openStoreDrawer(tr.dataset.storeId, listIds));
      });
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="7" class="muted" style="text-align:center;">사용처 조회 실패: ${esc(e.message)}</td></tr>`;
      showToast(`사용처 조회 오류: ${e.message}`);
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
    state.storesPage = 1;
    loadStores();
  });
  $("stPrevBtn").addEventListener("click", () => { if (state.storesPage > 1) { state.storesPage--; loadStores(); } });
  $("stNextBtn").addEventListener("click", () => { if (state.storesPage < state.storesTotalPages) { state.storesPage++; loadStores(); } });
  $("stPageSize").addEventListener("change", () => { state.storesPage = 1; loadStores(); });

  $("exportCsvBtn").addEventListener("click", () => {
    const p = storeFilterQuery();
    p.set("format", "csv");
    window.location.href = `/api/stores/export?${p.toString()}`;
  });
  $("exportXlsxBtn").addEventListener("click", () => {
    const p = storeFilterQuery();
    p.set("format", "xlsx");
    window.location.href = `/api/stores/export?${p.toString()}`;
  });

  // 사용처 직접 추가 모달
  function closeAddModal() {
    $("addStoreOverlay").classList.add("hidden");
  }
  $("openAddStoreBtn").addEventListener("click", () => $("addStoreOverlay").classList.remove("hidden"));
  $("closeAddModalBtn").addEventListener("click", closeAddModal);
  $("addStoreOverlay").addEventListener("click", (e) => {
    if (e.target === $("addStoreOverlay")) closeAddModal();
  });

  $("addStoreForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const submitBtn = $("addStoreForm").querySelector('button[type="submit"]');
    await withBusy(submitBtn, "등록 중...", async () => {
      try {
        const rawLat = $("addLat").value.trim();
        const rawLng = $("addLng").value.trim();
        if ((rawLat && !rawLng) || (!rawLat && rawLng)) {
          showToast("수동 좌표는 위도와 경도를 모두 입력하거나 모두 비워 주세요.");
          return;
        }
        const payload = {
          name: $("addName").value.trim(),
          sigungu: $("addSigungu").value,
          category: $("addCategory").value,
          rawCategory: $("addRawCategory").value.trim(),
          address: $("addAddress").value.trim(),
          phone: $("addPhone").value.trim(),
          businessNo: $("addBizNo").value.trim(),
          latitude: rawLat ? Number(rawLat) : null,
          longitude: rawLng ? Number(rawLng) : null,
          supportGwangju: $("addGj").checked,
          supportNh: $("addNh").checked,
          isManualLocked: $("addLocked").checked,
        };
        await api("/api/stores", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload),
        });
        $("addStoreForm").reset();
        $("addGj").checked = true;
        $("addNh").checked = true;
        $("addLocked").checked = true;
        closeAddModal();
        showToast("사용처가 등록되었습니다.");
        await Promise.all([refreshStatus(), loadStores()]);
      } catch (err) { showToast(err.message); }
    });
  });

  // ---------------- 우측 상세/편집 드로어 ----------------
  function getDrawerFormSnapshot() {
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
      lat: $("drLat").value.trim(),
      lng: $("drLng").value.trim(),
      memo: $("drCoordMemo").value.trim(),
    });
  }

  function isDrawerDirty() {
    if ($("drawerOverlay").classList.contains("hidden") || !state.currentStore) return false;
    return getDrawerFormSnapshot() !== state.drawerInitialSnapshot;
  }

  function confirmDiscardDrawer() {
    if (!isDrawerDirty()) return true;
    return confirm("저장하지 않은 변경 사항이 있습니다. 변경 내용을 버리고 이동/닫기 하시겠습니까?");
  }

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

  async function openStoreDrawer(storeId, listIds) {
    if (Array.isArray(listIds)) state.currentListIds = listIds;
    try {
      const data = await api(`/api/stores/${encodeURIComponent(storeId)}`);
      fillDrawer(data.store);
      $("drawerOverlay").classList.remove("hidden");
    } catch (e) {
      showToast(`상세 조회 오류: ${e.message}`);
    }
  }

  function fillDrawer(s) {
    state.currentStore = s;
    $("drTitle").textContent = s.name;
    $("drSubMeta").textContent = `ID: ${s.id} · 등록: ${s.firstSeenAt} · 출처: ${s.sourceNote || "-"}`;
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

    const delBtn = $("drDeleteRestoreBtn");
    delBtn.textContent = s.status === "active" ? "삭제 처리" : "사용처 복구";
    delBtn.className = s.status === "active" ? "btn btn-danger btn-sm" : "btn btn-accent btn-sm";

    $("drGeoInfo").textContent = s.latitude != null
      ? `좌표 확인됨 (${s.geocodeStage || "geocoded"} · ${s.geocodeMatchedQuery || ""})`
      : `위치 미확인 (${s.geocodeFailReasonLabel || "대기 중"}: ${s.geocodeFailReasonDetail || ""})`;
    $("drLat").value = s.latitude != null ? s.latitude : "";
    $("drLng").value = s.longitude != null ? s.longitude : "";
    $("drCoordMemo").value = s.manualCoordMemo || "";

    const mapQuery = encodeURIComponent(`${s.sigungu} ${s.name}`);
    $("drKakaoMapLink").href = s.latitude != null
      ? `https://map.kakao.com/link/map/${encodeURIComponent(s.name)},${s.latitude},${s.longitude}`
      : `https://map.kakao.com/link/search/${mapQuery}`;

    state.drawerInitialSnapshot = getDrawerFormSnapshot();
    updateDrawerNav();
  }

  function closeDrawer() {
    if (!confirmDiscardDrawer()) return;
    $("drawerOverlay").classList.add("hidden");
    state.currentStore = null;
    state.drawerInitialSnapshot = "";
  }

  $("drCloseBtn").addEventListener("click", closeDrawer);
  $("drawerOverlay").addEventListener("click", (e) => {
    if (e.target === $("drawerOverlay")) closeDrawer();
  });

  $("drPrevBtn").addEventListener("click", () => {
    const idx = state.currentListIds.indexOf(state.currentStore?.id);
    if (idx > 0 && confirmDiscardDrawer()) {
      openStoreDrawer(state.currentListIds[idx - 1]);
    }
  });
  $("drNextBtn").addEventListener("click", () => {
    const idx = state.currentListIds.indexOf(state.currentStore?.id);
    if (idx >= 0 && idx < state.currentListIds.length - 1 && confirmDiscardDrawer()) {
      openStoreDrawer(state.currentListIds[idx + 1]);
    }
  });

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      if (!$("addStoreOverlay").classList.contains("hidden")) {
        closeAddModal();
      } else if (!$("drawerOverlay").classList.contains("hidden")) {
        closeDrawer();
      }
    }
  });

  $("drCopyIdBtn").addEventListener("click", () => {
    if (state.currentStore) copyToClipboard(state.currentStore.id, "매장 ID");
  });
  $("drCopyAddrBtn").addEventListener("click", () => {
    copyToClipboard($("drAddress").value.trim(), "주소");
  });

  // "34.9506, 127.4872" 형태 좌표 붙여넣기 자동 분리
  $("drLat").addEventListener("paste", (e) => {
    const text = (e.clipboardData || window.clipboardData)?.getData("text") || "";
    const m = text.trim().match(/^(-?\d+(?:\.\d+)?)\s*[,/\s]+\s*(-?\d+(?:\.\d+)?)$/);
    if (!m) return;
    e.preventDefault();
    $("drLat").value = m[1];
    $("drLng").value = m[2];
    showToast(`위도(${m[1]})와 경도(${m[2]})가 자동으로 분리 입력되었습니다.`);
  });

  $("drEditForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    if (!state.currentStore) return;
    await withBusy($("drSaveBasicBtn"), "저장 중...", async () => {
      try {
        const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}`, {
          method: "PUT",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            name: $("drName").value.trim(),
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
        fillDrawer(res.store);
        showToast("기본 정보가 저장되었습니다.");
        refreshStatus();
        if (state.activeTab === "stores") loadStores();
      } catch (err) { showToast(err.message); }
    });
  });

  $("drDeleteRestoreBtn").addEventListener("click", async () => {
    if (!state.currentStore) return;
    const isDelete = state.currentStore.status === "active";
    if (isDelete && !confirm(`'${state.currentStore.name}' 사용처를 삭제 처리하시겠습니까?`)) return;
    const sid = state.currentStore.id;
    await withBusy($("drDeleteRestoreBtn"), isDelete ? "삭제 중..." : "복구 중...", async () => {
      try {
        const res = isDelete
          ? await api(`/api/stores/${encodeURIComponent(sid)}`, { method: "DELETE" })
          : await api(`/api/stores/${encodeURIComponent(sid)}/restore`, { method: "POST" });
        fillDrawer(res.store);
        showToast(res.store.status === "active" ? "사용처가 복구되었습니다." : "사용처가 삭제 처리되었습니다.");
        refreshStatus();
        if (state.activeTab === "stores") loadStores();
      } catch (err) { showToast(err.message); }
    });
  });

  $("drSaveCoordBtn").addEventListener("click", async () => {
    if (!state.currentStore) return;
    const rawLat = $("drLat").value.trim();
    const rawLng = $("drLng").value.trim();
    if (!rawLat || !rawLng) {
      showToast("위도와 경도를 모두 입력해 주세요.");
      return;
    }
    const lat = Number(rawLat);
    const lng = Number(rawLng);
    if (!Number.isFinite(lat) || !Number.isFinite(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180) {
      showToast("유효한 위도/경도 숫자를 입력해 주세요.");
      return;
    }
    if (lat < 33.0 || lat > 39.0 || lng < 124.0 || lng > 132.0) {
      if (!confirm(`입력한 좌표(${lat}, ${lng})가 대한민국 영역을 벗어납니다. 그래도 저장하시겠습니까?`)) {
        return;
      }
    }
    await withBusy($("drSaveCoordBtn"), "저장 중...", async () => {
      try {
        const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}/coordinates`, {
          method: "PUT",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            latitude: lat,
            longitude: lng,
            memo: $("drCoordMemo").value.trim(),
          }),
        });
        fillDrawer(res.store);
        showToast("수동 좌표가 저장되었습니다.");
        refreshStatus();
        if (state.activeTab === "stores") loadStores();
        if (state.activeTab === "failures") loadFailures();
      } catch (err) { showToast(err.message); }
    });
  });

  $("drClearCoordBtn").addEventListener("click", async () => {
    if (!state.currentStore) return;
    if (!confirm(`'${state.currentStore.name}'의 수동 지정 좌표를 해제하시겠습니까?\n해제 후 위치 미확인 상태로 변경됩니다.`)) {
      return;
    }
    await withBusy($("drClearCoordBtn"), "해제 중...", async () => {
      try {
        const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}/coordinates`, { method: "DELETE" });
        fillDrawer(res.store);
        showToast("수동 좌표가 해제되었습니다.");
        refreshStatus();
        if (state.activeTab === "stores") loadStores();
        if (state.activeTab === "failures") loadFailures();
      } catch (err) { showToast(err.message); }
    });
  });

  $("drRegeocodeBtn").addEventListener("click", () =>
    withBusy($("drRegeocodeBtn"), "지오코딩 중...", async () => {
      if (!state.currentStore) return;
      try {
        const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}/regeocode`, { method: "POST" });
        fillDrawer(res.store);
        showToast(res.geocoded ? `지오코딩 성공 (${res.stage})` : `지오코딩 실패: ${res.detail}`);
        refreshStatus();
        if (state.activeTab === "stores") loadStores();
        if (state.activeTab === "failures") loadFailures();
      } catch (err) { showToast(err.message); }
    })
  );

  // ---------------- 탭 3: 지오코딩 실패 ----------------
  function updateFailureSelectionUI() {
    const allChecks = Array.from(document.querySelectorAll(".fl-chk"));
    const checkedCount = allChecks.filter((c) => c.checked).length;
    const btn = $("batchRegeocodeBtn");
    btn.textContent = checkedCount > 0
      ? `선택 ${checkedCount}건 일괄 재시도`
      : "선택 항목 일괄 재시도 (0건)";
    btn.disabled = checkedCount === 0;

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
  }

  async function loadFailures() {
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
      $("flPageInfo").textContent = `${data.page} / ${state.failuresTotalPages} (총 ${data.total.toLocaleString()}건)`;
      $("flPrevBtn").disabled = data.page <= 1;
      $("flNextBtn").disabled = data.page >= state.failuresTotalPages;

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
        state.currentListIds = [];
        tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">지오코딩 실패 항목이 없습니다.</td></tr>`;
        updateFailureSelectionUI();
        return;
      }
      const listIds = data.items.map((f) => f.storeId);
      tbody.innerHTML = data.items
        .map((f) => {
          const queries = (f.attemptedQueries || []).slice(0, 2).join(" / ");
          return `<tr class="clickable" data-store-id="${esc(f.storeId)}">
            <td onclick="event.stopPropagation()"><input type="checkbox" class="fl-chk" value="${esc(f.storeId)}"></td>
            <td>${esc(f.sigungu)}</td>
            <td><strong>${esc(f.name)}</strong></td>
            <td class="cell-ellipsis" title="${esc(f.address)}">${esc(f.address)}</td>
            <td><span class="badge badge-danger">${esc(f.reasonLabel)}</span></td>
            <td class="muted cell-ellipsis" title="${esc(queries)}">${esc(queries)}</td>
          </tr>`;
        })
        .join("");
      tbody.querySelectorAll("tr[data-store-id]").forEach((tr) => {
        tr.addEventListener("click", () => openStoreDrawer(tr.dataset.storeId, listIds));
      });
      tbody.querySelectorAll(".fl-chk").forEach((chk) => {
        chk.addEventListener("change", updateFailureSelectionUI);
      });
      updateFailureSelectionUI();
    } catch (e) {
      tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">실패 목록 조회 오류: ${esc(e.message)}</td></tr>`;
      showToast(`지오코딩 실패 조회 오류: ${e.message}`);
      updateFailureSelectionUI();
    }
  }

  $("flSelectAll").addEventListener("change", () => {
    document.querySelectorAll(".fl-chk").forEach((c) => { c.checked = $("flSelectAll").checked; });
    updateFailureSelectionUI();
  });
  $("flSearchBtn").addEventListener("click", () => { state.failuresPage = 1; loadFailures(); });
  $("flQuery").addEventListener("keydown", (e) => { if (e.key === "Enter") { state.failuresPage = 1; loadFailures(); } });
  $("flSigungu").addEventListener("change", () => { state.failuresPage = 1; loadFailures(); });
  $("refreshFailuresBtn").addEventListener("click", loadFailures);
  $("flPrevBtn").addEventListener("click", () => { if (state.failuresPage > 1) { state.failuresPage--; loadFailures(); } });
  $("flNextBtn").addEventListener("click", () => { if (state.failuresPage < state.failuresTotalPages) { state.failuresPage++; loadFailures(); } });

  $("batchRegeocodeBtn").addEventListener("click", async () => {
    const ids = Array.from(document.querySelectorAll(".fl-chk:checked")).map((c) => c.value);
    if (!ids.length) { showToast("재시도할 매장을 먼저 선택하세요."); return; }
    const effCount = Math.min(ids.length, MAX_BATCH_REGEOCODE);
    await withBusy($("batchRegeocodeBtn"), "요청 중...", async () => {
      try {
        await api("/api/geocode-failures/retry", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ storeIds: ids }),
        });
        showToast(`${effCount}건 일괄 재지오코딩을 시작했습니다.`);
        await refreshStatus();
      } catch (e) { showToast(e.message); }
    });
    updateFailureSelectionUI();
  });

  // ---------------- 탭 4: 정책·공지 설정 ----------------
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
    } catch (e) {
      showToast(`정책 설정 조회 오류: ${e.message}`);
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
        showToast("정책·공지 설정이 저장되었습니다. 상단 [앱 번들 배포] 시 앱에 반영됩니다.");
        refreshStatus();
      } catch (err) { showToast(err.message); }
    });
  });

  // ---------------- 탭 5: 서버 로그 ----------------
  async function loadLogs() {
    const viewer = $("logViewer");
    try {
      const p = new URLSearchParams();
      if ($("logFileSelect").value) p.set("file", $("logFileSelect").value);
      p.set("level", $("logLevelSelect").value);
      if ($("logKeyword").value.trim()) p.set("q", $("logKeyword").value.trim());
      const data = await api(`/api/logs?${p.toString()}`);

      const sel = $("logFileSelect");
      const prevVal = sel.value;
      sel.innerHTML = "";
      data.files.forEach((f) => {
        const opt = document.createElement("option");
        opt.value = f.name;
        opt.textContent = `${f.name} (${(f.size / 1024).toFixed(1)} KB)`;
        if (f.name === (prevVal || data.selectedFile)) opt.selected = true;
        sel.appendChild(opt);
      });
      viewer.textContent = data.lines.length ? data.lines.join("\n") : "(표시할 로그가 없습니다)";
    } catch (e) {
      viewer.textContent = `로그 조회 실패: ${e.message}`;
      showToast(`로그 조회 오류: ${e.message}`);
    }
  }

  $("logRefreshBtn").addEventListener("click", loadLogs);
  $("logFileSelect").addEventListener("change", loadLogs);
  $("logLevelSelect").addEventListener("change", loadLogs);
  $("logKeyword").addEventListener("keydown", (e) => { if (e.key === "Enter") loadLogs(); });
  $("logDownloadBtn").addEventListener("click", () => {
    const file = $("logFileSelect").value;
    if (file) window.location.href = `/api/logs/download?file=${encodeURIComponent(file)}`;
  });
  $("logAutoFollow").addEventListener("change", () => {
    clearInterval(state.logTimer);
    if ($("logAutoFollow").checked) {
      state.logTimer = setInterval(() => { if (state.activeTab === "logs") loadLogs(); }, 3000);
    }
  });

  init().catch((e) => showToast(`초기화 오류: ${e.message}`));
})();
