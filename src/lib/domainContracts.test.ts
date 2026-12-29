import { describe, expect, it } from "vitest";
import { readFileSync, readdirSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import JSON5 from "json5";
import { normalizeSnapshot } from "./snapshotNormalize";
import { getNodeSelectionOptions, pickExistingNode, pickNodeAtPoint } from "./nodePicker";
import { matchGkdSelectorString } from "./selectorAdapter";
import {
  generateRegionSelectorCandidates,
  reapplyPositionDraftToCandidates,
} from "./regionCandidates";
import { getCandidateGuidance } from "./candidateGuidance";
import { createAppRuleDraft } from "./ruleDraft";
import { validateAppRuleDraft } from "./gkdRuleValidation";
import {
  collectFlowDraftHardErrors,
  collectFlowStepTransitionHints,
  createFlowAppRuleDraft,
  formatFlowStepActionBadge,
  stringifyFlowRuleDraft,
} from "./flowDraft";
import {
  inspectLibraryGroup,
  migrateLegacyGroupCoordsToRules,
} from "./subscriptionLibrary";
import {
  addAppDraftToTestSubscription,
  canMergeGroups,
  createEmptyTestSubscription,
  importedRuleKey,
  markImportedAndClearBuffer,
  wasSelectorImported,
} from "./testSubscription";
import { buildSnapshotExport } from "./snapshotExport";
import {
  parseCustomScenario,
  resolveCustomScenarioSettings,
  type CustomScenario,
} from "./customScenario";
import {
  buildCoordinateEnv,
  collectAppDraftSwipeHardErrors,
  evaluateSwipeGuardrails,
  formatSwipeSummary,
  resolveSwipeDraftToArg,
} from "./swipeGuardrails";
import {
  collectAppDraftPositionHardErrors,
  detectPositionAnchor,
  evaluatePositionGuardrails,
  formatPositionRatio,
  formatPositionSummary,
  pixelToAdaptivePosition,
  reanchorPositionDraft,
  resolvePositionDraft,
  switchPositionDraftAnchor,
} from "./clickPosition";
import type { GkdPositionEvaluation } from "./clickPosition";
import {
  buildPresetSwipeDraft,
  detectSwipeAnchor,
  evaluateGkdCoordinateExpression,
  evaluateGkdSwipeArg,
  validateGkdCoordinateExpression,
} from "./swipeExpression";
import type { GkdCoordinateEnv, GkdSwipeEvaluation } from "./swipeExpression";
import type { ParsedGkdSnapshot, RawGkdSnapshot } from "../types/gkdSnapshot";
import type { FlowRuleStep } from "../types/flowDraft";
import type {
  AppRuleDraft,
  ClickPositionAnchor,
  ClickPositionDraftConfig,
  GkdPosition,
  GkdSwipeArg,
  RuleDraft,
  RuleSettings,
  SwipeDraftConfig,
} from "../types/ruleDraft";
import {
  buildAiThinkingParams,
  detectAiThinkingFamily,
  normalizeAiConfig,
  overrideAiCandidatePosition,
  parseAiCandidates,
  resolveAiMaxTokensField,
  restoreAiCandidatePosition,
  tryRepairJson5,
  type AiMaxTokensField,
  type AiRuleCandidate,
  type AiThinkingLevel,
} from "./aiModel";
import {
  assessAiAutoRepairNeed,
  repairAiCandidate,
  rerankAiCandidates,
  verifyAiCandidates,
  type AiCandidateVerification,
  type AiRuleVerification,
} from "./aiCandidateVerification";
import {
  buildQueryFromSnapshot,
  retrieveOnDeviceFewShot,
} from "./fewShotRetrieval";

type JsonRecord = Record<string, unknown>;

const REPO_ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..", "..");
const FIXTURES_ROOT = join(REPO_ROOT, "contracts", "fixtures");

const OPERATIONS_BY_DIR: Record<string, readonly string[]> = {
  "01-snapshot-normalize": ["snapshot-normalize"],
  "02-node-pick": ["node-pick"],
  "03-selector-validate": ["selector-validate"],
  "04-click-candidates": ["click-candidates"],
  "05-swipe-and-guardrails": [
    "swipe-presets",
    "swipe-expression",
    "swipe-draft-validation",
    "swipe-guardrails",
    "swipe-app-draft",
  ],
  "06-flow-and-export": [
    "flow-assembly",
    "snapshot-markdown-export",
    "custom-scenario-parse",
  ],
  "07-ai-parse-and-verify": [
    "ai-parse-and-repair",
    "ai-verify-and-rerank",
    "ai-thinking-and-fewshot",
  ],
  "08-click-position": [
    "click-position-adaptive",
    "click-position-guardrails",
    "click-position-validation",
    "click-position-local-candidates",
    "click-position-flow-and-library",
    "click-position-ai-verify",
  ],
};

const FORBIDDEN_EXPORTED_DRAFT_KEYS = new Set([
  "schemaVersion",
  "contractVersion",
  "strategyName",
  "plan",
  "actionPlan",
  "validation",
  "risk",
  "riskNotes",
  "debugAdvice",
  "debugReasons",
  "baseScore",
  "rankPenalty",
  "pickedNodeId",
  "snapshotId",
  "clickNodes",
  "supportNodes",
  "candidateCount",
  "topCandidates",
]);

interface FixturePair {
  dir: string;
  stem: string;
  inputPath: string;
  expectedPath: string;
}

function listFixturePairs(): FixturePair[] {
  const dirs = readdirSync(FIXTURES_ROOT, { withFileTypes: true })
    .filter((entry) => entry.isDirectory())
    .map((entry) => entry.name)
    .sort();
  const pairs: FixturePair[] = [];
  for (const dir of dirs) {
    const dirPath = join(FIXTURES_ROOT, dir);
    const inputs = readdirSync(dirPath)
      .filter((name) => name.endsWith(".input.json"))
      .sort();
    for (const file of inputs) {
      pairs.push({
        dir,
        stem: file.slice(0, -".input.json".length),
        inputPath: join(dirPath, file),
        expectedPath: join(dirPath, `${file.slice(0, -".input.json".length)}.expected.json`),
      });
    }
  }
  return pairs;
}

function readJson(path: string): JsonRecord {
  return JSON.parse(readFileSync(path, "utf8")) as JsonRecord;
}

function round6(value: number): number {
  const rounded = Math.round(value * 1_000_000) / 1_000_000;
  return Object.is(rounded, -0) ? 0 : rounded;
}

function sortedIds(ids: readonly number[]): number[] {
  return [...ids].sort((a, b) => a - b);
}

function buildSnapshot(input: JsonRecord) {
  return normalizeSnapshot(
    input.snapshot as RawGkdSnapshot,
    "blob:contracts-fixture",
    "contracts-fixture",
  );
}

function projectSwipeEvaluation(evaluation: GkdSwipeEvaluation): JsonRecord {
  return {
    startX: round6(evaluation.startX),
    startY: round6(evaluation.startY),
    endX: round6(evaluation.endX),
    endY: round6(evaluation.endY),
    startInBounds: evaluation.startInBounds,
    endInBounds: evaluation.endInBounds,
    inBounds: evaluation.inBounds,
    distancePx: round6(evaluation.distancePx),
    direction: evaluation.direction,
    isPressOnly: evaluation.isPressOnly,
  };
}

function collectNullPaths(value: unknown, path: string, out: string[]): void {
  if (Array.isArray(value)) {
    value.forEach((item, index) => collectNullPaths(item, `${path}[${index}]`, out));
    return;
  }
  if (!value || typeof value !== "object") return;
  for (const [key, item] of Object.entries(value as JsonRecord)) {
    if (item === null) {
      out.push(`${path}.${key}`);
    } else {
      collectNullPaths(item, `${path}.${key}`, out);
    }
  }
}

function collectForbiddenKeys(value: unknown, path: string, out: string[]): void {
  if (Array.isArray(value)) {
    value.forEach((item, index) => collectForbiddenKeys(item, `${path}[${index}]`, out));
    return;
  }
  if (!value || typeof value !== "object") return;
  for (const [key, item] of Object.entries(value as JsonRecord)) {
    if (FORBIDDEN_EXPORTED_DRAFT_KEYS.has(key)) {
      out.push(`${path}.${key}`);
    }
    collectForbiddenKeys(item, `${path}.${key}`, out);
  }
}

function runSnapshotNormalize(input: JsonRecord): JsonRecord {
  const raw = input.rawSnapshot as RawGkdSnapshot;
  const sourceName =
    typeof input.sourceName === "string" ? input.sourceName : "contracts-fixture";
  const snapshot = normalizeSnapshot(raw, "blob:contracts-fixture", sourceName);
  const rootNode = snapshot.nodes.find((node) => node.pid < 0);
  const root: JsonRecord = {
    id: snapshot.id,
    appId: snapshot.appId,
    activityId: snapshot.activityId,
    screenWidth: snapshot.screenWidth,
    screenHeight: snapshot.screenHeight,
    isLandscape: snapshot.isLandscape,
    sourceName: snapshot.sourceName,
    rootNodeId: rootNode ? rootNode.id : null,
  };
  if (snapshot.appInfo !== undefined) root.appInfo = snapshot.appInfo;
  if (snapshot.device !== undefined) root.device = snapshot.device;
  if (snapshot.gkdAppInfo !== undefined) root.gkdAppInfo = snapshot.gkdAppInfo;
  return {
    root,
    nodes: snapshot.nodes.map((node) => ({
      id: node.id,
      pid: node.pid,
      idQf: node.idQf,
      textQf: node.textQf,
      children: [...node.children],
      attr: { ...node.attr },
    })),
  };
}

function runNodePick(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const point = input.point as { x: number; y: number };
  const pick = pickNodeAtPoint(snapshot, point);
  if (!pick) {
    return {
      point,
      pickedNodeId: null,
      containingNodeIds: [],
      ancestorIds: [],
      siblingIds: [],
      clickableAncestorId: null,
      nearbyTextNodeIds: [],
      selectionOptions: [],
    };
  }
  return {
    point: { x: pick.point.x, y: pick.point.y },
    pickedNodeId: pick.pickedNode.id,
    containingNodeIds: pick.containingNodes.map((node) => node.id),
    ancestorIds: pick.ancestors.map((node) => node.id),
    siblingIds: pick.siblings.map((node) => node.id),
    clickableAncestorId: pick.clickableAncestor ? pick.clickableAncestor.id : null,
    nearbyTextNodeIds: pick.nearbyTextNodes.map((node) => node.id),
    selectionOptions: getNodeSelectionOptions(snapshot, pick).map((option) => ({
      nodeId: option.node.id,
      role: option.role,
      label: option.label,
      typeLabel: option.typeLabel,
      clickable: option.clickable,
      boundsLabel: option.boundsLabel,
    })),
  };
}

function runSelectorValidate(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const cases = input.cases as Array<{ id: string; selector: string }>;
  return {
    results: cases.map((item) => {
      const result = matchGkdSelectorString(snapshot, item.selector);
      return {
        id: item.id,
        selector: item.selector,
        unparsed: result.unparsed,
        hasUnparsedReason:
          typeof result.unparsedReason === "string" &&
          result.unparsedReason.trim().length > 0,
        canFastQuery: result.canFastQuery === true,
        clickIds: sortedIds(result.clickIds),
        supportIds: sortedIds(result.supportIds),
      };
    }),
  };
}

function runClickCandidates(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const ruleSettings = input.ruleSettings as RuleSettings;
  const point = input.point as { x: number; y: number };
  const pick = pickNodeAtPoint(snapshot, point);
  if (!pick) throw new Error("fixture point did not hit any node");
  const candidates = generateRegionSelectorCandidates({
    snapshot,
    ruleSettings,
    pickResult: pick,
  });
  if (candidates.length === 0) throw new Error("fixture produced no candidates");
  const topCount =
    typeof input.topCandidateCount === "number" ? input.topCandidateCount : 6;
  const topCandidates = candidates.slice(0, topCount).map((candidate, index) => ({
    rank: index + 1,
    strategyName: candidate.strategyName,
    matches: [...candidate.rule.matches],
    riskLevel: candidate.risk.level,
    finalScore: candidate.risk.finalScore,
    rankPenalty: candidate.rankPenalty ?? 0,
    validationStatus: candidate.validation.status ?? "satisfied",
    hitCount: candidate.validation.hitCount,
    clickNodeIds: sortedIds(candidate.validation.clickNodes.map((node) => node.id)),
    supportNodeIds: sortedIds(candidate.validation.supportNodes.map((node) => node.id)),
  }));
  const ruleDraft = createAppRuleDraft(snapshot, candidates[0], candidates);
  return {
    pickedNodeId: pick.pickedNode.id,
    clickableAncestorId: pick.clickableAncestor ? pick.clickableAncestor.id : null,
    candidateCount: candidates.length,
    topCandidates,
    ruleDraft: JSON.parse(JSON.stringify(ruleDraft)) as JsonRecord,
  };
}

function runSwipePresets(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const triggerNodeId =
    typeof input.triggerNodeId === "number" ? input.triggerNodeId : null;
  const triggerNode =
    triggerNodeId === null ? null : (snapshot.nodeById.get(triggerNodeId) ?? null);
  const presets = input.presets as Array<{
    id: string;
    direction: "up" | "down" | "left" | "right";
    anchor: "screen" | "node";
    duration?: number;
  }>;
  return {
    results: presets.map((preset) => {
      const draft = buildPresetSwipeDraft(
        preset.direction,
        preset.anchor,
        preset.duration,
      );
      const resolved = resolveSwipeDraftToArg(draft);
      if (!resolved.ok) throw new Error(`preset ${preset.id} failed to resolve`);
      const anchor = detectSwipeAnchor(resolved.swipeArg);
      const evaluation = evaluateGkdSwipeArg(
        resolved.swipeArg,
        buildCoordinateEnv(snapshot, triggerNode),
      );
      if (!evaluation.ok) throw new Error(`preset ${preset.id} failed evaluation`);
      return {
        id: preset.id,
        draft: JSON.parse(JSON.stringify(draft)) as JsonRecord,
        swipeArg: JSON.parse(JSON.stringify(resolved.swipeArg)) as JsonRecord,
        anchor,
        summary: formatSwipeSummary(resolved.swipeArg, snapshot, triggerNode),
        evaluation: projectSwipeEvaluation(evaluation),
      };
    }),
  };
}

function runSwipeExpression(input: JsonRecord): JsonRecord {
  const env = input.env as GkdCoordinateEnv;
  const cases = input.cases as Array<{ id: string; expression: string }>;
  return {
    results: cases.map((item) => {
      const compiled = validateGkdCoordinateExpression(item.expression);
      if (!compiled.ok) {
        return {
          id: item.id,
          expression: item.expression,
          compileOk: false,
        };
      }
      const evaluated = evaluateGkdCoordinateExpression(item.expression, env);
      if (evaluated.ok) {
        return {
          id: item.id,
          expression: item.expression,
          compileOk: true,
          evalOk: true,
          value: round6(evaluated.value),
        };
      }
      return {
        id: item.id,
        expression: item.expression,
        compileOk: true,
        evalOk: false,
        errorCode: evaluated.code,
      };
    }),
  };
}

function runSwipeDraftValidation(input: JsonRecord): JsonRecord {
  const cases = input.cases as Array<{ id: string; draft: SwipeDraftConfig }>;
  return {
    results: cases.map((item) => {
      const resolved = resolveSwipeDraftToArg(item.draft);
      if (resolved.ok) {
        return {
          id: item.id,
          ok: true,
          swipeArg: JSON.parse(JSON.stringify(resolved.swipeArg)) as JsonRecord,
        };
      }
      const keys = Object.keys(resolved.errors).sort();
      return {
        id: item.id,
        ok: false,
        errorFields: keys,
        errors: Object.fromEntries(keys.map((key) => [key, resolved.errors[key]])),
      };
    }),
  };
}

function runSwipeGuardrails(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const cases = input.cases as Array<{
    id: string;
    triggerNodeId?: number | null;
    swipeArg: GkdSwipeArg;
    rule?: Partial<RuleDraft>;
    group?: Partial<AppRuleDraft["groups"][number]>;
  }>;
  return {
    results: cases.map((item) => {
      const triggerNode =
        typeof item.triggerNodeId === "number"
          ? (snapshot.nodeById.get(item.triggerNodeId) ?? null)
          : null;
      const report = evaluateSwipeGuardrails({
        swipeArg: item.swipeArg,
        snapshot,
        triggerNode,
        rule: item.rule,
        group: item.group,
      });
      return {
        id: item.id,
        anchor: report.anchor,
        evaluation: report.evaluation
          ? projectSwipeEvaluation(report.evaluation)
          : null,
        hardErrors: [...report.hardErrors],
        softWarnings: report.softWarnings.map((warning) => ({
          code: warning.code,
          penalty: warning.penalty,
          label: warning.label,
          reason: warning.reason,
        })),
      };
    }),
  };
}

function runSwipeAppDraft(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const triggerNode =
    typeof input.triggerNodeId === "number"
      ? (snapshot.nodeById.get(input.triggerNodeId) ?? null)
      : null;
  const cases = input.cases as Array<{ id: string; appDraft: AppRuleDraft }>;
  return {
    results: cases.map((item) => {
      const validation = validateAppRuleDraft(item.appDraft, { strict: true });
      const hardErrors = collectAppDraftSwipeHardErrors(
        item.appDraft,
        snapshot,
        triggerNode,
      );
      return {
        id: item.id,
        valid: validation.valid,
        issues: validation.issues.map((issue) => ({
          path: issue.path,
          code: issue.code,
          message: issue.message,
        })),
        hardErrors,
      };
    }),
  };
}

interface FlowFixtureStepInput {
  id: string;
  title: string;
  note?: string;
  delayNote?: string;
  preKeys?: number[];
  scenarioId?: string;
  ruleSettings: RuleSettings;
  point: { x: number; y: number };
  selectedCandidateIndex?: number;
  snapshot: RawGkdSnapshot;
}

function runFlowAssembly(input: JsonRecord): JsonRecord {
  const rawSteps = input.steps as FlowFixtureStepInput[];
  const steps: FlowRuleStep[] = rawSteps.map((step) => {
    const snapshot = normalizeSnapshot(
      step.snapshot,
      "blob:contracts-fixture",
      `contracts-fixture-${step.id}`,
    );
    const pickResult = pickNodeAtPoint(snapshot, step.point);
    if (!pickResult) {
      throw new Error(`flow step ${step.id} point did not hit any node`);
    }
    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: step.ruleSettings,
      pickResult,
    });
    if (candidates.length === 0) {
      throw new Error(`flow step ${step.id} produced no candidates`);
    }
    const selectedIndex = step.selectedCandidateIndex ?? 0;
    const selectedCandidate = candidates[selectedIndex] ?? null;
    if (!selectedCandidate) {
      throw new Error(
        `flow step ${step.id} selectedCandidateIndex ${selectedIndex} out of range (${candidates.length})`,
      );
    }
    return {
      id: step.id,
      title: step.title,
      note: step.note ?? "",
      delayNote: step.delayNote ?? "",
      ...(step.preKeys ? { preKeys: [...step.preKeys] } : {}),
      ruleSettings: step.ruleSettings,
      scenarioId: step.scenarioId ?? "custom",
      snapshot,
      pickResult,
      candidates,
      selectedCandidate,
    };
  });

  const draft = createFlowAppRuleDraft({
    flowName: typeof input.flowName === "string" ? input.flowName : "",
    flowDesc: typeof input.flowDesc === "string" ? input.flowDesc : undefined,
    groupKey: typeof input.groupKey === "number" ? input.groupKey : 0,
    steps,
  });
  if (!draft) throw new Error("flow fixture produced no draft");

  return {
    ruleDraft: JSON.parse(JSON.stringify(draft)) as JsonRecord,
    ruleDraftJson5: stringifyFlowRuleDraft(draft),
  };
}

