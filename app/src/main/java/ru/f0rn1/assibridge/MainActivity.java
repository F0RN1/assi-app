package ru.f0rn1.assibridge;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final String PREFS = "assi";
    private static final String KEY_SERVER = "server";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_MAC = "wol_mac";
    private static final String KEY_BCAST = "wol_bcast";
    private static final String KEY_UIVER = "ui_version";
    private static final String APP_VERSION = "1.4";
    private static final int REQ_FILE = 1001;
    private static final int REQ_MIC = 1002;

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private LinearLayout root;
    private View setupView;
    private View offlineView;

    /* ---- сторож связи: раз в 30 с стучимся в /api/ping ---- */
    private final Handler hbHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService hbExec = Executors.newSingleThreadExecutor();
    private boolean hbStarted = false;
    private int hbFails = 0;
    private final Runnable hbTick = new Runnable() {
        @Override
        public void run() {
            pingOnce();
            hbHandler.postDelayed(this, 30000);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#080809"));
        setContentView(root);

        askMic();

        String server = prefs().getString(KEY_SERVER, "");
        if (server == null || server.isEmpty()) {
            showSetup();
        } else {
            ensureWeb();
            if (!APP_VERSION.equals(prefs().getString(KEY_UIVER, ""))) {
                web.clearCache(true);          // после обновления приложения — свежий интерфейс
                prefs().edit().putString(KEY_UIVER, APP_VERSION).apply();
            }
            String tok = prefs().getString(KEY_TOKEN, "");
            load(server + (tok == null || tok.isEmpty() ? "" : "#token=" + tok));
        }
        startHeartbeat();
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /* ---------- экран настройки адреса ---------- */

    private void showSetup() {
        if (setupView != null) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(56, 0, 56, 0);
        box.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("Assi");
        title.setTextColor(Color.WHITE);
        title.setTextSize(34);
        box.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Код подключения");
        hint.setTextColor(Color.parseColor("#8b93a1"));
        hint.setTextSize(14);
        hint.setPadding(0, 8, 0, 8);
        box.addView(hint);

        TextView sub = new TextView(this);
        sub.setText("Строка вида https://адрес/#token=… — её показывает установка на компьютере");
        sub.setTextColor(Color.parseColor("#5a6270"));
        sub.setTextSize(12);
        sub.setPadding(0, 0, 0, 20);
        box.addView(sub);

        final EditText input = new EditText(this);
        input.setHint("https://адрес/#token=…");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.parseColor("#5a6270"));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setSingleLine(true);
        box.addView(input);

        Button go = new Button(this);
        go.setText("Подключиться");
        go.setAllCaps(false);
        go.setOnClickListener(v -> {
            String raw = input.getText().toString().trim();
            if (raw.isEmpty()) { toast("Вставь код подключения"); return; }
            if (!raw.startsWith("http")) raw = "https://" + raw;
            String tok = "";
            int ti = raw.indexOf("token=");
            if (ti >= 0) {
                tok = raw.substring(ti + 6);
                int amp = tok.indexOf('&');
                if (amp >= 0) tok = tok.substring(0, amp);
                raw = raw.substring(0, ti);
            }
            tok = tok.trim();
            raw = raw.replaceAll("[?#&\\\\s]+$", "");
            if (!raw.endsWith("/")) raw = raw + "/";
            if (raw.replace("https://", "").replace("http://", "").replace("/", "").isEmpty()) {
                toast("Не вижу адрес в коде");
                return;
            }
            prefs().edit().putString(KEY_SERVER, raw).putString(KEY_TOKEN, tok).apply();
            hideSetup();
            load(raw + (tok.isEmpty() ? "" : "#token=" + tok));
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 24;
        box.addView(go, lp);

        setupView = box;
        root.addView(setupView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void hideSetup() {
        if (setupView != null) {
            root.removeView(setupView);
            setupView = null;
        }
    }

    /* ---------- экран «ноут не отвечает» ---------- */

    private boolean hasWol() {
        String mac = prefs().getString(KEY_MAC, "");
        return mac != null && !mac.isEmpty();
    }

    private void showOffline() {
        if (setupView != null) return;   // на экране настройки сервера сторожа нет
        Log.w("AssiHB", "showOffline");
        if (offlineView != null) {
            offlineView.setVisibility(View.VISIBLE);
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.parseColor("#080809"));
        box.setPadding(56, 0, 56, 0);

        TextView title = new TextView(this);
        title.setText("Assi");
        title.setTextColor(Color.WHITE);
        title.setTextSize(30);
        title.setGravity(Gravity.CENTER);
        box.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Сервер не отвечает");
        hint.setTextColor(Color.parseColor("#8b93a1"));
        hint.setTextSize(14);
        hint.setPadding(0, 10, 0, 28);
        hint.setGravity(Gravity.CENTER);
        box.addView(hint);

        Button wakeBtn = new Button(this);
        wakeBtn.setText("Разбудить ноут");
        wakeBtn.setAllCaps(false);
        wakeBtn.setOnClickListener(v -> {
            if (!hasWol()) { toast("MAC неизвестен — подключись к серверу один раз"); return; }
            boolean ok = wakeWith(prefs().getString(KEY_MAC, ""), prefs().getString(KEY_BCAST, ""));
            toast(ok ? "Сигнал пробуждения отправлен" : "Не смог отправить");
        });
        box.addView(wakeBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button retry = new Button(this);
        retry.setText("Повторить");
        retry.setAllCaps(false);
        retry.setOnClickListener(v -> {
            hideOffline();
            String s = prefs().getString(KEY_SERVER, "");
            if (s != null && !s.isEmpty()) load(s);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 12;
        box.addView(retry, lp);

        offlineView = box;
        // через addContentView: в root (LinearLayout) второй MATCH_PARENT-ребёнок уехал бы за экран
        addContentView(offlineView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void hideOffline() {
        if (offlineView != null) offlineView.setVisibility(View.GONE);
    }

    /* ---------- webview ---------- */

    @SuppressLint("SetJavaScriptEnabled")
    private void buildWebView() {
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));
        // отладка WebView — только в debug-сборке: chrome://inspect видит localStorage с токеном
        boolean debuggable = (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        WebView.setWebContentsDebuggingEnabled(debuggable);

        web.addJavascriptInterface(new Bridge(), "AssiNative");

        // скачивание файлов с ПК: страница отдаёт /api/fs/download?...&t=<token>
        web.setDownloadListener((url, ua, disposition, mime, len) -> {
            try {
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                if (ua != null) req.addRequestHeader("User-Agent", ua);
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null) req.addRequestHeader("Cookie", cookie);
                String name = URLUtil.guessFileName(url, disposition, mime);
                req.setTitle(name);
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm == null) throw new IllegalStateException("нет DownloadManager");
                dm.enqueue(req);
                toast("Качаю: " + name);
            } catch (Exception e) {
                toast("Не смог скачать файл");
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(Intent.createChooser(intent, "Выбрать файл"), REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    toast("Не нашёл, чем выбрать файл");
                    return false;
                }
                return true;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, final android.webkit.JsResult result) {
                runOnUiThread(() -> new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setPositiveButton("Ок", (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.cancel())
                        .show());
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final android.webkit.JsResult result) {
                runOnUiThread(() -> new AlertDialog.Builder(MainActivity.this)
                        .setMessage(message)
                        .setPositiveButton("Ок", (d, w) -> result.confirm())
                        .setNegativeButton("Отмена", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel())
                        .show());
                return true;
            }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                String scheme = u.getScheme() == null ? "" : u.getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    String host = u.getHost() == null ? "" : u.getHost();
                    String cur = web.getUrl() == null ? "" : Uri.parse(web.getUrl()).getHost();
                    if (cur != null && host.equalsIgnoreCase(cur)) return false;
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                    return true;
                }
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if ("about:blank".equals(url)) return;
                // экран «сервер не отвечает» гасит только удачный пинг, а не загрузка страницы
                // (иначе страница из кэша прячет его через секунду)
                view.evaluateJavascript(
                        "((document.body&&document.body.innerText)||'').slice(0,600)", value -> {
                            if (value == null) return;
                            String v = value.toLowerCase();
                            if (v.contains("error 1033") || v.contains("cloudflare tunnel error")
                                    || v.contains("origin is unreachable")) {
                                showOffline();
                            }
                        });
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, android.webkit.WebResourceError err) {
                if (req != null && req.isForMainFrame()) {
                    showOffline();
                }
            }
        });

        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void ensureWeb() {
        if (web == null) buildWebView();
    }

    private void load(String url) {
        ensureWeb();
        if (web != null) web.loadUrl(url);
    }

    /* ---------- сторож связи: ловим и «страницу ошибки Cloudflare» ---------- */

    private void startHeartbeat() {
        if (hbStarted) return;
        hbStarted = true;
        hbHandler.postDelayed(hbTick, 1500);
    }

    private void pingOnce() {
        final String server = prefs().getString(KEY_SERVER, "");
        if (server == null || server.isEmpty()) return;
        hbExec.execute(() -> {
            boolean ok = false;
            HttpURLConnection c = null;
            try {
                String base = server.endsWith("/") ? server.substring(0, server.length() - 1) : server;
                if (!base.startsWith("http")) base = "https://" + base;
                c = (HttpURLConnection) new URL(base + "/api/ping").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(12000);
                c.setRequestProperty("Accept", "*/*");
                c.setRequestProperty("User-Agent", "AssiApp/1.0");
                if (c.getResponseCode() == 200) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                        String line;
                        while ((line = br.readLine()) != null && sb.length() < 400) sb.append(line);
                    }
                    ok = sb.indexOf("\"ok\"") >= 0 || sb.indexOf("\"wake\"") >= 0;   // страница ошибки CF тоже 200 — проверяем тело
                }
                Log.d("AssiHB", "ping " + base + " code=" + c.getResponseCode() + " ok=" + ok);
            } catch (Exception e) {
                Log.d("AssiHB", "ping fail: " + e);
            } finally {
                if (c != null) c.disconnect();
            }
            final boolean res = ok;
            runOnUiThread(() -> onPing(res));
        });
    }

    private void onPing(boolean ok) {
        if (ok) {
            boolean was = offlineView != null && offlineView.getVisibility() == View.VISIBLE;
            hbFails = 0;
            hideOffline();
            if (was) {
                String s = prefs().getString(KEY_SERVER, "");
                if (s != null && !s.isEmpty() && web != null) web.loadUrl(s);   // перезагружаем вместо страницы ошибки
            }
            return;
        }
        hbFails++;
        if (hbFails >= 2) showOffline();   // два промаха подряд — показываем «Разбудить ноут»
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) pingOnce();
    }

    private void askMic() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_FILE) {
            Uri[] out = null;
            if (res == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    out = new Uri[n];
                    for (int i = 0; i < n; i++) out[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    out = new Uri[]{data.getData()};
                }
            }
            if (fileCallback != null) {
                fileCallback.onReceiveValue(out);
                fileCallback = null;
            }
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && web != null && web.canGoBack()) {
            web.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** mac вида "30-E3-A4-D4-DD-2A", broadcasts — адреса через запятую */
    private boolean wakeWith(String mac, String broadcasts) {
        try {
            String[] parts = mac.replace(":", "-").split("-");
            if (parts.length < 6) return false;
            byte[] macBytes = new byte[6];
            for (int i = 0; i < 6; i++) macBytes[i] = (byte) Integer.parseInt(parts[i].trim(), 16);

            byte[] packet = new byte[6 + 16 * 6];
            for (int i = 0; i < 6; i++) packet[i] = (byte) 0xFF;
            for (int r = 0; r < 16; r++) {
                System.arraycopy(macBytes, 0, packet, 6 + r * 6, 6);
            }

            ArrayList<String> targets = new ArrayList<>();
            if (broadcasts != null) {
                for (String t : broadcasts.split(",")) {
                    String a = t.trim();
                    if (!a.isEmpty() && !targets.contains(a)) targets.add(a);
                }
            }
            // broadcast-адреса сетей, где сейчас живёт телефон: дома это обычно та самая сеть
            try {
                for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!ni.isUp() || ni.isLoopback()) continue;
                    for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                        InetAddress bc = ia.getBroadcast();
                        if (bc != null && !targets.contains(bc.getHostAddress())) {
                            targets.add(bc.getHostAddress());
                        }
                    }
                }
            } catch (Exception ignored) { }
            if (!targets.contains("255.255.255.255")) targets.add("255.255.255.255");

            DatagramSocket sock = new DatagramSocket();
            sock.setBroadcast(true);
            // три захода: пакеты теряются, особенно по Wi-Fi
            for (int round = 0; round < 3; round++) {
                for (String t : targets) {
                    for (int port : new int[]{9, 7}) {
                        try {
                            DatagramPacket p = new DatagramPacket(packet, packet.length,
                                    InetAddress.getByName(t), port);
                            sock.send(p);
                        } catch (Exception ignored) { }
                    }
                }
                Thread.sleep(120);
            }
            sock.close();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /* ---------- мост для страницы ---------- */

    private class Bridge {

        @JavascriptInterface
        public boolean hasWol() {
            return true;
        }

        /** страница сообщает MAC и broadcast-адреса, чтобы «Разбудить» работало и когда сервер спит */
        @JavascriptInterface
        public void setWol(String mac, String broadcasts) {
            prefs().edit()
                    .putString(KEY_MAC, mac == null ? "" : mac.trim())
                    .putString(KEY_BCAST, broadcasts == null ? "" : broadcasts.trim())
                    .apply();
        }

        @JavascriptInterface
        public boolean wake(String mac, String broadcasts) {
            String m = (mac == null || mac.isEmpty()) ? prefs().getString(KEY_MAC, "") : mac;
            String b = (broadcasts == null || broadcasts.isEmpty()) ? prefs().getString(KEY_BCAST, "") : broadcasts;
            return wakeWith(m, b);
        }

        /** сменить сервер: чистит сохранённый адрес и показывает экран настройки */
        @JavascriptInterface
        public void resetServer() {
            runOnUiThread(() -> {
                prefs().edit().remove(KEY_SERVER).apply();
                if (web != null) web.loadUrl("about:blank");
                showSetup();
            });
        }

        @JavascriptInterface
        public String server() {
            return prefs().getString(KEY_SERVER, "");
        }

        /** Версия приложения (versionName) — для автообновления APK. */
        @JavascriptInterface
        public String version() {
            try {
                return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception e) {
                return "";
            }
        }

        /** скачать файл с ПК в «Загрузки» телефона с правильным именем */
        @JavascriptInterface
        public void download(String url, String name) {
            try {
                String safe = (name == null || name.trim().isEmpty()) ? "file" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                req.setTitle(safe);
                req.setDescription("Assi Bridge");
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, safe);
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm == null) throw new IllegalStateException("нет DownloadManager");
                dm.enqueue(req);
                runOnUiThread(() -> toast("Качаю: " + safe));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Не смог скачать файл"));
            }
        }
    }
}
