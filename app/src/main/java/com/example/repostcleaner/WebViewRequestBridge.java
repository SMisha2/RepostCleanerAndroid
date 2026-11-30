package com.example.repostcleaner;

import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs TikTok API fetches inside the already-authenticated TikTok page.
 * This keeps requests in the page's browser context instead of replaying
 * the WebView session with a bare native HTTP client.
 */
public final class WebViewRequestBridge {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ConcurrentMap<String, CompletableFuture<String>> PENDING =
            new ConcurrentHashMap<>();
    private static volatile WebView webView;

    private WebViewRequestBridge() {}

    private static final class Callback {
        @JavascriptInterface
        public void onResult(String id, String json) {
            CompletableFuture<String> future = PENDING.remove(id);
            if (future != null) future.complete(json);
        }
    }

    private static final Callback CALLBACK = new Callback();

    public static void attach(WebView view) {
        if (view == null) return;
        webView = view;
        view.addJavascriptInterface(CALLBACK, "RepostCleanerBridge");
    }

    public static void detach(WebView view) {
        if (view == null || webView != view) return;
        webView = null;
        MAIN.post(() -> {
            try { view.removeJavascriptInterface("RepostCleanerBridge"); }
            catch (Exception ignored) { }
        });
        IOException error = new IOException("TikTok browser context is no longer available. Reopen Repost Cleaner.");
        for (String id : PENDING.keySet()) {
            CompletableFuture<String> future = PENDING.remove(id);
            if (future != null) future.completeExceptionally(error);
        }
    }

    public static JSONObject request(String url, String method, String body, long timeoutMs)
            throws IOException, JSONException, InterruptedException, TimeoutException {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("WebView requests must not block the main thread.");
        }
        WebView target = webView;
        if (target == null) throw new IOException("TikTok browser context is unavailable. Reopen Repost Cleaner.");

        String id = UUID.randomUUID().toString();
        CompletableFuture<String> future = new CompletableFuture<>();
        PENDING.put(id, future);

        String requestOptions = "{method:" + JSONObject.quote(method) +
                ",credentials:'include',cache:'no-store'," +
                "headers:{'Accept':'application/json, text/plain, */*'}";
        if ("POST".equalsIgnoreCase(method)) {
            requestOptions += ",body:" + JSONObject.quote(body == null ? "" : body) +
                    ",headers:{'Accept':'application/json, text/plain, */*'," +
                    "'Content-Type':'application/x-www-form-urlencoded'}";
        }
        requestOptions += "}";

        String script = "(function(){var id=" + JSONObject.quote(id) + ";" +
                "var done=function(v){try{window.RepostCleanerBridge.onResult(id,JSON.stringify(v));}catch(e){}};" +
                "try{window.fetch(" + JSONObject.quote(url) + "," + requestOptions + ")" +
                ".then(async function(r){var t=await r.text();done({status:r.status,body:t});})" +
                ".catch(function(e){done({error:String(e)});});" +
                "}catch(e){done({error:String(e)});}})();";

        boolean posted = MAIN.post(() -> {
            WebView active = webView;
            if (active != target) {
                CompletableFuture<String> f = PENDING.remove(id);
                if (f != null) f.completeExceptionally(new IOException("TikTok page was closed."));
                return;
            }
            String currentUrl = active.getUrl();
            android.net.Uri uri = currentUrl == null ? null : android.net.Uri.parse(currentUrl);
            String host = uri == null ? null : uri.getHost();
            if (host == null || !(host.equalsIgnoreCase("tiktok.com") || host.toLowerCase().endsWith(".tiktok.com"))) {
                CompletableFuture<String> f = PENDING.remove(id);
                if (f != null) f.completeExceptionally(new IOException("Open your own TikTok profile in the app before scanning."));
                return;
            }
            try {
                active.evaluateJavascript(script, null);
            } catch (Exception e) {
                CompletableFuture<String> f = PENDING.remove(id);
                if (f != null) f.completeExceptionally(new IOException("Could not run request in TikTok page.", e));
            }
        });
        if (!posted) {
            PENDING.remove(id);
            throw new IOException("Could not dispatch request to TikTok page.");
        }

        try {
            String result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            JSONObject envelope = new JSONObject(result);
            if (envelope.has("error")) {
                throw new IOException(envelope.optString("error", "TikTok browser request failed."));
            }
            return envelope;
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException("TikTok browser request failed.", cause);
        } finally {
            PENDING.remove(id);
        }
    }
}
