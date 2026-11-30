package com.example.repostcleaner;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONObject;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

public class CleanupService extends Service {
    public static final String ACTION_SCAN = "com.example.repostcleaner.SCAN";
    public static final String ACTION_DELETE = "com.example.repostcleaner.DELETE";
    public static final String ACTION_PAUSE = "com.example.repostcleaner.PAUSE";
    public static final String ACTION_RESUME = "com.example.repostcleaner.RESUME";
    public static final String ACTION_STOP = "com.example.repostcleaner.STOP";
    public static final String EXTRA_SEC_UID = "sec_uid";

    private static final String CHANNEL = "cleanup";
    private static final int NOTIFICATION_ID = 4207;
    private static final Random RANDOM = new Random();

    private TaskStore store;
    private Thread worker;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean destroyed = false;

    @Override public void onCreate() {
        super.onCreate();
        store = new TaskStore(getApplicationContext());
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : intent.getAction();

        if (ACTION_PAUSE.equals(action)) {
            store.pause("Пауза. Очередь сохранена на телефоне.");
            // Do not drop the CPU lock while an in-flight request is still resolving.
            // The worker releases it as soon as it reaches a safe pause boundary.
            if (worker == null || !worker.isAlive()) releaseWakeLock();
            updateNotification();
            return START_STICKY;
        }
        if (ACTION_RESUME.equals(action)) {
            String mode = store.resume();
            if ("scanning".equals(mode) || "deleting".equals(mode)) {
                enterForeground();
                startWorker();
            }
            return START_STICKY;
        }
        if (ACTION_STOP.equals(action)) {
            String beforeStop = store.get("mode", "deleting");
            if ("scanning".equals(beforeStop) || "deleting".equals(beforeStop) || "paused".equals(beforeStop)) {
                if ("paused".equals(beforeStop)) beforeStop = store.get("paused_from", "deleting");
                store.set("paused_from", beforeStop);
            }
            store.set("mode", "stopped");
            store.set("message", "Остановлено. Прогресс сохранён.");
            updateNotification();
            startWorker();
            return START_STICKY;
        }
        if (ACTION_SCAN.equals(action)) {
            String currentMode = store.get("mode", "idle");
            if ("scanning".equals(currentMode) || "deleting".equals(currentMode)) {
                store.set("message", "Задача уже выполняется. Дождись её завершения или поставь на паузу.");
                updateNotification();
                return START_NOT_STICKY;
            }
            String secUid = intent.getStringExtra(EXTRA_SEC_UID);
            if (secUid == null || secUid.trim().isEmpty()) {
                store.set("message", "Не удалось определить аккаунт TikTok. Войди и попробуй снова.");
                stopSelf();
                return START_NOT_STICKY;
            }
            store.beginScan(secUid);
            enterForeground();
            startWorker();
            return START_STICKY;
        }
        if (ACTION_DELETE.equals(action)) {
            if (!"scanned".equals(store.get("mode", "idle")) || store.getCount(null) == 0) {
                store.set("message", "Сначала заверши полное сканирование репостов. Очередь не запущена.");
                updateNotification();
                return START_NOT_STICKY;
            }
            store.resetInterrupted();
            store.set("mode", "deleting");
            store.set("message", "Удаление запущено. Можно свернуть приложение.");
            enterForeground();
            startWorker();
            return START_STICKY;
        }

        String mode = store.get("mode", "idle");
        if ("scanning".equals(mode) || "deleting".equals(mode)) {
            enterForeground();
            startWorker();
            return START_STICKY;
        }
        return START_NOT_STICKY;
    }

    private void startWorker() {
        synchronized (this) {
            if (destroyed || (worker != null && worker.isAlive())) return;
            worker = new Thread(this::runTask, "repost-cleanup-worker");
            worker.start();
        }
    }

