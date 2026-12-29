import type { ParsedGkdSnapshot } from "../types/gkdSnapshot";
import type { AppRuleDraft, RuleDraft, SelectorValidation } from "../types/ruleDraft";
import {
  evaluatePositionGuardrails,
  withDeterministicRandom,
} from "./clickPosition";
import {
  validateAiCandidateAgainstSnapshot,
  validateAppRuleAgainstSnapshot,
} from "./selectorMatcher";
import { evaluateGkdPosition, evaluateGkdSwipeArg } from "./swipeExpression";
import { buildCoordinateEnv } from "./swipeGuardrails";

export type MultiSnapshotExpectation = "positive" | "negative";

/** 只保存当前会话内的身份和预期；快照节点与截图 URL 留在运行态。 */
export interface MultiSnapshotSample {
  id: number;
  appId: string;
  expectation: MultiSnapshotExpectation;
  sourceLabel: string;
  nodeCount: number;
}

export interface MultiSnapshotValidationRun {
  token: number;
  appKey: string;
}

export interface SnapshotResourceOwner {
  screenshotUrl: string;
  ownedUrl: boolean;
}

export type MultiSnapshotVerdict = "pass" | "fail" | "unknown";

export interface MultiSnapshotValidationResult {
  sample: MultiSnapshotSample;
  validation: SelectorValidation | null;
  /** Core 返回的逐规则结果，只用于解释正反例。 */
  rules: SelectorValidation[];
  verdict: MultiSnapshotVerdict;
  message: string;
  targets: SelectorValidation["clickNodes"];
  isCurrent: boolean;
}

export function toMultiSnapshotSampleMetadata(
  snapshot: ParsedGkdSnapshot,
  expectation: MultiSnapshotExpectation,
  sourceLabel: string,
): MultiSnapshotSample {
  return {
    id: snapshot.id,
    appId: snapshot.appId,
    expectation,
    sourceLabel,
    nodeCount: snapshot.nodes.length,
  };
}

export function evaluateMultiSnapshotSample({
  sample,
  snapshot,
  app,
  run,
  currentRun,
}: {
  sample: MultiSnapshotSample;
  snapshot: ParsedGkdSnapshot;
  app: AppRuleDraft;
  run: MultiSnapshotValidationRun;
  currentRun?: MultiSnapshotValidationRun;
}): MultiSnapshotValidationResult {
  const isCurrent = !currentRun || isCurrentMultiSnapshotValidation(run, currentRun);
  const identityMatches =
    snapshot.id === sample.id &&
    snapshot.appId === sample.appId &&
    app.id === sample.appId;
  const ruleValidations =
    identityMatches
      ? validateAppRuleAgainstSnapshot(snapshot, app)
      : null;
  if (!isCurrent) {
    return {
      sample,
      validation: null,
      rules: [],
      verdict: "unknown",
      message: "规则已变化或验证已切换，旧结果已丢弃。",
      targets: [],
      isCurrent: false,
    };
  }
  if (!ruleValidations?.length) {
    return {
      sample,
      validation: null,
      rules: [],
      verdict: "unknown",
      message:
        identityMatches
          ? "规则没有可验证的规则项。"
          : "快照身份与样例不一致，无法验证。",
      targets: [],
      isCurrent: true,
    };
  }

  // App 级命中/未知/无效只采用 core 聚合；逐规则结果仅供逐张判定。
  const validation = validateAiCandidateAgainstSnapshot(
    {
      app,
      id: "multi-snapshot",
      title: "多快照验证",
      summary: "",
      risk: "",
    },
    snapshot,
  );
  const status = validation.status ?? "invalid";
  const knownNegativeTargets = ruleValidations
    .filter((result) => result.status === "satisfied")
    .flatMap((result) => result.clickNodes);
  let verdict = classifyVerdict(sample.expectation, status, ruleValidations);
  let message = describeVerdict(sample.expectation, status, verdict);
  const swipeFailure =
    sample.expectation === "positive"
      ? findSwipeTrajectoryFailure(app, snapshot, ruleValidations)
      : null;
  const positionCheck =
    !swipeFailure && sample.expectation === "positive"
      ? findClickPositionFailure(app, snapshot, ruleValidations)
      : null;
  if (swipeFailure) {
    verdict = "fail";
    message = swipeFailure;
  } else if (positionCheck?.failure) {
    verdict = "fail";
    message = positionCheck.failure;
  } else if (positionCheck?.softWarning && verdict === "pass") {
    message = `${message} ${positionCheck.softWarning}`;
  }
  return {
    sample,
    validation,
    rules: ruleValidations,
    verdict,
    message,
    targets:
      sample.expectation === "negative"
        ? knownNegativeTargets.length > 0
          ? uniqueClickNodes(knownNegativeTargets)
          : []
        : verdict === "pass"
          ? validation.clickNodes
          : [],
    isCurrent: true,
  };
}

