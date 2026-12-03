import { useEffect } from "react";
import { Check, Monitor, Moon, Sun, X } from "lucide-react";
import {
  THEME_PRESETS,
  setColorMode,
  setThemePreset,
  type ColorModePreference,
  type ResolvedAppearance,
} from "../lib/appearance";

export interface AppearanceSheetProps {
  open: boolean;
  appearance: ResolvedAppearance;
  onClose: () => void;
}

const COLOR_MODE_OPTIONS: ReadonlyArray<{
  id: ColorModePreference;
  label: string;
  Icon: typeof Sun;
}> = [
  { id: "light", label: "浅色", Icon: Sun },
  { id: "dark", label: "深色", Icon: Moon },
  { id: "system", label: "跟随系统", Icon: Monitor },
];

export function AppearanceSheet({
  open,
  appearance,
  onClose,
}: AppearanceSheetProps) {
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

  const currentPreset = appearance.state.preset;
  const currentColorMode = appearance.state.colorMode;
  const isCyberpunk = currentPreset === "cyberpunk";

  return (
    <div
      className="gkd-sheet-backdrop"
      role="presentation"
      onClick={onClose}
    >
      <section
        aria-label="主题外观"
        aria-modal="true"
        className="gkd-sheet-panel"
        role="dialog"
        onClick={(event) => event.stopPropagation()}
      >
        <div className="gkd-sheet-handle" aria-hidden="true" />
        <div className="gkd-sheet-head">
          <h2>主题外观</h2>
          <button
            aria-label="关闭外观设置"
            className="android-icon-button"
            type="button"
            onClick={onClose}
          >
            <X size={18} />
          </button>
        </div>

        <div className="gkd-preset-grid" role="group" aria-label="视觉预设列表">
          {THEME_PRESETS.map((preset) => {
            const active = currentPreset === preset.id;
            return (
              <button
                key={preset.id}
                aria-pressed={active}
                className={`gkd-preset-tile${active ? " active" : ""}`}
                type="button"
                onClick={() => {
                  setThemePreset(preset.id);
                }}
              >
                <span
                  aria-hidden="true"
                  className="gkd-preset-swatch"
                  style={{ background: preset.swatch }}
                >
                  {active && <Check size={13} strokeWidth={2.8} />}
                </span>
                <span className="gkd-preset-meta">
                  <strong>{preset.name}</strong>
                </span>
              </button>
            );
          })}
        </div>

        <div className="gkd-mode-section">
          <div className="gkd-mode-copy">
            <strong>明暗模式</strong>
            {isCyberpunk && <span>固定深色</span>}
          </div>
          <div
            aria-label="明暗模式切换"
            className="gkd-mode-segment"
            role="group"
          >
            {COLOR_MODE_OPTIONS.map(({ id, label, Icon }) => {
              const disabled = isCyberpunk;
              const active = isCyberpunk ? id === "dark" : currentColorMode === id;
              return (
                <button
                  key={id}
                  aria-pressed={active}
                  className={active ? "active" : ""}
                  disabled={disabled}
                  type="button"
                  onClick={() => {
                    if (!disabled) {
                      setColorMode(id);
                    }
                  }}
                >
                  <Icon size={14} />
                  <span>{label}</span>
                </button>
              );
            })}
          </div>
        </div>
      </section>
    </div>
  );
}
