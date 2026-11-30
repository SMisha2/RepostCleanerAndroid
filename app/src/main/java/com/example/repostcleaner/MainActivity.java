package com.example.repostcleaner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONTokener;

public class MainActivity extends Activity {
    private static final int BG = 0xff0d0f15;
    private static final int PANEL = 0xff191d28;
    private static final int MUTED = 0xff9aa3b5;
    private static final int WHITE = 0xfff4f6fb;
    private static final int PINK = 0xfffe3b68;
    private static final int REQUEST_NOTIFICATIONS = 51;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TaskStore store;
    private WebView web;
    private TextView accountState;
    private TextView modeState;
    private TextView countState;
    private TextView messageState;
    private ProgressBar progress;
    private Button scanButton;
    private Button deleteButton;
    private Button pauseButton;
    private Button stopButton;
    private String detectedSecUid = "";
    private boolean detecting = false;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshUi();
            detectAccount(false);
            if (!isFinishing()) handler.postDelayed(this, 1600);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new TaskStore(getApplicationContext());
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        buildUi();
        configureWeb();
        String rememberedAccount = store.get("account", "").trim();
        if (!rememberedAccount.isEmpty()) {
            accountState.setText("@" + rememberedAccount + " · восстанавливаю сохранённую сессию");
            accountState.setTextColor(0xffb7c5dd);
            web.loadUrl("https://www.tiktok.com/@" + Uri.encode(rememberedAccount));
        } else {
            web.loadUrl("https://www.tiktok.com/");
        }
        handler.post(ticker);
        requestNotificationPermission();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout hero = new LinearLayout(this);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(18), dp(12), dp(18), dp(10));

        TextView logo = new TextView(this);
        logo.setText("R");
        logo.setTextColor(Color.WHITE);
        logo.setTextSize(20);
        logo.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(round(PINK, dp(14)));
        hero.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(dp(11), 0, 0, 0);
        brand.addView(text("Repost Cleaner", 18, WHITE, true));
        brand.addView(text("TikTok · локальная очистка", 11, MUTED, false));
        hero.addView(brand, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView mini = text("ФОНОВЫЙ РЕЖИМ", 9, 0xffb7c5dd, true);
        mini.setPadding(dp(9), dp(7), dp(9), dp(7));
        mini.setBackground(round(0xff252c3b, dp(14)));
        hero.addView(mini);
        root.addView(hero);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(2), dp(14), dp(12));

        LinearLayout accountCard = card();
        accountCard.addView(text("АККАУНТ TIKTOK", 10, MUTED, true));
        accountState = text("Войди через страницу TikTok ниже", 13, WHITE, true);
        LinearLayout.LayoutParams accountLp = new LinearLayout.LayoutParams(-1, -2);
        accountLp.topMargin = dp(7);
        accountCard.addView(accountState, accountLp);
        TextView accountHint = text("Пароль и cookies не отправляются на сторонний сервер. Сессия остаётся в хранилище WebView на телефоне.", 10, MUTED, false);
        accountHint.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-1, -2);
        hintLp.topMargin = dp(5);
        accountCard.addView(accountHint, hintLp);

        Button connectButton = button("Проверить вход", 0xff293448, WHITE);
        LinearLayout.LayoutParams connectLp = new LinearLayout.LayoutParams(-1, dp(40));
        connectLp.topMargin = dp(10);
        accountCard.addView(connectButton, connectLp);
        content.addView(accountCard);

        LinearLayout taskCard = card();
        LinearLayout topRow = new LinearLayout(this);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.addView(text("ОЧИСТКА", 10, MUTED, true), new LinearLayout.LayoutParams(0, -2, 1f));
        modeState = text("ГОТОВ", 10, 0xff7cddb2, true);
        topRow.addView(modeState);
        taskCard.addView(topRow);

        countState = text("0 / 0", 28, WHITE, true);
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(-1, -2);
        countLp.topMargin = dp(6);
        taskCard.addView(countState, countLp);
        taskCard.addView(text("снято репостов / найдено", 10, MUTED, false));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(PINK));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff333846));
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(-1, dp(5));
        progressLp.topMargin = dp(12);
        progressLp.bottomMargin = dp(10);
        taskCard.addView(progress, progressLp);

        messageState = text("После входа нажми «Сканировать». Сканирование также продолжится, если свернуть приложение.", 11, 0xffc7cbd5, false);
        messageState.setLineSpacing(dp(2), 1f);
        taskCard.addView(messageState);
        content.addView(taskCard);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(-1, -2);
        actionsLp.topMargin = dp(10);

        scanButton = button("1   Сканировать репосты", PINK, Color.WHITE);
        actions.addView(scanButton, new LinearLayout.LayoutParams(-1, dp(48)));

        deleteButton = button("2   Начать фоновую очистку", 0xff304b40, 0xffbff4d9);
        LinearLayout.LayoutParams deleteLp = new LinearLayout.LayoutParams(-1, dp(46));
        deleteLp.topMargin = dp(7);
        actions.addView(deleteButton, deleteLp);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        pauseButton = button("Пауза", 0xff29303c, WHITE);
        stopButton = button("Стоп", 0xff29303c, WHITE);
        row.addView(pauseButton, new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        stopLp.leftMargin = dp(8);
        row.addView(stopButton, stopLp);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
        rowLp.topMargin = dp(7);
        actions.addView(row, rowLp);
        content.addView(actions);

        TextView networkHint = text("Экономия трафика: приложение загружает только список и короткие запросы на снятие репоста — видео и обложки не скачиваются. При пропаже сети очередь сохраняется и повторяет запросы с увеличивающейся паузой.", 10, MUTED, false);
        networkHint.setLineSpacing(dp(2), 1f);
        networkHint.setPadding(dp(3), dp(10), dp(3), dp(8));
        content.addView(networkHint);

        ScrollView dashboardScroll = new ScrollView(this);
        dashboardScroll.setFillViewport(false);
        dashboardScroll.addView(content);
        root.addView(dashboardScroll, new LinearLayout.LayoutParams(-1, dp(410)));

        TextView browserTitle = text("ВХОД В TIKTOK", 9, MUTED, true);
        browserTitle.setPadding(dp(18), dp(6), dp(18), dp(6));
        root.addView(browserTitle, new LinearLayout.LayoutParams(-1, -2));

        web = new WebView(this);
        web.setBackgroundColor(Color.WHITE);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));

        setContentView(root);

        connectButton.setOnClickListener(v -> detectAccount(true));
        scanButton.setOnClickListener(v -> startScan());
        deleteButton.setOnClickListener(v -> confirmDelete());
        pauseButton.setOnClickListener(v -> togglePause());
        stopButton.setOnClickListener(v -> stopCleanup());
    }

    private LinearLayout card() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(15), dp(13), dp(15), dp(13));
        layout.setBackground(round(PANEL, dp(17)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(9);
        layout.setLayoutParams(lp);
        return layout;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private Button button(String label, int background, int foreground) {
        Button value = new Button(this);
        value.setText(label);
        value.setTextSize(12);
        value.setAllCaps(false);
        value.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        value.setTextColor(foreground);
        value.setBackground(round(background, dp(13)));
        value.setPadding(dp(8), 0, dp(8), 0);
        return value;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void configureWeb() {
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        WebViewRequestBridge.attach(web);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (isTikTok(url)) {
                    // Commit the WebView cookie jar to app-private storage after TikTok updates it.
                    CookieManager.getInstance().flush();
                    detectAccount(false);
                }
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() == null ? "" : uri.getScheme();
                if (("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) && isTikTok(uri.toString())) return false;
                if ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); } catch (Exception ignored) {}
                }
                return true;
            }
        });
    }

    private boolean isTikTok(String raw) {
        try {
            String host = Uri.parse(raw).getHost();
            return host != null && (host.equalsIgnoreCase("tiktok.com") || host.toLowerCase().endsWith(".tiktok.com"));
        } catch (Exception e) { return false; }
    }

    private void detectAccount(boolean showHint) {
        if (web == null || !isTikTok(web.getUrl() == null ? "" : web.getUrl()) || detecting) return;
        detecting = true;
        String script = "(function(){try{var d=window.__$UNIVERSAL_DATA$__;var s=d&&d.__DEFAULT_SCOPE__&&d.__DEFAULT_SCOPE__['webapp.app-context'];var u=s&&s.user;var m=location.pathname.match(/^\\/@([^/]+)/);return JSON.stringify({secUid:u&&u.secUid||'',account:u&&u.uniqueId||'',profile:m?decodeURIComponent(m[1]):''});}catch(e){return '{}';}})()";
        web.evaluateJavascript(script, value -> {
            detecting = false;
            org.json.JSONObject context = parseContext(value);
            String secUid = context.optString("secUid", "");
            String account = context.optString("account", "");
            String profile = context.optString("profile", "");
            boolean ownProfile = !secUid.isEmpty() && !account.isEmpty() &&
                    !profile.isEmpty() && profile.equalsIgnoreCase(account);
            boolean hasSession = sessionAvailable();

            if (ownProfile && hasSession) {
                detectedSecUid = secUid;
                store.set("sec_uid", secUid);
                store.set("account", account);
                CookieManager.getInstance().flush();
                accountState.setText("@" + account + " · аккаунт подключён");
                accountState.setTextColor(0xff8adbb6);
            } else {
                detectedSecUid = "";
                String remembered = store.get("account", "");
                if (!hasSession && !remembered.isEmpty()) {
                    accountState.setText("@" + remembered + " · сохранённая сессия не найдена");
                    accountState.setTextColor(0xffffc27a);
                } else if (showHint) {
                    String hint = !hasSession
                            ? "Войди в TikTok во встроенном окне ниже."
                            : "Открой собственный профиль TikTok, затем нажми «Проверить вход».";
                    accountState.setText(hint);
                    accountState.setTextColor(0xffffc27a);
                    Toast.makeText(this, hint, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private org.json.JSONObject parseContext(String value) {
        try {
            Object decoded = new JSONTokener(value == null ? "null" : value).nextValue();
            if (decoded instanceof String) return new org.json.JSONObject((String) decoded);
            if (decoded instanceof org.json.JSONObject) return (org.json.JSONObject) decoded;
        } catch (Exception ignored) { }
        return new org.json.JSONObject();
    }

    private boolean sessionAvailable() {
        String cookie = CookieManager.getInstance().getCookie("https://www.tiktok.com/");
        return cookie != null && (cookie.contains("sessionid=") || cookie.contains("sessionid_ss="));
    }

    private void startScan() {
        if (web == null || !isTikTok(web.getUrl() == null ? "" : web.getUrl())) {
            Toast.makeText(this, "Сначала войди на TikTok и открой свой профиль.", Toast.LENGTH_LONG).show();
            return;
        }
        if (!sessionAvailable()) {
            Toast.makeText(this, "Сначала войди в TikTok.", Toast.LENGTH_LONG).show();
            return;
        }
        String script = "(function(){try{var d=window.__$UNIVERSAL_DATA$__;var s=d&&d.__DEFAULT_SCOPE__&&d.__DEFAULT_SCOPE__['webapp.app-context'];var u=s&&s.user;var m=location.pathname.match(/^\\/@([^/]+)/);return JSON.stringify({secUid:u&&u.secUid||'',account:u&&u.uniqueId||'',profile:m?decodeURIComponent(m[1]):''});}catch(e){return '{}';}})()";
        web.evaluateJavascript(script, value -> {
            org.json.JSONObject context = parseContext(value);
            String secUid = context.optString("secUid", "");
            String account = context.optString("account", "");
            String profile = context.optString("profile", "");
            if (secUid.isEmpty() || account.isEmpty() || profile.isEmpty() || !profile.equalsIgnoreCase(account)) {
                accountState.setText("Открой именно свой профиль TikTok. Не запускай очистку с чужой страницы.");
                accountState.setTextColor(0xffffc27a);
                Toast.makeText(this, "Не удалось подтвердить, что открыт твой профиль.", Toast.LENGTH_LONG).show();
                return;
            }
            detectedSecUid = secUid;
            store.set("sec_uid", secUid);
            store.set("account", account);
            CookieManager.getInstance().flush();
            accountState.setText("@" + account + " · аккаунт подключён");
            accountState.setTextColor(0xff8adbb6);
            startForegroundAction(CleanupService.ACTION_SCAN, secUid);
            Toast.makeText(this, "Сканирование продолжится в фоне.", Toast.LENGTH_SHORT).show();
        });
    }

    private void confirmDelete() {
        int total = store.getCount(null);
        int pending = store.getCount("pending") + store.getCount("removing");
        if (pending == 0) {
            Toast.makeText(this, "Сначала просканируй репосты.", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Начать фоновую очистку?")
                .setMessage("Будет снято до " + pending + " найденных репостов с твоего профиля. Очередь сохранится на телефоне. Можно свернуть приложение; в уведомлении будут кнопки управления.")
                .setNegativeButton("Отмена", (dialog, which) -> dialog.dismiss())
                .setPositiveButton("Начать", (dialog, which) -> {
                    if (!sessionAvailable()) {
                        Toast.makeText(this, "Сессия TikTok истекла. Войди снова.", Toast.LENGTH_LONG).show();
                        return;
                    }
                    startForegroundAction(CleanupService.ACTION_DELETE, null);
                })
                .show();
    }

    private void togglePause() {
        String mode = store.get("mode", "idle");
        if ("deleting".equals(mode) || "scanning".equals(mode)) {
            startForegroundAction(CleanupService.ACTION_PAUSE, null);
        } else if ("paused".equals(mode) || "stopped".equals(mode)) {
            if (!sessionAvailable()) {
                Toast.makeText(this, "Сессия TikTok истекла. Войди снова.", Toast.LENGTH_LONG).show();
                return;
            }
            startForegroundAction(CleanupService.ACTION_RESUME, null);
        } else {
            Toast.makeText(this, "Сейчас нет активной очереди.", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopCleanup() {
        String mode = store.get("mode", "idle");
        if ("scanning".equals(mode) || "deleting".equals(mode) || "paused".equals(mode)) {
            startForegroundAction(CleanupService.ACTION_STOP, null);
        }
    }

    private void startForegroundAction(String action, String secUid) {
        boolean needsVisibleNotification = CleanupService.ACTION_SCAN.equals(action) ||
                CleanupService.ACTION_DELETE.equals(action) || CleanupService.ACTION_RESUME.equals(action);
        if (needsVisibleNotification && Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
            Toast.makeText(this, "Разреши уведомления и повтори запуск фоновой задачи.", Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(this, CleanupService.class).setAction(action);
        if (secUid != null) intent.putExtra(CleanupService.EXTRA_SEC_UID, secUid);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Не удалось запустить фоновую задачу: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
        }
    }

    private void refreshUi() {
        if (store == null || countState == null) return;
        try {
            String mode = store.get("mode", "idle");
            int total = store.getCount(null);
            int removed = store.getCount("removed");
            int failed = store.getCount("failed");
            int pending = store.getCount("pending") + store.getCount("removing");

            countState.setText(removed + " / " + total);
            progress.setProgress(total <= 0 ? 0 : Math.min(100, removed * 100 / total));
            messageState.setText(store.get("message", "") + (failed > 0 ? " Ошибок: " + failed + "." : ""));

            if ("scanning".equals(mode)) {
                modeState.setText("СКАНИРУЮ");
                modeState.setTextColor(0xffffc27a);
            } else if ("deleting".equals(mode)) {
                modeState.setText("РАБОТАЮ В ФОНЕ");
                modeState.setTextColor(0xff8adbb6);
            } else if ("paused".equals(mode) || "stopped".equals(mode)) {
                modeState.setText("ПАУЗА");
                modeState.setTextColor(0xffffc27a);
            } else if ("completed".equals(mode)) {
                modeState.setText("ГОТОВО");
                modeState.setTextColor(0xff8adbb6);
            } else if ("scanned".equals(mode)) {
                modeState.setText("СКАН ЗАВЕРШЁН");
                modeState.setTextColor(0xff8adbb6);
            } else if ("error".equals(mode)) {
                modeState.setText("ОШИБКА");
                modeState.setTextColor(0xffff8a8a);
            } else {
                modeState.setText("ГОТОВ");
                modeState.setTextColor(MUTED);
            }

            String pausedFrom = store.get("paused_from", "");
            boolean deletionPaused = ("paused".equals(mode) || "stopped".equals(mode)) && "deleting".equals(pausedFrom);
            boolean scanPaused = ("paused".equals(mode) || "stopped".equals(mode)) && "scanning".equals(pausedFrom);
            boolean scanActive = "scanning".equals(mode) || "deleting".equals(mode);
            scanButton.setEnabled(!scanActive && !deletionPaused && !scanPaused);
            deleteButton.setEnabled("scanned".equals(mode) && pending > 0);
            deleteButton.setText(pending > 0 ? "2   Начать фоновую очистку · " + pending : "2   Начать фоновую очистку");
            pauseButton.setEnabled("scanning".equals(mode) || "deleting".equals(mode) || "paused".equals(mode) || "stopped".equals(mode));
            pauseButton.setText(("paused".equals(mode) || "stopped".equals(mode)) ? "Продолжить" : "Пауза");
            stopButton.setEnabled("scanning".equals(mode) || "deleting".equals(mode) || "paused".equals(mode));
        } catch (Exception ignored) { }
    }

    private void requestPermissionForBackground() {
        // Notification permission is requested once at app start and again before starting a task if needed.
    }

    @Override protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        refreshUi();
    }

    private boolean backgroundTaskActive() {
        if (store == null) return false;
        String mode = store.get("mode", "idle");
        return "scanning".equals(mode) || "deleting".equals(mode);
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        if (web != null) CookieManager.getInstance().flush();
        super.onSaveInstanceState(outState);
    }

    @Override protected void onPause() {
        // Persist TikTok's WebView session locally before the activity is backgrounded.
        if (web != null) {
            CookieManager.getInstance().flush();
            // Keep the authenticated page's JavaScript runtime alive while the
            // foreground service is using it for browser-context TikTok requests.
            if (!backgroundTaskActive()) web.onPause();
        }
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(ticker);
        if (web != null) {
            CookieManager.getInstance().flush();
            WebViewRequestBridge.detach(web);
            web.destroy();
        }
        if (store != null) store.close();
        super.onDestroy();
    }
}
