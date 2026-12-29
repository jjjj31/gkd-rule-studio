/**
 * 安卓版主壳（4300+ 行），包含首页和工作区的所有逻辑和 UI。
 * 首页：连接手机 → 勾选快照 → 进入工作区
 * 工作区：截图画布 + 底部 5 个标签页（场景/候选/Prompt/步骤/AI）+ 弹出层（测试管理/session 管理/调试报告）
 * 所有状态为 ~60 个 useState，面板为文件内函数组件。
 * @see ScreenshotCanvas 放大镜交互
 * @see deviceApi HTTP 通信
 */
import {
  BookOpen,
  Bot,
  Camera,
  Check,
  ChevronLeft,
  ChevronRight,
  ClipboardCopy,
  Copy,
  Download,
  FileText,
  Layers,
  ListChecks,
  ListOrdered,
  Loader2,
  Megaphone,
  Music2,
  Pencil,
  Plus,
  RefreshCw,
  ScanLine,
  Settings,
  SlidersHorizontal,
  Smartphone,
  Sparkles,
  Star,
  Trash2,
  Wifi,
  WifiOff,
  X,
} from "lucide-react";
import {
  DndContext,
  DragOverlay,
  MouseSensor,
  TouchSensor,
  closestCenter,
  useSensor,
  useSensors,
  type DragEndEvent,
  type DragOverEvent,
  type DragStartEvent,
  type DraggableAttributes,
  type DraggableSyntheticListeners,
  type Modifier,
} from "@dnd-kit/core";
import {
  SortableContext,
  horizontalListSortingStrategy,
  useSortable,
} from "@dnd-kit/sortable";
import { CSS } from "@dnd-kit/utilities";
import {
  forwardRef,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ButtonHTMLAttributes,
  type MouseEvent,
} from "react";
import {
  DEFAULT_RULE_SETTINGS,
  DEFAULT_SWIPE_PRESET_ID,
  RULE_SETTINGS_PRESETS,
  getRuleSettingsPresetsForMode,
} from "../data/ruleSettings";
import {
  buildCustomScenarioPrompt,
  loadCustomScenarios,
  parseCustomScenario,
  resolveCustomScenarioSettings,
  saveCustomScenarios,
  type CustomScenario,
} from "../lib/customScenario";
import {
  createAndroidFlowSteps,
  reassignAndroidFlowStepSnapshot,
  resolveAndroidFlowCanvasSnapshots,
  resolveAndroidSnapshotOpenMode,
  shouldShowSnapshotOpeningState,
} from "../lib/androidLiteFlow";
import { getCandidateGuidance } from "../lib/candidateGuidance";
import { describeRulePreview } from "../lib/authoringPreview";
import { ruleContentKey } from "../lib/candidateIdentity";
import { copyTextToClipboard } from "../lib/clipboard";
import { redactSecrets } from "../lib/secretRedaction";
import {
  clearDebugLog,
  collectConfiguredSecrets,
  debugLog,
  exportDebugReport,
  flushToAdbHelper,
  getDebugEntries,
} from "../lib/debugLog";
import {
  appendLocalRulesWithUniqueNames,
  createDeviceApiClient,
  extractDeviceOrigins,
  type DeviceApiClient,
} from "../lib/deviceApi";
import {
  getGkdChannel,
  isSupportedGkdApp,
} from "../lib/gkdTarget";
import {
  buildFlowHelpPrompt,
  createFlowAppRuleDraft,
  formatFlowStepActionBadge,
  stringifyFlowRuleDraft,
} from "../lib/flowDraft";
import { collectAppDraftPositionHardErrors } from "../lib/clickPosition";
import { buildHelpPrompt } from "../lib/helpPrompt";
import {
  applyAiProfileAutoTune,
  buildAiAutoRepairMessages,
  buildAiBatchFeedbackMessages,
  buildExternalFeedbackPrompt,
  buildAiGenerateMessages,
  collectCandidateSwipeSummaries,
  aiMessageTextContent,
  aiMessagesHaveImage,
  deleteAiProfile,
  getActiveAiProfile,
  isSameAiModelTarget,
  loadAiProfileStore,
  loadAiConfig,
  mergeSavedAiProfileConfig,
  normalizeAiConfig,
  overrideAiCandidateSwipeArg,
  parseAiCandidates,
  pickAiAutoTunePatch,
  requestAiCandidates,
  restoreAiCandidateSwipeArg,
  saveAiProfileStore,
  setActiveAiProfile,
  shouldRetryTextOnlyAfterMultimodalError,
  stripAiMessageImages,
  testAiConnection,
  upsertAiProfile,
  withAiGenerationTimeout,
  type AiCandidateFeedback,
  type AiChatMessage,
  type AiConnectionStatus,
  type AiModelConfig,
  type AiModelProfile,
  type AiModelProfileStore,
  type AiRuleCandidate,
  saveConnectionStatus,
  loadConnectionStatus,
  categorizeAiError,
} from "../lib/aiModel";
import {
  buildPresetSwipeDraft,
  detectSwipeAnchor,
  evaluateGkdSwipeArg,
  normalizeSwipeArgForCompare,
  pixelsToSwipeArg,
} from "../lib/swipeExpression";
import {
  buildCoordinateEnv,
  collectAppDraftSwipeHardErrors,
  evaluateSwipeGuardrails,
  formatSwipeSummary,
  resolveSwipeDraftToArg,
} from "../lib/swipeGuardrails";
import { pickExistingNode, pickNodeAtPoint } from "../lib/nodePicker";
import { generateRegionSelectorCandidates } from "../lib/regionCandidates";
import { normalizeSnapshot } from "../lib/snapshotNormalize";
import { screenshotMimeType } from "../lib/screenshotFormat";
import { buildSnapshotExport, saveExportedFile } from "../lib/snapshotExport";
import {
  loadSnapshotNames,
  persistSnapshotNames,
  removeSnapshotName,
  snapshotOptionLabel,
  type SnapshotNameMap,
} from "../lib/snapshotNames";
import { readMirroredPref, writeMirroredPref } from "../lib/nativePrefs";
import {
  assessAiAutoRepairNeed,
  verifyAiCandidates,
  rerankAiCandidates,
  buildAiStaticFailurePrompt,
  runAiAutoRepairLoop,
} from "../lib/aiCandidateVerification";
import { validateAiCandidateAgainstSnapshot } from "../lib/selectorMatcher";
import {
  createAppRuleDraft,
  selectFallbackCandidates,
  stringifyRuleDraft,
} from "../lib/ruleDraft";
import {
  addAppDraftToTestSubscription,
  createEmptyTestSubscription,
  exportRawSubscription,
  markImportedAndClearBuffer,
  wasSelectorImported,
  type TestSubscriptionDraft,
} from "../lib/testSubscription";
import {
  addAiSession,
  aiCandidateSourceKey,
  appendAiSessionFeedback,
  buildActiveTestSubscription,
  clearFinishedInlineTestItems,
  createEmptyInlineRuleTestingState,
  deleteAiSession,
  deleteInlineTestItem,
  endAllInlineTests,
  filterAiSessionsByMode,
  findInlineTestItem,
  markInlineTestItemImported,
  markInlineTestItemResult,
  prunePersistentInlineRuleTestingState,
  removeInlineTestItem,
  restartInlineTestItem,
  setAiSessionCandidates,
  startAiCandidateTest,
  startOfflineCandidateTest,
  type InlineAiFeedbackHistoryEntry,
  type InlineAiFeedbackHistoryItem,
  type InlineAiSession,
  type InlineRuleTestItem,
  type InlineRuleTestingState,
  type InlineTestStatus,
} from "../lib/inlineRuleTesting";
import { nodeLabel } from "../types/gkdSnapshot";
import type {
  DeviceSnapshotSummary,
  NormalizedSnapshotNode,
  NodePickResult,
  NodePoint,
  ParsedGkdSnapshot,
} from "../types/gkdSnapshot";
import type { FlowRuleStep } from "../types/flowDraft";
import type {
  AppRuleDraft,
  GkdSwipeArg,
  PromptScenarioInfo,
  RuleSettings,
  SelectorCandidate,
  SelectorValidation,
  SwipeDirectionPreset,
  SwipeDraftConfig,
} from "../types/ruleDraft";
import { ScreenshotCanvas } from "./ScreenshotCanvas";
import {
  GKD_SWIPE_TRAJECTORY_HINT,
  SwipeTrajectoryBar,
  draftFromSwipeArg,
  parseSwipeDraftDuration,
} from "./SwipeTrajectoryBar";
import { RulePreviewPanel } from "./RulePreviewPanel";
import { NodeSelectionPanel } from "./NodeSelectionPanel";
import { ConditionEditor } from "./ConditionEditor";
import AndroidUpdatePanel from "./AndroidUpdatePanel";
import AnnouncementModal from "./AnnouncementModal";
import { SubscriptionLibrary } from "./SubscriptionLibrary";
import { UserFeedbackPanel } from "./UserFeedbackPanel";
import { AppearanceSheet } from "./AppearanceSheet";
import { CandidateDrawer } from "./CandidateDrawer";
import { SheetSelectHost, type SheetSelectHostHandle } from "./SheetSelectHost";
import { SnapshotSelectionBar } from "./SnapshotSelectionBar";
import { ScreenshotRedactDialog } from "./ScreenshotRedactDialog";
import { SettingsTabView } from "./SettingsTabView";
import {
  AndroidAiConfigDialog,
  type AndroidAiConfigDialogHandle,
} from "./AndroidAiConfigDialog";
import {
  closeAllAndroidOverlays,
  dismissPopStateTransientPicker,
  dismissTopAndroidOverlay,
  hasActiveAndroidOverlay,
} from "./androidOverlayBack";
import {
  AndroidAiBatchFeedbackPanel,
  AndroidAiCandidateCard,
  AndroidAiPanel,
} from "./AndroidAiPanel";
import {
  collectAiCandidateSelectors,
  createEmptyAiModelConfig,
  formatAiError,
  isAiCandidateImported,
  rulePrimarySelectorsForCheck,
  type AiOperation,
  type AiUiMessage,
} from "./AndroidAiShared";
import { inlineStatusLabel, renderInlineCandidateActions } from "./AndroidInlineActions";
import {
  getResolvedAppearance,
  setFontScale,
  subscribeAppearance,
  type ResolvedAppearance,
} from "../lib/appearance";
import {
  type Announcement,
  fetchAnnouncement,
  getStoredLastReadId,
  hasUnreadAnnouncement,
  shouldShowAnnouncement,
} from "../lib/announcement";
import { buildLibraryTestSubscription } from "../lib/subscriptionTesting";
import { libraryContentKey } from "../lib/subscriptionLibrary";
import type { LibrarySelection, LibraryTest } from "../types/subscriptionLibrary";

const CUSTOM_SCENARIO_OPTION_ID = "__custom_scenario__";
type AndroidMainView = "home" | "library" | "tests" | "settings" | "workspace";
type AndroidWorkspaceTab = "scene" | "candidates" | "prompt" | "steps" | "ai";
const INLINE_TESTING_STORAGE_KEY = "gkd-rule-studio-inline-testing";
const SNAPSHOT_MEMORY_STORAGE_KEY = "gkd-rule-studio-snapshot-memory";

const MAIN_NAV_ITEMS: ReadonlyArray<{
  id: "home" | "library" | "tests" | "settings";
  label: string;
  Icon: typeof Camera;
}> = [
  { id: "home", label: "快照", Icon: Camera },
  { id: "library", label: "规则库", Icon: BookOpen },
  { id: "tests", label: "测试", Icon: ListChecks },
  { id: "settings", label: "设置", Icon: Settings },
];

const VIEW_TITLES: Record<Exclude<AndroidMainView, "workspace">, string> = {
  home: "GKD Rule Studio",
  library: "订阅规则库",
  tests: "测试管理",
  settings: "设置",
};

function readBrowserPreviewOptions(): { fixtureUrl: string } {
  return {
    fixtureUrl: import.meta.env.DEV
      ? import.meta.env.VITE_GKD_PREVIEW_FIXTURE?.trim() ?? "" : "",
  };
}

const BROWSER_PREVIEW = readBrowserPreviewOptions();

/**
 * 2026-11-03 发行版下架项。
 * 实现和测试暂时保留，仅从 Android 发行界面隐藏；恢复前需重新做真机验收。
 */
const ARCHIVED_RELEASE_UI = {
  locatorEditor: false,
  nodeSelectionPanel: false,
  ruleSnapshotPanel: false,
} as const;

interface SnapshotWorkspaceMemory {
  point: NodePoint | null;
  nodeId?: number;
  selectedCandidateId: string | null;
}

const MAIN_TRANSIENT_MS = 2500;

