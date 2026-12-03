import type { SelectorCandidate, SelectorPlan, SimpleSelector } from "../types/ruleDraft";

export type CandidateFilterCategory = "all" | "text" | "id" | "variant";

export interface CandidateFilterCounts {
  all: number;
  text: number;
  id: number;
  variant: number;
}

export const CANDIDATE_FILTER_OPTIONS: ReadonlyArray<{
  id: CandidateFilterCategory;
  label: string;
}> = [
  { id: "all", label: "全部" },
  { id: "text", label: "文本" },
  { id: "id", label: "资源 ID" },
  { id: "variant", label: "写法变体" },
];

const TEXT_STRATEGIES = new Set<SelectorCandidate["strategyName"]>([
  "exactDesc",
  "exactTextWithContext",
  "textSkipGuarded",
  "clickParentDirectChildText",
  "negativeActionVariantUnion",
  "adContainerSkipFallback",
]);

const ID_STRATEGIES = new Set<SelectorCandidate["strategyName"]>([
  "stableResourceSemantic",
  "exactVid",
  "exactId",
  "clickParentByChildIdVid",
]);

const VARIANT_STRATEGIES = new Set<SelectorCandidate["strategyName"]>([
  "clickParentDirectChildText",
  "clickParentByChildIdVid",
  "simpleSiblingCancelVsCTA",
  "simpleContextRelation",
  "ambiguousTargetNarrowing",
  "structuralTargetFallback",
  "adContainerSkipFallback",
  "clickableAncestorFallback",
  "visibleNodeFallback",
  "negativeActionVariantUnion",
]);

function collectPlanSelectors(plan: SelectorPlan): SimpleSelector[] {
  switch (plan.kind) {
    case "simple":
      return [plan.selector];
    case "parentChild":
      return [plan.parent, plan.child];
    case "sibling":
      return [plan.target, plan.neighbor];
    case "contextSibling":
    case "matchesChain":
      return [plan.context, plan.target];
    case "ancestorDescendant":
      return [plan.ancestor, plan.descendant];
  }
}

function stripQuotedLiterals(selector: string): string {
  return selector
    .replace(/"(?:\\.|[^"\\])*"/g, '""')
    .replace(/'(?:\\.|[^'\\])*'/g, "''")
    .replace(/`(?:\\.|[^`\\])*`/g, "``");
}

function stripBracketBlocks(unquotedSelector: string): string {
  let result = "";
  let depth = 0;
  for (let i = 0; i < unquotedSelector.length; i += 1) {
    const ch = unquotedSelector[i];
    if (ch === "[") {
      depth += 1;
      continue;
    }
    if (ch === "]") {
      depth = Math.max(0, depth - 1);
      continue;
    }
    if (depth === 0) {
      result += ch;
    }
  }
  return result;
}

function hasTextAttrInPlan(plan: SelectorPlan): boolean {
  return collectPlanSelectors(plan).some((sel) =>
    sel.conditions.some(
      (cond) =>
        cond.attr === "text" ||
        cond.attr === "desc" ||
        cond.attr === "text.length",
    ),
  );
}

function hasIdAttrInPlan(plan: SelectorPlan): boolean {
  return collectPlanSelectors(plan).some((sel) =>
    sel.conditions.some((cond) => cond.attr === "id" || cond.attr === "vid"),
  );
}

function hasCombinatorInSelector(selector: string): boolean {
  const unquoted = stripQuotedLiterals(selector);
  if (unquoted.includes("||")) {
    return true;
  }
  const skeleton = stripBracketBlocks(unquoted);
  return (
    skeleton.includes(">") ||
    skeleton.includes("+") ||
    skeleton.includes("<<") ||
    skeleton.includes("@") ||
    /(?:^|\s)-(?:\s|\d|$)/.test(skeleton)
  );
}

export function classifyCandidateCategories(
  candidate: SelectorCandidate,
): Set<CandidateFilterCategory> {
  const categories = new Set<CandidateFilterCategory>(["all"]);
  const selectorList = [
    ...(candidate.rule.matches ?? []),
    ...(candidate.rule.anyMatches ?? []),
  ];
  const combinedSelectors = selectorList.join("\n");
  const unquotedCombined = stripQuotedLiterals(combinedSelectors);
  const title = candidate.title ?? "";

  const isText =
    /\[\s*(?:text|desc)\b/i.test(unquotedCombined) ||
    /\b(?:text|desc)\s*(?:=|!=|\^=|\$=|\*=|~=|\|\|)/i.test(unquotedCombined) ||
    hasTextAttrInPlan(candidate.plan) ||
    TEXT_STRATEGIES.has(candidate.strategyName) ||
    /文本|跳过|倒计时|描述/.test(title);

  const isId =
    /\[\s*(?:id|vid)\b/i.test(unquotedCombined) ||
    /\b(?:id|vid)\s*(?:=|!=|\^=|\$=|\*=|~=)/i.test(unquotedCombined) ||
    hasIdAttrInPlan(candidate.plan) ||
    ID_STRATEGIES.has(candidate.strategyName) ||
    /资源|\bvid\b|\bid\b/i.test(title);

  const isVariant =
    candidate.plan.kind !== "simple" ||
    (candidate.rule.matches?.length ?? 0) > 1 ||
    (candidate.rule.anyMatches?.length ?? 0) > 0 ||
    (candidate.rule.excludeMatches?.length ?? 0) > 0 ||
    selectorList.some(hasCombinatorInSelector) ||
    VARIANT_STRATEGIES.has(candidate.strategyName);

  if (isText) categories.add("text");
  if (isId) categories.add("id");
  if (isVariant) categories.add("variant");

  return categories;
}

export function matchesCandidateFilter(
  candidate: SelectorCandidate,
  filter: CandidateFilterCategory,
): boolean {
  if (filter === "all") return true;
  return classifyCandidateCategories(candidate).has(filter);
}

export function filterCandidates(
  candidates: readonly SelectorCandidate[],
  filter: CandidateFilterCategory,
): SelectorCandidate[] {
  if (filter === "all") return [...candidates];
  return candidates.filter((candidate) => matchesCandidateFilter(candidate, filter));
}

export function countCandidateFilters(
  candidates: readonly SelectorCandidate[],
): CandidateFilterCounts {
  const counts: CandidateFilterCounts = {
    all: candidates.length,
    text: 0,
    id: 0,
    variant: 0,
  };

  for (const candidate of candidates) {
    const categories = classifyCandidateCategories(candidate);
    if (categories.has("text")) counts.text += 1;
    if (categories.has("id")) counts.id += 1;
    if (categories.has("variant")) counts.variant += 1;
  }

  return counts;
}
