package net.programmierecke.radiodroid2.lyrics;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;

/**
 * 全屏播放器歌词按钮的自动查询控制器。
 *
 * <p>只在"自动查询开关开启 + 内置歌词来源 + 全屏播放器可见 + 正在播放"时联网；
 * 元数据不足（缺歌手或歌名、未知占位）时完全跳过，不产生任何请求。
 * 曲目切换会取消上一首的在途请求，并通过代次令牌丢弃迟到回调。</p>
 */
public class LyricsAutoQueryController {

    /** 元数据稳定一段时间后再查询，避开电台连续刷新的抖动。 */
    private static final long DEBOUNCE_MS = 1500L;
    /** 元数据短暂缺失时保留上一首高亮的时间，避免歌词按钮闪烁。 */
    private static final long MISSING_METADATA_GRACE_MS = 8_000L;
    /** 临时网络失败后的重试间隔与次数上限。 */
    private static final long RETRY_DELAY_MS = 20_000L;
    private static final int MAX_RETRY = 1;

    private final Context context;
    private final ImageButton button;
    private final LyricsRepository repository;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable pendingCheck = this::runPendingCheck;
    private final Runnable retryCheck = this::runRetryCheck;
    private final Runnable missingReset = this::runMissingReset;

    private boolean destroyed;
    private boolean active;
    private boolean highlighted;
    private boolean visualInitialized;
    private boolean missingResetScheduled;
    private int generation;
    private int retryCount;
    @Nullable
    private String currentKey;
    private String currentArtist = "";
    private String currentTrack = "";
    @Nullable
    private LyricsRepository.PrefetchHandle handle;

    public LyricsAutoQueryController(@NonNull Context context, @NonNull ImageButton button) {
        this.context = context.getApplicationContext();
        this.button = button;
        this.repository = ((RadioDroidApp) this.context).getLyricsRepository();
        this.prefs = PreferenceManager.getDefaultSharedPreferences(this.context);
        applyVisual(false);
    }

    /**
     * 由播放器在每次全量刷新时调用。
     *
     * @param active 全屏播放器是否可见且正在播放
     * @param artist 当前曲目歌手（可为空/未知）
     * @param track  当前曲目名（可为空/未知）
     */
    public void update(boolean active, @Nullable String artist, @Nullable String track) {
        if (destroyed) {
            return;
        }
        this.active = active;

        if (!active || !isAutoQueryEnabled()) {
            stopInternal(true);
            return;
        }

        final String key = repository.createLookupKey(artist, track == null ? "" : track);
        if (key == null) {
            // 元数据缺失/未知：不查询。清空当前 key（同一首歌恢复后能重新查询），
            // 但短暂缺失时先保留上一首高亮，超过宽限时间再复位。
            invalidateQuery();
            currentKey = null;
            currentArtist = "";
            currentTrack = "";
            if (highlighted && !missingResetScheduled) {
                missingResetScheduled = true;
                handler.postDelayed(missingReset, MISSING_METADATA_GRACE_MS);
            }
            return;
        }

        cancelMissingReset();
        if (key.equals(currentKey)) {
            return;
        }

        // 切歌：立即清掉旧高亮并取消旧请求，避免新歌短暂显示上一首的结果
        invalidateQuery();
        currentKey = key;
        currentArtist = artist == null ? "" : artist;
        currentTrack = track == null ? "" : track;
        retryCount = 0;
        applyVisual(false);
        handler.postDelayed(pendingCheck, DEBOUNCE_MS);
    }

    /**
     * 播放器停止更新（收起、暂停、退到后台）时调用：取消在途请求，但保留当前高亮状态。
     * 重新展开同一首歌时无需再次联网即可恢复高亮；曲目已变则会在 update 中按新 key 重置。
     */
    public void stop() {
        if (destroyed) {
            return;
        }
        active = false;
        invalidateQuery();
        cancelMissingReset();
        if (!highlighted) {
            // 查询可能被本次取消中断：清空 key，重新展开时会按当前曲目重新评估
            currentKey = null;
            currentArtist = "";
            currentTrack = "";
            retryCount = 0;
        }
    }

    /** 视图销毁时调用，之后不再触碰按钮。 */
    public void destroy() {
        destroyed = true;
        invalidateQuery();
        handler.removeCallbacks(missingReset);
        missingResetScheduled = false;
    }

    private void stopInternal(boolean resetVisual) {
        active = false;
        invalidateQuery();
        cancelMissingReset();
        currentKey = null;
        currentArtist = "";
        currentTrack = "";
        retryCount = 0;
        if (resetVisual) {
            applyVisual(false);
        }
    }

    private void invalidateQuery() {
        generation++;
        handler.removeCallbacks(pendingCheck);
        handler.removeCallbacks(retryCheck);
        if (handle != null) {
            handle.cancel();
            handle = null;
        }
    }

    private void cancelMissingReset() {
        if (missingResetScheduled) {
            handler.removeCallbacks(missingReset);
            missingResetScheduled = false;
        }
    }

    private void runPendingCheck() {
        if (destroyed || !active || currentKey == null) {
            return;
        }
        if (!isAutoQueryEnabled()) {
            stopInternal(true);
            return;
        }
        startPrefetch();
    }

    private void runRetryCheck() {
        if (destroyed || !active || currentKey == null) {
            return;
        }
        if (!isAutoQueryEnabled()) {
            stopInternal(true);
            return;
        }
        startPrefetch();
    }

    private void runMissingReset() {
        missingResetScheduled = false;
        if (destroyed) {
            return;
        }
        currentKey = null;
        currentArtist = "";
        currentTrack = "";
        retryCount = 0;
        applyVisual(false);
    }

    private void startPrefetch() {
        final int gen = generation;
        final String key = currentKey;
        if (key == null) {
            return;
        }
        if (handle != null) {
            handle.cancel();
            handle = null;
        }
        handle = repository.prefetchLyrics(currentArtist, currentTrack, null, state -> {
            if (destroyed || !active || gen != generation || !key.equals(currentKey)) {
                return;
            }
            switch (state) {
                case LYRICS_FOUND:
                    applyVisual(true);
                    break;
                case NO_LYRICS:
                case SKIPPED:
                    applyVisual(false);
                    break;
                case ERROR:
                    applyVisual(false);
                    if (retryCount < MAX_RETRY) {
                        retryCount++;
                        handler.removeCallbacks(retryCheck);
                        handler.postDelayed(retryCheck, RETRY_DELAY_MS);
                    }
                    break;
            }
        });
    }

    private void applyVisual(boolean found) {
        if (visualInitialized && highlighted == found) {
            return;
        }
        visualInitialized = true;
        highlighted = found;
        button.setBackgroundResource(found
                ? R.drawable.bg_player_hero_button_active
                : R.drawable.bg_player_hero_button);
        button.setContentDescription(context.getString(found
                ? R.string.lyrics_button_found
                : R.string.action_lyrics));
    }

    private boolean isAutoQueryEnabled() {
        if (!prefs.getBoolean(LyricsRepository.PREF_LYRICS_AUTO_QUERY_ENABLED, false)) {
            return false;
        }
        String mode = prefs.getString(LyricsRepository.PREF_LYRICS_SOURCE_MODE,
                LyricsRepository.LYRICS_SOURCE_MODE_INTERNAL);
        return !LyricsRepository.LYRICS_SOURCE_MODE_EXTERNAL.equals(mode);
    }
}