export function AndroidLiteApp() {
  const [deviceUrl, setDeviceUrl] = useState(
    () => BROWSER_PREVIEW.fixtureUrl
      || readMirroredPref("gkd-rule-builder-device-url")
      || "",
  );
  const [connectEditorOpen, setConnectEditorOpen] = useState(false);
  const [connectError, setConnectError] = useState("");
  const connectInputRef = useRef<HTMLInputElement | null>(null);
  const [client, setClient] = useState<DeviceApiClient | null>(null);
  const clientRef = useRef<DeviceApiClient | null>(null);
  const connectionAttemptRef = useRef(0);
  const previewAutoConnectRef = useRef(false);
  const [view, setView] = useState<AndroidMainView>("home");
  const viewRef = useRef<AndroidMainView>("home");
  viewRef.current = view;
  const [appearance, setAppearance] = useState<ResolvedAppearance>(() => getResolvedAppearance());
  const [appearanceSheetOpen, setAppearanceSheetOpen] = useState(false);
  const [sheetSelectOpen, setSheetSelectOpen] = useState(false);
  const sheetSelectRef = useRef<SheetSelectHostHandle | null>(null);
  const [candidateDrawerOpen, setCandidateDrawerOpen] = useState(false);
  const [deleteConfirmOpen, setDeleteConfirmOpen] = useState(false);
  const [deletingSnapshots, setDeletingSnapshots] = useState(false);
  const [redactSnapshot, setRedactSnapshot] = useState<ParsedGkdSnapshot | null>(null);
  const [redactLoading, setRedactLoading] = useState(false);
  const redactRequestSeqRef = useRef(0);
  const [libraryTests, setLibraryTests] = useState<LibraryTest[]>([]);
  const libraryTestRef = useRef<LibraryTest | null>(null);
  const [snapshots, setSnapshots] = useState<DeviceSnapshotSummary[]>([]);
  const [selectedSnapshotId, setSelectedSnapshotId] = useState("");
  const [selectedSnapshotIds, setSelectedSnapshotIds] = useState<Set<number>>(
    () => new Set(),
  );
  const [snapshot, setSnapshot] = useState<ParsedGkdSnapshot | null>(null);
  const [pickResult, setPickResult] = useState<NodePickResult | null>(null);
  const [ruleSettings, setRuleSettings] = useState<RuleSettings>(
    DEFAULT_RULE_SETTINGS,
  );
  const [scenarioId, setScenarioId] = useState("splash");
  const lastClickScenarioIdRef = useRef("splash");
  const lastSwipeScenarioIdRef = useRef<string | null>(null);
  const [aiSwipeDraftOverride, setAiSwipeDraftOverride] = useState<{
    candidateId: string;
    draft: SwipeDraftConfig;
  } | null>(null);
  const [swipeErrorFocusTick, setSwipeErrorFocusTick] = useState(0);
  const [canvasPickIntent, setCanvasPickIntent] = useState<
    "normal" | "repick" | "addFeature"
  >("normal");
  const [extraFeatureNodeIds, setExtraFeatureNodeIds] = useState<number[]>([]);
  const [customScenarios, setCustomScenarios] = useState<CustomScenario[]>(
    () => loadCustomScenarios(),
  );
  const [customScenarioName, setCustomScenarioName] = useState("");
  const [customScenarioText, setCustomScenarioText] = useState("");
  const [message, setMessage] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [openingId, setOpeningId] = useState<number | null>(null);
  const [exportingSnapshotId, setExportingSnapshotId] = useState<number | null>(null);
  const [snapshotNames, setSnapshotNames] = useState<SnapshotNameMap>(loadSnapshotNames);
  const [renamingSnapshotId, setRenamingSnapshotId] = useState<number | null>(null);
  const [renameDraft, setRenameDraft] = useState("");
  const [openingFlow, setOpeningFlow] = useState(false);
  const [capabilitiesOpen, setCapabilitiesOpen] = useState(false);
  const [copied, setCopied] = useState<
    "scene" | "rule" | "draft" | "flowDraft" | "flowPrompt" | null
  >(null);
  const [selectedCandidateId, setSelectedCandidateId] = useState<string | null>(
    null,
  );
  const [candidateEdits, setCandidateEdits] = useState<Record<string, SelectorCandidate[]>>({});
  const [editingCandidate, setEditingCandidate] = useState<{
    context: string; candidate: SelectorCandidate;
  } | null>(null);
  const [editingPreview, setEditingPreview] = useState<SelectorCandidate | null>(null);
  const [selectedAiCandidateId, setSelectedAiCandidateId] = useState<
    string | null
  >(null);
  const [activeTab, setActiveTab] = useState<AndroidWorkspaceTab>("scene");
  const [workspaceMode, setWorkspaceMode] = useState<"single" | "flow">("single");
  const [flowName, setFlowName] = useState("多步骤规则");
  const [flowDesc, setFlowDesc] = useState("");
  const [flowSteps, setFlowSteps] = useState<FlowRuleStep[]>([]);
  const [activeFlowStepId, setActiveFlowStepId] = useState<string | null>(null);
  const [testSubscription, setTestSubscription] = useState<TestSubscriptionDraft>(
    createEmptyTestSubscription,
  );
  const [inlineTesting, setInlineTesting] = useState<InlineRuleTestingState>(
    loadInlineTestingState,
  );
  const inlineTestingRef = useRef(inlineTesting);
  const [snapshotMemory, setSnapshotMemory] = useState<
    Record<string, SnapshotWorkspaceMemory>
  >(loadSnapshotWorkspaceMemory);
  const [aiProfileStore, setAiProfileStore] =
    useState<AiModelProfileStore>(loadAiProfileStore);
  const [aiConfig, setAiConfig] = useState<AiModelConfig>(loadAiConfig);
  const [aiConfigOpen, setAiConfigOpen] = useState(false);
  const [aiModelPickerOpen, setAiModelPickerOpen] = useState(false);
  const aiConfigDialogRef = useRef<AndroidAiConfigDialogHandle | null>(null);
  const [aiConnectionStatus, setAiConnectionStatus] =
    useState<AiConnectionStatus>(loadConnectionStatus);
  const [aiCandidates, setAiCandidates] = useState<AiRuleCandidate[]>([]);
  const [activeAiSessionId, setActiveAiSessionId] = useState<string | null>(
    () => loadInlineTestingState().aiSessions[0]?.id ?? null,
  );
  const [aiPendingCount, setAiPendingCount] = useState(0);
  const [aiOperation, setAiOperation] = useState<AiOperation>(null);
  const [aiRequestStartedAt, setAiRequestStartedAt] = useState<number | null>(null);
  const [aiElapsedSeconds, setAiElapsedSeconds] = useState(0);
  const [aiMessage, setAiMessageState] = useState<AiUiMessage | null>(null);
  const [externalAiMessage, setExternalAiMessage] = useState<string | null>(null);
  const [externalAiStaticFailurePrompt, setExternalAiStaticFailurePrompt] = useState<string | null>(null);
  const [aiPasteText, setAiPasteText] = useState("");
  const [aiGeneratedMode, setAiGeneratedMode] = useState<"single" | "flow" | null>(
    null,
  );
  const [externalAiCandidates, setExternalAiCandidates] = useState<
    AiRuleCandidate[]
  >([]);
  const [externalAiMode, setExternalAiMode] = useState<"single" | "flow" | null>(
    null,
  );
  const [externalAiSessionId, setExternalAiSessionId] = useState<string | null>(
    null,
  );
  const [aiDebugLogs, setAiDebugLogs] = useState<string[]>([]);
  const [aiSessionManagerOpen, setAiSessionManagerOpen] = useState(false);
  const [logPageOpen, setLogPageOpen] = useState(false);
  const [testPageOpen, setTestPageOpen] = useState(false);
  const [inlineSyncError, setInlineSyncError] = useState<string | null>(null);
  const [importingItemIds, setImportingItemIds] = useState<Set<string>>(
    () => new Set(),
  );
  const importingItemIdsRef = useRef<Set<string>>(new Set());
  const loadingCountRef = useRef(0);
  const aiRequestSeqRef = useRef(0);

  function beginLoading(): void {
    loadingCountRef.current += 1;
    setLoading(true);
  }

  function endLoading(): void {
    loadingCountRef.current = Math.max(0, loadingCountRef.current - 1);
    if (loadingCountRef.current === 0) {
      setLoading(false);
    }
  }
  const [updatePanelOpen, setUpdatePanelOpen] = useState(false);
  const [announcement, setAnnouncement] = useState<Announcement | null>(null);
  const [announcementModalOpen, setAnnouncementModalOpen] = useState(false);
  const [hasUnreadAnnouncementDot, setHasUnreadAnnouncementDot] = useState(false);
  const [supportOpen, setSupportOpen] = useState(false);
  const [userFeedback, setUserFeedback] = useState<{
    snapshot: ParsedGkdSnapshot | null;
    snapshotId: number | null;
    snapshotLoading: boolean;
    snapshotError: string;
    ruleText: string;
    errors: string;
    page: string;
  } | null>(null);
  const feedbackSnapshotRequestRef = useRef(0);
  const feedbackSnapshotUrlRef = useRef<string | null>(null);
  const [flowPreparing, setFlowPreparing] = useState(false);
  const pushedWorkspaceHistoryRef = useRef(false);
  const aiMessageTimerRef = useRef<number | null>(null);
  const mainMessageTimerRef = useRef<number | null>(null);
  const externalAiMessageTimerRef = useRef<number | null>(null);
  const prolongedMainRef = useRef(false);
  const syncQueueRef = useRef<Promise<boolean>>(Promise.resolve(true));
  const activeFlowStep =
    flowSteps.find((step) => step.id === activeFlowStepId) ?? null;
  const effectiveRuleSettings =
    workspaceMode === "flow"
      ? activeFlowStep?.ruleSettings ?? ruleSettings
      : ruleSettings;

  const extraFeatureNodes = useMemo(() => {
    if (!snapshot || extraFeatureNodeIds.length === 0) return [];
    const primaryId = pickResult?.pickedNode.id ?? null;
    const nodes: NormalizedSnapshotNode[] = [];
    for (let i = 0; i < extraFeatureNodeIds.length; i += 1) {
      const id = extraFeatureNodeIds[i];
      if (id === primaryId) continue;
      const found = snapshot.nodeById.get(id);
      if (found) nodes.push(found);
    }
    return nodes;
  }, [snapshot, extraFeatureNodeIds, pickResult?.pickedNode.id]);

  const extraFeatureChipItems = useMemo(
    () => extraFeatureNodes.map((node) => ({ id: node.id, label: nodeLabel(node) })),
    [extraFeatureNodes],
  );

  const generatedCandidates = useMemo(() => {
    if (!snapshot || !pickResult) return [];
    return generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: effectiveRuleSettings,
      pickResult,
      extraFeatureNodes,
    });
  }, [snapshot, pickResult, effectiveRuleSettings, extraFeatureNodes]);
  const candidateContext = `${snapshot?.id}|${pickResult?.pickedNode.id}|${extraFeatureNodeIds.join(",")}|${JSON.stringify(effectiveRuleSettings)}`;
  const candidates = useMemo(() => [
    ...(candidateEdits[candidateContext] ?? []), ...generatedCandidates,
  ], [candidateEdits, candidateContext, generatedCandidates]);
  const currentEditorCandidate = editingCandidate?.context === candidateContext
    ? editingCandidate.candidate : null;
  const selectedCandidate = useMemo(() => {
    if (currentEditorCandidate) return editingPreview;
    // 当 AI 候选被选中时，不要让普通候选回退到 candidates[0]，
    // 否则画布会同时显示普通候选的命中框而不是 AI 候选的。
    if (selectedCandidateId === null && selectedAiCandidateId !== null) {
      return null;
    }
    return (
      candidates.find((candidate) => candidate.id === selectedCandidateId) ??
      candidates[0] ??
      null
    );
  }, [candidates, selectedCandidateId, selectedAiCandidateId, currentEditorCandidate, editingPreview]);
  const selectedAiCandidate = selectedAiCandidateId
    ? (aiCandidates.find((c) => c.id === selectedAiCandidateId) ??
      externalAiCandidates.find((c) => c.id === selectedAiCandidateId) ??
      null)
    : null;
  const aiValidation = useMemo(() => {
    if (!selectedAiCandidate || !snapshot) return null;
    return validateAiCandidateAgainstSnapshot(selectedAiCandidate, snapshot);
  }, [selectedAiCandidate, snapshot]);
  const activeRuleDraft = useMemo(() => {
    if (selectedAiCandidate) return selectedAiCandidate.app;
    if (!snapshot || !selectedCandidate) return null;
    return createAppRuleDraft(snapshot, selectedCandidate,
      currentEditorCandidate ? [] : selectFallbackCandidates(selectedCandidate, candidates));
  }, [snapshot, selectedCandidate, selectedAiCandidate, candidates, currentEditorCandidate]);
  const activeRuleMatchSignature = useMemo(() => {
    if (!activeRuleDraft) return "";
    return JSON.stringify({
      id: activeRuleDraft.id,
      groups: activeRuleDraft.groups.map((g) => ({
        activityIds: g.activityIds,
        fastQuery: g.fastQuery,
        matchRoot: g.matchRoot,
        rules: g.rules.map((r) => ({
          activityIds: r.activityIds,
          fastQuery: r.fastQuery,
          matchRoot: r.matchRoot,
          matches: r.matches,
          anyMatches: r.anyMatches,
          excludeMatches: r.excludeMatches,
        })),
      })),
    });
  }, [activeRuleDraft]);
  const activeRuleDraftRef = useRef(activeRuleDraft);
  activeRuleDraftRef.current = activeRuleDraft;
  const activeRuleValidationCacheRef = useRef(
    new WeakMap<ParsedGkdSnapshot, Map<string, SelectorValidation>>(),
  );
  const activeRuleValidation = useMemo(() => {
    const draft = activeRuleDraftRef.current;
    if (!snapshot || !draft || !activeRuleMatchSignature) return null;
    let perSnapshot = activeRuleValidationCacheRef.current.get(snapshot);
    const cached = perSnapshot?.get(activeRuleMatchSignature);
    if (cached) return cached;
    const computed = validateAiCandidateAgainstSnapshot(
      { id: "preview", title: "", summary: "", risk: "", app: draft },
      snapshot,
    );
    if (!perSnapshot) {
      perSnapshot = new Map<string, SelectorValidation>();
      activeRuleValidationCacheRef.current.set(snapshot, perSnapshot);
    }
    if (perSnapshot.size >= 32) {
      const oldestKey = perSnapshot.keys().next().value;
      if (oldestKey !== undefined) perSnapshot.delete(oldestKey);
    }
    perSnapshot.set(activeRuleMatchSignature, computed);
    return computed;
  }, [snapshot, activeRuleMatchSignature]);
  const effectiveScenarioId =
    workspaceMode === "flow" && activeFlowStep
      ? activeFlowStep.scenarioId
      : scenarioId;
  const customScenarioEditorOpen =
    effectiveScenarioId === CUSTOM_SCENARIO_OPTION_ID;
  const scenarioInfo = useMemo(
    () => resolvePromptScenarioInfo(scenarioId, customScenarios),
    [scenarioId, customScenarios],
  );
  const stepScenarioInfos = useMemo(() => {
    const map: Record<string, PromptScenarioInfo | undefined> = {};
    for (const step of flowSteps) {
      map[step.id] = resolvePromptScenarioInfo(step.scenarioId, customScenarios);
    }
    return map;
  }, [flowSteps, customScenarios]);
  const flowDraft = useMemo(() => {
    return createFlowAppRuleDraft({ flowName, flowDesc, steps: flowSteps });
  }, [flowName, flowDesc, flowSteps]);
  const flowPreview = flowDraft ? stringifyFlowRuleDraft(flowDraft) : "";
  function getFlowPrompt(): string {
    return buildFlowHelpPrompt({
      flowName,
      flowDesc,
      steps: flowSteps,
      stepScenarios: stepScenarioInfos,
      audience: "builtin",
    });
  }
  function getSingleAiPrompt(): string {
    return buildHelpPrompt({
      snapshot,
      pickResult,
      ruleSettings,
      scenario: scenarioInfo,
      audience: "builtin",
      extraFeatureNodes,
    });
  }
  const selectedSnapshotList = useMemo(
    () => snapshots.filter((item) => selectedSnapshotIds.has(item.id)),
    [snapshots, selectedSnapshotIds],
  );
  const feedbackSnapshotOptions = useMemo(
    () =>
      snapshots.map((item) => ({
        id: item.id,
        label: snapshotOptionLabel(item, snapshotNames[String(item.id)] ?? null),
      })),
    [snapshots, snapshotNames],
  );
  const flowCanvasSnapshots = useMemo(
    () =>
      resolveAndroidFlowCanvasSnapshots({
        selectedSnapshots: selectedSnapshotList,
        availableSnapshots: snapshots,
        steps: flowSteps,
      }),
    [flowSteps, selectedSnapshotList, snapshots],
  );
  const activeSelectedSnapshotIndex = snapshot
    ? selectedSnapshotList.findIndex((item) => item.id === snapshot.id)
    : -1;
  const activeFlowSnapshotIndex = snapshot
    ? flowCanvasSnapshots.findIndex((item) => item.id === snapshot.id)
    : -1;
  const activeAiProfile = getActiveAiProfile(aiProfileStore);
  const aiLoading = aiPendingCount > 0;
  const currentAiSessionSnapshotId =
    workspaceMode === "flow" ? activeFlowStep?.snapshot.id : snapshot?.id;
  const currentAiSessionControlKey =
    workspaceMode === "flow"
      ? flowSteps.length > 0
        ? `flow:${flowSteps.map((step) => step.snapshot.id).join(",")}`
        : ""
      : controlKeyForPick(snapshot, pickResult);
  const currentAiSessionNodeId =
    workspaceMode === "flow"
      ? activeFlowStep?.pickResult?.pickedNode.id
      : pickResult?.pickedNode.id;
  const allModeAiSessions = filterAiSessionsByMode(inlineTesting, workspaceMode);
  const visibleAiSessions = allModeAiSessions.filter(
    (session) => session.source !== "external",
  );
  const externalAiSession =
    (externalAiSessionId
      ? inlineTesting.aiSessions.find((session) => session.id === externalAiSessionId)
      : undefined) ??
    allModeAiSessions.find(
      (session) =>
        session.source === "external" &&
        sessionMatchesCurrentAiContext(
          session,
          currentAiSessionSnapshotId,
          currentAiSessionControlKey,
          currentAiSessionNodeId,
        ),
    ) ??
    null;
  const activeAiSession =
    visibleAiSessions.find(
      (session) =>
        session.id === activeAiSessionId &&
        (!currentAiSessionSnapshotId ||
          sessionMatchesCurrentAiContext(
            session,
            currentAiSessionSnapshotId,
            currentAiSessionControlKey,
            currentAiSessionNodeId,
          )),
    ) ??
    visibleAiSessions.find((session) =>
      sessionMatchesCurrentAiContext(
        session,
        currentAiSessionSnapshotId,
        currentAiSessionControlKey,
        currentAiSessionNodeId,
      ),
    ) ??
    null;
  const activeTestingCount = inlineTesting.items.filter(
    (item) => item.status === "testing",
  ).length;
  const activeAiSessionHasTestingItem = activeAiSession
    ? inlineTesting.items.some(
        (item) =>
          item.aiSessionId === activeAiSession.id && item.status === "testing",
      )
    : false;
  const canGenerateAiRules =
    !activeAiSession ||
    (activeAiSession.candidates.length === 0 && !activeAiSessionHasTestingItem);

  const actionMode: "click" | "swipe" =
    effectiveRuleSettings.action === "swipe" ? "swipe" : "click";
  const selectedAiSwipeArg = selectedAiCandidate
    ? getCandidatePrimarySwipeArg(selectedAiCandidate)
    : null;
  const aiSwipeCandidate =
    selectedAiCandidate && selectedAiSwipeArg ? selectedAiCandidate : null;
  const aiSessionTriggerNode = useMemo(() => {
    if (!snapshot || !selectedAiCandidate) return null;
    const session = activeAiSession ?? externalAiSession;
    const fromSession = resolveSnapshotNodeById(snapshot, session?.nodeId);
    if (fromSession) return fromSession;
    if (workspaceMode === "flow" && activeFlowStep?.pickResult) {
      return activeFlowStep.pickResult.pickedNode;
    }
    return null;
  }, [
    activeAiSession,
    activeFlowStep,
    externalAiSession,
    selectedAiCandidate,
    snapshot,
    workspaceMode,
  ]);
  const activeTriggerNode = pickResult?.pickedNode ?? aiSessionTriggerNode;
  const showSwipeUi = actionMode === "swipe" || Boolean(aiSwipeCandidate);
  const localSwipeDraft: SwipeDraftConfig =
    effectiveRuleSettings.swipeDraft ??
    buildPresetSwipeDraft("up", "screen", 280);
  const aiDerivedSwipeDraft = useMemo(() => {
    if (!aiSwipeCandidate || !selectedAiSwipeArg || !snapshot) return null;
    return draftFromSwipeArg(selectedAiSwipeArg, snapshot, activeTriggerNode);
  }, [aiSwipeCandidate, activeTriggerNode, selectedAiSwipeArg, snapshot]);
  const activeSwipeDraft = aiDerivedSwipeDraft
    ? aiSwipeDraftOverride &&
      aiSwipeDraftOverride.candidateId === aiSwipeCandidate?.id
      ? aiSwipeDraftOverride.draft
      : aiDerivedSwipeDraft
    : localSwipeDraft;
  const resolvedLocalSwipeArg = useMemo(() => {
    const resolved = resolveSwipeDraftToArg(localSwipeDraft);
    return resolved.ok ? resolved.swipeArg : null;
  }, [localSwipeDraft]);
  const activeSwipeArg: GkdSwipeArg | null = aiSwipeCandidate
    ? selectedAiSwipeArg
    : resolvedLocalSwipeArg;
  const swipeEvaluation = useMemo(() => {
    if (!snapshot || !activeSwipeArg) return null;
    const result = evaluateGkdSwipeArg(
      activeSwipeArg,
      buildCoordinateEnv(snapshot, activeTriggerNode),
    );
    return result.ok ? result : null;
  }, [activeSwipeArg, activeTriggerNode, snapshot]);
  const activeGuardrailMatches = useMemo(() => {
    if (selectedAiCandidate) {
      const firstRule = selectedAiCandidate.app.groups[0]?.rules[0];
      return firstRule ? rulePrimarySelectorsForCheck(firstRule) : [];
    }
    return selectedCandidate?.rule.matches ?? [];
  }, [selectedAiCandidate, selectedCandidate]);
  const swipeGuardrailRule = useMemo(
    () => ({
      activityIds: effectiveRuleSettings.activityIds.trim()
        ? effectiveRuleSettings.activityIds
        : undefined,
      matchTime: effectiveRuleSettings.matchTime ?? undefined,
      actionMaximum: effectiveRuleSettings.actionMaximum ?? undefined,
      actionCd: effectiveRuleSettings.actionCd ?? undefined,
      matches: activeGuardrailMatches,
    }),
    [activeGuardrailMatches, effectiveRuleSettings],
  );
  const swipeTriggerSummary = useMemo(() => {
    if (activeTriggerNode) return nodeLabel(activeTriggerNode);
    if (aiSwipeCandidate) {
      const firstRule = aiSwipeCandidate.app.groups[0]?.rules[0];
      const matches = firstRule
        ? rulePrimarySelectorsForCheck(firstRule).join(" && ")
        : "";
      return matches || "AI 滑动候选";
    }
    return "";
  }, [activeTriggerNode, aiSwipeCandidate]);

  useEffect(() => {
    setAppearance(getResolvedAppearance());
    return subscribeAppearance(setAppearance);
  }, []);

  useEffect(() => {
    setCanvasPickIntent("normal");
    setExtraFeatureNodeIds([]);
  }, [snapshot?.id]);

  useEffect(() => {
    if (!BROWSER_PREVIEW.fixtureUrl || previewAutoConnectRef.current) return;
    previewAutoConnectRef.current = true;
    void connect();
  }, []);

  useEffect(() => {
    function handlePopState(event: PopStateEvent): void {
      if (!pushedWorkspaceHistoryRef.current) return;
      if (event.state?.gkdFeedbackMaskEditorBase) return;
      if (
        dismissPopStateTransientPicker({
          dismissSheetSelect: () => Boolean(sheetSelectRef.current?.dismiss()),
          dismissAiModelPicker: () =>
            Boolean(aiConfigDialogRef.current?.dismissModelPicker()),
        })
      ) {
        window.history.pushState(
          {
            ...(typeof window.history.state === "object" && window.history.state
              ? window.history.state
              : {}),
            gkdRuleBuilderView: viewRef.current,
          },
          "",
          window.location.href,
        );
        pushedWorkspaceHistoryRef.current = true;
        return;
      }
      if (event.state?.gkdRuleBuilderView === "library" && viewRef.current === "library") {
        setView("library");
        return;
      }
      pushedWorkspaceHistoryRef.current = false;
      closeAllAndroidOverlays({
        cancelRedactLoading,
        closeRedactSnapshot,
        closeDeleteConfirm: () => setDeleteConfirmOpen(false),
        closeCapabilities: () => setCapabilitiesOpen(false),
        closeAppearanceSheet: () => setAppearanceSheetOpen(false),
        closeCandidateDrawer: () => setCandidateDrawerOpen(false),
        closeUserFeedback,
        closeTestPage: () => setTestPageOpen(false),
        closeAiSessionManager: () => setAiSessionManagerOpen(false),
        closeLogPage: () => setLogPageOpen(false),
        closeAiConfig: closeAiConfigDialog,
        closeUpdatePanel: () => setUpdatePanelOpen(false),
        closeAnnouncementModal: () => setAnnouncementModalOpen(false),
        closeSupport: () => setSupportOpen(false),
      });
      setView("home");
      setMessage(null);
    }

    window.addEventListener("popstate", handlePopState);
    return () => {
      window.removeEventListener("popstate", handlePopState);
      clearAllTransientMessages();
    };
  }, []);

  useEffect(() => () => {
    feedbackSnapshotRequestRef.current += 1;
    redactRequestSeqRef.current += 1;
    releaseFeedbackSnapshotUrl();
  }, []);

  useEffect(() => {
    const recoverPointerEvents = () => {
      if (document.body.style.pointerEvents === "none") {
        document.body.style.pointerEvents = "";
      }
      if (document.documentElement.style.pointerEvents === "none") {
        document.documentElement.style.pointerEvents = "";
      }
    };

    recoverPointerEvents();
    const timer = window.setInterval(recoverPointerEvents, 1200);
    window.addEventListener("pointerup", recoverPointerEvents);
    window.addEventListener("touchend", recoverPointerEvents);
    window.addEventListener("touchcancel", recoverPointerEvents);
    window.addEventListener("blur", recoverPointerEvents);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener("pointerup", recoverPointerEvents);
      window.removeEventListener("touchend", recoverPointerEvents);
      window.removeEventListener("touchcancel", recoverPointerEvents);
      window.removeEventListener("blur", recoverPointerEvents);
    };
  }, []);

  useEffect(() => {
    if (view === "home" || pushedWorkspaceHistoryRef.current) return;

    window.history.pushState(
      {
        ...(typeof window.history.state === "object" && window.history.state
          ? window.history.state
          : {}),
        gkdRuleBuilderView: view,
      },
      "",
      window.location.href,
    );
    pushedWorkspaceHistoryRef.current = true;
  }, [view]);

  useEffect(() => {
    const hasOverlay = hasActiveAndroidOverlay({
      sheetSelectOpen,
      aiModelPickerOpen,
      redactSnapshot: Boolean(redactSnapshot),
      redactLoading,
      deleteConfirmOpen,
      capabilitiesOpen,
      appearanceSheetOpen,
      candidateDrawerOpen,
      userFeedback: Boolean(userFeedback),
      testPageOpen,
      aiSessionManagerOpen,
      logPageOpen,
      aiConfigOpen,
      updatePanelOpen,
      announcementModalOpen,
      supportOpen,
    });
    window.GkdAndroidBridge?.setBackVisible?.(view !== "home" || hasOverlay);
    window.__GkdAndroidBack = () => backHome();
    return () => {
      window.__GkdAndroidBack = undefined;
      window.GkdAndroidBridge?.setBackVisible?.(false);
    };
  }, [
    view,
    sheetSelectOpen,
    aiModelPickerOpen,
    redactSnapshot,
    redactLoading,
    deleteConfirmOpen,
    deletingSnapshots,
    capabilitiesOpen,
    appearanceSheetOpen,
    candidateDrawerOpen,
    userFeedback,
    testPageOpen,
    aiSessionManagerOpen,
    logPageOpen,
    aiConfigOpen,
    updatePanelOpen,
    announcementModalOpen,
    supportOpen,
  ]);

  useEffect(() => {
    inlineTestingRef.current = inlineTesting;
    saveInlineTestingState(inlineTesting);
  }, [inlineTesting]);

  useEffect(() => {
    saveSnapshotWorkspaceMemory(snapshotMemory);
  }, [snapshotMemory]);

  useEffect(() => {
    if (!activeAiSession) {
      setAiCandidates([]);
      setAiGeneratedMode(null);
      setSelectedAiCandidateId(null);
      return;
    }
    setAiCandidates(activeAiSession.candidates ?? []);
    setAiGeneratedMode(activeAiSession.mode);
  }, [activeAiSession?.id, activeAiSession?.generation]);

  useEffect(() => {
    if (!externalAiSession) {
      setExternalAiCandidates([]);
      setExternalAiMode(null);
      return;
    }
    setExternalAiSessionId(externalAiSession.id);
    setExternalAiCandidates(externalAiSession.candidates ?? []);
    setExternalAiMode(externalAiSession.mode);
  }, [externalAiSession?.id, externalAiSession?.generation]);

  useEffect(() => {
    if (workspaceMode !== "flow" && activeTab === "steps") {
      setActiveTab("prompt");
    }
  }, [workspaceMode, activeTab]);

  // 启动时异步静默拉取软件公告（严格 2.5 秒超时与弱网保护）
  useEffect(() => {
    let cancelled = false;
    void (async () => {
      try {
        const data = await fetchAnnouncement();
        if (cancelled || !data) return;
        setAnnouncement(data);
        const lastRead = getStoredLastReadId();
        const unread = hasUnreadAnnouncement(data, lastRead);
        setHasUnreadAnnouncementDot(unread);

        if (shouldShowAnnouncement(data, lastRead)) {
          setAnnouncementModalOpen(true);
        }
      } catch {
        // 静默保护，启动绝不报错
      }
    })();
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    if (!aiLoading || !aiRequestStartedAt) {
      setAiElapsedSeconds(0);
      return;
    }

    const updateElapsed = () =>
      setAiElapsedSeconds(Math.max(0, Math.floor((Date.now() - aiRequestStartedAt) / 1000)));
    updateElapsed();
    const timer = window.setInterval(updateElapsed, 1000);
    return () => window.clearInterval(timer);
  }, [aiLoading, aiRequestStartedAt]);

  async function connect(): Promise<void> {
    const trimmedUrl = deviceUrl.trim();
    if (!trimmedUrl) {
      setConnectError("请填写 GKD HTTP 服务地址，例如 127.0.0.1:8888");
      window.requestAnimationFrame(() => connectInputRef.current?.focus());
      return;
    }
    const origins = extractDeviceOrigins(trimmedUrl);
    if (origins.length === 0) {
      setConnectError("地址格式无效，请输入如 127.0.0.1:8888 或完整 http:// 地址");
      window.requestAnimationFrame(() => connectInputRef.current?.focus());
      return;
    }
    const origin = origins[0];
    setConnectError("");

    const attempt = ++connectionAttemptRef.current;
    beginLoading();
    setMessage(null);
    clientRef.current = null;
    setClient(null);
    try {
      const nextClient = await createDeviceApiClient(origin);
      const nextSnapshots = await nextClient.getSnapshots();
      if (attempt !== connectionAttemptRef.current) return;
      clientRef.current = nextClient;
      setClient(nextClient);
      setSnapshots(nextSnapshots);
      setSelectedSnapshotId(nextSnapshots[0]?.id ? String(nextSnapshots[0].id) : "");
      setSelectedSnapshotIds(new Set());
      setDeviceUrl(nextClient.origin);
      setConnectEditorOpen(false);
      setConnectError("");
      if (!BROWSER_PREVIEW.fixtureUrl) {
        try {
          writeMirroredPref("gkd-rule-builder-device-url", nextClient.origin);
        } catch {
          // 记住设备地址失败不阻断已建立的连接。
        }
      }
      const connectedVersion = nextClient.serverInfo.gkdAppInfo?.versionName;
      showMainTransient(connectedVersion ? `已连接 GKD ${connectedVersion}` : "已连接 GKD");
      debugLog("network", "connect:ok", nextClient.origin, {
        serverInfo: nextClient.serverInfo,
        snapshotCount: nextSnapshots.length,
      });
      if (
        libraryTestRef.current ||
        inlineTestingRef.current.items.some((item) => item.status === "testing") ||
        inlineSyncError !== null
      ) {
        void syncInlineTestsToGkd(inlineTestingRef.current);
      }
    } catch (cause) {
      if (attempt !== connectionAttemptRef.current) return;
      const msg = cause instanceof Error ? cause.message : "连接设备失败";
      debugLog("error", "connect:fail", msg);
      setMessage(msg);
    } finally {
      endLoading();
    }
  }

  async function refreshSnapshots(): Promise<void> {
    if (!client) {
      await connect();
      return;
    }

    beginLoading();
    setMessage(null);
    try {
      const nextSnapshots = await client.getSnapshots();
      setSnapshots(nextSnapshots);
      setSelectedSnapshotId((current) => {
        if (nextSnapshots.some((item) => String(item.id) === current)) return current;
        return nextSnapshots[0]?.id ? String(nextSnapshots[0].id) : "";
      });
      setSelectedSnapshotIds((current) => {
        const availableIds = new Set(nextSnapshots.map((item) => item.id));
        return new Set([...current].filter((id) => availableIds.has(id)));
      });
      showMainTransient(`刷新成功：${nextSnapshots.length} 条快照`);
      debugLog("snapshot", "refresh:ok", `${nextSnapshots.length} snapshots`, {
        snapshotCount: nextSnapshots.length,
        selectedSnapshotId: selectedSnapshotId,
      });
    } catch (cause) {
      const msg = cause instanceof Error ? cause.message : "刷新快照失败";
      debugLog("error", "refresh:fail", msg);
      setMessage(msg);
    } finally {
      endLoading();
    }
  }

  /** 首页导出：保存 Markdown 文档和原格式截图。 */
  async function exportSnapshotFromHome(item: DeviceSnapshotSummary): Promise<void> {
    if (!client || exportingSnapshotId !== null) return;

    setExportingSnapshotId(item.id);
    setMessage(null);
    try {
      const [raw, screenshot] = await Promise.all([
        client.getSnapshot(item.id),
        client.getScreenshot(item.id),
      ]);
      const parsed = normalizeSnapshot(raw, "", `设备快照 ${item.id}`);
      const screenshotType = screenshotMimeType(new Uint8Array(screenshot));
      const files = buildSnapshotExport(
        parsed,
        new Date(),
        snapshotNames[String(item.id)],
        screenshotType,
      );
      await saveExportedFile(
        files.screenshotName,
        new Blob([screenshot], { type: screenshotType }),
      );
      await saveExportedFile(
        files.markdownName,
        new Blob([files.markdownContent], { type: "text/markdown" }),
      );
      showMainTransient(`已导出：${files.markdownName} + 截图`);
      debugLog("snapshot", "export:ok", `id=${item.id}`, {
        id: item.id,
        appId: parsed.appId,
        nodeCount: parsed.nodes.length,
      });
    } catch (cause) {
      const msg = cause instanceof Error ? cause.message : "导出快照失败";
      debugLog("error", "export:fail", msg, { id: item.id });
      setMessage(msg);
    } finally {
      setExportingSnapshotId(null);
    }
  }

  async function loadDeviceSnapshot(
    id: number | string = selectedSnapshotId,
    targetClient = client,
  ): Promise<void> {
    if (!targetClient || !id) return;

    const numericId = Number(id);
    if (shouldShowSnapshotOpeningState("flow-canvas")) {
      setOpeningId(numericId);
    }
    setMessage(null);
    try {
      const nextSnapshot = await targetClient.loadSnapshot(numericId);
      openSnapshot(nextSnapshot);
      setSelectedSnapshotId(String(numericId));
      setMessage(null);
      debugLog("snapshot", "load:ok", `id=${numericId} appId=${nextSnapshot.appId}`, {
        id: numericId,
        appId: nextSnapshot.appId,
        activityId: nextSnapshot.activityId,
        nodeCount: nextSnapshot.nodes.length,
      });
    } catch (cause) {
      const msg = cause instanceof Error ? cause.message : "加载快照失败";
      debugLog("error", "load:fail", msg, { id });
      setMessage(msg);
    } finally {
      setOpeningId(null);
    }
  }

  function openSnapshot(nextSnapshot: ParsedGkdSnapshot): void {
    const previousSnapshot = snapshot;
    if (previousSnapshot) {
      setSnapshotMemory((current) => ({
        ...current,
        [String(previousSnapshot.id)]: {
          point: pickResult?.point ?? null,
          nodeId: pickResult?.pickedNode.id,
          selectedCandidateId,
        },
      }));
    }
    const remembered = snapshotMemory[String(nextSnapshot.id)] ?? null;
    const rememberedNode = remembered?.nodeId === undefined ? undefined
      : nextSnapshot.nodeById.get(remembered.nodeId);
    const rememberedPick = rememberedNode ? pickExistingNode(nextSnapshot, rememberedNode)
      : remembered?.point ? pickNodeAtPoint(nextSnapshot, remembered.point) : null;
    setSnapshot((previous) => {
      if (previous) URL.revokeObjectURL(previous.screenshotUrl);
      return nextSnapshot;
    });
    setPickResult(rememberedPick);
    setSelectedCandidateId(remembered?.selectedCandidateId ?? null);
    // 切到新快照时清掉上一张快照残留的 AI 候选 / 选区，避免旧 AI 提示还停在新画布上。
    clearAiCandidateState();
    clearAllTransientMessages();
    setWorkspaceMode("single");
    setView("workspace");
    setActiveTab("scene");
    setRuleSettings((current) => {
      const nextPreset = RULE_SETTINGS_PRESETS.find((item) => item.id === scenarioId);
      if (nextPreset) {
        const built = nextPreset.build(nextSnapshot);
        return current.swipeDraft
          ? { ...built, swipeDraft: current.swipeDraft }
          : built;
      }
      const customScenario = customScenarios.find((item) => item.id === scenarioId);
      if (customScenario) {
        const built = resolveCustomScenarioSettings(customScenario, nextSnapshot);
        return built.action !== "swipe" && !built.swipeDraft && current.swipeDraft
          ? { ...built, swipeDraft: current.swipeDraft }
          : built;
      }
      return reconcileActivity(current, previousSnapshot, nextSnapshot);
    });
  }

  function handleRemoveExtraFeature(nodeId: number): void {
    setExtraFeatureNodeIds((current) => current.filter((id) => id !== nodeId));
  }

  function handlePointSelected(point: NodePoint, explicitNode?: NormalizedSnapshotNode): void {
    if (!snapshot) return;
    const nextPick = explicitNode ? { ...pickExistingNode(snapshot, explicitNode), point }
      : pickNodeAtPoint(snapshot, point);

    if (canvasPickIntent === "addFeature" && pickResult) {
      if (!nextPick) {
        setMessage("点击位置没有可见节点，请重新拖动放大镜瞄准");
        return;
      }
      if (nextPick.pickedNode.id === pickResult.pickedNode.id) {
        setMessage("这个节点已经是主目标了，请选择页面上另一个特征节点");
        return;
      }
      if (extraFeatureNodeIds.includes(nextPick.pickedNode.id)) {
        setCanvasPickIntent("normal");
        setMessage(`特征「${nodeLabel(nextPick.pickedNode)}」已在列表中`);
        return;
      }
      if (extraFeatureNodeIds.length >= 4) {
        setCanvasPickIntent("normal");
        setMessage("最多添加 4 个补充特征节点");
        return;
      }
      setExtraFeatureNodeIds((current) => [...current, nextPick.pickedNode.id]);
      setCanvasPickIntent("normal");
      setMessage(`已添加联合特征：${nodeLabel(nextPick.pickedNode)}（需同时出现才触发）`);
      return;
    }

    setEditingCandidate(null);
    setEditingPreview(null);
    setAiSwipeDraftOverride(null);
    if (nextPick) {
      setCanvasPickIntent("normal");
      setExtraFeatureNodeIds((current) =>
        current.filter((id) => id !== nextPick.pickedNode.id),
      );
    }
    setPickResult(nextPick);
    if (!nextPick) {
      setSelectedCandidateId(null);
      setSelectedAiCandidateId(null);
      setSnapshotMemory((current) => ({
        ...current,
        [String(snapshot.id)]: {
          point,
          selectedCandidateId: null,
        },
      }));
      setMessage("点击位置没有可见节点");
      debugLog("pick", "tap:miss", `point=(${point.x},${point.y}) snapshot=${snapshot.id}`, {
        point,
        snapshotId: snapshot.id,
      });
      syncActiveFlowStep({
        pickResult: null,
        candidates: [],
        selectedCandidate: null,
      });
      return;
    }
    debugLog("pick", "tap:hit", `node=#${nextPick.pickedNode.id} ${nodeLabel(nextPick.pickedNode)}`, {
      point,
      nodeId: nextPick.pickedNode.id,
      nodeLabel: nodeLabel(nextPick.pickedNode),
      ancestors: nextPick.ancestors.map((n) => ({ id: n.id, label: nodeLabel(n) })),
      clickableAncestor: nextPick.clickableAncestor?.id,
    });
    const keptExtraNodes = extraFeatureNodes.filter(
      (node) => node.id !== nextPick.pickedNode.id,
    );
    const nextCandidates = buildCandidates(
      snapshot,
      effectiveRuleSettings,
      nextPick,
      keptExtraNodes,
    );
    // 保留用户之前手动选的卡：在同一组候选中按 matches 匹配，不过度覆盖用户的意图
    const previousSelected = candidates.find(
      (c) => c.id === selectedCandidateId,
    );
    const previousMatchesKey =
      previousSelected?.rule.matches.join(" && ") ?? null;
    let nextSelectedCandidate = nextCandidates[0] ?? null;
    if (previousMatchesKey) {
      const kept = nextCandidates.find(
        (c) => c.rule.matches.join(" && ") === previousMatchesKey,
      );
      if (kept) nextSelectedCandidate = kept;
    }
    setSelectedCandidateId(nextSelectedCandidate?.id ?? null);
    setSelectedAiCandidateId(null);
    // 滑动模式重新选点时：按屏幕基准保持原轨迹；按节点基准的占比表达式
    // （width/height * ratio）沿用同一草稿即可随新触发节点边界等比重算。
    if (workspaceMode === "single") {
      const nextControlKey = controlKeyForPick(snapshot, nextPick);
      const matchingSession =
        filterAiSessionsByMode(inlineTestingRef.current, "single")
          .filter((item) => item.source !== "external")
          .find((item) =>
            sessionMatchesCurrentAiContext(
              item,
              snapshot.id,
              nextControlKey,
              nextPick.pickedNode.id,
            ),
          ) ?? null;
      setActiveAiSessionId(matchingSession?.id ?? null);
      setAiCandidates(matchingSession?.candidates ?? []);
      setAiGeneratedMode(matchingSession?.mode ?? null);
    }
    setSnapshotMemory((current) => ({
      ...current,
      [String(snapshot.id)]: {
        point,
        nodeId: nextPick.pickedNode.id,
        selectedCandidateId: nextSelectedCandidate?.id ?? null,
      },
    }));
    setActiveTab("candidates");
    debugLog("candidate", "generated", `${nextCandidates.length} candidates`, {
      count: nextCandidates.length,
      top: nextCandidates.slice(0, 3).map((c) => ({
        strategy: c.strategyName,
        score: c.risk.finalScore,
        matches: c.rule.matches.join(" && "),
      })),
    });
    setMessage(null);
    syncActiveFlowStep({
      snapshot,
      pickResult: nextPick,
      candidates: nextCandidates,
      selectedCandidate: nextSelectedCandidate,
    });
  }

  function selectScenario(nextScenarioId: string): void {
    setScenarioId(nextScenarioId);
    if (nextScenarioId === CUSTOM_SCENARIO_OPTION_ID) return;

    const preset = RULE_SETTINGS_PRESETS.find((item) => item.id === nextScenarioId);
    const custom = customScenarios.find((item) => item.id === nextScenarioId);
    let nextSettings =
      preset?.build(snapshot) ??
      (custom ? resolveCustomScenarioSettings(custom, snapshot) : undefined);
    if (!nextSettings) return;
    const previousSettings =
      workspaceMode === "flow" && activeFlowStep
        ? activeFlowStep.ruleSettings
        : ruleSettings;
    if (nextSettings.action !== "swipe" && previousSettings.swipeDraft) {
      nextSettings = { ...nextSettings, swipeDraft: previousSettings.swipeDraft };
    }
    if (nextSettings.action === "swipe") {
      lastSwipeScenarioIdRef.current = nextScenarioId;
    } else {
      lastClickScenarioIdRef.current = nextScenarioId;
    }

    if (workspaceMode === "flow" && activeFlowStep) {
      // flow 模式：场景参数写入当前激活步骤，候选重算后写回 step
      const { nextCandidates, nextSelected } = applyScenarioToCandidates({
        nextSettings,
        snapshot: activeFlowStep.snapshot,
        pickResult: activeFlowStep.pickResult,
        previousCandidates: activeFlowStep.candidates,
        previousSelectedId: activeFlowStep.selectedCandidate?.id ?? null,
        extraFeatureNodes,
      });
      updateFlowStep(activeFlowStep.id, {
        ruleSettings: nextSettings,
        scenarioId: nextScenarioId,
        candidates: nextCandidates,
        selectedCandidate: nextSelected,
      });
      // 如果当前画布就是该步骤的快照，同步本地候选状态
      if (snapshot?.id === activeFlowStep.snapshot.id) {
        setSelectedCandidateId(nextSelected?.id ?? null);
      }
    } else {
      // single 模式：写全局 ruleSettings + 本地候选
      setRuleSettings(nextSettings);
      if (snapshot && pickResult) {
        const { nextSelected } = applyScenarioToCandidates({
          nextSettings,
          snapshot,
          pickResult,
          previousCandidates: candidates,
          previousSelectedId: selectedCandidateId,
          extraFeatureNodes,
        });
        setSelectedCandidateId(nextSelected?.id ?? null);
        // 不调 syncActiveFlowStep（single 模式无需同步到步骤）
      }
    }
  }

  /** flow 模式：在步骤编辑器中切换场景 → 更新该步骤的 ruleSettings 并重算候选。 */
  function handleStepScenarioChange(
    stepId: string,
    nextScenarioId: string,
  ): void {
    const step = flowSteps.find((s) => s.id === stepId);
    if (!step) return;

    const preset = RULE_SETTINGS_PRESETS.find(
      (item) => item.id === nextScenarioId,
    );
    const custom = customScenarios.find(
      (item) => item.id === nextScenarioId,
    );
    let nextSettings =
      preset?.build(step.snapshot) ??
      (custom
        ? resolveCustomScenarioSettings(custom, step.snapshot)
        : undefined);
    if (!nextSettings) return;
    if (nextSettings.action !== "swipe" && step.ruleSettings.swipeDraft) {
      nextSettings = {
        ...nextSettings,
        swipeDraft: step.ruleSettings.swipeDraft,
      };
    }
    if (nextSettings.action === "swipe") {
      lastSwipeScenarioIdRef.current = nextScenarioId;
    } else {
      lastClickScenarioIdRef.current = nextScenarioId;
    }

    const { nextCandidates, nextSelected } = applyScenarioToCandidates({
      nextSettings,
      snapshot: step.snapshot,
      pickResult: step.pickResult,
      previousCandidates: step.candidates,
      previousSelectedId: step.selectedCandidate?.id ?? null,
    });
    updateFlowStep(stepId, {
      ruleSettings: nextSettings,
      scenarioId: nextScenarioId,
      candidates: nextCandidates,
      selectedCandidate: nextSelected,
    });
    // 如果当前画布就是该步骤的快照，同步本地候选状态
    if (snapshot?.id === step.snapshot.id) {
      setSelectedCandidateId(nextSelected?.id ?? null);
    }
  }

  function applyLocalSwipeDraft(nextDraft: SwipeDraftConfig): void {
    if (!snapshot) return;
    const nextSettings: RuleSettings = {
      ...effectiveRuleSettings,
      swipeDraft: nextDraft,
    };
    if (workspaceMode === "flow" && activeFlowStep) {
      const { nextCandidates, nextSelected } = applyScenarioToCandidates({
        nextSettings,
        snapshot: activeFlowStep.snapshot,
        pickResult: activeFlowStep.pickResult,
        previousCandidates: activeFlowStep.candidates,
        previousSelectedId: activeFlowStep.selectedCandidate?.id ?? null,
        extraFeatureNodes,
      });
      updateFlowStep(activeFlowStep.id, {
        ruleSettings: nextSettings,
        candidates: nextCandidates,
        selectedCandidate: nextSelected,
      });
      if (snapshot.id === activeFlowStep.snapshot.id) {
        setSelectedCandidateId(nextSelected?.id ?? null);
      }
      return;
    }
    setRuleSettings(nextSettings);
  }

  function applyAiCandidateUpdate(
    candidateId: string,
    updater: (candidate: AiRuleCandidate) => AiRuleCandidate,
  ): void {
    setAiCandidates((current) =>
      current.some((candidate) => candidate.id === candidateId)
        ? current.map((candidate) =>
            candidate.id === candidateId ? updater(candidate) : candidate,
          )
        : current,
    );
    setExternalAiCandidates((current) =>
      current.some((candidate) => candidate.id === candidateId)
        ? current.map((candidate) =>
            candidate.id === candidateId ? updater(candidate) : candidate,
          )
        : current,
    );
    const state = inlineTestingRef.current;
    if (
      !state.aiSessions.some((session) =>
        session.candidates.some((candidate) => candidate.id === candidateId),
      )
    ) {
      return;
    }
    commitInlineTestingState({
      ...state,
      aiSessions: state.aiSessions.map((session) =>
        session.candidates.some((candidate) => candidate.id === candidateId)
          ? {
              ...session,
              candidates: session.candidates.map((candidate) =>
                candidate.id === candidateId ? updater(candidate) : candidate,
              ),
            }
          : session,
      ),
    });
  }

  function handleSwipeDraftChange(nextDraft: SwipeDraftConfig): void {
    if (aiSwipeCandidate) {
      setAiSwipeDraftOverride({
        candidateId: aiSwipeCandidate.id,
        draft: nextDraft,
      });
      const resolved = resolveSwipeDraftToArg(nextDraft);
      if (!resolved.ok) return;
      const previousArg = getCandidatePrimarySwipeArg(aiSwipeCandidate);
      if (
        previousArg &&
        sameSwipeArg(previousArg, resolved.swipeArg)
      ) {
        return;
      }
      const nextArg = resolved.swipeArg;
      applyAiCandidateUpdate(aiSwipeCandidate.id, (candidate) =>
        overrideAiCandidateSwipeArg(candidate, nextArg),
      );
      return;
    }
    applyLocalSwipeDraft(nextDraft);
  }

  function handleSwipePixelsChange(points: {
    startX: number;
    startY: number;
    endX: number;
    endY: number;
  }): void {
    if (!snapshot) return;
    const env = buildCoordinateEnv(snapshot, activeTriggerNode);
    if (aiSwipeCandidate && selectedAiSwipeArg) {
      const anchor: "screen" | "node" =
        detectSwipeAnchor(selectedAiSwipeArg) === "node" ? "node" : "screen";
      const nextArg = pixelsToSwipeArg(
        points,
        anchor,
        env,
        selectedAiSwipeArg.duration,
      );
      if (
        sameSwipeArg(nextArg, selectedAiSwipeArg)
      ) {
        return;
      }
      setAiSwipeDraftOverride(null);
      applyAiCandidateUpdate(aiSwipeCandidate.id, (candidate) =>
        overrideAiCandidateSwipeArg(candidate, nextArg),
      );
      return;
    }
    const draft = localSwipeDraft;
    const anchor: "screen" | "node" =
      draft.anchor === "node" ? "node" : "screen";
    const duration =
      parseSwipeDraftDuration(draft) ?? (anchor === "screen" ? 280 : 200);
    const nextArg = pixelsToSwipeArg(points, anchor, env, duration);
    applyLocalSwipeDraft({
      anchor,
      direction: resolveSwipeArgDirection(nextArg, snapshot, activeTriggerNode),
      start: nextArg.start,
      end: nextArg.end ?? {},
      duration: nextArg.duration,
    });
  }

  function handleRestoreAiSwipe(candidateId: string): void {
    setAiSwipeDraftOverride(null);
    applyAiCandidateUpdate(candidateId, (candidate) =>
      restoreAiCandidateSwipeArg(candidate),
    );
  }

  function switchActionMode(nextMode: "click" | "swipe"): void {
    if (nextMode === actionMode) return;
    const targetSnapshot =
      workspaceMode === "flow"
        ? activeFlowStep?.snapshot ?? snapshot
        : snapshot;
    const currentScenarioId =
      workspaceMode === "flow" && activeFlowStep
        ? activeFlowStep.scenarioId
        : scenarioId;
    if (actionMode === "swipe") {
      lastSwipeScenarioIdRef.current = currentScenarioId;
    } else {
      lastClickScenarioIdRef.current = currentScenarioId;
    }

    let nextScenarioId: string;
    let nextSettings: RuleSettings;
    if (nextMode === "swipe") {
      const savedSwipeId = lastSwipeScenarioIdRef.current;
      const savedCustom = savedSwipeId
        ? customScenarios.find(
            (item) =>
              item.id === savedSwipeId && item.settings.action === "swipe",
          )
        : undefined;
      const preset =
        (savedSwipeId
          ? RULE_SETTINGS_PRESETS.find(
              (item) => item.id === savedSwipeId && item.mode === "swipe",
            )
          : undefined) ??
        RULE_SETTINGS_PRESETS.find(
          (item) => item.id === DEFAULT_SWIPE_PRESET_ID && item.mode === "swipe",
        );
      if (!savedCustom && !preset) return;
      nextScenarioId = savedCustom ? savedCustom.id : preset!.id;
      nextSettings = savedCustom
        ? resolveCustomScenarioSettings(savedCustom, targetSnapshot)
        : preset!.build(targetSnapshot);
      if (!targetSnapshot?.activityId && effectiveRuleSettings.activityIds) {
        nextSettings = {
          ...nextSettings,
          activityIds: effectiveRuleSettings.activityIds,
        };
      }
      if (effectiveRuleSettings.swipeDraft) {
        nextSettings = {
          ...nextSettings,
          swipeDraft: effectiveRuleSettings.swipeDraft,
        };
      }
      lastSwipeScenarioIdRef.current = nextScenarioId;
    } else {
      const savedClickId = lastClickScenarioIdRef.current || "splash";
      const savedCustom = customScenarios.find(
        (item) =>
          item.id === savedClickId && item.settings.action !== "swipe",
      );
      const preset =
        RULE_SETTINGS_PRESETS.find(
          (item) =>
            item.id === savedClickId && (item.mode ?? "click") === "click",
        ) ?? RULE_SETTINGS_PRESETS.find((item) => item.id === "splash");
      nextScenarioId = savedCustom ? savedCustom.id : preset?.id ?? "splash";
      nextSettings = savedCustom
        ? resolveCustomScenarioSettings(savedCustom, targetSnapshot)
        : preset
          ? preset.build(targetSnapshot)
          : { ...DEFAULT_RULE_SETTINGS };
      if (effectiveRuleSettings.swipeDraft) {
        nextSettings = {
          ...nextSettings,
          swipeDraft: effectiveRuleSettings.swipeDraft,
        };
      }
      lastClickScenarioIdRef.current = nextScenarioId;
    }
    setAiSwipeDraftOverride(null);
    setCanvasPickIntent("normal");

    if (workspaceMode === "flow" && activeFlowStep) {
      const { nextCandidates, nextSelected } = applyScenarioToCandidates({
        nextSettings,
        snapshot: activeFlowStep.snapshot,
        pickResult: activeFlowStep.pickResult,
        previousCandidates: activeFlowStep.candidates,
        previousSelectedId: activeFlowStep.selectedCandidate?.id ?? null,
        extraFeatureNodes,
      });
      updateFlowStep(activeFlowStep.id, {
        ruleSettings: nextSettings,
        scenarioId: nextScenarioId,
        candidates: nextCandidates,
        selectedCandidate: nextSelected,
      });
      if (snapshot?.id === activeFlowStep.snapshot.id) {
        setSelectedCandidateId(nextSelected?.id ?? null);
      }
      return;
    }
    setScenarioId(nextScenarioId);
    setRuleSettings(nextSettings);
    if (snapshot && pickResult) {
      const { nextSelected } = applyScenarioToCandidates({
        nextSettings,
        snapshot,
        pickResult,
        previousCandidates: candidates,
        previousSelectedId: selectedCandidateId,
        extraFeatureNodes,
      });
      setSelectedCandidateId(nextSelected?.id ?? null);
    }
  }

  async function copyScenePrompt(): Promise<void> {
    await copyTextToClipboard(buildCustomScenarioPrompt(snapshot));
    markCopied("scene");
  }

  async function copyRulePrompt(): Promise<void> {
    const prompt = buildHelpPrompt({
      snapshot,
      pickResult,
      ruleSettings,
      scenario: scenarioInfo,
      audience: "external",
      extraFeatureNodes,
    });
    await copyTextToClipboard(prompt);
    markCopied("rule");
  }

  function triggerSwipeFormErrorFocus(): void {
    setSwipeErrorFocusTick((current) => current + 1);
  }

  function validateCurrentSwipeDraftBeforeAction(
    reportError: (msg: string) => void = setMessage,
  ): boolean {
    if (actionMode !== "swipe") return true;
    const resolved = resolveSwipeDraftToArg(activeSwipeDraft);
    if (!resolved.ok) {
      const firstError =
        Object.values(resolved.errors)[0] ?? "滑动轨迹草稿不完整，请先修正高级设置";
      triggerSwipeFormErrorFocus();
      reportError(`无法继续：${firstError}`);
      return false;
    }
    if (snapshot) {
      const report = evaluateSwipeGuardrails({
        swipeArg: resolved.swipeArg,
        snapshot,
        triggerNode: activeTriggerNode,
        rule: swipeGuardrailRule,
      });
      if (report.hardErrors.length > 0) {
        triggerSwipeFormErrorFocus();
        reportError(`无法继续：${report.hardErrors[0]}`);
        return false;
      }
    }
    return true;
  }

  function validateSwipeDraftForApp(
    app: AppRuleDraft,
    targetSnapshot: ParsedGkdSnapshot | null = snapshot,
    targetNode: NormalizedSnapshotNode | null = activeTriggerNode,
    reportError: (msg: string) => void = setMessage,
  ): boolean {
    const hardErrors = [
      ...collectAppDraftSwipeHardErrors(app, targetSnapshot, targetNode),
      ...collectAppDraftPositionHardErrors(app, targetSnapshot, targetNode),
    ];
    if (hardErrors.length === 0) return true;
    if (actionMode === "swipe") {
      triggerSwipeFormErrorFocus();
    }
    reportError(`无法继续：${hardErrors[0]}`);
    return false;
  }

  function validateFlowSwipeStepsBeforeAction(
    reportError: (msg: string) => void = setMessage,
  ): boolean {
    for (let i = 0; i < flowSteps.length; i += 1) {
      const step = flowSteps[i];
      if (step.ruleSettings.action !== "swipe") continue;
      const stepDraft = step.ruleSettings.swipeDraft;
      if (!stepDraft) {
        reportError(`无法继续：第 ${i + 1} 步滑动规则缺少轨迹配置`);
        return false;
      }
      const resolved = resolveSwipeDraftToArg(stepDraft);
      if (!resolved.ok) {
        const firstError =
          Object.values(resolved.errors)[0] ?? "滑动轨迹草稿不完整";
        if (step.id === activeFlowStep?.id) {
          triggerSwipeFormErrorFocus();
        }
        reportError(`无法继续：第 ${i + 1} 步${firstError}`);
        return false;
      }
      const stepReport = evaluateSwipeGuardrails({
        swipeArg: resolved.swipeArg,
        snapshot: step.snapshot,
        triggerNode: step.pickResult?.pickedNode ?? null,
      });
      if (stepReport.hardErrors.length > 0) {
        if (step.id === activeFlowStep?.id) {
          triggerSwipeFormErrorFocus();
        }
        reportError(`无法继续：第 ${i + 1} 步${stepReport.hardErrors[0]}`);
        return false;
      }
    }
    return true;
  }

  async function copyFlowDraft(): Promise<void> {
    if (!flowPreview || !flowDraft) return;
    if (!validateFlowSwipeStepsBeforeAction(setMessage)) return;
    if (!validateSwipeDraftForApp(flowDraft, activeFlowStep?.snapshot ?? snapshot, activeFlowStep?.pickResult?.pickedNode ?? null, setMessage)) {
      return;
    }
    await copyTextToClipboard(flowPreview);
    markCopied("flowDraft");
  }

  async function copyFlowPrompt(): Promise<void> {
    if (flowSteps.length === 0) return;
    const prompt = buildFlowHelpPrompt({
      flowName,
      flowDesc,
      steps: flowSteps,
      stepScenarios: stepScenarioInfos,
      audience: "external",
    });
    await copyTextToClipboard(prompt);
    markCopied("flowPrompt");
  }

  async function openSelectedSnapshots(): Promise<void> {
    if (!client) return;

    const openMode = resolveAndroidSnapshotOpenMode(selectedSnapshotIds);
    if (openMode.mode === "none") return;
    if (openMode.mode === "flow" && openMode.ids.length >= 2) {
      setOpeningFlow(true);
      try {
        await switchToFlowMode();
      } finally {
        setOpeningFlow(false);
      }
      return;
    }
    await loadDeviceSnapshot(openMode.ids[0], client);
  }

  function importCustomScenario(): void {
    try {
      const scenario = parseCustomScenario(
        customScenarioText,
        snapshot,
        customScenarioName.trim(),
      );
      const nextScenarios = [scenario, ...customScenarios].slice(0, 20);
      setCustomScenarios(nextScenarios);
      saveCustomScenarios(nextScenarios);
      setScenarioId(scenario.id);
      setRuleSettings(resolveCustomScenarioSettings(scenario, snapshot));
      setCustomScenarioName("");
      setCustomScenarioText("");
      showMainTransient(`已导入场景：${scenario.name}`);
    } catch (cause) {
      setMessage(cause instanceof Error ? cause.message : "导入自定义场景失败");
    }
  }

  function deleteCustomScenario(scenarioId: string): void {
    const scenario = customScenarios.find((item) => item.id === scenarioId);
    if (!scenario || !window.confirm(
      `确定删除自定义场景「${scenario.name}」吗？\n仅删除场景模板，当前规则和流程步骤已应用的参数会保留。`,
    )) return;

    try {
      const nextScenarios = customScenarios.filter((item) => item.id !== scenarioId);
      // 持久化成功后再更新界面，写入失败时仍可重试。
      saveCustomScenarios(nextScenarios);
      setCustomScenarios(nextScenarios);
      showMainTransient(`已删除场景：${scenario.name}，已应用的规则参数已保留`);
    } catch {
      showMainTransient("删除场景失败，请检查设备存储空间后重试。");
    }
  }

  function addCurrentSnapshotToFlow(): void {
    if (!snapshot) {
      setMessage("请先打开一个快照");
      return;
    }

    // 新建步骤默认继承最后一步的场景（同屏多动作时省事）
    const lastStep = flowSteps.length > 0 ? flowSteps[flowSteps.length - 1] : null;
    const inheritedRuleSettings = lastStep?.ruleSettings ?? ruleSettings;
    const inheritedScenarioId = lastStep?.scenarioId ?? scenarioId;

    const nextStep: FlowRuleStep = {
      id: `android-flow-${snapshot.id}-${Date.now()}`,
      title: "",
      note: "",
      delayNote: "",
      ruleSettings: inheritedRuleSettings,
      scenarioId: inheritedScenarioId,
      snapshot,
      pickResult: null,
      candidates: [],
      selectedCandidate: null,
    };

    setFlowSteps((current) => [...current, nextStep]);
    setActiveFlowStepId(nextStep.id);
    setPickResult(null);
    setSelectedCandidateId(null);
    setWorkspaceMode("flow");
    setActiveTab("scene");
    showMainTransient("已添加新步骤，请在当前快照上选择目标控件");
  }

  function selectFlowStep(stepId: string): void {
    const step = flowSteps.find((item) => item.id === stepId);
    if (!step) return;

    setActiveFlowStepId(step.id);
    setSnapshot(step.snapshot);
    setSelectedSnapshotId(String(step.snapshot.id));
    setPickResult(step.pickResult);
    setSelectedCandidateId(step.selectedCandidate?.id ?? null);
    clearAiCandidateState();
    setMessage(null);
  }

  async function selectAdjacentFlowSnapshot(direction: -1 | 1): Promise<void> {
    if (!client || flowCanvasSnapshots.length <= 1) return;
    const currentIndex = activeFlowSnapshotIndex >= 0 ? activeFlowSnapshotIndex : 0;
    const next = flowCanvasSnapshots[currentIndex + direction];
    if (!next) return;
    await loadFlowCanvasSnapshot(next.id, client);
  }

  async function selectAdjacentSingleSnapshot(direction: -1 | 1): Promise<void> {
    if (!client || selectedSnapshotList.length <= 1) return;
    const currentIndex = activeSelectedSnapshotIndex >= 0 ? activeSelectedSnapshotIndex : 0;
    const next = selectedSnapshotList[currentIndex + direction];
    if (!next) return;
    await loadDeviceSnapshot(next.id, client);
  }

  function clearAiCandidateState(): void {
    setSelectedAiCandidateId(null);
    setAiCandidates([]);
    setAiGeneratedMode(null);
    setActiveAiSessionId(null);
    setExternalAiCandidates([]);
    setExternalAiMode(null);
    setExternalAiSessionId(null);
    setAiSwipeDraftOverride(null);
  }

  async function loadFlowCanvasSnapshot(
    id: number | string,
    targetClient = client,
  ): Promise<void> {
    if (!targetClient || !id) return;

    const numericId = Number(id);
    if (shouldShowSnapshotOpeningState("flow-canvas")) {
      setOpeningId(numericId);
    }
    setMessage(null);
    try {
      const nextSnapshot =
        snapshot?.id === numericId ? snapshot : await targetClient.loadSnapshot(numericId);
      const activeStep =
        flowSteps.find((step) => step.id === activeFlowStepId) ?? null;
      const stepIsOnNextSnapshot = activeStep?.snapshot.id === nextSnapshot.id;
      setSnapshot(nextSnapshot);
      if (activeStep && !stepIsOnNextSnapshot) {
        // 当前步骤绑定的是另一张快照 → 直接改绑，清空旧选点和候选
        setFlowSteps((current) =>
          current.map((step) =>
            step.id === activeStep.id
              ? reassignAndroidFlowStepSnapshot(step, nextSnapshot)
              : step,
          ),
        );
        setPickResult(null);
        setSelectedCandidateId(null);
        clearAiCandidateState();
        showMainTransient(`已切到快照 #${nextSnapshot.id}，请选择目标控件`);
      } else if (stepIsOnNextSnapshot) {
        // 当前步骤本来就绑定这张快照 → 恢复步骤上的选点
        setPickResult(activeStep?.pickResult ?? null);
        setSelectedCandidateId(
          activeStep?.selectedCandidate?.id ?? null,
        );
      } else {
        // 没有激活步骤 → 清空
        setPickResult(null);
        setSelectedCandidateId(null);
      }
      setSelectedSnapshotId(String(numericId));
    } catch (cause) {
      setMessage(cause instanceof Error ? cause.message : "切换快照失败");
    } finally {
      if (shouldShowSnapshotOpeningState("flow-canvas")) {
        setOpeningId(null);
      }
    }
  }

  async function switchToFlowMode(): Promise<void> {
    if (!client || flowPreparing) return;
    const ids =
      selectedSnapshotIds.size > 0
        ? snapshots.filter((item) => selectedSnapshotIds.has(item.id)).map((item) => item.id)
        : snapshot
          ? [snapshot.id]
          : [];
    const flowStepIds = flowSteps.map((step) => step.snapshot.id);
    const canReuseFlow =
      flowSteps.length > 0 &&
      ids.length === flowStepIds.length &&
      ids.every((id, index) => id === flowStepIds[index]);

    if (canReuseFlow) {
      setWorkspaceMode("flow");
      setView("workspace");
      setActiveTab("scene");
      return;
    }

    setFlowPreparing(true);
    setMessage(null);
    try {
      const loadedSnapshots: ParsedGkdSnapshot[] = [];
      for (const id of ids) {
        if (snapshot?.id === id) {
          loadedSnapshots.push(snapshot);
        } else {
          loadedSnapshots.push(await client.loadSnapshot(id));
        }
      }
      const steps = createAndroidFlowSteps(loadedSnapshots);
      const firstStep = steps[0] ?? null;
      if (!firstStep) {
        setMessage("请先打开快照");
        return;
      }
      setFlowSteps(steps);
      setActiveFlowStepId(firstStep.id);
      setFlowName(
        firstStep.snapshot.appInfo?.name
          ? `${firstStep.snapshot.appInfo.name}多步骤规则`
          : "多步骤规则",
      );
      setFlowDesc("");
      setSnapshot(firstStep.snapshot);
      setPickResult(firstStep.pickResult);
      setSelectedCandidateId(firstStep.selectedCandidate?.id ?? null);
      setSelectedSnapshotId(String(firstStep.snapshot.id));
      setWorkspaceMode("flow");
      setView("workspace");
      setActiveTab("scene");
      setMessage(null);
    } catch (cause) {
      setMessage(cause instanceof Error ? cause.message : "创建流程失败");
    } finally {
      setFlowPreparing(false);
    }
  }

  function updateFlowStep(
    stepId: string,
    patch: Partial<FlowRuleStep>,
  ): void {
    setFlowSteps((current) =>
      current.map((step) =>
        step.id === stepId
          ? {
              ...step,
              ...patch,
            }
          : step,
      ),
    );
  }

  function removeFlowStep(stepId: string): void {
    setFlowSteps((current) => current.filter((step) => step.id !== stepId));
    if (activeFlowStepId === stepId) {
      const nextStep = flowSteps.find((step) => step.id !== stepId) ?? null;
      if (nextStep) {
        selectFlowStep(nextStep.id);
      } else {
        setActiveFlowStepId(null);
      }
    }
  }

  function reorderFlowStep(sourceStepId: string, targetStepId: string): void {
    if (sourceStepId === targetStepId) return;

    setFlowSteps((current) => {
      const sourceIndex = current.findIndex((step) => step.id === sourceStepId);
      const targetIndex = current.findIndex((step) => step.id === targetStepId);
      if (sourceIndex < 0 || targetIndex < 0) return current;

      const next = [...current];
      const [sourceStep] = next.splice(sourceIndex, 1);
      if (!sourceStep) return current;
      next.splice(targetIndex, 0, sourceStep);
      return next;
    });
  }

  function syncActiveFlowStep(patch: Partial<FlowRuleStep>): void {
    if (workspaceMode !== "flow" || !activeFlowStepId) return;
    updateFlowStep(activeFlowStepId, patch);
  }

  function startRenameSnapshot(item: DeviceSnapshotSummary): void {
    setRenamingSnapshotId(item.id);
    setRenameDraft(snapshotNames[String(item.id)] ?? "");
  }

  function commitRenameSnapshot(id: number): void {
    const nextName = renameDraft.trim();
    const next = { ...snapshotNames };
    if (nextName) {
      next[String(id)] = nextName;
    } else {
      delete next[String(id)];
    }
    setSnapshotNames(next);
    persistSnapshotNames(next);
    setRenamingSnapshotId(null);
    setRenameDraft("");
    showMainTransient(nextName ? `已命名为「${nextName}」` : "已恢复默认名称");
  }

  function cancelRenameSnapshot(): void {
    setRenamingSnapshotId(null);
    setRenameDraft("");
  }

  function toggleSnapshotSelection(id: number): void {
    setSelectedSnapshotIds((current) => {
      const next = new Set(current);
      if (next.has(id)) {
        next.delete(id);
      } else {
        next.add(id);
      }
      return next;
    });
  }

  function handleCandidateSelect(candidate: SelectorCandidate): void {
    setEditingCandidate(null);
    setEditingPreview(null);
    setSelectedCandidateId(candidate.id);
    setSelectedAiCandidateId(null);
    setAiSwipeDraftOverride(null);
    if (snapshot) {
      setSnapshotMemory((current) => ({
        ...current,
        [String(snapshot.id)]: {
          point: pickResult?.point ?? current[String(snapshot.id)]?.point ?? null,
          nodeId: pickResult?.pickedNode.id ?? current[String(snapshot.id)]?.nodeId,
          selectedCandidateId: candidate.id,
        },
      }));
    }
    syncActiveFlowStep({
      candidates,
      selectedCandidate: candidate,
    });
  }

  function handleAiCandidateSelect(candidateId: string): void {
    setEditingCandidate(null);
    setEditingPreview(null);
    setSelectedAiCandidateId(candidateId);
    setSelectedCandidateId(null);
    setAiSwipeDraftOverride(null);
  }

  function commitInlineTestingState(nextState: InlineRuleTestingState): void {
    inlineTestingRef.current = nextState;
    setInlineTesting(nextState);
    saveInlineTestingState(nextState);
  }

  async function startCandidateInlineTest(candidate: SelectorCandidate): Promise<void> {
    if (!snapshot) {
      setMessage("请先打开一个快照");
      return;
    }
    if (!validateCurrentSwipeDraftBeforeAction(setMessage)) {
      return;
    }

    const draft = createAppRuleDraft(
      snapshot,
      candidate,
      selectFallbackCandidates(candidate, candidates),
    );
    if (!validateSwipeDraftForApp(draft, snapshot, activeTriggerNode, setMessage)) {
      return;
    }
    const nextState = startOfflineCandidateTest(inlineTestingRef.current, {
      mode: workspaceMode,
      snapshotId: snapshot.id,
      controlKey: controlKeyForPick(snapshot, pickResult),
      sourceKey: ruleContentKey(draft),
      title: humanStrategyTitle(candidate.strategyName),
      summary: candidate.title,
      appName: formatSnapshotAppName(snapshot),
      nodeId: pickResult?.pickedNode.id,
      selectorIndex: selectorDisplayIndex(candidates, candidate),
      thumbnailUrl: await createSnapshotThumbnail(snapshot),
      app: draft,
    });
    commitInlineTestingState(nextState);
    debugLog("candidate", "test:add", `${candidate.strategyName} score=${candidate.risk.finalScore}`, {
      strategy: candidate.strategyName,
      score: candidate.risk.finalScore,
      risk: candidate.risk.level,
      matches: candidate.rule.matches,
      sourceKey: candidate.rule.matches.join("\n"),
    });
    void syncInlineTestsToGkd(nextState, "已加入当前测试集合并同步到 GKD 测试");
  }

  async function startFlowInlineTest(): Promise<void> {
    if (!flowDraft) {
      setMessage("流程里还没有可测试的 selector");
      return;
    }
    if (!validateFlowSwipeStepsBeforeAction(setMessage)) {
      return;
    }
    if (
      !validateSwipeDraftForApp(
        flowDraft,
        activeFlowStep?.snapshot ?? snapshot,
        activeFlowStep?.pickResult?.pickedNode ?? null,
        setMessage,
      )
    ) {
      return;
    }

    const nextState = startOfflineCandidateTest(inlineTestingRef.current, {
      mode: "flow",
      snapshotId: activeFlowStep?.snapshot.id ?? snapshot?.id,
      controlKey: `flow:${flowSteps.map((step) => step.snapshot.id).join(",")}`,
      sourceKey: flowDraft.groups
        .flatMap((group) => group.rules.flatMap((rule) => rule.matches))
        .join("\n"),
      title: flowName,
      summary: `${flowSteps.length} 步流程`,
      appName: formatSnapshotAppName(activeFlowStep?.snapshot ?? snapshot),
      nodeId: activeFlowStep?.pickResult?.pickedNode.id,
      thumbnailUrl: activeFlowStep?.snapshot
        ? await createSnapshotThumbnail(activeFlowStep.snapshot)
        : snapshot
          ? await createSnapshotThumbnail(snapshot)
          : undefined,
      app: flowDraft,
    });
    commitInlineTestingState(nextState);
    void syncInlineTestsToGkd(nextState, "已将流程加入当前测试集合并同步到 GKD 测试");
  }

  function syncInlineTestsToGkd(
    _state = inlineTestingRef.current,
    successMessage = "当前测试集合已同步到 GKD 测试",
  ): Promise<boolean> {
    // All writers use the latest complete set when their turn starts, including library groups.
    const queued = syncQueueRef.current.catch(() => false).then(() =>
      runSyncToGkd(inlineTestingRef.current, successMessage),
    );
    syncQueueRef.current = queued;
    return queued;
  }

  async function runSyncToGkd(
    state: InlineRuleTestingState,
    successMessage: string,
  ): Promise<boolean> {
    const device = clientRef.current;
    const libraryAtStart = libraryTestRef.current;
    if (!device || !isSupportedGkdApp(device.serverInfo.gkdAppInfo)) {
      const offlineMsg = "未连接 GKD 1.13+ HTTP 服务，测试变更尚未同步到 GKD";
      setMessage(offlineMsg);
      setInlineSyncError(offlineMsg);
      if (libraryAtStart && libraryTestRef.current === libraryAtStart) {
        commitLibraryTest({ ...libraryAtStart, error: "未连接 GKD，测试变更尚未同步；请连接后同步。" });
      }
      return false;
    }

    const draft = buildActiveTestSubscription(state);
    const payload = buildLibraryTestSubscription(exportRawSubscription(draft),
      libraryAtStart && ["syncing", "testing", "failed"].includes(libraryAtStart.status) ? libraryAtStart : null);
    const summary = {
      appCount: payload.apps.length,
      groupCount: payload.apps.reduce((sum, app) => sum + app.groups.length, 0),
      ruleCount: payload.apps.reduce((sum, app) => sum + app.groups.reduce((n, group) => n + group.rules.length, 0), 0),
    };

    if (summary.ruleCount === 0) {
      // Still send empty subscription to clear GKD's in-memory rules.
    }

    beginLoading();
    setMessage(null);
    try {
      await device.updateSubscription(payload);
      const stillCurrent = device === clientRef.current && libraryTestRef.current === libraryAtStart;
      setInlineSyncError(null);
      if (libraryAtStart && stillCurrent) {
        commitLibraryTest({ ...libraryAtStart, error: undefined,
          status: ["syncing", "failed"].includes(libraryAtStart.status) ? "testing" : libraryAtStart.status });
      }
      if (stillCurrent) setLibraryTests((current) => current.map((test) => ({ ...test, error: undefined })));
      showMainTransient(
        stillCurrent ? `${successMessage}：${summary.ruleCount} 条规则` : "先前连接的测试已发送；当前目标或测试已变化，请同步当前集合。",
      );
      debugLog("sync", "gkd:ok", `${summary.ruleCount} rules`, {
        ruleCount: summary.ruleCount,
        appCount: summary.appCount,
        groupCount: summary.groupCount,
      });
      return true;
    } catch (cause) {
      const msg = cause instanceof Error ? cause.message : "导入到 GKD 失败";
      debugLog("error", "gkd:fail", msg);
      setMessage(msg);
      setInlineSyncError(`同步到 GKD 失败：${msg}。GKD 可能仍在运行上一次测试，请重试同步。`);
      if (libraryAtStart && libraryTestRef.current === libraryAtStart) {
        commitLibraryTest({ ...libraryAtStart,
          status: ["syncing", "testing"].includes(libraryAtStart.status) ? "failed" : libraryAtStart.status,
          error: `同步失败：${msg}。GKD 可能仍在运行上一次测试，请重试同步。` });
      }
      return false;
    } finally {
      endLoading();
    }
  }

  function commitLibraryTest(test: LibraryTest): void {
    libraryTestRef.current = test;
    setLibraryTests((current) => [test, ...current.filter((item) =>
      item.version !== test.version || libraryContentKey(item) !== libraryContentKey(test))]);
  }

  async function startLibraryTest(selection: LibrarySelection): Promise<void> {
    if (!clientRef.current || !isSupportedGkdApp(clientRef.current.serverInfo.gkdAppInfo)) {
      setMessage("请先连接 GKD 1.13+ HTTP 服务");
      return;
    }
    const previous = libraryTestRef.current;
    if (previous && ["syncing", "testing", "failed"].includes(previous.status)) {
      commitLibraryTest({ ...previous, status: "ended", error: undefined });
    }
    commitLibraryTest({ ...selection, status: "syncing" });
    await syncInlineTestsToGkd(inlineTestingRef.current, "所选规则组已发送，请在应用中测试");
  }

  async function finishLibraryTest(status: "ended" | "valid" | "invalid"): Promise<void> {
    const current = libraryTestRef.current;
    if (!current) return;
    commitLibraryTest({ ...current, status, error: undefined });
    await syncInlineTestsToGkd(inlineTestingRef.current, "已记录结果并结束规则库测试");
  }

  function endInlineTest(itemId: string): void {
    const nextState = removeInlineTestItem(inlineTestingRef.current, itemId);
    commitInlineTestingState(nextState);
    void syncInlineTestsToGkd(nextState, "已结束这条测试并同步 GKD");
  }

  function restartInlineTest(itemId: string): void {
    const nextState = restartInlineTestItem(inlineTestingRef.current, itemId);
    commitInlineTestingState(nextState);
    void syncInlineTestsToGkd(nextState, "已重新加入当前测试集合并同步 GKD");
  }

  function endAllActiveInlineTests(): void {
    const nextState = endAllInlineTests(inlineTestingRef.current);
    commitInlineTestingState(nextState);
    void syncInlineTestsToGkd(nextState, "已结束全部当前测试并同步 GKD");
  }

  function clearFinishedInlineTests(): void {
    const nextState = clearFinishedInlineTestItems(inlineTestingRef.current);
    commitInlineTestingState(nextState);
    showMainTransient("已清理已完成/无效的测试记录");
  }

  function deleteInlineTestRecord(itemId: string): void {
    const wasTesting = inlineTestingRef.current.items.some(
      (item) => item.id === itemId && item.status === "testing",
    );
    const nextState = deleteInlineTestItem(inlineTestingRef.current, itemId);
    commitInlineTestingState(nextState);
    if (wasTesting) {
      void syncInlineTestsToGkd(nextState, "已删除测试记录并同步 GKD");
    } else {
      showMainTransient("已删除测试记录");
    }
  }

  function markInlineTestResult(
    itemId: string,
    status: Exclude<InlineTestStatus, "idle" | "testing">,
    note?: string,
  ): void {
    const wasTesting = inlineTestingRef.current.items.some(
      (item) => item.id === itemId && item.status === "testing",
    );
    const nextState = markInlineTestItemResult(
      inlineTestingRef.current,
      itemId,
      status,
      Date.now(),
      note,
    );
    commitInlineTestingState(nextState);
    if (wasTesting) {
      void syncInlineTestsToGkd(nextState, "已记录测试结果并同步 GKD");
    } else {
      showMainTransient(`已标记为${inlineStatusLabel(status)}`);
    }
  }

  async function importInlineItem(item: InlineRuleTestItem): Promise<void> {
    if (!item.canImport) {
      setMessage("请先把这条规则标记为有效");
      return;
    }
    const itemSnapshot =
      snapshot &&
      item.snapshotId !== undefined &&
      String(item.snapshotId) === String(snapshot.id)
        ? snapshot
        : null;
    const itemNode =
      itemSnapshot && item.nodeId !== undefined
        ? resolveSnapshotNodeById(itemSnapshot, item.nodeId)
        : null;
    if (!validateSwipeDraftForApp(item.app, itemSnapshot, itemNode, setMessage)) {
      return;
    }
    if (isInlineItemImported(testSubscription, item)) {
      showMainTransient("该规则已导入过 GKD 本地规则，无需重复导入");
      return;
    }
    await saveInlineItemToLocalRules(item);
  }

  async function saveInlineItemToLocalRules(item: InlineRuleTestItem): Promise<void> {
    if (!client || !isSupportedGkdApp(client.serverInfo.gkdAppInfo)) {
      setMessage("请先连接 GKD 1.13+ HTTP 服务");
      return;
    }

    if (!item.canImport) {
      setMessage("请先把这条规则标记为有效，再导入");
      return;
    }

    if (importingItemIdsRef.current.has(item.id)) {
      return;
    }

    importingItemIdsRef.current.add(item.id);
    setImportingItemIds(new Set(importingItemIdsRef.current));
    beginLoading();
    setMessage(null);
    try {
      const { result, app: importedApp, renamedGroups } =
        await appendLocalRulesWithUniqueNames(client, item.app);
      setTestSubscription((current) =>
        markImportedAndClearBuffer(addAppDraftToTestSubscription(current, importedApp)),
      );
      const nextTestingState = markInlineTestItemImported(
        inlineTestingRef.current,
        item.id,
      );
      commitInlineTestingState(nextTestingState);
      const renameNote =
        renamedGroups.length > 0
          ? `（同名已自动命名为「${renamedGroups.map((group) => group.to).join("、")}」）`
          : "";
      showMainTransient(
        `已保存到 GKD 本地规则：新增 ${result.addedRules} 条${renameNote}`,
      );
    } catch (cause) {
      const detail = cause instanceof Error ? cause.message : "保存到 GKD 本地规则失败";
      setMessage(`${detail}。请先在 GKD 核对是否已写入，勿直接重复导入`);
    } finally {
      importingItemIdsRef.current.delete(item.id);
      setImportingItemIds(new Set(importingItemIdsRef.current));
      endLoading();
    }
  }

  function commitAiProfileStore(
    nextStore: AiModelProfileStore,
    failLabel: string,
  ): boolean {
    try {
      // 持久化成功后再更新界面状态，避免存储空间不足时内存态与磁盘分叉。
      saveAiProfileStore(nextStore);
    } catch {
      setAiErrorMessage(`${failLabel}失败，请检查设备存储空间后重试。`);
      return false;
    }
    const active = getActiveAiProfile(nextStore);
    setAiProfileStore(nextStore);
    if (active) setAiConfig(active.config);
    return true;
  }

  function clearCurrentAiConfigLocal(profile: AiModelProfile): void {
    const latestStore = loadAiProfileStore();
    const nextProfile: AiModelProfile = {
      ...profile,
      config: createEmptyAiModelConfig(profile.config),
    };
    const nextStore = upsertAiProfile(latestStore, nextProfile);
    if (!commitAiProfileStore(nextStore, "清空模型配置")) return;
    showAiTransient("当前模型配置已清空");
  }

  function saveAiProfileLocal(profile: AiModelProfile): void {
    const latestStore = loadAiProfileStore();
    const existing =
      latestStore.profiles.find((item) => item.id === profile.id) ??
      aiProfileStore.profiles.find((item) => item.id === profile.id);
    const nextProfile: AiModelProfile = existing
      ? {
          ...profile,
          config: mergeSavedAiProfileConfig(existing.config, profile.config),
        }
      : profile;
    const nextStore = upsertAiProfile(latestStore, nextProfile);
    if (!commitAiProfileStore(nextStore, "保存模型配置")) return;
    const active = getActiveAiProfile(nextStore);
    showAiTransient(`模型配置已保存：${active?.name ?? nextProfile.name}`);
  }

  function applyAiConfigAdjustment(
    targetProfileId: string,
    originConfig: AiModelConfig,
    patch: Partial<AiModelConfig>,
  ): void {
    const currentStore = loadAiProfileStore();
    const { store: nextStore, updatedProfile, skippedReason } =
      applyAiProfileAutoTune(currentStore, targetProfileId, originConfig, patch);
    if (skippedReason === "empty-patch") return;
    if (!updatedProfile) {
      appendAiDebugLog(
        `config:adjustment-skipped reason=${skippedReason ?? "unknown"} id=${targetProfileId}`,
      );
      return;
    }

    setAiProfileStore(nextStore);
    try {
      saveAiProfileStore(nextStore);
    } catch {
      // 后台自愈写盘失败时保留本次内存状态，不中断主请求返回。
    }

    if (currentStore.activeId === targetProfileId) {
      setAiConfig((current) =>
        isSameAiModelTarget(current, originConfig)
          ? updatedProfile.config
          : current,
      );
    }
    appendAiDebugLog(
      `config:adjusted profile=${targetProfileId} ${redactSecrets(JSON.stringify(pickAiAutoTunePatch(patch)))}`,
      [updatedProfile.config.apiKey],
    );
  }

  function selectAiProfileLocal(profileId: string): void {
    const latestStore = loadAiProfileStore();
    const nextStore = setActiveAiProfile(latestStore, profileId);
    if (!commitAiProfileStore(nextStore, "切换模型配置")) return;
    clearAiMessage();
  }

  function deleteAiProfileLocal(profileId: string): void {
    const latestStore = loadAiProfileStore();
    const nextStore = deleteAiProfile(latestStore, profileId);
    if (!commitAiProfileStore(nextStore, "删除模型配置")) return;
    showAiTransient("模型配置已删除");
  }

  async function testAiConfigLocal(configOverride?: AiModelConfig): Promise<void> {
    const targetConfig = normalizeAiConfig(configOverride ?? aiConfig);
    startAiOperation("test");
    clearAiMessage();
    setAiConnectionStatus({ status: "testing" });
    try {
      appendAiDebugLog("test:start", [targetConfig.apiKey]);
      const result = await testAiConnection(targetConfig, (line) =>
        appendAiDebugLog(line, [targetConfig.apiKey]),
      );
      showAiTransient(result);
      appendAiDebugLog(`test:done ${result}`, [targetConfig.apiKey]);
      saveConnectionStatus({ status: "connected", lastTested: Date.now() });
      setAiConnectionStatus({ status: "connected", lastTested: Date.now() });
    } catch (cause) {
      const errMsg = formatAiError(cause, targetConfig.apiKey);
      setAiErrorMessage(errMsg);
      appendAiDebugLog(`test:error ${errMsg}`, [targetConfig.apiKey]);
      const diagnosis = categorizeAiError(cause);
      const failedStatus: AiConnectionStatus = {
        status: "failed",
        error: diagnosis.message,
        category: diagnosis.category,
        lastTested: Date.now(),
      };
      saveConnectionStatus(failedStatus);
      setAiConnectionStatus(failedStatus);
    } finally {
      finishAiOperation();
    }
  }

  async function generateAiRules(): Promise<void> {
    const mode = workspaceMode;
    if (mode === "single" && (!snapshot || !pickResult)) {
      setAiNoticeMessage("请先在截图上选择目标控件");
      return;
    }
    if (mode === "flow" && flowSteps.length === 0) {
      setAiNoticeMessage("流程里还没有步骤");
      return;
    }
    if (!canGenerateAiRules) {
      setAiNoticeMessage("当前 session 已有候选或正在测试，请先开启新 session");
      setActiveTab("ai");
      return;
    }

    const requestSeq = ++aiRequestSeqRef.current;
    const targetProfileId = aiProfileStore.activeId;
    const originConfig = normalizeAiConfig(aiConfig);
    let requestConfig = withAiGenerationTimeout(aiConfig);
    const handleConfigAdjusted = (patch: Partial<AiModelConfig>): void => {
      const autoTunePatch = pickAiAutoTunePatch(patch);
      if (Object.keys(autoTunePatch).length > 0) {
        requestConfig = normalizeAiConfig({ ...requestConfig, ...autoTunePatch });
      }
      applyAiConfigAdjustment(targetProfileId, originConfig, patch);
    };
    const logAiRequest = (line: string): void => {
      appendAiDebugLog(line, [originConfig.apiKey]);
    };
    startAiOperation("generate");
    clearAiMessage();
    debugLog("ai", "generate:start", `mode=${mode}`, {
      mode,
      snapshotId: mode === "flow" ? activeFlowStep?.snapshot.id : snapshot?.id,
      multimodal: originConfig.supportsMultimodal,
      model: originConfig.model,
    });
    try {
      logAiRequest(`generate:start mode=${mode}`);
      const originalPrompt = mode === "flow" ? getFlowPrompt() : getSingleAiPrompt();
      const imageUrl = originConfig.supportsMultimodal
        ? await createAiImageForMode(mode).catch(() => undefined)
        : undefined;
      const messages = buildAiGenerateMessages({
        mode,
        prompt: originalPrompt,
        imageUrl,
      });
      logAiRequest(
        `generate:messages count=${messages.length} chars=${messages.reduce(
          (sum, item) => sum + aiMessageTextContent(item.content).length,
          0,
        )} multimodal=${Boolean(imageUrl)}`,
      );
      logAiRequest(
        `generate:timeout savedMs=${originConfig.timeoutMs} effectiveMs=${requestConfig.timeoutMs}`,
      );
      const nextCandidates = await requestAiCandidatesWithTextFallback({
        config: requestConfig,
        messages,
        phase: "generate",
        onDebugLog: logAiRequest,
        onConfigAdjusted: handleConfigAdjusted,
      });
      const sessionInput = {
        mode,
        snapshotId: mode === "flow" ? activeFlowStep?.snapshot.id : snapshot?.id,
        controlKey:
          mode === "flow"
            ? `flow:${flowSteps.map((step) => step.snapshot.id).join(",")}`
            : controlKeyForPick(snapshot, pickResult),
        title:
          mode === "flow"
            ? `${flowName || "流程规则"}`
            : nodeLabel(pickResult!.pickedNode),
        originalPrompt,
        contextSummary:
          mode === "flow"
            ? `${flowSteps.length} 个步骤`
            : `${nodeLabel(pickResult!.pickedNode)} / ${snapshot?.activityId ?? ""}`,
        appName: formatSnapshotAppName(mode === "flow" ? activeFlowStep?.snapshot ?? snapshot : snapshot),
        nodeId: mode === "flow" ? activeFlowStep?.pickResult?.pickedNode.id : pickResult?.pickedNode.id,
        thumbnailUrl: await createSessionThumbnailForMode(mode).catch(() => undefined),
      } satisfies Parameters<typeof addAiSession>[1];
      const allowActionDelay =
        effectiveRuleSettings.actionDelay !== null &&
        effectiveRuleSettings.actionDelay !== undefined &&
        effectiveRuleSettings.actionDelay >= 1000;
      let finalCandidates = nextCandidates;
      let autoRepaired = false;
      if (snapshot && mode === "single") {
        const machineBest = generatedCandidates.find(
          (c) =>
            c.validation.status === "satisfied" &&
            c.validation.hitCount === 1 &&
            c.risk.finalScore >= 70,
        );
        const loopResult = await runAiAutoRepairLoop({
          snapshot,
          pickedNode: pickResult?.pickedNode ?? null,
          initialCandidates: nextCandidates,
          machineHint: machineBest
            ? {
                matches: machineBest.rule.matches,
                action: machineBest.rule.action,
                swipeArg: machineBest.rule.swipeArg,
              }
            : null,
          options: { allowActionDelay },
          requestRepairCandidates: async (failurePrompt) => {
            logAiRequest("generate:auto-repair:start");
            return requestAiCandidatesWithTextFallback({
              config: requestConfig,
              messages: buildAiAutoRepairMessages({
                originalPrompt,
                failurePrompt,
                imageUrl,
              }),
              phase: "generate",
              onDebugLog: logAiRequest,
              onConfigAdjusted: handleConfigAdjusted,
            });
          },
        });
        finalCandidates = loopResult.rankedCandidates;
        autoRepaired = loopResult.autoRepairTriggered && loopResult.autoRepairSucceeded;
        if (loopResult.repairedCount > 0) {
          appendAiDebugLog(`generate:auto-repaired count=${loopResult.repairedCount}`);
        }
        if (loopResult.autoRepairTriggered) {
          appendAiDebugLog(
            `generate:auto-repair:done improved=${loopResult.autoRepairSucceeded} reasons=${loopResult.autoRepairReasons.join(";")}`,
          );
        }
      }

      // 等返修完成后再基于最新的 inlineTestingRef.current 创建/复用 session，避免覆盖等待期间的用户操作
      const latestTestingState = inlineTestingRef.current;
      const latestActiveSession = activeAiSession
        ? latestTestingState.aiSessions.find((s) => s.id === activeAiSession.id) ?? null
        : null;
      const reusableSession =
        latestActiveSession &&
        latestActiveSession.mode === sessionInput.mode &&
        String(latestActiveSession.snapshotId ?? "") === String(sessionInput.snapshotId ?? "") &&
        latestActiveSession.controlKey === sessionInput.controlKey &&
        latestActiveSession.candidates.length === 0
          ? latestActiveSession
          : latestTestingState.aiSessions.find(
              (s) =>
                s.source !== "external" &&
                s.mode === sessionInput.mode &&
                String(s.snapshotId ?? "") === String(sessionInput.snapshotId ?? "") &&
                s.controlKey === sessionInput.controlKey &&
                s.candidates.length === 0 &&
                s.candidateIds.length === 0 &&
                s.feedbackHistory.length === 0,
            ) ?? null;
      const withSession = reusableSession
        ? latestTestingState
        : addAiSession(latestTestingState, sessionInput);
      const sessionId = reusableSession?.id ?? withSession.aiSessions[0]?.id ?? null;
      const withCandidates = sessionId
        ? setAiSessionCandidates(withSession, sessionId, finalCandidates)
        : withSession;
      commitInlineTestingState(withCandidates);
      if (requestSeq === aiRequestSeqRef.current) {
        setActiveAiSessionId(sessionId);
        setAiCandidates(finalCandidates);
        setSelectedAiCandidateId(finalCandidates[0]?.id ?? null);
        setAiGeneratedMode(mode);
        setActiveTab("ai");
        showAiTransient(
          autoRepaired
            ? `AI 返回 ${finalCandidates.length} 个候选（已自动验靶返修并重排）`
            : `AI 返回 ${finalCandidates.length} 个候选（已按静态置信度排序）`,
        );
      } else {
        showAiTransient(`后台 AI 生成已完成（${finalCandidates.length} 个候选已写入原 session）`);
      }
      logAiRequest(`generate:done candidates=${finalCandidates.length}`);
      debugLog("ai", "generate:ok", `${nextCandidates.length} candidates`, {
        mode,
        candidateCount: nextCandidates.length,
        sessionId,
      });
    } catch (cause) {
      const errMsg = formatAiError(cause, originConfig.apiKey);
      if (requestSeq === aiRequestSeqRef.current) {
        setAiErrorMessage(errMsg);
      }
      logAiRequest(`generate:error ${errMsg}`);
      debugLog("error", "ai:generate:fail", errMsg, { mode });
    } finally {
      finishAiOperation();
    }
  }

  async function createNewAiSession(): Promise<void> {
    if (aiLoading) {
      setAiNoticeMessage("正在等待 AI 响应，请稍候再开启新 session");
      return;
    }
    const input = createCurrentAiSessionInput(
      true,
      await createSessionThumbnailForMode(workspaceMode).catch(() => undefined),
    );
    if (!input) return;

    // 若当前已有同快照同控件的空白新 session，直接复用，避免连续点击产生多条 0 候选空会话
    const existingEmptySession = inlineTestingRef.current.aiSessions.find(
      (session) =>
        session.source !== "external" &&
        session.mode === input.mode &&
        String(session.snapshotId ?? "") === String(input.snapshotId ?? "") &&
        session.controlKey === input.controlKey &&
        session.candidates.length === 0 &&
        session.candidateIds.length === 0 &&
        session.feedbackHistory.length === 0,
    );
    if (existingEmptySession) {
      setActiveAiSessionId(existingEmptySession.id);
      setAiCandidates([]);
      setSelectedAiCandidateId(null);
      setAiGeneratedMode(input.mode);
      setActiveTab("ai");
      showAiTransient("已切换到空白新 session，可直接点击生成");
      return;
    }

    const nextState = addAiSession(inlineTestingRef.current, input);
    const sessionId = nextState.aiSessions[0]?.id ?? null;
    commitInlineTestingState(nextState);
    setActiveAiSessionId(sessionId);
    setAiCandidates([]);
    setSelectedAiCandidateId(null);
    setAiGeneratedMode(input.mode);
    setActiveTab("ai");
    showAiTransient("已开启新的 AI session");
  }

  async function selectAiSession(sessionId: string): Promise<void> {
    if (aiLoading) {
      setAiNoticeMessage("正在等待 AI 响应，请稍候切换 session");
      return;
    }
    const session = inlineTestingRef.current.aiSessions.find((item) => item.id === sessionId);
    if (!session) return;

    const isExternal = session.source === "external";
    if (isExternal) {
      setExternalAiSessionId(session.id);
      setExternalAiCandidates(session.candidates);
      setExternalAiMode(session.mode);
    } else {
      setActiveAiSessionId(session.id);
      setAiCandidates(session.candidates);
      setAiGeneratedMode(session.mode);
    }
    setSelectedAiCandidateId(session.candidates[0]?.id ?? null);
    setWorkspaceMode(session.mode);
    if (session.mode === "single" && session.snapshotId && client) {
      await loadSnapshotForAiSession(session, client);
    } else if (session.mode === "flow" && session.snapshotId && client) {
      await loadFlowCanvasSnapshot(session.snapshotId, client);
    }
    if (isExternal) {
      setExternalAiSessionId(session.id);
      setExternalAiCandidates(session.candidates);
      setExternalAiMode(session.mode);
      setSelectedAiCandidateId(session.candidates[0]?.id ?? null);
      setWorkspaceMode(session.mode);
      setActiveTab("prompt");
    } else {
      // 加载快照会经 openSnapshot → clearAiCandidateState 清空候选与 activeAiSessionId，
      // 这里必须恢复回该 session 的候选，否则用户选中 session 后看到空候选、
      // 生成按钮被禁用。
      setActiveAiSessionId(session.id);
      setAiCandidates(session.candidates);
      setSelectedAiCandidateId(session.candidates[0]?.id ?? null);
      setAiGeneratedMode(session.mode);
      setWorkspaceMode(session.mode);
      setActiveTab("ai");
    }
  }

  function removeAiSession(sessionId: string): void {
    const targetSession = inlineTestingRef.current.aiSessions.find(
      (item) => item.id === sessionId,
    );
    const linkedItems = inlineTestingRef.current.items.filter(
      (item) => item.aiSessionId === sessionId,
    );
    if (
      targetSession &&
      (targetSession.candidates.length > 0 || linkedItems.length > 0) &&
      typeof window !== "undefined" &&
      typeof window.confirm === "function" &&
      !window.confirm(
        `确定删除该 AI session 吗？\n将同时移除 ${targetSession.candidates.length} 个候选及 ${linkedItems.length} 条关联测试记录。`,
      )
    ) {
      return;
    }
    const hadTestingItems = linkedItems.some((item) => item.status === "testing");
    const nextState = deleteAiSession(inlineTestingRef.current, sessionId);
    commitInlineTestingState(nextState);
    if (externalAiSessionId === sessionId || externalAiSession?.id === sessionId) {
      setExternalAiSessionId(null);
      setExternalAiCandidates([]);
      setExternalAiMode(null);
      setSelectedAiCandidateId(null);
    }
    if (activeAiSessionId === sessionId || activeAiSession?.id === sessionId) {
      const nextSession =
        filterAiSessionsByMode(nextState, workspaceMode)
          .filter((session) => session.source !== "external")
          .find((session) =>
            sessionMatchesCurrentAiContext(
              session,
              currentAiSessionSnapshotId,
              currentAiSessionControlKey,
              currentAiSessionNodeId,
            ),
          ) ?? null;
      setActiveAiSessionId(nextSession?.id ?? null);
      setAiCandidates(nextSession?.candidates ?? []);
      setSelectedAiCandidateId(nextSession?.candidates[0]?.id ?? null);
      setAiGeneratedMode(nextSession?.mode ?? null);
    }
    if (hadTestingItems) {
      void syncInlineTestsToGkd(nextState, "已删除 AI session 并同步 GKD");
    } else {
      showAiTransient("已删除 AI session");
    }
  }

  function formatCurrentAiSessionTitle(): string {
    if (workspaceMode === "flow") {
      const stepCount = flowSteps.length;
      const snapshotIds = flowSteps.map((step) => step.snapshot.id).join(",");
      return `${flowName || "流程规则"} / ${stepCount} 步 / 快照 ${snapshotIds || "-"}`;
    }
    if (!snapshot || !pickResult) return "单步规则";
    return [
      `快照 ${snapshot.id}`,
      shortActivity(snapshot.activityId),
      nodeLabel(pickResult.pickedNode),
    ].join(" / ");
  }

  function formatCurrentAiSessionContext(): string {
    if (workspaceMode === "flow") {
      return flowSteps
        .map((step, index) => `步骤 ${index + 1}: 快照 ${step.snapshot.id} ${shortActivity(step.snapshot.activityId)}`)
        .join(" | ");
    }
    if (!snapshot || !pickResult) return "";
    const node = pickResult.pickedNode;
    const parts = [
      snapshot.sourceName || `快照 ${snapshot.id}`,
      snapshot.activityId ?? "未知页面",
      `#${node.id} ${nodeLabel(node)}`,
    ];
    return parts.join(" / ");
  }

  async function createSessionThumbnailForMode(
    mode: "single" | "flow",
  ): Promise<string | undefined> {
    const sourceSnapshot = mode === "flow" ? activeFlowStep?.snapshot ?? snapshot : snapshot;
    return sourceSnapshot ? createSnapshotThumbnail(sourceSnapshot) : undefined;
  }

  async function createAiImageForMode(
    mode: "single" | "flow",
    nodeIdOverride?: number | string | null,
  ): Promise<string | undefined> {
    const sourceSnapshot = mode === "flow" ? activeFlowStep?.snapshot ?? null : snapshot;
    if (!sourceSnapshot) return undefined;
    const overrideNode =
      nodeIdOverride !== undefined && nodeIdOverride !== null
        ? resolveSnapshotNodeById(sourceSnapshot, nodeIdOverride)
        : null;
    const highlightNode =
      overrideNode ??
      (mode === "flow"
        ? activeFlowStep?.pickResult?.pickedNode ?? null
        : pickResult?.pickedNode ?? null);
    return createAiMultimodalImage(sourceSnapshot, highlightNode);
  }

  async function loadSnapshotForAiSession(
    session: InlineAiSession,
    targetClient: DeviceApiClient,
  ): Promise<void> {
    if (!session.snapshotId) return;

    const numericId = Number(session.snapshotId);
    setOpeningId(numericId);
    setMessage(null);
    try {
      const nextSnapshot =
        snapshot?.id === numericId ? snapshot : await targetClient.loadSnapshot(numericId);
      openSnapshot(nextSnapshot);
      const point = pointFromControlKey(session.controlKey);
      const exactNode = resolveSnapshotNodeById(nextSnapshot, session.nodeId);
      const nextPick = exactNode
        ? {
            ...pickExistingNode(nextSnapshot, exactNode),
            ...(point ? { point } : {}),
          }
        : point
          ? pickNodeAtPoint(nextSnapshot, point)
          : null;
      setWorkspaceMode("single");
      setSelectedSnapshotId(String(numericId));
      setPickResult(nextPick);
      setSelectedCandidateId(null);
      if (!nextPick) {
        setMessage("已跳转到 session 快照，请重新选择目标控件");
      }
    } catch (cause) {
      setMessage(cause instanceof Error ? cause.message : "加载 session 快照失败");
    } finally {
      setOpeningId(null);
    }
  }

  async function importPastedAiResult(): Promise<void> {
    const text = aiPasteText.trim();
    if (!text) {
      setPersistentExternalAiMessage("请先粘贴 AI 返回内容");
      return;
    }

    const input = createCurrentAiSessionInput(
      false,
      await createSessionThumbnailForMode(workspaceMode).catch(() => undefined),
      setPersistentExternalAiMessage,
    );
    if (!input) return;

    try {
      const rawCandidates = parseAiCandidates(text);
      if (rawCandidates.length === 0) {
        setPersistentExternalAiMessage("没有提取到可用规则");
        return;
      }

      const allowActionDelay =
        effectiveRuleSettings.actionDelay !== null &&
        effectiveRuleSettings.actionDelay !== undefined &&
        effectiveRuleSettings.actionDelay >= 1000;
      let nextCandidates = rawCandidates;
      if (snapshot && input.mode === "single") {
        const pickedNode = pickResult?.pickedNode ?? null;
        const reranked = rerankAiCandidates(
          snapshot,
          rawCandidates,
          pickedNode,
          { allowActionDelay },
        );
        nextCandidates = reranked.rankedCandidates;
        const assessment = assessAiAutoRepairNeed(
          snapshot,
          reranked,
          pickedNode,
          { allowActionDelay },
        );
        const machineBest = generatedCandidates.find(
          (c) =>
            c.validation.status === "satisfied" &&
            c.validation.hitCount === 1 &&
            c.risk.finalScore >= 70,
        );
        const machineHint = machineBest
          ? { matches: machineBest.rule.matches, action: machineBest.rule.action }
          : null;

        if (!reranked.bestPassed || assessment.needsRepair) {
          const failurePrompt = buildAiStaticFailurePrompt({
            snapshot,
            candidates: reranked.rankedCandidates,
            verifications: reranked.verifications,
            pickedNode,
            qualityReasons: assessment.reasons,
            machineHint,
            audience: "external",
            options: { allowActionDelay },
          });
          setExternalAiStaticFailurePrompt(failurePrompt);
          setPersistentExternalAiMessage(
            !reranked.bestPassed
              ? "⚠️ 提示：候选未通过快照静态验靶（0命中、错靶或存在高危规则）。可点击下方按钮一键复制诊断提示词贴回 AI 修正。"
              : `⚠️ 提示：候选存在稳定性隐患（${assessment.reasons[0] ?? "需按诊断加固"}）。可点击下方按钮一键复制诊断提示词贴回 AI 修正。`,
          );
        } else {
          setExternalAiStaticFailurePrompt(null);
          if (reranked.repairedCount > 0) {
            showExternalAiTransient(
              `已提取 ${nextCandidates.length} 个规则（已自动纠偏 ${reranked.repairedCount} 处机械错误并按静态置信度排序）`,
            );
          } else {
            showExternalAiTransient(`已提取 ${nextCandidates.length} 个外部 AI 规则候选（已按静态置信度排序）`);
          }
        }
      } else {
        setExternalAiStaticFailurePrompt(null);
        showExternalAiTransient(`已提取 ${nextCandidates.length} 个外部 AI 规则候选`);
      }

      const reusableExternalSession =
        externalAiSessionId
          ? inlineTestingRef.current.aiSessions.find(
              (session) =>
                session.id === externalAiSessionId &&
                session.mode === input.mode &&
                String(session.snapshotId ?? "") === String(input.snapshotId ?? "") &&
                session.controlKey === input.controlKey,
            ) ?? null
          : null;
      const hadActiveTestsInSession = reusableExternalSession
        ? inlineTestingRef.current.items.some(
            (item) =>
              item.aiSessionId === reusableExternalSession.id &&
              item.status === "testing",
          )
        : false;
      const withSession = reusableExternalSession
        ? inlineTestingRef.current
        : addAiSession(inlineTestingRef.current, {
            ...input,
            source: "external",
            title: `外部 AI / ${input.title}`,
          });
      const sessionId = reusableExternalSession?.id ?? withSession.aiSessions[0]?.id ?? null;
      const nextState = sessionId
        ? setAiSessionCandidates(withSession, sessionId, nextCandidates)
        : withSession;
      commitInlineTestingState(nextState);
      if (hadActiveTestsInSession) {
        void syncInlineTestsToGkd(nextState, "已替换外部 AI 新一轮候选并停止上一轮测试");
      }
      setExternalAiSessionId(sessionId);
      setExternalAiCandidates(nextCandidates);
      setSelectedAiCandidateId(nextCandidates[0]?.id ?? null);
      setExternalAiMode(input.mode);
      setAiPasteText("");
    } catch (cause) {
      setPersistentExternalAiMessage(cause instanceof Error ? cause.message : "解析 AI 返回内容失败");
    }
  }

  function resolveSnapshotNodeById(
    targetSnapshot: ParsedGkdSnapshot,
    nodeId: number | string | undefined,
  ): NormalizedSnapshotNode | null {
    if (nodeId === undefined || nodeId === "") return null;
    const numericId = typeof nodeId === "number" ? nodeId : Number(nodeId);
    if (!Number.isFinite(numericId)) return null;
    return targetSnapshot.nodeById.get(numericId) ?? null;
  }

  function verifyCandidateBeforeTestZone(
    candidate: AiRuleCandidate,
    reportError: (msg: string) => void,
    sessionSnapshotId?: number | string,
    sessionNodeId?: number | string,
    sessionMode?: "single" | "flow",
  ): boolean {
    const effectiveMode = sessionMode ?? workspaceMode;
    const snapshotMatches =
      Boolean(snapshot) &&
      (sessionSnapshotId === undefined ||
        String(sessionSnapshotId) === String(snapshot?.id));
    const targetNode =
      snapshot && snapshotMatches
        ? resolveSnapshotNodeById(snapshot, sessionNodeId) ??
          pickResult?.pickedNode ??
          null
        : null;
    const verification =
      snapshot && snapshotMatches
        ? verifyAiCandidates(snapshot, [candidate], targetNode)[0] ?? null
        : null;
    const positionAnchorNode =
      snapshot &&
      snapshotMatches &&
      verification?.matchedNodeIds[0] !== undefined
        ? snapshot.nodeById.get(verification.matchedNodeIds[0]) ?? targetNode
        : targetNode;
    const actionHardErrors = [
      ...collectAppDraftSwipeHardErrors(
        candidate.app,
        snapshotMatches ? snapshot : null,
        targetNode,
      ),
      ...collectAppDraftPositionHardErrors(
        candidate.app,
        snapshotMatches ? snapshot : null,
        positionAnchorNode,
      ),
    ];
    if (actionHardErrors.length > 0) {
      if (actionMode === "swipe") {
        triggerSwipeFormErrorFocus();
      }
      reportError(`无法加入测试：${candidate.title} ${actionHardErrors[0]}`);
      return false;
    }
    if (effectiveMode !== "single" || !snapshot) return true;
    if (!snapshotMatches) {
      return true;
    }
    if (!verification) return true;
    if (verification.failureCodes.includes("invalid_selector")) {
      reportError(
        `无法加入测试：${candidate.title} 包含无效选择器（${verification.diagnostics[0] || "语法无法解析"}）`,
      );
      return false;
    }
    if (verification.failureCodes.includes("wrong_target")) {
      const confirmed = window.confirm(
        `⚠️ 风险提示：${candidate.title} 在当前快照上命中了非目标节点（${verification.diagnostics[0] || "错靶"}）。\n\n确定仍要加入测试集合吗？`,
      );
      if (!confirmed) {
        reportError(`已取消加入测试：${candidate.title} 存在错靶风险`);
        return false;
      }
    }
    return true;
  }

  function addExternalAiCandidateToTestZone(candidate: AiRuleCandidate): void {
    if (!externalAiSessionId) {
      setPersistentExternalAiMessage("请先提取外部 AI 规则");
      return;
    }
    if (
      !verifyCandidateBeforeTestZone(
        candidate,
        setPersistentExternalAiMessage,
        externalAiSession?.snapshotId,
        externalAiSession?.nodeId,
        externalAiSession?.mode,
      )
    ) {
      return;
    }
    const nextState = startAiCandidateTest(
      inlineTestingRef.current,
      externalAiSessionId,
      candidate,
    );
    commitInlineTestingState(nextState);
    void syncInlineTestsToGkd(nextState, `${candidate.title} 已加入当前测试集合`);
  }

  function createCurrentAiSessionInput(
    focusAiTabOnError = true,
    thumbnailUrl?: string,
    onError: (msg: string) => void = setAiNoticeMessage,
  ): Parameters<typeof addAiSession>[1] | null {
    const mode = workspaceMode;
    if (mode === "single" && (!snapshot || !pickResult)) {
      onError("请先在截图上选择目标控件");
      if (focusAiTabOnError) setActiveTab("ai");
      return null;
    }
    if (mode === "flow" && flowSteps.length === 0) {
      onError("流程里还没有步骤");
      if (focusAiTabOnError) setActiveTab("ai");
      return null;
    }

    const originalPrompt = mode === "flow" ? getFlowPrompt() : getSingleAiPrompt();
    return {
      mode,
      snapshotId: mode === "flow" ? activeFlowStep?.snapshot.id : snapshot?.id,
      controlKey:
        mode === "flow"
          ? `flow:${flowSteps.map((step) => step.snapshot.id).join(",")}`
          : controlKeyForPick(snapshot, pickResult),
      title: formatCurrentAiSessionTitle(),
      originalPrompt,
      contextSummary: formatCurrentAiSessionContext(),
      appName: formatSnapshotAppName(mode === "flow" ? activeFlowStep?.snapshot ?? snapshot : snapshot),
      nodeId: mode === "flow" ? activeFlowStep?.pickResult?.pickedNode.id : pickResult?.pickedNode.id,
      thumbnailUrl,
    };
  }

  function addAiCandidateToTestZone(candidate: AiRuleCandidate): void {
    if (!activeAiSession) {
      setAiNoticeMessage("请先生成一个 AI 会话");
      return;
    }
    if (
      !verifyCandidateBeforeTestZone(
        candidate,
        setAiNoticeMessage,
        activeAiSession.snapshotId,
        activeAiSession.nodeId,
        activeAiSession.mode,
      )
    ) {
      return;
    }
    const nextState = startAiCandidateTest(
      inlineTestingRef.current,
      activeAiSession.id,
      candidate,
    );
    commitInlineTestingState(nextState);
    void syncInlineTestsToGkd(nextState, `${candidate.title} 已加入当前测试集合`);
  }

  function buildAiFeedbackHistoryItems(
    feedbacks: AiCandidateFeedback[],
  ): InlineAiFeedbackHistoryItem[] {
    return feedbacks.map((f) => {
      const swipeSummary = collectCandidateSwipeSummaries(f.candidate)[0];
      const firstGroup = f.candidate.app.groups[0];
      const firstRule = firstGroup?.rules[0];
      const action =
        swipeSummary?.action ?? firstRule?.action ?? firstGroup?.action;
      const actionCd =
        swipeSummary?.actionCd ?? firstRule?.actionCd ?? firstGroup?.actionCd;
      const actionDelay =
        swipeSummary?.actionDelay ??
        firstRule?.actionDelay;
      return {
        candidateId: f.candidate.id,
        title: f.candidate.title,
        result: String(f.category ?? f.result),
        note: f.note.trim(),
        selectors: collectAiCandidateSelectors(f.candidate).slice(0, 4),
        ...(action ? { action } : {}),
        ...(swipeSummary?.swipeArg ? { swipeArg: swipeSummary.swipeArg } : {}),
        ...(typeof actionCd === "number" ? { actionCd } : {}),
        ...(typeof actionDelay === "number" ? { actionDelay } : {}),
      };
    });
  }

  function enrichCurrentFeedback(feedbacks: AiCandidateFeedback[]): AiCandidateFeedback[] {
    return feedbacks.map((feedback) => {
      const sourceSession = aiCandidates.includes(feedback.candidate) ? activeAiSession
        : externalAiCandidates.includes(feedback.candidate) ? externalAiSession : null;
      const snapshotId = feedback.snapshotId ?? sourceSession?.snapshotId ?? snapshot?.id;
      if (!snapshot || String(snapshotId) !== String(snapshot.id)
        || feedback.candidate.app.id !== snapshot.appId) {
        return { ...feedback, snapshotId, appId: feedback.candidate.app.id,
          staticValidation: "unknown", knownLimitations: ["当前工作区快照不属于该反馈会话，未重新验证。"] };
      }
      const validation = validateAiCandidateAgainstSnapshot(feedback.candidate, snapshot);
      return { ...feedback, snapshotId: snapshot.id, appId: snapshot.appId,
        staticValidation: validation.status === "invalid" ? "unknown" : validation.status,
        diagnostics: validation.diagnostics,
        knownLimitations: describeRulePreview(feedback.candidate.app, snapshot, validation).unknowns };
    });
  }

  async function copyAiFeedbackPrompt(
    feedbacks: AiCandidateFeedback[],
    modeOverride?: "single" | "flow" | null,
  ): Promise<void> {
    if (feedbacks.length === 0) {
      setPersistentExternalAiMessage("请先填写至少一条测试反馈");
      return;
    }
    const mode = modeOverride ?? aiGeneratedMode ?? workspaceMode;
    setPersistentExternalAiMessage(null);
    try {
      const session = externalAiSession;
      const enriched = enrichCurrentFeedback(feedbacks);
      await copyTextToClipboard(
        buildExternalFeedbackPrompt(enriched, mode === "flow", session?.feedbackHistory),
      );
      if (session) {
        const feedbackEntry: InlineAiFeedbackHistoryEntry = {
          at: Date.now(),
          generation: session.generation > 0 ? session.generation : 1,
          note: feedbacks
            .map((f) => `${f.candidate.title}: ${f.result}${f.note.trim() ? ` (${f.note.trim()})` : ""}`)
            .join("；"),
          items: buildAiFeedbackHistoryItems(feedbacks),
        };
        commitInlineTestingState(
          appendAiSessionFeedback(inlineTestingRef.current, session.id, feedbackEntry),
        );
      }
      showExternalAiTransient("已复制测试反馈 prompt，可粘贴给外部 AI 修正规则");
      appendAiDebugLog(`feedback:copied mode=${mode} count=${feedbacks.length}`);
    } catch (cause) {
      setPersistentExternalAiMessage(cause instanceof Error ? cause.message : "复制测试反馈失败");
      appendAiDebugLog(`feedback:error ${cause instanceof Error ? cause.message : "copy failed"}`);
    }
  }

  async function sendAiFeedback(feedbacks: AiCandidateFeedback[]): Promise<void> {
    if (feedbacks.length === 0) {
      setAiNoticeMessage("请先填写至少一条测试反馈");
      return;
    }
    const requestSeq = ++aiRequestSeqRef.current;
    const mode = aiGeneratedMode ?? workspaceMode;
    let session = activeAiSession;
    if (!session) {
      const fallbackInput = createCurrentAiSessionInput(false);
      if (fallbackInput) {
        const createdState = addAiSession(inlineTestingRef.current, fallbackInput);
        commitInlineTestingState(createdState);
        session = createdState.aiSessions[0] ?? null;
        if (session) {
          setActiveAiSessionId(session.id);
        }
      }
    }
    const originSessionId = session?.id ?? null;
    const originRound = session?.generation && session.generation > 0 ? session.generation : 1;
    const snapshotMatchesSession = Boolean(
      snapshot &&
        (session?.snapshotId === undefined ||
          String(session.snapshotId) === String(snapshot.id)),
    );
    const originalPrompt =
      session?.originalPrompt ?? (mode === "flow" ? getFlowPrompt() : getSingleAiPrompt());
    const targetProfileId = aiProfileStore.activeId;
    const originConfig = normalizeAiConfig(aiConfig);
    let requestConfig = withAiGenerationTimeout(aiConfig);
    const handleConfigAdjusted = (patch: Partial<AiModelConfig>): void => {
      const autoTunePatch = pickAiAutoTunePatch(patch);
      if (Object.keys(autoTunePatch).length > 0) {
        requestConfig = normalizeAiConfig({ ...requestConfig, ...autoTunePatch });
      }
      applyAiConfigAdjustment(targetProfileId, originConfig, patch);
    };
    const logAiRequest = (line: string): void => {
      appendAiDebugLog(line, [originConfig.apiKey]);
    };
    startAiOperation("feedback");
    clearAiMessage();
    try {
      const canAttachImage =
        originConfig.supportsMultimodal && (mode === "flow" || snapshotMatchesSession);
      const imageUrl = canAttachImage
        ? await createAiImageForMode(mode, session?.nodeId ?? null).catch(() => undefined)
        : undefined;
      const enrichedFeedbacks = enrichCurrentFeedback(feedbacks);
      const messages = buildAiBatchFeedbackMessages({
        mode,
        originalPrompt,
        feedbacks: enrichedFeedbacks,
        imageUrl,
        feedbackHistory: session?.feedbackHistory,
      });
      logAiRequest(
        `feedback:start mode=${mode} round=${originRound} count=${feedbacks.length} multimodal=${Boolean(imageUrl)} snapshotMatch=${snapshotMatchesSession}`,
      );
      const nextCandidates = await requestAiCandidatesWithTextFallback({
        config: requestConfig,
        messages,
        phase: "feedback",
        onDebugLog: logAiRequest,
        onConfigAdjusted: handleConfigAdjusted,
      });
      let finalCandidates = nextCandidates;
      let autoRepaired = false;
      if (snapshot && mode === "single" && snapshotMatchesSession) {
        const feedbackPickedNode =
          resolveSnapshotNodeById(snapshot, session?.nodeId) ??
          pickResult?.pickedNode ??
          null;
        const machineBest =
          feedbackPickedNode && pickResult?.pickedNode.id === feedbackPickedNode.id
            ? generatedCandidates.find(
                (c) =>
                  c.validation.status === "satisfied" &&
                  c.validation.hitCount === 1 &&
                  c.risk.finalScore >= 70,
              )
            : undefined;
        const allowActionDelay =
          (effectiveRuleSettings.actionDelay !== null &&
            effectiveRuleSettings.actionDelay !== undefined &&
            effectiveRuleSettings.actionDelay >= 1000) ||
          feedbacks.some((feedback) => {
            const rawResult = String(feedback.result);
            const rawCategory = String(feedback.category ?? "");
            return (
              rawResult === "triggered-no-close" ||
              rawCategory === "triggered-no-close" ||
              rawResult === "action-or-target-failed" ||
              rawCategory === "action-or-target-failed"
            );
          });
        const loopResult = await runAiAutoRepairLoop({
          snapshot,
          pickedNode: feedbackPickedNode,
          initialCandidates: nextCandidates,
          maxRepairRounds: 1,
          machineHint: machineBest
            ? {
                matches: machineBest.rule.matches,
                action: machineBest.rule.action,
                swipeArg: machineBest.rule.swipeArg,
              }
            : null,
          options: { allowActionDelay },
          requestRepairCandidates: async (failurePrompt) => {
            logAiRequest("feedback:auto-repair:start");
            return requestAiCandidatesWithTextFallback({
              config: requestConfig,
              messages: buildAiAutoRepairMessages({
                originalPrompt,
                failurePrompt,
                imageUrl,
              }),
              phase: "feedback",
              onDebugLog: logAiRequest,
              onConfigAdjusted: handleConfigAdjusted,
            });
          },
        });
        finalCandidates = loopResult.rankedCandidates;
        autoRepaired = loopResult.autoRepairTriggered && loopResult.autoRepairSucceeded;
        if (loopResult.repairedCount > 0) {
          appendAiDebugLog(`feedback:auto-repaired count=${loopResult.repairedCount}`);
        }
        if (loopResult.autoRepairTriggered) {
          appendAiDebugLog(
            `feedback:auto-repair:done improved=${loopResult.autoRepairSucceeded} reasons=${loopResult.autoRepairReasons.join(";")}`,
          );
        }
      } else if (mode === "single" && !snapshotMatchesSession) {
        appendAiDebugLog("feedback:skip-rerank reason=snapshot-mismatch");
      }

      const feedbackEntry: InlineAiFeedbackHistoryEntry = {
        at: Date.now(),
        generation: originRound,
        note: feedbacks
          .map((f) => `${f.candidate.title}: ${f.result}${f.note.trim() ? ` (${f.note.trim()})` : ""}`)
          .join("；"),
        items: buildAiFeedbackHistoryItems(feedbacks),
      };

      let hadActiveTestsInSession = false;
      if (originSessionId) {
        let stateBeforeNextRound = inlineTestingRef.current;
        hadActiveTestsInSession = stateBeforeNextRound.items.some(
          (item) =>
            item.aiSessionId === originSessionId && item.status === "testing",
        );
        // 把本轮已提交失败反馈的候选对应测试项标记为 invalid / mistouch，避免旧轮次测试状态仍停留在 testing/tested
        for (const fb of feedbacks) {
          const itemKey = aiCandidateSourceKey(
            originSessionId,
            fb.candidate.id,
            session?.generation ?? 0,
          );
          const matchedItem = stateBeforeNextRound.items.find(
            (item) =>
              item.aiSessionId === originSessionId && item.sourceKey === itemKey,
          );
          if (matchedItem && matchedItem.status !== "valid") {
            const failureStatus: Exclude<InlineTestStatus, "idle" | "testing"> =
              fb.result === "mistouch" || fb.result === "swipe-mistouch"
                ? "mistouch"
                : "invalid";
            stateBeforeNextRound = markInlineTestItemResult(
              stateBeforeNextRound,
              matchedItem.id,
              failureStatus,
              Date.now(),
              fb.note.trim() || undefined,
            );
          }
        }
        const nextState = setAiSessionCandidates(
          stateBeforeNextRound,
          originSessionId,
          finalCandidates,
          Date.now(),
          feedbackEntry,
        );
        commitInlineTestingState(nextState);
        if (hadActiveTestsInSession) {
          void syncInlineTestsToGkd(
            nextState,
            `已进入第 ${originRound + 1} 轮候选并停止上一轮测试`,
          );
        }
      }
      if (requestSeq === aiRequestSeqRef.current) {
        setAiCandidates(finalCandidates);
        setSelectedAiCandidateId(finalCandidates[0]?.id ?? null);
        setAiGeneratedMode(mode);
        setActiveTab("ai");
        showAiTransient(
          autoRepaired
            ? `第 ${originRound + 1} 轮反馈已返回 ${finalCandidates.length} 个候选（已自动验靶返修并重排）`
            : `第 ${originRound + 1} 轮反馈已返回 ${finalCandidates.length} 个候选`,
        );
      } else {
        showAiTransient(
          `后台第 ${originRound + 1} 轮反馈已完成（${finalCandidates.length} 个候选已写入原 session）`,
        );
      }
      logAiRequest(`feedback:done round=${originRound + 1} candidates=${finalCandidates.length}`);
    } catch (cause) {
      const errMsg = formatAiError(cause, originConfig.apiKey);
      if (requestSeq === aiRequestSeqRef.current) {
        setAiErrorMessage(errMsg);
      }
      logAiRequest(`feedback:error ${errMsg}`);
    } finally {
      finishAiOperation();
    }
  }

  function startAiOperation(operation: Exclude<AiOperation, null>): void {
    setAiOperation(operation);
    setAiRequestStartedAt(Date.now());
    setAiElapsedSeconds(0);
    setAiPendingCount((current) => current + 1);
  }

  async function requestAiCandidatesWithTextFallback({
    config,
    messages,
    phase,
    onDebugLog,
    onConfigAdjusted,
  }: {
    config: AiModelConfig;
    messages: AiChatMessage[];
    phase: "generate" | "feedback";
    onDebugLog: (line: string) => void;
    onConfigAdjusted?: (patch: Partial<AiModelConfig>) => void;
  }): Promise<AiRuleCandidate[]> {
    try {
      return await requestAiCandidates({
        config,
        messages,
        onDebugLog,
        onConfigAdjusted,
      });
    } catch (cause) {
      if (!aiMessagesHaveImage(messages) || !shouldRetryTextOnlyAfterMultimodalError(cause)) {
        throw cause;
      }
      const textOnlyMessages = stripAiMessageImages(messages);
      onDebugLog(
        `${phase}:multimodal:fallback text-only reason=${formatAiError(cause, config.apiKey)}`,
      );
      return requestAiCandidates({
        config,
        messages: textOnlyMessages,
        onDebugLog,
        onConfigAdjusted,
      });
    }
  }

  function finishAiOperation(): void {
    setAiPendingCount((current) => {
      const next = Math.max(0, current - 1);
      if (next === 0) {
        setAiOperation(null);
        setAiRequestStartedAt(null);
      }
      return next;
    });
  }

  function collectAiLogSecrets(extraSecrets?: readonly string[]): string[] {
    const values = [
      ...collectConfiguredSecrets(),
      aiConfig.apiKey,
      ...aiProfileStore.profiles.map((profile) => profile.config.apiKey),
      ...(extraSecrets ?? []),
    ];
    return values
      .map((value) => (typeof value === "string" ? value.trim() : ""))
      .filter((value) => value.length >= 4);
  }

  function appendAiDebugLog(
    line: string,
    extraSecrets?: readonly string[],
  ): void {
    const time = new Date().toLocaleTimeString("zh-CN", { hour12: false });
    const secrets = collectAiLogSecrets(extraSecrets);
    setAiDebugLogs((current) => [
      ...current.slice(-79),
      `[${time}] ${redactSecrets(line, { secrets })}`,
    ]);
  }

  function clearTransientAiMessage(): void {
    if (aiMessageTimerRef.current === null) return;
    window.clearTimeout(aiMessageTimerRef.current);
    aiMessageTimerRef.current = null;
  }

  function clearTransientMainMessage(): void {
    if (mainMessageTimerRef.current === null) return;
    window.clearTimeout(mainMessageTimerRef.current);
    mainMessageTimerRef.current = null;
  }

  function clearTransientExternalAiMessage(): void {
    if (externalAiMessageTimerRef.current === null) return;
    window.clearTimeout(externalAiMessageTimerRef.current);
    externalAiMessageTimerRef.current = null;
  }

  function setPersistentExternalAiMessage(text: string | null): void {
    clearTransientExternalAiMessage();
    setExternalAiMessage(text);
  }

  function clearAllTransientMessages(): void {
    clearTransientAiMessage();
    clearTransientMainMessage();
    clearTransientExternalAiMessage();
  }

  function showMainTransient(text: string): void {
    clearTransientMainMessage();
    prolongedMainRef.current = false;
    setMessage(text);
    mainMessageTimerRef.current = window.setTimeout(() => {
      mainMessageTimerRef.current = null;
      setMessage(null);
    }, MAIN_TRANSIENT_MS);
  }

  function prolongMainMessage(): void {
    if (mainMessageTimerRef.current === null) return;
    if (prolongedMainRef.current) return;
    prolongedMainRef.current = true;
    window.clearTimeout(mainMessageTimerRef.current);
    mainMessageTimerRef.current = window.setTimeout(() => {
      mainMessageTimerRef.current = null;
      setMessage(null);
    }, MAIN_TRANSIENT_MS);
  }

  function dismissMainMessage(): void {
    clearTransientMainMessage();
    prolongedMainRef.current = false;
    setMessage(null);
  }

  function clearAiMessage(): void {
    clearTransientAiMessage();
    setAiMessageState(null);
  }

  function setAiErrorMessage(text: string): void {
    clearTransientAiMessage();
    setAiMessageState({ text, isError: true });
  }

  function setAiNoticeMessage(text: string): void {
    clearTransientAiMessage();
    setAiMessageState({ text, isError: false });
  }

  function showAiTransient(text: string): void {
    clearTransientAiMessage();
    setAiMessageState({ text, isError: false });
    aiMessageTimerRef.current = window.setTimeout(() => {
      aiMessageTimerRef.current = null;
      setAiMessageState(null);
    }, MAIN_TRANSIENT_MS);
  }

  function showExternalAiTransient(text: string): void {
    clearTransientExternalAiMessage();
    setExternalAiMessage(text);
    externalAiMessageTimerRef.current = window.setTimeout(() => {
      externalAiMessageTimerRef.current = null;
      setExternalAiMessage(null);
    }, MAIN_TRANSIENT_MS);
  }

  function markCopied(
    kind: "scene" | "rule" | "draft" | "flowDraft" | "flowPrompt",
  ) {
    setCopied(kind);
    window.setTimeout(() => setCopied(null), 1300);
  }

  function navigateMainTab(
    nextTab: "home" | "library" | "tests" | "settings",
  ): void {
    setAppearanceSheetOpen(false);
    if (nextTab === "home") {
      if (pushedWorkspaceHistoryRef.current) {
        window.history.replaceState(
          {
            ...(typeof window.history.state === "object" && window.history.state
              ? window.history.state
              : {}),
            gkdRuleBuilderView: "home",
            libraryAppId: null,
          },
          "",
          window.location.href,
        );
      }
      setView("home");
      setMessage(null);
      return;
    }

    if (pushedWorkspaceHistoryRef.current) {
      window.history.replaceState(
        {
          ...(typeof window.history.state === "object" && window.history.state
            ? window.history.state
            : {}),
          gkdRuleBuilderView: nextTab,
          libraryAppId: null,
        },
        "",
        window.location.href,
      );
    }
    setView(nextTab);
  }

  function openAnnouncementPanel(): void {
    if (announcement) {
      setAnnouncementModalOpen(true);
    }
    // 每次点击小喇叭或设置入口，异步刷新远端最新公告
    void fetchAnnouncement().then((data) => {
      if (data) {
        setAnnouncement(data);
        if (!announcement) {
          setAnnouncementModalOpen(true);
        }
      } else if (!announcement) {
        setMessage("暂无公告内容");
      }
    });
  }

  function renameSingleSelectedSnapshot(): void {
    if (selectedSnapshotIds.size !== 1) return;
    const targetId = selectedSnapshotIds.values().next().value;
    const targetItem = snapshots.find((item) => item.id === targetId);
    if (targetItem) {
      startRenameSnapshot(targetItem);
    }
  }

  function cancelRedactLoading(): void {
    redactRequestSeqRef.current += 1;
    setRedactLoading(false);
  }

  function closeRedactSnapshot(): void {
    setRedactSnapshot((current) => {
      if (current?.screenshotUrl?.startsWith("blob:")) {
        URL.revokeObjectURL(current.screenshotUrl);
      }
      return null;
    });
  }

  function closeAiConfigDialog(): void {
    setAiModelPickerOpen(false);
    setAiConfigOpen(false);
    const active = getActiveAiProfile(loadAiProfileStore());
    if (active) setAiConfig(active.config);
  }

  async function openRedactSelectedSnapshot(): Promise<void> {
    if (!client) {
      setMessage("请先连接 GKD。");
      return;
    }
    if (selectedSnapshotList.length !== 1) {
      setMessage("编辑截图一次只能选 1 条快照。");
      return;
    }
    const requestId = redactRequestSeqRef.current + 1;
    redactRequestSeqRef.current = requestId;
    setRedactLoading(true);
    try {
      const parsed = await client.loadSnapshot(selectedSnapshotList[0].id);
      if (requestId !== redactRequestSeqRef.current) {
        if (parsed.screenshotUrl?.startsWith("blob:")) {
          URL.revokeObjectURL(parsed.screenshotUrl);
        }
        return;
      }
      setRedactSnapshot(parsed);
    } catch (cause) {
      if (requestId !== redactRequestSeqRef.current) return;
      setMessage(cause instanceof Error ? cause.message : "读取快照失败。");
    } finally {
      if (requestId === redactRequestSeqRef.current) {
        setRedactLoading(false);
      }
    }
  }

  async function confirmDeleteSelectedSnapshots(): Promise<void> {
    if (!client) {
      setMessage("请先连接 GKD。");
      return;
    }
    const targets = selectedSnapshotList;
    if (targets.length === 0) return;
    setDeletingSnapshots(true);
    const deletedIds: number[] = [];
    const failed: string[] = [];
    for (const item of targets) {
      try {
        await client.deleteSnapshot(item.id);
        deletedIds.push(item.id);
      } catch (cause) {
        failed.push(
          `${item.appInfo?.name ?? item.appId}: ${cause instanceof Error ? cause.message : String(cause)}`,
        );
      }
    }
    setDeletingSnapshots(false);
    setDeleteConfirmOpen(false);
    if (deletedIds.length > 0) {
      const deletedSet = new Set(deletedIds);
      setSelectedSnapshotIds((current) => {
        const next = new Set(current);
        for (const id of deletedSet) next.delete(id);
        return next;
      });
      let nextSnapshotNames = snapshotNames;
      for (const id of deletedIds) {
        nextSnapshotNames = removeSnapshotName(id, nextSnapshotNames);
      }
      setSnapshotNames(nextSnapshotNames);
      persistSnapshotNames(nextSnapshotNames);
    }
    await refreshSnapshots();
    if (failed.length > 0) {
      const detail =
        failed.length > 3
          ? `${failed.slice(0, 3).join("；")}；另有 ${failed.length - 3} 条未列出（共失败 ${failed.length} 条）`
          : failed.join("；");
      setMessage(`已删除 ${deletedIds.length} 条，失败 ${failed.length} 条：${detail}`);
    } else {
      showMainTransient(`已从 GKD 删除 ${deletedIds.length} 条快照`);
    }
  }

  function backHome(): void {
    if (
      dismissTopAndroidOverlay({
        redactLoading,
        cancelRedactLoading,
        dismissSheetSelect: () => Boolean(sheetSelectRef.current?.dismiss()),
        dismissAiModelPicker: () =>
          Boolean(aiConfigDialogRef.current?.dismissModelPicker()),
        redactSnapshot: Boolean(redactSnapshot),
        closeRedactSnapshot,
        deleteConfirmOpen,
        deletingSnapshots,
        closeDeleteConfirm: () => setDeleteConfirmOpen(false),
        capabilitiesOpen,
        closeCapabilities: () => setCapabilitiesOpen(false),
        appearanceSheetOpen,
        closeAppearanceSheet: () => setAppearanceSheetOpen(false),
        candidateDrawerOpen,
        closeCandidateDrawer: () => setCandidateDrawerOpen(false),
        userFeedback: Boolean(userFeedback),
        closeUserFeedback,
        testPageOpen,
        closeTestPage: () => setTestPageOpen(false),
        aiSessionManagerOpen,
        closeAiSessionManager: () => setAiSessionManagerOpen(false),
        logPageOpen,
        closeLogPage: () => setLogPageOpen(false),
        aiConfigOpen,
        closeAiConfig: closeAiConfigDialog,
        updatePanelOpen,
        closeUpdatePanel: () => setUpdatePanelOpen(false),
        announcementModalOpen,
        closeAnnouncementModal: () => setAnnouncementModalOpen(false),
        supportOpen,
        closeSupport: () => setSupportOpen(false),
      })
    ) {
      return;
    }

    if (pushedWorkspaceHistoryRef.current) {
      window.history.back();
      return;
    }

    setView("home");
    setMessage(null);
  }

  function releaseFeedbackSnapshotUrl(): void {
    const current = feedbackSnapshotUrlRef.current;
    feedbackSnapshotUrlRef.current = null;
    if (current) URL.revokeObjectURL(current);
  }

  function closeUserFeedback(): void {
    feedbackSnapshotRequestRef.current += 1;
    releaseFeedbackSnapshotUrl();
    setUserFeedback(null);
  }

  async function selectFeedbackSnapshot(id: number | null): Promise<void> {
    const requestId = ++feedbackSnapshotRequestRef.current;
    if (id === null) {
      releaseFeedbackSnapshotUrl();
      setUserFeedback((current) => current
        ? { ...current, snapshot: null, snapshotId: null, snapshotLoading: false, snapshotError: "" }
        : current);
      return;
    }

    const targetClient = clientRef.current;
    if (!targetClient) {
      setUserFeedback((current) => current
        ? { ...current, snapshotLoading: false, snapshotError: "设备未连接，无法读取快照。" }
        : current);
      return;
    }

    releaseFeedbackSnapshotUrl();
    setUserFeedback((current) => current
      ? { ...current, snapshot: null, snapshotId: id, snapshotLoading: true, snapshotError: "" }
      : current);
    try {
      const next = await targetClient.loadSnapshot(id);
      if (requestId !== feedbackSnapshotRequestRef.current) {
        URL.revokeObjectURL(next.screenshotUrl);
        return;
      }
      feedbackSnapshotUrlRef.current = next.screenshotUrl;
      setUserFeedback((current) => current
        ? { ...current, snapshot: next, snapshotId: id, snapshotLoading: false, snapshotError: "" }
        : current);
    } catch (cause) {
      if (requestId !== feedbackSnapshotRequestRef.current) return;
      setUserFeedback((current) => current
        ? {
            ...current,
            snapshotLoading: false,
            snapshotError: cause instanceof Error ? cause.message : "读取快照失败，请重试。",
          }
        : current);
    }
  }

  function openUserFeedback(item?: InlineRuleTestItem) {
    const feedbackSnapshot = item
      ? (String(item.snapshotId) === String(snapshot?.id) ? snapshot : null)
      : (view === "workspace" ? snapshot : null);
    const itemNumericSnapshotId =
      item?.snapshotId !== undefined && Number.isFinite(Number(item.snapshotId))
        ? Number(item.snapshotId)
        : null;
    const selectedHomeSnapshotId = !item && view === "home" && selectedSnapshotIds.size === 1
      ? selectedSnapshotIds.values().next().value ?? null
      : null;
    const targetSnapshotId =
      feedbackSnapshot?.id ?? itemNumericSnapshotId ?? selectedHomeSnapshotId;
    const currentRule = item ? JSON.stringify(item.app, null, 2)
      : view === "workspace" ? (workspaceMode === "flow" ? flowPreview : activeRuleDraft ? JSON.stringify(activeRuleDraft, null, 2) : "") : "";
    const recentErrors = getDebugEntries().filter((entry) => entry.category === "error" || /fail|error/i.test(entry.action))
      .slice(-10).map((entry) => `${entry.ts} ${entry.action}: ${entry.detail ?? ""}`).join("\n");
    feedbackSnapshotRequestRef.current += 1;
    releaseFeedbackSnapshotUrl();
    setUserFeedback({ snapshot: feedbackSnapshot,
      snapshotId: targetSnapshotId,
      snapshotLoading: false, snapshotError: "", ruleText: currentRule,
      errors: item
        ? `测试状态：${inlineStatusLabel(item.status)}\n${item.note ?? ""}\n${recentErrors}`
        : recentErrors,
      page: item
        ? "测试结果"
        : view === "workspace"
          ? (workspaceMode === "flow" ? "工作区（多步骤，仅当前快照）" : "规则工作区")
          : view === "settings"
            ? "设置"
            : view === "tests"
              ? "当前测试管理"
              : view === "library"
                ? "订阅规则库"
                : "首页" });
    if (!feedbackSnapshot && targetSnapshotId !== null) {
      void selectFeedbackSnapshot(targetSnapshotId);
    }
  }

  const showMainShellNav = view !== "workspace";
  const topBarTitle = view === "workspace" ? "" : VIEW_TITLES[view];
  const homeHasSelectionBar =
    view === "home" && Boolean(client) && selectedSnapshotIds.size > 0;
  const homeOpenMode = resolveAndroidSnapshotOpenMode(selectedSnapshotIds);
  const gkdVersionName = client?.serverInfo.gkdAppInfo?.versionName;

  return (
    <main
      className={[
        "android-shell",
        view === "workspace" ? "android-workspace-shell" : "gkd-shell-has-nav",
        homeHasSelectionBar ? "gkd-has-selection-bar" : "",
      ]
        .filter(Boolean)
        .join(" ")}
    >
      {showMainShellNav && (
        <header className="android-header">
          <div className="android-title-row">
            <div className="android-brand-mark" aria-hidden="true">
              <span>G</span>
            </div>
            <h1 className="gkd-topbar-title">{topBarTitle}</h1>
          </div>
          <div className="android-header-actions">
            <button
              aria-label={client ? `GKD 已连接${gkdVersionName ? ` ${gkdVersionName}` : ""}` : "GKD 未连接"}
              className={`gkd-conn-pill ${client ? "connected" : "disconnected"}`}
              title={client ? `${client.origin}${gkdVersionName ? ` · GKD ${gkdVersionName}` : ""}` : "点击前往首页连接 GKD"}
              type="button"
              onClick={() => {
                if (view !== "home") {
                  navigateMainTab("home");
                }
                if (!client) {
                  window.requestAnimationFrame(() => connectInputRef.current?.focus());
                } else {
                  setConnectEditorOpen((open) => !open);
                }
              }}
            >
              <span className="gkd-conn-dot" aria-hidden="true" />
              {client ? <Wifi size={13} /> : <WifiOff size={13} />}
              <span>{client ? (gkdVersionName ? `GKD ${gkdVersionName}` : "已连接") : "未连接"}</span>
            </button>
            <button
              aria-label="软件公告"
              className="android-icon-button announcement-header-button"
              type="button"
              title="软件公告"
              onClick={openAnnouncementPanel}
            >
              <Megaphone size={17} />
              {hasUnreadAnnouncementDot && <span className="announcement-unread-dot" />}
            </button>
          </div>
        </header>
      )}
      {message && (
        <div aria-live="polite" className="android-message android-main-toast" role="status">
          <button
            aria-label="延长显示这条提示"
            className="android-main-toast-body"
            type="button"
            onClick={prolongMainMessage}
          >
            {message}
          </button>
          <button
            aria-label="关闭提示"
            className="android-main-toast-close"
            type="button"
            onClick={dismissMainMessage}
          >
            <X size={15} />
          </button>
        </div>
      )}
      {view === "home" && (
        <section className="android-home">
          {client ? (
            <div className="gkd-connect-strip-card">
              <div className="gkd-connect-strip">
                <div className="gkd-connect-meta">
                  <span className="gkd-connect-badge" aria-hidden="true">
                    <Smartphone size={17} />
                  </span>
                  <div className="gkd-connect-text">
                    <strong className="gkd-connect-url">{client.origin}</strong>
                    <span className="gkd-connect-sub">
                      {gkdVersionName ? `官方 GKD ${gkdVersionName}` : "GKD HTTP 服务"} · {snapshots.length} 条快照
                    </span>
                  </div>
                </div>
                <button
                  aria-expanded={connectEditorOpen}
                  className="android-button gkd-connect-toggle"
                  disabled={loading}
                  type="button"
                  onClick={() => {
                    setConnectEditorOpen((open) => !open);
                    setConnectError("");
                  }}
                >
                  {connectEditorOpen ? "收起" : "重连/切换"}
                </button>
              </div>
              {connectEditorOpen && (
                <form
                  className="gkd-connect-edit-form"
                  noValidate
                  onSubmit={(event) => {
                    event.preventDefault();
                    void connect();
                  }}
                >
                  <label className="gkd-field-label" htmlFor="gkd-device-url-input">
                    设备 HTTP 地址（必填）
                  </label>
                  <div className="android-device-form">
                    <input
                      id="gkd-device-url-input"
                      ref={connectInputRef}
                      aria-describedby={connectError ? "gkd-device-url-error" : undefined}
                      aria-invalid={Boolean(connectError)}
                      className="android-input"
                      placeholder="例如 127.0.0.1:8888 或 192.168.1.23:8888"
                      required
                      value={deviceUrl}
                      onChange={(event) => {
                        setDeviceUrl(event.target.value);
                        if (connectError) setConnectError("");
                      }}
                    />
                    <button
                      className="android-button android-button-primary"
                      disabled={loading}
                      type="submit"
                    >
                      <RefreshCw size={15} />
                      重连
                    </button>
                  </div>
                  {connectError && (
                    <span id="gkd-device-url-error" className="gkd-field-error" role="alert">
                      {connectError}
                    </span>
                  )}
                </form>
              )}
            </div>
          ) : (
            <form
              className="android-card android-connect-card"
              noValidate
              onSubmit={(event) => {
                event.preventDefault();
                void connect();
              }}
            >
              <div className="android-section-title">
                <h2>连接 GKD 服务</h2>
              </div>
              <label className="gkd-field-label" htmlFor="gkd-device-url-input">
                设备 HTTP 地址（必填）
              </label>
              <div className="android-device-form">
                <input
                  id="gkd-device-url-input"
                  ref={connectInputRef}
                  aria-describedby={connectError ? "gkd-device-url-error" : undefined}
                  aria-invalid={Boolean(connectError)}
                  className="android-input"
                  placeholder="例如 127.0.0.1:8888 或 192.168.1.23:8888"
                  required
                  value={deviceUrl}
                  onChange={(event) => {
                    setDeviceUrl(event.target.value);
                    if (connectError) setConnectError("");
                  }}
                />
                <button
                  className="android-button android-button-primary"
                  disabled={loading}
                  type="submit"
                >
                  <Smartphone size={16} />
                  {loading ? "连接中…" : "连接"}
                </button>
              </div>
              {connectError && (
                <span id="gkd-device-url-error" className="gkd-field-error" role="alert">
                  {connectError}
                </span>
              )}
            </form>
          )}
          {client && (
            <AndroidSnapshotChooser
              loading={loading}
              openingId={openingId}
              openingFlow={openingFlow}
              exportingId={exportingSnapshotId}
              names={snapshotNames}
              renameDraft={renameDraft}
              renamingId={renamingSnapshotId}
              selectedIds={selectedSnapshotIds}
              snapshots={snapshots}
              onCancelRename={cancelRenameSnapshot}
              onCommitRename={commitRenameSnapshot}
              onExport={(item) => void exportSnapshotFromHome(item)}
              onRefresh={() => void refreshSnapshots()}
              onRenameDraftChange={setRenameDraft}
              onStartRename={startRenameSnapshot}
              onToggle={toggleSnapshotSelection}
            />
          )}
        </section>
      )}

      <SubscriptionLibrary
        active={view === "library"}
        client={client}
        hideRootBackButton
        loading={loading}
        tests={libraryTests}
        onClose={backHome}
        onClearMainToast={dismissMainMessage}
        onTest={startLibraryTest}
        onTestResult={finishLibraryTest}
        onSync={() => syncInlineTestsToGkd(inlineTestingRef.current)}
      />

      {view === "tests" && (
        <AndroidTestPage
          aiSessions={inlineTesting.aiSessions}
          embedded
          importingItemIds={importingItemIds}
          items={inlineTesting.items}
          loading={loading}
          syncError={inlineSyncError}
          testSubscription={testSubscription}
          onClearFinished={clearFinishedInlineTests}
          onClose={backHome}
          onDelete={deleteInlineTestRecord}
          onEnd={endInlineTest}
          onEndAll={endAllActiveInlineTests}
          onImport={(item) => void importInlineItem(item)}
          onMark={markInlineTestResult}
          onRestart={restartInlineTest}
          onRetrySync={() => void syncInlineTestsToGkd(inlineTestingRef.current, "已重新同步当前测试集合到 GKD")}
          onFeedback={openUserFeedback}
        />
      )}

      {view === "settings" && (
        <SettingsTabView
          activeAiProfileName={activeAiProfile?.name ?? null}
          aiConnectionStatus={aiConnectionStatus}
          aiProfileCount={aiProfileStore.profiles.length}
          appearance={appearance}
          client={client}
          deviceUrl={deviceUrl}
          hasUnreadAnnouncementDot={hasUnreadAnnouncementDot}
          onGoHomeConnect={() => {
            navigateMainTab("home");
            if (client) {
              setConnectEditorOpen(true);
            }
            window.requestAnimationFrame(() => connectInputRef.current?.focus());
          }}
          onOpenAiConfig={() => setAiConfigOpen(true)}
          onOpenAnnouncement={openAnnouncementPanel}
          onOpenAppearance={() => setAppearanceSheetOpen(true)}
          onOpenFeedback={() => openUserFeedback()}
          onOpenLogs={() => {
            setLogPageOpen(true);
            void flushToAdbHelper();
          }}
          onOpenNativeStudio={
            typeof window.GkdAndroidBridge?.openNativeStudio === "function"
              ? () => window.GkdAndroidBridge?.openNativeStudio?.()
              : undefined
          }
          onOpenSupport={() => setSupportOpen(true)}
          capabilitiesOpen={capabilitiesOpen}
          onOpenCapabilities={() => setCapabilitiesOpen(true)}
          onCloseCapabilities={() => setCapabilitiesOpen(false)}
          onOpenUpdate={() => setUpdatePanelOpen(true)}
          onToggleFontScale={() => {
            setFontScale(appearance.state.fontScale === "large" ? "standard" : "large");
          }}
        />
      )}

      {view === "workspace" && (
      <>
      <section className="android-workspace-stage">
        <div className="android-workspace-meta">
          <button
            aria-label="返回快照列表"
            className="android-icon-button gkd-ws-back-btn"
            title="返回快照列表"
            type="button"
            onClick={backHome}
          >
            <ChevronLeft size={20} />
          </button>
          <div className="android-workspace-title">
            <strong>{snapshot?.appInfo?.name ?? snapshot?.appId ?? "未加载快照"}</strong>
          </div>
          <div className="gkd-ws-meta-actions">
            <button
              aria-label="当前测试"
              className={[
                "android-button",
                "android-test-manager-button",
                activeTestingCount > 0 ? "android-button-primary" : "",
              ]
                .filter(Boolean)
                .join(" ")}
              type="button"
              onClick={() => setTestPageOpen(true)}
            >
              <ListChecks size={15} />
              <span>
                {activeTestingCount > 0
                  ? `测试中 ${activeTestingCount}`
                  : inlineTesting.items.length > 0
                    ? `测试 (${inlineTesting.items.length})`
                    : "当前测试"}
              </span>
            </button>
            <div className="mode-switch android-workspace-mode-switch">
              <button
                className={workspaceMode === "single" ? "mode-switch-active" : ""}
                disabled={aiLoading}
                type="button"
                onClick={() => setWorkspaceMode("single")}
              >
                单步
              </button>
              <button
                className={workspaceMode === "flow" ? "mode-switch-active" : ""}
                disabled={flowPreparing || aiLoading}
                type="button"
                onClick={() => void switchToFlowMode()}
              >
                {flowPreparing ? "载入" : "多步"}
              </button>
            </div>
          </div>
        </div>
        <div className="gkd-action-mode-row">
          <div
            aria-label="动作模式"
            className="mode-switch gkd-action-mode-switch"
            role="group"
          >
            <button
              aria-pressed={actionMode === "click"}
              className={actionMode === "click" ? "mode-switch-active" : ""}
              type="button"
              onClick={() => switchActionMode("click")}
            >
              点击
            </button>
            <button
              aria-pressed={actionMode === "swipe"}
              className={actionMode === "swipe" ? "mode-switch-active" : ""}
              type="button"
              onClick={() => switchActionMode("swipe")}
            >
              滑动
            </button>
          </div>
        </div>
        {snapshot ? (
          <>
            {workspaceMode === "flow" && (
              <>
                <AndroidFlowCanvasNav
                  activeSnapshotIndex={activeFlowSnapshotIndex}
                  snapshotCount={flowCanvasSnapshots.length}
                  onPrevious={() => void selectAdjacentFlowSnapshot(-1)}
                  onNext={() => void selectAdjacentFlowSnapshot(1)}
                />
              </>
            )}
            {workspaceMode === "single" && selectedSnapshotList.length > 1 && (
              <AndroidFlowCanvasNav
                activeSnapshotIndex={activeSelectedSnapshotIndex}
                snapshotCount={selectedSnapshotList.length}
                onPrevious={() => void selectAdjacentSingleSnapshot(-1)}
                onNext={() => void selectAdjacentSingleSnapshot(1)}
              />
            )}
            <div className="gkd-ws-canvas-wrap">
              <ScreenshotCanvas
                extraFeatureNodes={extraFeatureNodes}
                interactionMode="dragMagnifier"
                magnifierForceReady={canvasPickIntent !== "normal"}
                magnifierPickDisabled={
                  showSwipeUi &&
                  Boolean(activeTriggerNode) &&
                  canvasPickIntent === "normal"
                }
                pickResult={pickResult}
                selectedCandidate={selectedCandidate && activeRuleValidation
                  ? { ...selectedCandidate, validation: activeRuleValidation } : null}
                aiValidation={activeRuleValidation ?? aiValidation}
                snapshot={snapshot}
                swipeOverlay={
                  showSwipeUi &&
                  activeSwipeArg &&
                  (activeTriggerNode || aiSwipeCandidate)
                    ? {
                        swipeArg: activeSwipeArg,
                        triggerNode: activeTriggerNode,
                        editable: true,
                        onChangePixels: handleSwipePixelsChange,
                      }
                    : null
                }
                onPointSelected={handlePointSelected}
              />
              <div aria-hidden="true" className="gkd-stage-legend">
                <span className="gkd-legend-pill">
                  <span className="gkd-legend-dot is-picked" />
                  选点
                </span>
                <span className="gkd-legend-pill">
                  <span className="gkd-legend-dot is-hit" />
                  {showSwipeUi ? "触发节点" : "命中"}
                </span>
                <span className="gkd-legend-pill">
                  <span className="gkd-legend-dot is-support" />
                  支持
                </span>
                {showSwipeUi &&
                  swipeEvaluation &&
                  activeSwipeArg &&
                  !swipeEvaluation.isPressOnly &&
                  (activeTriggerNode || aiSwipeCandidate) && (
                    <>
                      <span className="gkd-legend-pill">
                        <span className="gkd-legend-dot is-swipe-start" />
                        起点
                      </span>
                      <span className="gkd-legend-pill">
                        <span className="gkd-legend-dot is-swipe-end" />
                        终点（{activeSwipeArg.duration}ms）
                      </span>
                    </>
                  )}
              </div>
            </div>
            {showSwipeUi ? (
              <SwipeTrajectoryBar
                addFeatureArmed={canvasPickIntent === "addFeature"}
                aiCandidate={aiSwipeCandidate}
                draft={activeSwipeDraft}
                extraFeatures={extraFeatureChipItems}
                focusErrorTrigger={swipeErrorFocusTick}
                guardrailRule={swipeGuardrailRule}
                readOnlyPressOnly={Boolean(swipeEvaluation?.isPressOnly)}
                repickArmed={canvasPickIntent === "repick"}
                snapshot={snapshot}
                triggerNode={activeTriggerNode}
                triggerSummary={swipeTriggerSummary}
                onDraftChange={handleSwipeDraftChange}
                onRemoveExtraFeature={handleRemoveExtraFeature}
                onToggleAddFeature={() =>
                  setCanvasPickIntent((current) =>
                    current === "addFeature" ? "normal" : "addFeature",
                  )
                }
                onToggleRepick={() =>
                  setCanvasPickIntent((current) =>
                    current === "repick" ? "normal" : "repick",
                  )
                }
                onRestoreAiSwipe={
                  aiSwipeCandidate
                    ? () => handleRestoreAiSwipe(aiSwipeCandidate.id)
                    : undefined
                }
              />
            ) : (
              pickResult && (
                <section className="gkd-feature-bar" aria-label="目标与联合特征">
                  <div className="gkd-feature-bar-row">
                    <span className="gkd-feature-bar-label">
                      {canvasPickIntent === "addFeature"
                        ? "添加补充特征：在截图上拖动放大镜选另一个特征节点"
                        : `主目标：${nodeLabel(pickResult.pickedNode)}`}
                    </span>
                    <button
                      aria-pressed={canvasPickIntent === "addFeature"}
                      className={`swipe-repick-btn ${
                        canvasPickIntent === "addFeature" ? "is-active" : ""
                      }`}
                      disabled={
                        canvasPickIntent !== "addFeature" &&
                        extraFeatureChipItems.length >= 4
                      }
                      type="button"
                      onClick={() =>
                        setCanvasPickIntent((current) =>
                          current === "addFeature" ? "normal" : "addFeature",
                        )
                      }
                    >
                      {canvasPickIntent === "addFeature" ? "取消加特征" : "+ 加特征"}
                    </button>
                  </div>
                  {extraFeatureChipItems.length > 0 && (
                    <div className="gkd-feature-chips" aria-label="补充特征节点">
                      {extraFeatureChipItems.map((item, idx) => (
                        <span key={item.id} className="gkd-feature-chip">
                          <span>
                            特征 {idx + 2}：{item.label}
                          </span>
                          <button
                            aria-label={`移除特征 ${item.label}`}
                            className="gkd-feature-chip-remove"
                            type="button"
                            onClick={() => handleRemoveExtraFeature(item.id)}
                          >
                            ×
                          </button>
                        </span>
                      ))}
                    </div>
                  )}
                </section>
              )
            )}
            {ARCHIVED_RELEASE_UI.nodeSelectionPanel && <NodeSelectionPanel
              snapshot={snapshot}
              pickResult={pickResult}
              clickNodes={activeRuleValidation?.clickNodes ?? []}
              onChooseSnapshot={backHome}
              onSelectNode={(node) => handlePointSelected(
                pickResult?.point ?? {
                  x: (node.attr.left + node.attr.right) / 2,
                  y: (node.attr.top + node.attr.bottom) / 2,
                },
                node,
              )}
            />}
            {ARCHIVED_RELEASE_UI.ruleSnapshotPanel &&
              activeRuleDraft &&
              activeRuleValidation &&
              <RulePreviewPanel
                app={activeRuleDraft} snapshot={snapshot} validation={activeRuleValidation}
              />}
            {workspaceMode === "flow" && (
              <AndroidFlowStepRail
                activeStepId={activeFlowStepId}
                steps={flowSteps}
                onAddCurrentStep={addCurrentSnapshotToFlow}
                onReorderStep={reorderFlowStep}
                onSelectStep={selectFlowStep}
              />
            )}
          </>
        ) : (
          <div className="android-empty">未选择快照</div>
        )}
      </section>

      <AndroidWorkspaceTabs
        activeTab={activeTab}
        flowMode={workspaceMode === "flow"}
        onChange={setActiveTab}
      />

      <section className="android-card android-tab-panel">
        {activeTab === "scene" && (
          <AndroidScenePanel
            actionMode={actionMode}
            copied={copied}
            customScenarioEditorOpen={customScenarioEditorOpen}
            customScenarioName={customScenarioName}
            customScenarioText={customScenarioText}
            customScenarios={customScenarios}
            ruleSettings={effectiveRuleSettings}
            scenarioId={effectiveScenarioId}
            onCopyScenePrompt={() => void copyScenePrompt()}
            onCustomScenarioNameChange={setCustomScenarioName}
            onCustomScenarioTextChange={setCustomScenarioText}
            onImportCustomScenario={importCustomScenario}
            onDeleteCustomScenario={deleteCustomScenario}
            onScenarioChange={selectScenario}
          />
        )}
        {activeTab === "candidates" && (
          <div className="android-tab-content">
            <div className="gkd-candidates-head">
              <div className="android-section-title">
                <h2>识别方案</h2>
                <span>同一目标的不同识别写法，按稳妥度排序，优先试第 1 条</span>
              </div>
              {candidates.length > 0 && (
                <button
                  className="android-button gkd-all-candidates-btn"
                  type="button"
                  onClick={() => setCandidateDrawerOpen(true)}
                >
                  <Layers size={14} />
                  <span>查看全部候选 ({candidates.length})</span>
                </button>
              )}
            </div>
            {ARCHIVED_RELEASE_UI.locatorEditor &&
              snapshot &&
              currentEditorCandidate &&
              <ConditionEditor
                snapshot={snapshot} candidate={currentEditorCandidate}
                onPreview={setEditingPreview}
                onCancel={() => { setEditingCandidate(null); setEditingPreview(null); }}
                onApply={(candidate) => {
                  const nextCandidates = [candidate, ...candidates.filter((item) => item.id !== candidate.id)];
                  setCandidateEdits((current) => ({ ...current, [candidateContext]: [candidate,
                    ...(current[candidateContext] ?? []).filter((item) => item.id !== candidate.id)] }));
                  setSelectedCandidateId(candidate.id);
                  setSelectedAiCandidateId(null);
                  setEditingCandidate(null);
                  setEditingPreview(null);
                  syncActiveFlowStep({ candidates: nextCandidates, selectedCandidate: candidate });
                }}
              />}
            <CandidateSummary
              candidates={candidates}
              importingItemIds={importingItemIds}
              inlineTesting={inlineTesting}
              mode={workspaceMode}
              snapshot={snapshot}
              snapshotId={snapshot?.id}
              controlKey={controlKeyForPick(snapshot, pickResult)}
              selectedId={selectedCandidate?.id ?? null}
              testSubscription={testSubscription}
              onEndTest={endInlineTest}
              onImport={(item) => void importInlineItem(item)}
              onMarkTest={markInlineTestResult}
              onSelect={handleCandidateSelect}
              onStartTest={(candidate) => void startCandidateInlineTest(candidate)}
              onBeforeCopyDraft={(app) =>
                validateCurrentSwipeDraftBeforeAction(setMessage) &&
                validateSwipeDraftForApp(app, snapshot, activeTriggerNode, setMessage)
              }
              onEdit={(candidate) => {
                handleCandidateSelect(candidate);
                setEditingPreview(candidate);
                setEditingCandidate({ context: candidateContext, candidate });
              }}
            />
          </div>
        )}
        {activeTab === "prompt" && (
          <AndroidPromptPanel
            aiPasteText={aiPasteText}
            copied={copied}
            externalAiCandidates={externalAiCandidates}
            externalAiMode={externalAiMode}
            externalAiSession={externalAiSession}
            importingItemIds={importingItemIds}
            inlineTesting={inlineTesting}
            loading={aiLoading}
            message={externalAiMessage}
            staticFailurePrompt={externalAiStaticFailurePrompt}
            onDismissStaticFailurePrompt={() => setExternalAiStaticFailurePrompt(null)}
            onCopyStaticFailurePrompt={async () => {
              if (externalAiStaticFailurePrompt) {
                await copyTextToClipboard(externalAiStaticFailurePrompt);
                showExternalAiTransient("已复制静态失败诊断提示词，可直接贴回外部 AI");
              }
            }}
            snapshot={snapshot}
            pickResult={pickResult}
            selectedAiCandidateId={selectedAiCandidateId}
            testSubscription={testSubscription}
            workspaceMode={workspaceMode}
            onAddExternalCandidate={addExternalAiCandidateToTestZone}
            onCopyExternalFeedback={(feedbacks) =>
              void copyAiFeedbackPrompt(feedbacks, externalAiMode)
            }
            onCopyFlowPrompt={() => void copyFlowPrompt()}
            onCopyRulePrompt={() => void copyRulePrompt()}
            onEndCandidateTest={endInlineTest}
            onImportCandidate={(item) => void importInlineItem(item)}
            onImportPastedAiResult={importPastedAiResult}
            onMarkCandidate={markInlineTestResult}
            onPasteAiTextChange={setAiPasteText}
            onSelectAiCandidate={handleAiCandidateSelect}
            onRestoreSwipeCandidate={handleRestoreAiSwipe}
          />
        )}
        {activeTab === "steps" && workspaceMode === "flow" && (
          <AndroidFlowEditor
            activeStep={activeFlowStep}
            activeStepId={activeFlowStepId}
            copied={copied}
            customScenarios={customScenarios}
            flowDesc={flowDesc}
            flowDraft={flowDraft}
            flowName={flowName}
            flowPreview={flowPreview}
            importingItemIds={importingItemIds}
            inlineTesting={inlineTesting}
            snapshot={snapshot}
            steps={flowSteps}
            testSubscription={testSubscription}
            onAddFlowToTestZone={() => void startFlowInlineTest()}
            onCopyFlowDraft={() => void copyFlowDraft()}
            onEndFlowTest={endInlineTest}
            onFlowDescChange={setFlowDesc}
            onFlowNameChange={setFlowName}
            onImportFlowTest={(item) => void importInlineItem(item)}
            onMarkFlowTest={markInlineTestResult}
            onRemoveStep={removeFlowStep}
            onSelectStep={selectFlowStep}
            onStepScenarioChange={handleStepScenarioChange}
            onUpdateStep={updateFlowStep}
          />
        )}
        {activeTab === "ai" && (
            <AndroidAiPanel
              candidates={aiCandidates}
            config={aiConfig}
            generatedMode={aiGeneratedMode}
            elapsedSeconds={aiElapsedSeconds}
            canGenerate={canGenerateAiRules}
            importingItemIds={importingItemIds}
            inlineTesting={inlineTesting}
            loading={aiLoading}
            message={aiMessage}
            operation={aiOperation}
            selectedAiCandidateId={selectedAiCandidateId}
            session={activeAiSession}
            sessionCount={visibleAiSessions.length}
            snapshot={snapshot}
            testSubscription={testSubscription}
            workspaceMode={workspaceMode}
            onAddCandidate={addAiCandidateToTestZone}
            onGenerate={() => void generateAiRules()}
            onNewSession={createNewAiSession}
            onOpenSessions={() => setAiSessionManagerOpen(true)}
            onImportCandidate={(item) => void importInlineItem(item)}
            onMarkCandidate={markInlineTestResult}
            onEndCandidateTest={endInlineTest}
            onSelectAiCandidate={handleAiCandidateSelect}
            onRestoreSwipeCandidate={handleRestoreAiSwipe}
            onSendFeedback={(feedbacks) => void sendAiFeedback(feedbacks)}
          />
        )}
      </section>
      </>
      )}
      {homeHasSelectionBar && (
        <SnapshotSelectionBar
          canRename={selectedSnapshotIds.size === 1 && renamingSnapshotId === null}
          extraActions={
            <>
              <button
                aria-label="编辑截图打码"
                className="android-button"
                disabled={
                  selectedSnapshotIds.size !== 1 ||
                  openingId !== null ||
                  openingFlow ||
                  redactLoading ||
                  deletingSnapshots
                }
                title={
                  selectedSnapshotIds.size === 1
                    ? "编辑截图并本地打码导出"
                    : "仅单选时支持编辑截图"
                }
                type="button"
                onClick={() => void openRedactSelectedSnapshot()}
              >
                <ScanLine size={14} />
                <span>{redactLoading ? "加载中…" : "打码"}</span>
              </button>
              <button
                aria-label="删除选中快照"
                className="android-button gkd-selection-danger-btn"
                disabled={openingId !== null || openingFlow || deletingSnapshots}
                type="button"
                onClick={() => setDeleteConfirmOpen(true)}
              >
                <Trash2 size={14} />
                <span>删除</span>
              </button>
            </>
          }
          openMode={homeOpenMode.mode}
          opening={openingId !== null || openingFlow}
          selectedCount={selectedSnapshotIds.size}
          onClearSelection={() => setSelectedSnapshotIds(new Set())}
          onOpenWorkspace={() => void openSelectedSnapshots()}
          onRename={renameSingleSelectedSnapshot}
        />
      )}
      {deleteConfirmOpen && (
        <div className="android-dialog-backdrop" role="presentation">
          <section
            aria-labelledby="delete-snapshots-title"
            aria-modal="true"
            className="android-dialog"
            role="dialog"
          >
            <div className="android-dialog-head">
              <div>
                <h2 id="delete-snapshots-title">删除快照</h2>
                <span>将从 GKD 中永久删除以下 {selectedSnapshotList.length} 条快照</span>
              </div>
              <button
                aria-label="关闭"
                className="android-icon-button"
                disabled={deletingSnapshots}
                type="button"
                onClick={() => setDeleteConfirmOpen(false)}
              >
                <X size={18} />
              </button>
            </div>
            <ul className="snapshot-delete-list">
              {selectedSnapshotList.slice(0, 8).map((item) => (
                <li key={item.id}>
                  <strong>{snapshotOptionLabel(item, snapshotNames[String(item.id)])}</strong>
                  <span>{item.activityId ?? "未知页面"}</span>
                </li>
              ))}
              {selectedSnapshotList.length > 8 && (
                <li>…还有 {selectedSnapshotList.length - 8} 条</li>
              )}
            </ul>
            <p className="snapshot-delete-warning">
              删除后不可恢复；仅成功删除项的本地备注会同步清除。
            </p>
            <div className="snapshot-delete-actions">
              <button
                className="android-button"
                disabled={deletingSnapshots}
                type="button"
                onClick={() => setDeleteConfirmOpen(false)}
              >
                取消
              </button>
              <button
                className="android-button snapshot-delete-confirm"
                disabled={deletingSnapshots}
                type="button"
                onClick={() => void confirmDeleteSelectedSnapshots()}
              >
                {deletingSnapshots ? "删除中…" : `确认删除 (${selectedSnapshotList.length})`}
              </button>
            </div>
          </section>
        </div>
      )}
      {redactSnapshot && (
        <ScreenshotRedactDialog
          snapshot={redactSnapshot}
          onClose={closeRedactSnapshot}
        />
      )}
      {showMainShellNav && (
        <nav aria-label="主导航" className="gkd-bottom-nav">
          {MAIN_NAV_ITEMS.map(({ id, label, Icon }) => {
            const active = view === id;
            const showBadge = id === "tests" && activeTestingCount > 0;
            return (
              <button
                key={id}
                aria-current={active ? "page" : undefined}
                className={`gkd-nav-item${active ? " active" : ""}`}
                type="button"
                onClick={() => navigateMainTab(id)}
              >
                <span className="gkd-nav-pill">
                  <Icon size={19} />
                  {showBadge && (
                    <span className="gkd-nav-badge" aria-label={`测试中 ${activeTestingCount} 条`}>
                      {activeTestingCount > 99 ? "99+" : activeTestingCount}
                    </span>
                  )}
                </span>
                <span className="gkd-nav-label">{label}</span>
              </button>
            );
          })}
        </nav>
      )}
      <AppearanceSheet
        appearance={appearance}
        open={appearanceSheetOpen}
        onClose={() => setAppearanceSheetOpen(false)}
      />
      <SheetSelectHost
        ref={sheetSelectRef}
        onOpenChange={setSheetSelectOpen}
      />
      {view === "workspace" && (
        <CandidateDrawer
          candidates={candidates}
          open={candidateDrawerOpen}
          selectedId={selectedCandidate?.id ?? null}
          onClose={() => setCandidateDrawerOpen(false)}
          onPreview={(candidate) => {
            handleCandidateSelect(candidate);
            setCandidateDrawerOpen(false);
            window.requestAnimationFrame(() => {
              document
                .querySelector(".screenshot-stage")
                ?.scrollIntoView({ behavior: "smooth", block: "center" });
            });
          }}
          onSelect={(candidate) => {
            handleCandidateSelect(candidate);
            setCandidateDrawerOpen(false);
          }}
        />
      )}
      {aiConfigOpen && (
        <AndroidAiConfigDialog
          ref={aiConfigDialogRef}
          activeProfileId={aiProfileStore.activeId}
          loading={aiLoading}
          message={aiMessage}
          profiles={aiProfileStore.profiles}
          onChangeDraft={() => {
            clearAiMessage();
          }}
          onClearCurrent={clearCurrentAiConfigLocal}
          onClose={closeAiConfigDialog}
          onDeleteProfile={deleteAiProfileLocal}
          onDismissMessage={clearAiMessage}
          onModelPickerOpenChange={setAiModelPickerOpen}
          onSaveProfile={saveAiProfileLocal}
          onSelectProfile={selectAiProfileLocal}
          onShowError={setAiErrorMessage}
          onShowMessage={showAiTransient}
          onTestConfig={(draftConfig) => void testAiConfigLocal(draftConfig)}
        />
      )}
      {view === "workspace" && aiSessionManagerOpen && (
        <AndroidAiSessionManagerPage
          activeSessionId={activeAiSession?.id ?? externalAiSession?.id ?? null}
          inlineTesting={inlineTesting}
          sessions={allModeAiSessions}
          onClose={() => setAiSessionManagerOpen(false)}
          onNewSession={() => {
            void createNewAiSession();
            setAiSessionManagerOpen(false);
          }}
          onSelectSession={(sessionId) => {
            setAiSessionManagerOpen(false);
            void selectAiSession(sessionId);
          }}
          onDeleteSession={removeAiSession}
        />
      )}
      {logPageOpen && (
        <AndroidLogPage
          debugReportText={exportDebugReport()}
          aiRequestLogs={aiDebugLogs}
          aiLogSecrets={collectAiLogSecrets()}
          onClose={() => setLogPageOpen(false)}
          onCopyDebugReport={async () => {
            await copyTextToClipboard(exportDebugReport());
            showMainTransient("调试报告已复制到剪贴板");
          }}
          onClearDebugReport={() => {
            clearDebugLog();
            showMainTransient("调试日志已清除");
          }}
          onCopyAiLogs={async () => {
            await copyTextToClipboard(
              redactSecrets(aiDebugLogs.join("\n"), {
                secrets: collectAiLogSecrets(),
              }),
            );
            showMainTransient("AI 请求日志已复制到剪贴板");
          }}
          onClearAiLogs={() => {
            setAiDebugLogs([]);
            showMainTransient("AI 请求日志已清空");
          }}
        />
      )}
      {testPageOpen && (
        <AndroidTestPage
          aiSessions={inlineTesting.aiSessions}
          importingItemIds={importingItemIds}
          items={inlineTesting.items}
          loading={loading}
          syncError={inlineSyncError}
          testSubscription={testSubscription}
          onClearFinished={clearFinishedInlineTests}
          onClose={() => setTestPageOpen(false)}
          onDelete={deleteInlineTestRecord}
          onEnd={endInlineTest}
          onEndAll={endAllActiveInlineTests}
          onImport={(item) => void importInlineItem(item)}
          onMark={markInlineTestResult}
          onRestart={restartInlineTest}
          onRetrySync={() => void syncInlineTestsToGkd(inlineTestingRef.current, "已重新同步当前测试集合到 GKD")}
          onFeedback={openUserFeedback}
        />
      )}
      {updatePanelOpen && (
        <AndroidUpdatePanel onClose={() => setUpdatePanelOpen(false)} />
      )}
      {announcementModalOpen && announcement && (
        <AnnouncementModal
          announcement={announcement}
          onClose={() => setAnnouncementModalOpen(false)}
          onAcknowledge={() => setHasUnreadAnnouncementDot(false)}
        />
      )}
      {userFeedback && <UserFeedbackPanel
        snapshot={userFeedback.snapshot}
        selectedSnapshotId={userFeedback.snapshotId}
        snapshotLoading={userFeedback.snapshotLoading}
        snapshotError={userFeedback.snapshotError}
        ruleText={userFeedback.ruleText}
        errors={userFeedback.errors}
        page={userFeedback.page}
        gkdVersion={client?.serverInfo.gkdAppInfo?.versionName
          ? `${client.serverInfo.gkdAppInfo.versionName}${client.serverInfo.gkdAppInfo.versionCode ? ` (${client.serverInfo.gkdAppInfo.versionCode})` : ""}`
          : ""}
        gkdChannel={client ? getGkdChannel(client.serverInfo.gkdAppInfo) ?? "" : ""}
        snapshotOptions={feedbackSnapshotOptions}
        onSnapshotSelect={(id) => void selectFeedbackSnapshot(id)}
        secrets={[aiConfig.apiKey, ...aiProfileStore.profiles.map((profile) => profile.config.apiKey)].filter(Boolean)}
        onClose={closeUserFeedback} />}
      {supportOpen && (
        <div className="android-dialog-backdrop" role="presentation" onClick={() => setSupportOpen(false)}>
          <section aria-label="支持作者" aria-modal="true" className="android-dialog android-support-dialog" role="dialog" onClick={(event) => event.stopPropagation()}>
            <div className="android-dialog-head">
              <h2>支持作者</h2>
              <button aria-label="关闭" className="android-icon-button" type="button" onClick={() => setSupportOpen(false)}><X size={16} /></button>
            </div>
            <p>如果这个工具帮到了你，欢迎在 GitHub 点个 Star，或在抖音关注我：ooo35194。</p>
            <div className="android-support-links">
              <a className="android-button" href="https://github.com/jjjj31/gkd-rule-studio" target="_blank" rel="noopener noreferrer" onClick={(event) => { openSupportLink(event); setSupportOpen(false); }}><Star size={16} />GitHub 仓库</a>
              <button className="android-button" type="button" onClick={() => {
                setSupportOpen(false);
                if (window.GkdAndroidBridge?.openDouyinSearch) {
                  window.GkdAndroidBridge.openDouyinSearch();
                } else {
                  void copyTextToClipboard("ooo35194").then(() => showMainTransient("抖音号已复制"));
                }
              }}><Music2 size={16} />打开抖音</button>
            </div>
            <button className="android-support-copy" type="button" onClick={() => {
              void copyTextToClipboard("ooo35194").then(() => showMainTransient("抖音号已复制"));
              setSupportOpen(false);
            }}><Copy size={14} />复制抖音号</button>
          </section>
        </div>
      )}
    </main>
  );
}

