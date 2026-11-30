package com.example.repostcleaner;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Rational;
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

import org.json.JSONObject;
import org.json.JSONTokener;

public class MainActivity extends Activity {
    private static final int BG = Color.rgb(10, 11, 16);
    private static final int CARD = Color.rgb(22, 24, 32);
    private static final int MUTED = 0xff9298a8;
    private static final int WHITE = 0xfff4f6fb;
    private static final int ACCENT = 0xfffe3b68;

    private WebView web;
    private TextView statusText;
    private TextView counterText;
    private TextView titleState;
    private ProgressBar progressBar;
    private Button pauseButton;
    private Button stopButton;
    private LinearLayout controls;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean inPip = false;

    private final Runnable statePoller = new Runnable() {
        @Override public void run() {
            updateState();
            if (!isFinishing()) handler.postDelayed(this, 800);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(0);
        buildUi();
        configureWeb();
        web.loadUrl("https://www.tiktok.com/");
        handler.post(statePoller);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(12), dp(18), dp(10));

        TextView logo = new TextView(this);
        logo.setText("R");
        logo.setTextColor(Color.WHITE);
        logo.setTextSize(20);
        logo.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        logo.setGravity(Gravity.CENTER);
        GradientDrawable logoBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xffff4774, 0xffa52fca});
        logoBg.setCornerRadius(dp(14));
        logo.setBackground(logoBg);
        header.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(dp(11), 0, 0, 0);
        TextView name = text("Repost Cleaner", 18, WHITE, true);
        TextView subtitle = text("Очистка репостов TikTok", 11, MUTED, false);
        brand.addView(name);
        brand.addView(subtitle);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView pip = text("МИНИ-ОКНО", 10, 0xffd5d9e3, true);
        pip.setGravity(Gravity.CENTER);
        pip.setPadding(dp(10), dp(9), dp(10), dp(9));
        pip.setBackground(round(0xff252936, dp(20)));
        header.addView(pip);
        pip.setOnClickListener(v -> enterPip());
        root.addView(header);

        LinearLayout dashboard = new LinearLayout(this);
        dashboard.setOrientation(LinearLayout.VERTICAL);
        dashboard.setPadding(dp(14), dp(6), dp(14), dp(12));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(15), dp(13), dp(15), dp(13));
        card.setBackground(round(CARD, dp(18)));

        LinearLayout cardTop = new LinearLayout(this);
        cardTop.setGravity(Gravity.CENTER_VERTICAL);
        titleState = text("ГОТОВ К СКАНИРОВАНИЮ", 10, 0xfff28aa4, true);
        cardTop.addView(titleState, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView local = text("ЛОКАЛЬНО", 9, 0xff8ad7b5, true);
        local.setPadding(dp(8), dp(5), dp(8), dp(5));
        local.setBackground(round(0xff18372f, dp(12)));
        cardTop.addView(local);
        card.addView(cardTop);

        counterText = text("0 / 0", 27, WHITE, true);
        counterText.setPadding(0, dp(7), 0, 0);
        card.addView(counterText);
        TextView caption = text("снято репостов", 11, MUTED, false);
        card.addView(caption);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff343744));
        LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(-1, dp(5));
        progressLp.setMargins(0, dp(12), 0, dp(10));
        card.addView(progressBar, progressLp);

        statusText = text("Открой свой профиль TikTok и вкладку «Репосты».", 11, 0xffc7cbd5, false);
        statusText.setLineSpacing(dp(2), 1f);
        card.addView(statusText);
        dashboard.addView(card);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(-1, -2);
        buttonsLp.setMargins(0, dp(9), 0, 0);

        Button scan = actionButton("  Сканировать репосты", ACCENT, WHITE);
        scan.setCompoundDrawablesWithIntrinsicBounds(android.R.drawable.ic_menu_search, 0, 0, 0);
        buttons.addView(scan, new LinearLayout.LayoutParams(-1, dp(48)));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        pauseButton = actionButton("Пауза", 0xff29303c, WHITE);
        stopButton = actionButton("Стоп", 0xff29303c, WHITE);
        row.addView(pauseButton, new LinearLayout.LayoutParams(0, dp(43), 1f));
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(0, dp(43), 1f);
        stopLp.setMargins(dp(8), 0, 0, 0);
        row.addView(stopButton, stopLp);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
        rowLp.setMargins(0, dp(8), 0, 0);
        buttons.addView(row, rowLp);
        dashboard.addView(buttons, buttonsLp);

        TextView tip = text("Сначала выбери вкладку «Репосты» в своём профиле. Сканирование не затрагивает лайки и публикации.", 10, MUTED, false);
        tip.setPadding(dp(3), dp(9), dp(3), 0);
        dashboard.addView(tip);
        root.addView(dashboard);

        TextView browserLabel = text("  TIKTOK  /  ВСТРОЕННЫЙ БРАУЗЕР", 9, MUTED, true);
        browserLabel.setPadding(dp(8), dp(7), dp(8), dp(7));
        browserLabel.setBackgroundColor(0xff12151c);
        root.addView(browserLabel);

        web = new WebView(this);
        web.setBackgroundColor(Color.WHITE);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        scan.setOnClickListener(v -> callJs("scan()"));
        pauseButton.setOnClickListener(v -> callJs("togglePause()"));
        stopButton.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Остановить очистку?")
                .setMessage("Текущая операция может уже отправляться в TikTok. Новые действия будут остановлены.")
                .setNegativeButton("Продолжить", (d, w) -> d.dismiss())
                .setPositiveButton("Остановить", (d, w) -> callJs("stop()"))
                .show());
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextColor(color);
        t.setTextSize(size);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private Button actionButton(String title, int background, int foreground) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(foreground);
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setBackground(round(background, dp(14)));
        return b;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private boolean isTikTok(String raw) {
        try {
            String host = Uri.parse(raw).getHost();
            return host != null && (host.equalsIgnoreCase("tiktok.com") ||
                    host.toLowerCase().endsWith(".tiktok.com"));
        } catch (Exception e) {
            return false;
        }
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
        settings.setUserAgentString(settings.getUserAgentString().replace("; wv", ""));

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                if (isTikTok(url)) setStatus("Открывается TikTok…");
                else setStatus("Внешняя страница заблокирована");
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (isTikTok(url)) injectScript();
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() == null ? "" : uri.getScheme();
                if ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) {
                    if (isTikTok(uri.toString())) return false;
                    try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); } catch (Exception ignored) {}
                    return true;
                }
                return true;
            }
        });
    }

    private void injectScript() {
        try (java.io.InputStream in = getAssets().open("cleaner.js");
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            String script = out.toString("UTF-8");
            web.evaluateJavascript(script, value -> setStatus("TikTok открыт. Перейди в свой профиль → Репосты."));
        } catch (Exception e) {
            setStatus("Не удалось загрузить модуль очистки.");
        }
    }

    private void callJs(String action) {
        if (web == null || !isTikTok(web.getUrl() == null ? "" : web.getUrl())) {
            Toast.makeText(this, "Сначала открой TikTok.", Toast.LENGTH_SHORT).show();
            return;
        }
        if ("start()".equals(action)) {
            new AlertDialog.Builder(this)
                    .setTitle("Начать снятие репостов?")
                    .setMessage("Будут обработаны только найденные видео из вкладки «Репосты» твоего профиля. Начни с небольшого теста.")
                    .setNegativeButton("Отмена", (d, w) -> d.dismiss())
                    .setPositiveButton("Начать", (d, w) -> evaluateAction(action))
                    .show();
        } else {
            evaluateAction(action);
        }
    }

    private void evaluateAction(String action) {
        web.evaluateJavascript("(function(){if(window.RepostCleaner){window.RepostCleaner." + action +
                ";}else{document.title='Модуль загружается';}})();", null);
    }

    private void updateState() {
        if (web == null || web.getUrl() == null || !isTikTok(web.getUrl())) return;
        web.evaluateJavascript("(function(){return window.RepostCleaner ? JSON.stringify(window.RepostCleaner.getState()) : null;})()", value -> {
            try {
                Object parsed = new JSONTokener(value).nextValue();
                if (!(parsed instanceof String)) return;
                JSONObject state = new JSONObject((String) parsed);
                String message = state.optString("message", "TikTok открыт.");
                int total = state.optInt("total", 0);
                int done = state.optInt("removed", 0);
                boolean running = state.optBoolean("running", false);
                boolean paused = state.optBoolean("paused", false);
                statusText.setText(message);
                counterText.setText(done + " / " + total);
                progressBar.setProgress(total <= 0 ? 0 : Math.min(100, (int) (done * 100f / total)));
                titleState.setText(running ? (paused ? "ПАУЗА" : "ОЧИСТКА ИДЁТ") :
                        (total > 0 ? "СКАНИРОВАНИЕ ЗАВЕРШЕНО" : "ГОТОВ К СКАНИРОВАНИЮ"));
                pauseButton.setText(paused ? "Продолжить" : "Пауза");
                pauseButton.setEnabled(running);
                stopButton.setEnabled(running);
            } catch (Exception ignored) {
                // Script may still be loading after navigation.
            }
        });
    }

    private void setStatus(String message) {
        if (statusText != null) statusText.setText(message);
    }

    private void enterPip() {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, "Мини-окно требует Android 8 или новее.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            enterPictureInPictureMode(new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9)).build());
        } catch (Exception e) {
            Toast.makeText(this, "Разреши режим «Картинка в картинке» в настройках приложения.", Toast.LENGTH_LONG).show();
        }
    }

    @Override public void onPictureInPictureModeChanged(boolean enabled, Configuration config) {
        super.onPictureInPictureModeChanged(enabled, config);
        inPip = enabled;
        if (statusText != null) statusText.setVisibility(enabled ? View.GONE : View.VISIBLE);
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(statePoller);
        if (web != null) {
            web.stopLoading();
            web.destroy();
        }
        super.onDestroy();
    }
}
