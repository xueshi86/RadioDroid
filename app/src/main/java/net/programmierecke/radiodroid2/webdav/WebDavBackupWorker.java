package net.programmierecke.radiodroid2.webdav;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

public final class WebDavBackupWorker extends Worker {
    private static final String TAG = "WebDavBackupWorker";
    public static final String KEY_TYPE = "type";
    public static final String KEY_MODE = "mode";
    public static final String KEY_FAV_MODE = "fav_mode";
    public static final String MODE_OVERWRITE = "overwrite";
    public static final String MODE_MERGE = "merge";
    public static final String WORK_NAME = "webdav_backup_restore";
    public static final String RESULT_PREFS = "webdav_last_result";
    /**
     * 用户主动发起的备份/恢复最多重试一次即可：WorkManager 的退避是指数级的，
     * 原先把网络错误重试 6 次会让界面在「任务进行中」停留十几分钟（强杀重启也仍在排队），
     * 用户看到的就是任务卡死。失败不如早点如实报错，让用户自己决定重试。
     */
    private static final int MAX_ATTEMPTS = 2;
    private static final long BACKOFF_SECONDS = 10L;
    /** 任务开始时间记录：用于识别「长时间空转的残留任务」 */
    private static final String TASK_PREFS = "webdav_task_state";
    private static final String KEY_STARTED_AT = "started_at";
    /** 单次任务的最长容忍时长：排队中超过它就是残留任务；真正在跑的任务给更宽的余量 */
    private static final long STALE_QUEUED_MS = 5L * 60L * 1000L;
    private static final long STALE_RUNNING_MS = 15L * 60L * 1000L;
    private static final String STATUS_SUCCESS = "success";
    private static final String STATUS_PENDING = "pending";
    private static final String ERROR_PREFIX = "error_";
    private static final String ERROR_CONFIGURATION = "error_configuration";
    private static final String ERROR_UNKNOWN = "error_unknown";

    public WebDavBackupWorker(@NonNull Context context, @NonNull WorkerParameters parameters) { super(context, parameters); }

