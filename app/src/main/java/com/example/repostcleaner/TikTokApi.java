package com.example.repostcleaner;

import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.SocketTimeoutException;
import java.net.URLEncoder;
import java.util.regex.Pattern;

public final class TikTokApi {
    public static final class ApiException extends Exception {
        public final int httpCode;
        public final boolean safetyStop;
        public final boolean retryable;
        // True when a POST may have reached TikTok but its result was not received.
        // Such requests must never be replayed automatically.
        public final boolean outcomeUnknown;
        public ApiException(String message, int httpCode, boolean safetyStop, boolean retryable) {
            this(message, httpCode, safetyStop, retryable, false);
        }
        public ApiException(String message, int httpCode, boolean safetyStop, boolean retryable, boolean outcomeUnknown) {
            super(message);
            this.httpCode = httpCode;
            this.safetyStop = safetyStop;
            this.retryable = retryable;
            this.outcomeUnknown = outcomeUnknown;
        }
    }

    public static final class Page {
        public final JSONArray items;
        public final String cursor;
        public final boolean hasMore;
        public Page(JSONArray items, String cursor, boolean hasMore) {
            this.items = items; this.cursor = cursor; this.hasMore = hasMore;
        }
    }

    private static final Pattern SESSION = Pattern.compile("(^|;\\s*)(sessionid|sessionid_ss)=");
    private final String secUid;

    public TikTokApi(String secUid) {
        this.secUid = secUid == null ? "" : secUid.trim();
    }

    public boolean hasSession() {
        String cookie = CookieManager.getInstance().getCookie("https://www.tiktok.com/");
        return cookie != null && SESSION.matcher(cookie).find();
    }

    private String cookie() throws ApiException {
        String value = CookieManager.getInstance().getCookie("https://www.tiktok.com/");
        if (value == null || !SESSION.matcher(value).find()) {
            throw new ApiException("Сессия TikTok не найдена. Открой приложение, войди в аккаунт и попробуй снова.", 401, true, false);
        }
        return value;
    }

