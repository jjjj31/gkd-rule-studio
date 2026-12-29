/**
 * 候选生成总入口。
 * 输入：快照 + 选点结果 + 规则设置 → 输出：一组排序后的 SelectorCandidate[]。
 * 内部先对 pickedNode 跑 14 种策略，再找"同框区域"的其他节点也各跑一遍策略，
 * 最后去重并按分数从高到低排列。
 * @see selectorStrategies 14 种策略的具体实现
 */
import type {
  NodePickResult,
  NormalizedSnapshotNode,
  ParsedGkdSnapshot,
} from "../types/gkdSnapshot";
import type { RuleSettings, SelectorCandidate } from "../types/ruleDraft";
import { pickExistingNode } from "./nodePicker";
import { candidateDedupeKey } from "./candidateIdentity";
import {
  generateSelectorCandidates,
  isHighCollisionGenericResource,
  isObfuscatedResourceId,
} from "./selectorStrategies";
import { validateAppRuleAgainstSnapshot, validateSelectorPlan } from "./selectorMatcher";
import { canSelectorFastQuery } from "./selectorAdapter";
import {
  buildVisualTargetIds,
  isClickWithinVisualTarget,
} from "./visualTarget";
import { scoreCandidate } from "./riskScoring";
import { serializePlan } from "./selectorSerialize";
import {
  evaluatePositionGuardrails,
  isClickPositionEnabled,
  resolvePositionDraft,
} from "./clickPosition";
import { parseActivityIdsSetting } from "./customScenario";
import {
  evaluateSwipeGuardrails,
  resolveSwipeDraftToArg,
} from "./swipeGuardrails";

/** 同框候选点击目标偏离用户所选控件时的排序降权分。 */
const SAME_REGION_OFF_TARGET_PENALTY = 30;

/** 达到该基础分的候选不视为“弱兜底”，可以优先按命中目标排序。 */
const STRONG_TARGET_BASE_SCORE = 70;

/**
 * 跨版本稳定性分层。数值来自 2,230 对“同一应用同一控件、不同快照”的实测
 * （`bench/cross-version.bench.ts`）：stableResourceSemantic 约 98%，
 * exactId/exactVid/typePlusExactAttr/textSkipGuarded 约 69%–77%，
 * 其余写法（文字上下文、多命中收窄、匿名结构）约 0%–59%。
 * 只分三档，是因为中间几种写法在两半数据上波动很大，细排名不可靠。
 * 同一档内保持原有分数顺序，不影响单张快照的命中判断。
 */
const STRATEGY_STABILITY_TIER: Record<string, number> = {
  stableResourceSemantic: 1,
  exactId: 2,
  exactVid: 2,
  typePlusExactAttr: 2,
  textSkipGuarded: 2,
  clickParentByChildIdVid: 2,
};

interface RegionCandidateCacheEntry {
  candidates: SelectorCandidate[];
  visualTargetIds: Set<number>;
  clickIdsById: Map<string, number[]>;
}

const REGION_CANDIDATE_CACHE_LIMIT = 24;
const regionCandidateCache = new WeakMap<
  ParsedGkdSnapshot,
  Map<string, RegionCandidateCacheEntry>
>();

function buildRegionCandidateCacheKey(
  ruleSettings: RuleSettings,
  pickResult: NodePickResult,
  extraFeatureNodeIds: number[],
): string {
  return JSON.stringify([
    pickResult.pickedNode.id,
    pickResult.clickableAncestor?.id ?? -1,
    extraFeatureNodeIds,
    ruleSettings.groupName,
    ruleSettings.activityIds,
    ruleSettings.matchTime,
    ruleSettings.actionMaximum,
    ruleSettings.actionCd,
    ruleSettings.resetMatch,
    ruleSettings.action ?? "",
    ruleSettings.actionDelay ?? null,
    ruleSettings.forcedTime ?? null,
    ruleSettings.matchRoot ?? null,
    isClickPositionEnabled(ruleSettings),
  ]);
}

const extraFeatureSelectorCache = new WeakMap<
  ParsedGkdSnapshot,
  Map<number, string[]>
>();