function buildCandidates(
  snapshot: ParsedGkdSnapshot,
  ruleSettings: RuleSettings,
  pickResult: NodePickResult,
  extraFeatureNodes?: NormalizedSnapshotNode[],
): SelectorCandidate[] {
  return generateRegionSelectorCandidates({
    snapshot,
    ruleSettings,
    pickResult,
    extraFeatureNodes,
  });
}

function getCandidatePrimarySwipeArg(
  candidate: AiRuleCandidate,
): GkdSwipeArg | null {
  for (const group of candidate.app.groups) {
    for (const rule of group.rules) {
      const action = rule.action ?? group.action;
      const swipeArg =
        rule.swipeArg !== undefined ? rule.swipeArg : group.swipeArg;
      if ((action === "swipe" || swipeArg) && swipeArg) return swipeArg;
    }
  }
  return null;
}

function resolveSwipeArgDirection(
  swipeArg: GkdSwipeArg,
  snapshot: ParsedGkdSnapshot,
  triggerNode: NormalizedSnapshotNode | null,
): SwipeDirectionPreset {
  const evaluation = evaluateGkdSwipeArg(
    swipeArg,
    buildCoordinateEnv(snapshot, triggerNode),
  );
  if (!evaluation.ok || evaluation.isPressOnly) return "custom";
  return evaluation.direction === "custom" ? "custom" : evaluation.direction;
}

