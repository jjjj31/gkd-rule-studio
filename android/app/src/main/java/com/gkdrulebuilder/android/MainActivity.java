package com.gkdrulebuilder.android;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;
import com.gkdrulebuilder.android.nativeui.NativeStudioActivity;
import com.gkdrulebuilder.android.runtime.UiRuntimeEngine;
import com.gkdrulebuilder.android.runtime.UiRuntimeRouter;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class MainActivity extends Activity {
    /** WebView 文件选择的请求码；结果在 onActivityResult 里交回 input 元素。 */
    private static final int FILE_CHOOSER_REQUEST_CODE = 1001;
    private static final String APP_ENTRY_URL = "file:///android_asset/index.html#android";
    private static final long RENDER_CRASH_WINDOW_MS = 30_000L;

    private WebView webView;
    private FrameLayout rootContainer;
    private ValueCallback<Uri[]> filePathCallback;
    private AndroidBridge androidBridge;
    private volatile boolean jsCanHandleBack = false;
    private boolean lastPushedSystemDark;
    private String lastPushedDynamicColorsJson = "";
    private int currentSurfaceColor = 0xFF111318;
    private WebViewCompatHelper.WebViewVersionInfo webViewVersionInfo;
    private AlertDialog activeCompatDialog;
    private int renderCrashCount = 0;
    private long lastRenderCrashElapsedMs = 0L;

    @Override
    @SuppressLint("SetJavaScriptEnabled")
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FeedbackDiagnostics.install(this);

        Intent launchIntent = getIntent();
        if (UiRuntimeRouter.shouldAutoLaunchCompose(this, launchIntent)) {
            try {
                startActivity(new Intent(this, NativeStudioActivity.class));
                finish();
                return;
            } catch (Throwable cause) {
                UiRuntimeRouter.setPreferredEngine(this, UiRuntimeEngine.WEBVIEW);
                Toast.makeText(
                    this,
                    "无法启动 Compose 原生界面，已切回经典 WebView 模式",
                    Toast.LENGTH_LONG
                ).show();
            }
        }
        String fallbackNotice = UiRuntimeRouter.consumeFallbackNotice(this);
        if (fallbackNotice != null && !fallbackNotice.isEmpty()) {
            Toast.makeText(this, fallbackNotice, Toast.LENGTH_LONG).show();
        }

        boolean systemDark = isSystemDarkMode(this);
        SharedPreferences uiPrefs = getSharedPreferences(
            ThemeBridgeHelper.PREF_FILE_NAME,
            Context.MODE_PRIVATE
        );
        ThemeBridgeHelper.ColdStartAppearance coldStart = ThemeBridgeHelper.resolveColdStartAppearance(
            safeReadPref(uiPrefs, ThemeBridgeHelper.KEY_PRESET),
            safeReadPref(uiPrefs, ThemeBridgeHelper.KEY_MODE),
            systemDark,
            safeReadPref(uiPrefs, ThemeBridgeHelper.KEY_SURFACE_BG),
            safeReadPref(uiPrefs, ThemeBridgeHelper.KEY_NAV_BG),
            safeReadPref(uiPrefs, ThemeBridgeHelper.KEY_LIGHT_ICONS)
        );
        currentSurfaceColor = coldStart.surfaceColor;

        Window window = getWindow();
        window.getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        );

        // Android WebView 在部分设备/edge-to-edge 下 env(safe-area-inset-*) 为 0，
        // 在容器层消费系统栏、挖孔屏与输入法 insets，避免顶部状态栏压住操作栏或弹窗。
        rootContainer = new FrameLayout(this);
        rootContainer.setBackgroundColor(coldStart.surfaceColor);
        if (Build.VERSION.SDK_INT >= 30) {
            rootContainer.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime()
                );
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            });
        } else {
            rootContainer.setOnApplyWindowInsetsListener((view, insets) -> {
                view.setPadding(
                    insets.getSystemWindowInsetLeft(),
                    insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),
                    insets.getSystemWindowInsetBottom()
                );
                return insets.consumeSystemWindowInsets();
            });
        }
        setContentView(rootContainer);

        webViewVersionInfo = detectWebViewVersion(this);
        attachFreshWebView(coldStart.surfaceColor);

        applySystemBarAppearanceInternal(
            coldStart.surfaceColor,
            coldStart.navBarColor,
            coldStart.lightIcons,
            coldStart.lightIcons
        );

        lastPushedSystemDark = systemDark;
        lastPushedDynamicColorsJson = readDynamicColorsJson(this);
        if (webViewVersionInfo.isBelowMinimum()) {
            showWebViewUpgradeDialog(webViewVersionInfo);
        } else {
            loadAppEntryUrl();
        }
        if (getActionBar() != null) {
            getActionBar().hide();
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void attachFreshWebView(int backgroundColor) {
        releaseWebView();
        webView = new WebView(this);
        webView.setBackgroundColor(backgroundColor);
        if (rootContainer != null) {
            rootContainer.addView(
                webView,
                new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            );
        }

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        // 禁用 WebView 双指/双击缩放并固定系统字体缩放，避免误触放大裁切页面（字号由应用内两档控制）。
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setTextZoom(100);

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.KITKAT) {
            WebView.setWebContentsDebuggingEnabled(true);
        }
        webView.setWebViewClient(createAppWebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                WebView view,
                ValueCallback<Uri[]> callback,
                FileChooserParams params
            ) {
                return startFileChooser(callback, params);
            }
        });
        androidBridge = new AndroidBridge(this, webView);
        webView.addJavascriptInterface(androidBridge, "GkdAndroidBridge");
    }

    private void loadAppEntryUrl() {
        if (webView != null && !isFinishing() && !isDestroyed()) {
            webView.loadUrl(APP_ENTRY_URL);
        }
    }

    private WebViewClient createAppWebViewClient() {
        return new WebViewClient() {
            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                boolean didCrash = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && detail != null
                    && detail.didCrash();
                handleRenderProcessGone(didCrash);
                return true;
            }
        };
    }

    private void handleRenderProcessGone(boolean didCrash) {
        if (isFinishing() || isDestroyed()) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastRenderCrashElapsedMs > RENDER_CRASH_WINDOW_MS) {
            renderCrashCount = 0;
        }
        renderCrashCount += 1;
        lastRenderCrashElapsedMs = now;

        if (renderCrashCount <= 1) {
            attachFreshWebView(currentSurfaceColor);
            loadAppEntryUrl();
            Toast.makeText(
                this,
                didCrash ? "渲染进程异常，已自动重新加载" : "系统回收了页面进程，已自动恢复",
                Toast.LENGTH_SHORT
            ).show();
            return;
        }

        releaseWebView();
        showRenderCrashRecoveryDialog(didCrash);
    }

    private void showWebViewUpgradeDialog(WebViewCompatHelper.WebViewVersionInfo info) {
        if (isFinishing() || isDestroyed()) return;
        dismissActiveCompatDialog();
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("系统 WebView 版本过低")
            .setMessage(WebViewCompatHelper.buildUpgradeDialogMessage(info))
            .setCancelable(false)
            .setPositiveButton("更新 WebView", null)
            .setNeutralButton("复制诊断", null)
            .setNegativeButton("仍要继续", (d, which) -> {
                d.dismiss();
                activeCompatDialog = null;
                loadAppEntryUrl();
            })
            .create();
        activeCompatDialog = dialog;
        dialog.show();
        if (dialog.getButton(AlertDialog.BUTTON_POSITIVE) != null) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v ->
                openWebViewUpdateEntry(info)
            );
        }
        if (dialog.getButton(AlertDialog.BUTTON_NEUTRAL) != null) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                copyStartupDiagnostics("startup-webview-too-old")
            );
        }
    }

    private void showRenderCrashRecoveryDialog(boolean didCrash) {
        if (isFinishing() || isDestroyed()) return;
        dismissActiveCompatDialog();
        String reason = didCrash
            ? "WebView 渲染进程连续崩溃，可能是系统 WebView 版本过旧或内存不足。"
            : "WebView 渲染进程连续被系统终止。";
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("界面渲染进程异常退出")
            .setMessage(reason + "\n\n可先尝试重新加载，或复制诊断信息反馈给开发者。")
            .setCancelable(false)
            .setPositiveButton("重新加载", (d, which) -> {
                d.dismiss();
                activeCompatDialog = null;
                renderCrashCount = 0;
                attachFreshWebView(currentSurfaceColor);
                loadAppEntryUrl();
            })
            .setNeutralButton("复制诊断", null)
            .setNegativeButton("退出应用", (d, which) -> {
                d.dismiss();
                activeCompatDialog = null;
                finish();
            })
            .create();
        activeCompatDialog = dialog;
        dialog.show();
        if (dialog.getButton(AlertDialog.BUTTON_NEUTRAL) != null) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                copyStartupDiagnostics(didCrash ? "render-process-crash" : "render-process-killed")
            );
        }
    }

    private void dismissActiveCompatDialog() {
        if (activeCompatDialog != null) {
            try {
                if (activeCompatDialog.isShowing()) {
                    activeCompatDialog.dismiss();
                }
            } catch (Throwable ignored) {
            }
            activeCompatDialog = null;
        }
    }

    private void openWebViewUpdateEntry(WebViewCompatHelper.WebViewVersionInfo info) {
        String pkg = WebViewCompatHelper.resolveUpdateTargetPackage(info);
        Intent[] candidates = new Intent[] {
            new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + pkg)),
            new Intent(
                Intent.ACTION_VIEW,
                Uri.parse("market://details?id=" + WebViewCompatHelper.DEFAULT_WEBVIEW_PACKAGE)
            ),
            new Intent(
                Intent.ACTION_VIEW,
                Uri.parse(
                    "https://play.google.com/store/apps/details?id="
                        + WebViewCompatHelper.DEFAULT_WEBVIEW_PACKAGE
                )
            ),
            new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + pkg)
            ),
        };
        for (Intent intent : candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return;
            } catch (Exception ignored) {
                // Try the next fallback entry.
            }
        }
        Toast.makeText(
            this,
            "未找到应用商店，请手动搜索更新「Android System WebView」",
            Toast.LENGTH_LONG
        ).show();
    }

    private void copyStartupDiagnostics(String extraNote) {
        String appVersion = readInstalledAppVersion(this);
        String systemVersion = FeedbackDiagnostics.formatSystemVersion(
            Build.MANUFACTURER,
            Build.MODEL,
            Build.VERSION.RELEASE,
            Build.VERSION.SDK_INT
        );
        WebViewCompatHelper.WebViewVersionInfo info = webViewVersionInfo != null
            ? webViewVersionInfo
            : detectWebViewVersion(this);
        String summary = WebViewCompatHelper.buildDiagnosticSummary(
            appVersion,
            systemVersion,
            info,
            extraNote
        );
        ClipboardManager manager =
            (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager != null) {
            manager.setPrimaryClip(ClipData.newPlainText("GKD Rule Studio Diagnostics", summary));
            Toast.makeText(this, "诊断信息已复制", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "无法访问剪贴板", Toast.LENGTH_SHORT).show();
        }
    }

    static WebViewCompatHelper.WebViewVersionInfo detectWebViewVersion(Context context) {
        String packageName = "";
        String packageVersion = "";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                PackageInfo webViewPkg = WebView.getCurrentWebViewPackage();
                if (webViewPkg != null) {
                    packageName = webViewPkg.packageName == null ? "" : webViewPkg.packageName;
                    packageVersion = webViewPkg.versionName == null ? "" : webViewPkg.versionName;
                }
            } catch (Throwable ignored) {
                // Fall back to default User-Agent below.
            }
        }
        String userAgent = "";
        if (context != null) {
            try {
                String ua = WebSettings.getDefaultUserAgent(context);
                userAgent = ua == null ? "" : ua;
            } catch (Throwable ignored) {
                // Ignore if WebView provider is unavailable during UA lookup.
            }
        }
        return WebViewCompatHelper.resolveWebViewVersion(packageName, packageVersion, userAgent);
    }

    private static String readInstalledAppVersion(Context context) {
        if (context == null) return "unknown";
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (info != null) {
                return info.versionName + " (" + info.versionCode + ")";
            }
        } catch (Throwable ignored) {
        }
        return "unknown";
    }

    private void releaseWebView() {
        jsCanHandleBack = false;
        if (androidBridge != null) {
            androidBridge.close();
            androidBridge = null;
        }
        if (webView != null) {
            webView.removeJavascriptInterface("GkdAndroidBridge");
            if (webView.getParent() instanceof ViewGroup) {
                ((ViewGroup) webView.getParent()).removeView(webView);
            }
            webView.destroy();
            webView = null;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncNativeThemeIfChanged(
            getResources() != null ? getResources().getConfiguration() : null
        );
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        syncNativeThemeIfChanged(newConfig);
    }

    private void syncNativeThemeIfChanged(Configuration config) {
        boolean systemDark = config != null
            ? isSystemDarkMode(config)
            : isSystemDarkMode(this);
        String dynamicColorsJson = readDynamicColorsJson(this);
        if (
            systemDark == lastPushedSystemDark
                && dynamicColorsJson.equals(lastPushedDynamicColorsJson)
        ) {
            return;
        }
        lastPushedSystemDark = systemDark;
        lastPushedDynamicColorsJson = dynamicColorsJson;
        if (webView != null) {
            String payload = ThemeBridgeHelper.buildNativeThemeChangedPayload(
                systemDark,
                dynamicColorsJson
            );
            webView.evaluateJavascript(
                "window.__GkdNativeThemeChanged && window.__GkdNativeThemeChanged("
                    + payload
                    + ")",
                null
            );
        }
    }

    private static String safeReadPref(SharedPreferences prefs, String key) {
        if (prefs == null || key == null) return "";
        try {
            String value = prefs.getString(key, "");
            return value == null ? "" : value;
        } catch (Throwable ignored) {
            return "";
        }
    }

    static boolean isSystemDarkMode(Context context) {
        if (context == null || context.getResources() == null) return false;
        return isSystemDarkMode(context.getResources().getConfiguration());
    }

    static boolean isSystemDarkMode(Configuration config) {
        if (config == null) return false;
        return (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    static String readDynamicColorsJson(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return "";
        }
        try {
            return ThemeBridgeHelper.buildDynamicColorsJson(
                context.getColor(android.R.color.system_accent1_100),
                context.getColor(android.R.color.system_accent1_200),
                context.getColor(android.R.color.system_accent1_600),
                context.getColor(android.R.color.system_accent1_700),
                context.getColor(android.R.color.system_accent1_800),
                context.getColor(android.R.color.system_accent1_900),
                context.getColor(android.R.color.system_neutral1_10),
                context.getColor(android.R.color.system_neutral1_50),
                context.getColor(android.R.color.system_neutral1_100),
                context.getColor(android.R.color.system_neutral1_800),
                context.getColor(android.R.color.system_neutral1_900)
            );
        } catch (Throwable ignored) {
            return "";
        }
    }

    void applySystemBarAppearance(
        String surfaceBgHex,
        String navBarBgHex,
        boolean lightStatusIcons,
        boolean lightNavIcons
    ) {
        if (isFinishing() || isDestroyed()) return;
        boolean systemDark = isSystemDarkMode(this);
        int surfaceColor = ThemeBridgeHelper.parseHexColorOrDefault(
            surfaceBgHex,
            ThemeBridgeHelper.defaultSurfaceColor(systemDark)
        );
        int navColor = ThemeBridgeHelper.parseHexColorOrDefault(
            navBarBgHex,
            ThemeBridgeHelper.defaultNavColor(systemDark)
        );
        applySystemBarAppearanceInternal(surfaceColor, navColor, lightStatusIcons, lightNavIcons);
    }

    private void applySystemBarAppearanceInternal(
        int surfaceColor,
        int navColor,
        boolean lightStatusIcons,
        boolean lightNavIcons
    ) {
        currentSurfaceColor = surfaceColor;
        if (rootContainer != null) {
            rootContainer.setBackgroundColor(surfaceColor);
        }
        if (webView != null) {
            webView.setBackgroundColor(surfaceColor);
        }
        Window window = getWindow();
        if (window == null) return;

        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.clearFlags(
            WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
        );
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(navColor);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                int appearance = ThemeBridgeHelper.computeInsetsAppearance(
                    lightStatusIcons,
                    lightNavIcons,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                );
                controller.setSystemBarsAppearance(appearance, mask);
                return;
            }
        }

        View decorView = window.getDecorView();
        if (decorView != null) {
            int lightNavFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                : 0;
            int updatedFlags = ThemeBridgeHelper.computeSystemUiVisibility(
                decorView.getSystemUiVisibility(),
                Build.VERSION.SDK_INT,
                lightStatusIcons,
                lightNavIcons,
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN,
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR,
                lightNavFlag
            );
            decorView.setSystemUiVisibility(updatedFlags);
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home && webView != null) {
            webView.evaluateJavascript(
                "window.__GkdAndroidBack && window.__GkdAndroidBack()",
                null
            );
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onBackPressed() {
        if (jsCanHandleBack && webView != null) {
            webView.evaluateJavascript(
                "window.__GkdAndroidBack && window.__GkdAndroidBack()",
                null
            );
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    /**
     * 打开系统文件选择器供 WebView 的 input[type=file] 使用。
     *
     * 用宽松的通配 MIME 而不是照搬 accept：系统可能把用户选择的文件标成
     * application/octet-stream，收紧 MIME 会让文件在部分选择器里不可见。
     * 格式校验由前端按内容完成，这里不申请任何存储权限。
     */
    private boolean startFileChooser(
        ValueCallback<Uri[]> callback,
        WebChromeClient.FileChooserParams params
    ) {
        // 上一次选择还没结束就再次触发时，先结束旧回调，避免 input 卡住。
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        filePathCallback = callback;

        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        if (params != null && params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }

        try {
            startActivityForResult(intent, FILE_CHOOSER_REQUEST_CODE);
            return true;
        } catch (ActivityNotFoundException cause) {
            filePathCallback = null;
            callback.onReceiveValue(null);
            Toast.makeText(this, "未找到可用的文件选择器", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == FILE_CHOOSER_REQUEST_CODE) {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK) {
                // 取消时 data 可能为 null 或不含 data；parseResult 统一处理多选与单选。
                results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onDestroy() {
        dismissActiveCompatDialog();
        // Activity 销毁时结束未完成的文件选择，避免 WebView 的 input 一直等待。
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        releaseWebView();
        rootContainer = null;
        super.onDestroy();
    }

    public static class AndroidBridge {
        private final Context context;
        private final WebView webView;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());
        private final ExecutorService networkExecutor = Executors.newCachedThreadPool();
        private final ScheduledExecutorService timeoutExecutor = Executors.newScheduledThreadPool(1);
        private volatile boolean closed = false;

        AndroidBridge(Context context) {
            this.context = context;
            this.webView = null;
        }

        AndroidBridge(Context context, WebView webView) {
            this.context = context;
            this.webView = webView;
        }

        void close() {
            closed = true;
            networkExecutor.shutdownNow();
            timeoutExecutor.shutdownNow();
            mainHandler.removeCallbacksAndMessages(null);
        }

        private boolean canDeliverToWebView() {
            boolean hostFinishing = false;
            boolean hostDestroyed = false;
            if (context instanceof Activity) {
                Activity activity = (Activity) context;
                hostFinishing = activity.isFinishing();
                hostDestroyed = activity.isDestroyed();
            }
            return BridgeHttpHelper.canDeliverWebViewCallback(
                closed,
                webView != null,
                hostFinishing,
                hostDestroyed
            );
        }

        private void dispatchJsToWebView(String script) {
            if (!canDeliverToWebView()) return;
            mainHandler.post(() -> {
                if (!canDeliverToWebView()) return;
                try {
                    webView.evaluateJavascript(script, null);
                } catch (Throwable ignored) {
                    // WebView may have just been torn down concurrently.
                }
            });
        }

        @JavascriptInterface
        public String getFeedbackDiagnostics() {
            return FeedbackDiagnostics.getDiagnosticsJson(context);
        }

        @JavascriptInterface
        public String getWebViewCompatInfo() {
            return MainActivity.detectWebViewVersion(context).toJson();
        }

        @JavascriptInterface
        public boolean isSystemDarkMode() {
            return MainActivity.isSystemDarkMode(context);
        }

        @JavascriptInterface
        public String getDynamicColors() {
            return MainActivity.readDynamicColorsJson(context);
        }

        @JavascriptInterface
        public void setSystemBarAppearance(
            String surfaceBgHex,
            String navBarBgHex,
            boolean lightStatusIcons,
            boolean lightNavIcons
        ) {
            if (!(context instanceof MainActivity)) return;
            final MainActivity activity = (MainActivity) context;
            mainHandler.post(() -> activity.applySystemBarAppearance(
                surfaceBgHex,
                navBarBgHex,
                lightStatusIcons,
                lightNavIcons
            ));
        }

        @JavascriptInterface
        public String getNativeUiPref(String key) {
            if (context == null || key == null) return "";
            String normalizedKey = key.trim();
            if (normalizedKey.isEmpty()) return "";
            try {
                SharedPreferences prefs = context.getSharedPreferences(
                    ThemeBridgeHelper.PREF_FILE_NAME,
                    Context.MODE_PRIVATE
                );
                String value = prefs.getString(normalizedKey, "");
                return value == null ? "" : value;
            } catch (Throwable ignored) {
                return "";
            }
        }

        @JavascriptInterface
        public void setNativeUiPref(String key, String value) {
            if (context == null || key == null) return;
            String normalizedKey = key.trim();
            if (normalizedKey.isEmpty()) return;
            try {
                SharedPreferences prefs = context.getSharedPreferences(
                    ThemeBridgeHelper.PREF_FILE_NAME,
                    Context.MODE_PRIVATE
                );
                if (value == null) {
                    prefs.edit().remove(normalizedKey).apply();
                } else {
                    prefs.edit().putString(normalizedKey, value).apply();
                }
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public void removeNativeUiPref(String key) {
            if (context == null || key == null) return;
            String normalizedKey = key.trim();
            if (normalizedKey.isEmpty()) return;
            try {
                SharedPreferences prefs = context.getSharedPreferences(
                    ThemeBridgeHelper.PREF_FILE_NAME,
                    Context.MODE_PRIVATE
                );
                prefs.edit().remove(normalizedKey).apply();
            } catch (Throwable ignored) {
            }
        }

        @JavascriptInterface
        public void copyToClipboard(String text) {
            ClipboardManager manager =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText("GKD Rule Studio", text));
            }
        }

        @JavascriptInterface
        public void openExternalUrl(String url) {
            Uri uri = Uri.parse(url);
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) ||
                !"github.com".equals(host)) return;
            mainHandler.post(() -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                    intent.addCategory(Intent.CATEGORY_BROWSABLE);
                    context.startActivity(intent);
                } catch (Exception cause) {
                    Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void openDouyinSearch() {
            mainHandler.post(() -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("snssdk1128://search?keyword=ooo35194"));
                    intent.setPackage("com.ss.android.ugc.aweme");
                    intent.addCategory(Intent.CATEGORY_BROWSABLE);
                    context.startActivity(intent);
                } catch (Exception cause) {
                    copyToClipboard("ooo35194");
                    Toast.makeText(context, "未找到抖音，抖音号已复制", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void openNativeStudio() {
            mainHandler.post(() -> {
                if (closed || context == null) return;
                if (context instanceof Activity) {
                    Activity host = (Activity) context;
                    if (host.isFinishing() || host.isDestroyed()) return;
                }
                try {
                    Intent intent = new Intent(context, NativeStudioActivity.class);
                    if (!(context instanceof Activity)) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    }
                    context.startActivity(intent);
                } catch (Throwable cause) {
                    Toast.makeText(context, "无法打开 Compose 原生工作台", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void setBackVisible(boolean visible) {
            if (closed) return;
            if (context instanceof MainActivity) {
                ((MainActivity) context).jsCanHandleBack = visible;
            }
            if (!(context instanceof Activity)) return;
            final Activity activity = (Activity) context;
            mainHandler.post(() -> {
                if (closed || activity.isFinishing() || activity.isDestroyed()) return;
                if (activity.getActionBar() != null) {
                    activity.getActionBar().setDisplayHomeAsUpEnabled(visible);
                }
            });
        }

        /**
         * 保存前端导出的文件（base64）。API 29+ 写入公共下载目录
         * Download/GKD Rule Studio/（MediaStore，无需权限）；老系统落到应用
         * 外部私有目录并 Toast 提示完整路径。
         */
        @JavascriptInterface
        public void saveFile(String fileName, String mimeType, String base64) {
            final byte[] bytes;
            try {
                bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
            } catch (Exception cause) {
                toast("导出失败：文件内容解码失败");
                return;
            }
            final String safeName = fileName == null ? "" : fileName.trim();
            if (safeName.isEmpty() || safeName.contains("/") || safeName.contains("\\")) {
                toast("导出失败：文件名非法");
                return;
            }
            networkExecutor.execute(() -> {
                String savedLabel;
                try {
                    savedLabel = saveFileInternal(safeName, mimeType, bytes);
                } catch (Exception cause) {
                    String reason = cause.getMessage() == null ? "未知错误" : cause.getMessage();
                    toast("导出失败：" + reason);
                    return;
                }
                toast("已导出 " + savedLabel);
            });
        }

        private String saveFileInternal(String fileName, String mimeType, byte[] bytes)
            throws Exception {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
                values.put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/GKD Rule Studio"
                );
                Uri uri = context
                    .getContentResolver()
                    .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    throw new Exception("无法创建下载文件");
                }
                try (OutputStream out = context.getContentResolver().openOutputStream(uri)) {
                    if (out == null) {
                        throw new Exception("无法打开输出流");
                    }
                    out.write(bytes);
                    out.flush();
                }
                return "Download/GKD Rule Studio/" + fileName;
            }
            File dir = context.getExternalFilesDir(null);
            if (dir == null) {
                dir = context.getFilesDir();
            }
            File target = new File(dir, fileName);
            try (FileOutputStream out = new FileOutputStream(target)) {
                out.write(bytes);
                out.flush();
            }
            return target.getAbsolutePath();
        }

        private void toast(String text) {
            if (closed) return;
            mainHandler.post(() -> {
                if (closed) return;
                if (context instanceof Activity) {
                    Activity activity = (Activity) context;
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                }
                Toast.makeText(context, text, Toast.LENGTH_LONG).show();
            });
        }

        @JavascriptInterface
        public void getAppUpdateInfo(String requestId) {
            networkExecutor.execute(() -> {
                try {
                    PackageInfo info = context
                        .getPackageManager()
                        .getPackageInfo(context.getPackageName(), 0);
                    JSONObject result = new JSONObject();
                    result.put("ok", true);
                    result.put("versionName", info.versionName);
                    result.put("versionCode", info.versionCode);
                    emitResult(requestId, result);
                } catch (Exception cause) {
                    emitResult(requestId, errorResult("读取版本失败：" + cause.getMessage(), -1));
                }
            });
        }

        private boolean canInstallPackage() {
            if (Build.VERSION.SDK_INT < 26) return true;
            try {
                return context.getPackageManager().canRequestPackageInstalls();
            } catch (Exception ignored) {
                return true;
            }
        }

        @JavascriptInterface
        public void canInstallApk(String requestId) {
            JSONObject result = new JSONObject();
            try {
                result.put("ok", true);
                result.put("allowed", canInstallPackage());
                result.put("sdk", Build.VERSION.SDK_INT);
            } catch (Exception ignored) {
            }
            emitResult(requestId, result);
        }

        @JavascriptInterface
        public void openInstallSettings() {
            if (Build.VERSION.SDK_INT < 26) return;
            try {
                Intent intent = new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.getPackageName())
                );
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
            } catch (Exception cause) {
                toast("无法打开安装设置：" + cause.getMessage());
            }
        }

        /**
         * 依次尝试 urlsJson（JSON 数组）里的下载地址下载 APK 到应用外部私有目录，
         * 全部失败才算失败;下载成功后校验 sha256,不匹配则报错并删除文件。
         * 进度回调:window.__GkdUpdateProgress(requestId, {percent,received,total})。
         */
        @JavascriptInterface
        public void downloadApk(
            String requestId,
            String urlsJson,
            String expectedSha256,
            String fileName
        ) {
            networkExecutor.execute(() -> {
                String lastError = "没有可用的下载地址";
                try {
                    JSONArray urls = new JSONArray(urlsJson);
                    if (urls.length() == 0) {
                        emitResult(requestId, errorResult(lastError, -1));
                        return;
                    }
                    final String safeName = (fileName == null || fileName.trim().isEmpty())
                        ? "gkd-rule-studio-update.apk"
                        : fileName.trim().replace('\\', '_').replace('/', '_');
                    File dir = context.getExternalFilesDir(null);
                    if (dir == null) {
                        dir = context.getFilesDir();
                    }
                    final File target = new File(dir, safeName);
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                    for (int i = 0; i < urls.length(); i++) {
                        String urlValue = urls.optString(i);
                        try {
                            long received = downloadFile(urlValue, target, requestId);
                            String actualSha256 = sha256Of(target);
                            if (
                                expectedSha256 != null &&
                                !expectedSha256.trim().isEmpty() &&
                                !expectedSha256.trim().equalsIgnoreCase(actualSha256)
                            ) {
                                //noinspection ResultOfMethodCallIgnored
                                target.delete();
                                emitResult(
                                    requestId,
                                    errorResult("校验失败:sha256 不匹配", -1)
                                );
                                return;
                            }
                            JSONObject result = new JSONObject();
                            result.put("ok", true);
                            result.put("path", target.getAbsolutePath());
                            result.put("bytes", received);
                            result.put("sha256", actualSha256);
                            emitResult(requestId, result);
                            return;
                        } catch (Exception cause) {
                            // 网络类失败换下一个镜像;哈希不匹配已在上方直接返回
                            lastError = cause.getMessage() == null
                                ? "下载失败（第 " + (i + 1) + " 个地址）"
                                : cause.getMessage();
                        }
                    }
                    emitResult(requestId, errorResult(lastError, -1));
                } catch (Exception cause) {
                    emitResult(
                        requestId,
                        errorResult(cause.getMessage() == null ? "下载失败" : cause.getMessage(), -1)
                    );
                }
            });
        }

        @JavascriptInterface
        public void installApk(String requestId, String filePath) {
            try {
                File file = new File(filePath);
                if (!file.exists()) {
                    emitResult(requestId, errorResult("安装包不存在", -1));
                    return;
                }
                if (!canInstallPackage()) {
                    JSONObject result = new JSONObject();
                    result.put("ok", false);
                    result.put("needPermission", true);
                    result.put("status", -1);
                    result.put("body", "");
                    result.put("error", "需要允许安装未知应用");
                    emitResult(requestId, result);
                    return;
                }
                Uri uri = Uri.parse(
                    "content://" + ApkFileProvider.authority(context) + file.getAbsolutePath()
                );
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setDataAndType(uri, "application/vnd.android.package-archive");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
                JSONObject result = new JSONObject();
                result.put("ok", true);
                result.put("launched", true);
                emitResult(requestId, result);
            } catch (Exception cause) {
                emitResult(requestId, errorResult(cause.getMessage(), -1));
            }
        }

        /** 下载 URL 到 target（覆盖写入），边下边发进度，返回实际写入字节数。 */
        private long downloadFile(String urlValue, File target, String requestId)
            throws Exception {
            HttpURLConnection connection = (HttpURLConnection) new URL(urlValue).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(60000);
            connection.setRequestMethod("GET");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                connection.disconnect();
                throw new Exception("下载失败：HTTP " + status);
            }
            long total = Math.max(0, connection.getContentLengthLong());
            long received = 0;
            long lastEmitAt = 0;
            try (
                InputStream input = new BufferedInputStream(connection.getInputStream());
                OutputStream output = new FileOutputStream(target)
            ) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    received += count;
                    long now = System.currentTimeMillis();
                    if (now - lastEmitAt >= 250 || received >= total) {
                        lastEmitAt = now;
                        emitProgress(requestId, total, received);
                    }
                }
            } finally {
                connection.disconnect();
            }
            if (total > 0 && received != total) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                throw new Exception("下载中断：已接收 " + received + "/" + total + " 字节");
            }
            return received;
        }

        private String sha256Of(File file) throws Exception {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream stream = new BufferedInputStream(new FileInputStream(file))) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    digest.update(buffer, 0, count);
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        }

        private void emitProgress(String requestId, long total, long received) {
            if (!canDeliverToWebView()) return;
            JSONObject payload = new JSONObject();
            try {
                payload.put("percent", total > 0 ? (int) (received * 100 / total) : -1);
                payload.put("received", received);
                payload.put("total", total);
            } catch (Exception ignored) {
            }
            final String script = "window.__GkdUpdateProgress && window.__GkdUpdateProgress("
                + JSONObject.quote(requestId)
                + ","
                + payload.toString()
                + ")";
            dispatchJsToWebView(script);
        }

        @JavascriptInterface
        public void getJson(
            String requestId,
            String url,
            String headersJson,
            int timeoutMs
        ) {
            executeJsonRequestAsync(requestId, "GET", url, headersJson, null, timeoutMs);
        }

        @JavascriptInterface
        public void postJson(
            String requestId,
            String url,
            String headersJson,
            String bodyJson,
            int timeoutMs
        ) {
            executeJsonRequestAsync(requestId, "POST", url, headersJson, bodyJson, timeoutMs);
        }

        private void executeJsonRequestAsync(
            String requestId,
            String method,
            String url,
            String headersJson,
            String bodyJson,
            int timeoutMs
        ) {
            if (closed || networkExecutor.isShutdown() || timeoutExecutor.isShutdown()) {
                emitResult(requestId, errorResult("bridge closed", -1));
                return;
            }
            int safeTimeoutMs = BridgeHttpHelper.clampTimeoutMs(timeoutMs);
            AtomicBoolean completed = new AtomicBoolean(false);
            AtomicReference<HttpURLConnection> activeConnection = new AtomicReference<>(null);
            final ScheduledFuture<?>[] watchdog = new ScheduledFuture<?>[1];
            Runnable scheduleWatchdog = () -> {
                watchdog[0] = timeoutExecutor.schedule(() -> {
                    if (!completed.compareAndSet(false, true)) return;
                    HttpURLConnection connection = activeConnection.get();
                    if (connection != null) {
                        connection.disconnect();
                    }
                    emitResult(requestId, errorResult("timeout", -1));
                }, safeTimeoutMs + 1500L, TimeUnit.MILLISECONDS);
            };
            scheduleWatchdog.run();

            networkExecutor.execute(() -> {
                try {
                    Map<String, String> headers = parseHeaders(headersJson);
                    BridgeHttpHelper.HttpResult httpResult;
                    try {
                        httpResult = BridgeHttpHelper.executeJsonRequest(
                            method,
                            url,
                            headers,
                            bodyJson,
                            safeTimeoutMs,
                            activeConnection
                        );
                    } catch (Exception firstCause) {
                        if (!BridgeHttpHelper.isRetriableNetworkAbort(firstCause) || completed.get()) {
                            throw firstCause;
                        }
                        // Reschedule the watchdog for the retry so it gets a full timeout window.
                        cancelWatchdog(watchdog[0]);
                        scheduleWatchdog.run();
                        httpResult = BridgeHttpHelper.executeJsonRequest(
                            method,
                            url,
                            headers,
                            bodyJson,
                            safeTimeoutMs,
                            activeConnection
                        );
                    }
                    if (completed.compareAndSet(false, true)) {
                        emitResult(requestId, toJsonResult(httpResult));
                    }
                } catch (Exception cause) {
                    if (completed.compareAndSet(false, true)) {
                        emitResult(
                            requestId,
                            errorResult(
                                cause.getMessage() == null ? "请求失败" : cause.getMessage(),
                                -1
                            )
                        );
                    }
                } finally {
                    cancelWatchdog(watchdog[0]);
                    activeConnection.set(null);
                }
            });
        }

        private static void cancelWatchdog(ScheduledFuture<?> future) {
            if (future != null) {
                future.cancel(false);
            }
        }

        private static Map<String, String> parseHeaders(String headersJson) throws Exception {
            Map<String, String> headers = new LinkedHashMap<>();
            if (headersJson == null) return headers;
            String trimmed = headersJson.trim();
            if (trimmed.isEmpty() || "null".equals(trimmed)) {
                return headers;
            }
            JSONObject obj = new JSONObject(trimmed);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (key != null && !key.trim().isEmpty()) {
                    headers.put(key, obj.optString(key));
                }
            }
            return headers;
        }

        private static JSONObject toJsonResult(BridgeHttpHelper.HttpResult httpResult) throws Exception {
            JSONObject result = new JSONObject();
            result.put("ok", httpResult.ok);
            result.put("status", httpResult.status);
            result.put("body", httpResult.body);
            if (!httpResult.ok) {
                result.put("error", httpResult.error);
            }
            return result;
        }

        private JSONObject errorResult(String error, int status) {
            JSONObject result = new JSONObject();
            try {
                result.put("ok", false);
                result.put("status", status);
                result.put("body", "");
                result.put("error", error);
            } catch (Exception ignored) {
            }
            return result;
        }

        private void emitResult(String requestId, JSONObject result) {
            if (!canDeliverToWebView()) return;
            final String script = "window.__GkdAndroidBridgeResult && window.__GkdAndroidBridgeResult("
                + JSONObject.quote(requestId)
                + ","
                + result.toString()
                + ")";
            dispatchJsToWebView(script);
        }

    }
}