/** 每个样例请求携带生成时的 appKey；只有同一规则内容的最新 token 可回写。 */
export function isCurrentMultiSnapshotValidation(
  responseRun: MultiSnapshotValidationRun,
  currentRun: MultiSnapshotValidationRun,
): boolean {
  return (
    responseRun.token === currentRun.token &&
    responseRun.appKey === currentRun.appKey
  );
}

/** 只释放组件从 loadSnapshot 得到的资源；父组件的当前快照始终为 ownedUrl=false。 */
export function releaseSnapshotResource(
  resource: SnapshotResourceOwner,
  revoke: (url: string) => void = URL.revokeObjectURL,
): void {
  if (resource.ownedUrl) revoke(resource.screenshotUrl);
}

/**
 * 正例快照命中滑动触发节点后，按当前快照分辨率求值 swipeArg：
 * 求值失败或起终点越界时返回明确失败原因，供跨分辨率验界判定为 fail。
 */
function findSwipeTrajectoryFailure(
  app: AppRuleDraft,
  snapshot: ParsedGkdSnapshot,
  ruleValidations: SelectorValidation[],
): string | null {
  const contexts: Array<{ group: AppRuleDraft["groups"][number]; rule: RuleDraft }> = [];
  app.groups.forEach((group) => {
    group.rules.forEach((rule) => contexts.push({ group, rule }));
  });
  if (contexts.length !== ruleValidations.length) return null;

  for (let i = 0; i < ruleValidations.length; i += 1) {
    const result = ruleValidations[i];
    if (result.status !== "satisfied" || result.clickNodes.length === 0) continue;
    const context = contexts[i];
    const effective = { ...context.group, ...context.rule };
    if (effective.action !== "swipe" && !effective.swipeArg) continue;
    const swipeArg = context.rule.swipeArg ?? context.group.swipeArg;
    if (!swipeArg) {
      return "触发节点命中，但滑动轨迹在当前快照分辨率下越界或表达式求值失败（缺少 swipeArg）";
    }
    const env = buildCoordinateEnv(snapshot, result.clickNodes[0]);
    const evaluation = evaluateGkdSwipeArg(swipeArg, env);
    if (!evaluation.ok) {
      return `触发节点命中，但滑动轨迹在当前快照分辨率下越界或表达式求值失败（${evaluation.error}）`;
    }
    if (!evaluation.inBounds) {
      const startText = `起点 ${Math.round(evaluation.startX)},${Math.round(evaluation.startY)}`;
      const endText = `终点 ${Math.round(evaluation.endX)},${Math.round(evaluation.endY)}`;
      const outPart =
        !evaluation.startInBounds && !evaluation.endInBounds
          ? `${startText} 与 ${endText}`
          : !evaluation.startInBounds
            ? startText
            : endText;
      return `触发节点命中，但滑动轨迹在当前快照分辨率下越界或表达式求值失败（${outPart} 超出屏幕 ${snapshot.screenWidth}×${snapshot.screenHeight}）`;
    }
  }
  return null;
}

interface ClickPositionValidationCheck {
  failure: string | null;
  softWarning: string | null;
}

/**
 * 正例快照命中点击偏移锚点节点后，按当前快照分辨率与命中锚点边界求值规则级 position：
 * - 求值失败（除零/非有限/语法错）或超出屏幕物理边界时判 fail 并给出清晰坐标与屏幕尺寸提示；
 * - 未出屏但落点命中危险 CTA 或广告热区控件时返回漂移软警示说明。
 */