    private JSONObject request(String endpoint, String method) throws Exception {
        cookie(); // Confirm that the signed-in TikTok session still exists.

        JSONObject envelope;
        try {
            envelope = WebViewRequestBridge.request(endpoint, method,
                    "POST".equals(method) ? "" : null, secUid, 45000L);
        } catch (SocketTimeoutException timeout) {
            boolean ambiguous = "POST".equals(method);
            throw new ApiException(ambiguous
                    ? "TikTok не ответил после запроса снятия. Результат неизвестен; повторно отправлять его автоматически небезопасно."
                    : "TikTok не ответил вовремя. Повторю запрос позже.",
                    -1, ambiguous, !ambiguous, ambiguous);
        } catch (java.util.concurrent.TimeoutException timeout) {
            boolean ambiguous = "POST".equals(method);
            throw new ApiException(ambiguous
                    ? "Истекло ожидание ответа TikTok после запроса снятия. Результат неизвестен; запрос не будет отправлен повторно."
                    : "Страница TikTok не завершила запрос вовремя. Повторю позже.",
                    -1, ambiguous, !ambiguous, ambiguous);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            boolean ambiguous = "POST".equals(method);
            throw new ApiException(ambiguous
                    ? "Ожидание было прервано после отправки запроса снятия. Результат неизвестен; автоматический повтор запрещён."
                    : "Запрос TikTok был прерван. Прогресс сохранён.",
                    -1, ambiguous, !ambiguous, ambiguous);
        } catch (java.io.IOException io) {
            String detail = io.getMessage() == null ? "" : io.getMessage();
            if (detail.contains("does not match the scanned account") ||
                    detail.contains("scanned TikTok account is missing")) {
                throw new ApiException("Открытый аккаунт TikTok не совпадает с аккаунтом исходного сканирования. Очистка приостановлена; переключись на правильный аккаунт.",
                        -1, true, false);
            }
            if (detail.contains("no msToken")) {
                throw new ApiException("В WebView нет токена msToken (localStorage xmst или cookie). Обнови свой профиль TikTok, дождись полной загрузки страницы и повтори сканирование. Никаких действий с репостами не выполнено.",
                        -1, true, false);
            }
            boolean ambiguous = "POST".equals(method);
            throw new ApiException(ambiguous
                    ? "Соединение прервалось после отправки запроса снятия. TikTok мог его принять; повтор запрещён до сверки списка."
                    : "Не удалось выполнить запрос в открытой странице TikTok: " + detail,
                    -1, ambiguous, !ambiguous, ambiguous);
        }

        int status = envelope.optInt("status", -1);
        if (status == 401) throw new ApiException("TikTok завершил сессию. Войди в аккаунт заново.", status, true, false);
        if (status == 403) throw new ApiException("TikTok отклонил запрос (403). Остановил работу для защиты аккаунта.", status, true, false);
        if (status == 429) throw new ApiException("TikTok ограничил частоту запросов (429). Остановил работу; попробуй позже.", status, true, false);
        if (status >= 500) {
            boolean ambiguous = "POST".equals(method);
            throw new ApiException(ambiguous
                    ? "TikTok вернул HTTP " + status + " на запрос снятия. Итог операции неизвестен; автоматический повтор запрещён."
                    : "Сервер TikTok временно недоступен (" + status + "). Повторю запрос.",
                    status, ambiguous, !ambiguous, ambiguous);
        }
        if (status >= 400) throw new ApiException(
                "TikTok вернул HTTP " + status + ". Остановил запросы, чтобы не повторять потенциально неверное действие.",
                status, true, false);
        if (status < 0) throw new ApiException("Не удалось получить HTTP-статус ответа TikTok.", status, false, true);

        // Do not infer request validity from private signature query parameters.
        // The authenticated WebView executes the request and TikTok's HTTP/body
        // response plus the final full-list verification determine the outcome.
        String responseBody = envelope.optString("body", "");
        if (responseBody.length() > 2 * 1024 * 1024) {
            throw new ApiException("Ответ TikTok неожиданно большой. Остановил обработку.", status, true, false);
        }
        JSONObject json;
        String normalizedBody = responseBody == null ? "" : responseBody.trim();
        if (!normalizedBody.isEmpty() && normalizedBody.charAt(0) == '\uFEFF') {
            normalizedBody = normalizedBody.substring(1).trim();
        }
        // Some edge/API gateways prepend the standard anti-XSSI guard before JSON.
        if (normalizedBody.startsWith(")]}',")) {
            int newline = normalizedBody.indexOf('\n');
            if (newline >= 0) normalizedBody = normalizedBody.substring(newline + 1).trim();
        }
        try {
            json = new JSONObject(normalizedBody);
        } catch (Exception parse) {
            String contentType = envelope.optString("contentType", "не указан");
            String diagnosis;
            if (normalizedBody.isEmpty()) {
                diagnosis = "пустое тело ответа";
            } else if (normalizedBody.regionMatches(true, 0, "<!doctype html", 0, 14) ||
                    normalizedBody.regionMatches(true, 0, "<html", 0, 5) ||
                    contentType.toLowerCase().contains("text/html")) {
                diagnosis = "вместо JSON пришла HTML-страница (возможна проверка безопасности, редирект или страница входа)";
            } else {
                diagnosis = "тело ответа не является JSON (Content-Type: " + contentType + ")";
            }
            String extra = "";
            if (normalizedBody.isEmpty()) {
                JSONObject headers = envelope.optJSONObject("headers");
                JSONObject params = envelope.optJSONObject("requestParams");
                extra = " Диагностика: Content-Type=" + envelope.optString("contentType", "не указан") +
                        ", Content-Length=" + (headers == null ? "не указан" : headers.optString("content-length", "не указан")) +
                        ", длина тела=" + envelope.optInt("bodyLength", 0) +
                        ", redirect=" + envelope.optBoolean("redirected", false) +
                        ", responseType=" + envelope.optString("responseType", "не указан") +
                        ", параметры запроса: cursor=" + (params != null && params.optBoolean("cursor")) +
                        ", secUid=" + (params != null && params.optBoolean("secUid")) +
                        ", aid=" + (params != null && params.optBoolean("aid")) +
                        ", msToken=" + (params != null && params.optBoolean("msToken")) +
                        ", verifyFp=" + (params != null && params.optBoolean("verifyFp")) +
                        ", device_id=" + (params != null && params.optBoolean("deviceId"));
                if (headers != null && headers.has("x-tt-logid")) {
                    extra += ", TikTok log ID=" + headers.optString("x-tt-logid");
                }
                if (headers != null) {
                    for (String marker : new String[]{"tt-ticket-guard-result", "x-tt-trace-tag", "x-tt-trace-host"}) {
                        if (headers.has(marker)) extra += ", " + marker + "=" + headers.optString(marker);
                    }
                }

                // Preserve safe request metadata even when the response body is empty or malformed.
                JSONObject attempt = envelope.optJSONObject("requestAttempt");
                if (attempt != null) {
                    extra += ". JS fetch: method=" + attempt.optString("method", "?") +
                            ", path=" + attempt.optString("path", "?") +
                            ", queryKeys=" + attempt.optJSONArray("queryKeyNames") +
                            ", headerNames=" + attempt.optJSONArray("headerNames") +
                            ", bodyLength=" + attempt.optInt("bodyLength", 0);
                }

                JSONObject network = envelope.optJSONObject("networkRequest");
                if (network == null) {
                    network = WebViewRequestBridge.getLastNetworkTrace();
                }
                if (network != null && network.optBoolean("captured")) {
                    JSONObject queryFlags = network.optJSONObject("queryFlags");
                    JSONObject headerFlags = network.optJSONObject("headerFlags");
                    extra += ". Фактический сетевой запрос WebView: method=" +
                            network.optString("method", "?") +
                            ", host=" + network.optString("host", "?") +
                            ", path=" + network.optString("path", "?") +
                            ", queryKeys=" + network.optJSONArray("queryKeys") +
                            ", headerNames=" + network.optJSONArray("headerNames") +
                            ", подписи присутствуют(B/D/G)=" +
                            (queryFlags != null && queryFlags.optBoolean("xBogus")) + "/" +
                            (queryFlags != null && queryFlags.optBoolean("xDynosaur")) + "/" +
                            (queryFlags != null && queryFlags.optBoolean("xGnarly")) +
                            ", X-Bogus quality=" + (queryFlags == null ? "unknown" :
                                    queryFlags.optString("xBogusStatus", "unknown")) +
                            ", signature lengths(B/D/G)=" +
                            (queryFlags == null ? 0 : queryFlags.optInt("xBogusLength", 0)) + "/" +
                            (queryFlags == null ? 0 : queryFlags.optInt("xDynosaurLength", 0)) + "/" +
                            (queryFlags == null ? 0 : queryFlags.optInt("xGnarlyLength", 0)) +
                            ", odinId=" + (queryFlags != null && queryFlags.optBoolean("odinId")) +
                            ", device_id=" + (queryFlags != null && queryFlags.optBoolean("deviceId")) +
                            ", verifyFp=" + (queryFlags != null && queryFlags.optBoolean("verifyFp")) +
                            ", WebIdLastTime=" + (queryFlags != null && queryFlags.optBoolean("webIdLastTime")) +
                            ", browser_platform=" + (queryFlags != null && queryFlags.optBoolean("browserPlatform")) +
                            ", region=" + (queryFlags != null && queryFlags.optBoolean("region")) +
                            ", header signatures(B/D/G)=" +
                            (headerFlags != null && headerFlags.optBoolean("xBogus")) + "/" +
                            (headerFlags != null && headerFlags.optBoolean("xDynosaur")) + "/" +
                            (headerFlags != null && headerFlags.optBoolean("xGnarly")) +
                            ", redirect=" + network.optBoolean("isRedirect") +
                            ", timestamp=" + network.optLong("capturedAtEpochMs", 0L);
                } else {
                    extra += ". Фактический сетевой запрос WebView не наблюдался: " +
                            (network == null ? "нет данных" : network.optString("reason", "причина не указана"));
                }
            }
            throw new ApiException("TikTok вернул неожиданный формат ответа: HTTP " + status +
                    " (" + envelope.optString("statusText", "") + "), " + diagnosis + "." + extra +
                    " Сканирование остановлено без удаления. " +
                    "Открой свой профиль TikTok во встроенной вкладке Repost Cleaner и повтори сканирование позже.",
                    status, true, false);
        }

        if ("POST".equals(method) && !json.has("status_code") && !json.has("statusCode")) {
            throw new ApiException("TikTok не подтвердил снятие репоста. Остановил очередь, чтобы не повторять действие вслепую.", status, true, false);
        }
        int code = json.optInt("status_code", json.optInt("statusCode", 0));
        if (code != 0) {
            String message = json.optString("status_msg",
                    json.optString("statusMsg", json.optString("message", "TikTok отклонил запрос (код " + code + ").")));
            String lower = message.toLowerCase();
            boolean safety = lower.contains("captcha") || lower.contains("verify") ||
                    lower.contains("risk") || lower.contains("too many") ||
                    lower.contains("rate") || lower.contains("temporarily") || lower.contains("restricted") || lower.contains("огранич") ||
                    lower.contains("провер") || lower.contains("част");
            throw new ApiException("TikTok: " + message + " (код " + code + ").", status, safety, false);
        }
        JSONObject diagnostic = new JSONObject();
        JSONObject requestParams = envelope.optJSONObject("requestParams");
        JSONObject responseUrlFlags = envelope.optJSONObject("responseUrlFlags");
        JSONObject requestAttempt = envelope.optJSONObject("requestAttempt");
        JSONObject networkRequest = envelope.optJSONObject("networkRequest");
        JSONObject localSession = envelope.optJSONObject("localSession");
        JSONObject responseHeaders = envelope.optJSONObject("headers");
        if (requestParams != null) diagnostic.put("requestParams", requestParams);
        if (responseUrlFlags != null) diagnostic.put("responseUrlFlags", responseUrlFlags);
        if (requestAttempt != null) diagnostic.put("requestAttempt", requestAttempt);
        if (networkRequest != null) diagnostic.put("networkRequest", networkRequest);
        if (localSession != null) diagnostic.put("localSession", localSession);
        if (responseHeaders != null) diagnostic.put("headers", responseHeaders);
        diagnostic.put("bodyLength", envelope.optInt("bodyLength", responseBody.length()));
        diagnostic.put("contentType", envelope.optString("contentType", "не указан"));
        json.put("__repostCleanerDiagnostics", diagnostic);
        return json;
    }