/** 为单个补充特征节点挑选最稳的一组前置识别 selector（纯特征识别，不强求 clickable/@）。 */
export function resolveBestExtraFeatureSelectors(
  snapshot: ParsedGkdSnapshot,
  featureNode: NormalizedSnapshotNode,
  ruleSettings: RuleSettings,
): string[] {
  let perSnapshot = extraFeatureSelectorCache.get(snapshot);
  const cached = perSnapshot?.get(featureNode.id);
  if (cached) return cached;

  const featurePick = pickExistingNode(snapshot, featureNode);
  const featureSettings: RuleSettings = {
    ...ruleSettings,
    action: "swipe",
    swipeDraft: undefined,
    positionDraft: undefined,
  };
  const candidates = generateSelectorCandidates({
    snapshot,
    ruleSettings: featureSettings,
    pickedNode: featurePick.pickedNode,
    ancestors: featurePick.ancestors,
    siblings: featurePick.siblings,
    clickableAncestor: featurePick.clickableAncestor,
    nearbyTextNodes: featurePick.nearbyTextNodes,
  });
  const best = candidates[0];
  const selectors = best ? best.rule.matches.filter(Boolean) : [];

  if (!perSnapshot) {
    perSnapshot = new Map<number, string[]>();
    extraFeatureSelectorCache.set(snapshot, perSnapshot);
  }
  if (perSnapshot.size >= 64) {
    const oldestKey = perSnapshot.keys().next().value;
    if (oldestKey !== undefined) perSnapshot.delete(oldestKey);
  }
  perSnapshot.set(featureNode.id, selectors);
  return selectors;
}

function normalizeExtraFeatureNodes(
  pickResult: NodePickResult,
  extraFeatureNodes?: NormalizedSnapshotNode[],
): NormalizedSnapshotNode[] {
  if (!extraFeatureNodes || extraFeatureNodes.length === 0) return [];
  const seen = new Set<number>([pickResult.pickedNode.id]);
  const list: NormalizedSnapshotNode[] = [];
  for (let i = 0; i < extraFeatureNodes.length; i += 1) {
    const node = extraFeatureNodes[i];
    if (!node || seen.has(node.id)) continue;
    seen.add(node.id);
    list.push(node);
  }
  return list;
}

function applyExtraFeaturesToCandidates({
  candidates,
  snapshot,
  ruleSettings,
  extraFeatureNodes,
}: {
  candidates: SelectorCandidate[];
  snapshot: ParsedGkdSnapshot;
  ruleSettings: RuleSettings;
  extraFeatureNodes: NormalizedSnapshotNode[];
}): SelectorCandidate[] {
  if (extraFeatureNodes.length === 0 || candidates.length === 0) {
    return candidates;
  }
  const extraSelectors: string[] = [];
  const extraSelectorSet = new Set<string>();
  for (let i = 0; i < extraFeatureNodes.length; i += 1) {
    const pickedSelectors = resolveBestExtraFeatureSelectors(
      snapshot,
      extraFeatureNodes[i],
      ruleSettings,
    );
    for (let j = 0; j < pickedSelectors.length; j += 1) {
      const sel = pickedSelectors[j];
      if (!extraSelectorSet.has(sel)) {
        extraSelectorSet.add(sel);
        extraSelectors.push(sel);
      }
    }
  }
  if (extraSelectors.length === 0) {
    return candidates;
  }

  const allowNoActivityIds =
    ruleSettings.matchTime !== null &&
    ruleSettings.matchTime <= 8000 &&
    ruleSettings.actionMaximum === 1;
  const extraLabels = extraFeatureNodes.map((n) => `#${n.id}`).join("、");

  const updated = candidates.map((candidate) => {
    const mergedMatches: string[] = [];
    const seenSel = new Set<string>();
    for (let i = 0; i < extraSelectors.length; i += 1) {
      const sel = extraSelectors[i];
      if (!seenSel.has(sel)) {
        seenSel.add(sel);
        mergedMatches.push(sel);
      }
    }
    for (let i = 0; i < candidate.rule.matches.length; i += 1) {
      const sel = candidate.rule.matches[i];
      if (!seenSel.has(sel)) {
        seenSel.add(sel);
        mergedMatches.push(sel);
      }
    }
    // 如果主目标原本就在前置中重复出现，确保最后一项仍是主目标 selector，以保动作目标不变。
    const primaryLast = candidate.rule.matches[candidate.rule.matches.length - 1];
    if (
      primaryLast &&
      mergedMatches[mergedMatches.length - 1] !== primaryLast
    ) {
      const idx = mergedMatches.indexOf(primaryLast);
      if (idx >= 0) mergedMatches.splice(idx, 1);
      mergedMatches.push(primaryLast);
    }

    const canFastQuery =
      candidate.rule.fastQuery === true &&
      mergedMatches.every((sel) => canSelectorFastQuery(sel));
    const nextRule = {
      ...candidate.rule,
      matches: mergedMatches,
    };
    if (canFastQuery) {
      nextRule.fastQuery = true;
    } else {
      delete nextRule.fastQuery;
    }
    const nextActionPlan = {
      ...candidate.actionPlan,
      fastQuery: canFastQuery ? true : undefined,
    };
    const nextValidation = validateAppRuleAgainstSnapshot(snapshot, {
      id: snapshot.appId,
      name: snapshot.appInfo?.name ?? snapshot.appId,
      groups: [{ key: 0, name: candidate.groupName, rules: [nextRule] }],
    })[0];
    const nextRisk = scoreCandidate({
      baseScore: candidate.baseScore,
      snapshot,
      plan: candidate.plan,
      rule: nextRule,
      validation: nextValidation,
      allowNoActivityIds,
    });
    return {
      ...candidate,
      rule: nextRule,
      actionPlan: nextActionPlan,
      validation: nextValidation,
      risk: nextRisk,
      debugReasons: [
        `联合补充特征 ${extraLabels}（AND 必须同时出现）`,
        ...candidate.debugReasons,
      ],
    };
  });

  if (isClickPositionEnabled(ruleSettings)) {
    return reapplyPositionDraftToCandidates({
      candidates: updated,
      snapshot,
      ruleSettings,
    });
  }
  return updated;
}

