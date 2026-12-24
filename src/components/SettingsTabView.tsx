import { useState } from "react";
import {
  Bot,
  ChevronRight,
  Download,
  Megaphone,
  MessageSquareWarning,
  Monitor,
  Palette,
  ScrollText,
  Shield,
  Smartphone,
  Star,
  Type,
} from "lucide-react";
import { version as appVersion, license as appLicense } from "../../package.json";
import {
  THEME_PRESETS,
  setFontScale,
  type FontScale,
  type ResolvedAppearance,
} from "../lib/appearance";
import type { AiConnectionStatus } from "../lib/aiModel";
import type { DeviceApiClient } from "../lib/deviceApi";
import { GkdCapabilitiesSheet } from "./GkdCapabilitiesSheet";
import "../styles/settings-google.css";

const OFFICIAL_ANDROID_PACKAGE = "com.gkdrulebuilder.android";

export interface SettingsTabViewProps {
  appearance: ResolvedAppearance;
  onOpenAppearance: () => void;
  onToggleFontScale: () => void;
  activeAiProfileName: string | null;
  aiProfileCount: number;
  aiConnectionStatus: AiConnectionStatus;
  onOpenAiConfig: () => void;
  deviceUrl: string;
  client: DeviceApiClient | null;
  onGoHomeConnect: () => void;
  hasUnreadAnnouncementDot: boolean;
  onOpenAnnouncement: () => void;
  onOpenLogs: () => void;
  onOpenUpdate: () => void;
  onOpenFeedback: () => void;
  onOpenSupport: () => void;
  capabilitiesOpen?: boolean;
  onOpenCapabilities?: () => void;
  onCloseCapabilities?: () => void;
  onOpenNativeStudio?: () => void;
}

function formatAiConnectionLabel(status: AiConnectionStatus): {
  text: string;
  tone: "good" | "bad" | "warn" | "neutral";
} {
  switch (status.status) {
    case "connected":
      return { text: "已连通", tone: "good" };
    case "failed":
      return { text: "连接异常", tone: "bad" };
    case "testing":
      return { text: "测试中…", tone: "warn" };
    default:
      return { text: "未测试", tone: "neutral" };
  }
}

function formatColorModeLabel(appearance: ResolvedAppearance): string {
  if (appearance.state.preset === "cyberpunk") {
    return "锁定深色";
  }
  const resolvedText = appearance.resolvedMode === "dark" ? "深色" : "浅色";
  if (appearance.state.colorMode === "system") {
    return `跟随系统（${resolvedText}）`;
  }
  return resolvedText;
}

const FONT_SCALE_OPTIONS: ReadonlyArray<{ id: FontScale; label: string }> = [
  { id: "standard", label: "标准" },
  { id: "large", label: "大号" },
];

