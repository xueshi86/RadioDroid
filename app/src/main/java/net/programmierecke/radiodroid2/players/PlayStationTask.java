package net.programmierecke.radiodroid2.players;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.CastHandler;
import net.programmierecke.radiodroid2.FavouriteManager;
import net.programmierecke.radiodroid2.HistoryManager;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.cast.CastRoute;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.dlna.DlnaDevice;
import net.programmierecke.radiodroid2.dlna.DlnaManager;
import net.programmierecke.radiodroid2.playlist.PlaylistParser;
import net.programmierecke.radiodroid2.players.mpd.MPDClient;
import net.programmierecke.radiodroid2.players.mpd.MPDServerData;
import net.programmierecke.radiodroid2.players.mpd.tasks.MPDPlayTask;
import net.programmierecke.radiodroid2.service.PauseReason;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationUuidAliases;
import net.programmierecke.radiodroid2.utils.BackgroundTask;

import java.lang.ref.WeakReference;
import java.util.Locale;

/**
 * 解析电台真实流地址并播放。
 * 原 AsyncTask 实现已迁移到共享后台池 + 主线程回调（BackgroundTask），
 * {@link #run()} 必须在主线程调用（原 execute()/executeOnExecutor 的全部调用点均在主线程）。
 */
public class PlayStationTask {
    public interface PlayFunc {
        void play(String url);
    }

    public enum ExecutionResult {
        FAILURE,
        SUCCESS,
    }

    public interface PostExecuteTask {
        void onPostExecute(ExecutionResult executionResult);
    }

    private PlayFunc playFunc;
    private PostExecuteTask postExecuteTask;
    private DataRadioStation stationToPlay;
    private WeakReference<Context> contextWeakReference;
    private volatile boolean canceled;

    /** 取消播放（替代原 AsyncTask.cancel）：后台解析结果到达后直接丢弃，不再回调播放 */
    public void cancel() {
        canceled = true;
    }

    public PlayStationTask(@NonNull DataRadioStation stationToPlay, @NonNull Context ctx,
                           @NonNull PlayFunc playFunc, @Nullable PostExecuteTask postExecuteTask) {
        this.stationToPlay = stationToPlay;
        this.contextWeakReference = new WeakReference<>(ctx);
        this.playFunc = playFunc;
        this.postExecuteTask = postExecuteTask;
    }

