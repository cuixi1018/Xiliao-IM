package com.cuixi.xiliao;

import android.Manifest;
import android.app.DownloadManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Bitmap;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends BridgeActivity {
    private static final int REQ_APP_PERMISSIONS = 1001;
    private static final int REQ_NOTIFY_PERMISSION = 1002;
    // 是否已回退到本地离线页面，避免重复回退
    private boolean offlineFallbackUsed = false;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 注意：不要在启动时主动 loadUrl 到本地地址（网络未就绪时会 ERR_CONNECTION_REFUSED）。
        // 正确做法是「被动兜底」：仅当线上主页面加载失败时才回退到本地内置页面，
        // 这样断网也能打开界面；联网后由前端自动切回线上域名恢复消息与数据。
        setupOfflineFallback();

        // 暴露本机已安装版本号给网页，供应用内更新检测使用。
        // 关键：网页是热加载的，版本必须从 APK 原生读取，否则老用户永远检测不到更新。
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                WebView wv = getBridge().getWebView();
                if (wv != null) wv.addJavascriptInterface(new NativeBridge(), "XiliaoNative");
            } catch (Exception ignored) { }
        }, 200);

        // 等 WebView / Capacitor Bridge 初始化稳定后再申请运行时权限，
        // 避免首次启动时权限弹窗遮挡页面加载。
        new Handler(Looper.getMainLooper()).postDelayed(this::requestAppPermissions, 600);
    }

    // 提供给网页的原生桥：读取版本 + 系统级下载安装包
    public class NativeBridge {
        @JavascriptInterface
        public String getAppVersion() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception e) {
                return "";
            }
        }

        // 用系统 DownloadManager 下载安装包到公共下载目录，下载完成通知栏可点击安装。
        // 解决 WebView 内 window.open 下载 APK 被拦截、点击没反应的问题。
        @JavascriptInterface
        public void downloadFile(String url, String filename) {
            try {
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                req.setTitle("细聊安装包");
                req.setDescription("正在下载细聊安装包");
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                String name = (filename == null || filename.isEmpty()) ? "xiliao.apk" : filename;
                try {
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                } catch (Exception e) {
                    req.setDestinationInExternalFilesDir(MainActivity.this, Environment.DIRECTORY_DOWNLOADS, name);
                }
                String mime = name.toLowerCase().endsWith(".exe") ? "application/octet-stream"
                        : "application/vnd.android.package-archive";
                req.setMimeType(mime);
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm != null) dm.enqueue(req);
            } catch (Exception e) {
                // 下载失败静默处理，网页侧已有提示文案
            }
        }

        // 读取通知授权状态：'granted' | 'denied' | 'default'
        @JavascriptInterface
        public String getNotifyPermissionStatus() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED) return "granted";
                if (ActivityCompat.shouldShowRequestPermissionRationale(
                        MainActivity.this, Manifest.permission.POST_NOTIFICATIONS)) return "default";
                return "denied";
            }
            // Android 13 以下：通知权限默认开启，读取系统通知开关状态
            try {
                android.app.NotificationManager nm =
                        (android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                return (nm != null && nm.areNotificationsEnabled()) ? "granted" : "denied";
            } catch (Exception e) {
                return "granted";
            }
        }

        // 主动申请通知权限（Android 13+ 的 POST_NOTIFICATIONS）。
        // 设置页点击「开启系统通知权限」时调用，确保能真正弹出系统授权对话框。
        @JavascriptInterface
        public void requestNotifyPermissions() {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) {
                        ActivityCompat.requestPermissions(
                                MainActivity.this,
                                new String[]{Manifest.permission.POST_NOTIFICATIONS},
                                REQ_NOTIFY_PERMISSION);
                    }
                }
            });
        }

        // 用系统浏览器打开外部链接（下载页/官网）
        @JavascriptInterface
        public void openUrl(String url) {
            try {
                android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url));
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            } catch (Exception e) { /* ignore */ }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFY_PERMISSION) {
            // 通知权限弹窗关闭后，通知网页侧重新读取授权状态并刷新设置页文案
            try {
                WebView wv = getBridge().getWebView();
                if (wv != null) {
                    wv.evaluateJavascript(
                        "window.dispatchEvent(new Event('xiliao-notify-perm-changed'));", null);
                }
            } catch (Exception ignored) { }
        }
    }

    // 安装离线兜底 WebViewClient：线上主页面加载失败（断网/DNS 失败）时，
    // 自动回退到 APK 内置的本地页面 https://localhost/，保证断网也能打开界面。
    private void setupOfflineFallback() {
        try {
            com.getcapacitor.Bridge bridge = getBridge();
            if (bridge == null) return;
            bridge.setWebViewClient(new BridgeWebViewClient(bridge) {
                @Override
                public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    super.onReceivedError(view, request, error);
                    fallbackIfMainFrame(view, request);
                }

                @Override
                public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                    super.onReceivedHttpError(view, request, errorResponse);
                    fallbackIfMainFrame(view, request);
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    super.onPageFinished(view, url);
                    // 本地离线页面加载完成后，注入离线标记让全局提示条显示
                    if (url != null && url.contains("localhost")) {
                        view.evaluateJavascript(
                            "window.__XILIAO_OFFLINE__=true;window.dispatchEvent(new Event('xiliao-offline'));", null);
                    } else {
                        // 回到线上页面，清除离线标记并允许下次再次兜底
                        offlineFallbackUsed = false;
                        view.evaluateJavascript("window.__XILIAO_OFFLINE__=false;", null);
                    }
                }
            });
        } catch (Exception ignored) { }
    }

    private void fallbackIfMainFrame(WebView view, WebResourceRequest request) {
        if (request == null || !request.isForMainFrame()) return;
        if (offlineFallbackUsed) return;
        String url = request.getUrl() != null ? request.getUrl().toString() : "";
        // 仅线上主页面失败才回退，避免本地页面自身出错时循环
        if (!url.contains("xl.cuixi.qzz.io")) return;
        offlineFallbackUsed = true;
        try {
            view.loadUrl("https://localhost/");
        } catch (Exception e) {
            offlineFallbackUsed = false;
        }
    }

    private void requestAppPermissions() {
        String[] permissions = buildPermissions();
        if (permissions.length == 0) return;
        List<String> need = new ArrayList<>();
        for (String p : permissions) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                need.add(p);
            }
        }
        if (!need.isEmpty()) {
            ActivityCompat.requestPermissions(this, need.toArray(new String[0]), REQ_APP_PERMISSIONS);
        }
    }

    private String[] buildPermissions() {
        List<String> list = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+：通知 + 分区媒体权限
            list.add(Manifest.permission.POST_NOTIFICATIONS);
            list.add(Manifest.permission.READ_MEDIA_IMAGES);
            list.add(Manifest.permission.READ_MEDIA_VIDEO);
            list.add(Manifest.permission.READ_MEDIA_AUDIO);
        } else {
            list.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                list.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
        }
        return list.toArray(new String[0]);
    }
}
