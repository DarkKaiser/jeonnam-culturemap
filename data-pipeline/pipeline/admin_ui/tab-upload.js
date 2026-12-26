import {
  $,
  ACTION_BADGES,
  CARD_SCOPE_LABELS,
  MERGE_MODE_LABELS,
  hooks,
  state,
} from "./admin-state.js";
import { abortSlot, api, isAbortError, nextSignal } from "./admin-api.js";
import {
  bindPaginationJump,
  esc,
  formatCardLabel,
  openConfirmModal,
  showToast,
  syncActiveRowHighlight,
  syncJobLockUI,
  syncUrlState,
  withBusy,
} from "./admin-ui.js";

export function updateSelectedSigunguCount() {
  const cnt = document.querySelectorAll("#upSelectedSigunguGrid input:checked").length;
  $("upSelectedSigunguCount").textContent = `${cnt}개`;
}

export function syncUploadModeUI() {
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
      showToast(
        "특정 시·군 직접 선택 모드에서는 동기화할 시·군을 1개 이상 선택해 주세요.",
        "warn"
      );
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

export function markPreviewStaleIfOpen() {
  if (state.previewToken && !$("previewCard").classList.contains("hidden")) {
    markPreviewStale(true);
  }
}

function applySelectedSigunguSet(allowedSet) {
  document
    .querySelectorAll("#upSelectedSigunguGrid input[type='checkbox']")
    .forEach((c) => {
      c.checked = allowedSet ? allowedSet.has(c.value) : false;
    });
  updateSelectedSigunguCount();
  markPreviewStaleIfOpen();
}

function gatherUploadOptions() {
  const isSync = $("upMergeMode").value === "scoped_sync";
  const sigunguScope = isSync ? $("upSigunguScope").value : "FILE_SIGUNGU";
  const selectedSigungu =
    isSync && sigunguScope === "SELECTED_SIGUNGU"
      ? Array.from(document.querySelectorAll("#upSelectedSigunguGrid input:checked")).map(
          (c) => c.value
        )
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
  const signal = nextSignal("uploadPreview");
  const prevToken = state.previewToken;
  const dropzone = $("dropzone");
  state.uploading = true;
  dropzone.classList.add("is-loading");
  $("selectedFileLabel").textContent = `분석 중: ${file.name} (${(file.size / 1024).toFixed(1)} KB)`;
  const fd = new FormData();
  fd.append("file", file);
  const opts = gatherUploadOptions();
  Object.entries(opts).forEach(([k, v]) =>
    fd.append(k, Array.isArray(v) ? v.join(",") : String(v))
  );
  try {
    const data = await api("/api/uploads/preview", { method: "POST", body: fd, signal });
    if (prevToken && prevToken !== data.previewToken) {
      api(`/api/uploads/preview/${encodeURIComponent(prevToken)}`, { method: "DELETE" }).catch(
        () => {}
      );
    }
    state.previewFilterMode = "all";
    renderPreview(data);
    $("selectedFileLabel").textContent = `선택된 파일: ${file.name} (${(file.size / 1024).toFixed(1)} KB)`;
    showToast("미리보기 계산이 완료되었습니다.", "success");
  } catch (e) {
    if (isAbortError(e)) return;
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
    $("prevSampleMeta").textContent =
      destTotal > 0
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

function renderPreviewRawSamples(data) {
  const rawRows = Array.isArray(data.sampleRawRows) ? data.sampleRawRows : [];
  const headers = Array.isArray(data.headers) ? data.headers : [];
  const colCount = Math.max(
    headers.length,
    ...rawRows.map((r) => (Array.isArray(r) ? r.length : 0)),
    0
  );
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
    emptyBadge.title =
      "상호명 컬럼이 비어 있어 제외된 행 수입니다. 헤더 행이나 상호명 매핑을 확인해 주세요.";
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
    .map(
      ([lbl, val]) =>
        `<div class="kpi-card"><div class="kpi-label">${esc(lbl)}</div><div class="kpi-value">${Number(val).toLocaleString()}</div></div>`
    )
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

  const sgCountsEntries = Object.entries(p.sigunguCounts || {}).sort(
    (a, b) => b[1] - a[1] || a[0].localeCompare(b[0], "ko")
  );
  const catCounts = Array.isArray(p.categoryCounts) ? p.categoryCounts : [];
  const distBox = $("prevDistBox");
  if (sgCountsEntries.length > 0 || catCounts.length > 0) {
    $("prevSigunguChips").innerHTML =
      sgCountsEntries.length > 0
        ? sgCountsEntries
            .map(
              ([sg, cnt]) =>
                `<span class="dist-chip dist-chip-static"><span>${esc(sg)}</span><span class="dist-chip-count">${Number(cnt).toLocaleString()}</span></span>`
            )
            .join("")
        : `<span class="muted">유입 시·군 없음</span>`;

    const incomingTotal = Math.max(0, Number(p.incomingUniqueCount || 0));
    let otherCnt = 0;
    $("prevCategoryChips").innerHTML =
      catCounts.length > 0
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
  if (state.uploading) {
    showToast("새 파일을 분석 중입니다. 잠시 후 다시 시도해 주세요.", "info");
    return;
  }
  if (state.recalcInFlight) {
    showToast("미리보기 재계산이 이미 진행 중입니다.", "info");
    return;
  }
  if (!validateUploadOptions()) {
    markPreviewStaleIfOpen();
    return;
  }
  const targetBtn = triggerBtn || $("recalcPreviewBtn");
  const reqToken = state.previewToken;
  const signal = nextSignal("uploadPreview");
  state.recalcInFlight = true;
  try {
    await withBusy(targetBtn, "재계산 중...", async () => {
      const selectedSheet = $("prevSheetSelect").value;
      const curHeaderRow = Number($("prevHeaderRow").value || 0);
      const sheetChanged = Boolean(
        state.previewData && selectedSheet !== state.previewData.selectedSheet
      );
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
        previewToken: reqToken,
        sheetName: selectedSheet,
        headerRowIndex,
        columnMapping,
      });
      try {
        const data = await api("/api/uploads/preview", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(payload),
          signal,
        });
        if (state.previewToken !== reqToken) return;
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
        if (isAbortError(e)) return;
        markPreviewStaleIfOpen();
        showToast(e.message, "error");
      }
    });
  } finally {
    state.recalcInFlight = false;
  }
}

function clearPreviewPanel({ deleteServer = false } = {}) {
  const prevToken = state.previewToken;
  abortSlot("uploadPreview");
  state.previewToken = "";
  state.previewData = null;
  if (deleteServer && prevToken) {
    api(`/api/uploads/preview/${encodeURIComponent(prevToken)}`, { method: "DELETE" }).catch(
      () => {}
    );
  }
  $("commitPublishAfter").checked = false;
  $("prevRawSampleWrap").classList.add("hidden");
  $("prevDistBox").classList.add("hidden");
  $("prevCardMismatchWarn").classList.add("hidden");
  $("toggleRawSampleBtn").setAttribute("aria-expanded", "false");
  $("toggleRawSampleBtn").textContent = "원본 시트 미리보기 (상위 10행)";
  markPreviewStale(false);
  $("previewCard").classList.add("hidden");
}

function formatSigunguScopeSummary(rawScope) {
  const items = String(rawScope || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
  if (!items.length) return "";
  if (items.length <= 3) return items.join(", ");
  return `${items.slice(0, 3).join(", ")} 외 ${items.length - 3}곳`;
}

export async function loadRuns({ _retried = false } = {}) {
  const signal = nextSignal("runs");
  const tbody = $("runsTableBody");
  tbody.innerHTML = `<tr><td colspan="10" class="muted" style="text-align:center;">이력을 불러오는 중...</td></tr>`;
  syncUrlState();
  try {
    const data = await api(`/api/runs?page=${state.runsPage}&pageSize=20`, { signal });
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
        const typeBadge =
          r.run_type === "publish"
            ? `<span class="badge badge-success">배포</span>`
            : `<span class="badge badge-info">업로드</span>`;
        const statusBadge =
          r.status === "failed"
            ? ` <span class="badge badge-danger" title="${esc(r.error_message || "작업 실패")}">실패</span>`
            : r.status === "running"
            ? ` <span class="badge badge-warn">진행중</span>`
            : "";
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
            subParts.push(
              `미확인 ${geoFail.toLocaleString()} · API ${apiCalls.toLocaleString()} / 캐시 ${cacheHits.toLocaleString()}`
            );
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
    if (isAbortError(e)) return;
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
    .map(
      ([code, label]) =>
        `<button type="button" class="btn btn-sm ${state.runChangesType === code ? "btn-primary" : ""}" data-rct="${esc(code)}">${esc(label)}</button>`
    )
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
  const signal = nextSignal("runChanges");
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
    const data = await api(`/api/runs/${runId}/changes?${p.toString()}`, { signal });
    if (state.runChangesRunId !== runId) return;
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
        if (tr.dataset.storeId) hooks.openStoreDrawer(tr.dataset.storeId, listIds);
      });
    });
    syncActiveRowHighlight();
  } catch (e) {
    if (isAbortError(e)) return;
    tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center;">변동 내역 조회 실패: ${esc(e.message)}</td></tr>`;
    showToast(`변동 내역 조회 오류: ${e.message}`, "error");
  }
}

