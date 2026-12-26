(function () {
  const state = {
    csrfToken: "",
    username: "",
    meta: { sigunguList: [], categories: [] },
    activeTab: "upload",
    previewToken: "",
    previewData: null,
    storesPage: 1,
    storesTotalPages: 1,
    failuresPage: 1,
    failuresTotalPages: 1,
    failureReasonFilter: "",
    currentStore: null,
    logTimer: null,
  };

  const $ = (id) => document.getElementById(id);

  function showToast(msg) {
    const el = $("toast");
    el.textContent = msg;
    el.classList.remove("hidden");
    clearTimeout(el._t);
    el._t = setTimeout(() => el.classList.add("hidden"), 3000);
  }

  function esc(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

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

  // 테마 토글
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

  $("notifyTestBtn").addEventListener("click", async () => {
    try {
      const res = await api("/api/notify/test", { method: "POST" });
      showToast(res.message);
    } catch (e) { showToast(e.message); }
  });

  $("publishBtn").addEventListener("click", async () => {
    if (!confirm("현재 등록된 사용처와 정책 설정으로 앱 번들(stores.json.gz / manifest.json)을 배포하시겠습니까?")) return;
    $("publishBtn").disabled = true;
    try {
      const res = await api("/api/publish", { method: "POST" });
      showToast(`배포 완료: ${res.manifest.version} (${res.manifest.totalCount}곳)`);
      await refreshStatus();
      if (state.activeTab === "upload") await loadRuns();
    } catch (e) {
      showToast(`배포 실패: ${e.message}`);
    } finally {
      $("publishBtn").disabled = false;
    }
  });

  // 탭 전환
  document.querySelectorAll("#mainTabs .tab-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      const tab = btn.dataset.tab;
      state.activeTab = tab;
      document.querySelectorAll("#mainTabs .tab-btn").forEach((b) => b.classList.toggle("active", b === btn));
      document.querySelectorAll(".tab-panel").forEach((p) => p.classList.toggle("hidden", p.id !== `tab-${tab}`));
      if (tab === "upload") loadRuns();
      if (tab === "stores") loadStores();
      if (tab === "failures") loadFailures();
      if (tab === "policy") loadPolicy();
      if (tab === "logs") loadLogs();
    });
  });

  async function init() {
    const me = await api("/api/me");
    state.csrfToken = me.csrfToken;
    state.username = me.username;
    state.meta = await api("/api/meta");
    populateMetaSelects();
    await refreshStatus();
    await loadRuns();
    setInterval(refreshStatus, 5000);
  }

  function populateMetaSelects() {
    const sgIds = ["upDefaultSigungu", "upSelectedSigungu", "stSigungu", "flSigungu", "drSigungu", "addSigungu"];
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
        banner.classList.remove("hidden");
        $("jobPhaseText").textContent = job.phase || "작업 중...";
        $("jobProgressText").textContent = `${job.processed} / ${job.total} (${job.percent}%)`;
        $("jobProgressFill").style.width = `${job.percent}%`;
      } else {
        const wasRunning = !banner.classList.contains("hidden");
        banner.classList.add("hidden");
        if (wasRunning) {
          if (job.lastError) showToast(`작업 오류: ${job.lastError}`);
          else if (job.lastResult) showToast("백그라운드 작업이 완료되었습니다.");
          if (state.activeTab === "upload") loadRuns();
          if (state.activeTab === "stores") loadStores();
          if (state.activeTab === "failures") loadFailures();
        }
      }
    } catch (_) {}
  }

  // ---------------- 탭 1: 엑셀 업로드 & 미리보기 ----------------
  $("upSigunguScope").addEventListener("change", () => {
    $("upSelectedSigunguWrap").classList.toggle("hidden", $("upSigunguScope").value !== "SELECTED_SIGUNGU");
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
    return {
      cardScope: $("upCardScope").value,
      mergeMode: $("upMergeMode").value,
      sigunguScope: $("upSigunguScope").value,
      selectedSigungu: $("upSigunguScope").value === "SELECTED_SIGUNGU" ? [$("upSelectedSigungu").value] : [],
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
      wrap.appendChild(sp);
      wrap.appendChild(sel);
      grid.appendChild(wrap);
    });

    const p = data.plan;
    const kpis = [
      ["신규 등록", p.addedCount, "badge-success"],
      ["카드사 병합", p.mergedCardCount, "badge-info"],
      ["정보 수정", p.updatedCount, "badge-info"],
      ["삭제 예정", p.removedCount, "badge-danger"],
      ["지오코딩 대상", p.needsGeocodeCount, "badge-warn"],
      ["중복/동일 스킵", p.skippedCount + p.duplicateInFileCount, "badge-neutral"],
      ["관외 제외", p.excludedOutsideCount, "badge-neutral"],
      ["수동편집 보호", p.lockedProtectedCount, "badge-neutral"],
    ];
    $("previewKpis").innerHTML = kpis
      .map(([lbl, val]) => `<div class="kpi-card"><div class="kpi-label">${lbl}</div><div class="kpi-value">${val.toLocaleString()}</div></div>`)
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
            <td><span class="badge ${cls}">${t}</span></td>
            <td>${esc(c.sigungu)}</td>
            <td><strong>${esc(c.name)}</strong></td>
            <td>${esc(c.categoryName)} <span class="muted">(${esc(c.rawCategory || "-")})</span></td>
            <td>${esc(c.address)}</td>
            <td>${esc((c.cardTypes || []).join(", "))}</td>
            <td class="muted">${esc(c.detail)}</td>
          </tr>`;
        })
        .join("");
    }
  }

  $("recalcPreviewBtn").addEventListener("click", async () => {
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
  });

  $("cancelPreviewBtn").addEventListener("click", () => {
    state.previewToken = "";
    state.previewData = null;
    $("previewCard").classList.add("hidden");
  });

  $("commitUploadBtn").addEventListener("click", async () => {
    if (!state.previewToken) return;
    try {
      await api("/api/uploads/commit", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          previewToken: state.previewToken,
          publishAfter: $("commitPublishAfter").checked,
        }),
      });
      state.previewToken = "";
      $("previewCard").classList.add("hidden");
      showToast("반영 및 지오코딩 작업이 시작되었습니다.");
      await refreshStatus();
    } catch (e) { showToast(e.message); }
  });

  async function loadRuns() {
    try {
      const data = await api("/api/runs?page=1&pageSize=20");
      const tbody = $("runsTableBody");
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
            <td>#${r.id}</td>
            <td>${typeBadge}</td>
            <td>${esc(r.filename)} ${r.published_version ? `<span class="badge badge-neutral">${esc(r.published_version)}</span>` : ""}</td>
            <td class="muted">${esc(r.card_scope || "-")} / ${esc(r.merge_mode || "-")}</td>
            <td>+${r.added_count}</td>
            <td>${r.updated_count}</td>
            <td>${r.merged_card_count}</td>
            <td>-${r.removed_count}</td>
            <td class="muted">${esc(r.finished_at || r.started_at)}</td>
            <td>${r.run_type === "upload" ? `<button class="btn btn-sm" data-run-id="${r.id}">변동 보기</button>` : "-"}</td>
          </tr>`;
        })
        .join("");
      tbody.querySelectorAll("button[data-run-id]").forEach((b) => {
        b.addEventListener("click", () => loadRunChanges(Number(b.dataset.runId)));
      });
    } catch (_) {}
  }

  async function loadRunChanges(runId) {
    const data = await api(`/api/runs/${runId}/changes?page=1&pageSize=100`);
    $("runChangesTitle").textContent = `회차 #${runId} 변동 내역 (${data.total}건)`;
    $("runChangesBox").classList.remove("hidden");
    $("runChangesBody").innerHTML = data.items.length
      ? data.items.map((c) => `<tr>
          <td><span class="badge badge-info">${esc(c.change_type)}</span></td>
          <td>${esc(c.sigungu)}</td>
          <td>${esc(c.name)}</td>
          <td>${esc(c.address)}</td>
          <td>${esc(c.card_summary)}</td>
          <td class="muted">${esc(c.detail)}</td>
        </tr>`).join("")
      : `<tr><td colspan="6" class="muted" style="text-align:center;">변동 내역 없음</td></tr>`;
  }
  $("closeRunChangesBtn").addEventListener("click", () => $("runChangesBox").classList.add("hidden"));
  $("refreshRunsBtn").addEventListener("click", loadRuns);

  // ---------------- 탭 2: 사용처 관리 ----------------
  function storeFilterQuery() {
    const params = new URLSearchParams();
    if ($("stQuery").value.trim()) params.set("q", $("stQuery").value.trim());
    if ($("stSigungu").value) params.set("sigungu", $("stSigungu").value);
    if ($("stCategory").value) params.set("category", $("stCategory").value);
    if ($("stCardType").value) params.set("cardType", $("stCardType").value);
    if ($("stStatus").value) params.set("status", $("stStatus").value);
    if ($("stGeocode").value) params.set("geocodeStatus", $("stGeocode").value);
    return params;
  }

  async function loadStores() {
    const params = storeFilterQuery();
    params.set("page", String(state.storesPage));
    params.set("pageSize", $("stPageSize").value);
    const data = await api(`/api/stores?${params.toString()}`);
    state.storesTotalPages = data.totalPages;
    $("stTotalLabel").textContent = `총 ${data.total.toLocaleString()}건`;
    $("stPageInfo").textContent = `${data.page} / ${data.totalPages}`;
    $("stPrevBtn").disabled = data.page <= 1;
    $("stNextBtn").disabled = data.page >= data.totalPages;

    const tbody = $("storesTableBody");
    if (!data.items.length) {
      tbody.innerHTML = `<tr><td colspan="7" class="muted" style="text-align:center;">검색 결과가 없습니다.</td></tr>`;
      return;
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
        return `<tr class="clickable" data-store-id="${esc(s.id)}">
          <td>${esc(s.sigungu)}</td>
          <td><strong>${esc(s.name)}</strong>${lockIcon}</td>
          <td>${esc(s.categoryName)}</td>
          <td><span class="badge badge-info">${esc(s.cardLabel)}</span></td>
          <td>${esc(s.address)}</td>
          <td>${geoBadge}</td>
          <td>${stBadge}</td>
        </tr>`;
      })
      .join("");
    tbody.querySelectorAll("tr[data-store-id]").forEach((tr) => {
      tr.addEventListener("click", () => openStoreDrawer(tr.dataset.storeId));
    });
  }

  $("stSearchBtn").addEventListener("click", () => { state.storesPage = 1; loadStores(); });
  $("stQuery").addEventListener("keydown", (e) => { if (e.key === "Enter") { state.storesPage = 1; loadStores(); } });
  $("stResetBtn").addEventListener("click", () => {
    ["stQuery", "stSigungu", "stCategory", "stCardType", "stGeocode"].forEach((id) => $(id).value = "");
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
  $("openAddStoreBtn").addEventListener("click", () => $("addStoreOverlay").classList.remove("hidden"));
  $("closeAddModalBtn").addEventListener("click", () => $("addStoreOverlay").classList.add("hidden"));
  $("addStoreForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    try {
      const payload = {
        name: $("addName").value.trim(),
        sigungu: $("addSigungu").value,
        category: $("addCategory").value,
        rawCategory: $("addRawCategory").value.trim(),
        address: $("addAddress").value.trim(),
        phone: $("addPhone").value.trim(),
        businessNo: $("addBizNo").value.trim(),
        latitude: $("addLat").value ? Number($("addLat").value) : null,
        longitude: $("addLng").value ? Number($("addLng").value) : null,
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
      $("addStoreOverlay").classList.add("hidden");
      showToast("사용처가 등록되었습니다.");
      await Promise.all([refreshStatus(), loadStores()]);
    } catch (err) { showToast(err.message); }
  });

  // 우측 상세/편집 드로어
  async function openStoreDrawer(storeId) {
    const data = await api(`/api/stores/${encodeURIComponent(storeId)}`);
    fillDrawer(data.store);
    $("drawerOverlay").classList.remove("hidden");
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
  }

  $("drCloseBtn").addEventListener("click", () => $("drawerOverlay").classList.add("hidden"));
  $("drawerOverlay").addEventListener("click", (e) => {
    if (e.target === $("drawerOverlay")) $("drawerOverlay").classList.add("hidden");
  });

  $("drEditForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    if (!state.currentStore) return;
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

  $("drDeleteRestoreBtn").addEventListener("click", async () => {
    if (!state.currentStore) return;
    const sid = state.currentStore.id;
    try {
      const res = state.currentStore.status === "active"
        ? await api(`/api/stores/${encodeURIComponent(sid)}`, { method: "DELETE" })
        : await api(`/api/stores/${encodeURIComponent(sid)}/restore`, { method: "POST" });
      fillDrawer(res.store);
      showToast(res.store.status === "active" ? "사용처가 복구되었습니다." : "사용처가 삭제 처리되었습니다.");
      refreshStatus();
      if (state.activeTab === "stores") loadStores();
    } catch (err) { showToast(err.message); }
  });

  $("drSaveCoordBtn").addEventListener("click", async () => {
    if (!state.currentStore) return;
    try {
      const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}/coordinates`, {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          latitude: Number($("drLat").value),
          longitude: Number($("drLng").value),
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

  $("drClearCoordBtn").addEventListener("click", async () => {
    if (!state.currentStore) return;
    try {
      const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}/coordinates`, { method: "DELETE" });
      fillDrawer(res.store);
      showToast("수동 좌표가 해제되었습니다.");
      refreshStatus();
    } catch (err) { showToast(err.message); }
  });

  $("drRegeocodeBtn").addEventListener("click", async () => {
    if (!state.currentStore) return;
    try {
      const res = await api(`/api/stores/${encodeURIComponent(state.currentStore.id)}/regeocode`, { method: "POST" });
      fillDrawer(res.store);
      showToast(res.geocoded ? `지오코딩 성공 (${res.stage})` : `지오코딩 실패: ${res.detail}`);
      refreshStatus();
      if (state.activeTab === "failures") loadFailures();
    } catch (err) { showToast(err.message); }
  });

  // ---------------- 탭 3: 지오코딩 실패 ----------------
  async function loadFailures() {
    const p = new URLSearchParams();
    if (state.failureReasonFilter) p.set("reasonCode", state.failureReasonFilter);
    if ($("flSigungu").value) p.set("sigungu", $("flSigungu").value);
    if ($("flQuery").value.trim()) p.set("q", $("flQuery").value.trim());
    p.set("page", String(state.failuresPage));
    const data = await api(`/api/geocode-failures?${p.toString()}`);
    state.failuresTotalPages = data.totalPages;
    $("flPageInfo").textContent = `${data.page} / ${data.totalPages} (총 ${data.total}건)`;
    $("flPrevBtn").disabled = data.page <= 1;
    $("flNextBtn").disabled = data.page >= data.totalPages;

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

    const tbody = $("failuresTableBody");
    if (!data.items.length) {
      tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">지오코딩 실패 항목이 없습니다.</td></tr>`;
      return;
    }
    tbody.innerHTML = data.items
      .map((f) => `<tr class="clickable" data-store-id="${esc(f.storeId)}">
        <td onclick="event.stopPropagation()"><input type="checkbox" class="fl-chk" value="${esc(f.storeId)}"></td>
        <td>${esc(f.sigungu)}</td>
        <td><strong>${esc(f.name)}</strong></td>
        <td>${esc(f.address)}</td>
        <td><span class="badge badge-danger">${esc(f.reasonLabel)}</span></td>
        <td class="muted">${esc((f.attemptedQueries || []).slice(0, 2).join(" / "))}</td>
      </tr>`)
      .join("");
    tbody.querySelectorAll("tr[data-store-id]").forEach((tr) => {
      tr.addEventListener("click", () => openStoreDrawer(tr.dataset.storeId));
    });
  }

  $("flSelectAll").addEventListener("change", () => {
    document.querySelectorAll(".fl-chk").forEach((c) => c.checked = $("flSelectAll").checked);
  });
  $("flSearchBtn").addEventListener("click", () => { state.failuresPage = 1; loadFailures(); });
  $("refreshFailuresBtn").addEventListener("click", loadFailures);
  $("flPrevBtn").addEventListener("click", () => { if (state.failuresPage > 1) { state.failuresPage--; loadFailures(); } });
  $("flNextBtn").addEventListener("click", () => { if (state.failuresPage < state.failuresTotalPages) { state.failuresPage++; loadFailures(); } });

  $("batchRegeocodeBtn").addEventListener("click", async () => {
    const ids = Array.from(document.querySelectorAll(".fl-chk:checked")).map((c) => c.value);
    if (!ids.length) { showToast("재시도할 매장을 먼저 선택하세요."); return; }
    try {
      await api("/api/geocode-failures/retry", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ storeIds: ids }),
      });
      showToast(`${ids.length}건 일괄 재지오코딩을 시작했습니다.`);
      refreshStatus();
    } catch (e) { showToast(e.message); }
  });

  // ---------------- 탭 4: 정책·공지 설정 ----------------
  async function loadPolicy() {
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
  }

  $("policyForm").addEventListener("submit", async (e) => {
    e.preventDefault();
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

  // ---------------- 탭 5: 서버 로그 ----------------
  async function loadLogs() {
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
    $("logViewer").textContent = data.lines.length ? data.lines.join("\n") : "(표시할 로그가 없습니다)";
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