function isSwipeRiskNote(note: string): boolean {
  return (
    note.startsWith("滑动硬阻断：") ||
    note.startsWith("滑动风险：") ||
    note.startsWith("滑动草稿尚不完整")
  );
}

/**
 * 仅滑动草稿（方向/基准/坐标/时长）变化时，以 O(N) 轻量更新已有候选的 swipeArg、风险说明与评分，
 * 避免重跑全树 GKD selector 匹配导致切方向、切基准或拖圆点时主线程卡顿。
 */
export function reapplySwipeDraftToCandidates({
  candidates,
  snapshot,
  ruleSettings,
}: {
  candidates: SelectorCandidate[];
  snapshot: ParsedGkdSnapshot;
  ruleSettings: RuleSettings;
}): SelectorCandidate[] {
  if (ruleSettings.action !== "swipe" || candidates.length === 0) {
    return candidates.slice();
  }
  const resolved = resolveSwipeDraftToArg(ruleSettings.swipeDraft);
  const allowNoActivityIds =
    ruleSettings.matchTime !== null &&
    ruleSettings.matchTime <= 8000 &&
    ruleSettings.actionMaximum === 1;
  const trimmedActivityIds = ruleSettings.activityIds.trim();
  const invalidDraftNote = resolved.ok
    ? null
    : `滑动草稿尚不完整，暂不生成 swipeArg：${Object.keys(resolved.errors)
        .map((key) => `${key}：${resolved.errors[key]}`)
        .join("；")}`;

  return candidates.map((candidate) => {
    const baseRiskNotes = candidate.actionPlan.riskNotes.filter(
      (note) => !isSwipeRiskNote(note),
    );
    const nextRiskNotes = baseRiskNotes.slice();
    if (resolved.ok) {
      const targetNode = candidate.validation.clickNodes[0] ?? null;
      const report = evaluateSwipeGuardrails({
        swipeArg: resolved.swipeArg,
        snapshot,
        triggerNode: targetNode,
        rule: {
          matches: candidate.rule.matches.length > 0
            ? candidate.rule.matches
            : serializePlan(candidate.plan),
          activityIds: trimmedActivityIds ? ruleSettings.activityIds : undefined,
          matchTime: ruleSettings.matchTime ?? undefined,
          actionMaximum: ruleSettings.actionMaximum ?? undefined,
          actionCd: ruleSettings.actionCd ?? undefined,
        },
      });
      for (let i = 0; i < report.hardErrors.length; i += 1) {
        nextRiskNotes.push(`滑动硬阻断：${report.hardErrors[i]}`);
      }
      for (let i = 0; i < report.softWarnings.length; i += 1) {
        const warning = report.softWarnings[i];
        nextRiskNotes.push(`滑动风险：${warning.label}（${warning.reason}）`);
      }
    } else if (invalidDraftNote) {
      nextRiskNotes.push(invalidDraftNote);
    }

    const nextActionPlan = {
      ...candidate.actionPlan,
      action: "swipe",
      riskNotes: nextRiskNotes,
    };
    if (resolved.ok) {
      nextActionPlan.swipeArg = resolved.swipeArg;
    } else {
      delete nextActionPlan.swipeArg;
    }

    const nextRule = {
      ...candidate.rule,
      action: "swipe",
    };
    if (resolved.ok) {
      nextRule.swipeArg = resolved.swipeArg;
    } else {
      delete nextRule.swipeArg;
    }
    delete nextRule.position;

    const nextRisk = scoreCandidate({
      baseScore: candidate.baseScore,
      snapshot,
      plan: candidate.plan,
      rule: nextRule,
      validation: candidate.validation,
      allowNoActivityIds,
    });

    return {
      ...candidate,
      actionPlan: nextActionPlan,
      rule: nextRule,
      risk: nextRisk,
      riskNotes: nextRiskNotes,
    };
  });
}

