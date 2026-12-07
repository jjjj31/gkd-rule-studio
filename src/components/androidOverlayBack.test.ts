import { describe, expect, it, vi } from "vitest";
import {
  closeAllAndroidOverlays,
  dismissPopStateTransientPicker,
  dismissTopAndroidOverlay,
  hasActiveAndroidOverlay,
  type AndroidOverlayBackHandlers,
  type AndroidOverlayResetClosers,
  type AndroidOverlayVisibility,
} from "./androidOverlayBack";

function createVisibility(
  overrides: Partial<AndroidOverlayVisibility> = {},
): AndroidOverlayVisibility {
  return {
    sheetSelectOpen: false,
    aiModelPickerOpen: false,
    redactSnapshot: false,
    redactLoading: false,
    deleteConfirmOpen: false,
    capabilitiesOpen: false,
    appearanceSheetOpen: false,
    candidateDrawerOpen: false,
    userFeedback: false,
    testPageOpen: false,
    aiSessionManagerOpen: false,
    logPageOpen: false,
    aiConfigOpen: false,
    updatePanelOpen: false,
    announcementModalOpen: false,
    supportOpen: false,
    ...overrides,
  };
}

function createBackHandlers(
  overrides: Partial<AndroidOverlayBackHandlers> = {},
): AndroidOverlayBackHandlers {
  return {
    redactLoading: false,
    cancelRedactLoading: vi.fn(),
    dismissSheetSelect: vi.fn(() => false),
    dismissAiModelPicker: vi.fn(() => false),
    redactSnapshot: false,
    closeRedactSnapshot: vi.fn(),
    deleteConfirmOpen: false,
    deletingSnapshots: false,
    closeDeleteConfirm: vi.fn(),
    capabilitiesOpen: false,
    closeCapabilities: vi.fn(),
    appearanceSheetOpen: false,
    closeAppearanceSheet: vi.fn(),
    candidateDrawerOpen: false,
    closeCandidateDrawer: vi.fn(),
    userFeedback: false,
    closeUserFeedback: vi.fn(),
    testPageOpen: false,
    closeTestPage: vi.fn(),
    aiSessionManagerOpen: false,
    closeAiSessionManager: vi.fn(),
    logPageOpen: false,
    closeLogPage: vi.fn(),
    aiConfigOpen: false,
    closeAiConfig: vi.fn(),
    updatePanelOpen: false,
    closeUpdatePanel: vi.fn(),
    announcementModalOpen: false,
    closeAnnouncementModal: vi.fn(),
    supportOpen: false,
    closeSupport: vi.fn(),
    ...overrides,
  };
}

describe("androidOverlayBack", () => {
  it("reports active overlay including embedded AI model picker", () => {
    expect(hasActiveAndroidOverlay(createVisibility())).toBe(false);
    expect(
      hasActiveAndroidOverlay(createVisibility({ aiModelPickerOpen: true })),
    ).toBe(true);
    expect(
      hasActiveAndroidOverlay(createVisibility({ updatePanelOpen: true })),
    ).toBe(true);
  });

  it("dismisses embedded AI model picker before closing AndroidAiConfigDialog", () => {
    let pickerOpen = true;
    const closeAiConfig = vi.fn();
    const dismissAiModelPicker = vi.fn(() => {
      if (!pickerOpen) return false;
      pickerOpen = false;
      return true;
    });

    const handlers = createBackHandlers({
      aiConfigOpen: true,
      dismissAiModelPicker,
      closeAiConfig,
    });

    // 第一次按返回：仅关闭模型选择器，保留 AI 配置弹窗草稿
    expect(dismissTopAndroidOverlay(handlers)).toBe(true);
    expect(dismissAiModelPicker).toHaveBeenCalledTimes(1);
    expect(closeAiConfig).not.toHaveBeenCalled();

    // 第二次按返回：模型选择器已关，此时才关闭整个 AI 配置弹窗
    expect(dismissTopAndroidOverlay(handlers)).toBe(true);
    expect(closeAiConfig).toHaveBeenCalledTimes(1);
  });

  it("prioritizes SheetSelectHost above embedded AI model picker in both backHome and popstate", () => {
    const order: string[] = [];
    const handlers = createBackHandlers({
      aiConfigOpen: true,
      dismissSheetSelect: vi.fn(() => {
        order.push("sheet");
        return true;
      }),
      dismissAiModelPicker: vi.fn(() => {
        order.push("modelPicker");
        return true;
      }),
    });

    expect(dismissTopAndroidOverlay(handlers)).toBe(true);
    expect(order).toEqual(["sheet"]);

    order.length = 0;
    expect(
      dismissPopStateTransientPicker({
        dismissSheetSelect: () => false,
        dismissAiModelPicker: () => {
          order.push("modelPicker");
          return true;
        },
      }),
    ).toBe(true);
    expect(order).toEqual(["modelPicker"]);
  });

  it("closes all global overlays mounted outside workspace view on popstate reset", () => {
    const closers: AndroidOverlayResetClosers = {
      cancelRedactLoading: vi.fn(),
      closeRedactSnapshot: vi.fn(),
      closeDeleteConfirm: vi.fn(),
      closeCapabilities: vi.fn(),
      closeAppearanceSheet: vi.fn(),
      closeCandidateDrawer: vi.fn(),
      closeUserFeedback: vi.fn(),
      closeTestPage: vi.fn(),
      closeAiSessionManager: vi.fn(),
      closeLogPage: vi.fn(),
      closeAiConfig: vi.fn(),
      closeUpdatePanel: vi.fn(),
      closeAnnouncementModal: vi.fn(),
      closeSupport: vi.fn(),
    };

    closeAllAndroidOverlays(closers);

    for (const fn of Object.values(closers)) {
      expect(fn).toHaveBeenCalledTimes(1);
    }
  });
});