    private void runTask() {
        try {
            String mode = store.get("mode", "idle");
            if ("scanning".equals(mode)) runScan();
            else if ("deleting".equals(mode)) runDelete();
            else if ("stopped".equals(mode)) finishService();
            else if ("paused".equals(mode)) updateNotification();
        } catch (InterruptedException stoppedOrPaused) {
            // Pause/stop are persisted in SQLite; the queue can be resumed later.
            if ("stopped".equals(store.get("mode", ""))) finishService();
            else updateNotification();
        } catch (TikTokApi.ApiException error) {
            String currentMode = store.get("mode", "");
            if ("stopped".equals(currentMode)) {
                finishService();
            } else if ("paused".equals(currentMode)) {
                updateNotification();
            } else if (error.safetyStop) {
                store.pause(error.getMessage());
                releaseWakeLock();
                updateNotification();
            } else {
                store.set("mode", "error");
                store.set("message", error.getMessage());
                updateNotification();
                finishService();
            }
        } catch (Exception error) {
            String currentMode = store.get("mode", "");
            if ("stopped".equals(currentMode)) {
                finishService();
            } else if ("paused".equals(currentMode)) {
                updateNotification();
            } else {
                store.set("mode", "error");
                store.set("message", "Ошибка: " + safeMessage(error));
                updateNotification();
                finishService();
            }
        } finally {
            synchronized (this) { worker = null; }
            String mode = store.get("mode", "idle");
            if ("paused".equals(mode)) releaseWakeLock();
            if (!destroyed && ("scanning".equals(mode) || "deleting".equals(mode))) startWorker();
        }
    }

    private TikTokApi api() {
        String secUid = store.get("scan_sec_uid", "");
        if (secUid.isEmpty()) throw new IllegalStateException("Нет идентификатора аккаунта. Войди в TikTok заново.");
        return new TikTokApi(secUid);
    }

    private void runScan() throws Exception {
        TikTokApi api = api();
        if (!api.hasSession()) throw new TikTokApi.ApiException("Сессия TikTok не найдена. Открой приложение и войди заново.", 401, true, false);

        String cursor = store.get("scan_cursor", "0");
        int pageNumber;
        try { pageNumber = Integer.parseInt(store.get("scan_page", "0")); }
        catch (NumberFormatException ignored) { pageNumber = 0; }
        int pageSize = 30;
        while (isMode("scanning")) {
            if (store.hasCompletedScanCursor(cursor)) {
                throw new TikTokApi.ApiException(
                        "TikTok повторно выдал уже обработанный курсор. Сканирование остановлено; неполный список нельзя использовать для удаления.",
                        200, true, false);
            }
            TikTokApi.Page page = requestPageWithRetry(api, cursor, pageSize, "scanning");
            if (!isMode("scanning")) {
                if ("stopped".equals(store.get("mode", ""))) finishService();
                return;
            }
            pageNumber++;
            store.addPage(page.items, pageNumber, page.cursor);
            store.markScanCursorCompleted(cursor);
            updateNotification();
            if (!page.hasMore) {
                boolean completed = store.setModeIfCurrent(
                        "scanning", "scanned",
                        "Сканирование завершено. Найдено репостов: " + store.getCount(null));
                if (completed) {
                    updateNotification();
                    finishService();
                } else if ("stopped".equals(store.get("mode", ""))) {
                    finishService();
                } else {
                    updateNotification();
                }
                return;
            }
            if (page.cursor == null || page.cursor.equals(cursor)) {
                throw new IllegalStateException("TikTok не предоставил новый курсор. Сохранил уже найденные репосты.");
            }
            cursor = page.cursor;
            if (pageNumber >= 5000) {
                throw new TikTokApi.ApiException(
                        "Достигнут предел безопасного сканирования (5000 страниц). Список помечен как неполный; очистка не запущена.",
                        200, true, false);
            }
            if (!interruptibleDelay(700 + RANDOM.nextInt(500), "scanning")) {
                if ("stopped".equals(store.get("mode", ""))) finishService();
                return;
            }
        }
        if ("stopped".equals(store.get("mode", ""))) finishService();
    }

    private TikTokApi.Page requestPageWithRetry(TikTokApi api, String cursor, int pageSize, String expectedMode) throws Exception {
        int attempt = 0;
        while (isMode(expectedMode)) {
            try {
                return api.listPage(cursor, pageSize);
            } catch (TikTokApi.ApiException e) {
                if (e.safetyStop || !e.retryable) throw e;
                long delay = retryDelay(attempt++);
                store.set("message", e.getMessage() + " Повтор через " + (delay / 1000) + " сек.");
                updateNotification();
                if (!interruptibleDelay(delay, expectedMode)) throw new InterruptedException("Работа поставлена на паузу.");
            }
        }
        throw new InterruptedException("Работа остановлена.");
    }

