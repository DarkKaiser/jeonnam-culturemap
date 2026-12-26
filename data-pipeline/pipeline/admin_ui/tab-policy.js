import { $, hooks, state } from "./admin-state.js";
import { api, isAbortError, nextSignal } from "./admin-api.js";
import { showToast, withBusy } from "./admin-ui.js";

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

export function isPolicyDirty() {
  if (!state.policyLoaded) return false;
  return getPolicySnapshot() !== state.policyInitialSnapshot;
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
    const lenWarn =
      banner.length > 60 ? " · 문구가 길어 모바일에서 2줄 이상으로 표시될 수 있습니다" : "";
    bannerEl.textContent = `📢 ${banner} (${banner.length}자${lenWarn})`;
    bannerEl.classList.remove("is-empty");
  } else {
    bannerEl.textContent = "상단 공지 배너가 비어 있습니다. (앱에서 배너 숨김)";
    bannerEl.classList.add("is-empty");
  }
}

function updatePolicyDirtyUI() {
  $("policyDirtyBadge").classList.toggle("hidden", !isPolicyDirty());
  renderPolicyPreview();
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

export async function loadPolicy() {
  const signal = nextSignal("policy");
  try {
    const data = await api("/api/policy", { signal });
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
    if (isAbortError(e)) return;
    showToast(`정책 설정 조회 오류: ${e.message}`, "error");
  }
}

export function initPolicyTab() {
  hooks.loadPolicy = loadPolicy;
  hooks.isPolicyDirty = isPolicyDirty;

  bindPolicyUrlTest("polGov24TestBtn", "polGov24");
  bindPolicyUrlTest("polGjUrlTestBtn", "polGjUrl");
  bindPolicyUrlTest("polNhUrlTestBtn", "polNhUrl");

  [
    "polYear",
    "polAmount",
    "polDeadline",
    "polPeriod",
    "polBanner",
    "polGov24",
    "polGjUrl",
    "polGjPhone",
    "polNhUrl",
    "polNhPhone",
  ].forEach((id) => {
    const el = $(id);
    if (!el) return;
    el.addEventListener("input", updatePolicyDirtyUI);
    el.addEventListener("change", updatePolicyDirtyUI);
  });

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
        hooks.refreshStatus();
      } catch (err) {
        showToast(err.message, "error");
      }
    });
  });
}
