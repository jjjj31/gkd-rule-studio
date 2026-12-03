import type { ReactNode } from "react";
import { ListChecks, Pencil, X } from "lucide-react";

export interface SnapshotSelectionBarProps {
  selectedCount: number;
  openMode: "none" | "single" | "flow";
  opening: boolean;
  canRename: boolean;
  onOpenWorkspace: () => void;
  onRename?: () => void;
  onClearSelection: () => void;
  /** 预留社区 PR 扩展插槽（如删除快照、截图编辑打码等） */
  extraActions?: ReactNode;
}

export function SnapshotSelectionBar({
  selectedCount,
  openMode,
  opening,
  canRename,
  onOpenWorkspace,
  onRename,
  onClearSelection,
  extraActions,
}: SnapshotSelectionBarProps) {
  if (selectedCount <= 0 || openMode === "none") return null;

  const openLabel = opening
    ? "打开中…"
    : openMode === "flow"
      ? `打开工作区 (${selectedCount} 步)`
      : "打开工作区（单步）";

  return (
    <aside
      aria-label="快照多选操作栏"
      className="gkd-selection-bar"
    >
      <div className="gkd-selection-bar-top">
        <strong>已选 {selectedCount} 项快照</strong>
      </div>
      <div className="gkd-selection-bar-actions">
        <button
          className="android-button android-button-primary gkd-selection-open-btn"
          disabled={opening}
          type="button"
          onClick={onOpenWorkspace}
        >
          <ListChecks size={15} />
          <span>{openLabel}</span>
        </button>
        <button
          aria-label="重命名选中快照"
          className="android-button"
          disabled={!canRename || opening || !onRename}
          title={canRename ? "重命名选中快照" : "仅单选时支持重命名"}
          type="button"
          onClick={onRename}
        >
          <Pencil size={14} />
          <span>重命名</span>
        </button>
        {extraActions}
        <button
          aria-label="取消选择"
          className="android-button gkd-selection-clear-btn"
          disabled={opening}
          type="button"
          onClick={onClearSelection}
        >
          <X size={14} />
          <span>取消</span>
        </button>
      </div>
    </aside>
  );
}
