package com.example.repostcleaner;

import android.content.Context;
import android.webkit.CookieManager;
import android.webkit.WebSettings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

public final class TikTokApi {
    public static final class ApiException extends Exception {
        public final int httpCode;
        public final boolean safetyStop;
        public final boolean retryable;
        public ApiException(String message, int httpCode, boolean safetyStop, boolean retryable) {
            super(message);
            this.httpCode = httpCode;
            this.safetyStop = safetyStop;
            this.retryable = retryable;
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
    private final Context context;
    private final String secUid;
    private final String userAgent;
    private final String profileReferer;

    public TikTokApi(Context context, String secUid, String account) {
        this.context = context.getApplicationContext();
        this.secUid = secUid;
        this.userAgent = WebSettings.getDefaultUserAgent(this.context);
        String safeAccount = account == null ? "" : account.trim().replaceAll("[^A-Za-z0-9._]", "");
        this.profileReferer = safeAccount.isEmpty() ? "https://www.tiktok.com/" : "https://www.tiktok.com/@" + safeAccount;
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

    private JSONObject request(String endpoint, String method, String referer) throws Exception {
        cookie(); // Confirm that the signed-in TikTok session still exists.

        JSONObject envelope;
        try {
            envelope = WebViewRequestBridge.request(endpoint, method,
                    "POST".equals(method) ? "" : null, 45000L);
        } catch (SocketTimeoutException timeout) {
            throw new ApiException("TikTok не ответил вовремя. Повторю запрос позже.", -1, false, true);
        } catch (java.util.concurrent.TimeoutException timeout) {
            throw new ApiException("Страница TikTok не завершила запрос вовремя. Повторю позже.", -1, false, true);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ApiException("Запрос TikTok был прерван. Прогресс сохранён.", -1, false, true);
        } catch (java.io.IOException io) {
            throw new ApiException("Не удалось выполнить запрос в открытой странице TikTok: " +
                    io.getMessage(), -1, false, true);
        }

        int status = envelope.optInt("status", -1);
        if (status == 401) throw new ApiException("TikTok завершил сессию. Войди в аккаунт заново.", status, true, false);
        if (status == 403) throw new ApiException("TikTok отклонил запрос (403). Остановил работу для защиты аккаунта.", status, true, false);
        if (status == 429) throw new ApiException("TikTok ограничил частоту запросов (429). Остановил работу; попробуй позже.", status, true, false);
        if (status >= 500) throw new ApiException("Сервер TikTok временно недоступен (" + status + "). Повторю запрос.", status, false, true);
        if (status >= 400) throw new ApiException("TikTok вернул HTTP " + status + ".", status, false, false);
        if (status < 0) throw new ApiException("Не удалось получить HTTP-статус ответа TikTok.", status, false, true);

        JSONObject requestSigning = envelope.optJSONObject("signed");
        if (requestSigning == null ||
                !requestSigning.optBoolean("xGnarly", false) ||
                !requestSigning.optBoolean("xDynosaur", false) ||
                !requestSigning.optBoolean("msToken", false)) {
            String state = requestSigning == null ? "SDK-подпись не обнаружена" :
                    "msToken=" + requestSigning.optBoolean("msToken", false) +
                    ", X-Gnarly=" + requestSigning.optBoolean("xGnarly", false) +
                    ", X-Dynosaur=" + requestSigning.optBoolean("xDynosaur", false) +
                    ", X-Bogus=" + requestSigning.optBoolean("xBogus", false);
            throw new ApiException("TikTok не сформировал полную браузерную подпись для запроса (" +
                    state + "). Действие остановлено без удаления.",
                    status, true, false);
        }
        String responseBody = envelope.optString("body", "");
        if (responseBody.length() > 2 * 1024 * 1024) {
            throw new ApiException("Ответ TikTok неожиданно большой. Остановил обработку.", status, true, false);
        }
        JSONObject json;
        try { json = new JSONObject(responseBody); }
        catch (Exception parse) {
            throw new ApiException("TikTok вернул неожиданный ответ. Проверь вход в аккаунт.", status, true, false);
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
        return json;
    }

    public Page listPage(String cursor, int count) throws Exception {
        if (cursor == null || cursor.isEmpty() || count < 1 || count > 100) {
            throw new ApiException("Некорректные параметры страницы репостов. Сканирование остановлено.", -1, true, false);
        }

        String query = "aid=1988&count=" + count +
                "&coverFormat=0&cursor=" + URLEncoder.encode(cursor, "UTF-8") +
                "&from_page=user&needPinnedItemIds=true&post_item_list_request_type=0" +
                "&user_is_login=true&secUid=" + URLEncoder.encode(secUid, "UTF-8");
        JSONObject response = request("https://www.tiktok.com/api/repost/item_list/?" + query,
                "GET", "https://www.tiktok.com/");

        JSONObject payload = response;
        JSONObject nested = response.optJSONObject("data");
        if (nested != null) payload = nested;

        JSONArray raw = payload.optJSONArray("itemList");
        if (raw == null) raw = payload.optJSONArray("item_list");
        if (raw == null) raw = payload.optJSONArray("aweme_list");
        if (raw == null && payload != response) {
            raw = response.optJSONArray("itemList");
            if (raw == null) raw = response.optJSONArray("item_list");
            if (raw == null) raw = response.optJSONArray("aweme_list");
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
            throw new ApiException(
                    "TikTok вернул другой формат списка (HTTP 200, код " + code + "). " +
                    (detail.isEmpty() ? "Поля ответа: " + keys : detail) +
                    ". Ничего не удалено: полноту списка подтвердить нельзя.",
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
                (response.has("hasMore") ? response.opt("hasMore") : response.opt("has_more")));
        if (!(hasMoreValue instanceof Boolean) &&
                !(hasMoreValue instanceof String &&
                        ("true".equalsIgnoreCase((String) hasMoreValue) ||
                         "false".equalsIgnoreCase((String) hasMoreValue)))) {
            throw new ApiException("TikTok не сообщил, есть ли следующая страница (hasMore). Полноту списка подтвердить нельзя — удаление запрещено.",
                    200, true, false);
        }
        boolean hasMore = hasMoreValue instanceof Boolean ?
                (Boolean) hasMoreValue : Boolean.parseBoolean((String) hasMoreValue);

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

    public void removeRepost(String videoId) throws Exception {
        String query = "aid=1988&item_id=" + URLEncoder.encode(videoId, "UTF-8");
        request("https://www.tiktok.com/tiktok/v1/upvote/delete?" + query,
                "POST", "https://www.tiktok.com/");
    }
}