const POSITION_DANGEROUS_POINT_NOTE =
  "偏移落点疑似下载、打开、详情或广告热区，请调整落点避开危险控件。";

function isPositionRiskNote(note: string): boolean {
  return (
    note.startsWith("偏移硬阻断：") ||
    note.startsWith("偏移风险：") ||
    note.startsWith("点击偏移草稿尚不完整") ||
    note === POSITION_DANGEROUS_POINT_NOTE
  );
}

/**
 * 仅点击偏移草稿（坐标/基准）变化时，以 O(N) 轻量更新已有候选的规则级 position、
 * action、风险说明与评分，避免重跑全树选择器生成。
 */
export function reapplyPositionDraftToCandidates({
  candidates,
  snapshot,
  ruleSettings,
}: {
  candidates: SelectorCandidate[];
  snapshot: ParsedGkdSnapshot;
  ruleSettings: RuleSettings;
}): SelectorCandidate[] {
  if (!isClickPositionEnabled(ruleSettings) || candidates.length === 0) {
    return candidates.slice();
  }
  const resolved = resolvePositionDraft(ruleSettings.positionDraft);
  const configuredActivityIds = parseActivityIdsSetting(ruleSettings.activityIds);
  const allowNoActivityIds =
    configuredActivityIds.length === 0 &&
    ruleSettings.matchTime !== null &&
    ruleSettings.matchTime <= 30000 &&
    ruleSettings.actionMaximum === 1 &&
    (ruleSettings.resetMatch === "app" || ruleSettings.resetMatch === "match");
  const configuredActivityValue =
    configuredActivityIds.length === 1
      ? configuredActivityIds[0]
      : configuredActivityIds.length > 1
        ? configuredActivityIds
        : undefined;
  const invalidDraftNote = resolved.ok
    ? null
    : `点击偏移草稿尚不完整，暂不生成 position：${Object.keys(resolved.errors)
        .sort()
        .map((key) => `${key}：${resolved.errors[key]}`)
        .join("；")}`;

  return candidates.map((candidate) => {
    const hadDangerousPointPenalty = candidate.actionPlan.riskNotes.includes(
      POSITION_DANGEROUS_POINT_NOTE,
    );
    const baseRankAdjustment =
      candidate.actionPlan.rankAdjustment + (hadDangerousPointPenalty ? 60 : 0);
    const baseRiskNotes = candidate.actionPlan.riskNotes.filter(
      (note) => !isPositionRiskNote(note),
    );
    const nextRiskNotes = baseRiskNotes.slice();
    let nextRankAdjustment = baseRankAdjustment;

    const preferredAction =
      ruleSettings.action === "longClickCenter" ||
      (!ruleSettings.action &&
        (candidate.rule.action === "longClickCenter" ||
          candidate.actionPlan.action === "longClickCenter"))
        ? "longClickCenter"
        : "clickCenter";

    const nextActionPlan = {
      ...candidate.actionPlan,
      riskNotes: nextRiskNotes,
      rankAdjustment: nextRankAdjustment,
    };
    delete nextActionPlan.swipeArg;

    const nextRule = {
      ...candidate.rule,
    };
    delete nextRule.swipeArg;

    if (resolved.ok) {
      nextActionPlan.action = preferredAction;
      nextActionPlan.position = resolved.position;
      nextRule.action = preferredAction;
      nextRule.position = resolved.position;

      const anchorNode = candidate.validation.clickNodes[0] ?? null;
      const report = evaluatePositionGuardrails({
        position: resolved.position,
        snapshot,
        anchorNode,
        rule: {
          action: preferredAction,
          matches:
            candidate.rule.matches.length > 0
              ? candidate.rule.matches
              : serializePlan(candidate.plan),
          activityIds:
            candidate.actionPlan.activityIds ??
            candidate.rule.activityIds ??
            configuredActivityValue,
          matchTime: candidate.actionPlan.matchTime,
          actionMaximum: candidate.actionPlan.actionMaximum,
          actionCd: candidate.actionPlan.actionCd,
        },
      });
      if (
        report.softWarnings.some(
          (warning) => warning.code === "dangerous-cta-at-point",
        )
      ) {
        nextRankAdjustment -= 60;
        nextActionPlan.rankAdjustment = nextRankAdjustment;
        nextRiskNotes.push(POSITION_DANGEROUS_POINT_NOTE);
      }
      for (let i = 0; i < report.hardErrors.length; i += 1) {
        nextRiskNotes.push(`偏移硬阻断：${report.hardErrors[i]}`);
      }
      for (let i = 0; i < report.softWarnings.length; i += 1) {
        const warning = report.softWarnings[i];
        nextRiskNotes.push(`偏移风险：${warning.label}（${warning.reason}）`);
      }
    } else {
      delete nextActionPlan.position;
      delete nextRule.position;
      if (ruleSettings.action) {
        nextActionPlan.action = ruleSettings.action;
        nextRule.action = ruleSettings.action;
      } else {
        delete nextActionPlan.action;
        delete nextRule.action;
      }
      if (invalidDraftNote) {
        nextRiskNotes.push(invalidDraftNote);
      }
    }

    const nextRisk = scoreCandidate({
      baseScore: candidate.baseScore,
      snapshot,
      plan: candidate.plan,
      rule: nextRule,
      validation: candidate.validation,
      allowNoActivityIds,
    });

    return {
      ...candidate,
      actionPlan: nextActionPlan,
      rule: nextRule,
      risk: nextRisk,
      riskNotes: nextRiskNotes,
    };
  });
}

