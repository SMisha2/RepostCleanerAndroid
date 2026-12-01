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

    public static JSONObject request(String url, String method, String body, String expectedSecUid, long timeoutMs)
            throws IOException, JSONException, InterruptedException, TimeoutException {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("WebView requests must not block the main thread.");
        }
        WebView target = webView;
        if (target == null) throw new IOException("TikTok browser context is unavailable. Reopen Repost Cleaner.");
        if (expectedSecUid == null || expectedSecUid.trim().isEmpty()) {
            throw new IOException("The scanned TikTok account is missing. Run a new scan.");
        }

        String id = UUID.randomUUID().toString();
        CompletableFuture<String> future = new CompletableFuture<>();
        PENDING.put(id, future);

        String requestOptions = "{method:" + JSONObject.quote(method) +
                ",credentials:'include',cache:'no-store',headers:{" +
                "'Accept':'application/json, text/plain, */*'";
        if ("POST".equalsIgnoreCase(method)) {
            requestOptions += ",'Content-Type':'application/x-www-form-urlencoded'}" +
                    ",body:" + JSONObject.quote(body == null ? "" : body);
        } else {
            requestOptions += "}";
        }
        requestOptions += "}";

        String script = "(function(){var id=" + JSONObject.quote(id) +
                ";var expectedSecUid=" + JSONObject.quote(expectedSecUid) + ";" +
                "var done=function(v){try{window.RepostCleanerBridge.onResult(id,JSON.stringify(v));}catch(e){}};" +
                "try{" +
                "var u=new URL(" + JSONObject.quote(url) + ",window.location.href);" +
                "if(u.pathname.indexOf('/api/repost/item_list/')!==-1||u.pathname.indexOf('/tiktok/v1/upvote/delete')!==-1){" +
                "var ck={};(document.cookie||'').split(';').forEach(function(part){var p=part.trim();var n=p.indexOf('=');if(n>0){var k=p.slice(0,n);var v=p.slice(n+1);try{ck[k]=decodeURIComponent(v);}catch(e){ck[k]=v;}}});" +
                "var ua=navigator.userAgent||'';var lang=navigator.language||'en-US';" +
                "var plat=navigator.platform||(/Android/i.test(ua)?'Linux armv8l':(/iPhone|iPad|iPod/i.test(ua)?'iPhone':'Win32'));" +
                "var defaults={app_language:lang,app_name:'tiktok_web',browser_language:lang,browser_name:'Mozilla'," +
                "browser_online:String(navigator.onLine!==false),browser_platform:navigator.platform||'',browser_version:ua.replace(/^Mozilla\\//,'')," +
                "channel:'tiktok_web',cookie_enabled:'true',data_collection_enabled:'true',device_platform:'web_pc'," +
                "focus_state:String(document.hasFocus()),from_page:'user',history_len:String(Math.max(1,history.length))," +
                "is_fullscreen:'false',is_page_visible:String(document.visibilityState!=='hidden'),language:lang,os:plat," +
                "referer:'',screen_height:String(screen.height||0),screen_width:String(screen.width||0)," +
                "tz_name:(Intl.DateTimeFormat().resolvedOptions().timeZone||'UTC'),user_is_login:'true',webcast_language:lang};" +
                "Object.keys(defaults).forEach(function(k){if(!u.searchParams.has(k))u.searchParams.set(k,defaults[k]);});" +
                "var appData=window.__$UNIVERSAL_DATA$__||{};var scope=appData.__DEFAULT_SCOPE__||{};var appContext=scope['webapp.app-context']||{};" +
                "var pageUser=appContext.user||{};" +
                "if(!pageUser.secUid||pageUser.secUid!==expectedSecUid){throw new Error('The active TikTok account does not match the scanned account.');}" +
                "var region=ck['store-country-code']||appContext.region||appContext.regionCode||'';" +
                "var deviceId=ck.device_id||'';try{deviceId=deviceId||localStorage.getItem('device_id')||'';}catch(e){}" +
                "if(region){if(!u.searchParams.has('region'))u.searchParams.set('region',region);if(!u.searchParams.has('priority_region'))u.searchParams.set('priority_region',region);}" +
                "if(deviceId&&!u.searchParams.has('device_id'))u.searchParams.set('device_id',deviceId);" +
                "if(ck.s_v_web_id&&!u.searchParams.has('verifyFp'))u.searchParams.set('verifyFp',ck.s_v_web_id);" +
                "if(ck.msToken&&!u.searchParams.has('msToken'))u.searchParams.set('msToken',ck.msToken);" +
                "if(ck.odin_tt&&!u.searchParams.has('odinId'))u.searchParams.set('odinId',ck.odin_tt);" +
                "if(!u.searchParams.has('WebIdLastTime'))u.searchParams.set('WebIdLastTime',String(Date.now()));" +
                "}" +
                "var opts=" + requestOptions + ";" +
                "window.fetch(u.toString(),opts).then(async function(r){" +
                "var finalUrl=r.url||u.toString();var q=new URL(finalUrl,window.location.href).searchParams;" +
                "var signed={msToken:!!q.get('msToken'),xBogus:!!q.get('X-Bogus'),xGnarly:!!q.get('X-Gnarly'),xDynosaur:!!q.get('X-Dynosaur'),webIdLastTime:!!q.get('WebIdLastTime')," +
                "sdkAcrawler:!!(window.byted_acrawler),sdkFrontier:!!(window.byted_acrawler&&typeof window.byted_acrawler.frontierSign==='function')," +
                "sdkWebmssdk:!!(window.__sdkN||window.__MSSDK||window.byted_acrawler)};" +
                "var t=await r.text();var hdr={};['content-length','content-type','cache-control','server','x-tt-logid','x-tt-trace-id'].forEach(function(k){var v=r.headers.get(k);if(v)hdr[k]=v;});var final=new URL(r.url||u.toString(),window.location.href);done({status:r.status,body:t,bodyLength:t.length,contentType:r.headers.get('content-type')||'',headers:hdr,redirected:!!r.redirected,responseType:r.type,finalUrl:final.origin+final.pathname,pageUrl:location.origin+location.pathname,requestParams:{cursor:!!u.searchParams.get('cursor'),secUid:!!u.searchParams.get('secUid'),aid:!!u.searchParams.get('aid'),msToken:!!u.searchParams.get('msToken'),verifyFp:!!u.searchParams.get('verifyFp'),deviceId:!!u.searchParams.get('device_id')},signed:signed});" +
                "}).catch(function(e){done({error:String(e)});});" +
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
