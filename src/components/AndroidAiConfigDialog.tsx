import {
  forwardRef,
  useEffect,
  useImperativeHandle,
  useRef,
  useState,
} from "react";
import {
  Check,
  Copy,
  Eye,
  EyeOff,
  KeyRound,
  ListChecks,
  RefreshCw,
  Trash2,
  X,
} from "lucide-react";
import {
  AI_THINKING_LEVEL_OPTIONS,
  fetchAiModels,
  normalizeAiConfig,
  type AiModelConfig,
  type AiModelProfile,
} from "../lib/aiModel";
import { copyTextToClipboard } from "../lib/clipboard";
import { redactSecrets } from "../lib/secretRedaction";
import {
  DEFAULT_AI_AUTO_TUNE_FIELDS,
  createEmptyAiModelConfig,
  formatAiError,
  normalizeAiDraftConfig,
  type AiUiMessage,
} from "./AndroidAiShared";

export interface AndroidAiConfigDialogHandle {
  dismissModelPicker: () => boolean;
}

export interface AndroidAiConfigDialogProps {
  profiles: AiModelProfile[];
  activeProfileId: string;
  loading: boolean;
  message: AiUiMessage | null;
  onChangeDraft: (config: AiModelConfig) => void;
  onSaveProfile: (profile: AiModelProfile) => void;
  onSelectProfile: (profileId: string) => void;
  onDeleteProfile: (profileId: string) => void;
  onClearCurrent: (profile: AiModelProfile) => void;
  onShowMessage: (text: string) => void;
  onShowError: (text: string) => void;
  onTestConfig: (config: AiModelConfig) => void;
  onDismissMessage: () => void;
  onModelPickerOpenChange?: (open: boolean) => void;
  onClose: () => void;
}

/**
 * 为内嵌模型选择器绑定 Escape 关闭监听，并返回对称卸载函数。
 */
export function attachModelPickerEscapeListener(
  target: Pick<Window, "addEventListener" | "removeEventListener">,
  onDismiss: () => void,
): () => void {
  const handleKeyDown = (event: KeyboardEvent) => {
    if (event.key !== "Escape") return;
    event.preventDefault();
    event.stopPropagation();
    onDismiss();
  };
  target.addEventListener("keydown", handleKeyDown as EventListener);
  return () => {
    target.removeEventListener("keydown", handleKeyDown as EventListener);
  };
}

/** 内置 AI 模型配置弹窗（含多配置切换、模型拉取与可搜索选择浮层）。 */
export const AndroidAiConfigDialog = forwardRef<
  AndroidAiConfigDialogHandle,
  AndroidAiConfigDialogProps