function sameSwipeArg(first: GkdSwipeArg, second: GkdSwipeArg): boolean {
  return (
    JSON.stringify(normalizeSwipeArgForCompare(first)) ===
    JSON.stringify(normalizeSwipeArgForCompare(second))
  );
}

/**
 * 选场景后重算候选，同时保留用户之前手选的卡片（按 matches 匹配）。
 * 单步模式和 flow 模式的每步编辑器都可复用。
 */
function applyScenarioToCandidates(args: {
  nextSettings: RuleSettings;
  snapshot: ParsedGkdSnapshot;
  pickResult: NodePickResult | null;
  previousCandidates: SelectorCandidate[];
  previousSelectedId: string | null;
  extraFeatureNodes?: NormalizedSnapshotNode[];
}): {
  nextCandidates: SelectorCandidate[];
  nextSelected: SelectorCandidate | null;
} {
  if (!args.pickResult) {
    return { nextCandidates: [], nextSelected: null };
  }
  const nextCandidates = buildCandidates(
    args.snapshot,
    args.nextSettings,
    args.pickResult,
    args.extraFeatureNodes,
  );
  const previousSelected = args.previousCandidates.find(
    (c) => c.id === args.previousSelectedId,
  );
  const previousMatchesKey =
    previousSelected?.rule.matches.join(" && ") ?? null;
  let nextSelected: SelectorCandidate | null = nextCandidates[0] ?? null;
  if (previousMatchesKey) {
    const kept = nextCandidates.find(
      (c) => c.rule.matches.join(" && ") === previousMatchesKey,
    );
    if (kept) nextSelected = kept;
  }
  return { nextCandidates, nextSelected };
}

