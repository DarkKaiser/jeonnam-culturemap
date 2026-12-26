import { $, hooks, state } from "./admin-state.js";
import { api, downloadFile, isAbortError, nextSignal } from "./admin-api.js";
import { copyToClipboard, esc, escapeRegExp, showToast, withBusy } from "./admin-ui.js";

function hasLogSelection() {
  const sel = window.getSelection ? window.getSelection() : null;
  if (!sel || sel.isCollapsed || !sel.toString().trim()) return false;
  const viewer = $("logViewer");
  return viewer.contains(sel.anchorNode) || viewer.contains(sel.focusNode);
}

function highlightLineText(rawLine, kwRe) {
  if (!kwRe) return esc(rawLine);
  const parts = String(rawLine).split(kwRe);
  return parts
    .map((part, idx) => (idx % 2 === 1 ? `<mark>${esc(part)}</mark>` : esc(part)))
    .join("");
}

function renderLogLines(lines, keyword = "") {
  if (!lines.length) {
    return `<span class="log-line">(표시할 로그가 없습니다)</span>`;
  }
  const kw = String(keyword || "").trim();
  const kwRe = kw ? new RegExp(`(${escapeRegExp(kw)})`, "gi") : null;
  return lines
    .map((line) => {
      let cls = "log-line";
      if (/\[(ERROR|CRITICAL)\]/.test(line)) {
        cls += " log-line-error";
      } else if (/\[(WARNING|WARN)\]/.test(line)) {
        cls += " log-line-warn";
      }
      return `<span class="${cls}">${highlightLineText(line, kwRe)}</span>`;
    })
    .join("\n");
}

export function stopLogPoll() {
  clearTimeout(state.logTimer);
  state.logTimer = null;
}

export function scheduleLogPoll() {
  stopLogPoll();
  if (!$("logAutoFollow").checked || state.sessionExpired) return;
  state.logTimer = setTimeout(async () => {
    state.logTimer = null;
    if (state.activeTab === "logs" && $("logAutoFollow").checked && !state.sessionExpired) {
      await loadLogs({ isAutoTick: true });
    }
    if ($("logAutoFollow").checked && !state.sessionExpired) {
      scheduleLogPoll();
    }
  }, 3000);
}

export async function loadLogs({ forceBottom = false, isAutoTick = false } = {}) {
  if (isAutoTick && hasLogSelection()) {
    $("logPausedBadge").classList.remove("hidden");
    return;
  }
  $("logPausedBadge").classList.add("hidden");
  const signal = nextSignal("logs");
  const viewer = $("logViewer");
  const wasNearBottom =
    !state.logLoadedOnce ||
    forceBottom ||
    viewer.scrollHeight - viewer.scrollTop - viewer.clientHeight < 48;
  try {
    const p = new URLSearchParams();
    const keyword = $("logKeyword").value.trim();
    if ($("logFileSelect").value) p.set("file", $("logFileSelect").value);
    p.set("level", $("logLevelSelect").value);
    p.set("lines", $("logLinesSelect").value);
    if (keyword) p.set("q", keyword);
    const data = await api(`/api/logs?${p.toString()}`, { signal });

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
    $("logCountBadge").textContent =
      totalMatched > lines.length
        ? `매칭 ${totalMatched.toLocaleString()}줄 중 최근 ${lines.length.toLocaleString()}줄`
        : `${lines.length.toLocaleString()}줄 표시`;
    viewer.innerHTML = renderLogLines(lines, keyword);
    state.logLoadedOnce = true;
    if (forceBottom || ($("logAutoFollow").checked && wasNearBottom)) {
      viewer.scrollTop = viewer.scrollHeight;
    }
  } catch (e) {
    if (isAbortError(e)) return;
    viewer.textContent = `로그 조회 실패: ${e.message}`;
    showToast(`로그 조회 오류: ${e.message}`, "error");
  }
}

export function initLogsTab() {
  hooks.loadLogs = loadLogs;
  hooks.scheduleLogPoll = scheduleLogPoll;
  hooks.stopLogPoll = stopLogPoll;

  document.addEventListener("selectionchange", () => {
    if (!$("logAutoFollow").checked) {
      $("logPausedBadge").classList.add("hidden");
      return;
    }
    $("logPausedBadge").classList.toggle("hidden", !hasLogSelection());
  });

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
  $("logKeyword").addEventListener("keydown", (e) => {
    if (e.key === "Enter") loadLogs({ forceBottom: true });
  });
  $("logDownloadBtn").addEventListener("click", () => {
    const file = $("logFileSelect").value;
    if (file) {
      downloadFile(`/api/logs/download?file=${encodeURIComponent(file)}`, $("logDownloadBtn"), file, {
        withBusy,
        showToast,
      });
    }
  });
  $("logAutoFollow").addEventListener("change", () => {
    stopLogPoll();
    $("logPausedBadge").classList.add("hidden");
    if ($("logAutoFollow").checked) {
      loadLogs({ forceBottom: true }).finally(() => {
        if ($("logAutoFollow").checked && !state.sessionExpired) {
          scheduleLogPoll();
        }
      });
    }
  });
}