    public static void enqueue(Context context, WebDavBackupType type, boolean restore, String favMode) {
        Context appContext = context.getApplicationContext();
        appContext.getSharedPreferences(TASK_PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_STARTED_AT, System.currentTimeMillis()).apply();
        Data input = new Data.Builder().putString(KEY_TYPE, type.name()).putBoolean(KEY_MODE, restore).putString(KEY_FAV_MODE, favMode).build();
        Constraints constraints = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(WebDavBackupWorker.class)
                .setInputData(input)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.LINEAR, BACKOFF_SECONDS, TimeUnit.SECONDS)
                .build();
        WorkManager.getInstance(appContext).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request);
    }

    /** 本次任务的开始时间；0 表示没有记录（旧版本遗留的任务） */
    public static long getTaskStartedAt(Context context) {
        return context.getApplicationContext().getSharedPreferences(TASK_PREFS, Context.MODE_PRIVATE).getLong(KEY_STARTED_AT, 0L);
    }

    /**
     * 任务是否已属残留：没有开始时间（旧版本遗留）或空转远超合理时长。
     * 这类任务再等下去也不会自己结束，只会让界面永远停在「任务进行中」。
     *
     * @param running 任务当前是否真的在执行（在执行的任务给更宽的时限，避免误杀慢速下载）
     */
    public static boolean isStaleTask(Context context, boolean running) {
        long startedAt = getTaskStartedAt(context);
        if (startedAt <= 0L) return !running;
        long age = System.currentTimeMillis() - startedAt;
        return age > (running ? STALE_RUNNING_MS : STALE_QUEUED_MS);
    }

    public static void cancel(Context context) {
        WorkManager.getInstance(context.getApplicationContext()).cancelUniqueWork(WORK_NAME);
    }

    @NonNull
    @Override
    public Result doWork() {
        WebDavBackupType type = WebDavBackupType.fromName(getInputData().getString(KEY_TYPE));
        boolean restore = getInputData().getBoolean(KEY_MODE, false);
        boolean favRequested = type == WebDavBackupType.FAVOURITES || type == WebDavBackupType.ALL;
        boolean dbRequested = type == WebDavBackupType.DATABASE || type == WebDavBackupType.ALL;
        boolean settingsRequested = type == WebDavBackupType.SETTINGS || type == WebDavBackupType.ALL;
        boolean notesRequested = type == WebDavBackupType.NOTES || type == WebDavBackupType.ALL;

        WebDavSettings settings;
        String configurationError = null;
        try {
            settings = new WebDavSettingsStore(getApplicationContext()).load();
        } catch (WebDavException e) {
            settings = null;
            configurationError = errorCode(e);
        }
        if (settings == null) {
            // 配置错误只归属本次实际请求的分项，避免仅备份设置时被误报为"本地数据库"错误
            String error = configurationError == null ? ERROR_CONFIGURATION : configurationError;
            persistResult(favRequested ? error : null, dbRequested ? error : null, settingsRequested ? error : null, notesRequested ? error : null, restore);
            return Result.failure();
        }

        WebDavBackupManager manager = new WebDavBackupManager(getApplicationContext(), settings);

        String favStatus = null;
        String dbStatus = null;
        String settingsStatus = null;
        String notesStatus = null;
        boolean retryable = false;

        if (favRequested) {
            try {
                if (restore) manager.restoreFavourites(MODE_MERGE.equals(getInputData().getString(KEY_FAV_MODE)));
                else manager.backupFavourites();
                favStatus = STATUS_SUCCESS;
            } catch (Exception e) {
                Log.e(TAG, "Favourites operation failed: restore=" + restore, e);
                favStatus = errorCode(e);
                retryable = retryable || isNetworkError(e);
            }
        }

        if (dbRequested) {
            try {
                if (restore) {
                    manager.prepareDatabaseRestore();
                    dbStatus = STATUS_PENDING;
                } else {
                    manager.backupDatabase();
                    dbStatus = STATUS_SUCCESS;
                }
            } catch (Exception e) {
                Log.e(TAG, "Database operation failed: restore=" + restore, e);
                dbStatus = errorCode(e);
                retryable = retryable || isNetworkError(e);
            }
        }

        if (settingsRequested) {
            try {
                if (restore) manager.restoreSettings();
                else manager.backupSettings();
                settingsStatus = STATUS_SUCCESS;
            } catch (Exception e) {
                Log.e(TAG, "Settings operation failed: restore=" + restore, e);
                settingsStatus = errorCode(e);
                retryable = retryable || isNetworkError(e);
            }
        }

        if (notesRequested) {
            try {
                if (restore) manager.restoreNotes();
                else manager.backupNotes();
                notesStatus = STATUS_SUCCESS;
            } catch (Exception e) {
                Log.e(TAG, "Notes operation failed: restore=" + restore, e);
                notesStatus = errorCode(e);
                retryable = retryable || isNetworkError(e);
            }
        }

        if (retryable && getRunAttemptCount() < MAX_ATTEMPTS) return Result.retry();
        persistResult(favStatus, dbStatus, settingsStatus, notesStatus, restore);
        if (isError(favStatus) || isError(dbStatus) || isError(settingsStatus) || isError(notesStatus)) return Result.failure();
        return Result.success();
    }

    private String errorCode(Exception e) {
        if (e instanceof WebDavException) {
            switch (((WebDavException) e).getKind()) {
                case AUTHENTICATION: return "error_authentication";
                case PERMISSION: return "error_permission";
                case NOT_FOUND: return "error_not_found";
                case PROTOCOL: return "error_protocol";
                case NETWORK: return "error_network";
                case LOCAL_DATABASE: return "error_local_database";
                case STORAGE: return "error_storage";
                case CONFIGURATION: return ERROR_CONFIGURATION;
                case EMPTY_FILE: return "error_empty_favourites";
                default: return "error_invalid_data";
            }
        }
        return ERROR_UNKNOWN;
    }

    private boolean isError(String status) {
        return status != null && status.startsWith(ERROR_PREFIX);
    }

    private boolean isNetworkError(Exception e) {
        return e instanceof WebDavException && ((WebDavException) e).getKind() == WebDavException.Kind.NETWORK;
    }

    private void persistResult(String favStatus, String dbStatus, String settingsStatus, String notesStatus, boolean restore) {
        if (favStatus == null && dbStatus == null && settingsStatus == null && notesStatus == null) return;
        SharedPreferences.Editor editor = getApplicationContext().getSharedPreferences(RESULT_PREFS, Context.MODE_PRIVATE).edit().putBoolean("restore", restore);
        if (favStatus != null) editor.putString("fav", favStatus);
        if (dbStatus != null) editor.putString("db", dbStatus);
        if (settingsStatus != null) editor.putString("settings", settingsStatus);
        if (notesStatus != null) editor.putString("notes", notesStatus);
        editor.apply();
    }
}
