package local.overtime;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.Operation;
import androidx.work.OutOfQuotaPolicy;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONException;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** Schedules the two daily alarms and runs the background attendance refresh. */
public final class ReminderWorker extends Worker {
    // Periodic work used up to 1.5.12. Alarms replaced it.
    private static final String LEGACY_REFRESH_WORK = "daily-attendance-reminder";
    private static final String LEGACY_PUNCH_WORK = "workday-punch-reminder";
    private static final String USES_ALARMS = "uses_alarms";
    private static final String SYNC_WORK = "attendance-sync";
    private static final String REFRESH_CHANNEL = "attendance";
    private static final String PUNCH_CHANNEL = "punch_reminder";
    private static final String SCHEDULE_MINUTES = "schedule_minutes";
    private static final String REFRESH_MINUTES = "refresh_minutes";
    private static final String PUNCH_MINUTES = "punch_minutes";
    private static final String REFRESH_DUE = "refresh_due";
    private static final String PUNCH_DUE = "punch_due";
    private static final int DEFAULT_MINUTES = Overtime.REFRESH_TIME.toSecondOfDay() / 60;
    private static final int DEFAULT_PUNCH_MINUTES = Overtime.PUNCH_REMINDER_TIME.toSecondOfDay() / 60;
    // With exponential backoff from 10 minutes, the last retry comes about five hours later.
    private static final int MAX_RETRIES = 5;
    private static final long AUTO_REFRESH_GAP = TimeUnit.MINUTES.toMillis(30);
    static final String OPEN_TODAY = "local.overtime.OPEN_TODAY";
    static final String OPEN_DATE = "attendance_date";
    static final String LAST_SYNC = "last_sync";
    private static final String SYNCED_AT = "synced_at";
    private static final String ATTEMPTED_AT = "attempted_at";
    private static final String LOGIN_REJECTED = "login_rejected";
    private static final DateTimeFormatter SYNC_TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm");

    private static final class SyncException extends IOException {
        final boolean retryable;

        SyncException(String message, boolean retryable) {
            super(message);
            this.retryable = retryable;
        }
    }

    private final CompletableFuture<OaResult> result = new CompletableFuture<>();