function findClickPositionFailure(
  app: AppRuleDraft,
  snapshot: ParsedGkdSnapshot,
  ruleValidations: SelectorValidation[],
): ClickPositionValidationCheck {
  const contexts: Array<{ group: AppRuleDraft["groups"][number]; rule: RuleDraft }> = [];
  app.groups.forEach((group) => {
    group.rules.forEach((rule) => contexts.push({ group, rule }));
  });
  if (contexts.length !== ruleValidations.length) {
    return { failure: null, softWarning: null };
  }

  let softWarning: string | null = null;

  for (let i = 0; i < ruleValidations.length; i += 1) {
    const result = ruleValidations[i];
    if (result.status !== "satisfied" || result.clickNodes.length === 0) continue;
    const context = contexts[i];
    if (context.rule.action === "swipe" || context.rule.swipeArg) continue;
    const position = context.rule.position;
    if (!position) continue;

    const anchorNode = result.clickNodes[0];
    const env = withDeterministicRandom(buildCoordinateEnv(snapshot, anchorNode));
    const evaluation = evaluateGkdPosition(position, env);
    if (!evaluation.ok) {
      return {
        failure: `锚点节点命中，但点击偏移坐标在当前快照分辨率下求值失败（${evaluation.error}）`,
        softWarning: null,
      };
    }
    if (!evaluation.inBounds) {
      return {
        failure: `锚点节点命中，但点击偏移落点越界（落点 ${Math.round(evaluation.x)},${Math.round(evaluation.y)} 超出屏幕 ${snapshot.screenWidth}×${snapshot.screenHeight}）`,
        softWarning: null,
      };
    }

    const report = evaluatePositionGuardrails({
      position,
      snapshot,
      anchorNode,
      rule: context.rule,
      group: context.group,
    });
    const ctaWarning = report.softWarnings.find(
      (warning) => warning.code === "dangerous-cta-at-point",
    );
    if (ctaWarning && !softWarning) {
      softWarning = `跨分辨率漂移警示：${ctaWarning.reason}`;
    }
  }

  return { failure: null, softWarning };
}

function classifyVerdict(
  expectation: MultiSnapshotExpectation,
  status: NonNullable<SelectorValidation["status"]>,
  ruleValidations: SelectorValidation[],
): MultiSnapshotVerdict {
  const hasKnownMatch = ruleValidations.some(
    (result) => result.status === "satisfied" && result.clickNodes.length > 0,
  );
  if (expectation === "negative") {
    return hasKnownMatch ? "fail" : status === "unsatisfied" ? "pass" : "unknown";
  }
  if (
    status === "partial" ||
    status === "invalid" ||
    ruleValidations.some(
      (result) => result.status === "partial" || result.status === "invalid",
    )
  ) return "unknown";
  return status === "satisfied" ? "pass" : "fail";
}

function uniqueClickNodes(
  nodes: SelectorValidation["clickNodes"],
): SelectorValidation["clickNodes"] {
  const seen = new Set<number>();
  return nodes.filter((node) => {
    if (seen.has(node.id)) return false;
    seen.add(node.id);
    return true;
  });
}

function describeVerdict(
  expectation: MultiSnapshotExpectation,
  status: NonNullable<SelectorValidation["status"]>,
  verdict: MultiSnapshotVerdict,
): string {
  if (expectation === "negative" && verdict === "fail") {
    return status === "partial" || status === "invalid"
      ? "反例存在已知误命中，不应匹配；其他规则未完整验证。"
      : "反例存在已知误命中，不应匹配。";
  }
  if (status === "partial") {
    return "静态信息不足，无法完整确认是否符合预期。";
  }
  if (status === "invalid") {
    return "规则存在非法或不可解析内容，需要修正后再验证。";
  }
  if (expectation === "positive") {
    return verdict === "pass" ? "正例按预期命中，需要匹配。" : "正例未命中，需要匹配。";
  }
    return verdict === "pass" ? "反例未被误触，符合预期。" : "反例被误触，不应匹配。";
}