    public Page listPage(String cursor, int count) throws Exception {
        if (cursor == null || cursor.isEmpty() || count < 1 || count > 100) {
            throw new ApiException("Некорректные параметры страницы репостов. Сканирование остановлено.", -1, true, false);
        }

        // Keep the request aligned with TikTok's current first-party web parameters.
        // Synthesizing desktop/device flags for an Android WebView can produce HTTP 200
        // responses without the itemList payload.
        // Match the request context used by TikTok's own repost page. These are
        // ordinary endpoint parameters; signature fields (msToken/X-Gnarly/etc.)
        // are deliberately left to the authenticated page's native request layer.
        String query = "aid=1988&count=" + count +
                "&coverFormat=0&cursor=" + URLEncoder.encode(cursor, "UTF-8") +
                "&data_collection_enabled=true&from_page=user" +
                "&needPinnedItemIds=true&post_item_list_request_type=0" +
                "&user_is_login=true&secUid=" + URLEncoder.encode(secUid, "UTF-8") +
                "&WebIdLastTime=" + System.currentTimeMillis();
        JSONObject response = request("https://www.tiktok.com/api/repost/item_list/?" + query,
                "GET");

        JSONObject payload = response;
        JSONObject nested = response.optJSONObject("data");
        if (nested != null) payload = nested;

        JSONArray raw = firstArray(payload, "itemList", "item_list", "aweme_list",
                "awemeList", "items", "repostList", "repost_list");
        if (raw == null && payload != response) {
            raw = firstArray(response, "itemList", "item_list", "aweme_list",
                    "awemeList", "items", "repostList", "repost_list");
            if (raw != null) payload = response;
        }
        if (raw == null) {
            StringBuilder keys = new StringBuilder();
            java.util.Iterator<String> iterator = response.keys();
            while (iterator.hasNext()) {
                if (keys.length() > 0) keys.append(", ");
                keys.append(iterator.next());
            }
            int code = response.optInt("status_code", response.optInt("statusCode", 0));
            String detail = response.optString("status_msg",
                    response.optString("statusMsg", response.optString("message", "")));
            JSONObject diagnostic = response.optJSONObject("__repostCleanerDiagnostics");
            JSONObject requestParams = diagnostic == null ? null : diagnostic.optJSONObject("requestParams");
            JSONObject responseUrlFlags = diagnostic == null ? null : diagnostic.optJSONObject("responseUrlFlags");
            JSONObject requestAttempt = diagnostic == null ? null : diagnostic.optJSONObject("requestAttempt");
            JSONObject networkRequest = diagnostic == null ? null : diagnostic.optJSONObject("networkRequest");
            JSONObject localSession = diagnostic == null ? null : diagnostic.optJSONObject("localSession");
            JSONObject headers = diagnostic == null ? null : diagnostic.optJSONObject("headers");
            String requestShape = requestParams == null ? "параметры запроса не зарегистрированы" :
                    "secUid=" + requestParams.optBoolean("secUid") +
                    ", cursor=" + requestParams.optBoolean("cursor") +
                    ", aid=" + requestParams.optBoolean("aid") +
                    ", msToken=" + requestParams.optBoolean("msToken") +
                    ", odinId=" + requestParams.optBoolean("odinId") +
                    ", from_page=" + requestParams.optBoolean("fromPage") +
                    ", user_is_login=" + requestParams.optBoolean("userIsLogin") +
                    ", data_collection_enabled=" + requestParams.optBoolean("dataCollectionEnabled") +
                    ", WebIdLastTime=" + requestParams.optBoolean("webIdLastTime");
            String sessionShape = localSession == null ? "данные локальной сессии не зарегистрированы" :
                    "xmst=" + localSession.optBoolean("xmstAvailable") +
                    " (длина " + localSession.optInt("xmstLength", 0) + ")" +
                    ", cookie msToken=" + localSession.optBoolean("cookieMsTokenAvailable") +
                    ", источник msToken=" + localSession.optString("msTokenSource", "неизвестен") +
                    ", ttwid=" + localSession.optBoolean("ttwidAvailable") +
                    ", odin_tt=" + localSession.optBoolean("odinIdAvailable");
            String responseUrlShape = responseUrlFlags == null ? "URL ответа не зарегистрирован" :
                    "msToken=" + responseUrlFlags.optBoolean("msToken") +
                    ", X-Bogus=" + responseUrlFlags.optBoolean("xBogus") +
                    ", X-Dynosaur=" + responseUrlFlags.optBoolean("xDynosaur") +
                    ", X-Gnarly=" + responseUrlFlags.optBoolean("xGnarly") +
                    ", SDK global=" + responseUrlFlags.optBoolean("sdkWebmssdkGlobal") +
                    ", SDK storage=" + responseUrlFlags.optBoolean("sdkWebmssdkStorage") +
                    ", SDK script=" + responseUrlFlags.optBoolean("sdkWebmssdkScript") +
                    ", SDK resource=" + responseUrlFlags.optBoolean("sdkWebmssdkResource") +
                    ", fetch native=" + responseUrlFlags.optBoolean("fetchNative") +
                    " (это URL из Response, не доказательство состава сетевого запроса)";
            String attemptShape = requestAttempt == null ? "JS fetch параметры не зарегистрированы" :
                    "method=" + requestAttempt.optString("method", "?") +
                    ", path=" + requestAttempt.optString("path", "?") +
                    ", queryKeys=" + requestAttempt.optJSONArray("queryKeyNames") +
                    ", headers=" + requestAttempt.optJSONArray("headerNames") +
                    ", bodyLength=" + requestAttempt.optInt("bodyLength", 0);
            String networkShape;
            if (networkRequest == null || !networkRequest.optBoolean("captured")) {
                networkShape = "фактический сетевой запрос WebView не перехвачен (" +
                        (networkRequest == null ? "нет данных" : networkRequest.optString("reason", "причина не указана")) + ")";
            } else {
                JSONObject queryFlags = networkRequest.optJSONObject("queryFlags");
                JSONObject headerFlags = networkRequest.optJSONObject("headerFlags");
                networkShape = "method=" + networkRequest.optString("method", "?") +
                        ", host=" + networkRequest.optString("host", "?") +
                        ", path=" + networkRequest.optString("path", "?") +
                        ", queryKeys=" + networkRequest.optJSONArray("queryKeys") +
                        ", headers=" + networkRequest.optJSONArray("headerNames") +
                        ", querySignatures(X-Bogus/Dynosaur/Gnarly)=" +
                        (queryFlags != null && queryFlags.optBoolean("xBogus")) + "/" +
                        (queryFlags != null && queryFlags.optBoolean("xDynosaur")) + "/" +
                        (queryFlags != null && queryFlags.optBoolean("xGnarly")) +
                        ", X-Bogus quality=" + (queryFlags == null ? "unknown" :
                                queryFlags.optString("xBogusStatus", "unknown")) +
                        ", signature lengths B/D/G=" +
                        (queryFlags == null ? 0 : queryFlags.optInt("xBogusLength", 0)) + "/" +
                        (queryFlags == null ? 0 : queryFlags.optInt("xDynosaurLength", 0)) + "/" +
                        (queryFlags == null ? 0 : queryFlags.optInt("xGnarlyLength", 0)) +
                        ", context odinId/device_id/verifyFp/browser_platform/region=" +
                        (queryFlags != null && queryFlags.optBoolean("odinId")) + "/" +
                        (queryFlags != null && queryFlags.optBoolean("deviceId")) + "/" +
                        (queryFlags != null && queryFlags.optBoolean("verifyFp")) + "/" +
                        (queryFlags != null && queryFlags.optBoolean("browserPlatform")) + "/" +
                        (queryFlags != null && queryFlags.optBoolean("region")) +
                        ", headerSignatures(X-Bogus/Dynosaur/Gnarly)=" +
                        (headerFlags != null && headerFlags.optBoolean("xBogus")) + "/" +
                        (headerFlags != null && headerFlags.optBoolean("xDynosaur")) + "/" +
                        (headerFlags != null && headerFlags.optBoolean("xGnarly")) +
                        ", redirect=" + networkRequest.optBoolean("isRedirect") +
                        ", frame=" + networkRequest.optBoolean("isMainFrame");
            }
            JSONObject previousRequest = networkRequest == null ? null :
                    networkRequest.optJSONObject("previousRequest");
            String previousNetworkShape;
            if (previousRequest == null || !previousRequest.optBoolean("captured")) {
                previousNetworkShape = "предыдущий наблюдавшийся запрос: не найден (" +
                        (previousRequest == null ? "нет данных" :
                                previousRequest.optString("reason", "причина не указана")) + ")";
            } else {
                JSONObject previousFlags = previousRequest.optJSONObject("queryFlags");
                previousNetworkShape = "предыдущий запрос перед текущим вызовом=" +
                        previousRequest.optString("method", "?") + " " +
                        previousRequest.optString("host", "?") +
                        previousRequest.optString("path", "?") +
                        ", X-Bogus quality=" + (previousFlags == null ? "unknown" :
                                previousFlags.optString("xBogusStatus", "unknown")) +
                        ", signature lengths B/D/G=" +
                        (previousFlags == null ? 0 : previousFlags.optInt("xBogusLength", 0)) + "/" +
                        (previousFlags == null ? 0 : previousFlags.optInt("xDynosaurLength", 0)) + "/" +
                        (previousFlags == null ? 0 : previousFlags.optInt("xGnarlyLength", 0)) +
                        ", queryKeys=" + previousRequest.optJSONArray("queryKeys") +
                        ", capturedAt=" + previousRequest.optLong("capturedAtEpochMs", 0L);
            }
            String signatureWarning = "";
            if (networkRequest != null) {
                JSONObject currentFlags = networkRequest.optJSONObject("queryFlags");
                if (currentFlags != null &&
                        "placeholder-1".equals(currentFlags.optString("xBogusStatus"))) {
                    signatureWarning = " В текущем сетевом запросе X-Bogus распознан как односимвольная заглушка 1; " +
                            "это не подтверждает корректную подпись. Приложение не генерирует и не подменяет подписи TikTok.";
                }
            }
            String responseShape = "status_code=" + code +
                    ", hasMore=" + response.opt("hasMore") +
                    ", cursor=" + response.opt("cursor") +
                    ", bodyLength=" + (diagnostic == null ? 0 : diagnostic.optInt("bodyLength", 0)) +
                    ", Content-Type=" + (diagnostic == null ? "не указан" : diagnostic.optString("contentType", "не указан")) +
                    ", status_msg=" + (detail.isEmpty() ? "пусто" : detail);
            String logId = headers == null ? "" : headers.optString("x-tt-logid", "");
            throw new ApiException(
                    "TikTok вернул HTTP 200, но не прислал массив репостов (itemList/aweme_list). " +
                    responseShape + ". Параметры запроса из JS: " + requestShape +
                    ". Попытка fetch: " + attemptShape +
                    ". Фактический запрос WebView: " + networkShape +
                    ". " + previousNetworkShape + "." + signatureWarning +
                    ". Локальная сессия: " + sessionShape +
                    ". Диагностика SDK/Response.url: " + responseUrlShape +
                    (logId.isEmpty() ? "" : ". TikTok log ID: " + logId) +
                    ". Поля ответа: " + keys +
                    ". Это не считается пустым списком: сканирование остановлено, удаление запрещено.",
                    200, true, false);
        }

        // Every returned row must have a stable video ID. Skipping malformed rows
        // could make the later verification falsely classify an existing repost as removed.
        JSONArray normalized = new JSONArray();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject item = raw.optJSONObject(i);
            if (item == null) {
                throw new ApiException("TikTok вернул повреждённую запись в списке репостов. Очистка остановлена без пропуска элемента.",
                        200, true, false);
            }
            String id = item.optString("id", item.optString("aweme_id", item.optString("item_id", "")));
            if (id == null || id.trim().isEmpty() || "null".equalsIgnoreCase(id)) {
                throw new ApiException("У одной из записей TikTok отсутствует ID видео. Нельзя безопасно проверить полноту списка.",
                        200, true, false);
            }

            JSONObject author = item.optJSONObject("author");
            if (author == null) author = item.optJSONObject("authorInfo");
            String creator = author == null ? "" :
                    author.optString("uniqueId", author.optString("unique_id", ""));
            if (creator == null || creator.trim().isEmpty()) creator = "неизвестно";

            JSONObject safe = new JSONObject();
            safe.put("id", id);
            safe.put("creator", creator);
            safe.put("description", item.optString("desc", item.optString("description", "")));
            safe.put("url", creator.equals("неизвестно") ? "" :
                    "https://www.tiktok.com/@" + creator + "/video/" + id);
            normalized.put(safe);
        }