function loadInlineTestingState(): InlineRuleTestingState {
  const raw = readMirroredPref(INLINE_TESTING_STORAGE_KEY);
  if (!raw) return createEmptyInlineRuleTestingState();
  try {
    const parsed = JSON.parse(raw) as Partial<InlineRuleTestingState>;
    if (parsed.version !== 1 || !Array.isArray(parsed.items)) {
      return createEmptyInlineRuleTestingState();
    }
    return prunePersistentInlineRuleTestingState({
      version: 1,
      items: parsed.items as InlineRuleTestItem[],
      aiSessions: Array.isArray(parsed.aiSessions)
        ? (parsed.aiSessions as InlineAiSession[]).map((session) => ({
            ...session,
            source:
              session.source === undefined && session.title?.startsWith("外部 AI /")
                ? ("external" as const)
                : session.source,
            generation: session.generation ?? 0,
          }))
        : [],
      updatedAt: parsed.updatedAt,
    });
  } catch {
    return createEmptyInlineRuleTestingState();
  }
}

function saveInlineTestingState(state: InlineRuleTestingState): void {
  try {
    writeMirroredPref(
      INLINE_TESTING_STORAGE_KEY,
      JSON.stringify(prunePersistentInlineRuleTestingState(state)),
    );
  } catch {
    // localStorage 满或不可用时仅保留当前会话内存态，避免打断界面交互。
  }
}

