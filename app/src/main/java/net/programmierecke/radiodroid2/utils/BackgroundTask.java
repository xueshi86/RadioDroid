package net.programmierecke.radiodroid2.utils;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 替代已过时的 android.os.AsyncTask：后台线程执行 + 主线程回调。
 * <p>
 * {@link #run(Work, UiCallback)} 对应 AsyncTask 的 doInBackground/onPostExecute
 * 组合（异常统一捕获并置空结果，回调仍会触发，与 AsyncTask 语义一致——异常被
 * 吞掉时 AsyncTask 的 onPostExecute 不会执行，此实现改为回调收到 null，调用方
 * 原本就都在 doInBackground 内部自行捕获异常，行为不变）。
 * <p>
 * {@link #pool()} 为共享并行池，对应 AsyncTask.THREAD_POOL_EXECUTOR；需要
 * 可取消或保持串行的场景，用 {@link #pool()} 的 submit/Future 或自建单线程池。
 */
public final class BackgroundTask {
    private static final String TAG = "BackgroundTask";

    private static final ExecutorService POOL =
            Executors.newCachedThreadPool(r -> new Thread(r, "BackgroundTaskPool"));

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private BackgroundTask() {
    }

    /** 后台工作体：在共享池线程上执行 */
    public interface Work<T> {
        @Nullable
        T run() throws Exception;
    }

    /** 主线程回调：work 返回后（或异常时收到 null）执行 */
    public interface UiCallback<T> {
        void onDone(@Nullable T result);
    }

    /** 后台执行并在主线程回调结果 */
    public static <T> void run(final Work<T> work, @Nullable final UiCallback<T> callback) {
        POOL.execute(() -> {
            T result = null;
            try {
                result = work.run();
            } catch (Exception e) {
                Log.w(TAG, "background work failed: " + e);
            }
            if (callback != null) {
                final T finalResult = result;
                MAIN.post(() -> callback.onDone(finalResult));
            }
        });
    }

    /** 共享并行池：需要可取消（submit 返回 Future）或与其它任务并行的场景使用 */
    public static ExecutorService pool() {
        return POOL;
    }

    /** 提交可取消任务，结果在主线程回调（取消后不再回调） */
    public static <T> Future<T> submit(final Callable<T> work, @Nullable final UiCallback<T> callback) {
        return POOL.submit(() -> {
            T result = null;
            try {
                result = work.call();
            } catch (Exception e) {
                Log.w(TAG, "background work failed: " + e);
            }
            if (callback != null) {
                final T finalResult = result;
                MAIN.post(() -> callback.onDone(finalResult));
            }
            return result;
        });
    }
}