/** 主入口：生成、去重、排序所有候选，供前端 CandidateList / CandidateSummary 渲染。 */
export function generateRegionSelectorCandidates({
  snapshot,
  ruleSettings,
  pickResult,
  extraFeatureNodes,
}: {
  snapshot: ParsedGkdSnapshot;
  ruleSettings: RuleSettings;
  pickResult: NodePickResult;
  extraFeatureNodes?: NormalizedSnapshotNode[];
}): SelectorCandidate[] {
  const isSwipeMode = ruleSettings.action === "swipe";
  const isPositionMode = isClickPositionEnabled(ruleSettings);
  const isAnchorLocked = isSwipeMode || isPositionMode;
  const normalizedExtras = normalizeExtraFeatureNodes(
    pickResult,
    extraFeatureNodes,
  );
  const extraIds = normalizedExtras.map((n) => n.id);
  const cacheKey = buildRegionCandidateCacheKey(ruleSettings, pickResult, extraIds);
  let snapshotCache = regionCandidateCache.get(snapshot);
  const cached = snapshotCache?.get(cacheKey);
  if (cached) {
    if (!isSwipeMode && !isPositionMode) {
      return cached.candidates.slice();
    }
    const patched = isSwipeMode
      ? reapplySwipeDraftToCandidates({
          candidates: cached.candidates,
          snapshot,
          ruleSettings,
        })
      : reapplyPositionDraftToCandidates({
          candidates: cached.candidates,
          snapshot,
          ruleSettings,
        });
    const patchedClickIdsCache = new WeakMap<SelectorCandidate, number[]>();
    for (let i = 0; i < patched.length; i += 1) {
      const ids = cached.clickIdsById.get(patched[i].id);
      if (ids) patchedClickIdsCache.set(patched[i], ids);
    }
    return sortCandidates(
      snapshot,
      patched,
      cached.visualTargetIds,
      pickResult.pickedNode.id,
      !hasTargetSignal(pickResult.pickedNode),
      patchedClickIdsCache,
      isAnchorLocked,
      isPositionMode,
    );
  }

  let baseCandidates: SelectorCandidate[];
  let visualTargetIds: Set<number>;
  let clickIdsById: Map<string, number[]>;

  const baseCacheKey =
    extraIds.length > 0
      ? buildRegionCandidateCacheKey(ruleSettings, pickResult, [])
      : cacheKey;
  const cachedBase = extraIds.length > 0 ? snapshotCache?.get(baseCacheKey) : undefined;
  if (cachedBase) {
    baseCandidates = isSwipeMode
      ? reapplySwipeDraftToCandidates({
          candidates: cachedBase.candidates,
          snapshot,
          ruleSettings,
        })
      : isPositionMode
        ? reapplyPositionDraftToCandidates({
            candidates: cachedBase.candidates,
            snapshot,
            ruleSettings,
          })
        : cachedBase.candidates;
    visualTargetIds = cachedBase.visualTargetIds;
    clickIdsById = cachedBase.clickIdsById;
  } else {
    visualTargetIds = buildVisualTargetIds({
      snapshot,
      pickedNode: pickResult.pickedNode,
      clickableAncestor: isPositionMode ? null : pickResult.clickableAncestor,
    });
    const primary = generateForPick(snapshot, ruleSettings, pickResult);
    const sameRegionNodes = findSameRegionNodes(
      snapshot,
      pickResult.pickedNode,
      isAnchorLocked,
    );
    const clickIdsCache = new WeakMap<SelectorCandidate, number[]>();
    const sameRegionCandidates = sameRegionNodes.flatMap((node) => {
      const nodePick = pickExistingNode(snapshot, node);
      return generateForPick(snapshot, ruleSettings, nodePick).map((candidate) =>
        markSameRegionCandidate(
          snapshot,
          candidate,
          node,
          pickResult,
          visualTargetIds,
          clickIdsCache,
        ),
      );
    });
    baseCandidates = sortCandidates(
      snapshot,
      dedupeCandidates([...primary, ...sameRegionCandidates]),
      visualTargetIds,
      pickResult.pickedNode.id,
      !hasTargetSignal(pickResult.pickedNode),
      clickIdsCache,
      isAnchorLocked,
      isPositionMode,
    );
    clickIdsById = new Map<string, number[]>();
    for (let i = 0; i < baseCandidates.length; i += 1) {
      const ids = clickIdsCache.get(baseCandidates[i]);
      if (ids) clickIdsById.set(baseCandidates[i].id, ids);
    }
    if (extraIds.length > 0) {
      if (!snapshotCache) {
        snapshotCache = new Map<string, RegionCandidateCacheEntry>();
        regionCandidateCache.set(snapshot, snapshotCache);
      }
      snapshotCache.set(baseCacheKey, {
        candidates: baseCandidates,
        visualTargetIds,
        clickIdsById,
      });
    }
  }

  const finalCandidates =
    normalizedExtras.length > 0
      ? applyExtraFeaturesToCandidates({
          candidates: baseCandidates,
          snapshot,
          ruleSettings,
          extraFeatureNodes: normalizedExtras,
        })
      : baseCandidates;

  if (!snapshotCache) {
    snapshotCache = new Map<string, RegionCandidateCacheEntry>();
    regionCandidateCache.set(snapshot, snapshotCache);
  }
  if (snapshotCache.size >= REGION_CANDIDATE_CACHE_LIMIT) {
    const oldestKey = snapshotCache.keys().next().value;
    if (oldestKey !== undefined) {
      snapshotCache.delete(oldestKey);
    }
  }
  snapshotCache.set(cacheKey, {
    candidates: finalCandidates,
    visualTargetIds,
    clickIdsById,
  });

  return finalCandidates.slice();
}