    private void runDelete() throws Exception {
        TikTokApi api = api();
        if (!api.hasSession()) throw new TikTokApi.ApiException("Сессия TikTok истекла. Войди в аккаунт заново.", 401, true, false);

        store.resetInterrupted();
        int groupCount = 0;
        while (isMode("deleting")) {
            JSONObject item = store.nextPending();
            if (item == null) {
                verifyAll(api);
                return;
            }

            String id = item.optString("id", "");
            if (id.isEmpty()) continue;
            boolean removed = false;
            int attempt = 0;
            while (isMode("deleting") && !removed) {
                try {
                    api.removeRepost(id);
                    // A successful HTTP response is not proof that TikTok removed the repost.
                    // Keep the row in "submitted" until the final full-list verification.
                    store.mark(id, "submitted", "");
                    removed = true;
                    store.set("message", "Запрос отправлен. Итог будет засчитан только после проверки списка TikTok.");
                    updateNotification();
                } catch (TikTokApi.ApiException e) {
                    if (e.outcomeUnknown) {
                        // The server may have applied the action before the connection failed.
                        // Persist as submitted so resume/restart never blindly replays this POST.
                        store.mark(id, "submitted", e.getMessage());
                        store.set("message", e.getMessage() + " Элемент сохранён для итоговой сверки.");
                        updateNotification();
                        throw e;
                    }
                    if (e.safetyStop) throw e;
                    if (e.retryable) {
                        long delay = retryDelay(attempt++);
                        store.set("message", e.getMessage() + " Повтор через " + (delay / 1000) + " сек.");
                        updateNotification();
                        if (!interruptibleDelay(delay, "deleting")) {
                            if ("stopped".equals(store.get("mode", ""))) finishService();
                            return;
                        }
                    } else {
                        store.mark(id, "failed", e.getMessage());
                        store.set("message", "Один элемент пропущен: " + e.getMessage());
                        updateNotification();
                        removed = true;
                    }
                }
            }

            if (!isMode("deleting")) break;
            groupCount++;
            // Conservative pacing reduces burst traffic and is friendlier to weak networks.
            long delay = 1800 + RANDOM.nextInt(1200);
            if (groupCount >= 25) {
                delay += 8000 + RANDOM.nextInt(7000);
                groupCount = 0;
            }
            if (!interruptibleDelay(delay, "deleting")) break;
        }
        if ("stopped".equals(store.get("mode", ""))) finishService();
    }


    private void verifyAll(TikTokApi api) throws Exception {
        store.set("message", "Проверяю результат на стороне TikTok…");
        updateNotification();
        Set<String> present = new HashSet<>();
        Set<String> visited = new HashSet<>();
        String cursor = "0";
        int pageNumber = 0;
        while (isMode("deleting")) {
            if (!visited.add(cursor)) throw new IllegalStateException("TikTok вернул повторяющийся курсор при проверке.");
            TikTokApi.Page page = requestPageWithRetry(api, cursor, 30, "deleting");
            pageNumber++;
            for (int i = 0; i < page.items.length(); i++) {
                JSONObject item = page.items.optJSONObject(i);
                if (item != null) present.add(item.optString("id", ""));
            }
            store.set("message", "Проверяю список TikTok · страница " + pageNumber + " · найдено активных репостов: " + present.size());
            updateNotification();
            if (!page.hasMore) break;
            if (page.cursor == null || page.cursor.equals(cursor)) {
                throw new IllegalStateException("TikTok не предоставил новый курсор при проверке.");
            }
            cursor = page.cursor;
            if (!interruptibleDelay(650 + RANDOM.nextInt(450), "deleting")) {
                if ("stopped".equals(store.get("mode", ""))) finishService();
                return;
            }
            if (pageNumber >= 5000) throw new IllegalStateException("Слишком длинный список для безопасной проверки. Очередь сохранена.");
        }
        if (!isMode("deleting")) {
            if ("stopped".equals(store.get("mode", ""))) finishService();
            return;
        }
        store.applyVerification(present);
        int removed = store.getCount("removed");
        int remaining = store.getCount("failed");
        boolean completed = store.setModeIfCurrent(
                "deleting", "completed",
                "Проверка завершена. Снято и подтверждено: " + removed + ". Осталось или требует проверки: " + remaining + ".");
        if (completed) {
            updateNotification();
            finishService();
        } else if ("stopped".equals(store.get("mode", ""))) {
            finishService();
        } else {
            updateNotification();
        }
    }

