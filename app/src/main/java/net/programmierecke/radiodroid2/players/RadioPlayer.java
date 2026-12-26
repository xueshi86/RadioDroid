package net.programmierecke.radiodroid2.players;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import net.programmierecke.radiodroid2.BuildConfig;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;
import net.programmierecke.radiodroid2.players.exoplayer.ExoPlayerWrapper;
import net.programmierecke.radiodroid2.recording.Recordable;
import net.programmierecke.radiodroid2.recording.RecordableListener;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

public class RadioPlayer implements PlayerWrapper.PlayListener, Recordable {

    final private String TAG = "RadioPlayer";

    public interface PlayerListener {
        void onStateChanged(final PlayState status, final int audioSessionId);

        void onPlayerWarning(final int messageId);

        void onPlayerError(final int messageId);

        void onBufferedTimeUpdate(final long bufferedMs);

        // We are not interested in this events here so they will be forwarded to whoever hold RadioPlayer
        void foundShoutcastStream(ShoutcastInfo bitrate, boolean isHls);

        void foundLiveStreamInfo(StreamLiveInfo liveInfo);
    }

    private PlayerWrapper currentPlayer;
    private float lastVolume = 100f; // 最后一次设置的音量，用于渐入中断后恢复目标
    private Context mainContext;

    private String streamName;
    private String currentStationUuid = "";

    private Handler playerThreadHandler;

    private PlayerListener playerListener;
    // volatile：playState 在主线程与 ExoPlayer 回调线程之间共享，需保证可见性，
    // 否则 stop() 可能读到过期值导致 ExoPlayer 不释放
    private volatile PlayState playState = PlayState.Idle;

    private StreamLiveInfo lastLiveInfo;

    private PlayStationTask playStationTask;

    private Runnable bufferCheckRunnable = new Runnable() {
        @Override
        public void run() {
            final long bufferTimeMs = currentPlayer.getBufferedMs();

            playerListener.onBufferedTimeUpdate(bufferTimeMs);


            playerThreadHandler.postDelayed(this, 2000);
        }
    };

    public RadioPlayer(Context mainContext) {
        this.mainContext = mainContext;

        // ExoPlayer has its own thread for cpu intensive tasks
        playerThreadHandler = new Handler(Looper.getMainLooper());
        currentPlayer = new ExoPlayerWrapper();

        currentPlayer.setStateListener(this);
    }

    public final void play(final String stationURL, final String streamName, final boolean isAlarm) {
        play(stationURL, streamName, isAlarm, "");
    }

    public final void play(final String stationURL, final String streamName, final boolean isAlarm, final String stationUuid) {
        setState(PlayState.PrePlaying, -1);

        this.streamName = streamName;
        this.currentStationUuid = stationUuid;

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(mainContext.getApplicationContext());
        final int connectTimeout = prefs.getInt("stream_connect_timeout", 4);
        final int readTimeout = prefs.getInt("stream_read_timeout", 10);

        RadioDroidApp radioDroidApp = (RadioDroidApp) mainContext.getApplicationContext();

        // TODO: Should we not pass http client if currentPlayer is external?

        // Use getHttpClient().newBuilder() to preserve UserAgentInterceptor and other
        // interceptors from the main client. Using newHttpClient() creates a fresh builder
        // without interceptors, causing many stream servers to reject requests (no User-Agent).
        final OkHttpClient customizedHttpClient = radioDroidApp.getHttpClient().newBuilder()
                .connectTimeout(connectTimeout, TimeUnit.SECONDS)
                .readTimeout(readTimeout, TimeUnit.SECONDS)
                .build();

        playerThreadHandler.post(() -> currentPlayer.playRemote(customizedHttpClient, stationURL, mainContext, isAlarm, stationUuid));
    }

    public final void play(final DataRadioStation station, final boolean isAlarm) {
        // 取消旧的链接解析任务：避免旧任务回调污染新播放状态（清空新任务引用、对新电台报错暂停）
        cancelStationLinkRetrieval();

        setState(PlayState.PrePlaying, -1);

        playStationTask = new PlayStationTask(station, mainContext,
                (url) -> RadioPlayer.this.play(station.playableUrl, station.Name, isAlarm, station.StationUuid),
                (executionResult) -> {
                    RadioPlayer.this.playStationTask = null;

                    if (executionResult == PlayStationTask.ExecutionResult.FAILURE) {
                        RadioPlayer.this.onPlayerError(R.string.error_station_load);
                    }
                });

        playStationTask.run();
    }

