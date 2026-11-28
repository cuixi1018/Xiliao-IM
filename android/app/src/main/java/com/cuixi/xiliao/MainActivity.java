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
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.getcapacitor.BridgeActivity;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends BridgeActivity {
    private static final int REQ_APP_PERMISSIONS = 1001;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 注意：不要在此手动 loadUrl 到本地地址。
        // APP 通过 Capacitor server.url 加载线上页面，原生已内置加载失败处理；
        // 启动瞬间网络常未就绪，主动判断离线并跳转到 localhost 会导致 ERR_CONNECTION_REFUSED。
        // 离线可用性由前端 OfflineBanner + Service Worker 缓存承担。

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