interface SnapshotMarkdownExportCase {
  id: string;
  nowIso: string;
  customName?: string | null;
  screenshotType?: "image/png" | "image/webp";
  snapshot: RawGkdSnapshot;
}

function runSnapshotMarkdownExport(input: JsonRecord): JsonRecord {
  const cases = input.cases as SnapshotMarkdownExportCase[];
  return {
    results: cases.map((item) => {
      const snapshot = normalizeSnapshot(
        item.snapshot,
        "blob:contracts-fixture",
        `contracts-fixture-${item.id}`,
      );
      const now = new Date(item.nowIso);
      if (Number.isNaN(now.getTime())) {
        throw new Error(`snapshot export case ${item.id} has invalid nowIso`);
      }
      const files = buildSnapshotExport(
        snapshot,
        now,
        item.customName ?? null,
        item.screenshotType ?? "image/png",
      );
      return {
        id: item.id,
        markdownName: files.markdownName,
        screenshotName: files.screenshotName,
        markdownContent: files.markdownContent,
      };
    }),
  };
}

interface CustomScenarioResolveSnapshot {
  id: string;
  activityId: string | null;
}

interface CustomScenarioFixtureCase {
  id: string;
  input: string;
  fallbackName?: string;
  resolveSnapshots?: CustomScenarioResolveSnapshot[];
}

function runCustomScenarioParse(input: JsonRecord): JsonRecord {
  const cases = input.cases as CustomScenarioFixtureCase[];
  return {
    results: cases.map((item) => {
      let scenario: CustomScenario;
      try {
        scenario = parseCustomScenario(
          item.input,
          null,
          typeof item.fallbackName === "string" ? item.fallbackName : "",
        );
      } catch (error) {
        return {
          id: item.id,
          ok: false,
          errorMessage: error instanceof Error ? error.message : String(error),
        };
      }

      const { id: scenarioId, ...scenarioBody } = scenario;
      const resolveSnapshots = Array.isArray(item.resolveSnapshots)
        ? item.resolveSnapshots
        : [];
      return {
        id: item.id,
        ok: true,
        generatedIdMatchesPattern: /^custom-\d+$/.test(scenarioId),
        scenario: JSON.parse(JSON.stringify(scenarioBody)) as JsonRecord,
        resolved: resolveSnapshots.map((resolveItem) => {
          const snapshot =
            resolveItem.activityId === null
              ? null
              : ({
                  activityId: resolveItem.activityId,
                } as unknown as ParsedGkdSnapshot);
          return {
            id: resolveItem.id,
            activityId: resolveItem.activityId,
            settings: JSON.parse(
              JSON.stringify(
                resolveCustomScenarioSettings(scenario, snapshot),
              ),
            ) as JsonRecord,
          };
        }),
      };
    }),
  };
}

