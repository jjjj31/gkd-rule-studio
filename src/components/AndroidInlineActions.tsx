import type { InlineRuleTestItem, InlineTestStatus } from "../lib/inlineRuleTesting";

export function inlineStatusLabel(status: InlineTestStatus): string {
  const labels: Record<InlineTestStatus, string> = {
    idle: "未测试",
    testing: "测试中",
    tested: "已测试",
    ended: "已结束",
    valid: "有效",
    invalid: "无效",
    mistouch: "误触",
    other: "其他",
  };
  return labels[status];
}

export function renderInlineCandidateActions({
  item,
  imported = false,
  importing = false,
  feedbackActions,
  targetLabel,
  onStart,
  onEnd,
  onMark,
  onImport,
}: {
  item: InlineRuleTestItem | null;
  imported?: boolean;
  importing?: boolean;
  feedbackActions: boolean;
  targetLabel: string;
  onStart: () => void;
  onEnd: (itemId: string) => void;
  onMark: (
    itemId: string,
    status: Exclude<InlineTestStatus, "idle" | "testing">,
  ) => void;
  onImport: (item: InlineRuleTestItem) => void;
}) {
  if (!item || item.status === "idle") {
    return (
      <button
        className="android-candidate-add"
        type="button"
        onClick={(event) => {
          event.stopPropagation();
          onStart();
        }}
      >
        {targetLabel}
      </button>
    );
  }

  if (item.status === "testing") {
    if (!feedbackActions) {
      return (
        <button
          className="android-candidate-detail"
          type="button"
          onClick={(event) => {
            event.stopPropagation();
            onEnd(item.id);
          }}
        >
          结束测试
        </button>
      );
    }
    return (
      <>
        <button
          className="android-candidate-add"
          type="button"
          onClick={(event) => {
            event.stopPropagation();
            onMark(item.id, "valid");
          }}
        >
          有效
        </button>
        <button
          className="android-candidate-detail"
          type="button"
          onClick={(event) => {
            event.stopPropagation();
            onMark(item.id, "invalid");
          }}
        >
          无效
        </button>
        <button
          className="android-candidate-detail"
          type="button"
          onClick={(event) => {
            event.stopPropagation();
            onEnd(item.id);
          }}
        >
          结束
        </button>
      </>
    );
  }

  const isImported = imported || Boolean(item.importedAt);

  return (
    <>
      <button
        className="android-candidate-detail"
        disabled={importing}
        type="button"
        onClick={(event) => {
          event.stopPropagation();
          onStart();
        }}
      >
        重新测试
      </button>
      {feedbackActions && item.status === "tested" && (
        <>
          <button
            className="android-candidate-detail"
            disabled={importing}
            type="button"
            onClick={(event) => {
              event.stopPropagation();
              onMark(item.id, "valid");
            }}
          >
            有效
          </button>
          <button
            className="android-candidate-detail"
            disabled={importing}
            type="button"
            onClick={(event) => {
              event.stopPropagation();
              onMark(item.id, "invalid");
            }}
          >
            无效
          </button>
        </>
      )}
      <button
        className="android-candidate-add"
        disabled={!item.canImport || isImported || importing}
        type="button"
        onClick={(event) => {
          event.stopPropagation();
          onImport(item);
        }}
      >
        {isImported ? "已导入" : importing ? "导入中…" : "导入"}
      </button>
    </>
  );
}