    private long retryDelay(int attempt) {
        int exponent = Math.min(attempt, 8);
        long base = Math.min(300_000L, 3000L * (1L << exponent));
        return base + RANDOM.nextInt(1500);
    }

    private boolean interruptibleDelay(long duration, String expectedMode) throws InterruptedException {
        long end = System.currentTimeMillis() + duration;
        while (System.currentTimeMillis() < end) {
            if (!isMode(expectedMode)) return false;
            Thread.sleep(Math.min(500, Math.max(50, end - System.currentTimeMillis())));
        }
        return isMode(expectedMode);
    }

    private boolean isMode(String expected) {
        return !destroyed && expected.equals(store.get("mode", ""));
    }

    private void enterForeground() {
        acquireWakeLock();
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }

    private Notification buildNotification() {
        String mode = store.get("mode", "idle");
        String message = store.get("message", "Repost Cleaner");
        int total = store.getCount(null);
        int removed = store.getCount("removed");
        int submitted = store.getCount("submitted");

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);

        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(this, 1, open, pendingFlags());
        builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Repost Cleaner")
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setContentIntent(openPending)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);

        if ("scanning".equals(mode) || "deleting".equals(mode) || "paused".equals(mode)) {
            builder.setOngoing(true);
            if ("deleting".equals(mode) && total > 0) builder.setProgress(total, Math.min(removed + submitted, total), false);
            else if ("scanning".equals(mode)) builder.setProgress(0, 0, true);
            if ("paused".equals(mode)) {
                builder.addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_play, "Продолжить", servicePending(ACTION_RESUME)).build());
            } else {
                builder.addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_pause, "Пауза", servicePending(ACTION_PAUSE)).build());
            }
            builder.addAction(new Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel, "Стоп", servicePending(ACTION_STOP)).build());
        } else {
            builder.setOngoing(false);
            builder.setAutoCancel(true);
        }
        return builder.build();
    }

    private PendingIntent servicePending(String action) {
        Intent intent = new Intent(this, CleanupService.class).setAction(action);
        int request = ACTION_PAUSE.equals(action) ? 2 : ACTION_RESUME.equals(action) ? 3 : 4;
        return PendingIntent.getService(this, request, intent, pendingFlags());
    }

    private int pendingFlags() {
        return PendingIntent.FLAG_UPDATE_CURRENT |
                (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Очистка репостов", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Показывает ход сканирования и снятия репостов TikTok");
            channel.setShowBadge(false);
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(channel);
        }
    }

    private String safeMessage(Throwable error) {
        String message = error == null ? "" : error.getMessage();
        return message == null || message.trim().isEmpty() ? "неизвестная ошибка" : message;
    }

    private void acquireWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) return;
        PowerManager manager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (manager == null) return;
        wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RepostCleaner:Cleanup");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire(6L * 60L * 60L * 1000L);
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (RuntimeException ignored) { }
        }
        wakeLock = null;
    }

    private void finishService() {
        releaseWakeLock();
        stopForeground(Service.STOP_FOREGROUND_DETACH);
        stopSelf();
    }

    @Override public void onTimeout(int startId, int foregroundServiceType) {
        store.pause("Android ограничил длительность фоновой синхронизации. Прогресс сохранён — нажми «Продолжить».");
        releaseWakeLock();
        stopForeground(Service.STOP_FOREGROUND_DETACH);
        stopSelf();
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        // Keep the user-started foreground cleanup alive when the task is swiped away.
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        destroyed = true;
        releaseWakeLock();
        Thread running = worker;
        if (running != null) running.interrupt();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