interface AiParseFixtureCase {
  id: string;
  source: string;
}

function projectAiCandidate(candidate: AiRuleCandidate): JsonRecord {
  return {
    id: candidate.id,
    title: candidate.title,
    summary: candidate.summary,
    risk: candidate.risk,
    app: JSON.parse(JSON.stringify(candidate.app)) as JsonRecord,
  };
}

function runAiParseAndRepair(input: JsonRecord): JsonRecord {
  const cases = input.cases as AiParseFixtureCase[];
  return {
    results: cases.map((item) => {
      const candidates = parseAiCandidates(item.source);
      return {
        id: item.id,
        repairedSource: tryRepairJson5(item.source),
        candidateCount: candidates.length,
        candidates: candidates.map(projectAiCandidate),
      };
    }),
  };
}

function projectAiRuleVerification(rule: AiRuleVerification): JsonRecord {
  return {
    groupIndex: rule.groupIndex,
    ruleIndex: rule.ruleIndex,
    matches: [...rule.matches],
    ...(rule.anyMatches ? { anyMatches: [...rule.anyMatches] } : {}),
    status: rule.status,
    hitCount: rule.hitCount,
    hitNodeIds: sortedIds(rule.hitNodeIds),
    extraNodeIds: sortedIds(rule.extraNodeIds),
    hitPickedNode: rule.hitPickedNode,
    failureCodes: [...rule.failureCodes],
    diagnostics: [...rule.diagnostics],
  };
}

function projectAiCandidateVerification(
  verification: AiCandidateVerification,
): JsonRecord {
  return {
    candidateId: verification.candidateId,
    title: verification.title,
    status: verification.status,
    allRulesPass: verification.allRulesPass,
    rules: verification.rules.map(projectAiRuleVerification),
    matchedNodeIds: sortedIds(verification.matchedNodeIds),
    extraNodeIds: sortedIds(verification.extraNodeIds),
    hitPickedNode: verification.hitPickedNode,
    failureCodes: [...verification.failureCodes],
    diagnostics: [...verification.diagnostics],
  };
}

interface AiAssessmentFixtureCase {
  id: string;
  candidateIds: string[];
}

function runAiVerifyAndRerank(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const point = input.point as { x: number; y: number };
  const pick = pickNodeAtPoint(snapshot, point);
  if (!pick) throw new Error("fixture point did not hit any node");
  const pickedNode = pick.pickedNode;
  const candidates = input.candidates as AiRuleCandidate[];
  const verifications = verifyAiCandidates(snapshot, candidates, pickedNode);
  const repairs = candidates.map((candidate) => {
    const result = repairAiCandidate(candidate, snapshot, pickedNode);
    return {
      candidateId: candidate.id,
      repaired: result.repaired,
      changes: [...result.changes],
      candidate: projectAiCandidate(result.candidate),
    };
  });
  const candidateById = new Map(
    candidates.map((candidate) => [candidate.id, candidate] as const),
  );
  const assessmentCases = (
    Array.isArray(input.assessmentCases)
      ? input.assessmentCases
      : []
  ) as AiAssessmentFixtureCase[];
  const cases = assessmentCases.map((item) => {
    const subset = item.candidateIds.map((candidateId) => {
      const candidate = candidateById.get(candidateId);
      if (!candidate) {
        throw new Error(`unknown assessment candidate: ${candidateId}`);
      }
      return candidate;
    });
    const reranked = rerankAiCandidates(snapshot, subset, pickedNode);
    const assessment = assessAiAutoRepairNeed(snapshot, reranked, pickedNode);
    return {
      id: item.id,
      reranked: {
        rankedCandidateIds: reranked.rankedCandidates.map(
          (candidate) => candidate.id,
        ),
        bestPassed: reranked.bestPassed,
        repairedCount: reranked.repairedCount,
        verifications: reranked.verifications.map(
          projectAiCandidateVerification,
        ),
      },
      assessment: {
        needsRepair: assessment.needsRepair,
        reasons: [...assessment.reasons],
      },
    };
  });
  return {
    pickedNodeId: pickedNode.id,
    verifications: verifications.map(projectAiCandidateVerification),
    repairs,
    cases,
  };
}

interface AiThinkingModelFixture {
  id: string;
  model: string;
}

interface AiMaxTokensFieldFixture extends AiThinkingModelFixture {
  maxTokensField: string;
}

function resolveFixtureThinkingLevel(label: unknown): AiThinkingLevel {
  if (label === "default" || label === "none") return "none";
  if (
    label === "off" ||
    label === "low" ||
    label === "medium" ||
    label === "high"
  ) {
    return label;
  }
  throw new Error(`unknown thinking level: ${String(label)}`);
}

function resolveFixtureMaxTokensField(value: unknown): AiMaxTokensField {
  if (
    value === "max_tokens" ||
    value === "max_completion_tokens" ||
    value === "auto"
  ) {
    return value;
  }
  throw new Error(`unknown maxTokensField: ${String(value)}`);
}

function runAiThinkingAndFewShot(input: JsonRecord): JsonRecord {
  const thinkingModels = input.thinkingModels as AiThinkingModelFixture[];
  const thinkingLevels = input.thinkingLevels as string[];
  const maxTokensFieldCases = input.maxTokensFieldCases as AiMaxTokensFieldFixture[];

  const snapshot = buildSnapshot(input);
  const point = input.point as { x: number; y: number };
  const pickResult = pickNodeAtPoint(snapshot, point);
  if (!pickResult) throw new Error("fixture point did not hit any node");
  const topK = typeof input.fewShotTopK === "number" ? input.fewShotTopK : 3;
  const hits = retrieveOnDeviceFewShot({ snapshot, pickResult, k: topK });
  const query = buildQueryFromSnapshot(
    snapshot,
    pickResult.pickedNode,
    pickResult.ancestors,
    pickResult.siblings,
  );

  return {
    thinkingModels: thinkingModels.map((item) => ({
      id: item.id,
      model: item.model,
      family: detectAiThinkingFamily(item.model),
      levels: thinkingLevels.map((levelLabel) => ({
        level: levelLabel,
        thinkingParams: buildAiThinkingParams(
          item.model,
          resolveFixtureThinkingLevel(levelLabel),
        ),
      })),
    })),
    maxTokensFields: maxTokensFieldCases.map((item) => {
      const configured = resolveFixtureMaxTokensField(item.maxTokensField);
      const config = normalizeAiConfig({
        model: item.model,
        maxTokensField: configured,
      });
      return {
        id: item.id,
        model: item.model,
        configured,
        resolved: resolveAiMaxTokensField(config),
      };
    }),
    fewShot: {
      pickedNodeId: pickResult.pickedNode.id,
      topK,
      query: {
        targetPath: query.context.targetPath,
        features: [...query.features],
        anchorIds: sortedIds(query.context.anchors.map((anchor) => anchor.id)),
      },
      hits: hits.map((hit) => ({
        recordId: hit.record.id,
        selector: hit.record.selector,
        kind: hit.record.selectorShape.kind,
        score: round6(hit.score),
      })),
    },
  };
}

function projectPositionEvaluation(evaluation: GkdPositionEvaluation): JsonRecord {
  return {
    x: round6(evaluation.x),
    y: round6(evaluation.y),
    inBounds: evaluation.inBounds,
  };
}

function projectSortedErrors(errors: Record<string, string>): {
  errorFields: string[];
  errors: Record<string, string>;
} {
  const keys = Object.keys(errors).sort();
  return {
    errorFields: keys,
    errors: Object.fromEntries(keys.map((key) => [key, errors[key]])),
  };
}

function runClickPositionAdaptive(input: JsonRecord): JsonRecord {
  const formatRatioCases = input.formatRatioCases as Array<{
    id: string;
    ratio: number;
  }>;
  const adaptiveCases = input.adaptiveCases as Array<{
    id: string;
    anchor: "node" | "screen";
    point: { x: number; y: number };
    env: GkdCoordinateEnv;
  }>;
  const detectAnchorCases = input.detectAnchorCases as Array<{
    id: string;
    position: GkdPosition;
  }>;
  const switchAnchorCases = input.switchAnchorCases as Array<{
    id: string;
    draft: ClickPositionDraftConfig;
    nextAnchor: ClickPositionAnchor;
    env: GkdCoordinateEnv;
    fallbackPixel?: { x: number; y: number };
  }>;
  const reanchorCases = input.reanchorCases as Array<{
    id: string;
    draft: ClickPositionDraftConfig;
    oldEnv: GkdCoordinateEnv;
    newEnv: GkdCoordinateEnv;
    fallbackPixel?: { x: number; y: number };
  }>;
  const resolveDraftCases = input.resolveDraftCases as Array<{
    id: string;
    draft: ClickPositionDraftConfig;
  }>;

  return {
    formatRatioResults: formatRatioCases.map((item) => ({
      id: item.id,
      ratio: item.ratio,
      formatted: formatPositionRatio(item.ratio),
    })),
    adaptiveResults: adaptiveCases.map((item) => {
      const res = pixelToAdaptivePosition(item.point, item.anchor, item.env);
      if (res.ok) {
        return {
          id: item.id,
          ok: true,
          anchor: res.anchor,
          position: JSON.parse(JSON.stringify(res.position)) as JsonRecord,
        };
      }
      return {
        id: item.id,
        ok: false,
        ...projectSortedErrors(res.errors),
      };
    }),
    detectAnchorResults: detectAnchorCases.map((item) => ({
      id: item.id,
      anchor: detectPositionAnchor(item.position),
    })),
    switchAnchorResults: switchAnchorCases.map((item) => {
      const res = switchPositionDraftAnchor(
        item.draft,
        item.nextAnchor,
        item.env,
        item.fallbackPixel ?? null,
      );
      if (res.ok) {
        return {
          id: item.id,
          ok: true,
          draft: JSON.parse(JSON.stringify(res.draft)) as JsonRecord,
          pixel: { x: round6(res.pixel.x), y: round6(res.pixel.y) },
        };
      }
      return {
        id: item.id,
        ok: false,
        draft: JSON.parse(JSON.stringify(res.draft)) as JsonRecord,
        ...projectSortedErrors(res.errors),
      };
    }),
    reanchorResults: reanchorCases.map((item) => {
      const res = reanchorPositionDraft(
        item.draft,
        item.oldEnv,
        item.newEnv,
        item.fallbackPixel ?? null,
      );
      if (res.ok) {
        return {
          id: item.id,
          ok: true,
          draft: JSON.parse(JSON.stringify(res.draft)) as JsonRecord,
          pixel: { x: round6(res.pixel.x), y: round6(res.pixel.y) },
        };
      }
      return {
        id: item.id,
        ok: false,
        draft: JSON.parse(JSON.stringify(res.draft)) as JsonRecord,
        ...projectSortedErrors(res.errors),
      };
    }),
    resolveDraftResults: resolveDraftCases.map((item) => {
      const res = resolvePositionDraft(item.draft);
      if (res.ok) {
        return {
          id: item.id,
          ok: true,
          position: JSON.parse(JSON.stringify(res.position)) as JsonRecord,
        };
      }
      return {
        id: item.id,
        ok: false,
        ...projectSortedErrors(res.errors),
      };
    }),
  };
}