>(function AndroidAiConfigDialog(
  {
    profiles,
    activeProfileId,
    loading,
    message,
    onChangeDraft,
    onSaveProfile,
    onSelectProfile,
    onDeleteProfile,
    onClearCurrent,
    onShowMessage,
    onShowError,
    onTestConfig,
    onDismissMessage,
    onModelPickerOpenChange,
    onClose,
  },
  ref,
) {
  const NEW_PROFILE_ID_PREFIX = "ai-profile-new-";
  const activeProfile = profiles.find((profile) => profile.id === activeProfileId) ?? profiles[0];
  const [draft, setDraft] = useState<AiModelProfile>(
    activeProfile ?? {
      id: `ai-profile-${Date.now()}`,
      name: "",
      config: normalizeAiConfig({}),
    },
  );
  const [showKey, setShowKey] = useState(false);
  const [modelOptions, setModelOptions] = useState<string[]>([]);
  const [modelPickerOpen, setModelPickerOpen] = useState(false);
  const [modelSearchQuery, setModelSearchQuery] = useState("");
  const [modelsLoading, setModelsLoading] = useState(false);
  const [copiedMessage, setCopiedMessage] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<
    Partial<Record<"baseURL" | "apiKey" | "model", string>>
  >({});
  const baseURLInputRef = useRef<HTMLInputElement | null>(null);
  const apiKeyInputRef = useRef<HTMLInputElement | null>(null);
  const modelInputRef = useRef<HTMLInputElement | null>(null);
  const draftIsNewProfile = !profiles.some((profile) => profile.id === draft.id);
  const modelPickerVisible = modelPickerOpen && modelOptions.length > 0;
  const modelPickerVisibleRef = useRef(false);
  modelPickerVisibleRef.current = modelPickerVisible;
  const onModelPickerOpenChangeRef = useRef(onModelPickerOpenChange);
  onModelPickerOpenChangeRef.current = onModelPickerOpenChange;

  useImperativeHandle(
    ref,
    () => ({
      dismissModelPicker() {
        if (!modelPickerVisibleRef.current) return false;
        modelPickerVisibleRef.current = false;
        setModelPickerOpen(false);
        return true;
      },
    }),
    [],
  );

  useEffect(() => {
    onModelPickerOpenChangeRef.current?.(modelPickerVisible);
  }, [modelPickerVisible]);

  useEffect(
    () => () => {
      onModelPickerOpenChangeRef.current?.(false);
    },
    [],
  );

  useEffect(() => {
    if (!modelPickerVisible) return;
    return attachModelPickerEscapeListener(window, () => setModelPickerOpen(false));
  }, [modelPickerVisible]);

  useEffect(() => {
    if (!activeProfile) return;
    setDraft(activeProfile);
    setModelOptions([]);
    setModelPickerOpen(false);
    setModelSearchQuery("");
    setFieldErrors({});
  }, [activeProfile?.id]);

  function dismissTransientNoticeOnFocus(): void {
    if (message && !message.isError) {
      onDismissMessage();
    }
  }

  function clearFieldError(field: "baseURL" | "apiKey" | "model"): void {
    setFieldErrors((current) => {
      if (!current[field]) return current;
      const next = { ...current };
      delete next[field];
      return next;
    });
  }

  function validateRequiredFields(
    fields: Array<"baseURL" | "apiKey" | "model">,
  ): boolean {
    const messages = {
      baseURL: "请填写 Base URL，例如 https://api.openai.com/v1",
      apiKey: "请填写 API Key",
      model: "请填写模型名称，或点击右侧按钮拉取模型列表",
    };
    const refs = {
      baseURL: baseURLInputRef,
      apiKey: apiKeyInputRef,
      model: modelInputRef,
    };
    const nextErrors: Partial<Record<"baseURL" | "apiKey" | "model", string>> = {};
    for (const field of fields) {
      if (!draft.config[field].trim()) nextErrors[field] = messages[field];
    }
    setFieldErrors(nextErrors);
    const firstInvalid = fields.find((field) => nextErrors[field]);
    if (firstInvalid) {
      refs[firstInvalid].current?.focus();
      return false;
    }
    return true;
  }

  function updateDraftConfig(patch: Partial<AiModelConfig>): void {
    if (patch.baseURL !== undefined) clearFieldError("baseURL");
    if (patch.apiKey !== undefined) clearFieldError("apiKey");
    if (patch.model !== undefined) clearFieldError("model");
    const nextBaseURL = patch.baseURL ?? draft.config.baseURL;
    const nextModel = patch.model ?? draft.config.model;
    const targetChanged =
      nextBaseURL !== draft.config.baseURL || nextModel !== draft.config.model;
    const thinkingChanged =
      patch.thinkingLevel !== undefined &&
      patch.thinkingLevel !== draft.config.thinkingLevel;
    const nextPatch: Partial<AiModelConfig> = {
      ...patch,
      ...(thinkingChanged ? { thinkingUnsupported: false } : {}),
      ...(targetChanged ? DEFAULT_AI_AUTO_TUNE_FIELDS : {}),
    };
    const nextDraft = {
      ...draft,
      config: normalizeAiDraftConfig({
        ...draft.config,
        ...nextPatch,
      }),
    };
    setDraft(nextDraft);
    onChangeDraft(nextDraft.config);
  }

  function createNewProfile(): void {
    const nextDraft: AiModelProfile = {
      id: `${NEW_PROFILE_ID_PREFIX}${Date.now()}`,
      name: "",
      config: createEmptyAiModelConfig(),
    };
    setDraft(nextDraft);
    setFieldErrors({});
    onChangeDraft(nextDraft.config);
  }

  function clearCurrentDraft(): void {
    const nextDraft: AiModelProfile = {
      ...draft,
      config: createEmptyAiModelConfig(draft.config),
    };
    setDraft(nextDraft);
    setFieldErrors({});
    onChangeDraft(nextDraft.config);
    onClearCurrent(nextDraft);
  }

  async function loadModelOptions(): Promise<void> {
    if (!validateRequiredFields(["baseURL", "apiKey"])) return;
    if (document.activeElement && typeof (document.activeElement as HTMLElement).blur === "function") {
      (document.activeElement as HTMLElement).blur();
    }
    setModelsLoading(true);
    try {
      const models = await fetchAiModels(draft.config);
      setModelOptions(models);
      if (models.length === 0) {
        onShowMessage("服务商没有返回可用模型");
      } else {
        setModelSearchQuery("");
        setModelPickerOpen(true);
        onDismissMessage();
      }
    } catch (cause) {
      onShowError(formatAiError(cause, draft.config.apiKey));
    } finally {
      setModelsLoading(false);
    }
  }

  return (
    <div className="android-dialog-backdrop" role="presentation">
      <section aria-modal="true" className="android-dialog" role="dialog">
        <div className="android-dialog-head">
          <div>
            <h2>模型配置</h2>
          </div>
          <button
            aria-label="关闭"
            className="android-icon-button"
            type="button"
            onClick={onClose}
          >
            ×
          </button>
        </div>
        <div className="android-ai-profile-list">
          {profiles.map((profile) => (
            <button
              key={profile.id}
              className={[
                "android-ai-profile-chip",
                profile.id === draft.id ? "android-ai-profile-active" : "",
              ]
                .filter(Boolean)
                .join(" ")}
              type="button"
              onClick={() => {
                setDraft(profile);
                setFieldErrors({});
                onChangeDraft(profile.config);
                onSelectProfile(profile.id);
              }}
            >
              <strong>{profile.name}</strong>
              <span>{profile.config.model}</span>
            </button>
          ))}
          <button
            className={[
              "android-ai-profile-chip",
              draftIsNewProfile ? "android-ai-profile-active" : "",
            ]
              .filter(Boolean)
              .join(" ")}
            type="button"
            onClick={createNewProfile}
          >
            <strong>新配置</strong>
            <span>添加</span>
          </button>
        </div>
        <div className="android-ai-config-form">
          <label>
            <span>名称</span>
            <input
              className="android-input"
              value={draft.name}
              onChange={(event) => setDraft({ ...draft, name: event.target.value })}
              onFocus={dismissTransientNoticeOnFocus}
            />
          </label>
          <label>
            <span>Base URL（必填）</span>
            <input
              ref={baseURLInputRef}
              aria-describedby={
                fieldErrors.baseURL ? "ai-config-base-url-error" : undefined
              }
              aria-invalid={Boolean(fieldErrors.baseURL)}
              className="android-input"
              required
              value={draft.config.baseURL}
              onChange={(event) => updateDraftConfig({ baseURL: event.target.value })}
              onFocus={dismissTransientNoticeOnFocus}
            />
            {fieldErrors.baseURL && (
              <span
                id="ai-config-base-url-error"
                className="gkd-field-error"
                role="alert"
              >
                {fieldErrors.baseURL}
              </span>
            )}
          </label>
          <label>
            <span>API Key（必填）</span>
            <div className="android-ai-key-row">
              <input
                ref={apiKeyInputRef}
                aria-describedby={
                  fieldErrors.apiKey ? "ai-config-api-key-error" : undefined
                }
                aria-invalid={Boolean(fieldErrors.apiKey)}
                className="android-input"
                required
                type={showKey ? "text" : "password"}
                value={draft.config.apiKey}
                onChange={(event) => updateDraftConfig({ apiKey: event.target.value })}
                onFocus={dismissTransientNoticeOnFocus}
              />
              <button
                aria-label={showKey ? "隐藏 API Key" : "显示 API Key"}
                className="android-icon-button"
                type="button"
                onClick={() => setShowKey((current) => !current)}
              >
                {showKey ? <EyeOff size={16} /> : <Eye size={16} />}
              </button>
            </div>
            {fieldErrors.apiKey && (
              <span
                id="ai-config-api-key-error"
                className="gkd-field-error"
                role="alert"
              >
                {fieldErrors.apiKey}
              </span>
            )}
          </label>
          <label>
            <span>Model（必填）</span>
            <div className="android-ai-key-row">
              <input
                ref={modelInputRef}
                aria-describedby={
                  fieldErrors.model ? "ai-config-model-error" : undefined
                }
                aria-invalid={Boolean(fieldErrors.model)}
                className="android-input"
                required
                value={draft.config.model}
                onChange={(event) =>
                  updateDraftConfig({ model: event.target.value })
                }
                onFocus={dismissTransientNoticeOnFocus}
              />
              <button
                aria-label="拉取模型列表"
                className="android-icon-button"
                disabled={modelsLoading}
                title="从服务商拉取模型列表"
                type="button"
                onClick={() => void loadModelOptions()}
              >
                {modelsLoading ? (
                  <RefreshCw className="spin" size={16} />
                ) : (
                  <ListChecks size={16} />
                )}
              </button>
            </div>
            {modelOptions.length > 0 && (
              <button
                className="android-model-picker-trigger"
                type="button"
                onClick={() => {
                  if (
                    document.activeElement &&
                    typeof (document.activeElement as HTMLElement).blur === "function"
                  ) {
                    (document.activeElement as HTMLElement).blur();
                  }
                  setModelSearchQuery("");
                  setModelPickerOpen(true);
                }}
              >
                <ListChecks size={14} />
                <span>选择已拉取模型（{modelOptions.length} 个）</span>
              </button>
            )}
            {fieldErrors.model && (
              <span
                id="ai-config-model-error"
                className="gkd-field-error"
                role="alert"
              >
                {fieldErrors.model}
              </span>
            )}
          </label>
          <div className="android-ai-config-grid">
            <label>
              <span>Temperature</span>
              <input
                className="android-input"
                inputMode="decimal"
                value={String(draft.config.temperature)}
                onChange={(event) =>
                  updateDraftConfig({ temperature: Number(event.target.value) })
                }
                onFocus={dismissTransientNoticeOnFocus}
              />
            </label>
            <label>
              <span>Timeout(ms)</span>
              <input
                className="android-input"
                inputMode="numeric"
                value={String(draft.config.timeoutMs)}
                onChange={(event) =>
                  updateDraftConfig({ timeoutMs: Number(event.target.value) })
                }
                onFocus={dismissTransientNoticeOnFocus}
              />
            </label>
          </div>
          <label>
            <span>思考档位</span>
            <select
              className="android-select"
              value={draft.config.thinkingLevel}
              onChange={(event) =>
                updateDraftConfig({
                  thinkingLevel: event.target
                    .value as AiModelConfig["thinkingLevel"],
                })
              }
            >
              {AI_THINKING_LEVEL_OPTIONS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </select>
          </label>
          <label className="android-ai-toggle-row">
            <input
              checked={draft.config.supportsMultimodal}
              type="checkbox"
              onChange={(event) =>
                updateDraftConfig({ supportsMultimodal: event.target.checked })
              }
            />
            <span>支持多模态</span>
          </label>
        </div>
        <div className="android-action-row">
          <button
            className="android-button android-button-primary"
            type="button"
            onClick={() => {
              if (!validateRequiredFields(["baseURL", "apiKey", "model"])) return;
              onSaveProfile(draft);
            }}
          >
            <KeyRound size={16} />
            保存
          </button>
          <button
            className="android-button"
            disabled={loading}
            type="button"
            onClick={() => {
              if (!validateRequiredFields(["baseURL", "apiKey", "model"])) return;
              onTestConfig(draft.config);
            }}
          >
            {loading ? <RefreshCw className="spin" size={16} /> : <RefreshCw size={16} />}
            测试连接
          </button>
          <button
            className="android-button"
            disabled={profiles.length <= 1}
            type="button"
            onClick={() => onDeleteProfile(draft.id)}
          >
            <Trash2 size={16} />
            删除当前
          </button>
          <button className="android-button" type="button" onClick={clearCurrentDraft}>
            <Trash2 size={16} />
            清空当前
          </button>
        </div>
      </section>
      {modelPickerVisible && (() => {
        const keyword = modelSearchQuery.trim().toLowerCase();
        const filteredModels = keyword
          ? modelOptions.filter((m) => m.toLowerCase().includes(keyword))
          : modelOptions;
        return (
          <div
            className="sheet-select-backdrop is-open"
            role="presentation"
            onClick={(event) => {
              if (event.target === event.currentTarget) setModelPickerOpen(false);
            }}
          >
            <section
              aria-labelledby="model-picker-sheet-title"
              aria-modal="true"
              className="sheet-select-sheet is-open"
              role="dialog"
            >
              <div className="sheet-select-handle" aria-hidden="true" />
              <div className="sheet-select-head">
                <h2 id="model-picker-sheet-title">
                  选择模型（{filteredModels.length}/{modelOptions.length}）
                </h2>
                <button
                  aria-label="关闭模型列表"
                  className="android-icon-button sheet-select-close"
                  type="button"
                  onClick={() => setModelPickerOpen(false)}
                >
                  <X size={18} />
                </button>
              </div>
              <div className="android-model-picker-search">
                <input
                  aria-label="筛选模型"
                  className="android-input"
                  placeholder="输入关键词筛选，如 deepseek / flash"
                  value={modelSearchQuery}
                  onChange={(event) => setModelSearchQuery(event.target.value)}
                />
              </div>
              <div className="sheet-select-list" role="listbox">
                {filteredModels.length > 0 ? (
                  filteredModels.map((model) => {
                    const selected = draft.config.model === model;
                    return (
                      <button
                        key={model}
                        aria-selected={selected}
                        className={[
                          "sheet-select-option",
                          selected ? "is-selected" : "",
                        ]
                          .filter(Boolean)
                          .join(" ")}
                        role="option"
                        type="button"
                        onClick={() => {
                          updateDraftConfig({ model });
                          setModelPickerOpen(false);
                        }}
                      >
                        <span className="sheet-select-indicator" aria-hidden="true">
                          {selected ? <Check size={14} strokeWidth={2.6} /> : null}
                        </span>
                        <span className="sheet-select-label">{model}</span>
                        {selected && <span className="sheet-select-current">当前</span>}
                      </button>
                    );
                  })
                ) : (
                  <p className="android-muted" style={{ padding: "12px 4px" }}>
                    没有匹配「{modelSearchQuery}」的模型
                  </p>
                )}
              </div>
            </section>
          </div>
        );
      })()}
      {message && (
        <div
          aria-live="polite"
          className="android-message android-main-toast android-ai-config-toast"
          role="status"
        >
          <span className="android-main-toast-body">{message.text}</span>
          {message.isError && (
            <button
              aria-label="复制详细报错"
              className="android-main-toast-close"
              title="复制脱敏后的详细报错"
              type="button"
              onClick={() => {
                void copyTextToClipboard(
                  redactSecrets(message.text, {
                    secrets: [
                      draft.config.apiKey,
                      ...profiles.map((profile) => profile.config.apiKey),
                    ],
                  }),
                );
                setCopiedMessage(true);
                window.setTimeout(() => setCopiedMessage(false), 1500);
              }}
            >
              {copiedMessage ? <Check size={14} /> : <Copy size={14} />}
            </button>
          )}
          <button
            aria-label="关闭模型配置提示"
            className="android-main-toast-close"
            type="button"
            onClick={onDismissMessage}
          >
            <X size={15} />
          </button>
        </div>
      )}
    </div>
  );
});
