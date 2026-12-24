/// <reference types="vite/client" />

interface Window {
  GkdAndroidBridge?: {
    copyToClipboard?: (text: string) => void;
    openExternalUrl?: (url: string) => void;
    openDouyinSearch?: () => void;
    openNativeStudio?: () => void;
    setBackVisible?: (visible: boolean) => void;
    isSystemDarkMode?: () => boolean;
    getDynamicColors?: () => string;
    setSystemBarAppearance?: (
      surfaceBgHex: string,
      navBarBgHex: string,
      lightStatusIcons: boolean,
      lightNavIcons: boolean,
    ) => void;
    getNativeUiPref?: (key: string) => string | null;
    setNativeUiPref?: (key: string, value: string) => void;
    removeNativeUiPref?: (key: string) => void;
    saveFile?: (fileName: string, mimeType: string, base64: string) => void;
    getFeedbackDiagnostics?: () => string;
    getWebViewCompatInfo?: () => string;
    postJson?: (
      requestId: string,
      url: string,
      headersJson: string,
      bodyJson: string,
      timeoutMs: number,
    ) => void;
    getJson?: (
      requestId: string,
      url: string,
      headersJson: string,
      timeoutMs: number,
    ) => void;
    getAppUpdateInfo?: (requestId: string) => void;
    canInstallApk?: (requestId: string) => void;
    openInstallSettings?: () => void;
    downloadApk?: (
      requestId: string,
      urlsJson: string,
      sha256: string,
      fileName: string,
    ) => void;
    installApk?: (requestId: string, filePath: string) => void;
  };
  __GkdAndroidBridgeResult?: (
    requestId: string,
    result: {
      ok: boolean;
      status?: number;
      body?: string;
      error?: string;
      [key: string]: unknown;
    },
  ) => void;
  __GkdUpdateProgress?: (
    requestId: string,
    progress: { percent: number; received: number; total: number },
  ) => void;
  __GkdAndroidBack?: () => void;
  __GkdAppMounted?: boolean;
  __GkdShowBootFallback?: (reason?: string) => void;
  __NetworkExtension__?: {
    GM_xmlhttpRequest?: (options: GmXmlHttpRequestOptions) => {
      abort: () => void;
    };
  };
}

interface GmXmlHttpRequestResponse {
  finalUrl?: string;
  response?: Blob | ArrayBuffer | string;
  responseHeaders?: string;
  responseText?: string;
  readyState?: number;
  status: number;
  statusText: string;
}

interface GmXmlHttpRequestOptions {
  method: string;
  url: string;
  headers?: Record<string, string>;
  data?: string | Blob | FormData | URLSearchParams | ArrayBuffer;
  binary?: boolean;
  responseType?: "blob" | "arraybuffer";
  timeout?: number;
  onload?: (response: GmXmlHttpRequestResponse) => void;
  onerror?: (response: unknown) => void;
  ontimeout?: () => void;
  onabort?: () => void;
  onreadystatechange?: (response: GmXmlHttpRequestResponse) => void;
}
