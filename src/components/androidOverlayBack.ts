/**
 * AndroidLiteApp 浮层可见态与返回键 / popstate 关闭顺序的唯一真相源。
 * 保证 hasOverlay、backHome() 与 handlePopState() 不会因新增弹层而分叉。
 */

export interface AndroidOverlayVisibility {
  sheetSelectOpen: boolean;
  aiModelPickerOpen: boolean;
  redactSnapshot: boolean;
  redactLoading: boolean;
  deleteConfirmOpen: boolean;
  capabilitiesOpen: boolean;
  appearanceSheetOpen: boolean;
  candidateDrawerOpen: boolean;
  userFeedback: boolean;
  testPageOpen: boolean;
  aiSessionManagerOpen: boolean;
  logPageOpen: boolean;
  aiConfigOpen: boolean;
  updatePanelOpen: boolean;
  announcementModalOpen: boolean;
  supportOpen: boolean;
}

export interface AndroidOverlayResetClosers {
  cancelRedactLoading: () => void;
  closeRedactSnapshot: () => void;
  closeDeleteConfirm: () => void;
  closeCapabilities: () => void;
  closeAppearanceSheet: () => void;
  closeCandidateDrawer: () => void;
  closeUserFeedback: () => void;
  closeTestPage: () => void;
  closeAiSessionManager: () => void;
  closeLogPage: () => void;
  closeAiConfig: () => void;
  closeUpdatePanel: () => void;
  closeAnnouncementModal: () => void;
  closeSupport: () => void;
}

export interface AndroidOverlayBackHandlers extends AndroidOverlayResetClosers {
  redactLoading: boolean;
  dismissSheetSelect: () => boolean;
  dismissAiModelPicker: () => boolean;
  redactSnapshot: boolean;
  deleteConfirmOpen: boolean;
  deletingSnapshots: boolean;
  capabilitiesOpen: boolean;
  appearanceSheetOpen: boolean;
  candidateDrawerOpen: boolean;
  userFeedback: boolean;
  testPageOpen: boolean;
  aiSessionManagerOpen: boolean;
  logPageOpen: boolean;
  aiConfigOpen: boolean;
  updatePanelOpen: boolean;
  announcementModalOpen: boolean;
  supportOpen: boolean;
}

export function hasActiveAndroidOverlay(state: AndroidOverlayVisibility): boolean {
  return Boolean(
    state.sheetSelectOpen ||
      state.aiModelPickerOpen ||
      state.redactSnapshot ||
      state.redactLoading ||
      state.deleteConfirmOpen ||
      state.capabilitiesOpen ||
      state.appearanceSheetOpen ||
      state.candidateDrawerOpen ||
      state.userFeedback ||
      state.testPageOpen ||
      state.aiSessionManagerOpen ||
      state.logPageOpen ||
      state.aiConfigOpen ||
      state.updatePanelOpen ||
      state.announcementModalOpen ||
      state.supportOpen,
  );
}

/**
 * popstate 触发时，优先关闭最顶层的临时选择浮层（底部 select 或 AI 模型选择器），
 * 避免一次后退把整个工作区或模型配置弹窗一并关闭。
 */
export function dismissPopStateTransientPicker(handlers: {
  dismissSheetSelect: () => boolean;
  dismissAiModelPicker: () => boolean;
}): boolean {
  if (handlers.dismissSheetSelect()) return true;
  if (handlers.dismissAiModelPicker()) return true;
  return false;
}

/**
 * 硬件返回 / 返回按钮：按层级从顶到底逐层关闭当前可见浮层。
 * 返回 true 表示本次返回已被浮层消费；false 表示继续执行页面导航返回。
 */
export function dismissTopAndroidOverlay(
  handlers: AndroidOverlayBackHandlers,
): boolean {
  if (handlers.redactLoading) {
    handlers.cancelRedactLoading();
    return true;
  }
  if (handlers.dismissSheetSelect()) {
    return true;
  }
  if (handlers.dismissAiModelPicker()) {
    return true;
  }
  if (handlers.redactSnapshot) {
    handlers.closeRedactSnapshot();
    return true;
  }
  if (handlers.deleteConfirmOpen && !handlers.deletingSnapshots) {
    handlers.closeDeleteConfirm();
    return true;
  }
  if (handlers.capabilitiesOpen) {
    handlers.closeCapabilities();
    return true;
  }
  if (handlers.appearanceSheetOpen) {
    handlers.closeAppearanceSheet();
    return true;
  }
  if (handlers.candidateDrawerOpen) {
    handlers.closeCandidateDrawer();
    return true;
  }
  if (handlers.userFeedback) {
    handlers.closeUserFeedback();
    return true;
  }
  if (handlers.testPageOpen) {
    handlers.closeTestPage();
    return true;
  }
  if (handlers.aiSessionManagerOpen) {
    handlers.closeAiSessionManager();
    return true;
  }
  if (handlers.logPageOpen) {
    handlers.closeLogPage();
    return true;
  }
  if (handlers.aiConfigOpen) {
    handlers.closeAiConfig();
    return true;
  }
  if (handlers.updatePanelOpen) {
    handlers.closeUpdatePanel();
    return true;
  }
  if (handlers.announcementModalOpen) {
    handlers.closeAnnouncementModal();
    return true;
  }
  if (handlers.supportOpen) {
    handlers.closeSupport();
    return true;
  }
  return false;
}

/**
 * popstate 退回首页时统一清理全部浮层（含挂载在 view === "workspace" 之外的全局弹窗）。
 */
export function closeAllAndroidOverlays(closers: AndroidOverlayResetClosers): void {
  closers.cancelRedactLoading();
  closers.closeRedactSnapshot();
  closers.closeDeleteConfirm();
  closers.closeCapabilities();
  closers.closeAppearanceSheet();
  closers.closeCandidateDrawer();
  closers.closeUserFeedback();
  closers.closeTestPage();
  closers.closeAiSessionManager();
  closers.closeLogPage();
  closers.closeAiConfig();
  closers.closeUpdatePanel();
  closers.closeAnnouncementModal();
  closers.closeSupport();
}