export function SettingsTabView({
  appearance,
  onOpenAppearance,
  onToggleFontScale,
  activeAiProfileName,
  aiProfileCount,
  aiConnectionStatus,
  onOpenAiConfig,
  deviceUrl,
  client,
  onGoHomeConnect,
  hasUnreadAnnouncementDot,
  onOpenAnnouncement,
  onOpenLogs,
  onOpenUpdate,
  onOpenFeedback,
  onOpenSupport,
  capabilitiesOpen: capabilitiesOpenProp,
  onOpenCapabilities,
  onCloseCapabilities,
  onOpenNativeStudio,
}: SettingsTabViewProps) {
  void onToggleFontScale;
  const [localCapabilitiesOpen, setLocalCapabilitiesOpen] = useState(false);
  const controlled = capabilitiesOpenProp !== undefined;
  const capabilitiesOpen = controlled ? capabilitiesOpenProp : localCapabilitiesOpen;
  const setCapabilitiesOpen = (next: boolean): void => {
    if (next) {
      onOpenCapabilities?.();
      if (!controlled) setLocalCapabilitiesOpen(true);
    } else {
      onCloseCapabilities?.();
      if (!controlled) setLocalCapabilitiesOpen(false);
    }
  };

  const presetMeta =
    THEME_PRESETS.find((item) => item.id === appearance.state.preset) ?? THEME_PRESETS[0];
  const aiStatus = formatAiConnectionLabel(aiConnectionStatus);
  const gkdVersion = client?.serverInfo.gkdAppInfo?.versionName;
  const activeFontScale = appearance.state.fontScale;

  return (
    <section aria-label="设置" className="gkd-settings-view">
      <div className="gkd-settings-group-label">外观与显示</div>
      <div className="android-card gkd-settings-card">
        <button
          className="gkd-settings-row gkd-settings-row-value"
          type="button"
          onClick={onOpenAppearance}
        >
          <span className="gkd-settings-icon" aria-hidden="true">
            <Palette size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>主题外观</strong>
          </span>
          <span className="gkd-settings-value-wrap">
            <span
              aria-hidden="true"
              className="gkd-settings-swatch"
              style={{ background: presetMeta.swatch }}
            />
            <span className="gkd-settings-value">
              {presetMeta.name} · {formatColorModeLabel(appearance)}
            </span>
          </span>
          <ChevronRight size={16} className="gkd-settings-arrow" />
        </button>

        <div className="gkd-settings-row gkd-settings-row-static gkd-settings-row-segment">
          <span className="gkd-settings-icon" aria-hidden="true">
            <Type size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>界面字号</strong>
          </span>
          <div
            aria-label="界面字号切换"
            className="gkd-font-segment"
            role="group"
          >
            {FONT_SCALE_OPTIONS.map((option) => {
              const active = activeFontScale === option.id;
              return (
                <button
                  key={option.id}
                  aria-pressed={active}
                  className={active ? "active" : ""}
                  type="button"
                  onClick={() => {
                    setFontScale(option.id);
                  }}
                >
                  {option.label}
                </button>
              );
            })}
          </div>
        </div>
      </div>

      {onOpenNativeStudio && (
        <>
          <div className="gkd-settings-group-label">原生实验</div>
          <div className="android-card gkd-settings-card">
            <button
              className="gkd-settings-row"
              type="button"
              onClick={onOpenNativeStudio}
            >
              <span className="gkd-settings-icon" aria-hidden="true">
                <Monitor size={17} />
              </span>
              <span className="gkd-settings-body">
                <strong>Compose 原生工作台（实验）</strong>
                <small>体验新的原生主壳与设备连接，可随时切回经典 WebView 模式</small>
              </span>
              <ChevronRight size={16} className="gkd-settings-arrow" />
            </button>
          </div>
        </>
      )}

      <div className="gkd-settings-group-label">AI 助手</div>
      <div className="android-card gkd-settings-card">
        <button
          className="gkd-settings-row"
          type="button"
          onClick={onOpenAiConfig}
        >
          <span className="gkd-settings-icon" aria-hidden="true">
            <Bot size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>内置 AI 模型配置</strong>
            <small>
              {activeAiProfileName
                ? `当前配置：${activeAiProfileName}（共 ${aiProfileCount} 个）`
                : `共 ${aiProfileCount} 个模型配置`}
            </small>
          </span>
          <span className={`gkd-settings-pill tone-${aiStatus.tone}`}>
            {aiStatus.text}
          </span>
          <ChevronRight size={16} className="gkd-settings-arrow" />
        </button>
      </div>

      <div className="gkd-settings-group-label">设备连接</div>
      <div className="android-card gkd-settings-card">
        <button
          className="gkd-settings-row"
          type="button"
          onClick={onGoHomeConnect}
        >
          <span className="gkd-settings-icon" aria-hidden="true">
            <Smartphone size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>GKD HTTP 服务连接</strong>
            <small>
              {client
                ? `${client.origin}${gkdVersion ? ` · 官方 GKD ${gkdVersion}` : ""}`
                : deviceUrl
                  ? `上次地址：${deviceUrl}`
                  : "前往首页配置设备地址并连接"}
            </small>
          </span>
          <span className={`gkd-settings-pill tone-${client ? "good" : "neutral"}`}>
            {client ? "已连接" : "未连接"}
          </span>
          <ChevronRight size={16} className="gkd-settings-arrow" />
        </button>
      </div>

      <div className="gkd-settings-group-label">帮助与反馈</div>
      <div className="android-card gkd-settings-card">
        <button
          className="gkd-settings-row"
          type="button"
          onClick={() => setCapabilitiesOpen(true)}
        >
          <span className="gkd-settings-icon" aria-hidden="true">
            <Shield size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>GKD 支持能力速查</strong>
            <small>9 种动作、文本匹配形式与 14 个属性操作符</small>
          </span>
          <ChevronRight size={16} className="gkd-settings-arrow" />
        </button>

        <button
          className="gkd-settings-row"
          type="button"
          onClick={onOpenAnnouncement}
        >
          <span className="gkd-settings-icon" aria-hidden="true">
            <Megaphone size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>软件公告</strong>
            <small>查看近期更新说明与重要通知</small>
          </span>
          {hasUnreadAnnouncementDot && (
            <span className="gkd-settings-unread" aria-label="有未读公告" />
          )}
          <ChevronRight size={16} className="gkd-settings-arrow" />
        </button>

        <button
          className="gkd-settings-row"
          type="button"
          onClick={onOpenLogs}
        >
          <span className="gkd-settings-icon" aria-hidden="true">
            <ScrollText size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>调试日志</strong>
            <small>查看并复制全局调试报告与 AI 请求日志</small>
          </span>
          <ChevronRight size={16} className="gkd-settings-arrow" />
        </button>

        <button
          className="gkd-settings-row"
          type="button"
          onClick={onOpenUpdate}
        >
          <span className="gkd-settings-icon" aria-hidden="true">
            <Download size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>检查更新</strong>
            <small>检测新版本并下载应用内安装包</small>
          </span>
          <ChevronRight size={16} className="gkd-settings-arrow" />
        </button>

        <button
          className="gkd-settings-row"
          type="button"
          onClick={onOpenFeedback}
        >
          <span className="gkd-settings-icon" aria-hidden="true">
            <MessageSquareWarning size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>意见反馈</strong>
            <small>上传隐私打码快照、规则文本与错误上下文</small>
          </span>
          <ChevronRight size={16} className="gkd-settings-arrow" />
        </button>

        <button
          className="gkd-settings-row"
          type="button"
          onClick={onOpenSupport}
        >
          <span className="gkd-settings-icon" aria-hidden="true">
            <Star size={17} />
          </span>
          <span className="gkd-settings-body">
            <strong>支持作者</strong>
            <small>GitHub 仓库与开发者关注入口</small>
          </span>
          <ChevronRight size={16} className="gkd-settings-arrow" />
        </button>
      </div>

      <div className="gkd-settings-group-label">关于</div>
      <div className="android-card gkd-settings-card">
        <div className="gkd-about-hero">
          <span aria-hidden="true" className="gkd-about-mark">
            G
          </span>
          <span className="gkd-settings-body">
            <strong>GKD Rule Studio</strong>
            <small>Android 版可视化 GKD 规则制作与验证工作台</small>
          </span>
          <span className="gkd-settings-pill tone-good">v{appVersion}</span>
        </div>

        <div className="gkd-settings-row gkd-settings-row-static gkd-settings-row-meta">
          <span className="gkd-settings-body">
            <strong>官方包名</strong>
            <small>固定签名与官方应用内更新标识</small>
          </span>
          <code className="gkd-about-meta-val">{OFFICIAL_ANDROID_PACKAGE}</code>
        </div>

        <div className="gkd-settings-row gkd-settings-row-static">
          <span className="gkd-settings-body">
            <strong>开源协议</strong>
            <small>SATA（Star And Thank Author）开源协议</small>
          </span>
          <span className="gkd-settings-pill">{appLicense}</span>
        </div>
      </div>

      <GkdCapabilitiesSheet
        open={capabilitiesOpen}
        onClose={() => setCapabilitiesOpen(false)}
      />
    </section>
  );
}