function runClickPositionGuardrails(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const guardrailCases = input.guardrailCases as Array<{
    id: string;
    anchorNodeId?: number | null;
    position: GkdPosition;
    rule?: Partial<RuleDraft>;
    group?: Partial<AppRuleDraft["groups"][number]>;
  }>;
  const summaryCases = input.summaryCases as Array<{
    id: string;
    anchorNodeId?: number | null;
    position: GkdPosition;
  }>;

  return {
    guardrailResults: guardrailCases.map((item) => {
      const anchorNode =
        typeof item.anchorNodeId === "number"
          ? (snapshot.nodeById.get(item.anchorNodeId) ?? null)
          : null;
      const report = evaluatePositionGuardrails({
        position: item.position,
        snapshot,
        anchorNode,
        rule: item.rule,
        group: item.group,
      });
      return {
        id: item.id,
        anchor: report.anchor,
        evaluation: report.evaluation
          ? projectPositionEvaluation(report.evaluation)
          : null,
        evaluatedTargetNodeId: report.evaluatedTargetNodeId,
        hardErrors: [...report.hardErrors],
        softWarnings: report.softWarnings.map((warning) => ({
          code: warning.code,
          penalty: warning.penalty,
          label: warning.label,
          reason: warning.reason,
        })),
      };
    }),
    summaryResults: summaryCases.map((item) => {
      const anchorNode =
        typeof item.anchorNodeId === "number"
          ? (snapshot.nodeById.get(item.anchorNodeId) ?? null)
          : null;
      return {
        id: item.id,
        summary: formatPositionSummary(item.position, snapshot, anchorNode),
      };
    }),
  };
}

function runClickPositionValidation(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const anchorNode =
    typeof input.anchorNodeId === "number"
      ? (snapshot.nodeById.get(input.anchorNodeId) ?? null)
      : null;
  const strictCases = input.strictCases as Array<{
    id: string;
    appDraft: AppRuleDraft;
  }>;
  const nonStrictCases = input.nonStrictCases as Array<{
    id: string;
    appDraft: AppRuleDraft;
  }>;

  return {
    strictResults: strictCases.map((item) => {
      const validation = validateAppRuleDraft(item.appDraft, { strict: true });
      const hardErrors = collectAppDraftPositionHardErrors(
        item.appDraft,
        snapshot,
        anchorNode,
      );
      return {
        id: item.id,
        valid: validation.valid,
        issues: validation.issues.map((issue) => ({
          path: issue.path,
          code: issue.code,
          message: issue.message,
        })),
        hardErrors,
      };
    }),
    nonStrictResults: nonStrictCases.map((item) => {
      const validation = validateAppRuleDraft(item.appDraft, { strict: false });
      return {
        id: item.id,
        valid: validation.valid,
        issues: validation.issues.map((issue) => ({
          path: issue.path,
          code: issue.code,
          message: issue.message,
        })),
        warnings: validation.warnings.map((warning) => ({
          path: warning.path,
          code: warning.code,
          message: warning.message,
        })),
      };
    }),
  };
}

function projectOffsetCandidate(
  candidate: ReturnType<typeof generateRegionSelectorCandidates>[number],
  index: number,
): JsonRecord {
  const guidance = getCandidateGuidance(candidate, index);
  return {
    rank: index + 1,
    strategyName: candidate.strategyName,
    matches: [...candidate.rule.matches],
    action: candidate.rule.action ?? null,
    position: candidate.rule.position
      ? (JSON.parse(JSON.stringify(candidate.rule.position)) as JsonRecord)
      : null,
    riskLevel: candidate.risk.level,
    finalScore: candidate.risk.finalScore,
    rankAdjustment: candidate.actionPlan.rankAdjustment,
    rankPenalty: candidate.rankPenalty ?? 0,
    validationStatus: candidate.validation.status ?? "satisfied",
    hitCount: candidate.validation.hitCount,
    clickNodeIds: sortedIds(candidate.validation.clickNodes.map((node) => node.id)),
    supportNodeIds: sortedIds(candidate.validation.supportNodes.map((node) => node.id)),
    riskItems: candidate.risk.items.map((item) => ({
      label: item.label,
      value: item.value,
      reason: item.reason,
    })),
    riskNotes: [...candidate.riskNotes],
    guidance: {
      tone: guidance.tone,
      label: guidance.label,
      reason: guidance.reason,
    },
  };
}

function runClickPositionLocalCandidates(input: JsonRecord): JsonRecord {
  const defaultSnapshot = buildSnapshot(input);
  const candidateCases = input.candidateCases as Array<{
    id: string;
    snapshot?: RawGkdSnapshot;
    anchorNodeId: number;
    topCandidateCount?: number;
    ruleSettings: RuleSettings;
  }>;
  const generatedByCaseId = new Map<
    string,
    {
      snapshot: ParsedGkdSnapshot;
      pick: ReturnType<typeof pickExistingNode>;
      ruleSettings: RuleSettings;
      candidates: ReturnType<typeof generateRegionSelectorCandidates>;
    }
  >();

  const candidateResults = candidateCases.map((item) => {
    const snapshot = item.snapshot
      ? normalizeSnapshot(item.snapshot, "blob://contracts-fixture", "contracts-fixture")
      : defaultSnapshot;
    const anchorNode = snapshot.nodeById.get(item.anchorNodeId);
    if (!anchorNode) {
      throw new Error(`candidate case ${item.id}: missing anchor node #${item.anchorNodeId}`);
    }
    const pick = pickExistingNode(snapshot, anchorNode);
    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: item.ruleSettings,
      pickResult: pick,
    });
    if (candidates.length === 0) {
      throw new Error(`candidate case ${item.id}: produced no candidates`);
    }
    generatedByCaseId.set(item.id, {
      snapshot,
      pick,
      ruleSettings: item.ruleSettings,
      candidates,
    });
    const topCount = item.topCandidateCount ?? 3;
    const ruleDraft = createAppRuleDraft(snapshot, candidates[0], candidates);
    const strictValidation = validateAppRuleDraft(ruleDraft, { strict: true });
    return {
      id: item.id,
      anchorNodeId: item.anchorNodeId,
      candidateCount: candidates.length,
      topCandidates: candidates
        .slice(0, topCount)
        .map((candidate, index) => projectOffsetCandidate(candidate, index)),
      ruleDraft: JSON.parse(JSON.stringify(ruleDraft)) as JsonRecord,
      strictValid: strictValidation.valid,
    };
  });

  const reapplyCases = input.reapplyCases as Array<{
    id: string;
    baseCaseId: string;
    nextPositionDraft: ClickPositionDraftConfig;
  }>;
  const reapplyResults = reapplyCases.map((item) => {
    const base = generatedByCaseId.get(item.baseCaseId);
    if (!base) {
      throw new Error(`reapply case ${item.id}: unknown baseCaseId ${item.baseCaseId}`);
    }
    const nextSettings: RuleSettings = {
      ...base.ruleSettings,
      positionDraft: item.nextPositionDraft,
    };
    const reapplied = reapplyPositionDraftToCandidates({
      candidates: base.candidates,
      snapshot: base.snapshot,
      ruleSettings: nextSettings,
    });
    const fresh = generateRegionSelectorCandidates({
      snapshot: base.snapshot,
      ruleSettings: nextSettings,
      pickResult: base.pick,
    });
    const freshById = new Map(fresh.map((candidate) => [candidate.id, candidate]));
    const matchesFresh =
      reapplied.length === fresh.length &&
      reapplied.every((patched) => {
        const counterpart = freshById.get(patched.id);
        if (!counterpart) return false;
        return (
          JSON.stringify(patched.rule) === JSON.stringify(counterpart.rule) &&
          JSON.stringify(patched.actionPlan) === JSON.stringify(counterpart.actionPlan) &&
          JSON.stringify(patched.risk) === JSON.stringify(counterpart.risk) &&
          JSON.stringify(patched.riskNotes) === JSON.stringify(counterpart.riskNotes)
        );
      });
    const top = reapplied[0];
    return {
      id: item.id,
      matchesFreshRegeneration: matchesFresh,
      topCandidate: projectOffsetCandidate(top, 0),
    };
  });

  const selectionOptionCases = input.selectionOptionCases as Array<{
    id: string;
    point: { x: number; y: number };
  }>;
  const selectionOptionResults = selectionOptionCases.map((item) => {
    const pick = pickNodeAtPoint(defaultSnapshot, item.point);
    if (!pick) throw new Error(`selectionOption case ${item.id}: no hit`);
    return {
      id: item.id,
      pickedNodeId: pick.pickedNode.id,
      defaultOptionNodeIds: getNodeSelectionOptions(defaultSnapshot, pick).map(
        (option) => option.node.id,
      ),
      offsetOptionNodeIds: getNodeSelectionOptions(defaultSnapshot, pick, {
        includeFullscreenContainers: true,
      }).map((option) => option.node.id),
    };
  });

  const customScenarioCases = input.customScenarioCases as Array<{
    id: string;
    fallbackName: string;
    input: string;
    resolveActivityId: string | null;
  }>;
  const customScenarioResults = customScenarioCases.map((item) => {
    const scenario = parseCustomScenario(item.input, null, item.fallbackName);
    const { id: _ignoredId, ...scenarioBody } = scenario;
    const resolveSnap =
      item.resolveActivityId === null
        ? null
        : ({ activityId: item.resolveActivityId } as unknown as ParsedGkdSnapshot);
    return {
      id: item.id,
      scenario: JSON.parse(JSON.stringify(scenarioBody)) as JsonRecord,
      resolvedSettings: JSON.parse(
        JSON.stringify(resolveCustomScenarioSettings(scenario, resolveSnap)),
      ) as JsonRecord,
    };
  });

  return {
    candidateResults,
    reapplyResults,
    selectionOptionResults,
    customScenarioResults,
  };
}