function loadSnapshotWorkspaceMemory(): Record<string, SnapshotWorkspaceMemory> {
  const raw = localStorage.getItem(SNAPSHOT_MEMORY_STORAGE_KEY);
  if (!raw) return {};
  try {
    const parsed = JSON.parse(raw) as Record<string, SnapshotWorkspaceMemory>;
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return {};
    return parsed;
  } catch {
    return {};
  }
}

function saveSnapshotWorkspaceMemory(
  memory: Record<string, SnapshotWorkspaceMemory>,
): void {
  localStorage.setItem(SNAPSHOT_MEMORY_STORAGE_KEY, JSON.stringify(memory));
}

async function createSnapshotThumbnail(
  snapshot: ParsedGkdSnapshot,
): Promise<string | undefined> {
  return renderScaledSnapshotDataUrl(snapshot, 180, 320, 0.72, null);
}

async function createAiMultimodalImage(
  snapshot: ParsedGkdSnapshot,
  highlightNode: NormalizedSnapshotNode | null,
): Promise<string | undefined> {
  return renderScaledSnapshotDataUrl(snapshot, 720, 1280, 0.84, highlightNode);
}

async function renderScaledSnapshotDataUrl(
  snapshot: ParsedGkdSnapshot,
  maxWidth: number,
  maxHeight: number,
  quality: number,
  highlightNode: NormalizedSnapshotNode | null,
): Promise<string | undefined> {
  if (typeof document === "undefined") return undefined;
  if (!snapshot.screenshotUrl?.trim()) return undefined;

  return new Promise((resolve) => {
    const image = new Image();
    const src = snapshot.screenshotUrl;
    if (src && !src.startsWith("blob:") && !src.startsWith("data:")) {
      image.crossOrigin = "anonymous";
    }
    image.onload = () => {
      try {
        const ratio = Math.min(maxWidth / image.naturalWidth, maxHeight / image.naturalHeight, 1);
        const width = Math.max(1, Math.round(image.naturalWidth * ratio));
        const height = Math.max(1, Math.round(image.naturalHeight * ratio));
        const canvas = document.createElement("canvas");
        canvas.width = width;
        canvas.height = height;
        const context = canvas.getContext("2d");
        if (!context) {
          resolve(undefined);
          return;
        }
        context.drawImage(image, 0, 0, width, height);
        if (highlightNode && snapshot.screenWidth > 0 && snapshot.screenHeight > 0) {
          const sx = width / snapshot.screenWidth;
          const sy = height / snapshot.screenHeight;
          const rx = highlightNode.attr.left * sx;
          const ry = highlightNode.attr.top * sy;
          const rawWidth =
            highlightNode.attr.right > highlightNode.attr.left
              ? highlightNode.attr.right - highlightNode.attr.left
              : highlightNode.attr.width;
          const rawHeight =
            highlightNode.attr.bottom > highlightNode.attr.top
              ? highlightNode.attr.bottom - highlightNode.attr.top
              : highlightNode.attr.height;
          const rw = Math.max(4, rawWidth * sx);
          const rh = Math.max(4, rawHeight * sy);
          context.strokeStyle = "#ff3b30";
          context.lineWidth = Math.max(2, Math.round(3 * ratio));
          context.strokeRect(rx, ry, rw, rh);
        }
        resolve(canvas.toDataURL("image/jpeg", quality));
      } catch {
        resolve(undefined);
      }
    };
    image.onerror = () => resolve(undefined);
    image.src = src;
  });
}

