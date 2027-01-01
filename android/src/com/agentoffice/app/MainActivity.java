package com.agentoffice.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String TAG = "OfficeStartup";
    private static final String TAG_BRIDGE = "OfficeBridge";
    private static final String ORIGIN = "https://office.invalid/";
    private static final String AVATAR_PREFIX = ORIGIN + "avatars/";
    private static final Set<String> AVATARS = new HashSet<>(Arrays.asList(
            "chatgpt.png", "deepseek.png", "doubao.png", "gemini.png", "grok.png", "nono.png",
            "claude.png"));

    private FrameLayout root;
    private WebView webView;
    private View fallbackView;
    private OfficeService service;
    private UpdateManager updateManager;
    private final ExecutorService io = Executors.newCachedThreadPool();
    private volatile boolean destroyed = false;
    private String fallbackTitle;
    private String fallbackDetail;
    private boolean fallbackRetry;

    public static void installLogSink() {
        Diag.install((level, tag, msg, t) -> {
            try {
                if (level == Diag.ERROR) Log.e(tag, msg, t);
                else if (level == Diag.WARN) Log.w(tag, msg, t);
                else Log.i(tag, msg);
            } catch (Throwable ignored) {
            }
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        installLogSink();
        photos=new PhotoStore(getApplicationContext());
        try {
            Log.i(TAG, "onCreate device=" + Build.MANUFACTURER + " " + Build.MODEL
                    + " api=" + Build.VERSION.SDK_INT + " release=" + Build.VERSION.RELEASE
                    + " night=" + isNightMode());
        } catch (Throwable ignored) {
        }

        try {
            configureWindow();
        } catch (Throwable t) {
            Log.w(TAG, "configureWindow failed: " + t.getClass().getName(), t);
        }

        root = new FrameLayout(this);
        try {
            root.setBackgroundColor(appColor(R.color.app_bar_bg));
        } catch (Throwable ignored) {
        }
        try {
            setContentView(root);
        } catch (Throwable t) {
            Log.e(TAG, "setContentView failed", t);
            try {
                setContentView(new TextView(this));
            } catch (Throwable ignored) {
            }
            return;
        }

        try {
            applyRootInsets();
        } catch (Throwable t) {
            Log.w(TAG, "applyRootInsets failed: " + t.getClass().getName(), t);
        }

        service = createServiceSafely();
        try {
            updateManager = new UpdateManager(getApplicationContext());
        } catch (Throwable t) {
            Log.w(TAG, "UpdateManager init failed: " + t.getClass().getName(), t);
        }
        try {
            startWebView();
        } catch (Throwable t) {
            Log.e(TAG, "startWebView failed", t);
            showFallback("启动失败", "页面初始化异常：" + describe(t), true);
        }
        Log.i(TAG, "onCreate finished");
    }

    private int appColor(int resId) {
        try {
            return getColor(resId);
        } catch (Throwable t) {
            Log.w(TAG, "color resource failed: " + t.getClass().getSimpleName());
            return Color.BLACK;
        }
    }

    private boolean isNightMode() {
        try {
            int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return mode == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable t) {
            return false;
        }
    }

    private int dialogThemeRes() {
        return isNightMode()
                ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert;
    }

    private void configureWindow() {
        Window window = getWindow();
        boolean night = isNightMode();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (Build.VERSION.SDK_INT >= 30) {
            // Android 15 (targetSdk 35) enforces edge-to-edge and expects ALWAYS for
            // non-floating windows; legacy SHORT_EDGES can crash launch on some ROMs.
            try {
                WindowManager.LayoutParams attrs = window.getAttributes();
                attrs.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                window.setAttributes(attrs);
            } catch (Throwable t) {
                Log.w(TAG, "cutout mode failed: " + t.getClass().getSimpleName());
            }
            try {
                window.setStatusBarColor(Color.TRANSPARENT);
                window.setNavigationBarColor(Color.TRANSPARENT);
            } catch (Throwable t) {
                Log.w(TAG, "bar color failed: " + t.getClass().getSimpleName());
            }
            try {
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(false);
            } catch (Throwable t) {
                Log.w(TAG, "bar contrast failed: " + t.getClass().getSimpleName());
            }
            try {
                window.setDecorFitsSystemWindows(false);
            } catch (Throwable t) {
                Log.w(TAG, "setDecorFitsSystemWindows failed: " + t.getClass().getSimpleName());
            }
            try {
                WindowInsetsController controller = window.getInsetsController();
                if (controller != null) {
                    int lightMask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    controller.setSystemBarsAppearance(night ? 0 : lightMask, lightMask);
                }
            } catch (Throwable t) {
                Log.w(TAG, "systemBarsAppearance failed: " + t.getClass().getSimpleName());
            }
        } else {
            window.setStatusBarColor(appColor(R.color.app_bar_bg));
            boolean lightNav = !night && Build.VERSION.SDK_INT >= 27;
            window.setNavigationBarColor(
                    !night && Build.VERSION.SDK_INT < 27
                            ? appColor(R.color.app_nav_legacy_bg)
                            : appColor(R.color.app_bar_bg));
            int flags = 0;
            if (!night) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (lightNav) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            window.getDecorView().setSystemUiVisibility(flags);
        }
    }

    private void applyThemeToPage(WebView wv) {
        if (destroyed || wv == null) return;
        final String mode = isNightMode() ? "dark" : "light";
        try {
            wv.evaluateJavascript(
                    "(function(){try{if(window.__officeSetTheme)window.__officeSetTheme('" + mode
                            + "');}catch(e){}})()",
                    null);
        } catch (Throwable t) {
            Log.w(TAG, "theme sync failed: " + t.getClass().getSimpleName());
        }
    }

    private void applySystemTheme() {
        try {
            // Re-apply AppTheme; values-night supplies the dark variant after uiMode changes.
            setTheme(R.style.AppTheme);
        } catch (Throwable t) {
            Log.w(TAG, "setTheme failed: " + t.getClass().getSimpleName());
        }
        try {
            configureWindow();
        } catch (Throwable t) {
            Log.w(TAG, "configureWindow failed: " + t.getClass().getSimpleName());
        }
        try {
            if (root != null) root.setBackgroundColor(appColor(R.color.app_bar_bg));
        } catch (Throwable t) {
            Log.w(TAG, "root background failed: " + t.getClass().getSimpleName());
        }
        try {
            WebView wv = webView;
            if (wv != null) wv.setBackgroundColor(appColor(R.color.app_window_bg));
        } catch (Throwable t) {
            Log.w(TAG, "webview background failed: " + t.getClass().getSimpleName());
        }
        applyThemeToPage(webView);
    }

    private void applyRootInsets() {
        if (Build.VERSION.SDK_INT < 30) return;
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            try {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
                return WindowInsets.CONSUMED;
            } catch (Throwable t) {
                Log.w(TAG, "insets apply failed: " + t.getClass().getSimpleName());
                return insets;
            }
        });
        root.requestApplyInsets();
    }

    private OfficeService createServiceSafely() {
        ConfigStore store;
        try {
            store = new SecureConfigStore(getApplicationContext());
        } catch (Throwable t) {
            Log.w(TAG, "SecureConfigStore init failed: " + t.getClass().getName(), t);
            store = new ConfigStore() {
                @Override
                public JSONObject load(String id) throws Exception {
                    throw new IOException("config store unavailable");
                }

                @Override
                public void save(String id, JSONObject cfg) throws Exception {
                    throw new IOException("config store unavailable");
                }

                @Override
                public void clear(String id) throws Exception {
                    throw new IOException("config store unavailable");
                }
            };
        }
        try {
            OfficeService created = new OfficeService(store,photos::encode);
            Log.i(TAG, "service ready");
            return created;
        } catch (Throwable t) {
            Log.e(TAG, "OfficeService init failed", t);
            return null;
        }
    }

    private void logWebViewProvider() {
        try {
            PackageInfo info = WebView.getCurrentWebViewPackage();
            if (info != null) {
                Log.i(TAG, "WebView provider=" + info.packageName + " version=" + info.versionName);
            } else {
                Log.w(TAG, "WebView provider=none");
            }
        } catch (Throwable t) {
            Log.w(TAG, "WebView provider query failed: " + t.getClass().getSimpleName());
        }
    }

    private void applyWebSettings(WebView wv) {
        WebSettings settings;
        try {
            settings = wv.getSettings();
        } catch (Throwable t) {
            Log.w(TAG, "getSettings failed: " + t.getClass().getSimpleName());
            return;
        }
        if (settings == null) {
            Log.w(TAG, "getSettings returned null");
            return;
        }
        runSetting("js", () -> settings.setJavaScriptEnabled(true));
        runSetting("dom", () -> settings.setDomStorageEnabled(true));
        runSetting("db", () -> settings.setDatabaseEnabled(false));
        runSetting("fileAccess", () -> settings.setAllowFileAccess(false));
        runSetting("contentAccess", () -> settings.setAllowContentAccess(false));
        runSetting("fileFromFile", () -> settings.setAllowFileAccessFromFileURLs(false));
        runSetting("universalFromFile", () -> settings.setAllowUniversalAccessFromFileURLs(false));
        runSetting("zoom", () -> settings.setSupportZoom(false));
        runSetting("builtinZoom", () -> settings.setBuiltInZoomControls(false));
        runSetting("displayZoom", () -> settings.setDisplayZoomControls(false));
        runSetting("wideViewport", () -> settings.setUseWideViewPort(true));
        runSetting("overview", () -> settings.setLoadWithOverviewMode(false));
        runSetting("textZoom", () -> settings.setTextZoom(100));
        runSetting("jsWindows", () -> settings.setJavaScriptCanOpenWindowsAutomatically(false));
        runSetting("multiWindow", () -> settings.setSupportMultipleWindows(false));
        runSetting("mediaGesture", () -> settings.setMediaPlaybackRequiresUserGesture(true));
        runSetting("mixedContent", () -> settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW));
        runSetting("geo", () -> settings.setGeolocationEnabled(false));
        runSetting("formData", () -> settings.setSaveFormData(false));
        runSetting("cache", () -> settings.setCacheMode(WebSettings.LOAD_NO_CACHE));
        runSetting("safeBrowsing", () -> settings.setSafeBrowsingEnabled(true));
        if (Build.VERSION.SDK_INT >= 33) {
            runSetting("algorithmicDarkening", () -> settings.setAlgorithmicDarkeningAllowed(false));
        } else if (Build.VERSION.SDK_INT >= 29) {
            runSetting("forceDark", () -> settings.setForceDark(WebSettings.FORCE_DARK_OFF));
        }
    }

    private static void runSetting(String name, Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            Log.w(TAG, "WebSettings " + name + " failed: " + t.getClass().getSimpleName());
        }
    }

    private void startWebView() {
        if (destroyed || root == null) return;
        removeFallbackView();
        teardownWebView();
        try {
            logWebViewProvider();
            runSetting("debugging", () -> WebView.setWebContentsDebuggingEnabled(false));
            try {
                CookieManager.getInstance().setAcceptCookie(false);
            } catch (Throwable t) {
                Log.w(TAG, "CookieManager failed: " + t.getClass().getSimpleName());
            }

            WebView wv = new WebView(this);
            wv.setBackgroundColor(appColor(R.color.app_window_bg));
            applyWebSettings(wv);
            try {
                wv.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            } catch (Throwable t) {
                Log.w(TAG, "autofill failed: " + t.getClass().getSimpleName());
            }
            wv.addJavascriptInterface(new Bridge(this), "OfficeBridge");
            wv.setWebViewClient(new LocalClient());
            wv.setWebChromeClient(new OfficeChromeClient());
            webView = wv;
            root.addView(wv, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            Log.i(TAG, "WebView created, loading page");
            wv.loadUrl(ORIGIN);
        } catch (Throwable t) {
            Log.e(TAG, "WebView start failed", t);
            try {
                teardownWebView();
            } catch (Throwable ignored) {
            }
            showFallback("无法加载页面",
                    "系统 WebView 初始化失败：" + describe(t)
                            + "\n请确认「Android System WebView」已在系统设置中启用并更新，然后点「重试」。",
                    true);
        }
    }

    private void teardownWebView() {
        WebView old = webView;
        webView = null;
        if (old == null) return;
        try {
            old.stopLoading();
        } catch (Throwable ignored) {
        }
        try {
            old.removeJavascriptInterface("OfficeBridge");
        } catch (Throwable ignored) {
        }
        try {
            if (old.getParent() instanceof ViewGroup) {
                ((ViewGroup) old.getParent()).removeView(old);
            }
        } catch (Throwable ignored) {
        }
        try {
            old.destroy();
        } catch (Throwable ignored) {
        }
    }

    private void removeFallbackView() {
        View old = fallbackView;
        fallbackView = null;
        if (old == null) return;
        try {
            if (old.getParent() instanceof ViewGroup) {
                ((ViewGroup) old.getParent()).removeView(old);
            }
        } catch (Throwable ignored) {
        }
    }

    private int dp(int value) {
        try {
            return Math.round(getResources().getDisplayMetrics().density * value);
        } catch (Throwable t) {
            return value;
        }
    }

    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        String name = t.getClass().getName();
        String msg = "";
        try {
            msg = t.getMessage();
        } catch (Throwable ignored) {
        }
        if (msg != null) {
            msg = msg.replace('\n', ' ').replace('\r', ' ').trim();
            if (msg.length() > 240) msg = msg.substring(0, 240) + "…";
        } else {
            msg = "";
        }
        return msg.isEmpty() ? name : name + "：" + msg;
    }

    private void postToUi(Runnable action) {
        if (destroyed) return;
        try {
            runOnUiThread(() -> {
                if (destroyed) return;
                try {
                    action.run();
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void postFallback(final String title, final String detail, final boolean retry) {
        try {
            if (root != null) {
                root.post(() -> showFallback(title, detail, retry));
            } else {
                showFallback(title, detail, retry);
            }
        } catch (Throwable ignored) {
        }
    }

    private void showFallback(final String title, final String detail, final boolean retry) {
        postToUi(() -> showFallbackOnUi(title, detail, retry));
    }

    private void showFallbackOnUi(final String title, final String detail, final boolean retry) {
        if (destroyed || root == null) return;
        fallbackTitle = title;
        fallbackDetail = detail;
        fallbackRetry = retry;
        try {
            teardownWebView();
        } catch (Throwable ignored) {
        }
        removeFallbackView();
        try {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            box.setBackgroundColor(appColor(R.color.app_window_bg));
            int pad = dp(28);
            box.setPadding(pad, pad, pad, pad);

            TextView titleView = new TextView(this);
            titleView.setText(title);
            titleView.setTextColor(appColor(R.color.app_fallback_title));
            titleView.setTextSize(20);
            titleView.setTypeface(Typeface.DEFAULT_BOLD);
            titleView.setGravity(Gravity.CENTER);
            box.addView(titleView);

            TextView detailView = new TextView(this);
            detailView.setText(detail);
            detailView.setTextColor(appColor(R.color.app_fallback_detail));
            detailView.setTextSize(14);
            detailView.setGravity(Gravity.CENTER);
            detailView.setLineSpacing(dp(4), 1f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = dp(14);
            box.addView(detailView, dlp);

            Context buttonTheme = new ContextThemeWrapper(this, dialogThemeRes());
            int accentBg = appColor(R.color.app_accent);
            int onAccent = appColor(R.color.app_on_accent);
            if (retry) {
                Button retryBtn = new Button(buttonTheme);
                retryBtn.setText("重试");
                retryBtn.setAllCaps(false);
                retryBtn.setBackgroundTintList(ColorStateList.valueOf(accentBg));
                retryBtn.setTextColor(onAccent);
                retryBtn.setOnClickListener(v -> {
                    try {
                        Log.i(TAG, "retry clicked");
                        startWebView();
                    } catch (Throwable t) {
                        Log.e(TAG, "retry failed", t);
                    }
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.topMargin = dp(22);
                box.addView(retryBtn, blp);
            }

            Button exitBtn = new Button(buttonTheme);
            exitBtn.setText("退出");
            exitBtn.setAllCaps(false);
            exitBtn.setTextColor(appColor(R.color.app_fallback_title));
            exitBtn.setOnClickListener(v -> finish());
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.topMargin = dp(8);
            box.addView(exitBtn, elp);

            fallbackView = box;
            root.addView(box, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            Log.i(TAG, "fallback shown: " + title);
        } catch (Throwable t) {
            Log.e(TAG, "showFallback failed", t);
        }
    }

    private static String jsStringLiteral(String value) {
        String quoted = JSONObject.quote(value);
        return quoted
                .replace(String.valueOf((char) 0x2028), "\\u2028")
                .replace(String.valueOf((char) 0x2029), "\\u2029");
    }

    private void deliver(String json) {
        final String script;
        try {
            script = "window.__officeNativeReceive(" + jsStringLiteral(json) + ");";
        } catch (Throwable t) {
            Diag.w(TAG_BRIDGE, "encode failed: " + t.getClass().getSimpleName());
            return;
        }
        postToUi(() -> {
            WebView wv = webView;
            if (destroyed || wv == null) return;
            try {
                wv.evaluateJavascript(script, null);
            } catch (Throwable t) {
                Diag.w(TAG_BRIDGE, "evaluateJavascript failed: " + t.getClass().getSimpleName());
            }
        });
    }

    private void deliverServiceUnavailable(String raw) {
        try {
            JSONObject req = new JSONObject(raw);
            long seq = req.optLong("seq", 0);
            JSONObject result = new JSONObject();
            result.put("error", "本地服务初始化失败，请点重试或重启应用。");
            JSONObject resp = new JSONObject();
            resp.put("seq", seq);
            resp.put("result", result);
            deliver(resp.toString());
        } catch (Throwable t) {
            Diag.w(TAG_BRIDGE, "service unavailable: " + t.getClass().getSimpleName());
        }
    }

    private static JSONObject wrapResponse(long seq, JSONObject result) {
        JSONObject resp = new JSONObject();
        try {
            resp.put("seq", seq);
            resp.put("result", result == null ? JSONObject.NULL : result);
        } catch (Throwable ignored) {
        }
        return resp;
    }

    private static JSONObject updateError(String message) {
        JSONObject out = new JSONObject();
        try {
            out.put("status", "error");
            out.put("current", AppVersion.VERSION_NAME);
            out.put("error", message);
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** Runs on an io thread. Handles version/update actions locally, everything else via OfficeService. */
    private PhotoStore photos;
    private long pickerSeq;
    private void photoReply(long seq,JSONObject result){
        deliver(wrapResponse(seq,result).toString());
    }
    private void pick(long seq){
        if(pickerSeq!=0){photoReply(seq,updateError("请先完成上一次选择。"));return;}
        pickerSeq=seq;
        try{
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),130);
        }catch(Exception e){
            pickerSeq=0;
            photoReply(seq,updateError("无法打开系统相册。"));
        }
    }
    @Override protected void onActivityResult(int code,int status,Intent data){
        super.onActivityResult(code,status,data);
        if(code!=130||pickerSeq==0)return;
        long seq=pickerSeq;
        pickerSeq=0;
        Uri uri=data==null?null:data.getData();
        if(status!=RESULT_OK||uri==null){photoReply(seq,new JSONObject());return;}
        io.execute(()->{
            try{photoReply(seq,photos.importPhoto(uri));}
            catch(Throwable t){photoReply(seq,updateError("导入失败，请检查格式、剩余空间或换用较小图片。"));}
        });
    }

    private JSONObject handleBridgeRequest(String raw) {
        try {
            JSONObject req = new JSONObject(raw);
            long seq = req.optLong("seq", 0);
            String action = req.optString("action", "");
            if ("removePhoto".equals(action)){
                try{photos.remove(req.optString("photoId"));}catch(Exception e){return wrapResponse(seq,updateError("图片删除失败"));}
                return wrapResponse(seq,new JSONObject());
            }
            if ("getVersion".equals(action)) {
                JSONObject result = new JSONObject();
                result.put("version", AppVersion.VERSION_NAME);
                result.put("versionCode", AppVersion.VERSION_CODE);
                return wrapResponse(seq, result);
            }
            if ("checkUpdate".equals(action)) {
                JSONObject result;
                try {
                    result = updateManager != null
                            ? updateManager.check()
                            : updateError("更新模块不可用。");
                } catch (Throwable t) {
                    Diag.w(TAG_BRIDGE, "checkUpdate failed: " + t.getClass().getSimpleName());
                    result = updateError("检查失败，请检查网络后重试。");
                }
                return wrapResponse(seq, result);
            }
            if ("downloadUpdate".equals(action)) {
                JSONObject result;
                try {
                    result = updateManager != null
                            ? updateManager.downloadAndInstall(
                                    req.optString("url", ""), req.optString("name", ""))
                            : updateError("更新模块不可用。");
                } catch (Throwable t) {
                    Diag.w(TAG_BRIDGE, "downloadUpdate failed: " + t.getClass().getSimpleName());
                    result = updateError("下载失败，请稍后重试。");
                }
                return wrapResponse(seq, result);
            }
            OfficeService svc = service;
            if (svc == null) {
                JSONObject result = new JSONObject();
                result.put("error", "本地服务初始化失败，请点重试或重启应用。");
                return wrapResponse(seq, result);
            }
            return svc.handleRequest(raw);
        } catch (Throwable t) {
            Diag.w(TAG_BRIDGE, "request failed: " + t.getClass().getSimpleName());
            return null;
        }
    }

    /** Called on the WebView JavaBridge thread. Must never log raw or touch WebView directly. */
    void onBridgeMessage(final String raw) {
        if (destroyed || raw == null) return;
        if(raw.contains("pickPhoto")){
            try{
                JSONObject req=new JSONObject(raw);
                if("pickPhoto".equals(req.optString("action"))){
                    long seq=req.getLong("seq");
                    postToUi(()->pick(seq));
                    return;
                }
            }catch(Exception ignored){}
        }
        if (service == null && updateManager == null) {
            deliverServiceUnavailable(raw);
            return;
        }
        try {
            io.execute(() -> {
                if (destroyed) return;
                JSONObject response = handleBridgeRequest(raw);
                if (response != null && !destroyed) {
                    try {
                        deliver(response.toString());
                    } catch (Throwable t) {
                        Diag.w(TAG_BRIDGE, "deliver failed: " + t.getClass().getSimpleName());
                    }
                }
            });
        } catch (Throwable t) {
            Diag.w(TAG_BRIDGE, "dispatch failed: " + t.getClass().getSimpleName());
        }
    }

    /** Exposed to the page as window.OfficeBridge. Carries the desktop chrome.webview JSON contract. */
    public static final class Bridge {
        private final MainActivity host;

        Bridge(MainActivity host) {
            this.host = host;
        }

        @JavascriptInterface
        public void postMessage(final String raw) {
            try {
                host.onBridgeMessage(raw);
            } catch (Throwable t) {
                Diag.w(TAG_BRIDGE, "bridge failed: " + t.getClass().getSimpleName());
            }
        }
    }

    private final class LocalClient extends WebViewClient {
        private WebResourceResponse respond(Uri uri) {
            try {
                if (uri == null) return empty204();
                String url = uri.toString();
                if (ORIGIN.equals(url) || "https://office.invalid".equals(url)) {
                    return assetResponse("office.html", "text/html", "utf-8", true);
                }
                if(url.startsWith(ORIGIN+"photo/")||url.startsWith(ORIGIN+"thumb/"))
                    return photos.open(uri.getLastPathSegment(),url.startsWith(ORIGIN+"photo/"));
                if (url.startsWith(AVATAR_PREFIX)) {
                    String name = url.substring(AVATAR_PREFIX.length());
                    if (AVATARS.contains(name)) {
                        return assetResponse("avatars/" + name, "image/png", null, false);
                    }
                }
                String scheme = uri.getScheme();
                if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                    // Let WebView handle internal blob:/data: resources (e.g. the notes worker).
                    return null;
                }
                return empty204();
            } catch (Throwable t) {
                Log.w(TAG, "intercept failed: " + t.getClass().getSimpleName());
                return empty204();
            }
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            try {
                return respond(request == null ? null : request.getUrl());
            } catch (Throwable t) {
                return empty204();
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
            try {
                return respond(url == null ? null : Uri.parse(url));
            } catch (Throwable t) {
                return empty204();
            }
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            try {
                Uri uri = request == null ? null : request.getUrl();
                return uri == null || !ORIGIN.equals(uri.toString());
            } catch (Throwable t) {
                return true;
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return url == null || !ORIGIN.equals(url);
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            applyThemeToPage(view);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            applyThemeToPage(view);
            try {
                Log.i(TAG, "page finished");
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            try {
                if (request != null && request.isForMainFrame()) {
                    int code = error == null ? -1 : error.getErrorCode();
                    Log.w(TAG, "main frame error code=" + code);
                    postFallback("页面加载失败", "加载本地页面失败（错误码 " + code + "）。", true);
                }
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request,
                WebResourceResponse errorResponse) {
            try {
                if (request != null && request.isForMainFrame()) {
                    int code = errorResponse == null ? -1 : errorResponse.getStatusCode();
                    Log.w(TAG, "main frame http status=" + code);
                    postFallback("页面加载失败", "本地页面资源不可用（HTTP " + code + "）。", true);
                }
            } catch (Throwable ignored) {
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            try {
                Log.w(TAG, "WebView renderer gone didCrash=" + (detail != null && detail.didCrash()));
            } catch (Throwable ignored) {
            }
            if (destroyed) return true;
            // Return true so WebView does not kill the app; rebuild on the next UI loop.
            postFallback("页面渲染进程被系统回收",
                    "系统内存紧张或省电策略回收了 WebView 渲染进程。点「重试」重新载入。", true);
            return true;
        }
    }

    private WebResourceResponse assetResponse(String path, String mime, String encoding, boolean noStore) {
        try {
            InputStream in = getApplicationContext().getAssets().open(path);
            Map<String, String> headers = new HashMap<>();
            if (noStore) headers.put("Cache-Control", "no-store");
            headers.put("X-Content-Type-Options", "nosniff");
            return new WebResourceResponse(mime, encoding, 200, "OK", headers, in);
        } catch (Throwable t) {
            Log.w(TAG, "asset open failed: " + path + " " + t.getClass().getSimpleName());
            return empty204();
        }
    }

    private static WebResourceResponse empty204() {
        try {
            return new WebResourceResponse("text/plain", "utf-8", 204, "No Content",
                    new HashMap<>(), new ByteArrayInputStream(new byte[0]));
        } catch (Throwable t) {
            return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        }
    }

    private final class OfficeChromeClient extends WebChromeClient {
        @Override
        public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
            try {
                if (isFinishing() || isDestroyed()) {
                    result.cancel();
                    return true;
                }
                Context dialogContext = new ContextThemeWrapper(MainActivity.this, dialogThemeRes());
                new AlertDialog.Builder(dialogContext)
                        .setMessage(message)
                        .setPositiveButton("确定", (dialog, which) -> result.confirm())
                        .setNegativeButton("取消", (dialog, which) -> result.cancel())
                        .setOnCancelListener(dialog -> result.cancel())
                        .show();
            } catch (Throwable t) {
                try {
                    result.cancel();
                } catch (Throwable ignored) {
                }
            }
            return true;
        }

        @Override
        public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
            // Keep the release build quiet; never let page/network data reach logcat.
            return true;
        }
    }

    @Override
    public void onBackPressed() {
        WebView wv = webView;
        if (wv == null) {
            finish();
            return;
        }
        try {
            wv.evaluateJavascript(
                    "(function(){try{return !!(window.__officeHandleBack&&window.__officeHandleBack());}catch(e){return false;}})()",
                    value -> {
                        if (!"true".equals(value)) finish();
                    });
        } catch (Throwable t) {
            Log.w(TAG, "back handling failed: " + t.getClass().getSimpleName());
            finish();
        }
    }

    @Override
    protected void onPause() {
        flushDraftToStorage();
        super.onPause();
    }

    private void flushDraftToStorage() {
        WebView wv = webView;
        if (wv == null) return;
        try {
            wv.evaluateJavascript(
                    "(function(){try{return !!(window.__officeFlushDraft&&window.__officeFlushDraft());}catch(e){return false;}})()",
                    null);
        } catch (Throwable t) {
            Log.w(TAG, "draft flush failed: " + t.getClass().getSimpleName());
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        try {
            Log.i(TAG, "onConfigurationChanged night=" + isNightMode());
            applySystemTheme();
            if (fallbackView != null && fallbackTitle != null) {
                showFallbackOnUi(fallbackTitle, fallbackDetail, fallbackRetry);
            }
        } catch (Throwable t) {
            Log.w(TAG, "onConfigurationChanged failed: " + t.getClass().getSimpleName());
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        flushDraftToStorage();
        try {
            io.shutdownNow();
        } catch (Throwable ignored) {
        }
        try {
            teardownWebView();
        } catch (Throwable ignored) {
        }
        try {
            removeFallbackView();
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }
}