    private void cancelStationLinkRetrieval() {
        if (playStationTask != null) {
            playStationTask.cancel();
            playStationTask = null;
        }
    }

    public final void pause() {
        cancelStationLinkRetrieval();

        playerThreadHandler.post(() -> {
            if (playState == PlayState.Idle || playState == PlayState.Paused) {
                return;
            }

            final int audioSessionId = getAudioSessionId();
            currentPlayer.pause();

            if (BuildConfig.DEBUG) {
                playerThreadHandler.removeCallbacks(bufferCheckRunnable);
            }

            setState(PlayState.Paused, audioSessionId);
        });
    }

    public final void stop() {
        if (playState == PlayState.Idle) {
            return;
        }

        cancelStationLinkRetrieval();

        playerThreadHandler.post(() -> {
            final int audioSessionId = getAudioSessionId();

            currentPlayer.stop();

            if (BuildConfig.DEBUG) {
                playerThreadHandler.removeCallbacks(bufferCheckRunnable);
            }

            setState(PlayState.Idle, audioSessionId);
        });
    }

    public final void destroy() {
        stop();
    }

    public final boolean isPlaying() {
        // From user perspective PlayState.PrePlaying is playing and otherwise will lead to
        // inconsistencies in UI.
        return playState == PlayState.PrePlaying || playState == PlayState.Playing;
    }

    public final int getAudioSessionId() {
        return currentPlayer.getAudioSessionId();
    }

    /**
     * 设置播放音量（0-100）。0 为静音，100 为满功率。
     */
    public final void setVolume(float volume) {
        lastVolume = volume;
        applyVolume();
    }

    /**
     * 直接按线性增益设置（0~1），绕过滑杆曲线。
     *
     * 仅供闹钟渐增使用：闹钟需要"目标百分比 = 精确增益"的确定关系，
     * 不能跟着曲线走（曲线的意义是手感，不是精确刻度）。
     * 不写 lastVolume，因此不会污染之后的滑杆复位。
     */
    public void setVolumeLinear(float gain) {
        float clamped = Float.isFinite(gain) ? Math.max(0f, Math.min(1f, gain)) : 0f;
        currentPlayer.setVolume(clamped);
    }

    /** 按当前音量计算并下发增益（不含响度补偿，补偿在音频处理器里）。 */
    private void applyVolume() {
        currentPlayer.setVolume(volumeToGain(lastVolume));
    }

    /**
     * 音量（0-100）→ 线性增益，曲线定义见 [VolumeCurve]。
     *
     * 旧实现是 maxGain（随系统音量变）× 指数曲线（0.5~2.0）：乘积交给 ExoPlayer 后被
     * 硬限幅在 1.0，滑杆 50% 以上全部撞顶；而且它与响度补偿同乘一个系数，会把补偿量
     * 一起吞掉。现在音量只表达"用户想多大声"，台间差异交给音频处理器。
     */
    static float volumeToGain(float volume) {
        return VolumeCurve.gainForVolume(volume);
    }

    @Override
    public boolean canRecord() {
        return currentPlayer.canRecord();
    }

    @Override
    public void startRecording(@NonNull RecordableListener recordableListener) {
        currentPlayer.startRecording(recordableListener);
    }

    @Override
    public void stopRecording() {
        currentPlayer.stopRecording();
    }

    @Override
    public boolean isRecording() {
        return currentPlayer.isRecording();
    }