function formatSnapshotAppName(snapshot: ParsedGkdSnapshot | null | undefined): string {
  return snapshot?.appInfo?.name || snapshot?.appId || "未知应用";
}

function formatCompactContext({
  appName,
  nodeId,
}: {
  appName?: string;
  nodeId?: number | string;
}): { appName: string; nodeLabel: string } {
  return {
    appName: appName?.trim() || "未知应用",
    nodeLabel: nodeId === undefined || nodeId === "" ? "节点 -" : `节点 #${nodeId}`,
  };
}

function selectorDisplayIndex(
  candidates: SelectorCandidate[],
  candidate: SelectorCandidate,
): number {
  const index = candidates.findIndex((item) => item.id === candidate.id);
  return index >= 0 ? index + 1 : 1;
}

function controlKeyForPick(
  snapshot: ParsedGkdSnapshot | null,
  pickResult: NodePickResult | null,
): string {
  if (!snapshot || !pickResult) return "unknown-control";
  const node = pickResult.pickedNode;
  return [
    snapshot.id,
    node.id,
    node.attr.id ?? "",
    node.attr.vid ?? "",
    `${node.attr.left},${node.attr.top},${node.attr.right},${node.attr.bottom}`,
  ].join("|");
}

function sessionMatchesCurrentAiContext(
  session: InlineAiSession,
  snapshotId: number | string | undefined,
  controlKey: string,
  nodeId?: number | string,
): boolean {
  if (!snapshotId) return false;
  if (String(session.snapshotId ?? "") !== String(snapshotId)) return false;
  if (controlKey && session.controlKey === controlKey) return true;
  if (
    nodeId !== undefined &&
    nodeId !== "" &&
    session.nodeId !== undefined &&
    session.nodeId !== "" &&
    String(session.nodeId) === String(nodeId)
  ) {
    return true;
  }
  return false;
}

function pointFromControlKey(controlKey: string | undefined): NodePoint | null {
  if (!controlKey) return null;
  const bounds = controlKey.split("|")[4];
  if (!bounds) return null;
  const [left, top, right, bottom] = bounds.split(",").map(Number);
  if (![left, top, right, bottom].every(Number.isFinite)) return null;
  return {
    x: Math.round((left! + right!) / 2),
    y: Math.round((top! + bottom!) / 2),
  };
}

function isInlineItemImported(
  draft: TestSubscriptionDraft,
  item: InlineRuleTestItem | null | undefined,
): boolean {
  if (!item) return false;
  if (item.importedAt !== undefined) return true;
  const rules = item.app.groups.flatMap((group) => group.rules);
  return (
    rules.length > 0 &&
    rules.some((rule) =>
      wasSelectorImported(draft, rulePrimarySelectorsForCheck(rule), {
        action: rule.action,
        swipeArg: rule.swipeArg,
        position: rule.position,
      }),
    )
  );
}

export function formatRedactedAiLogText(
  aiRequestLogs: readonly string[],
  secrets?: readonly string[],
): string {
  return redactSecrets(aiRequestLogs.join("\n"), { secrets });
}

function AndroidLogPage({
  debugReportText,
  aiRequestLogs,
  aiLogSecrets,
  onClose,
  onCopyDebugReport,
  onClearDebugReport,
  onCopyAiLogs,
  onClearAiLogs,
}: {
  debugReportText: string;
  aiRequestLogs: string[];
  aiLogSecrets?: readonly string[];
  onClose: () => void;
  onCopyDebugReport: () => void;
  onClearDebugReport: () => void;
  onCopyAiLogs: () => void;
  onClearAiLogs: () => void;
}) {
  const debugLineCount = debugReportText ? debugReportText.split("\n").length : 0;
  const aiLineCount = aiRequestLogs.length;
  const aiLogText = formatRedactedAiLogText(aiRequestLogs, aiLogSecrets);

  return (
    <section className="android-manager-page" aria-label="日志">
      <div className="android-manager-head">
        <div>
          <h2>日志</h2>
          <span>所有日志和报告</span>
        </div>
        <button className="android-icon-button" type="button" onClick={onClose}>
          ×
        </button>
      </div>

      <div className="android-manager-body">
        <div className="android-log-section">
          <div className="android-section-title">
            <h2>全局调试报告</h2>
            <span>{debugLineCount > 0 ? `${debugLineCount} 行` : "无数据"}</span>
          </div>
          <p className="android-log-desc">
            记录所有分类的调试日志：网络 / 快照 / 选点 / 候选 / AI / GKD 同步 / 错误。最长保留 500 条，主要给排查问题用。
          </p>
          <div className="android-manager-actions">
            <button
              className="android-button android-button-primary"
              disabled={!debugReportText}
              type="button"
              onClick={onCopyDebugReport}
            >
              <ClipboardCopy size={14} />
              复制报告
            </button>
            <button
              className="android-button android-button-danger"
              type="button"
              onClick={onClearDebugReport}
            >
              清除日志
            </button>
          </div>
          {debugReportText ? (
            <pre className="debug-report-view">
              <code>{debugReportText}</code>
            </pre>
          ) : (
            <p className="android-muted">
              还没有调试日志记录。连接设备、选择快照或生成规则后会产生记录。
            </p>
          )}
        </div>

        <div className="android-log-section">
          <div className="android-section-title">
            <h2>AI 请求日志</h2>
            <span>{aiLineCount > 0 ? `${aiLineCount} 条` : "无数据"}</span>
          </div>
          <p className="android-log-desc">
            只记录 AI 请求 / 响应详情：消息条数、token 估算、多模态回退、超时、错误码。最多 80 条，给排查 AI 调用用。
          </p>
          <div className="android-manager-actions">
            <button
              className="android-button android-button-primary"
              disabled={aiLineCount === 0}
              type="button"
              onClick={onCopyAiLogs}
            >
              <ClipboardCopy size={14} />
              复制
            </button>
            <button
              className="android-button android-button-danger"
              type="button"
              onClick={onClearAiLogs}
            >
              清空
            </button>
          </div>
          {aiLineCount > 0 ? (
            <pre className="debug-report-view">
              <code>{aiLogText}</code>
            </pre>
          ) : (
            <p className="android-muted">
              还没有 AI 请求日志。在工作区配好 AI 模型后，生成 AI 规则会产生记录。
            </p>
          )}
        </div>
      </div>
    </section>
  );
}

function AndroidTestPage({
  aiSessions,
  embedded = false,
  importingItemIds,
  items,
  loading,
  syncError,
  testSubscription,
  onClearFinished,
  onClose,
  onDelete,
  onEnd,
  onEndAll,
  onImport,
  onMark,
  onRestart,
  onRetrySync,
  onFeedback,
}: {
  aiSessions: InlineAiSession[];
  embedded?: boolean;
  importingItemIds: Set<string>;
  items: InlineRuleTestItem[];
  loading: boolean;
  syncError: string | null;
  testSubscription: TestSubscriptionDraft;
  onClearFinished: () => void;
  onClose: () => void;
  onDelete: (itemId: string) => void;
  onEnd: (itemId: string) => void;
  onEndAll: () => void;
  onImport: (item: InlineRuleTestItem) => void;
  onMark: (
    itemId: string,
    status: Exclude<InlineTestStatus, "idle" | "testing">,
  ) => void;
  onRestart: (itemId: string) => void;
  onRetrySync: () => void;
  onFeedback: (item: InlineRuleTestItem) => void;
}) {
  const sessionMap = useMemo(
    () => new Map(aiSessions.map((session) => [session.id, session])),
    [aiSessions],
  );
  const activeItems = items.filter((item) => item.status === "testing");
  const finishedCount = items.length - activeItems.length;
  const importableCount = items.filter(
    (item) => item.canImport && !isInlineItemImported(testSubscription, item),
  ).length;
  const hasSwipeRule = items.some((item) =>
    item.app.groups.some((group) =>
      Boolean(group.action === "swipe" || group.swipeArg) ||
      group.rules.some(
        (rule) =>
          (rule.action ?? group.action) === "swipe" ||
          Boolean(rule.swipeArg ?? group.swipeArg),
      ),
    ),
  );

  return (
    <section
      aria-label="当前测试"
      aria-modal={embedded ? undefined : "true"}
      className={embedded ? "gkd-tests-embedded" : "android-manager-page"}
      role={embedded ? undefined : "dialog"}
    >
      <div className={embedded ? "gkd-tests-embedded-head" : "android-manager-head"}>
        <div>
          <h2>当前测试</h2>
          <span>
            正在测试 {activeItems.length} 条 / 已完成 {finishedCount} 条 / 可导入 {importableCount} 条
          </span>
        </div>
        {!embedded && (
          <button
            aria-label="关闭当前测试"
            className="android-icon-button"
            type="button"
            onClick={onClose}
          >
            ×
          </button>
        )}
      </div>
      <div className="android-manager-body android-test-manager-body">
        {hasSwipeRule && (
          <p className="gkd-swipe-hint">{GKD_SWIPE_TRAJECTORY_HINT}</p>
        )}
        {syncError && (
          <div className="android-ai-warning inline-test-sync-error" role="alert">
            <span>{syncError}</span>
            <button
              className="android-button android-button-primary"
              disabled={loading}
              type="button"
              onClick={onRetrySync}
            >
              <RefreshCw size={14} />
              重试同步 GKD
            </button>
          </div>
        )}
        {items.length > 0 && (
          <div className="android-manager-actions">
            <button
              className="android-button"
              disabled={loading || activeItems.length === 0}
              type="button"
              onClick={onEndAll}
            >
              全部结束测试 ({activeItems.length})
            </button>
            <button
              className="android-button android-button-danger"
              disabled={loading || finishedCount === 0}
              type="button"
              onClick={onClearFinished}
            >
              清理已完成/无效 ({finishedCount})
            </button>
          </div>
        )}
        {items.length > 0 ? (
          <div className="inline-test-list manager">
          {items.map((item) => {
            const context = formatCompactContext(item);
            const session = item.aiSessionId ? sessionMap.get(item.aiSessionId) : undefined;
            const roundNumber = item.generation ?? session?.generation;
            const isOutdatedRound = Boolean(
              session &&
                item.generation !== undefined &&
                session.generation > item.generation,
            );
            const imported = isInlineItemImported(testSubscription, item);
            const isImporting = importingItemIds.has(item.id);
            const selectors = item.app.groups.flatMap((group) =>
              group.rules.flatMap((rule) => rulePrimarySelectorsForCheck(rule)),
            );
            const sourceBadge =
              item.source === "ai-candidate"
                ? `${session?.source === "external" ? "外部 AI" : "内置 AI"}${
                    roundNumber && roundNumber > 0 ? ` · 第 ${roundNumber} 轮` : ""
                  }`
                : item.mode === "flow"
                  ? "多步流程"
                  : `本地候选${item.selectorIndex !== undefined ? ` #${item.selectorIndex}` : ""}`;

            return (
              <div
                key={item.id}
                className={[
                  "inline-test-item",
                  "manager",
                  isOutdatedRound ? "inline-test-item-outdated" : "",
                ]
                  .filter(Boolean)
                  .join(" ")}
              >
                <span className="android-session-row-thumb">
                  {item.thumbnailUrl ? (
                    <img alt="" src={item.thumbnailUrl} />
                  ) : (
                    <ListChecks size={17} />
                  )}
                </span>
                <span className="inline-test-main">
                  <span className="inline-test-title-row">
                    <strong>{context.appName}</strong>
                    <span className="status-badge neutral">{sourceBadge}</span>
                    {isOutdatedRound && (
                      <span className="status-badge medium">旧轮次</span>
                    )}
                    {syncError && item.status === "testing" && (
                      <span className="status-badge high">待同步 GKD</span>
                    )}
                    {imported && (
                      <span className="status-badge success">已导入</span>
                    )}
                  </span>
                  <small>
                    {item.title} · {context.nodeLabel}
                    {item.summary ? ` · ${item.summary}` : ""}
                  </small>
                  {selectors[0] && (
                    <code className="inline-test-selector-preview">
                      {selectors[0]}
                    </code>
                  )}
                </span>
                <span className={`inline-test-status status-${item.status}`}>
                  {inlineStatusLabel(item.status)}
                </span>
                <div className="inline-test-actions">
                  {item.status === "testing" ? (
                    <>
                      <button
                        className="primary"
                        disabled={loading}
                        type="button"
                        onClick={() => onMark(item.id, "valid")}
                      >
                        有效
                      </button>
                      <button
                        disabled={loading}
                        type="button"
                        onClick={() => onMark(item.id, "invalid")}
                      >
                        无效
                      </button>
                      <button
                        disabled={loading}
                        type="button"
                        onClick={() => onEnd(item.id)}
                      >
                        结束测试
                      </button>
                    </>
                  ) : (
                    <>
                      <button
                        disabled={loading}
                        type="button"
                        onClick={() => onRestart(item.id)}
                      >
                        重新测试
                      </button>
                      {item.status !== "valid" && (
                        <button
                          disabled={loading}
                          type="button"
                          onClick={() => onMark(item.id, "valid")}
                        >
                          标为有效
                        </button>
                      )}
                      {item.status !== "invalid" && item.status !== "mistouch" && (
                        <button
                          disabled={loading}
                          type="button"
                          onClick={() => onMark(item.id, "invalid")}
                        >
                          标为无效
                        </button>
                      )}
                      <button
                        disabled={!item.canImport || imported || isImporting || loading || Boolean(syncError)}
                        title={
                          syncError
                            ? "测试状态尚未同步到 GKD，请先点击上方重试同步 GKD"
                            : undefined
                        }
                        type="button"
                        onClick={() => onImport(item)}
                      >
                        {imported ? "已导入" : isImporting ? "导入中…" : "导入"}
                      </button>
                    </>
                  )}
                  <button
                    disabled={loading}
                    type="button"
                    onClick={() => onFeedback(item)}
                  >
                    反馈
                  </button>
                  <button
                    className="danger"
                    disabled={loading}
                    type="button"
                    onClick={() => onDelete(item.id)}
                  >
                    删除
                  </button>
                </div>
              </div>
            );
          })}
          </div>
        ) : (
          <div className="android-empty gkd-tests-empty">
            <ListChecks size={22} strokeWidth={1.6} />
            <strong>暂无测试记录</strong>
            <span>在规则库或工作区将规则加入测试后，可在此标记有效/无效并导入到 GKD</span>
          </div>
        )}
      </div>
    </section>
  );
}

function AndroidWorkspaceTabs({
  activeTab,
  flowMode,
  onChange,
}: {
  activeTab: AndroidWorkspaceTab;
  flowMode: boolean;
  onChange: (tab: AndroidWorkspaceTab) => void;
}) {
  const tabs: Array<{
    id: AndroidWorkspaceTab;
    label: string;
    Icon: typeof SlidersHorizontal;
  }> = [
    { id: "scene" as const, label: "场景", Icon: SlidersHorizontal },
    { id: "candidates" as const, label: "候选", Icon: Layers },
    { id: "prompt" as const, label: "Prompt", Icon: FileText },
    ...(flowMode
      ? [{ id: "steps" as const, label: "步骤", Icon: ListOrdered }]
      : []),
    { id: "ai" as const, label: "AI", Icon: Sparkles },
  ];

  return (
    <nav className="android-workspace-tabs" aria-label="工作区标签">
      {tabs.map(({ id, label, Icon }) => (
        <button
          key={id}
          aria-pressed={activeTab === id}
          className={activeTab === id ? "android-tab-active" : ""}
          type="button"
          onClick={() => onChange(id)}
        >
          <Icon aria-hidden="true" size={16} />
          <span>{label}</span>
        </button>
      ))}
    </nav>
  );
}

function openSupportLink(event: MouseEvent<HTMLAnchorElement>): void {
  if (window.GkdAndroidBridge?.openExternalUrl) {
    event.preventDefault();
    window.GkdAndroidBridge.openExternalUrl(event.currentTarget.href);
  }
}

function AndroidFlowStepRail({
  steps,
  activeStepId,
  onSelectStep,
  onAddCurrentStep,
  onReorderStep,
}: {
  steps: FlowRuleStep[];
  activeStepId: string | null;
  onSelectStep: (stepId: string) => void;
  onAddCurrentStep: () => void;
  onReorderStep: (sourceStepId: string, targetStepId: string) => void;
}) {
  const [draggingStepId, setDraggingStepId] = useState<string | null>(null);
  const sensors = useSensors(
    useSensor(TouchSensor, {
      activationConstraint: {
        delay: 650,
        tolerance: 14,
      },
    }),
    useSensor(MouseSensor, {
      activationConstraint: {
        distance: 6,
      },
    }),
  );
  const stepIds = steps.map((step) => step.id);
  const draggingStepIndex = steps.findIndex((step) => step.id === draggingStepId);
  const draggingStep =
    draggingStepIndex >= 0 ? steps[draggingStepIndex] ?? null : null;

  function handleDragStart(event: DragStartEvent): void {
    setDraggingStepId(String(event.active.id));
  }

  function handleDragOver(event: DragOverEvent): void {
    const sourceStepId = String(event.active.id);
    const targetStepId = event.over?.id ? String(event.over.id) : null;
    if (!targetStepId || sourceStepId === targetStepId) return;
    onReorderStep(sourceStepId, targetStepId);
  }

  function handleDragEnd(event: DragEndEvent): void {
    void event;
    setDraggingStepId(null);
  }

  function releaseDragState(): void {
    setDraggingStepId(null);
  }

  useEffect(() => {
    if (!draggingStepId) return;

    const release = () => releaseDragState();
    const releaseTimer = window.setTimeout(release, 8000);
    window.addEventListener("pointerup", release);
    window.addEventListener("touchend", release);
    window.addEventListener("touchcancel", release);
    window.addEventListener("blur", release);
    document.addEventListener("visibilitychange", release);
    return () => {
      window.clearTimeout(releaseTimer);
      window.removeEventListener("pointerup", release);
      window.removeEventListener("touchend", release);
      window.removeEventListener("touchcancel", release);
      window.removeEventListener("blur", release);
      document.removeEventListener("visibilitychange", release);
    };
  }, [draggingStepId]);

  useEffect(() => {
    if (draggingStepId && !steps.some((step) => step.id === draggingStepId)) {
      setDraggingStepId(null);
    }
  }, [draggingStepId, steps]);

  const hasSwipeThenClick = steps.some((step, index) => {
    const next = steps[index + 1];
    return Boolean(
      next &&
        step.ruleSettings.action === "swipe" &&
        next.ruleSettings.action !== "swipe",
    );
  });

  return (
    <section className="android-flow-rail" aria-label="流程步骤">
      <DndContext
        collisionDetection={closestCenter}
        modifiers={[restrictDragToHorizontalAxis]}
        sensors={sensors}
        onDragCancel={releaseDragState}
        onDragEnd={handleDragEnd}
        onDragOver={handleDragOver}
        onDragStart={handleDragStart}
      >
        <SortableContext items={stepIds} strategy={horizontalListSortingStrategy}>
          <div className="android-flow-rail-body">
            <div className="android-flow-rail-scroll">
              {steps.map((step, index) => (
                <AndroidSortableFlowChip
                  key={step.id}
                  dragging={step.id === draggingStepId}
                  index={index}
                  selected={step.id === activeStepId}
                  step={step}
                  onSelect={onSelectStep}
                />
              ))}
            </div>
            <button
              aria-label="添加当前快照为步骤"
              className="android-flow-chip android-flow-chip-add"
              type="button"
              onClick={onAddCurrentStep}
            >
              <Plus size={16} />
            </button>
          </div>
        </SortableContext>
        <DragOverlay
          className="android-drag-overlay"
          dropAnimation={null}
          modifiers={[restrictDragToHorizontalAxis]}
        >
          {draggingStep ? (
            <FlowStepChipContent
              className="android-flow-chip android-flow-chip-dragging"
              index={draggingStepIndex}
              step={draggingStep}
            />
          ) : null}
        </DragOverlay>
      </DndContext>
      {hasSwipeThenClick && (
        <p className="gkd-flow-delay-hint">
          前一步为滑动动作，若动画切换较慢建议给后一步设置适当 actionDelay
        </p>
      )}
    </section>
  );
}

function AndroidSortableFlowChip({
  step,
  index,
  selected,
  dragging,
  onSelect,
}: {
  step: FlowRuleStep;
  index: number;
  selected: boolean;
  dragging: boolean;
  onSelect: (stepId: string) => void;
}) {
    const {
      attributes,
      listeners,
      setNodeRef,
    transform,
    transition,
    isDragging,
  } = useSortable({
    id: step.id,
    transition: {
      duration: 170,
      easing: "cubic-bezier(0.16, 1, 0.3, 1)",
    },
  });
  const style = {
    transform: CSS.Transform.toString(transform),
    transition,
  };

  return (
    <FlowStepChipContent
      ref={setNodeRef}
      className={[
        "android-flow-chip",
        selected ? "android-flow-chip-active" : "",
        isDragging || dragging ? "android-flow-chip-source-dragging" : "",
      ]
        .filter(Boolean)
        .join(" ")}
      index={index}
      dragAttributes={attributes}
      dragListeners={listeners}
      step={step}
      style={style}
      onClick={() => onSelect(step.id)}
    />
  );
}

const FlowStepChipContent = forwardRef<
  HTMLButtonElement,
  ButtonHTMLAttributes<HTMLButtonElement> & {
    step: FlowRuleStep;
    index: number;
    dragAttributes?: DraggableAttributes;
    dragListeners?: DraggableSyntheticListeners;
  }
>(function FlowStepChipContent(
  { step, index, className, dragAttributes, dragListeners, ...props },
  ref,
) {
  const actionBadge = formatFlowStepActionBadge(step);
  return (
    <button
      ref={ref}
      className={className}
      type="button"
      {...dragAttributes}
      {...dragListeners}
      {...props}
    >
      <strong className="android-flow-chip-handle">
        {index + 1}
      </strong>
      <span>{flowStepDisplayTitle(step, index)}</span>
      <span
        className={`gkd-action-badge${
          actionBadge.isSwipe ? " is-swipe" : ""
        }`}
      >
        {actionBadge.label}
      </span>
      {step.preKeys && step.preKeys.length > 0 && (
        <span className="status-badge neutral">{step.preKeys.length}前</span>
      )}
      {step.selectedCandidate ? (
        <>
          <span className="status-badge success">已选</span>
          <em>{step.selectedCandidate.risk.finalScore}</em>
        </>
      ) : (
        <span className="status-badge muted">待选</span>
      )}
    </button>
  );
});

const restrictDragToHorizontalAxis: Modifier = ({ transform }) => ({
  ...transform,
  y: 0,
});

function AndroidFlowCanvasNav({
  activeSnapshotIndex,
  snapshotCount,
  onPrevious,
  onNext,
}: {
  activeSnapshotIndex: number;
  snapshotCount: number;
  onPrevious: () => void;
  onNext: () => void;
}) {
  const index = activeSnapshotIndex >= 0 ? activeSnapshotIndex : 0;

  return (
    <div className="android-flow-canvas-nav" aria-label="流程快照切换">
      <button
        aria-label="上一张快照"
        disabled={snapshotCount <= 1 || activeSnapshotIndex <= 0}
        type="button"
        onClick={onPrevious}
      >
        <ChevronLeft size={18} />
      </button>
      <span>
        {snapshotCount > 0 ? `${index + 1}/${snapshotCount}` : "0/0"}
      </span>
      <button
        aria-label="下一张快照"
        disabled={
          snapshotCount <= 1 ||
          activeSnapshotIndex < 0 ||
          activeSnapshotIndex >= snapshotCount - 1
        }
        type="button"
        onClick={onNext}
      >
        <ChevronRight size={18} />
      </button>
    </div>
  );
}

function flowStepDisplayTitle(step: FlowRuleStep, index: number): string {
  return step.title.trim() || `步骤 ${index + 1}`;
}

function FlowProgress({ steps }: { steps: FlowRuleStep[] }) {
  if (steps.length === 0) return null;
  const doneCount = steps.filter((step) => step.selectedCandidate).length;
  const missing = steps
    .map((step, index) => (step.selectedCandidate ? null : index + 1))
    .filter((index): index is number => index !== null);
  return (
    <div className="android-flow-progress">
      <span>
        完成 {doneCount} / {steps.length} 步
      </span>
      {missing.length > 0 && (
        <span className="android-flow-progress-missing">
          未选候选:步骤 {missing.join("、")} 将被跳过
        </span>
      )}
    </div>
  );
}

function FlowStepPreKeysEditor({
  steps,
  activeStep,
  activeStepIndex,
  onUpdateStep,
}: {
  steps: FlowRuleStep[];
  activeStep: FlowRuleStep;
  activeStepIndex: number;
  onUpdateStep: (stepId: string, patch: Partial<FlowRuleStep>) => void;
}) {
  const currentPreKeys = activeStep.preKeys ?? null;
  return (
    <div className="android-flow-editor-prekeys">
      <div className="android-flow-editor-prekeys-label">
        <strong>前置步骤(默认依赖前面所有步)</strong>
        <span>勾选哪些步触发后本步才会跑。不勾 = 默认线性全串。</span>
      </div>
      <div className="android-flow-editor-prekeys-list">
        {steps.slice(0, activeStepIndex).map((other, idx) => {
          const otherKey = idx + 1;
          const checked = currentPreKeys?.includes(otherKey) ?? false;
          return (
            <label key={other.id} className="android-flow-editor-prekeys-row">
              <input
                type="checkbox"
                checked={checked}
                onChange={(event) => {
                  const existing = activeStep.preKeys
                    ? [...activeStep.preKeys]
                    : steps
                        .slice(0, activeStepIndex)
                        .map((_, previousIndex) => previousIndex + 1);
                  const next = event.target.checked
                    ? Array.from(new Set([...existing, otherKey])).sort(
                        (a, b) => a - b,
                      )
                    : existing.filter((key) => key !== otherKey);
                  onUpdateStep(activeStep.id, { preKeys: next });
                }}
              />
              <span>
                {otherKey}. {flowStepDisplayTitle(other, idx)}
              </span>
            </label>
          );
        })}
      </div>
      <button
        className="android-button"
        type="button"
        onClick={() => onUpdateStep(activeStep.id, { preKeys: undefined })}
      >
        恢复默认(线性全串)
      </button>
    </div>
  );
}

function AndroidScenePanel({
  scenarioId,
  customScenarios,
  customScenarioEditorOpen,
  ruleSettings,
  actionMode,
  copied,
  customScenarioName,
  customScenarioText,
  onScenarioChange,
  onCopyScenePrompt,
  onCustomScenarioNameChange,
  onCustomScenarioTextChange,
  onImportCustomScenario,
  onDeleteCustomScenario,
}: {
  scenarioId: string;
  customScenarios: CustomScenario[];
  customScenarioEditorOpen: boolean;
  ruleSettings: RuleSettings;
  actionMode: "click" | "swipe";
  copied: "scene" | "rule" | "draft" | "flowDraft" | "flowPrompt" | null;
  customScenarioName: string;
  customScenarioText: string;
  onScenarioChange: (scenarioId: string) => void;
  onCopyScenePrompt: () => void;
  onCustomScenarioNameChange: (value: string) => void;
  onCustomScenarioTextChange: (value: string) => void;
  onImportCustomScenario: () => void;
  onDeleteCustomScenario: (scenarioId: string) => void;
}) {
  const modePresets = getRuleSettingsPresetsForMode(actionMode);
  const modeCustomScenarios = customScenarios.filter(
    (scenario) => (scenario.settings.action === "swipe") === (actionMode === "swipe"),
  );
  const selectedCustomScenario = customScenarios.find((item) => item.id === scenarioId);
  const deletedScenarioSelected = !customScenarioEditorOpen && !selectedCustomScenario &&
    !modePresets.some((item) => item.id === scenarioId);

  return (
    <div className="android-tab-content">
      <div className="android-section-title">
        <h2>运行场景</h2>
      </div>
      <select
        aria-label="运行场景"
        className="android-select"
        value={scenarioId}
        onChange={(event) => onScenarioChange(event.target.value)}
      >
        {deletedScenarioSelected && (
          <option value={scenarioId} disabled>原场景已删除（保留当前参数）</option>
        )}
        {modePresets.map((preset) => (
          <option key={preset.id} value={preset.id}>
            {preset.label}
          </option>
        ))}
        {modeCustomScenarios.length > 0 && (
          <optgroup label="自定义场景">
            {modeCustomScenarios.map((scenario) => (
              <option key={scenario.id} value={scenario.id}>
                {scenario.name}
              </option>
            ))}
          </optgroup>
        )}
        <option value={CUSTOM_SCENARIO_OPTION_ID}>添加自定义场景...</option>
      </select>
      {selectedCustomScenario && (
        <button
          className="android-button android-button-danger"
          type="button"
          onClick={() => onDeleteCustomScenario(selectedCustomScenario.id)}
        >
          <Trash2 size={16} />
          删除当前自定义场景
        </button>
      )}
      <RuntimeSummary settings={ruleSettings} />
      {customScenarioEditorOpen && (
        <div className="android-custom-scenario-box">
          <div className="android-section-title">
            <h2>自定义场景</h2>
            <span>复制 prompt 给 AI，粘贴 JSON5 回来后会加入场景列表。</span>
          </div>
          <button
            className="android-button"
            type="button"
            onClick={onCopyScenePrompt}
          >
            {copied === "scene" ? <Check size={16} /> : <ClipboardCopy size={16} />}
            {copied === "scene" ? "已复制场景 prompt" : "复制场景 prompt"}
          </button>
          <input
            className="android-input"
            placeholder="场景名称，可留空使用 AI 返回的 name"
            value={customScenarioName}
            onChange={(event) => onCustomScenarioNameChange(event.target.value)}
          />
          <textarea
            className="android-textarea"
            placeholder="粘贴 AI 返回的 JSON5 场景代码块"
            rows={6}
            value={customScenarioText}
            onChange={(event) => onCustomScenarioTextChange(event.target.value)}
          />
          <button
            className="android-button android-button-primary"
            disabled={!customScenarioText.trim()}
            type="button"
            onClick={onImportCustomScenario}
          >
            <Plus size={16} />
            导入为场景
          </button>
        </div>
      )}
    </div>
  );
}

function AndroidAiSessionManagerPage({
  sessions,
  activeSessionId,
  inlineTesting,
  onClose,
  onNewSession,
  onSelectSession,
  onDeleteSession,
}: {
  sessions: InlineAiSession[];
  activeSessionId: string | null;
  inlineTesting: InlineRuleTestingState;
  onClose: () => void;
  onNewSession: () => void;
  onSelectSession: (sessionId: string) => void;
  onDeleteSession: (sessionId: string) => void;
}) {
  return (
    <section
      aria-label="AI session 管理"
      aria-modal="true"
      className="android-manager-page"
      role="dialog"
    >
      <div className="android-manager-head">
        <div>
          <h2>AI Sessions</h2>
          <span>每个 Session 独立冻结快照选点与多轮反馈，互不干扰</span>
        </div>
        <button
          aria-label="关闭 AI session 管理"
          className="android-icon-button"
          type="button"
          onClick={onClose}
        >
          ×
        </button>
      </div>
      <div className="android-session-page-body">
        <button
          className="android-session-create"
          type="button"
          onClick={onNewSession}
        >
          <Plus size={18} />
          <span>
            <strong>新 session</strong>
            <small>使用当前快照和控件开启全新第 1 轮生成</small>
          </span>
        </button>
        {sessions.length > 0 ? (
          <div className="android-session-list-page">
            {sessions.map((item) => {
              const context = formatCompactContext(item);
              const sessionItems = inlineTesting.items.filter(
                (testItem) => testItem.aiSessionId === item.id,
              );
              const testingCount = sessionItems.filter(
                (testItem) => testItem.status === "testing",
              ).length;
              const validCount = sessionItems.filter(
                (testItem) => testItem.status === "valid",
              ).length;
              const roundLabel =
                item.generation > 0 ? `第 ${item.generation} 轮` : "待生成";
              const sourceLabel = item.source === "external" ? "外部 AI" : "内置 AI";
              const timeLabel = new Date(item.updatedAt).toLocaleTimeString(
                "zh-CN",
                { hour: "2-digit", minute: "2-digit", hour12: false },
              );
              return (
                <div
                  key={item.id}
                  className={[
                    "android-session-row-page",
                    item.id === activeSessionId ? "android-session-row-active" : "",
                  ]
                    .filter(Boolean)
                    .join(" ")}
                >
                  <button
                    className="android-session-row-open"
                    type="button"
                    onClick={() => onSelectSession(item.id)}
                  >
                    <span className="android-session-row-thumb">
                      {item.thumbnailUrl ? (
                        <img alt="" src={item.thumbnailUrl} />
                      ) : (
                        <Bot size={17} />
                      )}
                    </span>
                    <span className="android-session-row-main">
                      <strong>
                        {context.appName} · {sourceLabel} · {roundLabel}
                        {item.id === activeSessionId ? "（当前）" : ""}
                      </strong>
                      <small>
                        {context.nodeLabel} · {item.title || item.contextSummary}
                      </small>
                      <em>
                        {item.candidates.length} 个候选
                        {item.feedbackHistory.length > 0
                          ? ` · 已反馈 ${item.feedbackHistory.length} 次`
                          : ""}
                        {testingCount > 0 ? ` · 测试中 ${testingCount}` : ""}
                        {validCount > 0 ? ` · 有效 ${validCount}` : ""}
                        {` · ${timeLabel}`}
                      </em>
                    </span>
                  </button>
                  <button
                    aria-label={`删除 ${context.appName} ${context.nodeLabel}`}
                    className="android-session-delete"
                    type="button"
                    onClick={() => onDeleteSession(item.id)}
                  >
                    <Trash2 size={15} />
                  </button>
                </div>
              );
            })}
          </div>
        ) : (
          <div className="android-empty">暂无会话</div>
        )}
      </div>
    </section>
  );
}