    public static PlayStationTask playMPD(MPDClient mpdClient, MPDServerData mpdServerData, DataRadioStation stationToPlay, Context ctx) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) ctx.getApplicationContext();
        return new PlayStationTask(stationToPlay, ctx, url -> {
            // 切换到 MPD 时先退出 DLNA，避免手机/MPD 与音箱同时出声
            radioDroidApp.getDlnaManager().stop();
            mpdClient.enqueueTask(mpdServerData, new MPDPlayTask(url, null));
        }, null);
    }

    public static PlayStationTask playExternal(DataRadioStation stationToPlay, Context ctx) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) ctx.getApplicationContext();
        return new PlayStationTask(stationToPlay, ctx, url -> {
            radioDroidApp.getDlnaManager().stop();
            try {
                Intent share = new Intent(Intent.ACTION_VIEW);
                share.setDataAndType(Uri.parse(url), "audio/*");
                share.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(share);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(ctx, R.string.no_audio_apps_found, Toast.LENGTH_SHORT).show();
            }
        }, null);
    }

    public static PlayStationTask playCAST(DataRadioStation stationToPlay, Context ctx) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) ctx.getApplicationContext();
        CastHandler castHandler = radioDroidApp.getCastHandler();
        return new PlayStationTask(stationToPlay, ctx, url -> {
            // 切换到 Cast 时先退出 DLNA，避免手机/投屏设备与音箱同时出声
            radioDroidApp.getDlnaManager().stop();
            castHandler.playRemote(stationToPlay.Name, url, stationToPlay.IconUrl);
        }, null);
    }

    /**
     * 在指定的 Cast 路由上播放；Cast 会话建立后由 CastHandler 加载该地址。
     */
    public static PlayStationTask playCASTOnRoute(DataRadioStation stationToPlay, Context ctx, CastRoute route) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) ctx.getApplicationContext();
        return new PlayStationTask(stationToPlay, ctx, url -> {
            radioDroidApp.getDlnaManager().stop();
            radioDroidApp.getCastHandler().playOnRoute(route.id, stationToPlay.Name, url, stationToPlay.IconUrl);
        }, null);
    }

    /**
     * 在 DLNA 渲染器上播放。发起时立即暂停本机播放，避免两台设备同时出声。
     */
    public static PlayStationTask playDLNA(DataRadioStation stationToPlay, Context ctx, DlnaDevice device) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) ctx.getApplicationContext();
        Context appContext = ctx.getApplicationContext();
        return new PlayStationTask(stationToPlay, ctx, url -> {
            radioDroidApp.getCastHandler().stopCasting();

            // 已在投放模式时不要把音箱暂停掉——下面会直接换台
            if (!PlayerServiceUtil.isRemoteDlnaPlayback()) {
                // 无条件停本机：isPlaying() 在缓冲/切换瞬间可能为 false，不能作为是否暂停的依据
                if (PlayerServiceUtil.isRecording()) {
                    PlayerServiceUtil.stopRecording();
                }
                PlayerServiceUtil.pause(PauseReason.USER);
            }

            Log.i("PlayStationTask", "DLNA playback url: " + url);
            radioDroidApp.getDlnaManager().play(stationToPlay, url, device, new DlnaManager.PlaybackCallback() {
                @Override
                public void onStarted() {
                }

                @Override
                public void onError(String message) {
                    Toast.makeText(appContext, R.string.dlna_play_failed, Toast.LENGTH_SHORT).show();
                }
            });
        }, null);
    }

    /** 启动解析与播放（主线程调用；前置动作在调用线程立即执行，与原 onPreExecute 语义一致） */
    public void run() {
        Context ctx = contextWeakReference.get();
        if (ctx == null) {
            return;
        }

        LocalBroadcastManager.getInstance(ctx).sendBroadcast(new Intent(ActivityMain.ACTION_SHOW_LOADING));

        RadioDroidApp radioDroidApp = (RadioDroidApp) ctx.getApplicationContext();

        HistoryManager historyManager = radioDroidApp.getHistoryManager();
        historyManager.add(stationToPlay);

        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(ctx);
        boolean autoFavorite = sharedPref.getBoolean("auto_favorite", false);

        if (autoFavorite) {
            FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();
            if (!favouriteManager.has(stationToPlay.StationUuid)) {
                favouriteManager.add(stationToPlay);
                Toast.makeText(ctx, ctx.getString(R.string.notify_autostarred), Toast.LENGTH_SHORT).show();
            }
        }

        BackgroundTask.pool().execute(() -> {
            final String result = resolveStreamUrl();
            new Handler(Looper.getMainLooper()).post(() -> onPlaybackReady(result));
        });
    }

    @Nullable
    private String resolveStreamUrl() {
        Context ctx = contextWeakReference.get();
        if (ctx == null) {
            return null;
        }

        String streamUrl = null;
        RadioDroidApp radioDroidApp = (RadioDroidApp) ctx.getApplicationContext();

        // 收藏/历史是完整快照，数据库更新后其中的 StreamUrl 可能仍是旧值：
        // 播放前按 UUID（含别名）回查本地数据库，拿到更新地址则直接使用（纯本地、零网络开销）
        String localDatabaseUrl = resolveLocalDatabaseUrl(ctx, stationToPlay);
        if (localDatabaseUrl != null) {
            if (stationToPlay.StreamUrl != null && !stationToPlay.StreamUrl.isEmpty()
                    && !StationStreamResolver.sameUrl(stationToPlay.StreamUrl, localDatabaseUrl)) {
                Log.i("PlayStationTask", "Using updated stream URL from local database for "
                        + stationToPlay.StationUuid + ": " + localDatabaseUrl);
                // 回写收藏/历史快照，后续启动无需再次从数据库纠正
                radioDroidApp.getFavouriteManager().updateStreamUrlIfChanged(stationToPlay.StationUuid, localDatabaseUrl);
                radioDroidApp.getHistoryManager().updateStreamUrlIfChanged(stationToPlay.StationUuid, localDatabaseUrl);
            }
            streamUrl = localDatabaseUrl;
        } else if (stationToPlay.StreamUrl != null && !stationToPlay.StreamUrl.isEmpty()) {
            // 本地数据库无更新时，优先使用本地存储的StreamUrl
            streamUrl = stationToPlay.StreamUrl;
        } else {
            if (!stationToPlay.hasValidUuid()) {
                if (!stationToPlay.refresh(radioDroidApp.getHttpClient(), ctx)) {
                    return null;
                }
            }

            // 只有当本地StreamUrl不可用时，才访问远程服务器获取真实链接
            streamUrl = Utils.getRealStationLink(radioDroidApp.getHttpClient(), ctx.getApplicationContext(), stationToPlay.StationUuid);
        }

        if (streamUrl == null) {
            return null;
        }

        // 如果URL是PLS/M3U播放列表，先解析出真实的音频流地址
        if (PlaylistParser.isPlaylistUrl(streamUrl)) {
            streamUrl = PlaylistParser.resolvePlaylistUrl(radioDroidApp.getHttpClient(), streamUrl);
        }

        return streamUrl;
    }

    @Nullable
    private String resolveLocalDatabaseUrl(Context ctx, DataRadioStation station) {
        if (station == null || !station.hasValidUuid()) {
            return null;
        }
        try {
            String resolvedUuid = StationUuidAliases.resolve(ctx.getApplicationContext(), station.StationUuid);
            if (resolvedUuid == null || resolvedUuid.isEmpty()) {
                return null;
            }
            DataRadioStation local = RadioStationRepository
                    .getInstance(ctx.getApplicationContext()).getStationByUuid(resolvedUuid);
            if (local != null && local.StreamUrl != null && !local.StreamUrl.trim().isEmpty()) {
                return local.StreamUrl.trim();
            }
        } catch (Exception e) {
            Log.w("PlayStationTask", "Local database stream URL lookup failed: " + e.getMessage());
        }
        return null;
    }

    private void onPlaybackReady(@Nullable String result) {
        if (canceled) {
            return;
        }

        Context ctx = contextWeakReference.get();
        if (ctx == null) {
            return;
        }

        LocalBroadcastManager.getInstance(ctx).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));

        if (result != null) {
            stationToPlay.playableUrl = result;
            playFunc.play(result);
        } else {
            Toast.makeText(ctx.getApplicationContext(),
                    ctx.getResources()
                            .getText(R.string.error_station_load), Toast.LENGTH_SHORT).show();
        }

        if (postExecuteTask != null) {
            postExecuteTask.onPostExecute(result != null ? ExecutionResult.SUCCESS : ExecutionResult.FAILURE);
        }
    }
}