function generateForPick(
  snapshot: ParsedGkdSnapshot,
  ruleSettings: RuleSettings,
  pickResult: NodePickResult,
): SelectorCandidate[] {
  return generateSelectorCandidates({
    snapshot,
    ruleSettings,
    pickedNode: pickResult.pickedNode,
    ancestors: pickResult.ancestors,
    siblings: pickResult.siblings,
    clickableAncestor: pickResult.clickableAncestor,
    nearbyTextNodes: pickResult.nearbyTextNodes,
  });
}

function findSameRegionNodes(
  snapshot: ParsedGkdSnapshot,
  pickedNode: NormalizedSnapshotNode,
  isSwipeMode: boolean,
): NormalizedSnapshotNode[] {
  const visualRegion = findCompactVisualRegion(snapshot, pickedNode);

  return snapshot.nodes
    .filter((node) => node.id !== pickedNode.id)
    .filter((node) => node.attr.visibleToUser)
    .filter((node) => hasUsefulSelectorSignal(node))
    .filter((node) => sameBounds(node, pickedNode) || isInsideVisualRegion(node, visualRegion))
    .sort((a, b) => {
      // 滑动模式不把同区域的可点击/跳过节点强行排到用户所选触发节点前面。
      if (!isSwipeMode && b.attr.clickable !== a.attr.clickable) {
        return Number(b.attr.clickable) - Number(a.attr.clickable);
      }
      if (hasStableSignal(b) !== hasStableSignal(a)) {
        return Number(hasStableSignal(b)) - Number(hasStableSignal(a));
      }
      return b.attr.depth - a.attr.depth;
    })
    .slice(0, 12);
}

function markSameRegionCandidate(
  snapshot: ParsedGkdSnapshot,
  candidate: SelectorCandidate,
  node: NormalizedSnapshotNode,
  primaryPick: NodePickResult,
  visualTargetIds: Set<number>,
  clickIdsCache: WeakMap<SelectorCandidate, number[]>,
): SelectorCandidate {
  // 用户点的是图标，同框的文字标签候选会命中另一个节点。点击目标偏离用户选择时降权，
  // 让"图标 + 文字锚点"这类正确规则排到前面。
  const clickedIds = selectorClickIds(snapshot, candidate, clickIdsCache);
  const offTarget =
    clickedIds.length > 0 &&
    !isClickWithinVisualTarget(clickedIds, visualTargetIds);
  return {
    ...candidate,
    id: `same-region-${node.id}-${candidate.id}`,
    title: `同框节点 #${node.id} · ${candidate.title}`,
    rankPenalty: offTarget
      ? Math.max(candidate.rankPenalty ?? 0, SAME_REGION_OFF_TARGET_PENALTY)
      : candidate.rankPenalty ?? 0,
    debugReasons: [
      `同框节点 #${node.id} ${node.attr.name}`,
      ...(offTarget
        ? [
            `点击目标 #${clickedIds.join(",")} 与用户所选 #${primaryPick.pickedNode.id} 的视觉摞不同，排序降权`,
          ]
        : []),
      ...candidate.debugReasons,
    ],
  };
}