export function initUploadTab() {
  hooks.loadRuns = loadRuns;
  hooks.markPreviewStaleIfOpen = markPreviewStaleIfOpen;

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
    if (
      state.previewToken &&
      state.previewData &&
      $("prevSheetSelect").value !== state.previewData.selectedSheet
    ) {
      recalcPreview({ forceAutoMapping: true, triggerBtn: $("recalcPreviewBtn") });
    } else {
      markPreviewStaleIfOpen();
    }
  });
  $("prevHeaderRow").addEventListener("input", markPreviewStaleIfOpen);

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

  $("prevFilterAllBtn").addEventListener("click", () => {
    state.previewFilterMode = "all";
    renderPreviewSampleTable();
  });
  $("prevFilterDestructiveBtn").addEventListener("click", () => {
    state.previewFilterMode = "destructive";
    renderPreviewSampleTable();
  });
  $("toggleRawSampleBtn").addEventListener("click", () => {
    const wrap = $("prevRawSampleWrap");
    const nextHidden = !wrap.classList.contains("hidden");
    wrap.classList.toggle("hidden", nextHidden);
    $("toggleRawSampleBtn").setAttribute("aria-expanded", String(!nextHidden));
    $("toggleRawSampleBtn").textContent = nextHidden
      ? "원본 시트 미리보기 (상위 10행)"
      : "원본 시트 미리보기 접기";
  });

  $("recalcPreviewBtn").addEventListener("click", () => {
    recalcPreview({ forceAutoMapping: false, triggerBtn: $("recalcPreviewBtn") });
  });
  $("resetMappingBtn").addEventListener("click", () => {
    recalcPreview({ forceAutoMapping: true, triggerBtn: $("resetMappingBtn") });
  });
  $("cancelPreviewBtn").addEventListener("click", () => clearPreviewPanel({ deleteServer: true }));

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
        {
          label: "신규 / 수정 / 카드병합",
          value: `${(plan?.addedCount || 0).toLocaleString()} / ${(plan?.updatedCount || 0).toLocaleString()} / ${(plan?.mergedCardCount || 0).toLocaleString()}건`,
        },
      ];
      if (removed > 0) {
        summaryItems.push({
          label: "삭제 예정 매장",
          value: `${removed.toLocaleString()}곳`,
          tone: "danger",
        });
      }
      if (stripped > 0) {
        summaryItems.push({
          label: "지원 카드사 해제 예정",
          value: `${stripped.toLocaleString()}곳`,
          tone: "warn",
        });
      }
      if (targetSg.length > 0) {
        summaryItems.push({ label: `대상 시·군 (${targetSg.length}곳)`, value: targetSg.join(", ") });
      }
      if (publishAfter) {
        summaryItems.push({
          label: "자동 앱 번들 배포",
          value: "반영 직후 즉시 배포",
          tone: "warn",
        });
      }
      const ok = await openConfirmModal({
        title:
          removed > 0 || stripped > 0 ? "파괴적 변경 포함 DB 반영 확인" : "DB 반영 및 즉시 배포 확인",
        message: "아래 변동 요약으로 마스터 DB 반영 및 지오코딩을 실행하시겠습니까?",
        alertText:
          removed > 0 || stripped > 0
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
        message:
          "신규·수정·카드병합·삭제 및 지오코딩 대상이 모두 0건입니다.\n그래도 빈 업로드 이력을 기록하시겠습니까?",
        alertText: "동일 파일을 중복 업로드했거나 컬럼 매핑이 비어 있을 수 있습니다.",
        alertVariant: "alert-warn",
        summaryItems: [
          { label: "유효 유입 매장", value: `${(plan?.incomingUniqueCount || 0).toLocaleString()}곳` },
          {
            label: "중복/동일 스킵",
            value: `${((plan?.skippedCount || 0) + (plan?.duplicateInFileCount || 0)).toLocaleString()}건`,
          },
        ],
        okText: "빈 이력으로 실행",
        okVariant: "btn-primary",
      });
      if (!ok) return;
    }
    await withBusy($("commitUploadBtn"), "반영 요청 중...", async () => {
      try {
        const res = await api("/api/uploads/commit", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            previewToken: state.previewToken,
            publishAfter,
          }),
        });
        hooks.trackStartedJob(res.job);
        clearPreviewPanel();
        showToast("반영 및 지오코딩 작업이 시작되었습니다.", "info");
        await hooks.refreshStatus();
        hooks.scheduleStatusPoll();
      } catch (e) {
        showToast(e.message, "error");
      }
    });
  });

  $("closeRunChangesBtn").addEventListener("click", () => {
    $("runChangesBox").classList.add("hidden");
    state.runChangesRunId = null;
  });
  $("runChangesPrevBtn").addEventListener("click", () => {
    if (state.runChangesPage > 1) {
      state.runChangesPage--;
      loadRunChanges();
    }
  });
  $("runChangesNextBtn").addEventListener("click", () => {
    if (state.runChangesPage < state.runChangesTotalPages) {
      state.runChangesPage++;
      loadRunChanges();
    }
  });
  $("refreshRunsBtn").addEventListener("click", loadRuns);
  $("runsPrevBtn").addEventListener("click", () => {
    if (state.runsPage > 1) {
      state.runsPage--;
      loadRuns();
    }
  });
  $("runsNextBtn").addEventListener("click", () => {
    if (state.runsPage < state.runsTotalPages) {
      state.runsPage++;
      loadRuns();
    }
  });
  bindPaginationJump({
    firstBtnId: "runsFirstBtn",
    lastBtnId: "runsLastBtn",
    inputId: "runsPageInput",
    getPage: () => state.runsPage,
    getTotalPages: () => state.runsTotalPages,
    setPage: (p) => {
      state.runsPage = p;
    },
    onLoad: loadRuns,
  });
}