        Object hasMoreValue = payload.has("hasMore") ? payload.opt("hasMore") :
                (payload.has("has_more") ? payload.opt("has_more") :
                (payload.has("has_more_items") ? payload.opt("has_more_items") :
                (response.has("hasMore") ? response.opt("hasMore") :
                (response.has("has_more") ? response.opt("has_more") : response.opt("has_more_items")))));
        Boolean parsedHasMore = parseBooleanFlag(hasMoreValue);
        if (parsedHasMore == null) {
            throw new ApiException("TikTok не сообщил корректный признак следующей страницы (hasMore). Полноту списка подтвердить нельзя — удаление запрещено.",
                    200, true, false);
        }
        boolean hasMore = parsedHasMore;

        Object cursorValue = payload.has("cursor") ? payload.opt("cursor") : response.opt("cursor");
        String next = cursorValue == null || cursorValue == JSONObject.NULL ? cursor :
                String.valueOf(cursorValue);
        if (hasMore && (cursorValue == null || cursorValue == JSONObject.NULL ||
                next.isEmpty() || next.equals(cursor))) {
            throw new ApiException("TikTok сообщил о следующей странице, но не выдал новый курсор. Сканирование остановлено.",
                    200, true, false);
        }
        return new Page(normalized, next, hasMore);
    }

    private static JSONArray firstArray(JSONObject object, String... names) {
        if (object == null) return null;
        for (String name : names) {
            JSONArray value = object.optJSONArray(name);
            if (value != null) return value;
        }
        return null;
    }

    private static Boolean parseBooleanFlag(Object value) {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) {
            int number = ((Number) value).intValue();
            if (number == 0) return false;
            if (number == 1) return true;
            return null;
        }
        if (value instanceof String) {
            String text = ((String) value).trim();
            if ("true".equalsIgnoreCase(text) || "1".equals(text)) return true;
            if ("false".equalsIgnoreCase(text) || "0".equals(text)) return false;
        }
        return null;
    }

    public void removeRepost(String videoId) throws Exception {
        String query = "aid=1988&item_id=" + URLEncoder.encode(videoId, "UTF-8");
        request("https://www.tiktok.com/tiktok/v1/upvote/delete?" + query,
                "POST");
    }
}