function dedupeCandidates(candidates: SelectorCandidate[]): SelectorCandidate[] {
  const seen = new Set<string>();
  return candidates.filter((candidate) => {
    const key = candidateDedupeKey(candidate);
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

function sortCandidates(
  snapshot: ParsedGkdSnapshot,
  candidates: SelectorCandidate[],
  visualTargetIds: Set<number>,
  pickedNodeId: number,
  pickedIsWeak: boolean,
  clickIdsCache: WeakMap<SelectorCandidate, number[]>,
  isAnchorLocked: boolean,
  isPositionMode: boolean,
): SelectorCandidate[] {
  return [...candidates].sort((a, b) => {
    const bRank = visualTargetRank(
      snapshot,
      b,
      visualTargetIds,
      pickedNodeId,
      pickedIsWeak,
      clickIdsCache,
      isAnchorLocked,
      isPositionMode,
    );
    const aRank = visualTargetRank(
      snapshot,
      a,
      visualTargetIds,
      pickedNodeId,
      pickedIsWeak,
      clickIdsCache,
      isAnchorLocked,
      isPositionMode,
    );
    if (aRank !== bRank) return aRank - bRank;
    const bTier = candidateStabilityTier(b);
    const aTier = candidateStabilityTier(a);
    if (aTier !== bTier) return aTier - bTier;
    const bScore = effectiveScore(b);
    const aScore = effectiveScore(a);
    if (bScore !== aScore) return bScore - aScore;
    if (b.risk.finalScore !== a.risk.finalScore) {
      return b.risk.finalScore - a.risk.finalScore;
    }
    if (b.baseScore !== a.baseScore) {
      return b.baseScore - a.baseScore;
    }
    return b.risk.penaltyScore - a.risk.penaltyScore;
  });
}

function candidateStabilityTier(candidate: SelectorCandidate): number {
  const baseTier = STRATEGY_STABILITY_TIER[candidate.strategyName] ?? 3;
  if (
    candidate.strategyName === "exactId" ||
    candidate.strategyName === "exactVid"
  ) {
    const conditions =
      candidate.plan.kind === "simple" ? candidate.plan.selector.conditions : [];
    const resCond = conditions.find(
      (c) => c.attr === "id" || c.attr === "vid",
    );
    const hasTextGuard = conditions.some(
      (c) => c.attr === "text" || c.attr === "desc",
    );
    const resVal = typeof resCond?.value === "string" ? resCond.value : "";
    // 混淆资源名（如 dzp、rvc、obfuscated、arg、pdd）换版本极易失效，降档让位给稳定文本
    if (isObfuscatedResourceId(resVal)) {
      return 4;
    }
    // 系统/跨包通用标题资源名（如 miui:id/alertTitle、tvTitle）且未加文本守卫时，低于具体文案
    if (
      !hasTextGuard &&
      (resVal.startsWith("android:id/") ||
        resVal.startsWith("miui:id/") ||
        isHighCollisionGenericResource(resVal))
    ) {
      return 3;
    }
  }
  return baseTier;
}

/**
 * 硬排序分组：先保证候选点的是用户所选控件所在的视觉摞，再比分数。
 * 扣分只能影响组内顺序，不能再让"点偏了但基础分很高"的候选翻到前面。
 */
function visualTargetRank(
  snapshot: ParsedGkdSnapshot,
  candidate: SelectorCandidate,
  visualTargetIds: Set<number>,
  pickedNodeId: number,
  pickedIsWeak: boolean,
  clickIdsCache: WeakMap<SelectorCandidate, number[]>,
  isAnchorLocked: boolean,
  isPositionMode: boolean,
): number {
  const clickedIds = selectorClickIds(snapshot, candidate, clickIdsCache);
  if (clickedIds.length === 0) return 9;

  const unique = clickedIds.length === 1;
  const exact = unique && clickedIds[0] === pickedNodeId;
  const insideCount = clickedIds.filter((id) => visualTargetIds.has(id)).length;
  const inside = insideCount === clickedIds.length;
  // 兜底策略（可见节点/父区域兜底）分数很低；没有稳定依据时，不让它
  // 仅凭“点的是所选节点”压过同摞里带 vid/text 的可靠候选。
  const strong = candidate.baseScore >= STRONG_TARGET_BASE_SCORE;
  const pickedNode = snapshot.nodeById.get(pickedNodeId);
  const pickedClickable = Boolean(pickedNode?.attr.clickable);
  const hasSafeClickableInVisualTarget =
    !pickedClickable &&
    Array.from(visualTargetIds).some((id) => {
      const node = snapshot.nodeById.get(id);
      return Boolean(node && isSafeClickableVisualTarget(snapshot, node));
    });

  if (!isAnchorLocked && hasSafeClickableInVisualTarget && inside && strong && unique) {
    const clickedNode = snapshot.nodeById.get(clickedIds[0]!);
    if (clickedNode && isSafeClickableVisualTarget(snapshot, clickedNode)) {
      return 0;
    }
    if (exact) return 1;
  }

  if (exact && strong && (!pickedIsWeak || isPositionMode)) return 0;
  if (inside && strong) return unique ? 1 : 2;
  if (exact) return 3;
  if (inside) return unique ? 4 : 5;
  if (insideCount > 0) return 6;
  return unique ? 7 : 8;
}

function isSafeClickableVisualTarget(
  snapshot: ParsedGkdSnapshot,
  node: NormalizedSnapshotNode,
): boolean {
  if (!node.attr.clickable || !node.attr.visibleToUser) return false;
  const screenArea = Math.max(1, snapshot.screenWidth * snapshot.screenHeight);
  if (nodeArea(node) / screenArea > 0.15) return false;
  const res = `${node.attr.id ?? ""} ${node.attr.vid ?? ""}`.toLowerCase();
  if (
    res.includes("shade") ||
    res.includes("mask") ||
    res.includes("hotarea") ||
    res.includes("hot_area") ||
    res.includes("click_area") ||
    res.includes("clickarea") ||
    res.includes("click_group")
  ) {
    return false;
  }
  return /(skip|close|cancel)/.test(res);
}

/**
 * 排序只看“选择器本身点到哪些节点”，不带 activityIds 等规则范围。
 * 规则范围只影响这条规则什么时候生效，不该影响候选之间的优劣比较；否则
 * activityIds 与快照不一致时命中集合为空，排序会退化成纯按分数排。
 */
function selectorClickIds(
  snapshot: ParsedGkdSnapshot,
  candidate: SelectorCandidate,
  cache: WeakMap<SelectorCandidate, number[]>,
): number[] {
  const cached = cache.get(candidate);
  if (cached) return cached;
  const ids = validateSelectorPlan(snapshot, candidate.plan).clickNodes.map(
    (node) => node.id,
  );
  cache.set(candidate, ids);
  return ids;
}

/** 用户选中的节点是否有可用于定位的文字/资源/可点属性。 */
function hasTargetSignal(node: NormalizedSnapshotNode): boolean {
  return Boolean(
    node.attr.text ||
      node.attr.desc ||
      node.attr.id ||
      node.attr.vid ||
      node.attr.clickable,
  );
}

function effectiveScore(candidate: SelectorCandidate): number {
  return Math.max(
    0,
    Math.min(
      140,
      candidate.risk.finalScore +
        candidate.actionPlan.rankAdjustment -
        (candidate.rankPenalty ?? 0),
    ),
  );
}

function sameBounds(
  a: NormalizedSnapshotNode,
  b: NormalizedSnapshotNode,
): boolean {
  return (
    a.attr.left === b.attr.left &&
    a.attr.top === b.attr.top &&
    a.attr.right === b.attr.right &&
    a.attr.bottom === b.attr.bottom
  );
}

function findCompactVisualRegion(
  snapshot: ParsedGkdSnapshot,
  pickedNode: NormalizedSnapshotNode,
): NormalizedSnapshotNode {
  const screenArea = snapshot.screenWidth * snapshot.screenHeight;
  const maxRegionArea = Math.max(nodeArea(pickedNode) * 16, 180000);
  let current: NormalizedSnapshotNode | undefined = pickedNode;
  let best = pickedNode;

  while (current && current.pid >= 0) {
    const parent = snapshot.nodeById.get(current.pid);
    if (!parent) break;

    const area = nodeArea(parent);
    if (area <= maxRegionArea && area / screenArea <= 0.18) {
      best = parent;
      current = parent;
      continue;
    }

    break;
  }

  return best;
}

function isInsideVisualRegion(
  node: NormalizedSnapshotNode,
  region: NormalizedSnapshotNode,
): boolean {
  if (node.id === region.id) return false;
  return (
    node.attr.left >= region.attr.left &&
    node.attr.top >= region.attr.top &&
    node.attr.right <= region.attr.right &&
    node.attr.bottom <= region.attr.bottom
  );
}

function hasUsefulSelectorSignal(node: NormalizedSnapshotNode): boolean {
  return (
    hasStableSignal(node) ||
    Boolean(node.attr.text || node.attr.desc || node.attr.clickable)
  );
}

function hasStableSignal(node: NormalizedSnapshotNode): boolean {
  return Boolean(node.attr.id || node.attr.vid);
}

function nodeArea(node: NormalizedSnapshotNode): number {
  return Math.max(0, node.attr.width) * Math.max(0, node.attr.height);
}