    public ReminderWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    static NotificationManager manager(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(
                REFRESH_CHANNEL, "昨日考勤更新", NotificationManager.IMPORTANCE_DEFAULT));
        manager.createNotificationChannel(new NotificationChannel(
                PUNCH_CHANNEL, "工作日打卡提醒", NotificationManager.IMPORTANCE_DEFAULT));
        return manager;
    }

    static boolean allowed(Context context) {
        return (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
                && manager(context).areNotificationsEnabled();
    }

    static boolean allowed(Context context, boolean punch) {
        String channel = punch ? PUNCH_CHANNEL : REFRESH_CHANNEL;
        return allowed(context) && manager(context).getNotificationChannel(channel).getImportance()
                != NotificationManager.IMPORTANCE_NONE;
    }

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("daily_attendance", Context.MODE_PRIVATE);
    }

    static int scheduleMinutes(Context context) {
        SharedPreferences prefs = settings(context);
        int previous = prefs.getInt(SCHEDULE_MINUTES, DEFAULT_PUNCH_MINUTES);
        return prefs.getInt(REFRESH_MINUTES, previous == DEFAULT_PUNCH_MINUTES ? DEFAULT_MINUTES : previous);
    }

    static int punchMinutes(Context context) {
        return settings(context).getInt(PUNCH_MINUTES, DEFAULT_PUNCH_MINUTES);
    }

    /**
     * Sets the next alarms and handles any that came due, including ones the system held back.
     *
     * @param refreshing whether the caller is already refreshing, so an overdue refresh needs no work
     * @return the enqueued background refresh, or null
     */
    static synchronized Operation ensureScheduled(Context context, boolean refreshing) {
        SharedPreferences prefs = settings(context);
        if (!prefs.contains(USES_ALARMS)) {
            WorkManager.getInstance(context).cancelUniqueWork(LEGACY_REFRESH_WORK);
            WorkManager.getInstance(context).cancelUniqueWork(LEGACY_PUNCH_WORK);
            prefs.edit().putBoolean(USES_ALARMS, true).apply();
        }
        LocalDate today = Overtime.today();
        if (!noticeEnabled(context, true)) {
            cancelAlarm(context, true);
        } else if (today.equals(advance(context, true)) && !ChinaWorkCalendar.day(today).rest) {
            notify(context, true, today, "记得检查今日是否打卡~", null);
        }
        if (!new OaCredentials(context).remembered()) {
            cancelAlarm(context, false);
        } else if (advance(context, false) != null && !refreshing) {
            return enqueueRefresh(context);
        }
        return null;
    }

    /** Sets the next alarm and returns the date of the previous one if its time has passed. */
    private static LocalDate advance(Context context, boolean punch) {
        String key = punch ? PUNCH_DUE : REFRESH_DUE;
        ZonedDateTime now = ZonedDateTime.now(Overtime.ZONE);
        LocalTime time = time(punch ? punchMinutes(context) : scheduleMinutes(context));
        long next = (punch ? Overtime.nextPunchReminder(now, time) : Overtime.nextReminder(now, time))
                .toInstant().toEpochMilli();
        long due = settings(context).getLong(key, 0);
        settings(context).edit().putLong(key, next).apply();
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm(context, punch));
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm(context, punch));
        }
        return due != 0 && due <= now.toInstant().toEpochMilli()
                ? Instant.ofEpochMilli(due).atZone(Overtime.ZONE).toLocalDate() : null;
    }

    private static LocalTime time(int minutes) {
        return LocalTime.of(minutes / 60, minutes % 60);
    }

    private static PendingIntent alarm(Context context, boolean punch) {
        return PendingIntent.getBroadcast(context, punch ? 2 : 1, new Intent(context, AlarmReceiver.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void cancelAlarm(Context context, boolean punch) {
        context.getSystemService(AlarmManager.class).cancel(alarm(context, punch));
        settings(context).edit().remove(punch ? PUNCH_DUE : REFRESH_DUE).apply();
    }

    static void changeTime(Context context, int minutes) {
        if (minutes != scheduleMinutes(context)) {
            settings(context).edit().putInt(REFRESH_MINUTES, minutes).remove(REFRESH_DUE).apply();
            ensureScheduled(context, false);
        }
    }

    static void changePunchTime(Context context, int minutes) {
        if (minutes != punchMinutes(context)) {
            settings(context).edit().putInt(PUNCH_MINUTES, minutes).remove(PUNCH_DUE).apply();
            ensureScheduled(context, false);
        }
    }

    static boolean noticeEnabled(Context context, boolean punch) {
        return settings(context).getBoolean(punch ? PUNCH_CHANNEL : REFRESH_CHANNEL, true);
    }

    static void setNoticeEnabled(Context context, boolean punch, boolean enabled) {
        settings(context).edit().putBoolean(punch ? PUNCH_CHANNEL : REFRESH_CHANNEL, enabled).apply();
        if (!enabled) {
            manager(context).cancel(punch ? 2 : 1);
        }
        ensureScheduled(context, false);
    }

    static Operation enqueueRefresh(Context context) {
        OneTimeWorkRequest.Builder request = new OneTimeWorkRequest.Builder(ReminderWorker.class)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES);
        // Before Android 12 expedited work needs a foreground service.
        if (Build.VERSION.SDK_INT >= 31) {
            request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST);
        }
        return WorkManager.getInstance(context).enqueueUniqueWork(
                SYNC_WORK, ExistingWorkPolicy.KEEP, request.build());
    }

    static void cancelRefresh(Context context) {
        WorkManager.getInstance(context).cancelUniqueWork(SYNC_WORK);
    }

    /** Whether the last scheduled refresh was missed and opening the app may retry it now. */
    static boolean refreshOverdue(Context context) {
        SharedPreferences state = state(context);
        ZonedDateTime now = ZonedDateTime.now(Overtime.ZONE);
        long lastDue = Overtime.nextReminder(now, time(scheduleMinutes(context))).minusDays(1)
                .toInstant().toEpochMilli();
        return !state.getBoolean(LOGIN_REJECTED, false) && state.getLong(SYNCED_AT, 0) < lastDue
                && Math.abs(System.currentTimeMillis() - state.getLong(ATTEMPTED_AT, 0)) >= AUTO_REFRESH_GAP;
    }

    static void markAttempt(Context context) {
        state(context).edit().putLong(ATTEMPTED_AT, System.currentTimeMillis()).apply();
    }

    /** Stops automatic logins after OA refuses the saved account, until a login succeeds. */
    static void setLoginRejected(Context context, boolean rejected) {
        state(context).edit().putBoolean(LOGIN_REJECTED, rejected).apply();
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        if (!getInputData().getKeyValueMap().isEmpty()) {
            // Leftover periodic work from an older version.
            ensureScheduled(context, false);
            return Result.success();
        }
        LocalDate today = Overtime.today();
        LocalDate yesterday = today.minusDays(1);
        Records records = new Records(context);
        try {
            synchronizeOa(context, records, today, yesterday);
        } catch (SyncException error) {
            if (isStopped()) {
                return Result.retry();
            }
            boolean again = error.retryable && getRunAttemptCount() < MAX_RETRIES;
            saveStatus(context, error.getMessage() + (again ? "（稍后自动重试）" : ""));
            if (again) {
                return Result.retry();
            }
            notify(context, false, yesterday, "昨日考勤更新失败",
                    error.getMessage() + "\n" + monthSummary(records, today));
            return Result.success();
        }
        notify(context, false, yesterday, "昨日考勤更新成功", monthSummary(records, today));
        return Result.success();
    }

    @Override
    public void onStopped() {
        result.cancel(false);
    }

    private static String monthSummary(Records records, LocalDate today) {
        YearMonth month = Overtime.period(today);
        int total = 0;
        for (Map.Entry<LocalDate, Records.Punch> entry : records.all()
                .subMap(Overtime.start(month), true, Overtime.end(month), true).entrySet()) {
            Records.Punch punch = entry.getValue();
            int minutes = Overtime.minutes(entry.getKey(), punch.arrival, punch.departure);
            if (minutes >= 0) {
                total += minutes;
            }
        }
        return "本月时长 " + Overtime.duration(total) + " / 20h";
    }

    private static void notify(Context context, boolean punch, LocalDate date, String title, String message) {
        if (!noticeEnabled(context, punch) || !allowed(context, punch)) {
            return;
        }
        NotificationManager manager = manager(context);
        String channel = punch ? PUNCH_CHANNEL : REFRESH_CHANNEL;
        int id = punch ? 2 : 1;
        Intent open = new Intent(context, MainActivity.class).setAction(OPEN_TODAY)
                .putExtra(OPEN_DATE, (int) date.toEpochDay());
        PendingIntent action = PendingIntent.getActivity(context, id, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder notice = new Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(message)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(action)
                .setAutoCancel(true);
        if (message != null) {
            notice.setStyle(new Notification.BigTextStyle().bigText(message));
        }
        manager.notify(id, notice.build());
    }

    static SharedPreferences state(Context context) {
        return context.getSharedPreferences("oa_sync", Context.MODE_PRIVATE);
    }

    static void saveStatus(Context context, String message) {
        state(context).edit().putString(LAST_SYNC, timed(message)).apply();
    }

    static void saveSuccess(Context context, String message) {
        state(context).edit().putLong(SYNCED_AT, System.currentTimeMillis())
                .putString(LAST_SYNC, timed(message)).apply();
    }

    private static String timed(String message) {
        return ZonedDateTime.now(Overtime.ZONE).format(SYNC_TIME) + "  " + message;
    }

    private void synchronizeOa(Context context, Records records, LocalDate today, LocalDate yesterday)
            throws SyncException {
        if (state(context).getBoolean(LOGIN_REJECTED, false)) {
            throw new SyncException("OA 登录已失效，请打开考勤统计重新登录", false);
        }
        OaCredentials credentials = new OaCredentials(context);
        OaCredentials.Account account;
        try {
            account = credentials.read();
        } catch (IOException | GeneralSecurityException | JSONException error) {
            throw new SyncException("无法读取 OA 登录信息，请重新登录", false);
        }
        if (account == null) {
            throw new SyncException("请先登录 OA", false);
        }
        // Reading the whole period also fills days that earlier refreshes missed.
        LocalDate from = Overtime.refreshStart(today);
        LocalDate firstQuery = records.needsBoundaryRepair(from) ? from.minusDays(1) : from;
        Handler main = new Handler(Looper.getMainLooper());
        AtomicReference<OaSession> running = new AtomicReference<>();
        main.post(() -> {
            if (result.isDone()) {
                return;
            }
            try {
                OaSession session = new OaSession(context, account, firstQuery, yesterday, new OaSession.Listener() {
                    @Override
                    public void status(String message) {}

                    @Override
                    public void authenticated() {}

                    @Override
                    public void success(OaResult data) {
                        result.complete(data);
                    }

                    @Override
                    public void failure(String message, boolean loginRejected) {
                        result.completeExceptionally(new SyncException(message, !loginRejected));
                    }
                });
                running.set(session);
                session.layoutForBackground();
                session.start(false);
            } catch (IOException error) {
                result.completeExceptionally(new SyncException("无法加载 OA 同步组件", false));
            }
        });
        try {
            OaResult data = result.get(55, TimeUnit.SECONDS);
            if (!credentials.remembered()) {
                throw new SyncException("OA 已退出登录", false);
            }
            int days = data.apply(records, from, yesterday);
            if (!ChinaWorkCalendar.day(yesterday).rest && !data.punches.containsKey(yesterday)) {
                throw new SyncException("OA 尚未返回昨日考勤", true);
            }
            saveSuccess(context, data.describeImport(from, yesterday, days, true));
        } catch (ExecutionException error) {
            Throwable cause = error.getCause();
            throw cause instanceof SyncException ? (SyncException) cause
                    : new SyncException("OA 同步未完成", true);
        } catch (TimeoutException error) {
            throw new SyncException("OA 同步超时", true);
        } catch (CancellationException error) {
            throw new SyncException("OA 同步被系统中断", true);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new SyncException("OA 同步被系统中断", true);
        } finally {
            result.cancel(false);
            main.post(() -> {
                if (running.get() != null) {
                    running.get().close();
                }
            });
        }
    }
}