function AndroidPromptPanel({
  workspaceMode,
  aiPasteText,
  externalAiCandidates,
  externalAiMode,
  externalAiSession,
  importingItemIds,
  inlineTesting,
  snapshot,
  pickResult,
  copied,
  loading,
  message,
  staticFailurePrompt,
  selectedAiCandidateId,
  testSubscription,
  onAddExternalCandidate,
  onCopyRulePrompt,
  onPasteAiTextChange,
  onImportPastedAiResult,
  onCopyFlowPrompt,
  onCopyExternalFeedback,
  onEndCandidateTest,
  onMarkCandidate,
  onImportCandidate,
  onSelectAiCandidate,
  onRestoreSwipeCandidate,
  onDismissStaticFailurePrompt,
  onCopyStaticFailurePrompt,
}: {
  workspaceMode: "single" | "flow";
  aiPasteText: string;
  externalAiCandidates: AiRuleCandidate[];
  externalAiMode: "single" | "flow" | null;
  externalAiSession: InlineAiSession | null;
  importingItemIds: Set<string>;
  inlineTesting: InlineRuleTestingState;
  snapshot: ParsedGkdSnapshot | null;
  pickResult: NodePickResult | null;
  copied: "scene" | "rule" | "draft" | "flowDraft" | "flowPrompt" | null;
  loading: boolean;
  message: string | null;
  staticFailurePrompt?: string | null;
  selectedAiCandidateId: string | null;
  testSubscription: TestSubscriptionDraft;
  onAddExternalCandidate: (candidate: AiRuleCandidate) => void;
  onCopyRulePrompt: () => void;
  onPasteAiTextChange: (value: string) => void;
  onImportPastedAiResult: () => void;
  onCopyFlowPrompt: () => void;
  onCopyExternalFeedback: (feedbacks: AiCandidateFeedback[]) => void;
  onEndCandidateTest: (itemId: string) => void;
  onMarkCandidate: (
    itemId: string,
    status: Exclude<InlineTestStatus, "idle" | "testing">,
  ) => void;
  onImportCandidate: (item: InlineRuleTestItem) => void;
  onSelectAiCandidate: (candidateId: string) => void;
  onRestoreSwipeCandidate?: (candidateId: string) => void;
  onDismissStaticFailurePrompt?: () => void;
  onCopyStaticFailurePrompt?: () => void;
}) {
  const canImportPaste =
    workspaceMode === "flow" ? true : Boolean(snapshot && pickResult);
  return (
    <div className="android-tab-content">
      <div className="android-section-title">
        <h2>外部 AI Prompt</h2>
      </div>
      <div className="android-action-row">
        <button
          className="android-button android-button-primary"
          disabled={workspaceMode === "single" ? !snapshot || !pickResult : false}
          type="button"
          onClick={workspaceMode === "flow" ? onCopyFlowPrompt : onCopyRulePrompt}
        >
          {(workspaceMode === "flow" ? copied === "flowPrompt" : copied === "rule") ? (
            <Check size={16} />
          ) : (
            <ClipboardCopy size={16} />
          )}
          {(workspaceMode === "flow" ? copied === "flowPrompt" : copied === "rule")
            ? "已复制 prompt"
            : "复制求助 prompt"}
        </button>
      </div>
      {message && <p className="android-ai-message">{message}</p>}
      {staticFailurePrompt && onDismissStaticFailurePrompt && onCopyStaticFailurePrompt && (
        <div
          aria-live="assertive"
          className="android-message android-main-toast"
          role="alert"
          style={{ bottom: "80px", maxWidth: "90%" }}
        >
          <span className="android-main-toast-body">
            ⚠️ 候选规则未通过静态验证（0命中或点偏）
          </span>
          <button
            className="android-button android-button-secondary"
            style={{ padding: "4px 8px", fontSize: "12px", marginLeft: "8px" }}
            type="button"
            onClick={onCopyStaticFailurePrompt}
          >
            <Copy size={12} /> 一键复制失败诊断贴回 AI
          </button>
          <button
            aria-label="关闭诊断提示"
            className="android-main-toast-close"
            type="button"
            onClick={onDismissStaticFailurePrompt}
          >
            <X size={16} />
          </button>
        </div>
      )}
      {externalAiCandidates.length > 0 ? (
        <div className="android-ai-candidate-list">
          {externalAiCandidates.map((candidate) => (
            <AndroidAiCandidateCard
              key={`${externalAiSession?.id ?? "ext"}:${externalAiSession?.generation ?? 0}:${candidate.id}`}
              candidate={candidate}
              imported={isAiCandidateImported(testSubscription, candidate)}
              importingItemIds={importingItemIds}
              inlineTesting={inlineTesting}
              isSelected={candidate.id === selectedAiCandidateId}
              session={externalAiSession}
              snapshot={snapshot}
              onAddCandidate={onAddExternalCandidate}
              onEndTest={onEndCandidateTest}
              onImport={onImportCandidate}
              onMarkTest={onMarkCandidate}
              onSelect={onSelectAiCandidate}
              onRestoreSwipeCandidate={onRestoreSwipeCandidate}
            />
          ))}
          <AndroidAiBatchFeedbackPanel
            key={`${externalAiSession?.id ?? "ext"}:${externalAiSession?.generation ?? 0}`}
            actionLabel="复制测试反馈 prompt"
            candidateTestStatuses={Object.fromEntries(
              externalAiCandidates.flatMap((candidate) => {
                if (!externalAiSession) return [];
                const item = findInlineTestItem(
                  inlineTesting,
                  "ai-candidate",
                  externalAiSession.mode,
                  externalAiSession.snapshotId,
                  externalAiSession.controlKey,
                  aiCandidateSourceKey(
                    externalAiSession.id,
                    candidate.id,
                    externalAiSession.generation,
                  ),
                );
                return item ? [[candidate.id, item.status] as const] : [];
              }),
            )}
            candidates={externalAiCandidates}
            flowMode={(externalAiMode ?? workspaceMode) === "flow"}
            generation={externalAiSession?.generation ?? 1}
            loading={loading}
            sessionKey={`${externalAiSession?.id ?? "ext"}:${externalAiSession?.generation ?? 0}`}
            onSubmit={onCopyExternalFeedback}
          />
        </div>
      ) : null}
      <div className="android-ai-paste-box">
        <textarea
          className="android-textarea"
          placeholder="粘贴 AI 返回的规则内容，会自动过滤出真正的 GKD 规则"
          rows={4}
          value={aiPasteText}
          onChange={(event) => onPasteAiTextChange(event.target.value)}
        />
        <button
          className="android-button"
          disabled={!aiPasteText.trim() || !canImportPaste}
          type="button"
          onClick={onImportPastedAiResult}
        >
          <Plus size={16} />
          提取 AI 规则
        </button>
      </div>
    </div>
  );
}

/** 把场景 id 解析为 prompt 用的场景信息：先查内置预设，再查自定义场景。 */
function resolvePromptScenarioInfo(
  scenarioId: string,
  customScenarios: CustomScenario[],
): PromptScenarioInfo | undefined {
  const preset = RULE_SETTINGS_PRESETS.find((item) => item.id === scenarioId);
  if (preset) {
    return { label: preset.label, description: preset.description };
  }
  const custom = customScenarios.find((item) => item.id === scenarioId);
  if (custom) {
    return { label: custom.name, description: custom.description };
  }
  return undefined;
}

function AndroidSnapshotChooser({
  snapshots,
  selectedIds,
  loading,
  openingId,
  openingFlow,
  exportingId,
  names,
  renameDraft,
  renamingId,
  onToggle,
  onRefresh,
  onExport,
  onStartRename,
  onCommitRename,
  onCancelRename,
  onRenameDraftChange,
}: {
  snapshots: DeviceSnapshotSummary[];
  selectedIds: Set<number>;
  loading: boolean;
  openingId: number | null;
  openingFlow: boolean;
  exportingId: number | null;
  names: SnapshotNameMap;
  renameDraft: string;
  renamingId: number | null;
  onToggle: (id: number) => void;
  onRefresh: () => void;
  onExport: (item: DeviceSnapshotSummary) => void;
  onStartRename: (item: DeviceSnapshotSummary) => void;
  onCommitRename: (id: number) => void;
  onCancelRename: () => void;
  onRenameDraftChange: (value: string) => void;
}) {
  const isOpening = openingId !== null || openingFlow;

  return (
    <div className="android-snapshot-chooser">
      <div className="gkd-chooser-head">
        <div className="android-section-title">
          <h2>设备快照</h2>
        </div>
        <button
          className="android-button gkd-refresh-btn"
          disabled={loading}
          type="button"
          onClick={onRefresh}
        >
          <RefreshCw size={14} className={loading ? "spin" : ""} />
          <span>刷新</span>
        </button>
      </div>
      {snapshots.length > 0 ? (
        <div className="android-snapshot-check-list">
          {snapshots.map((item) => {
            const customName = names[String(item.id)] ?? null;
            const label = snapshotOptionLabel(item, customName);
            const checked = selectedIds.has(item.id);
            return (
              <div
                key={item.id}
                className={`android-snapshot-check-row${checked ? " selected" : ""}`}
              >
                {renamingId === item.id ? (
                  <div className="android-snapshot-rename-row">
                    <input
                      autoFocus
                      className="android-input android-snapshot-rename-input"
                      placeholder="快照名称，留空恢复默认"
                      value={renameDraft}
                      onChange={(event) => onRenameDraftChange(event.target.value)}
                      onKeyDown={(event) => {
                        if (event.key === "Enter") onCommitRename(item.id);
                        if (event.key === "Escape") onCancelRename();
                      }}
                    />
                    <button
                      aria-label="保存名称"
                      className="android-icon-button android-snapshot-export-button"
                      type="button"
                      onClick={() => onCommitRename(item.id)}
                    >
                      <Check size={16} />
                    </button>
                    <button
                      aria-label="取消改名"
                      className="android-icon-button android-snapshot-export-button"
                      type="button"
                      onClick={onCancelRename}
                    >
                      <X size={16} />
                    </button>
                  </div>
                ) : (
                  <>
                    <label className="android-snapshot-check-toggle">
                      <input
                        checked={checked}
                        disabled={isOpening}
                        type="checkbox"
                        onChange={() => onToggle(item.id)}
                      />
                      <span>{label}</span>
                    </label>
                    <div className="android-snapshot-row-actions">
                      <button
                        aria-label={`重命名快照：${label}`}
                        className="android-icon-button android-snapshot-export-button"
                        disabled={isOpening || renamingId !== null}
                        title="重命名快照"
                        type="button"
                        onClick={() => onStartRename(item)}
                      >
                        <Pencil size={16} />
                      </button>
                      <button
                        aria-label={`导出快照：${label}`}
                        className="android-icon-button android-snapshot-export-button"
                        disabled={isOpening || exportingId !== null || renamingId !== null}
                        title="导出为 Markdown 文档 + 截图"
                        type="button"
                        onClick={() => onExport(item)}
                      >
                        {exportingId === item.id ? (
                          <Loader2 className="spin" size={16} />
                        ) : (
                          <Download size={16} />
                        )}
                      </button>
                    </div>
                  </>
                )}
              </div>
            );
          })}
        </div>
      ) : (
        <div className="android-empty">暂无快照</div>
      )}
    </div>
  );
}

function AndroidFlowEditor({
  steps,
  activeStep,
  activeStepId,
  customScenarios,
  flowDesc,
  flowDraft,
  flowName,
  flowPreview,
  copied,
  importingItemIds,
  inlineTesting,
  snapshot,
  testSubscription,
  onAddFlowToTestZone,
  onEndFlowTest,
  onMarkFlowTest,
  onImportFlowTest,
  onFlowNameChange,
  onFlowDescChange,
  onSelectStep,
  onUpdateStep,
  onRemoveStep,
  onCopyFlowDraft,
  onStepScenarioChange,
}: {
  steps: FlowRuleStep[];
  activeStep: FlowRuleStep | null;
  activeStepId: string | null;
  customScenarios: CustomScenario[];
  flowDesc: string;
  flowDraft: AppRuleDraft | null;
  flowName: string;
  flowPreview: string;
  copied: "scene" | "rule" | "draft" | "flowDraft" | "flowPrompt" | null;
  importingItemIds: Set<string>;
  inlineTesting: InlineRuleTestingState;
  snapshot: ParsedGkdSnapshot | null;
  testSubscription: TestSubscriptionDraft;
  onAddFlowToTestZone: () => void;
  onEndFlowTest: (itemId: string) => void;
  onMarkFlowTest: (
    itemId: string,
    status: Exclude<InlineTestStatus, "idle" | "testing">,
  ) => void;
  onImportFlowTest: (item: InlineRuleTestItem) => void;
  onFlowNameChange: (value: string) => void;
  onFlowDescChange: (value: string) => void;
  onSelectStep: (stepId: string) => void;
  onUpdateStep: (stepId: string, patch: Partial<FlowRuleStep>) => void;
  onRemoveStep: (stepId: string) => void;
  onCopyFlowDraft: () => void;
  onStepScenarioChange: (stepId: string, scenarioId: string) => void;
}) {
  const activeStepIndex = steps.findIndex((step) => step.id === activeStepId);
  const activeStepTitle =
    activeStep && activeStepIndex >= 0
      ? flowStepDisplayTitle(activeStep, activeStepIndex)
      : "未选择步骤";
  const activeStepIsSwipe = activeStep?.ruleSettings.action === "swipe";
  const stepModePresets = getRuleSettingsPresetsForMode(
    activeStepIsSwipe ? "swipe" : "click",
  );
  const stepCustomScenarios = customScenarios.filter(
    (scenario) =>
      (scenario.settings.action === "swipe") === Boolean(activeStepIsSwipe),
  );
  const flowTestItem = useMemo(() => {
    if (!flowDraft || steps.length === 0) return null;
    const snapshotId = activeStep?.snapshot.id ?? snapshot?.id;
    const controlKey = `flow:${steps.map((step) => step.snapshot.id).join(",")}`;
    const sourceKey = flowDraft.groups
      .flatMap((group) => group.rules.flatMap((rule) => rule.matches))
      .join("\n");
    return findInlineTestItem(
      inlineTesting,
      "offline-selector",
      "flow",
      snapshotId,
      controlKey,
      sourceKey,
    );
  }, [activeStep?.snapshot.id, flowDraft, inlineTesting, snapshot?.id, steps]);
  const flowImported = isInlineItemImported(testSubscription, flowTestItem);
  const flowHasSwipe = steps.some(
    (step) => step.ruleSettings.action === "swipe",
  );

  return (
    <div className="android-flow-card">
      <div className="android-section-title">
        <h2>流程步骤</h2>
        <span>先选步骤，再在对应快照画布里选控件；每步会保存自己的候选 selector。</span>
      </div>
      <div className="android-flow-form">
        <input
          className="android-input"
          placeholder="规则组名称"
          value={flowName}
          onChange={(event) => onFlowNameChange(event.target.value)}
        />
        <input
          className="android-input"
          placeholder="整体说明，例如：点进去再返回"
          value={flowDesc}
          onChange={(event) => onFlowDescChange(event.target.value)}
        />
      </div>
      <FlowProgress steps={steps} />
      <div className="android-flow-step-list">
        {steps.map((step, index) => (
          <button
            key={step.id}
            className={[
              "android-flow-step",
              step.id === activeStepId ? "android-flow-step-active" : "",
              !step.selectedCandidate
                ? "android-flow-step-missing"
                : "",
            ]
              .filter(Boolean)
              .join(" ")}
            type="button"
            onClick={() => onSelectStep(step.id)}
          >
            <span>
              <strong>{index + 1}</strong>
              {flowStepDisplayTitle(step, index)}
              <em>
                {step.selectedCandidate
                  ? `score ${step.selectedCandidate.risk.finalScore}`
                  : "待选"}
              </em>
            </span>
            <small>{step.snapshot.activityId}</small>
            <code>
              {step.selectedCandidate?.rule.matches.join(" && ") ??
                "未选择 selector"}
            </code>
          </button>
        ))}
      </div>
      {activeStep && (
        <div className="android-flow-editor">
          <div className="android-flow-editor-title">
            <span className="status-badge neutral">
              正在编辑：{activeStepTitle}
            </span>
            <button
              className="android-button"
              type="button"
              onClick={() => onRemoveStep(activeStep.id)}
            >
              <Trash2 size={15} />
              删除
            </button>
          </div>
          <input
            className="android-input"
            placeholder="步骤名称，例如：点击红包"
            value={activeStep.title}
            onChange={(event) =>
              onUpdateStep(activeStep.id, { title: event.target.value })
            }
          />
          <textarea
            className="android-textarea"
            placeholder="步骤说明：这一步要做什么、是否需要等待"
            rows={3}
            value={activeStep.note}
            onChange={(event) =>
              onUpdateStep(activeStep.id, { note: event.target.value })
            }
          />
          <select
            aria-label="步骤运行场景"
            className="android-select"
            value={activeStep.scenarioId}
            onChange={(event) =>
              onStepScenarioChange(activeStep.id, event.target.value)
            }
          >
            {!stepModePresets.some((item) => item.id === activeStep.scenarioId) &&
              !stepCustomScenarios.some((item) => item.id === activeStep.scenarioId) && (
                <option value={activeStep.scenarioId} disabled>原场景已删除（保留当前参数）</option>
              )}
            {stepModePresets.map((preset) => (
              <option key={preset.id} value={preset.id}>
                {preset.label}
              </option>
            ))}
            {stepCustomScenarios.length > 0 && (
              <optgroup label="自定义场景">
                {stepCustomScenarios.map((scenario) => (
                  <option key={scenario.id} value={scenario.id}>
                    {scenario.name}
                  </option>
                ))}
              </optgroup>
            )}
          </select>
          <RuntimeSummary settings={activeStep.ruleSettings} />
          {activeStepIndex > 0 && (
            <FlowStepPreKeysEditor
              steps={steps}
              activeStep={activeStep}
              activeStepIndex={activeStepIndex}
              onUpdateStep={onUpdateStep}
            />
          )}
        </div>
      )}
      {flowHasSwipe && (
        <p className="gkd-swipe-hint">{GKD_SWIPE_TRAJECTORY_HINT}</p>
      )}
      <div className="android-action-row">
        <span className={`inline-test-status status-${flowTestItem?.status ?? "idle"}`}>
          {inlineStatusLabel(flowTestItem?.status ?? "idle")}
        </span>
        {flowPreview ? (
          renderInlineCandidateActions({
            item: flowTestItem,
            imported: flowImported,
            importing: Boolean(flowTestItem && importingItemIds.has(flowTestItem.id)),
            feedbackActions: true,
            targetLabel: "测试整个流程",
            onStart: onAddFlowToTestZone,
            onEnd: onEndFlowTest,
            onMark: onMarkFlowTest,
            onImport: onImportFlowTest,
          })
        ) : (
          <button
            className="android-button android-button-primary"
            disabled
            type="button"
          >
            <Plus size={16} />
            测试整个流程
          </button>
        )}
        <button
          className="android-button"
          disabled={!flowPreview}
          type="button"
          onClick={onCopyFlowDraft}
        >
          {copied === "flowDraft" ? <Check size={16} /> : <Copy size={16} />}
          {copied === "flowDraft" ? "已复制规则" : "复制流程规则"}
        </button>
      </div>
      {flowPreview ? (
        <pre className="android-code-preview">
          <code>{flowPreview}</code>
        </pre>
      ) : (
        <p className="android-muted">尚未选择步骤规则</p>
      )}
    </div>
  );
}

function CandidateSummary({
  candidates,
  selectedId,
  testSubscription,
  importingItemIds,
  inlineTesting,
  mode,
  snapshot,
  snapshotId,
  controlKey,
  onSelect,
  onStartTest,
  onBeforeCopyDraft,
  onEndTest,
  onMarkTest,
  onImport,
  onEdit,
}: {
  candidates: SelectorCandidate[];
  selectedId: string | null;
  testSubscription: TestSubscriptionDraft;
  importingItemIds: Set<string>;
  inlineTesting: InlineRuleTestingState;
  mode: "single" | "flow";
  snapshot: ParsedGkdSnapshot | null;
  snapshotId?: number | string;
  controlKey: string;
  onSelect: (candidate: SelectorCandidate) => void;
  onStartTest: (candidate: SelectorCandidate) => void;
  onBeforeCopyDraft?: (app: AppRuleDraft) => boolean;
  onEndTest: (itemId: string) => void;
  onMarkTest: (
    itemId: string,
    status: Exclude<InlineTestStatus, "idle" | "testing">,
  ) => void;
  onImport: (item: InlineRuleTestItem) => void;
  onEdit: (candidate: SelectorCandidate) => void;
}) {
  const [detailCandidateId, setDetailCandidateId] = useState<string | null>(null);
  const [copiedCandidateId, setCopiedCandidateId] = useState<string | null>(null);

  if (candidates.length === 0) {
    return null;
  }

  const hasSwipeCandidate = candidates.some(
    (candidate) =>
      candidate.rule.action === "swipe" ||
      candidate.actionPlan.action === "swipe" ||
      Boolean(candidate.rule.swipeArg ?? candidate.actionPlan.swipeArg),
  );

  return (
    <div className="android-candidate-list">
      {hasSwipeCandidate && (
        <p className="gkd-swipe-hint">{GKD_SWIPE_TRAJECTORY_HINT}</p>
      )}
      {candidates.slice(0, 6).map((candidate, index) => {
        const guidance = getCandidateGuidance(candidate, index);
        const displayIndex = selectorDisplayIndex(candidates, candidate);
        const imported = wasSelectorImported(
          testSubscription,
          candidate.rule.matches,
          {
            action: candidate.rule.action,
            swipeArg: candidate.rule.swipeArg,
            position: candidate.rule.position,
          },
        );
        const candidateApp = snapshot ? createAppRuleDraft(snapshot, candidate,
          selectFallbackCandidates(candidate, candidates)) : null;
        const testItem = findInlineTestItem(
          inlineTesting,
          "offline-selector",
          mode,
          snapshotId,
          controlKey,
          candidateApp ? ruleContentKey(candidateApp) : candidate.rule.matches.join("\n"),
        );

        const showDetails = detailCandidateId === candidate.id;
        const candidateJson5 = snapshot
          ? stringifyRuleDraft(
              createAppRuleDraft(
                snapshot,
                candidate,
                selectFallbackCandidates(candidate, candidates),
              ),
            )
          : "";

        async function copyCandidateJson5(event: MouseEvent<HTMLButtonElement>): Promise<void> {
          event.stopPropagation();
          if (!candidateJson5 || !candidateApp) return;
          if (onBeforeCopyDraft && !onBeforeCopyDraft(candidateApp)) return;
          await copyTextToClipboard(candidateJson5);
          setCopiedCandidateId(candidate.id);
          window.setTimeout(() => {
            setCopiedCandidateId((current) =>
              current === candidate.id ? null : current,
            );
          }, 1300);
        }

        return (
          <div
            key={candidate.id}
            className={`android-candidate-item ${
              candidate.id === selectedId ? "android-candidate-active" : ""
            }`}
            role="button"
            tabIndex={0}
            onClick={() => onSelect(candidate)}
            onKeyDown={(event) => {
              if (event.key !== "Enter" && event.key !== " ") return;
              event.preventDefault();
              onSelect(candidate);
            }}
          >
            <div className="android-candidate-compact">
              <span className="android-candidate-strategy">
                {humanStrategyTitle(candidate.strategyName)}
              </span>
              <span>{snapshot
                ? describeRulePreview(createAppRuleDraft(snapshot, candidate,
                    selectFallbackCandidates(candidate, candidates)), snapshot,
                    candidate.validation).summaries.join(" / ")
                : candidate.title}</span>
              <div className="android-candidate-actions">
                {ARCHIVED_RELEASE_UI.locatorEditor && (
                  <button className="android-candidate-detail" type="button"
                    onClick={(event) => { event.stopPropagation(); onEdit(candidate); }}>
                    修改定位
                  </button>
                )}
                <button
                  className="android-candidate-detail"
                  type="button"
                  onClick={(event) => {
                    event.stopPropagation();
                    setDetailCandidateId((current) =>
                      current === candidate.id ? null : candidate.id,
                    );
                  }}
                >
                  {showDetails ? "收起详情" : "查看详情"}
                </button>
                {renderInlineCandidateActions({
                  item: testItem,
                  imported: imported || Boolean(testItem?.importedAt),
                  importing: Boolean(testItem && importingItemIds.has(testItem.id)),
                  feedbackActions: true,
                  targetLabel: "测试",
                  onStart: () => onStartTest(candidate),
                  onEnd: onEndTest,
                  onImport,
                  onMark: onMarkTest,
                })}
              </div>
            </div>
            {showDetails && (
              <div className="android-candidate-details">
                <span className={`candidate-guidance ${guidance.tone}`}>
                  <strong>{guidance.label}</strong>
                  <span>{guidance.reason}</span>
                </span>
                {imported && <span className="candidate-imported-badge">相同选择器导入过</span>}
                <span className="android-candidate-heading">
                  <span className="candidate-index-badge">#{displayIndex}</span>
                  <span className={`status-badge ${candidate.risk.level}`}>
                    {riskLabel(candidate.risk.level)}
                  </span>
                  <span>{humanStrategyTitle(candidate.strategyName)}</span>
                  <strong>{candidate.risk.finalScore}</strong>
                </span>
                <div className="android-candidate-actions">
                  <span className={`inline-test-status status-${testItem?.status ?? "idle"}`}>
                    {inlineStatusLabel(testItem?.status ?? "idle")}
                  </span>
                  <button
                    className="android-candidate-detail"
                    disabled={!candidateJson5}
                    type="button"
                    onClick={(event) => void copyCandidateJson5(event)}
                  >
                    {copiedCandidateId === candidate.id ? "已复制 JSON5" : "复制 JSON5"}
                  </button>
                </div>
                {sameRegionLabel(candidate) && <span>{sameRegionLabel(candidate)}</span>}
                <span>{humanStrategyDesc(candidate)}</span>
                <small>{formatScoreNote(candidate)}</small>
                <small>{formatCandidateAction(candidate)}</small>
                <CandidateRiskNotes candidate={candidate} />
                {candidateJson5 && (
                  <pre className="android-candidate-json-preview">
                    <code>{candidateJson5}</code>
                  </pre>
                )}
              </div>
            )}
          </div>
        );
      })}
    </div>
  );
}

function sameRegionLabel(candidate: SelectorCandidate): string | null {
  const reason = candidate.debugReasons.find((item) => item.startsWith("同框节点 #"));
  return reason ? `同框候选：${reason.replace("同框节点 ", "")}` : null;
}

function CandidateRiskNotes({ candidate }: { candidate: SelectorCandidate }) {
  const notes = [
    ...candidate.risk.items
      .filter((item) => item.label !== "基础策略")
      .slice(0, 3)
      .map((item) => item.reason),
    ...candidate.riskNotes.slice(0, 2),
  ];

  if (notes.length === 0) return null;

  return (
    <span className="android-candidate-risk-list">
      {notes.map((note) => (
        <em key={note}>{note}</em>
      ))}
    </span>
  );
}

function riskLabel(level: SelectorCandidate["risk"]["level"]): string {
  if (level === "low") return "低风险";
  if (level === "medium") return "中风险";
  return "高风险";
}

function humanStrategyTitle(strategyName: SelectorCandidate["strategyName"]): string {
  const titles: Record<SelectorCandidate["strategyName"], string> = {
    stableResourceSemantic: "稳定资源 + 跳过语义",
    exactVid: "按控件编号识别（vid）",
    exactId: "按完整编号识别（id）",
    exactDesc: "按无障碍说明识别",
    typePlusExactAttr: "按类型 + 属性识别",
    exactTextWithContext: "上下文保护短文本",
    textSkipGuarded: "开屏跳过按钮",
    clickParentDirectChildText: "点击可点父节点",
    clickParentByChildIdVid: "子控件定位父点击",
    simpleSiblingCancelVsCTA: "旁边按钮确认位置",
    simpleContextRelation: "同层提示确认位置",
    ambiguousTargetNarrowing: "多命中自动收窄",
    structuralTargetFallback: "匿名控件结构定位",
    adContainerSkipFallback: "广告容器内跳过兜底",
    clickableAncestorFallback: "可点击父区域兜底",
    visibleNodeFallback: "可见节点兜底",
    negativeActionVariantUnion: "否定动作变体合并",
  };
  return titles[strategyName];
}

function humanStrategyDesc(candidate: SelectorCandidate): string {
  const hitText =
    candidate.validation.hitCount === 1
      ? "当前快照唯一命中"
      : `当前快照命中 ${candidate.validation.hitCount} 个`;
  const suffix: Record<SelectorCandidate["strategyName"], string> = {
    stableResourceSemantic: "优先避开倒计时文本",
    exactVid: "通常比文本更稳定",
    exactId: "适合原生控件",
    exactDesc: "适合关闭图标或无文字按钮",
    typePlusExactAttr: "比裸文本更稳",
    exactTextWithContext: "适合取消、暂不、关闭这类短词",
    textSkipGuarded: "限制尺寸、长度和可见性",
    clickParentDirectChildText: "文字不可点时使用",
    clickParentByChildIdVid: "图标在子层、热区在父层时使用",
    simpleSiblingCancelVsCTA: "避免点到升级、允许等正向按钮",
    simpleContextRelation: "适合简单弹窗结构",
    ambiguousTargetNarrowing: "用唯一祖先或相邻文字排除同名控件",
    structuralTargetFallback: "用 childCount/尺寸/index 区分匿名控件，需复核",
    adContainerSkipFallback: "适合作为 WebView 广告兜底",
    clickableAncestorFallback: "目标无稳定属性时的低分兜底",
    visibleNodeFallback: "避免候选为空，需人工复核",
    negativeActionVariantUnion: "合并同义否定词，跨 App 复用",
  };
  return `${hitText}，${suffix[candidate.strategyName]}`;
}

function formatScoreNote(candidate: SelectorCandidate): string {
  const penalty =
    candidate.risk.penaltyScore < 0 ? ` ${candidate.risk.penaltyScore}` : "";
  const rank =
    candidate.actionPlan.rankAdjustment !== 0
      ? `；执行策略排序 ${
          candidate.actionPlan.rankAdjustment > 0 ? "+" : ""
        }${candidate.actionPlan.rankAdjustment}`
      : "";

  return `评分 = min(100, 基础分和加分 ${candidate.risk.positiveScore})${penalty} = ${candidate.risk.finalScore}${rank}`;
}

function formatCandidateAction(candidate: SelectorCandidate): string {
  const plan = candidate.actionPlan;
  const swipeArg = plan.swipeArg ?? candidate.rule.swipeArg;
  const isSwipe =
    plan.action === "swipe" ||
    candidate.rule.action === "swipe" ||
    Boolean(swipeArg);
  const parts = [
    isSwipe
      ? `滑动（${swipeArg ? formatSwipeSummary(swipeArg) : "缺少轨迹"}）`
      : plan.action
        ? `action=${plan.action}`
        : "",
    plan.actionDelay ? `delay=${plan.actionDelay}` : "",
    plan.actionMaximum ? `max=${plan.actionMaximum}` : "",
    plan.actionCd ? `cd=${plan.actionCd}` : "",
    plan.forcedTime ? `forced=${plan.forcedTime}` : "",
    plan.matchRoot ? "matchRoot" : "",
  ].filter(Boolean);

  return parts.length ? parts.join(" / ") : "默认点击";
}

function RuntimeSummary({ settings }: { settings: RuleSettings }) {
  const swipeResolved =
    settings.action === "swipe"
      ? resolveSwipeDraftToArg(settings.swipeDraft)
      : null;
  return (
    <div className="android-runtime-grid">
      {settings.action === "swipe" && (
        <span>
          {swipeResolved?.ok
            ? `滑动（${formatSwipeSummary(swipeResolved.swipeArg)}）`
            : "滑动（轨迹待修正）"}
        </span>
      )}
      {settings.action === "swipe" &&
        settings.actionDelay !== null &&
        settings.actionDelay !== undefined && (
          <span>delay: {settings.actionDelay}</span>
        )}
      <span>group: {settings.groupName || "-"}</span>
      <span>activity: {settings.activityIds || "留空"}</span>
      <span>matchTime: {settings.matchTime ?? "留空"}</span>
      <span>max: {settings.actionMaximum ?? "留空"}</span>
      <span>cd: {settings.actionCd ?? "留空"}</span>
      <span>reset: {settings.resetMatch || "留空"}</span>
    </div>
  );
}

function reconcileActivity(
  current: RuleSettings,
  previousSnapshot: ParsedGkdSnapshot | null,
  nextSnapshot: ParsedGkdSnapshot,
): RuleSettings {
  if (!previousSnapshot) return current;
  if (current.activityIds.trim() !== previousSnapshot.activityId) return current;
  return {
    ...current,
    activityIds: nextSnapshot.activityId ?? "",
  };
}

/** 取 Activity 路径最后两段用于短展示；桌面/系统界面快照的 activityId 可能为 null。 */
function shortActivity(activityId: string | null | undefined): string {
  return activityId?.split(".").slice(-2).join(".") ?? "未知页面";
}


