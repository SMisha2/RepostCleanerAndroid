package com.example.repostcleaner;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
    private static final Object NETWORK_TRACE_LOCK = new Object();
    // The page baseline is kept separately from app-initiated API calls.
    private static volatile JSONObject LAST_PAGE_NETWORK_REQUEST;
    private static volatile JSONObject LAST_SCAN_NETWORK_REQUEST;
    private static volatile long NETWORK_TRACE_STARTED_AT;
    private static volatile boolean SCAN_REQUEST_ACTIVE;

    /** Starts a one-request diagnostic window; secret values are never copied. */
    private static long beginNetworkTrace() {
        synchronized (NETWORK_TRACE_LOCK) {
            NETWORK_TRACE_STARTED_AT = System.currentTimeMillis();
            LAST_SCAN_NETWORK_REQUEST = null;
            SCAN_REQUEST_ACTIVE = true;
            return NETWORK_TRACE_STARTED_AT;
        }
    }

    private static JSONObject copyJson(JSONObject source) {
        if (source == null) return null;
        try {
            return new JSONObject(source.toString());
        } catch (JSONException ignored) {
            return new JSONObject();
        }
    }

    private static JSONObject missingTrace(String reason) {
        JSONObject missing = new JSONObject();
        try {
            missing.put("captured", false);
            missing.put("captureSource", "WebViewClient.shouldInterceptRequest");
            missing.put("reason", reason);
        } catch (JSONException ignored) { }
        return missing;
    }

    /** Passive observer called by WebViewClient. It never changes or blocks traffic. */
    public static void observeNetworkRequest(WebResourceRequest request) {
        if (request == null) return;
        try {
            Uri uri = request.getUrl();
            if (uri == null) return;
            String host = uri.getHost();
            if (host == null || !(host.equalsIgnoreCase("tiktok.com") ||
                    host.toLowerCase(Locale.ROOT).endsWith(".tiktok.com"))) return;
            String path = uri.getPath() == null ? "" : uri.getPath();
            if (!path.contains("/api/repost/item_list/") &&
                    !path.contains("/tiktok/v1/upvote/delete")) return;

            Set<String> queryNames = uri.getQueryParameterNames();
            List<String> sortedQueryNames = new ArrayList<>(queryNames);
            Collections.sort(sortedQueryNames, String.CASE_INSENSITIVE_ORDER);
            org.json.JSONArray queryKeys = new org.json.JSONArray();
            for (String name : sortedQueryNames) queryKeys.put(name);

            Map<String, String> headers = request.getRequestHeaders();
            List<String> sortedHeaderNames = new ArrayList<>();
            if (headers != null) sortedHeaderNames.addAll(headers.keySet());
            Collections.sort(sortedHeaderNames, String.CASE_INSENSITIVE_ORDER);
            org.json.JSONArray headerNames = new org.json.JSONArray();
            for (String name : sortedHeaderNames) headerNames.put(name);

            // Inspect signature shape without ever logging its value. A literal "1" is a
            // known failure placeholder reported with HTTP 200 / empty body on TikTok.
            String xBogusValue = uri.getQueryParameter("X-Bogus");
            String xDynosaurValue = uri.getQueryParameter("X-Dynosaur");
            String xGnarlyValue = uri.getQueryParameter("X-Gnarly");
            JSONObject params = new JSONObject();
            params.put("cursor", containsIgnoreCase(queryNames, "cursor"));
            params.put("secUid", containsIgnoreCase(queryNames, "secUid"));
            params.put("aid", containsIgnoreCase(queryNames, "aid"));
            params.put("msToken", containsIgnoreCase(queryNames, "msToken"));
            params.put("xBogus", containsIgnoreCase(queryNames, "X-Bogus"));
            params.put("xDynosaur", containsIgnoreCase(queryNames, "X-Dynosaur"));
            params.put("xGnarly", containsIgnoreCase(queryNames, "X-Gnarly"));
            params.put("xGorgon", containsIgnoreCase(queryNames, "X-Gorgon"));
            params.put("xArgus", containsIgnoreCase(queryNames, "X-Argus"));
            params.put("xLadon", containsIgnoreCase(queryNames, "X-Ladon"));
            params.put("xBogusStatus", xBogusValue == null ? "missing" :
                    xBogusValue.isEmpty() ? "empty" :
                    "1".equals(xBogusValue) ? "placeholder-1" : "nonempty");
            params.put("xBogusLength", xBogusValue == null ? 0 : xBogusValue.length());
            params.put("xDynosaurLength", xDynosaurValue == null ? 0 : xDynosaurValue.length());
            params.put("xGnarlyLength", xGnarlyValue == null ? 0 : xGnarlyValue.length());
            params.put("odinId", containsIgnoreCase(queryNames, "odinId"));
            params.put("verifyFp", containsIgnoreCase(queryNames, "verifyFp"));
            params.put("deviceId", containsIgnoreCase(queryNames, "device_id"));
            params.put("webIdLastTime", containsIgnoreCase(queryNames, "WebIdLastTime"));
            params.put("browserPlatform", containsIgnoreCase(queryNames, "browser_platform"));
            params.put("region", containsIgnoreCase(queryNames, "region"));

            JSONObject headerFlags = new JSONObject();
            headerFlags.put("cookie", containsIgnoreCase(sortedHeaderNames, "cookie"));
            headerFlags.put("userAgent", containsIgnoreCase(sortedHeaderNames, "user-agent"));
            headerFlags.put("referer", containsIgnoreCase(sortedHeaderNames, "referer"));
            headerFlags.put("origin", containsIgnoreCase(sortedHeaderNames, "origin"));
            headerFlags.put("contentType", containsIgnoreCase(sortedHeaderNames, "content-type"));
            headerFlags.put("accept", containsIgnoreCase(sortedHeaderNames, "accept"));
            headerFlags.put("xBogus", containsIgnoreCase(sortedHeaderNames, "x-bogus"));
            headerFlags.put("xDynosaur", containsIgnoreCase(sortedHeaderNames, "x-dynosaur"));
            headerFlags.put("xGnarly", containsIgnoreCase(sortedHeaderNames, "x-gnarly"));
            headerFlags.put("xGorgon", containsIgnoreCase(sortedHeaderNames, "x-gorgon"));
            headerFlags.put("xArgus", containsIgnoreCase(sortedHeaderNames, "x-argus"));
            headerFlags.put("xKhronos", containsIgnoreCase(sortedHeaderNames, "x-khronos"));
            headerFlags.put("xLadon", containsIgnoreCase(sortedHeaderNames, "x-ladon"));
            headerFlags.put("xSsStub", containsIgnoreCase(sortedHeaderNames, "x-ss-stub"));
            headerFlags.put("xTtToken", containsIgnoreCase(sortedHeaderNames, "x-tt-token"));
            headerFlags.put("xSecSdkCsrfToken", containsIgnoreCase(sortedHeaderNames, "x-secsdk-csrf-token"));

            long capturedAt = System.currentTimeMillis();
            JSONObject trace = new JSONObject();
            trace.put("captured", true);
            trace.put("captureSource", "WebViewClient.shouldInterceptRequest");
            trace.put("capturedAtEpochMs", capturedAt);
            trace.put("host", host);
            trace.put("path", path);
            trace.put("method", request.getMethod());
            trace.put("queryKeys", queryKeys);
            trace.put("headerNames", headerNames);
            trace.put("queryFlags", params);
            trace.put("headerFlags", headerFlags);
            trace.put("queryParamCount", sortedQueryNames.size());
            trace.put("headerCount", sortedHeaderNames.size());
            trace.put("isMainFrame", request.isForMainFrame());
            trace.put("hasGesture", request.hasGesture());
            trace.put("isRedirect", request.isRedirect());

            synchronized (NETWORK_TRACE_LOCK) {
                if (SCAN_REQUEST_ACTIVE) {
                    if (capturedAt >= NETWORK_TRACE_STARTED_AT) {
                        LAST_SCAN_NETWORK_REQUEST = trace;
                    }
                } else {
                    // Requests observed while no app API call is active are the page baseline.
                    // Keep the last one even after a later scan starts.
                    LAST_PAGE_NETWORK_REQUEST = trace;
                }
            }
        } catch (Exception ignored) {
            // Diagnostics must never interfere with a TikTok page request.
        }
    }

    private static boolean containsIgnoreCase(Iterable<String> values, String expected) {
        if (values == null || expected == null) return false;
        for (String value : values) {
            if (value != null && value.equalsIgnoreCase(expected)) return true;
        }
        return false;
    }

    private static JSONObject networkTraceSince(long startedAt) {
        synchronized (NETWORK_TRACE_LOCK) {
            JSONObject scan = LAST_SCAN_NETWORK_REQUEST;
            JSONObject result;
            if (scan == null || scan.optLong("capturedAtEpochMs", 0L) < startedAt) {
                result = missingTrace("No matching scan request was observed by WebViewClient");
            } else {
                result = copyJson(scan);
            }
            try {
                result.put("pageRequest", LAST_PAGE_NETWORK_REQUEST == null
                        ? missingTrace("No page request to /api/repost/item_list/ was observed before or between scans")
                        : copyJson(LAST_PAGE_NETWORK_REQUEST));
            } catch (JSONException ignored) { }
            return result;
        }
    }

    private static void endNetworkTrace(long startedAt) {
        synchronized (NETWORK_TRACE_LOCK) {
            if (NETWORK_TRACE_STARTED_AT == startedAt) SCAN_REQUEST_ACTIVE = false;
        }
    }

    /** Returns separate sanitized page and scan request traces for the diagnostics screen. */
    public static JSONObject getLastNetworkTrace() {
        synchronized (NETWORK_TRACE_LOCK) {
            JSONObject scan = LAST_SCAN_NETWORK_REQUEST;
            JSONObject page = LAST_PAGE_NETWORK_REQUEST;
            JSONObject result = scan != null ? copyJson(scan) :
                    page != null ? copyJson(page) :
                            missingTrace("No TikTok repost endpoint request has been observed in this app session");
            try {
                result.put("scanRequest", scan == null
                        ? missingTrace("No scan request has been observed in this app session")
                        : copyJson(scan));
                result.put("pageRequest", page == null
                        ? missingTrace("No page request to /api/repost/item_list/ has been observed; open the Reposts tab and wait for it to load")
                        : copyJson(page));
            } catch (JSONException ignored) { }
            return result;
        }
    }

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
        long traceStartedAt = beginNetworkTrace();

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
                "var attemptKeys=[];u.searchParams.forEach(function(v,k){if(attemptKeys.indexOf(k)<0)attemptKeys.push(k);});" +
                "var requestAttempt={method:opts.method||'GET',path:u.pathname,queryKeyNames:attemptKeys,headerNames:Object.keys(opts.headers||{}),bodyLength:typeof opts.body==='string'?opts.body.length:0};" +
                "window.fetch(u.toString(),opts).then(async function(r){" +
                "var finalUrl=r.url||u.toString();var q=new URL(finalUrl,window.location.href).searchParams;" +
                "var sdkStorage=false,sdkScript=false,sdkResource=false,fetchSource='';" +
                "try{sdkStorage=!!localStorage.getItem('SLARDARwebmssdk');}catch(e){}" +
                "try{for(var si=0;si<document.scripts.length;si++){if(/mssdk|webmssdk|slardar/i.test(document.scripts[si].src||'')){sdkScript=true;break;}}}catch(e){}" +
                "try{sdkResource=performance.getEntriesByType('resource').some(function(x){return /mssdk|webmssdk|slardar/i.test(x.name||'');});}catch(e){}" +
                "try{fetchSource=Function.prototype.toString.call(window.fetch);}catch(e){}" +
                "var responseUrlFlags={msToken:!!q.get('msToken'),xBogus:!!q.get('X-Bogus'),xGnarly:!!q.get('X-Gnarly'),xDynosaur:!!q.get('X-Dynosaur'),webIdLastTime:!!q.get('WebIdLastTime')," +
                "sdkAcrawler:!!(window.byted_acrawler),sdkFrontier:!!(window.byted_acrawler&&typeof window.byted_acrawler.frontierSign==='function')," +
                "sdkWebmssdkGlobal:!!(window.__sdkN||window.__MSSDK||window.byted_acrawler),sdkWebmssdkStorage:sdkStorage,sdkWebmssdkScript:sdkScript,sdkWebmssdkResource:sdkResource,fetchNative:/\\[native code\\]/.test(fetchSource)};" +
                "var t=await r.text();var hdr={};['content-length','content-type','cache-control','server','x-tt-logid','x-tt-trace-id','x-tt-trace-tag','x-tt-trace-host','tt-ticket-guard-result'].forEach(function(k){var v=r.headers.get(k);if(v)hdr[k]=v;});var final=new URL(r.url||u.toString(),window.location.href);done({status:r.status,statusText:r.statusText||'',ok:!!r.ok,body:t,bodyLength:t.length,contentType:r.headers.get('content-type')||'',headers:hdr,redirected:!!r.redirected,responseType:r.type,bodyUsed:!!r.bodyUsed,finalUrl:final.origin+final.pathname,pageUrl:location.origin+location.pathname,requestParams:{cursor:!!u.searchParams.get('cursor'),secUid:!!u.searchParams.get('secUid'),aid:!!u.searchParams.get('aid'),count:!!u.searchParams.get('count'),msToken:!!u.searchParams.get('msToken'),odinId:!!u.searchParams.get('odinId'),fromPage:!!u.searchParams.get('from_page'),userIsLogin:!!u.searchParams.get('user_is_login'),dataCollectionEnabled:!!u.searchParams.get('data_collection_enabled'),webIdLastTime:!!u.searchParams.get('WebIdLastTime'),verifyFp:!!u.searchParams.get('verifyFp'),deviceId:!!u.searchParams.get('device_id')},localSession:{xmstAvailable:!!localToken,xmstLength:localToken.length,cookieMsTokenAvailable:!!cookieToken,msTokenSource:localToken?'localStorage.xmst':cookieToken?'cookie':'query',ttwidAvailable:!!cookies.ttwid,odinIdAvailable:!!cookies.odin_tt},responseUrlFlags:responseUrlFlags,requestAttempt:requestAttempt});" +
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
            endNetworkTrace(traceStartedAt);
            throw new IOException("Could not dispatch request to TikTok page.");
        }

        try {
            String result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            JSONObject envelope = new JSONObject(result);
            if (envelope.has("error")) {
                throw new IOException(envelope.optString("error", "TikTok browser request failed."));
            }
            envelope.put("networkRequest", networkTraceSince(traceStartedAt));
            return envelope;
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException("TikTok browser request failed.", cause);
        } finally {
            PENDING.remove(id);
            endNetworkTrace(traceStartedAt);
        }
    }
}