function runClickPositionFlowAndLibrary(input: JsonRecord): JsonRecord {
  const mixedFlow = input.mixedFlow as {
    flowName: string;
    flowDesc?: string;
    groupKey?: number;
    steps: Array<{
      id: string;
      title: string;
      note?: string;
      delayNote?: string;
      preKeys?: number[];
      scenarioId?: string;
      targetNodeId: number;
      ruleSettings: RuleSettings;
      selectedCandidateIndex?: number;
      snapshot: RawGkdSnapshot;
    }>;
  };
  const steps: FlowRuleStep[] = mixedFlow.steps.map((rawStep) => {
    const snapshot = normalizeSnapshot(
      rawStep.snapshot,
      "blob:contracts-fixture",
      `contracts-fixture-${rawStep.id}`,
    );
    const targetNode = snapshot.nodeById.get(rawStep.targetNodeId);
    if (!targetNode) {
      throw new Error(`mixed flow step ${rawStep.id} missing targetNodeId #${rawStep.targetNodeId}`);
    }
    const pickResult = pickExistingNode(snapshot, targetNode);
    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: rawStep.ruleSettings,
      pickResult,
    });
    if (candidates.length === 0) {
      throw new Error(`mixed flow step ${rawStep.id} produced no candidates`);
    }
    const selectedCandidate = candidates[rawStep.selectedCandidateIndex ?? 0] ?? null;
    if (!selectedCandidate) {
      throw new Error(`mixed flow step ${rawStep.id} selectedCandidateIndex out of range`);
    }
    return {
      id: rawStep.id,
      title: rawStep.title,
      note: rawStep.note ?? "",
      delayNote: rawStep.delayNote ?? "",
      ...(rawStep.preKeys ? { preKeys: [...rawStep.preKeys] } : {}),
      ruleSettings: rawStep.ruleSettings,
      scenarioId: rawStep.scenarioId ?? "custom",
      snapshot,
      pickResult,
      candidates,
      selectedCandidate,
    };
  });
  const flowDraft = createFlowAppRuleDraft({
    flowName: mixedFlow.flowName,
    flowDesc: mixedFlow.flowDesc,
    groupKey: mixedFlow.groupKey ?? 0,
    steps,
  });
  if (!flowDraft) throw new Error("mixedFlow fixture produced no draft");
  const flowStrictValidation = validateAppRuleDraft(flowDraft, { strict: true });

  const libraryCases = input.libraryCases as Array<{
    id: string;
    migrate?: boolean;
    rawGroup: JsonRecord;
  }>;
  const libraryResults = libraryCases.map((item) => {
    const inspected = inspectLibraryGroup(item.rawGroup);
    const migratedGroup =
      item.migrate && inspected.group
        ? migrateLegacyGroupCoordsToRules(inspected.group)
        : null;
    const afterMigrateInspected = migratedGroup
      ? inspectLibraryGroup(migratedGroup)
      : null;
    return {
      id: item.id,
      name: inspected.name,
      hasPosition: inspected.hasPosition,
      legacyGroupLevelCoordFields: [...inspected.legacyGroupLevelCoordFields],
      compatibilityWarnings: [...inspected.compatibilityWarnings],
      ...(migratedGroup
        ? {
            migratedGroup: JSON.parse(JSON.stringify(migratedGroup)) as JsonRecord,
            afterMigrate: {
              hasPosition: afterMigrateInspected!.hasPosition,
              legacyGroupLevelCoordFields: [
                ...afterMigrateInspected!.legacyGroupLevelCoordFields,
              ],
              compatibilityWarnings: [...afterMigrateInspected!.compatibilityWarnings],
            },
          }
        : {}),
    };
  });

  const importDedup = input.importDedup as {
    importedAt: number;
    importedApps: AppRuleDraft[];
    queries: Array<{
      id: string;
      matches: string[];
      action?: string;
      swipeArg?: unknown;
      position?: unknown;
    }>;
    mergeCases: Array<{
      id: string;
      existing: AppRuleDraft["groups"][number];
      incoming: AppRuleDraft["groups"][number];
    }>;
  };
  let sub = createEmptyTestSubscription();
  for (const app of importDedup.importedApps) {
    sub = addAppDraftToTestSubscription(sub, app);
  }
  const imported = markImportedAndClearBuffer(sub, importDedup.importedAt);

  return {
    mixedFlow: {
      ruleDraft: JSON.parse(JSON.stringify(flowDraft)) as JsonRecord,
      ruleDraftJson5: stringifyFlowRuleDraft(flowDraft),
      strictValid: flowStrictValidation.valid,
      hardErrors: collectFlowDraftHardErrors(steps, flowDraft),
      stepBadges: steps.map((step) => ({
        stepId: step.id,
        ...formatFlowStepActionBadge(step),
      })),
      transitionHints: collectFlowStepTransitionHints(steps).map((hint) => ({
        stepId: hint.stepId,
        stepIndex: hint.stepIndex,
        previousStepId: hint.previousStepId,
        previousStepIndex: hint.previousStepIndex,
        previousActionKind: hint.previousActionKind,
        currentActionDelay: hint.currentActionDelay,
        recommendedActionDelayMs: hint.recommendedActionDelayMs,
        message: hint.message,
      })),
    },
    libraryResults,
    importDedup: {
      importedSelectors: [...imported.importedSelectors],
      queryResults: importDedup.queries.map((query) => ({
        id: query.id,
        imported: wasSelectorImported(imported, query.matches, {
          action: query.action,
          swipeArg: query.swipeArg,
          position: query.position,
        }),
        ruleKey: importedRuleKey(
          query.matches,
          query.action,
          query.swipeArg,
          query.position,
        ),
      })),
      mergeResults: importDedup.mergeCases.map((mergeCase) => ({
        id: mergeCase.id,
        canMerge: canMergeGroups(mergeCase.existing, mergeCase.incoming),
      })),
    },
  };
}

function runClickPositionAiVerify(input: JsonRecord): JsonRecord {
  const snapshot = buildSnapshot(input);
  const pickedNodeId = Number(input.pickedNodeId);
  const pickedNode = snapshot.nodeById.get(pickedNodeId);
  if (!pickedNode) {
    throw new Error(`ai-position-verify: missing pickedNodeId #${pickedNodeId}`);
  }
  const defaultDesired = input.desiredOffsetPoint as { x: number; y: number };
  const defaultOpts = {
    desiredOffsetPoint: defaultDesired,
    isClickPositionMode: true,
  };
  const candidates = input.candidates as AiRuleCandidate[];
  const verifications = verifyAiCandidates(
    snapshot,
    candidates,
    pickedNode,
    defaultOpts,
  );
  const candidateById = new Map(
    candidates.map((candidate) => [candidate.id, candidate] as const),
  );

  const assessmentCases = input.assessmentCases as Array<{
    id: string;
    candidateIds: string[];
    desiredOffsetPoint?: { x: number; y: number };
  }>;
  const cases = assessmentCases.map((item) => {
    const subset = item.candidateIds.map((candidateId) => {
      const candidate = candidateById.get(candidateId);
      if (!candidate) {
        throw new Error(`unknown ai-position candidate: ${candidateId}`);
      }
      return candidate;
    });
    const opts = {
      desiredOffsetPoint: item.desiredOffsetPoint ?? defaultDesired,
      isClickPositionMode: true,
    };
    const reranked = rerankAiCandidates(snapshot, subset, pickedNode, opts);
    const assessment = assessAiAutoRepairNeed(
      snapshot,
      reranked,
      pickedNode,
      opts,
    );
    return {
      id: item.id,
      reranked: {
        rankedCandidateIds: reranked.rankedCandidates.map((c) => c.id),
        bestPassed: reranked.bestPassed,
        repairedCount: reranked.repairedCount,
        verifications: reranked.verifications.map(projectAiCandidateVerification),
      },
      assessment: {
        needsRepair: assessment.needsRepair,
        reasons: [...assessment.reasons],
      },
    };
  });

  const overrideRestoreCases = input.overrideRestoreCases as Array<{
    id: string;
    candidateId: string;
    overrides: GkdPosition[];
  }>;
  const overrideRestoreResults = overrideRestoreCases.map((item) => {
    const base = candidateById.get(item.candidateId);
    if (!base) {
      throw new Error(`unknown override candidate: ${item.candidateId}`);
    }
    let current = base;
    for (const nextPos of item.overrides) {
      current = overrideAiCandidatePosition(current, nextPos);
    }
    const restored = restoreAiCandidatePosition(current);
    const overriddenRule = current.app.groups[0].rules[0];
    const restoredRule = restored.app.groups[0].rules[0];
    return {
      id: item.id,
      overriddenAction: overriddenRule.action ?? null,
      overriddenPosition: overriddenRule.position
        ? (JSON.parse(JSON.stringify(overriddenRule.position)) as JsonRecord)
        : null,
      originalPosition: current.originalPosition
        ? (JSON.parse(JSON.stringify(current.originalPosition)) as JsonRecord)
        : null,
      overriddenHasSwipeArg: overriddenRule.swipeArg !== undefined,
      overriddenMatches: [...overriddenRule.matches],
      restoredAction: restoredRule.action ?? null,
      restoredPosition: restoredRule.position
        ? (JSON.parse(JSON.stringify(restoredRule.position)) as JsonRecord)
        : null,
      restoredMatches: [...restoredRule.matches],
    };
  });

  const fewShotCase = input.fewShotCase as {
    anchorNodeId: number;
    topK: number;
  };
  const fewShotAnchor = snapshot.nodeById.get(fewShotCase.anchorNodeId);
  if (!fewShotAnchor) {
    throw new Error(`missing fewShot anchor #${fewShotCase.anchorNodeId}`);
  }
  const fewShotPick = pickExistingNode(snapshot, fewShotAnchor);
  const defaultHits = retrieveOnDeviceFewShot({
    snapshot,
    pickResult: fewShotPick,
    k: fewShotCase.topK,
  });
  const positionHits = retrieveOnDeviceFewShot({
    snapshot,
    pickResult: fewShotPick,
    k: fewShotCase.topK,
    includePosition: true,
  });
  const projectHit = (hit: (typeof defaultHits)[number]) => ({
    recordId: hit.record.id,
    selector: hit.record.selector,
    kind: hit.record.selectorShape.kind,
    score: round6(hit.score),
    ...(hit.record.position
      ? {
          action: hit.record.action ?? "clickCenter",
          position: JSON.parse(JSON.stringify(hit.record.position)) as JsonRecord,
        }
      : {}),
  });

  return {
    pickedNodeId,
    verifications: verifications.map(projectAiCandidateVerification),
    cases,
    overrideRestoreResults,
    fewShot: {
      anchorNodeId: fewShotCase.anchorNodeId,
      topK: fewShotCase.topK,
      defaultHasPositionExample: defaultHits.some(
        (hit) => hit.record.selectorShape.kind === "click_position",
      ),
      defaultHits: defaultHits.map(projectHit),
      positionHits: positionHits.map(projectHit),
    },
  };
}

function runFixture(operation: string, input: JsonRecord): JsonRecord {
  switch (operation) {
    case "snapshot-normalize":
      return runSnapshotNormalize(input);
    case "node-pick":
      return runNodePick(input);
    case "selector-validate":
      return runSelectorValidate(input);
    case "click-candidates":
      return runClickCandidates(input);
    case "swipe-presets":
      return runSwipePresets(input);
    case "swipe-expression":
      return runSwipeExpression(input);
    case "swipe-draft-validation":
      return runSwipeDraftValidation(input);
    case "swipe-guardrails":
      return runSwipeGuardrails(input);
    case "swipe-app-draft":
      return runSwipeAppDraft(input);
    case "flow-assembly":
      return runFlowAssembly(input);
    case "snapshot-markdown-export":
      return runSnapshotMarkdownExport(input);
    case "custom-scenario-parse":
      return runCustomScenarioParse(input);
    case "ai-parse-and-repair":
      return runAiParseAndRepair(input);
    case "ai-verify-and-rerank":
      return runAiVerifyAndRerank(input);
    case "ai-thinking-and-fewshot":
      return runAiThinkingAndFewShot(input);
    case "click-position-adaptive":
      return runClickPositionAdaptive(input);
    case "click-position-guardrails":
      return runClickPositionGuardrails(input);
    case "click-position-validation":
      return runClickPositionValidation(input);
    case "click-position-local-candidates":
      return runClickPositionLocalCandidates(input);
    case "click-position-flow-and-library":
      return runClickPositionFlowAndLibrary(input);
    case "click-position-ai-verify":
      return runClickPositionAiVerify(input);
    default:
      throw new Error(`unknown contract operation: ${operation}`);
  }
}

const fixturePairs = listFixturePairs();

