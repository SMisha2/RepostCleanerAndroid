package com.example.repostcleaner;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private WebView web;
    private TextView status;
    private Button pause;
    private LinearLayout controls;
    private boolean inPip = false;

    private final class Bridge {
        @JavascriptInterface
        public void progress(String message) {
            runOnUiThread(() -> status.setText(message));
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(17, 17, 22));
        getWindow().setNavigationBarColor(Color.rgb(17, 17, 22));
        buildUi();
        configureWeb();
        web.loadUrl("https://www.tiktok.com/");
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(17, 17, 22));

        TextView title = new TextView(this);
        title.setText("REPOST CLEANER");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(null, 1);
        title.setPadding(dp(14), dp(10), dp(14), dp(3));
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Войди на TikTok, открой СВОЙ профиль → Репосты → Сканировать. Проверь список перед удалением.");
        hint.setTextColor(0xffc7c7cf);
        hint.setTextSize(11);
        hint.setPadding(dp(14), 0, dp(14), dp(8));
        root.addView(hint);

        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        Button scan = button("Скан", 0xff405d86);
        Button start = button("Удалить", 0xfffe2c55);
        pause = button("Пауза", 0xff45454d);
        Button stop = button("Стоп", 0xff45454d);
        row.addView(scan, weight());
        row.addView(start, weight());
        row.addView(pause, weight());
        row.addView(stop, weight());
        controls.addView(row);

        Button pip = button("Мини-окно", 0xff2e6ca8);
        controls.addView(pip, new LinearLayout.LayoutParams(-1, dp(38)));
        status = new TextView(this);
        status.setText("Открой свой профиль TikTok → Репосты → Скан");
        status.setTextColor(Color.WHITE);
        status.setTextSize(11);
        status.setPadding(dp(10), dp(8), dp(10), dp(8));
        controls.addView(status);
        root.addView(controls);

        web = new WebView(this);
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        scan.setOnClickListener(v -> callJs("scan()"));
        start.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Очистка репостов")
                .setMessage("Начать снятие всех найденных репостов в открытом списке? Проверь, что это твой аккаунт.")
                .setNegativeButton("Отмена", (dialog, which) -> dialog.dismiss())
                .setPositiveButton("Начать", (dialog, which) -> callJs("start()"))
                .show());
        pause.setOnClickListener(v -> callJs("togglePause()"));
        stop.setOnClickListener(v -> callJs("stop()"));
        pip.setOnClickListener(v -> enterPip());
    }

    private Button button(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(11);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(color));
        return b;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(42), 1f);
        p.setMargins(dp(2), 0, dp(2), dp(4));
        return p;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private boolean isTikTok(String raw) {
        try {
            String host = Uri.parse(raw).getHost();
            return host != null && (host.equalsIgnoreCase("tiktok.com") || host.toLowerCase().endsWith(".tiktok.com"));
        } catch (Exception e) { return false; }
    }

    private void configureWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);

        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
                if (isTikTok(url)) view.addJavascriptInterface(new Bridge(), "NativeBridge");
                else view.removeJavascriptInterface("NativeBridge");
                status.setText("Загружается TikTok…");
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (!isTikTok(url)) return;
                injectScript();
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                String scheme = u.getScheme() == null ? "" : u.getScheme();
                if ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) {
                    if (isTikTok(u.toString()) || "accounts.google.com".equalsIgnoreCase(u.getHost())) return false;
                    try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                    return true;
                }
                return true;
            }
        });
    }

    private void injectScript() {
        try (InputStream in = getAssets().open("cleaner.js");
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            web.evaluateJavascript(out.toString(StandardCharsets.UTF_8.name()), value ->
                    status.setText("TikTok открыт · открой свой профиль → Репосты"));
        } catch (Exception e) {
            status.setText("Не удалось загрузить модуль: " + e.getMessage());
        }
    }

    private void callJs(String action) {
        if (web == null || !isTikTok(web.getUrl() == null ? "" : web.getUrl())) {
            Toast.makeText(this, "Сначала открой TikTok", Toast.LENGTH_SHORT).show();
            return;
        }
        web.evaluateJavascript("(function(){if(window.RepostCleaner){window.RepostCleaner." + action +
                ";}else{alert('Модуль загружается. Обнови страницу.');}})();", null);
    }

    private void enterPip() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            enterPictureInPictureMode(new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9)).build());
        } catch (Exception e) {
            Toast.makeText(this, "Разреши режим «Картинка в картинке» для Repost Cleaner", Toast.LENGTH_LONG).show();
        }
    }

    @Override public void onPictureInPictureModeChanged(boolean enabled, Configuration config) {
        super.onPictureInPictureModeChanged(enabled, config);
        inPip = enabled;
        if (controls != null) controls.setVisibility(enabled ? View.GONE : View.VISIBLE);
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if (web != null) {
            web.removeJavascriptInterface("NativeBridge");
            web.stopLoading();
            web.destroy();
        }
        super.onDestroy();
    }
}
