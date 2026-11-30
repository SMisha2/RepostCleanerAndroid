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
        String sessionCookie = cookie();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(25000);
            connection.setReadTimeout(45000);
            connection.setInstanceFollowRedirects(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json, text/plain, */*");
            connection.setRequestProperty("Accept-Language", "en-US,en;q=0.8");
            connection.setRequestProperty("Origin", "https://www.tiktok.com");
            connection.setRequestProperty("Referer", referer == null || "https://www.tiktok.com/".equals(referer) ? profileReferer : referer);
            connection.setRequestProperty("User-Agent", userAgent);
            connection.setRequestProperty("Cookie", sessionCookie);
            connection.setRequestProperty("Sec-Fetch-Dest", "empty");
            connection.setRequestProperty("Sec-Fetch-Mode", "cors");
            connection.setRequestProperty("Sec-Fetch-Site", "same-origin");

            if ("POST".equals(method)) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                connection.setFixedLengthStreamingMode(0);
                try (OutputStream ignored = connection.getOutputStream()) { }
            }

            int status = connection.getResponseCode();
            if (status == 401) throw new ApiException("TikTok завершил сессию. Войди в аккаунт заново.", status, true, false);
            if (status == 403) throw new ApiException("TikTok отклонил запрос (403). Остановил работу для защиты аккаунта.", status, true, false);
            if (status == 429) throw new ApiException("TikTok ограничил частоту запросов (429). Остановил работу; попробуй позже.", status, true, false);
            if (status >= 500) throw new ApiException("Сервер TikTok временно недоступен (" + status + "). Повторю запрос.", status, false, true);
            if (status >= 400) throw new ApiException("TikTok вернул HTTP " + status + ".", status, false, false);

            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                int total = 0;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > 2 * 1024 * 1024) throw new ApiException("Ответ TikTok неожиданно большой. Остановил обработку.", status, true, false);
                    output.write(buffer, 0, read);
                }
                String body = output.toString(StandardCharsets.UTF_8.name());
                JSONObject json;
                try { json = new JSONObject(body); }
                catch (Exception parse) { throw new ApiException("TikTok вернул неожиданный ответ. Проверь вход в аккаунт.", status, true, false); }

                if ("POST".equals(method) && !json.has("status_code")) {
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
        } catch (SocketTimeoutException timeout) {
            throw new ApiException("Сеть отвечает слишком медленно. Повторю запрос позже.", -1, false, true);
        } catch (java.io.IOException io) {
            throw new ApiException("Нет устойчивого соединения. Сохраню прогресс и повторю запрос.", -1, false, true);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    public Page listPage(String cursor, int count) throws Exception {
        String query = "aid=1988&count=" + count +
                "&coverFormat=2&cursor=" + URLEncoder.encode(cursor, "UTF-8") +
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
                    ". Ничего не удалено; проверь TikTok на наличие проверки безопасности и попробуй позже.",
                    200, true, false);
        }

        JSONArray normalized = new JSONArray();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject item = raw.optJSONObject(i);
            if (item == null) continue;
            String id = item.optString("id", item.optString("aweme_id", ""));
            JSONObject author = item.optJSONObject("author");
            if (author == null) author = item.optJSONObject("authorInfo");
            String creator = author == null ? "" : author.optString("uniqueId", author.optString("unique_id", ""));
            if (id.isEmpty() || creator.isEmpty()) continue;
            JSONObject safe = new JSONObject();
            safe.put("id", id);
            safe.put("creator", creator);
            safe.put("description", item.optString("desc", item.optString("description", "")));
            safe.put("url", "https://www.tiktok.com/@" + creator + "/video/" + id);
            normalized.put(safe);
        }

        String next = payload.has("cursor") ? String.valueOf(payload.opt("cursor")) : cursor;
        boolean hasMore;
        if (payload.has("hasMore")) {
            hasMore = payload.optBoolean("hasMore", false);
        } else if (payload.has("has_more")) {
            hasMore = payload.optBoolean("has_more", false);
        } else {
            // Some TikTok responses omit the pagination flag. Only continue when
            // the returned page is full and the opaque cursor actually advanced.
            hasMore = raw.length() >= count && !next.equals(cursor);
        }
        return new Page(normalized, next, hasMore);
    }

    public void removeRepost(String videoId) throws Exception {
        String query = "aid=1988&item_id=" + URLEncoder.encode(videoId, "UTF-8");
        request("https://www.tiktok.com/tiktok/v1/upvote/delete?" + query,
                "POST", "https://www.tiktok.com/");
    }
}