describe("contracts/fixtures golden parity", () => {
  for (const pair of fixturePairs) {
    it(`${pair.dir}/${pair.stem}`, () => {
      const input = readJson(pair.inputPath);
      expect(input.schemaVersion).toBe(1);
      const operation = String(input.operation ?? "");
      expect(OPERATIONS_BY_DIR[pair.dir]).toContain(operation);

      const actual = runFixture(operation, input);
      const expected = readJson(pair.expectedPath);
      expect(expected.schemaVersion).toBe(1);
      const jsonActual = JSON.parse(JSON.stringify(actual)) as JsonRecord;
      expect(jsonActual).toStrictEqual(expected.result);

      if (operation === "snapshot-normalize") {
        const root = (expected.result as JsonRecord).root as JsonRecord;
        expect(root).not.toHaveProperty("screenshotUrl");
        expect(JSON.stringify(expected.result)).not.toContain("screenshotUrl");
        expect(JSON.stringify(actual)).not.toContain("blob:");
      }

      if (operation === "node-pick") {
        const result = expected.result as JsonRecord;
        expect(JSON.stringify(result)).not.toContain('"attr"');
        for (const key of [
          "containingNodeIds",
          "ancestorIds",
          "siblingIds",
          "nearbyTextNodeIds",
        ]) {
          const ids = result[key] as unknown[];
          expect(Array.isArray(ids)).toBe(true);
          expect(ids.every((id) => Number.isInteger(id))).toBe(true);
        }
        const options = result.selectionOptions as Array<JsonRecord>;
        expect(options.every((option) => Number.isInteger(option.nodeId))).toBe(true);
      }

      if (operation === "selector-validate") {
        const results = (expected.result as JsonRecord).results as Array<JsonRecord>;
        for (const result of results) {
          expect(typeof result.unparsed).toBe("boolean");
          expect(typeof result.canFastQuery).toBe("boolean");
          expect(result.clickIds).toEqual(
            sortedIds(result.clickIds as number[]),
          );
          expect(result.supportIds).toEqual(
            sortedIds(result.supportIds as number[]),
          );
        }
      }

      if (operation === "click-candidates") {
        const result = expected.result as JsonRecord;
        const draft = result.ruleDraft as AppRuleDraft;
        const nullPaths: string[] = [];
        collectNullPaths(draft, "ruleDraft", nullPaths);
        expect(nullPaths).toEqual([]);
        const forbidden: string[] = [];
        collectForbiddenKeys(draft, "ruleDraft", forbidden);
        expect(forbidden).toEqual([]);
        expect(validateAppRuleDraft(draft, { strict: true }).valid).toBe(true);
        const topCandidates = result.topCandidates as Array<JsonRecord>;
        expect(topCandidates.map((candidate) => candidate.rank)).toEqual(
          topCandidates.map((_, index) => index + 1),
        );
      }

      if (operation === "swipe-draft-validation") {
        const results = (expected.result as JsonRecord).results as Array<JsonRecord>;
        for (const result of results) {
          if (result.ok) {
            const swipeArg = result.swipeArg as JsonRecord;
            const nullPaths: string[] = [];
            collectNullPaths(swipeArg, "swipeArg", nullPaths);
            expect(nullPaths).toEqual([]);
          }
        }
      }

      if (operation === "flow-assembly") {
        const result = expected.result as JsonRecord;
        const draft = result.ruleDraft as AppRuleDraft;
        const nullPaths: string[] = [];
        collectNullPaths(draft, "ruleDraft", nullPaths);
        expect(nullPaths).toEqual([]);
        const forbidden: string[] = [];
        collectForbiddenKeys(draft, "ruleDraft", forbidden);
        expect(forbidden).toEqual([]);
        expect(validateAppRuleDraft(draft, { strict: true }).valid).toBe(true);
        expect(typeof result.ruleDraftJson5).toBe("string");
        expect(JSON5.parse(result.ruleDraftJson5 as string)).toStrictEqual(draft);
      }

      if (operation === "snapshot-markdown-export") {
        const results = (expected.result as JsonRecord).results as Array<JsonRecord>;
        expect(results.length).toBeGreaterThanOrEqual(2);
        for (const result of results) {
          expect(typeof result.markdownName).toBe("string");
          expect(typeof result.screenshotName).toBe("string");
          expect(typeof result.markdownContent).toBe("string");
          expect(String(result.markdownName)).toBe(
            `${String(result.screenshotName).replace(/\.(?:png|webp)$/, "")}.md`,
          );
        }
      }

      if (operation === "custom-scenario-parse") {
        const results = (expected.result as JsonRecord).results as Array<JsonRecord>;
        for (const result of results) {
          if (result.ok) {
            expect(result.generatedIdMatchesPattern).toBe(true);
            expect(result.scenario as JsonRecord).not.toHaveProperty("id");
          } else {
            expect(typeof result.errorMessage).toBe("string");
            expect(String(result.errorMessage).length).toBeGreaterThan(0);
          }
        }
      }

      if (operation === "ai-parse-and-repair") {
        const results = (expected.result as JsonRecord).results as Array<JsonRecord>;
        expect(results.length).toBeGreaterThanOrEqual(4);
        for (const result of results) {
          expect(typeof result.repairedSource).toBe("string");
          const candidates = result.candidates as Array<JsonRecord>;
          expect(result.candidateCount).toBe(candidates.length);
          expect(candidates.length).toBeGreaterThanOrEqual(1);
          for (const candidate of candidates) {
            expect(typeof candidate.id).toBe("string");
            expect(typeof candidate.title).toBe("string");
            expect(typeof candidate.summary).toBe("string");
            expect(candidate.app).toBeTruthy();
            expect(typeof candidate.app).toBe("object");
            const nullPaths: string[] = [];
            collectNullPaths(candidate.app, "app", nullPaths);
            expect(nullPaths).toEqual([]);
          }
        }
      }

      if (operation === "ai-verify-and-rerank") {
        const result = expected.result as JsonRecord;
        expect(Number.isInteger(result.pickedNodeId)).toBe(true);
        const verifications = result.verifications as Array<JsonRecord>;
        expect(verifications.length).toBeGreaterThanOrEqual(5);
        for (const verification of verifications) {
          expect(verification).not.toHaveProperty("hitNodes");
          expect(verification.matchedNodeIds).toEqual(
            sortedIds(verification.matchedNodeIds as number[]),
          );
          expect(verification.extraNodeIds).toEqual(
            sortedIds(verification.extraNodeIds as number[]),
          );
          for (const rule of verification.rules as Array<JsonRecord>) {
            expect(rule).not.toHaveProperty("hitNodes");
            expect(rule.hitNodeIds).toEqual(sortedIds(rule.hitNodeIds as number[]));
            expect(rule.extraNodeIds).toEqual(sortedIds(rule.extraNodeIds as number[]));
          }
        }
        const repairs = result.repairs as Array<JsonRecord>;
        expect(
          repairs.some(
            (item) =>
              item.candidateId === "candidate-fastquery-repair" &&
              item.repaired === true &&
              Array.isArray(item.changes) &&
              (item.changes as string[]).length > 0,
          ),
        ).toBe(true);
        const assessmentCases = result.cases as Array<JsonRecord>;
        expect(
          assessmentCases.some(
            (item) => (item.assessment as JsonRecord).needsRepair === true,
          ),
        ).toBe(true);
        expect(
          assessmentCases.some(
            (item) => (item.assessment as JsonRecord).needsRepair === false,
          ),
        ).toBe(true);
      }

      if (operation === "click-position-local-candidates") {
        const result = expected.result as JsonRecord;
        for (const item of result.candidateResults as Array<JsonRecord>) {
          const draft = item.ruleDraft as AppRuleDraft;
          const nullPaths: string[] = [];
          collectNullPaths(draft, "ruleDraft", nullPaths);
          expect(nullPaths).toEqual([]);
          const forbidden: string[] = [];
          collectForbiddenKeys(draft, "ruleDraft", forbidden);
          expect(forbidden).toEqual([]);
          expect(item.strictValid).toBe(true);
          expect(validateAppRuleDraft(draft, { strict: true }).valid).toBe(true);
        }
        for (const item of result.reapplyResults as Array<JsonRecord>) {
          expect(item.matchesFreshRegeneration).toBe(true);
        }
      }

      if (operation === "click-position-flow-and-library") {
        const result = expected.result as JsonRecord;
        const mixed = result.mixedFlow as JsonRecord;
        const draft = mixed.ruleDraft as AppRuleDraft;
        const nullPaths: string[] = [];
        collectNullPaths(draft, "ruleDraft", nullPaths);
        expect(nullPaths).toEqual([]);
        const forbidden: string[] = [];
        collectForbiddenKeys(draft, "ruleDraft", forbidden);
        expect(forbidden).toEqual([]);
        expect(mixed.strictValid).toBe(true);
        expect(validateAppRuleDraft(draft, { strict: true }).valid).toBe(true);
        expect(JSON5.parse(mixed.ruleDraftJson5 as string)).toStrictEqual(draft);
        expect(mixed.hardErrors).toEqual([]);
      }

      if (operation === "click-position-adaptive") {
        const result = expected.result as JsonRecord;
        for (const item of result.resolveDraftResults as Array<JsonRecord>) {
          if (item.ok) {
            const nullPaths: string[] = [];
            collectNullPaths(item.position, "position", nullPaths);
            expect(nullPaths).toEqual([]);
          }
        }
        for (const item of result.adaptiveResults as Array<JsonRecord>) {
          if (item.ok) {
            const nullPaths: string[] = [];
            collectNullPaths(item.position, "position", nullPaths);
            expect(nullPaths).toEqual([]);
          }
        }
      }

      if (operation === "ai-thinking-and-fewshot") {
        const result = expected.result as JsonRecord;
        const thinkingModels = result.thinkingModels as Array<JsonRecord>;
        expect(new Set(thinkingModels.map((item) => item.family))).toEqual(
          new Set(["openai-reasoning", "gemini", "qwen", "glm", "unknown"]),
        );
        for (const item of thinkingModels) {
          expect(
            (item.levels as Array<JsonRecord>).map((level) => level.level),
          ).toEqual(["default", "off", "low", "medium", "high"]);
        }
        const maxTokensFields = result.maxTokensFields as Array<JsonRecord>;
        expect(maxTokensFields.length).toBeGreaterThanOrEqual(8);
        expect(
          maxTokensFields.some((item) => item.resolved === "max_completion_tokens"),
        ).toBe(true);
        expect(
          maxTokensFields.some((item) => item.resolved === "max_tokens"),
        ).toBe(true);
        const fewShot = result.fewShot as JsonRecord;
        expect(Number.isInteger(fewShot.pickedNodeId)).toBe(true);
        const hits = fewShot.hits as Array<JsonRecord>;
        expect(hits.length).toBe(fewShot.topK);
        expect(hits.every((hit) => typeof hit.recordId === "string")).toBe(true);
        for (const hit of hits) {
          const score = hit.score as number;
          expect(round6(score)).toBe(score);
        }
      }
    });
  }

  it("covers the required Wave 1 contract scenarios", () => {
    const loaded = fixturePairs.map((pair) => ({
      ...pair,
      input: readJson(pair.inputPath),
      expected: readJson(pair.expectedPath),
    }));
    for (const fixture of loaded) {
      expect(fixture.input.schemaVersion).toBe(1);
      expect(fixture.expected.schemaVersion).toBe(1);
    }

    const byDir = (dir: string) => loaded.filter((fixture) => fixture.dir === dir);

    expect(byDir("01-snapshot-normalize").length).toBeGreaterThanOrEqual(2);
    expect(byDir("02-node-pick").length).toBeGreaterThanOrEqual(2);

    const selectorFixtures = byDir("03-selector-validate");
    expect(selectorFixtures.length).toBeGreaterThanOrEqual(1);
    const selectorCases = selectorFixtures.flatMap(
      (fixture) => fixture.input.cases as Array<{ id: string; selector: string }>,
    );
    expect(selectorCases.length).toBeGreaterThanOrEqual(6);
    expect(selectorCases.some((item) => item.selector === '[clickable=true][vid="x"]')).toBe(true);
    expect(selectorCases.some((item) => item.selector.includes("~="))).toBe(true);
    expect(selectorCases.some((item) => item.selector.includes("getChild(-1)"))).toBe(true);
    expect(selectorCases.some((item) => item.selector === "not a selector ???")).toBe(true);
    const selectorResults = selectorFixtures.flatMap(
      (fixture) => (fixture.expected.result as JsonRecord).results as Array<JsonRecord>,
    );
    expect(selectorResults.some((result) => result.canFastQuery === true)).toBe(true);
    expect(selectorResults.some((result) => result.canFastQuery === false)).toBe(true);
    expect(selectorResults.some((result) => result.unparsed === true)).toBe(true);
    expect(
      selectorResults.some(
        (result) =>
          result.unparsed === false &&
          Array.isArray(result.clickIds) &&
          result.clickIds.length === 0,
      ),
    ).toBe(true);
    expect(
      selectorResults.some(
        (result) =>
          Array.isArray(result.supportIds) && result.supportIds.length > 0,
      ),
    ).toBe(true);

    const clickFixtures = byDir("04-click-candidates");
    expect(clickFixtures.length).toBeGreaterThanOrEqual(2);
    for (const fixture of clickFixtures) {
      const result = fixture.expected.result as JsonRecord;
      const draft = result.ruleDraft as AppRuleDraft;
      expect(validateAppRuleDraft(draft, { strict: true }).valid).toBe(true);
      const topCandidates = result.topCandidates as Array<JsonRecord>;
      expect(topCandidates.length).toBeGreaterThanOrEqual(1);
      expect(topCandidates[0].rank).toBe(1);
      expect(typeof topCandidates[0].strategyName).toBe("string");
      expect(Array.isArray(topCandidates[0].matches)).toBe(true);
      expect(["low", "medium", "high"]).toContain(topCandidates[0].riskLevel);
    }

    const swipeFixtures = byDir("05-swipe-and-guardrails");
    expect(new Set(swipeFixtures.map((fixture) => fixture.input.operation))).toEqual(
      new Set([
        "swipe-presets",
        "swipe-expression",
        "swipe-draft-validation",
        "swipe-guardrails",
        "swipe-app-draft",
      ]),
    );
    const expressionInput = swipeFixtures.find(
      (fixture) => fixture.input.operation === "swipe-expression",
    );
    expect((expressionInput?.input.env as JsonRecord).random).toBe(0.5);

    const presetResults = (
      swipeFixtures.find((fixture) => fixture.input.operation === "swipe-presets")
        ?.expected.result as JsonRecord
    ).results as Array<JsonRecord>;
    expect(new Set(presetResults.map((result) => result.anchor))).toEqual(
      new Set(["screen", "node"]),
    );

    const draftResults = (
      swipeFixtures.find(
        (fixture) => fixture.input.operation === "swipe-draft-validation",
      )?.expected.result as JsonRecord
    ).results as Array<JsonRecord>;
    expect(
      draftResults.some(
        (result) =>
          result.ok === false &&
          Array.isArray(result.errorFields) &&
          result.errorFields.includes("duration"),
      ),
    ).toBe(true);
    expect(
      draftResults.some(
        (result) =>
          result.id === "duration-zero" &&
          result.ok === false &&
          (result.errorFields as string[]).includes("duration"),
      ),
    ).toBe(true);
    expect(
      draftResults.some(
        (result) =>
          typeof result.id === "string" &&
          result.id.includes("decimal") &&
          result.ok === false,
      ),
    ).toBe(true);

    const guardrailResults = (
      swipeFixtures.find((fixture) => fixture.input.operation === "swipe-guardrails")
        ?.expected.result as JsonRecord
    ).results as Array<JsonRecord>;
    expect(
      guardrailResults.some(
        (result) =>
          Array.isArray(result.softWarnings) && result.softWarnings.length > 0,
      ),
    ).toBe(true);
    expect(
      guardrailResults.some(
        (result) => Array.isArray(result.hardErrors) && result.hardErrors.length > 0,
      ),
    ).toBe(true);

    const appDraftResults = (
      swipeFixtures.find((fixture) => fixture.input.operation === "swipe-app-draft")
        ?.expected.result as JsonRecord
    ).results as Array<JsonRecord>;
    const positionConflict = appDraftResults.find(
      (result) => result.id === "action-swipe-with-position",
    );
    expect(positionConflict).toBeDefined();
    expect(
      (positionConflict?.hardErrors as string[]).some((message) =>
        message.includes("position"),
      ),
    ).toBe(true);

    const flowExportFixtures = byDir("06-flow-and-export");
    expect(
      new Set(flowExportFixtures.map((fixture) => fixture.input.operation)),
    ).toEqual(
      new Set([
        "flow-assembly",
        "snapshot-markdown-export",
        "custom-scenario-parse",
      ]),
    );

    const flowFixture = flowExportFixtures.find(
      (fixture) => fixture.input.operation === "flow-assembly",
    );
    expect(flowFixture).toBeDefined();
    const flowResult = flowFixture!.expected.result as JsonRecord;
    const flowDraft = flowResult.ruleDraft as AppRuleDraft;
    const flowNullPaths: string[] = [];
    collectNullPaths(flowDraft, "ruleDraft", flowNullPaths);
    expect(flowNullPaths).toEqual([]);
    const flowForbidden: string[] = [];
    collectForbiddenKeys(flowDraft, "ruleDraft", flowForbidden);
    expect(flowForbidden).toEqual([]);
    expect(validateAppRuleDraft(flowDraft, { strict: true }).valid).toBe(true);
    expect(flowDraft.groups).toHaveLength(1);
    const flowSteps = flowFixture!.input.steps as Array<JsonRecord>;
    expect(flowSteps.length).toBeGreaterThanOrEqual(2);
    expect(flowDraft.groups[0].name).toBe(flowFixture!.input.flowName);
    expect(flowDraft.groups[0].rules).toHaveLength(flowSteps.length);
    expect(flowDraft.groups[0].rules.map((rule) => rule.key)).toEqual(
      flowSteps.map((_, index) => index + 1),
    );
    expect(flowDraft.groups[0].rules[0].preKeys).toBeUndefined();
    expect(flowDraft.groups[0].rules[2].preKeys).toEqual([1]);
    expect(JSON5.parse(flowResult.ruleDraftJson5 as string)).toStrictEqual(
      flowDraft,
    );

    const exportFixture = flowExportFixtures.find(
      (fixture) => fixture.input.operation === "snapshot-markdown-export",
    );
    expect(exportFixture).toBeDefined();
    const exportResults = (exportFixture!.expected.result as JsonRecord)
      .results as Array<JsonRecord>;
    expect(
      new Set(
        exportResults.map((result) =>
          String(result.screenshotName).split(".").pop(),
        ),
      ),
    ).toEqual(new Set(["png", "webp"]));
    expect(
      exportResults.some((result) =>
        String(result.markdownName).startsWith("gkd-snapshot-"),
      ),
    ).toBe(true);
    const customNameExport = exportResults.find(
      (result) => result.id === "custom-name-webp",
    );
    expect(customNameExport?.screenshotName).toBe("首页 弹窗 第 1 步.webp");
    expect(String(customNameExport?.markdownContent)).toContain(
      "由 GKD Rule Studio 导出于 2026-08-16 16:00:00",
    );

    const scenarioFixture = flowExportFixtures.find(
      (fixture) => fixture.input.operation === "custom-scenario-parse",
    );
    expect(scenarioFixture).toBeDefined();
    const scenarioResults = (scenarioFixture!.expected.result as JsonRecord)
      .results as Array<JsonRecord>;
    const okScenarios = scenarioResults.filter((result) => result.ok === true);
    const failedScenarios = scenarioResults.filter(
      (result) => result.ok === false,
    );
    expect(okScenarios.length).toBeGreaterThanOrEqual(3);
    expect(failedScenarios.length).toBeGreaterThanOrEqual(2);
    expect(
      failedScenarios.every(
        (result) =>
          typeof result.errorMessage === "string" &&
          result.errorMessage.length > 0,
      ),
    ).toBe(true);
    const resolvedCases = okScenarios.flatMap(
      (result) =>
        (result.resolved as Array<JsonRecord> | undefined) ?? [],
    );
    expect(
      resolvedCases.some(
        (item) =>
          item.activityId === "com.demo.MainActivity" &&
          (item.settings as JsonRecord).activityIds === "com.demo.MainActivity",
      ),
    ).toBe(true);
    expect(
      resolvedCases.some(
        (item) =>
          item.id === "dynamic-activity" &&
          (item.settings as JsonRecord).activityIds === "",
      ),
    ).toBe(true);
    const swipeScenario = okScenarios.find(
      (result) => (result.scenario as JsonRecord).name === "卡片侧滑关闭",
    );
    expect(swipeScenario).toBeDefined();
    const swipeScenarioSettings = (swipeScenario!.scenario as JsonRecord)
      .settings as JsonRecord;
    expect(swipeScenarioSettings.action).toBe("swipe");
    expect((swipeScenarioSettings.swipeDraft as JsonRecord).anchor).toBe(
      "screen",
    );

    const aiFixtures = byDir("07-ai-parse-and-verify");
    expect(new Set(aiFixtures.map((fixture) => fixture.input.operation))).toEqual(
      new Set([
        "ai-parse-and-repair",
        "ai-verify-and-rerank",
        "ai-thinking-and-fewshot",
      ]),
    );

    const parseFixture = aiFixtures.find(
      (fixture) => fixture.input.operation === "ai-parse-and-repair",
    );
    expect(parseFixture).toBeDefined();
    const parseInputCases = parseFixture!.input.cases as Array<{
      id: string;
      source: string;
    }>;
    expect(parseInputCases.length).toBeGreaterThanOrEqual(4);
    expect(parseInputCases.some((item) => item.source.includes("```json5"))).toBe(
      true,
    );
    expect(
      parseInputCases.some((item) => item.id === "bare-array-trailing-comma"),
    ).toBe(true);
    expect(
      parseInputCases.some((item) => item.source.includes("action: 'swipe'")),
    ).toBe(true);
    const parseResults = (parseFixture!.expected.result as JsonRecord)
      .results as Array<JsonRecord>;
    expect(
      parseResults.every((result) => (result.candidateCount as number) >= 1),
    ).toBe(true);
    expect(
      parseResults.some((result) =>
        String(result.repairedSource).startsWith("{ candidates: ["),
      ),
    ).toBe(true);
    const swipeParse = parseResults.find(
      (result) => result.id === "swipe-rule-candidates",
    );
    expect(swipeParse).toBeDefined();
    const swipeCandidates = swipeParse!.candidates as Array<JsonRecord>;
    expect(swipeCandidates.length).toBe(2);
    for (const candidate of swipeCandidates) {
      const app = candidate.app as AppRuleDraft;
      const rule = app.groups[0].rules[0];
      expect(rule.action).toBe("swipe");
      expect(rule.swipeArg?.start).toBeDefined();
      expect(rule.swipeArg?.end).toBeDefined();
      expect(rule.swipeArg?.duration).toBeGreaterThan(0);
    }
    const duplicateParse = parseResults.find(
      (result) => result.id === "duplicate-id-and-title",
    );
    expect(duplicateParse).toBeDefined();
    expect(
      (duplicateParse!.candidates as Array<JsonRecord>).map((item) => item.id),
    ).toEqual(["candidate-a", "ai-2"]);
    expect(
      (duplicateParse!.candidates as Array<JsonRecord>).map((item) => item.title),
    ).toEqual(["测试版 A", "测试版 B"]);

    const verifyFixture = aiFixtures.find(
      (fixture) => fixture.input.operation === "ai-verify-and-rerank",
    );
    expect(verifyFixture).toBeDefined();
    const verifyResult = verifyFixture!.expected.result as JsonRecord;
    const verifyResults = verifyResult.verifications as Array<JsonRecord>;
    expect(verifyResults.some((item) => item.status === "pass")).toBe(true);
    expect(verifyResults.some((item) => item.status === "fail")).toBe(true);
    const verifyCodes = new Set(
      verifyResults.flatMap((item) => item.failureCodes as string[]),
    );
    expect(verifyCodes.has("wrong_target")).toBe(true);
    expect(verifyCodes.has("zero_hit")).toBe(true);
    expect(verifyCodes.has("invalid_selector")).toBe(true);
    const repairResults = verifyResult.repairs as Array<JsonRecord>;
    const fastQueryRepair = repairResults.find(
      (item) => item.candidateId === "candidate-fastquery-repair",
    );
    expect(fastQueryRepair?.repaired).toBe(true);
    expect(
      ((fastQueryRepair?.candidate as JsonRecord).app as AppRuleDraft).groups[0]
        .fastQuery,
    ).toBe(false);
    const rerankCases = verifyResult.cases as Array<JsonRecord>;
    const allCandidatesCase = rerankCases.find(
      (item) => item.id === "all-candidates",
    );
    expect(allCandidatesCase).toBeDefined();
    const allReranked = allCandidatesCase!.reranked as JsonRecord;
    expect((allReranked.rankedCandidateIds as string[])[0]).toBe("candidate-hit");
    expect(allReranked.bestPassed).toBe(true);
    expect(allReranked.repairedCount).toBe(1);
    expect((allCandidatesCase!.assessment as JsonRecord).needsRepair).toBe(false);
    const fastQueryOnlyCase = rerankCases.find(
      (item) => item.id === "fastquery-only",
    );
    expect((fastQueryOnlyCase?.assessment as JsonRecord)?.needsRepair).toBe(false);
    const wrongTargetCase = rerankCases.find(
      (item) => item.id === "wrong-target-only",
    );
    expect((wrongTargetCase?.assessment as JsonRecord)?.needsRepair).toBe(true);
    const invalidSelectorCase = rerankCases.find(
      (item) => item.id === "invalid-selector-only",
    );
    expect((invalidSelectorCase?.assessment as JsonRecord)?.needsRepair).toBe(
      true,
    );

    const thinkingFixture = aiFixtures.find(
      (fixture) => fixture.input.operation === "ai-thinking-and-fewshot",
    );
    expect(thinkingFixture).toBeDefined();
    const thinkingResult = thinkingFixture!.expected.result as JsonRecord;
    const thinkingModels = thinkingResult.thinkingModels as Array<JsonRecord>;
    const familyByModel = new Map(
      thinkingModels.map((item) => [item.model as string, item.family as string]),
    );
    expect(familyByModel.get("o3")).toBe("openai-reasoning");
    expect(familyByModel.get("gpt-5")).toBe("openai-reasoning");
    expect(familyByModel.get("claude-sonnet-4-20250514")).toBe("unknown");
    expect(familyByModel.get("gemini-2.5-pro")).toBe("gemini");
    expect(familyByModel.get("deepseek-chat")).toBe("unknown");
    expect(familyByModel.get("qwen3-max")).toBe("qwen");
    expect(familyByModel.get("acme-local-7b")).toBe("unknown");
    const o3Entry = thinkingModels.find((item) => item.model === "o3")!;
    const o3Levels = o3Entry.levels as Array<JsonRecord>;
    expect(
      o3Levels.find((level) => level.level === "default")?.thinkingParams,
    ).toEqual({});
    expect(
      o3Levels.find((level) => level.level === "off")?.thinkingParams,
    ).toEqual({ reasoning_effort: "minimal" });
    const qwenEntry = thinkingModels.find((item) => item.model === "qwen3-max")!;
    const qwenLevels = qwenEntry.levels as Array<JsonRecord>;
    expect(
      qwenLevels.find((level) => level.level === "low")?.thinkingParams,
    ).toEqual({ enable_thinking: true, thinking_budget: 1024 });
    const maxTokensFields = thinkingResult.maxTokensFields as Array<JsonRecord>;
    expect(
      maxTokensFields.find((item) => item.id === "o3-auto")?.resolved,
    ).toBe("max_completion_tokens");
    expect(
      maxTokensFields.find((item) => item.id === "o3-max-tokens")?.resolved,
    ).toBe("max_tokens");
    expect(
      maxTokensFields.find((item) => item.id === "deepseek-auto")?.resolved,
    ).toBe("max_tokens");
    const fewShot = thinkingResult.fewShot as JsonRecord;
    expect(fewShot.pickedNodeId).toBe(1);
    const fewShotHits = fewShot.hits as Array<JsonRecord>;
    expect(fewShotHits.length).toBe(3);
    expect(
      fewShotHits.every(
        (hit) => typeof hit.score === "number" && round6(hit.score) === hit.score,
      ),
    ).toBe(true);
    expect(new Set(fewShotHits.map((hit) => hit.kind)).size).toBeGreaterThanOrEqual(
      2,
    );
    const query = fewShot.query as JsonRecord;
    expect(query.features).toContain("cls:LinearLayout");
    expect(query.features).toContain("anchor:广告");
    expect(query.features).toContain("anchor:关闭");
    expect(query.anchorIds).toEqual([3, 4]);

    const positionFixtures = byDir("08-click-position");
    expect(
      new Set(positionFixtures.map((fixture) => fixture.input.operation)),
    ).toEqual(
      new Set([
        "click-position-adaptive",
        "click-position-guardrails",
        "click-position-validation",
        "click-position-local-candidates",
        "click-position-flow-and-library",
        "click-position-ai-verify",
      ]),
    );
    const adaptiveResult = positionFixtures.find(
      (fixture) => fixture.input.operation === "click-position-adaptive",
    )!.expected.result as JsonRecord;
    const kuaishouCase = (
      adaptiveResult.adaptiveResults as Array<JsonRecord>
    ).find((item) => item.id === "kuaishou-modal-card-outside-top-right");
    expect(kuaishouCase?.position).toEqual({
      right: "-width * 0.0563",
      top: "-height * 0.0571",
    });

    const guardrailsResult = positionFixtures.find(
      (fixture) => fixture.input.operation === "click-position-guardrails",
    )!.expected.result as JsonRecord;
    const allSoftCodes = new Set(
      (guardrailsResult.guardrailResults as Array<JsonRecord>).flatMap((item) =>
        (item.softWarnings as Array<JsonRecord>).map((w) => w.code as string),
      ),
    );
    expect(allSoftCodes).toEqual(
      new Set([
        "bare-fullscreen-anchor",
        "extreme-node-extrapolation",
        "fullscreen-or-screen-ratio-drift",
        "hardcoded-pixel-coords",
        "missing-scope",
        "missing-visible-to-user",
        "low-action-cd",
        "edge-gesture-zone",
        "dangerous-cta-at-point",
      ]),
    );

    const validationResult = positionFixtures.find(
      (fixture) => fixture.input.operation === "click-position-validation",
    )!.expected.result as JsonRecord;
    const strictResults = validationResult.strictResults as Array<JsonRecord>;
    expect(
      strictResults.find((item) => item.id === "valid-click-center-outside-node")
        ?.valid,
    ).toBe(true);
    expect(
      strictResults.find(
        (item) => item.id === "reject-group-level-action-position-swipe-arg",
      )?.valid,
    ).toBe(false);
    expect(
      strictResults.find((item) => item.id === "hard-error-out-of-screen-bounds")
        ?.hardErrors,
    ).not.toEqual([]);

    const localCandidatesResult = positionFixtures.find(
      (fixture) => fixture.input.operation === "click-position-local-candidates",
    )!.expected.result as JsonRecord;
    const localCandidateResults =
      localCandidatesResult.candidateResults as Array<JsonRecord>;
    const modalCase = localCandidateResults.find(
      (item) => item.id === "kuaishou-modal-card-top-right-outside-x",
    )!;
    const modalTop = (modalCase.topCandidates as Array<JsonRecord>)[0];
    expect(modalTop.clickNodeIds).toEqual([2]);
    expect(modalTop.action).toBe("clickCenter");
    expect(modalTop.riskLevel).toBe("low");
    expect((modalTop.matches as string[]).join(" && ")).toContain(
      "visibleToUser=true",
    );
    const bareFullscreenCase = localCandidateResults.find(
      (item) => item.id === "bare-fullscreen-container-anchor",
    )!;
    expect(
      ((bareFullscreenCase.topCandidates as Array<JsonRecord>)[0]).riskLevel,
    ).toBe("high");
    const dangerousCtaCase = localCandidateResults.find(
      (item) => item.id === "offset-lands-on-dangerous-cta",
    )!;
    expect(
      ((dangerousCtaCase.topCandidates as Array<JsonRecord>)[0]).riskLevel,
    ).toBe("high");

    const flowAndLibraryResult = positionFixtures.find(
      (fixture) => fixture.input.operation === "click-position-flow-and-library",
    )!.expected.result as JsonRecord;
    const mixedFlowOut = flowAndLibraryResult.mixedFlow as JsonRecord;
    expect(mixedFlowOut.strictValid).toBe(true);
    expect((mixedFlowOut.stepBadges as Array<JsonRecord>).map((b) => b.kind)).toEqual([
      "click",
      "position",
      "swipe",
      "click",
    ]);
    expect((mixedFlowOut.transitionHints as Array<JsonRecord>).length).toBe(2);
    const libResults = flowAndLibraryResult.libraryResults as Array<JsonRecord>;
    const legacyLib = libResults.find(
      (item) => item.id === "legacy-group-position-migration",
    )!;
    expect(legacyLib.hasPosition).toBe(true);
    expect(legacyLib.legacyGroupLevelCoordFields).toEqual(["action", "position"]);
    expect((legacyLib.afterMigrate as JsonRecord).legacyGroupLevelCoordFields).toEqual(
      [],
    );
    const dedupOut = flowAndLibraryResult.importDedup as JsonRecord;
    const dedupQueries = dedupOut.queryResults as Array<JsonRecord>;
    expect(
      dedupQueries.find((q) => q.id === "same-selector-same-position")?.imported,
    ).toBe(true);
    expect(
      dedupQueries.find((q) => q.id === "same-selector-different-position")?.imported,
    ).toBe(false);
    expect(
      dedupQueries.find((q) => q.id === "same-selector-no-position-default")?.imported,
    ).toBe(false);
  });
});