    @Override
    public Map<String, String> getRecordNameFormattingArgs() {
        Map<String, String> args = new HashMap<>();
        // 分组件限长（UTF-8 字节）：电台_艺术家_曲目_日期_时间 拼出的文件名组件
        // 不得超过存储层 255 字节上限——70+1+50+1+50+1+10+1+5 ≈ 189 字节，留足
        // 重名后缀 _N 与扩展名空间；超长电台名不截断会导致录音文件 open 失败
        args.put("station", Utils.sanitizeName(streamName, 70));

        if (lastLiveInfo != null) {
            String artist = lastLiveInfo.getArtist();
            String track = lastLiveInfo.getTrack();
            if (isUnknownMetadata(artist)) {
                args.put("artist", "-");
            } else {
                args.put("artist", Utils.sanitizeName(artist, 50));
            }
            if (isUnknownMetadata(track)) {
                args.put("track", "-");
            } else {
                args.put("track", Utils.sanitizeName(track, 50));
            }
        } else {
            args.put("artist", "-");
            args.put("track", "-");
        }

        return args;
    }

    private boolean isUnknownMetadata(String value) {
        if (value == null || value.trim().isEmpty()) {
            return true;
        }
        String lower = value.trim().toLowerCase();
        return lower.equals("unknown artist") || lower.equals("unknown track") ||
               lower.equals("unknown") || lower.equals("-");
    }

    @Override
    public String getExtension() {
        return currentPlayer.getExtension();
    }

    @Override
    public String getStationUuid() {
        return currentStationUuid;
    }

    @Override
    public String getStationName() {
        return streamName;
    }

    public final void runInPlayerThread(Runnable runnable) {
        playerThreadHandler.post(runnable);
    }

    public final void setPlayerListener(PlayerListener listener) {
        playerListener = listener;
    }

    public PlayState getPlayState() {
        return playState;
    }

    private void setState(PlayState state, int audioSessionId) {

        if (playState == state) {
            if (state == PlayState.Playing) {
                playerListener.onStateChanged(state, audioSessionId);
            }
            return;
        }

        if (BuildConfig.DEBUG) {
            if (state == PlayState.Playing) {
                playerThreadHandler.removeCallbacks(bufferCheckRunnable);
                playerThreadHandler.post(bufferCheckRunnable);
            } else {
                playerThreadHandler.removeCallbacks(bufferCheckRunnable);
            }
        }

        playState = state;
        playerListener.onStateChanged(state, audioSessionId);
    }

    public long getTotalTransferredBytes() {
        return currentPlayer.getTotalTransferredBytes();
    }

    public long getCurrentPlaybackTransferredBytes() {
        return currentPlayer.getCurrentPlaybackTransferredBytes();
    }

    public long getBufferedSeconds() {
        long bufferedMs = currentPlayer.getBufferedMs();
        return Math.max(0, bufferedMs) / 1000;
    }

    /** 自适应网络质量：0 未知 / 1 良好 / 2 一般 / 3 较差 */
    public int getAdaptiveQualityCode() {
        return currentPlayer.getAdaptiveQualityCode();
    }

    public int getAdaptiveReasonCode() {
        return currentPlayer.getAdaptiveReasonCode();
    }

    public boolean isAdaptivePulseActive() {
        return currentPlayer.isAdaptivePulseActive();
    }

    public int getAdaptiveCushionProgressMs() {
        return currentPlayer.getAdaptiveCushionProgressMs();
    }

    public int getAdaptiveCushionTargetMs() {
        return currentPlayer.getAdaptiveCushionTargetMs();
    }

    public void seekToLiveEdge() {
        playerThreadHandler.post(() -> currentPlayer.seekToLiveEdge());
    }

    public boolean isLocal() {
        return currentPlayer.isLocal();
    }

    @Override
    public void onStateChanged(PlayState state) {
        setState(state, getAudioSessionId());
    }

    @Override
    public void onPlayerWarning(int messageId) {
        playerThreadHandler.post(() -> playerListener.onPlayerWarning(messageId));
    }

    @Override
    public void onPlayerError(int messageId) {
        pause();
        playerThreadHandler.post(() -> playerListener.onPlayerError(messageId));
    }

    @Override
    public void onDataSourceShoutcastInfo(ShoutcastInfo shoutcastInfo, boolean isHls) {
        playerListener.foundShoutcastStream(shoutcastInfo, isHls);
    }

    @Override
    public void onDataSourceStreamLiveInfo(StreamLiveInfo liveInfo) {
        lastLiveInfo = liveInfo;
        playerListener.foundLiveStreamInfo(liveInfo);
    }
}
