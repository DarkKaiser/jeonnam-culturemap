import { $, hooks, state } from "./admin-state.js";

const activeControllers = new Map();

export function nextSignal(slot) {
  const prev = activeControllers.get(slot);
  if (prev) prev.abort();
  const ctrl = new AbortController();
  activeControllers.set(slot, ctrl);
  return ctrl.signal;
}

export function abortSlot(slot) {
  const prev = activeControllers.get(slot);
  if (prev) {
    prev.abort();
    activeControllers.delete(slot);
  }
}

export function isAbortError(err) {
  return Boolean(err && err.name === "AbortError");
}

export function showConnBanner(mode, message) {
  const banner = $("connStatusBanner");
  const isAuth = mode === "auth";
  banner.className = `conn-banner alert ${isAuth ? "alert-error" : "alert-warn"}`;
  $("connStatusText").textContent = message;
  $("connReloginLink").classList.toggle("hidden", !isAuth);
  banner.classList.remove("hidden");
}

export function hideConnBanner() {
  $("connStatusBanner").classList.add("hidden");
  $("connReloginLink").classList.add("hidden");
}

export function handleSessionExpired(message) {
  state.sessionExpired = true;
  clearTimeout(state.statusTimer);
  hooks.stopLogPoll();
  showConnBanner(
    "auth",
    message ||
      "관리자 세션이 만료되었습니다. 새 탭에서 다시 로그인한 뒤 [연결 다시 확인]을 누르면 편집 중인 내용을 잃지 않고 이어서 저장할 수 있습니다."
  );
}

export async function api(url, opts = {}) {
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
    try {
      return decodeURIComponent(utfMatch[1]);
    } catch (_) {}
  }
  const plainMatch =
    disposition.match(/filename="([^"]+)"/i) || disposition.match(/filename=([^;\s]+)/i);
  return plainMatch ? plainMatch[1] : fallback;
}

export async function downloadFile(url, btn, fallbackFilename, { withBusy, showToast }) {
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
