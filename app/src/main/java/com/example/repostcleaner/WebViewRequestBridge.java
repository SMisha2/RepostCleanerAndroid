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
                // Never synthesize desktop identity or cryptographic signatures.
                // TikTok's native page runtime remains responsible for signing requests.
                "var appData=window.__$UNIVERSAL_DATA$__||{};var scope=appData.__DEFAULT_SCOPE__||{};var appContext=scope['webapp.app-context']||{};" +
                "var pageUser=appContext.user||{};" +
                "if(!pageUser.secUid||pageUser.secUid!==expectedSecUid){throw new Error('The active TikTok account does not match the scanned account.');}" +
                "var cookies={};(document.cookie||'').split(';').forEach(function(part){var p=part.trim();var n=p.indexOf('=');if(n>0)cookies[p.slice(0,n)]=p.slice(n+1);});" +
                // TikTok's webmssdk uses the page's own localStorage xmst as msToken.
                // Reuse only this same-origin session value; never synthesize signatures.
                "var localToken='';try{localToken=localStorage.getItem('xmst')||'';}catch(e){}" +
                "var cookieToken=cookies.msToken||'';var msToken=u.searchParams.get('msToken')||localToken||cookieToken;" +
                "if(!msToken){throw new Error('TikTok WebView session has no msToken (localStorage xmst/cookie). Refresh your own profile, wait for the page to finish loading, and try again.');}" +
                "if(!u.searchParams.has('msToken'))u.searchParams.set('msToken',msToken);" +
                "if(cookies.odin_tt&&!u.searchParams.has('odinId'))u.searchParams.set('odinId',cookies.odin_tt);" +
                "}" +
                "var opts=" + requestOptions + ";" +
                "window.fetch(u.toString(),opts).then(async function(r){" +
                "var finalUrl=r.url||u.toString();var q=new URL(finalUrl,window.location.href).searchParams;" +
                "var sdkStorage=false,sdkScript=false,sdkResource=false,fetchSource='';" +
                "try{sdkStorage=!!localStorage.getItem('SLARDARwebmssdk');}catch(e){}" +
                "try{for(var si=0;si<document.scripts.length;si++){if(/mssdk|webmssdk|slardar/i.test(document.scripts[si].src||'')){sdkScript=true;break;}}}catch(e){}" +
                "try{sdkResource=performance.getEntriesByType('resource').some(function(x){return /mssdk|webmssdk|slardar/i.test(x.name||'');});}catch(e){}" +
                "try{fetchSource=Function.prototype.toString.call(window.fetch);}catch(e){}" +
                "var signed={msToken:!!q.get('msToken'),xBogus:!!q.get('X-Bogus'),xGnarly:!!q.get('X-Gnarly'),xDynosaur:!!q.get('X-Dynosaur'),webIdLastTime:!!q.get('WebIdLastTime')," +
                "sdkAcrawler:!!(window.byted_acrawler),sdkFrontier:!!(window.byted_acrawler&&typeof window.byted_acrawler.frontierSign==='function')," +
                "sdkWebmssdkGlobal:!!(window.__sdkN||window.__MSSDK||window.byted_acrawler),sdkWebmssdkStorage:sdkStorage,sdkWebmssdkScript:sdkScript,sdkWebmssdkResource:sdkResource,fetchNative:/\\[native code\\]/.test(fetchSource)};" +
                "var t=await r.text();var hdr={};['content-length','content-type','cache-control','server','x-tt-logid','x-tt-trace-id'].forEach(function(k){var v=r.headers.get(k);if(v)hdr[k]=v;});var final=new URL(r.url||u.toString(),window.location.href);done({status:r.status,body:t,bodyLength:t.length,contentType:r.headers.get('content-type')||'',headers:hdr,redirected:!!r.redirected,responseType:r.type,finalUrl:final.origin+final.pathname,pageUrl:location.origin+location.pathname,requestParams:{cursor:!!u.searchParams.get('cursor'),secUid:!!u.searchParams.get('secUid'),aid:!!u.searchParams.get('aid'),count:!!u.searchParams.get('count'),msToken:!!u.searchParams.get('msToken'),odinId:!!u.searchParams.get('odinId'),fromPage:!!u.searchParams.get('from_page'),userIsLogin:!!u.searchParams.get('user_is_login'),dataCollectionEnabled:!!u.searchParams.get('data_collection_enabled'),webIdLastTime:!!u.searchParams.get('WebIdLastTime'),verifyFp:!!u.searchParams.get('verifyFp'),deviceId:!!u.searchParams.get('device_id')},localSession:{xmstAvailable:!!localToken,xmstLength:localToken.length,cookieMsTokenAvailable:!!cookieToken,msTokenSource:localToken?'localStorage.xmst':cookieToken?'cookie':'query',ttwidAvailable:!!cookies.ttwid,odinIdAvailable:!!cookies.odin_tt},signed:signed});" +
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
