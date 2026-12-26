export const MAX_BATCH_REGEOCODE = 50;
export const VALID_TABS = new Set(["upload", "stores", "failures", "policy", "logs"]);

export const ACTION_BADGES = {
  add: ["신규", "badge-success"],
  restore: ["복구", "badge-success"],
  merge_card: ["카드병합", "badge-info"],
  update: ["수정", "badge-info"],
  card_strip: ["카드해제", "badge-warn"],
  remove: ["삭제", "badge-danger"],
};

export const CARD_SCOPE_LABELS = {
  BOTH: "공통(광주·농협)",
  GWANGJU_BANK: "광주은행",
  NH_CARD: "농협카드",
};

export const MERGE_MODE_LABELS = {
  upsert: "누적 병합",
  scoped_sync: "범위 동기화",
};

export const state = {
  csrfToken: "",
  username: "",
  meta: { sigunguList: [], citySigungu: [], countySigungu: [], categories: [] },
  activeTab: "upload",
  previewToken: "",
  previewData: null,
  previewStale: false,
  previewFilterMode: "all",
  recalcInFlight: false,
  publishFlowActive: false,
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
  lastDistSignature: "",
  statusTimer: null,
  statusInFlight: false,
  jobRunning: false,
  trackedJobId: 0,
  lastReportedJobId: 0,
  lastJobType: "",
  lastJobFailedItems: [],
  connFailureCount: 0,
  sessionExpired: false,
  initialized: false,
};

export const $ = (id) => document.getElementById(id);

/** 모듈 간 순환 참조를 피하기 위한 오케스트레이터 콜백 레지스트리 */
export const hooks = {
  activateTab: () => {},
  refreshStatus: async () => false,
  scheduleStatusPoll: () => {},
  trackStartedJob: () => {},
  executePublishBundle: async () => {},
  loadRuns: async () => {},
  loadStores: async () => null,
  loadFailures: async () => null,
  loadPolicy: async () => {},
  loadLogs: async () => {},
  scheduleLogPoll: () => {},
  stopLogPoll: () => {},
  isPolicyDirty: () => false,
  isAddModalDirty: () => false,
  closeAddModal: () => {},
  openStoreDrawer: async () => {},
  updateDrawerNav: () => {},
  markPreviewStaleIfOpen: () => {},
};
