package com.example.repostcleaner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;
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
import android.webkit.WebResourceResponse;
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
    private TextView foundState;
    private TextView removedState;
    private TextView pendingState;
    private TextView failedState;
    private ProgressBar progress;
    private Button homeTab;
    private Button tiktokTab;
    private Button scanButton;
    private Button deleteButton;
    private Button pauseButton;
    private Button stopButton;
    private Button errorsButton;
    private View dashboardView;
    private View browserPage;
    private String detectedSecUid = "";
    private boolean detecting = false;
    private boolean activityVisible = false;
    private boolean activityDestroyed = false;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!activityVisible || isFinishing()) return;
            refreshUi();
            detectAccount(false);
            handler.postDelayed(this, 1600);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        activityDestroyed = false;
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

        // Compact app header.
        LinearLayout hero = new LinearLayout(this);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(18), dp(12), dp(18), dp(10));

        TextView logo = text("R", 20, Color.WHITE, true);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(round(PINK, dp(14)));
        hero.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(dp(11), 0, 0, 0);
        brand.addView(text("Repost Cleaner", 18, WHITE, true));
        brand.addView(text("Очистка репостов TikTok · 0.5.4", 11, MUTED, false));
        hero.addView(brand, new LinearLayout.LayoutParams(0, -2, 1f));

        Button helpTop = button("?", 0xff293448, WHITE);
        helpTop.setTextSize(17);
        hero.addView(helpTop, new LinearLayout.LayoutParams(dp(42), dp(42)));
        helpTop.setOnClickListener(v -> showHelpDialog());
        root.addView(hero);

        // Two clear workspaces: dashboard and authenticated TikTok browser.
        LinearLayout tabs = new LinearLayout(this);
        tabs.setPadding(dp(14), dp(2), dp(14), dp(10));
        tabs.setGravity(Gravity.CENTER);
        homeTab = button("Обзор", 0xff30384a, WHITE);
        tiktokTab = button("TikTok / вход", 0xff191d28, MUTED);
        tabs.addView(homeTab, new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams tikTokTabLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        tikTokTabLp.leftMargin = dp(8);
        tabs.addView(tiktokTab, tikTokTabLp);
        root.addView(tabs);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(14), dp(2), dp(14), dp(16));

        // Account card.
        LinearLayout accountCard = card();
        accountCard.addView(text("АККАУНТ", 10, MUTED, true));
        accountState = text("Войди через вкладку TikTok", 15, WHITE, true);
        LinearLayout.LayoutParams accountLp = new LinearLayout.LayoutParams(-1, -2);
        accountLp.topMargin = dp(7);
        accountCard.addView(accountState, accountLp);

        TextView accountHint = text("Сессия TikTok хранится локально на телефоне. Google-вход открывается во внешнем браузере и не переносит его cookies в эту вкладку; для надёжного входа используй телефон или email.", 11, MUTED, false);
        accountHint.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-1, -2);
        hintLp.topMargin = dp(5);
        accountCard.addView(accountHint, hintLp);

        LinearLayout accountActions = new LinearLayout(this);
        accountActions.setOrientation(LinearLayout.HORIZONTAL);
        Button openTikTokButton = button("Открыть TikTok", 0xff293448, WHITE);
        Button verifyButton = button("Проверить вход", 0xff293448, WHITE);
        accountActions.addView(openTikTokButton, new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams verifyLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        verifyLp.leftMargin = dp(8);
        accountActions.addView(verifyButton, verifyLp);
        LinearLayout.LayoutParams accountActionsLp = new LinearLayout.LayoutParams(-1, -2);
        accountActionsLp.topMargin = dp(11);
        accountCard.addView(accountActions, accountActionsLp);
        content.addView(accountCard);

        // Four at-a-glance counters.
        LinearLayout statsRow1 = new LinearLayout(this);
        statsRow1.setOrientation(LinearLayout.HORIZONTAL);
        foundState = text("0", 22, WHITE, true);
        removedState = text("0", 22, 0xff8adbb6, true);
        statsRow1.addView(metricCell("НАЙДЕНО", foundState), new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams removedLp = new LinearLayout.LayoutParams(0, -2, 1f);
        removedLp.leftMargin = dp(8);
        statsRow1.addView(metricCell("СНЯТО", removedState), removedLp);
        content.addView(statsRow1);

        LinearLayout statsRow2 = new LinearLayout(this);
        statsRow2.setOrientation(LinearLayout.HORIZONTAL);
        pendingState = text("0", 22, 0xffffc27a, true);
        failedState = text("0", 22, 0xffff8a8a, true);
        statsRow2.addView(metricCell("В ОЧЕРЕДИ", pendingState), new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams failedLp = new LinearLayout.LayoutParams(0, -2, 1f);
        failedLp.leftMargin = dp(8);
        statsRow2.addView(metricCell("ОШИБКИ", failedState), failedLp);
        content.addView(statsRow2);

        // Progress and a plain-language explanation of the current state.
        LinearLayout taskCard = card();
        LinearLayout topRow = new LinearLayout(this);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.addView(text("ХОД РАБОТЫ", 10, MUTED, true), new LinearLayout.LayoutParams(0, -2, 1f));
        modeState = text("ГОТОВО К РАБОТЕ", 10, 0xff8adbb6, true);
        topRow.addView(modeState);
        taskCard.addView(topRow);

        countState = text("0 из 0", 25, WHITE, true);
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(-1, -2);
        countLp.topMargin = dp(8);
        taskCard.addView(countState, countLp);
        taskCard.addView(text("подтверждённо снято репостов", 10, MUTED, false));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(PINK));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff333846));
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(-1, dp(7));
        progressLp.topMargin = dp(12);
        progressLp.bottomMargin = dp(10);
        taskCard.addView(progress, progressLp);

        messageState = text("Сначала войди в TikTok, затем запусти сканирование.", 12, 0xffc7cbd5, false);
        messageState.setLineSpacing(dp(2), 1f);
        taskCard.addView(messageState);

        errorsButton = button("Посмотреть ошибки", 0xff38272d, 0xffffb3bd);
        LinearLayout.LayoutParams errorsLp = new LinearLayout.LayoutParams(-1, dp(40));
        errorsLp.topMargin = dp(9);
        taskCard.addView(errorsButton, errorsLp);
        content.addView(taskCard);

        // Main actions are large and ordered.
        LinearLayout actionsCard = card();
        actionsCard.addView(text("ДЕЙСТВИЯ", 10, MUTED, true));
        scanButton = button("1 · Сканировать репосты", PINK, Color.WHITE);
        LinearLayout.LayoutParams scanLp = new LinearLayout.LayoutParams(-1, dp(50));
        scanLp.topMargin = dp(10);
        actionsCard.addView(scanButton, scanLp);

        deleteButton = button("2 · Начать очистку", 0xff304b40, 0xffbff4d9);
        LinearLayout.LayoutParams deleteLp = new LinearLayout.LayoutParams(-1, dp(50));
        deleteLp.topMargin = dp(8);
        actionsCard.addView(deleteButton, deleteLp);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        pauseButton = button("Пауза", 0xff293448, WHITE);
        stopButton = button("Остановить", 0xff293448, WHITE);
        controls.addView(pauseButton, new LinearLayout.LayoutParams(0, dp(44), 1f));
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        stopLp.leftMargin = dp(8);
        controls.addView(stopButton, stopLp);
        LinearLayout.LayoutParams controlsLp = new LinearLayout.LayoutParams(-1, -2);
        controlsLp.topMargin = dp(8);
        actionsCard.addView(controls, controlsLp);
        content.addView(actionsCard);

        // Utilities.
        LinearLayout toolsCard = card();
        toolsCard.addView(text("ИНСТРУМЕНТЫ", 10, MUTED, true));
        LinearLayout toolsRow = new LinearLayout(this);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        Button diagnostics = button("Диагностика", 0xff293448, WHITE);
        Button phoneSettings = button("Настройки телефона", 0xff293448, WHITE);
        toolsRow.addView(diagnostics, new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams phoneLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        phoneLp.leftMargin = dp(8);
        toolsRow.addView(phoneSettings, phoneLp);
        LinearLayout.LayoutParams toolsLp = new LinearLayout.LayoutParams(-1, -2);
        toolsLp.topMargin = dp(9);
        toolsCard.addView(toolsRow, toolsLp);
        TextView privacyNote = text("Трафик экономится: видео не загружаются. Очередь хранится на устройстве; при потере сети работа приостанавливается или повторяется позже.", 10, MUTED, false);
        privacyNote.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams privacyLp = new LinearLayout.LayoutParams(-1, -2);
        privacyLp.topMargin = dp(10);
        toolsCard.addView(privacyNote, privacyLp);
        content.addView(toolsCard);

        ScrollView dashboardScroll = new ScrollView(this);
        dashboardScroll.setFillViewport(false);
        dashboardScroll.setClipToPadding(false);
        dashboardScroll.setPadding(0, 0, 0, dp(10));
        dashboardScroll.addView(content);
        dashboardView = dashboardScroll;
        root.addView(dashboardView, new LinearLayout.LayoutParams(-1, 0, 1f));

        // TikTok page has its own small navigation bar.
        LinearLayout browser = new LinearLayout(this);
        browser.setOrientation(LinearLayout.VERTICAL);
        LinearLayout browserToolbar = new LinearLayout(this);
        browserToolbar.setGravity(Gravity.CENTER_VERTICAL);
        browserToolbar.setPadding(dp(14), dp(4), dp(14), dp(8));
        TextView browserLabel = text("Страница TikTok", 12, MUTED, true);
        browserToolbar.addView(browserLabel, new LinearLayout.LayoutParams(0, -2, 1f));
        Button backButton = button("Назад", 0xff293448, WHITE);
        browserToolbar.addView(backButton, new LinearLayout.LayoutParams(dp(90), dp(38)));
        browser.addView(browserToolbar);

        web = new WebView(this);
        web.setBackgroundColor(Color.WHITE);
        browser.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));
        browserPage = browser;
        root.addView(browserPage, new LinearLayout.LayoutParams(-1, 0, 1f));
        browserPage.setVisibility(View.GONE);

        setContentView(root);
        showPage(false);

        homeTab.setOnClickListener(v -> showPage(false));
        tiktokTab.setOnClickListener(v -> showPage(true));
        openTikTokButton.setOnClickListener(v -> showPage(true));
        verifyButton.setOnClickListener(v -> {
            showPage(true);
            detectAccount(true);
        });
        backButton.setOnClickListener(v -> {
            if (web != null && web.canGoBack()) web.goBack();
            else showPage(false);
        });
        scanButton.setOnClickListener(v -> confirmScan());
        deleteButton.setOnClickListener(v -> confirmDelete());
        pauseButton.setOnClickListener(v -> togglePause());
        stopButton.setOnClickListener(v -> confirmStopCleanup());
        errorsButton.setOnClickListener(v -> showFailedDialog());
        diagnostics.setOnClickListener(v -> showDiagnosticsDialog());
        phoneSettings.setOnClickListener(v -> openAppSettings());
    }

    private LinearLayout metricCell(String label, TextView value) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(dp(14), dp(11), dp(14), dp(11));
        cell.setBackground(round(PANEL, dp(15)));
        cell.addView(text(label, 9, MUTED, true));
        LinearLayout.LayoutParams valueLp = new LinearLayout.LayoutParams(-1, -2);
        valueLp.topMargin = dp(4);
        cell.addView(value, valueLp);
        LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(-1, -2);
        cellLp.bottomMargin = dp(8);
        cell.setLayoutParams(cellLp);
        return cell;
    }

    private void showPage(boolean showBrowser) {
        if (dashboardView == null || browserPage == null) return;
        dashboardView.setVisibility(showBrowser ? View.GONE : View.VISIBLE);
        browserPage.setVisibility(showBrowser ? View.VISIBLE : View.GONE);
        homeTab.setBackground(round(showBrowser ? 0xff191d28 : 0xff30384a, dp(13)));
        homeTab.setTextColor(showBrowser ? MUTED : WHITE);
        tiktokTab.setBackground(round(showBrowser ? 0xff30384a : 0xff191d28, dp(13)));
        tiktokTab.setTextColor(showBrowser ? WHITE : MUTED);
        if (showBrowser && web != null) web.onResume();
    }

    private void confirmScan() {
        if (store.getCount(null) > 0) {
            new AlertDialog.Builder(this)
                    .setTitle("Просканировать заново?")
                    .setMessage("Новый скан заменит сохранённый на телефоне список и его результаты. Сами репосты в TikTok не изменятся.")
                    .setNegativeButton("Отмена", (dialog, which) -> dialog.dismiss())
                    .setPositiveButton("Сканировать", (dialog, which) -> startScan())
                    .show();
        } else {
            startScan();
        }
    }

    private void confirmStopCleanup() {
        String mode = store.get("mode", "idle");
        if (!("scanning".equals(mode) || "deleting".equals(mode) || "paused".equals(mode))) {
            Toast.makeText(this, "Сейчас нет активной задачи.", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Остановить задачу?")
                .setMessage("Текущая работа остановится. Сохранённая очередь останется на телефоне — её можно будет продолжить.")
                .setNegativeButton("Не останавливать", (dialog, which) -> dialog.dismiss())
                .setPositiveButton("Остановить", (dialog, which) -> stopCleanup())
                .show();
    }

    private void showHelpDialog() {
        String help = "1. Нажми «TikTok / вход» и войди в свой аккаунт.\n\n" +
                "2. Вернись в «Обзор» и нажми «Проверить вход».\n\n" +
                "3. Запусти сканирование. Дождись статуса «Скан завершён» и проверь число найденных репостов.\n\n" +
                "4. Только после проверки нажми «Начать очистку». Приложение покажет подтверждение с количеством действий.\n\n" +
                "5. Очистку можно свернуть, поставить на паузу или остановить. Очередь и история просмотренных страниц сохраняются локально.\n\n" +
                "Google не разрешает OAuth-вход из встроенного Android WebView. Такой вход открывается во внешнем браузере, но его cookies не переносятся в приложение. Для подключения используй телефон, email или имя пользователя/пароль, если эти способы доступны в TikTok.\n\n" +
                "Если TikTok просит проверку безопасности или ограничивает вход, останови работу и подожди. Не повторяй вход много раз подряд.\n\n" +
                "Если формат ответа TikTok изменился, приложение остановится и сохранит очередь. Не запускай повторное удаление, пока список не будет заново полностью просканирован.";
        new AlertDialog.Builder(this)
                .setTitle("Как пользоваться")
                .setMessage(help)
                .setPositiveButton("Понятно", null)
                .show();
    }

    private String formatPageRequestTrace(org.json.JSONObject trace) {
        if (trace == null || !trace.optBoolean("captured")) {
            return "Запрос самой страницы TikTok: не зафиксирован (" +
                    (trace == null ? "нет данных" : trace.optString("reason", "причина не указана")) + ")\n" +
                    "Открой вкладку «Репосты» в профиле TikTok, дождись загрузки и проверь диагностику до запуска сканирования.\n";
        }
        org.json.JSONObject flags = trace.optJSONObject("queryFlags");
        return "Запрос самой страницы TikTok: " +
                trace.optString("method", "?") + " " +
                trace.optString("host", "?") + trace.optString("path", "?") + "\n" +
                "Время запроса страницы (UTC epoch ms): " +
                trace.optLong("capturedAtEpochMs", 0L) + "\n" +
                "X-Bogus страницы: " +
                (flags == null ? "unknown" : flags.optString("xBogusStatus", "unknown")) +
                ", длины B/D/G: " +
                (flags == null ? 0 : flags.optInt("xBogusLength", 0)) + "/" +
                (flags == null ? 0 : flags.optInt("xDynosaurLength", 0)) + "/" +
                (flags == null ? 0 : flags.optInt("xGnarlyLength", 0)) + "\n" +
                "Query keys страницы: " + trace.optJSONArray("queryKeys") + "\n";
    }

    private void showDiagnosticsDialog() {
        String mode = store.get("mode", "idle");
        org.json.JSONObject trace = WebViewRequestBridge.getLastNetworkTrace();
        String traceReport;
        if (trace.optBoolean("captured")) {
            org.json.JSONObject queryFlags = trace.optJSONObject("queryFlags");
            org.json.JSONObject headerFlags = trace.optJSONObject("headerFlags");
            traceReport = "Последний наблюдавшийся запрос TikTok: " +
                    trace.optString("method", "?") + " " +
                    trace.optString("host", "?") + trace.optString("path", "?") + "\n" +
                    "Источник трассы: " + trace.optString("captureSource", "?") + "\n" +
                    "Время трассы (UTC epoch ms): " + trace.optLong("capturedAtEpochMs", 0L) + "\n" +
                    "Query keys: " + trace.optJSONArray("queryKeys") + "\n" +
                    "Header names: " + trace.optJSONArray("headerNames") + "\n" +
                    "Подписи в query (X-Bogus/Dynosaur/Gnarly): " +
                    (queryFlags != null && queryFlags.optBoolean("xBogus")) + "/" +
                    (queryFlags != null && queryFlags.optBoolean("xDynosaur")) + "/" +
                    (queryFlags != null && queryFlags.optBoolean("xGnarly")) + "\n" +
                    "Качество X-Bogus: " + (queryFlags == null ? "unknown" :
                            queryFlags.optString("xBogusStatus", "unknown")) + "\n" +
                    "Длины подписей B/D/G: " +
                    (queryFlags == null ? 0 : queryFlags.optInt("xBogusLength", 0)) + "/" +
                    (queryFlags == null ? 0 : queryFlags.optInt("xDynosaurLength", 0)) + "/" +
                    (queryFlags == null ? 0 : queryFlags.optInt("xGnarlyLength", 0)) + "\n" +
                    "Контекст запроса: odinId=" + (queryFlags != null && queryFlags.optBoolean("odinId")) +
                    ", device_id=" + (queryFlags != null && queryFlags.optBoolean("deviceId")) +
                    ", verifyFp=" + (queryFlags != null && queryFlags.optBoolean("verifyFp")) +
                    ", WebIdLastTime=" + (queryFlags != null && queryFlags.optBoolean("webIdLastTime")) +
                    ", browser_platform=" + (queryFlags != null && queryFlags.optBoolean("browserPlatform")) +
                    ", region=" + (queryFlags != null && queryFlags.optBoolean("region")) + "\n" +
                    "Подписи в headers (X-Bogus/Dynosaur/Gnarly): " +
                    (headerFlags != null && headerFlags.optBoolean("xBogus")) + "/" +
                    (headerFlags != null && headerFlags.optBoolean("xDynosaur")) + "/" +
                    (headerFlags != null && headerFlags.optBoolean("xGnarly")) + "\n";
        } else {
            traceReport = "Последний наблюдавшийся запрос TikTok: не найден\n" +
                    "Причина: " + trace.optString("reason", "нет данных") + "\n";
        }
        traceReport += formatPageRequestTrace(trace.optJSONObject("pageRequest"));
        String report = "Repost Cleaner 0.5.8\n" + traceReport +
                "Состояние: " + mode + "\n" +
                "Найдено: " + store.getCount(null) + "\n" +
                "Снято: " + store.getCount("removed") + "\n" +
                "Ожидают проверки: " + store.getCount("submitted") + "\n" +
                "В очереди: " + (store.getCount("pending") + store.getCount("removing") + store.getCount("submitted")) + "\n" +
                "Ошибки: " + store.getCount("failed") + "\n" +
                "Страниц сканирования: " + store.get("scan_page", "0") + "\n" +
                "Начало сканирования (UTC epoch ms): " + store.get("scan_started_at", "") + "\n" +
                "Последний полный скан (UTC epoch ms): " + store.get("scan_completed_at", "") + "\n" +
                "Сообщение: " + store.get("message", "");
        new AlertDialog.Builder(this)
                .setTitle("Диагностика")
                .setMessage("Для сравнения открой вкладку «Репосты» в профиле TikTok и дождись загрузки. Затем открой Диагностику ДО сканирования: в отчёте должен появиться отдельный запрос самой страницы TikTok. После этого запускай сканирование. Отчёт хранит запрос страницы отдельно от запроса сканера. Значения cookies, токенов и подписей не записываются. Скопировать?")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Скопировать", (dialog, which) -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("Repost Cleaner diagnostics", report));
                        Toast.makeText(this, "Диагностика скопирована.", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void showFailedDialog() {
        org.json.JSONArray items = store.failedItems(30);
        if (items.length() == 0) {
            new AlertDialog.Builder(this).setTitle("Ошибок нет").setMessage("Все обработанные элементы завершились без зарегистрированных ошибок.").setPositiveButton("OK", null).show();
            return;
        }
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(18), dp(8), dp(18), dp(8));
        for (int i = 0; i < items.length(); i++) {
            org.json.JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String creator = item.optString("creator", "");
            String desc = item.optString("description", "");
            String error = item.optString("error", "");
            String block = (i + 1) + ". @" + creator + (desc.isEmpty() ? "" : "\n" + desc) +
                    (error.isEmpty() ? "" : "\nПричина: " + error);
            TextView row = text(block, 12, WHITE, false);
            row.setPadding(0, dp(8), 0, dp(8));
            list.addView(row);
            if (i < items.length() - 1) {
                View line = new View(this);
                line.setBackgroundColor(0xff303747);
                list.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
            }
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        new AlertDialog.Builder(this)
                .setTitle("Проблемные элементы · " + store.getCount("failed"))
                .setView(scroll)
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private void openAppSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Не удалось открыть настройки приложения.", Toast.LENGTH_SHORT).show();
        }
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
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                // Passive diagnostics only: inspect TikTok repost request metadata and let WebView
                // perform the original request unchanged.
                WebViewRequestBridge.observeNetworkRequest(request);
                return null;
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (isTikTok(url)) {
                    // Commit the WebView cookie jar to app-private storage after TikTok updates it.
                    CookieManager.getInstance().flush();
                    detectAccount(false);
                }
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);

                // Keep normal TikTok web navigation inside the authenticated WebView.
                if (("https".equals(scheme) || "http".equals(scheme)) && isTikTok(uri.toString())) return false;

                // Some TikTok web login pages use Android intent:// links rather than a
                // plain custom scheme. Parse these separately and allow only TikTok targets.
                if ("intent".equals(scheme)) {
                    dispatchTikTokIntentUrl(uri.toString());
                    return true;
                }

                // TikTok's native hand-off uses app-specific deep-link schemes (for example
                // snssdk*). WebView does not launch these automatically; dispatch only known
                // TikTok schemes and never arbitrary intent/javascript URLs.
                if (isTikTokAppScheme(scheme)) {
                    try {
                        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                        intent.addCategory(Intent.CATEGORY_BROWSABLE);
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this,
                                "Не удалось открыть установленный TikTok. Проверь, что TikTok You установлен.",
                                Toast.LENGTH_LONG).show();
                    }
                    return true;
                }

                if ("https".equals(scheme) || "http".equals(scheme)) {
                    if (isGoogleIdentityProvider(uri)) {
                        Toast.makeText(MainActivity.this,
                                "Google-вход откроется во внешнем браузере. Его сессия не переносится в TikTok-вкладку автоматически; для приложения используй телефон или email.",
                                Toast.LENGTH_LONG).show();
                    }
                    try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); } catch (Exception ignored) {}
                }
                return true;
            }
        });
    }

    private void dispatchTikTokIntentUrl(String rawUrl) {
        try {
            Intent intent = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME);
            String targetPackage = intent.getPackage();
            String targetScheme = intent.getData() == null ? "" : intent.getData().getScheme();
            boolean knownPackage = "com.zhiliaoapp.musically".equals(targetPackage)
                    || "com.ss.android.ugc.trill".equals(targetPackage);
            boolean knownScheme = isTikTokAppScheme(targetScheme);

            // Never launch arbitrary packages/components supplied by a web page.
            if (!knownPackage && !knownScheme) {
                Toast.makeText(this, "Ссылка не распознана как переход в TikTok.", Toast.LENGTH_LONG).show();
                return;
            }
            if (targetPackage != null && !knownPackage) return;

            intent.setComponent(null);
            intent.setSelector(null);
            intent.setAction(Intent.ACTION_VIEW);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this,
                    "Не удалось открыть TikTok You по ссылке входа. Попробуй открыть TikTok вручную.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean isTikTokAppScheme(String scheme) {
        return scheme != null &&
                (scheme.equals("tiktok") || scheme.equals("aweme") || scheme.startsWith("snssdk"));
    }

    private boolean isGoogleIdentityProvider(Uri uri) {
        if (uri == null) return false;
        String host = uri.getHost();
        return host != null && (host.equalsIgnoreCase("accounts.google.com") ||
                host.toLowerCase(java.util.Locale.ROOT).endsWith(".accounts.google.com"));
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
            if (activityDestroyed || store == null) return;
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
        return cookie != null && java.util.regex.Pattern
                .compile("(^|;\\s*)(sessionid|sessionid_ss)=")
                .matcher(cookie).find();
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
            if (activityDestroyed || store == null) return;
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
        int pending = store.getCount("pending") + store.getCount("removing") + store.getCount("submitted");
        if (pending == 0) {
            Toast.makeText(this, "Сначала просканируй репосты.", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Начать фоновую очистку?")
                .setMessage("Будет снято до " + pending + " найденных репостов с твоего профиля. Очередь сохранится на телефоне. Можно свернуть приложение; в уведомлении будут кнопки управления.")
                .setNegativeButton("Отмена", (dialog, which) -> dialog.dismiss())
                .setPositiveButton("Начать", (dialog, which) -> {
                    confirmCurrentAccountBeforeDelete();
                })
                .show();
    }

    private void confirmCurrentAccountBeforeDelete() {
        String expectedSecUid = store.get("scan_sec_uid", "");
        String expectedAccount = store.get("scan_account", "");
        if (web == null || !isTikTok(web.getUrl() == null ? "" : web.getUrl()) ||
                expectedSecUid.isEmpty() || expectedAccount.isEmpty() || !sessionAvailable()) {
            Toast.makeText(this, "Не удалось подтвердить текущий аккаунт TikTok. Очистка не запущена.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        String script = "(function(){try{var d=window.__$UNIVERSAL_DATA$__;var s=d&&d.__DEFAULT_SCOPE__&&d.__DEFAULT_SCOPE__['webapp.app-context'];var u=s&&s.user;var m=location.pathname.match(/^\\/@([^/]+)/);return JSON.stringify({secUid:u&&u.secUid||'',account:u&&u.uniqueId||'',profile:m?decodeURIComponent(m[1]):''});}catch(e){return '{}';}})()";
        web.evaluateJavascript(script, value -> {
            if (activityDestroyed || store == null) return;
            org.json.JSONObject context = parseContext(value);
            String secUid = context.optString("secUid", "");
            String account = context.optString("account", "");
            String profile = context.optString("profile", "");
            boolean sameAccount = expectedSecUid.equals(secUid) &&
                    expectedAccount.equalsIgnoreCase(account) &&
                    account.equalsIgnoreCase(profile) &&
                    sessionAvailable();
            if (!sameAccount) {
                accountState.setText("Аккаунт изменился или сессия истекла. Повторно проверь вход и сделай новый скан.");
                accountState.setTextColor(0xffffc27a);
                Toast.makeText(this, "Проверка аккаунта не совпала со сканом. Ничего не удалено.",
                        Toast.LENGTH_LONG).show();
                return;
            }
            CookieManager.getInstance().flush();
            startForegroundAction(CleanupService.ACTION_DELETE, null);
        });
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
            // Only long-running operations enter via startForegroundService().
            // Pause/stop are short control commands sent to the already-running service.
            if (Build.VERSION.SDK_INT >= 26 && needsVisibleNotification) startForegroundService(intent);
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
            int pending = store.getCount("pending") + store.getCount("removing") + store.getCount("submitted");

            foundState.setText(String.valueOf(total));
            removedState.setText(String.valueOf(removed));
            pendingState.setText(String.valueOf(pending));
            failedState.setText(String.valueOf(failed));
            int scanPage = 0;
            try { scanPage = Integer.parseInt(store.get("scan_page", "0")); }
            catch (NumberFormatException ignored) { }
            if ("scanning".equals(mode)) {
                countState.setText("Страница " + scanPage + " · найдено " + total);
                progress.setIndeterminate(true);
            } else {
                countState.setText(removed + " из " + total);
                progress.setIndeterminate(false);
                int submitted = store.getCount("submitted");
                int processed = removed + submitted;
                progress.setProgress(total <= 0 ? 0 : Math.min(100, processed * 100 / total));
            }
            int submitted = store.getCount("submitted");
            messageState.setText(store.get("message", "Сначала запусти сканирование.") +
                    (submitted > 0 ? "\nОжидают подтверждения TikTok: " + submitted + "." : "") +
                    (failed > 0 ? "\nПроблемных элементов: " + failed + ". Открой список ошибок для подробностей." : ""));
            errorsButton.setVisibility(failed > 0 ? View.VISIBLE : View.GONE);

            if ("scanning".equals(mode)) {
                modeState.setText("СКАНИРУЮ");
                modeState.setTextColor(0xffffc27a);
            } else if ("deleting".equals(mode)) {
                modeState.setText("ОЧИСТКА В ФОНЕ");
                modeState.setTextColor(0xff8adbb6);
            } else if ("paused".equals(mode)) {
                modeState.setText("ПАУЗА");
                modeState.setTextColor(0xffffc27a);
            } else if ("stopped".equals(mode)) {
                modeState.setText("ОСТАНОВЛЕНО");
                modeState.setTextColor(0xffffc27a);
            } else if ("completed".equals(mode)) {
                modeState.setText("ЗАВЕРШЕНО");
                modeState.setTextColor(0xff8adbb6);
            } else if ("scanned".equals(mode)) {
                modeState.setText("СКАН ЗАВЕРШЁН");
                modeState.setTextColor(0xff8adbb6);
            } else if ("error".equals(mode)) {
                modeState.setText("ОШИБКА");
                modeState.setTextColor(0xffff8a8a);
            } else {
                modeState.setText("ГОТОВО К РАБОТЕ");
                modeState.setTextColor(MUTED);
            }

            String pausedFrom = store.get("paused_from", "");
            boolean deletionPaused = ("paused".equals(mode) || "stopped".equals(mode)) && "deleting".equals(pausedFrom);
            boolean scanPaused = ("paused".equals(mode) || "stopped".equals(mode)) && "scanning".equals(pausedFrom);
            boolean scanActive = "scanning".equals(mode) || "deleting".equals(mode);
            scanButton.setEnabled(!scanActive && !deletionPaused && !scanPaused);
            scanButton.setAlpha(scanButton.isEnabled() ? 1f : 0.5f);
            scanButton.setText(total > 0 ? "Пересканировать" : "1 · Сканировать репосты");

            deleteButton.setEnabled("scanned".equals(mode) && pending > 0);
            deleteButton.setAlpha(deleteButton.isEnabled() ? 1f : 0.5f);
            deleteButton.setText(pending > 0 ? "2 · Начать очистку · " + pending : "2 · Начать очистку");

            boolean canPause = scanActive || "paused".equals(mode) || "stopped".equals(mode);
            pauseButton.setEnabled(canPause);
            pauseButton.setAlpha(canPause ? 1f : 0.5f);
            pauseButton.setText(("paused".equals(mode) || "stopped".equals(mode)) ? "Продолжить" : "Пауза");

            boolean canStop = scanActive || "paused".equals(mode);
            stopButton.setEnabled(canStop);
            stopButton.setAlpha(canStop ? 1f : 0.5f);
        } catch (Exception ignored) { }
    }

    private void requestPermissionForBackground() {
        // Notification permission is requested once at app start and again before starting a task if needed.
    }

    @Override protected void onResume() {
        super.onResume();
        activityVisible = true;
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
        activityVisible = false;
        handler.removeCallbacks(ticker);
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
        activityDestroyed = true;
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
