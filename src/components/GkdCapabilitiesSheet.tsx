import { useEffect } from "react";
import { X } from "lucide-react";
import {
  GKD_ACTIONS,
  GKD_ATTRIBUTE_OPERATORS,
  GKD_CAPABILITIES_META,
  GKD_TEXT_MATCH_FORMS,
} from "../lib/gkdCapabilities";

export interface GkdCapabilitiesSheetProps {
  open: boolean;
  onClose: () => void;
}

export function GkdCapabilitiesSheet({
  open,
  onClose,
}: GkdCapabilitiesSheetProps) {
  useEffect(() => {
    if (!open) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        onClose();
      }
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  return (
    <div
      className="gkd-sheet-backdrop"
      role="presentation"
      onClick={onClose}
    >
      <section
        aria-label="GKD 支持能力速查"
        aria-modal="true"
        className="gkd-sheet-panel gkd-cap-sheet"
        role="dialog"
        onClick={(event) => event.stopPropagation()}
      >
        <div className="gkd-sheet-handle" aria-hidden="true" />
        <div className="gkd-sheet-head">
          <div>
            <h2>GKD 支持能力速查</h2>
            <p>
              面向官方 GKD {GKD_CAPABILITIES_META.gkdVersion} 与{" "}
              <code>@gkd-kit/selector {GKD_CAPABILITIES_META.selectorVersion}</code>
            </p>
          </div>
          <button
            aria-label="关闭支持能力速查"
            className="android-icon-button"
            type="button"
            onClick={onClose}
          >
            <X size={18} />
          </button>
        </div>

        <div className="gkd-cap-section">
          <div className="gkd-cap-heading">
            <strong>动作（{GKD_ACTIONS.length} 种）</strong>
            <span>rule.action 可用值</span>
          </div>
          <div className="gkd-cap-chips">
            {GKD_ACTIONS.map((item) => (
              <span key={item.key} className="gkd-cap-chip tone-primary">
                <code className="gkd-cap-code">{item.key}</code>
                <span className="gkd-cap-label">{item.label}</span>
              </span>
            ))}
          </div>
        </div>

        <div className="gkd-cap-section">
          <div className="gkd-cap-heading">
            <strong>选择器文本匹配（{GKD_TEXT_MATCH_FORMS.length} 种）</strong>
            <span>text / desc 常用写法</span>
          </div>
          <div className="gkd-cap-chips">
            {GKD_TEXT_MATCH_FORMS.map((item) => (
              <span
                key={item.operator}
                className={`gkd-cap-chip ${
                  item.fastQuerySupported ? "tone-success" : "tone-warn"
                }`}
              >
                <code className="gkd-cap-code">{item.operator}</code>
                <span className="gkd-cap-label">{item.label}</span>
              </span>
            ))}
          </div>
        </div>

        <div className="gkd-cap-section">
          <div className="gkd-cap-heading">
            <strong>属性操作符（{GKD_ATTRIBUTE_OPERATORS.length} 个）</strong>
            <span>节点属性条件判断</span>
          </div>
          <div className="gkd-cap-chips">
            {GKD_ATTRIBUTE_OPERATORS.map((item) => (
              <span key={item.operator} className="gkd-cap-chip tone-neutral">
                <code className="gkd-cap-code">{item.operator}</code>
                <span className="gkd-cap-label">{item.label}</span>
              </span>
            ))}
          </div>
        </div>
      </section>
    </div>
  );
}
