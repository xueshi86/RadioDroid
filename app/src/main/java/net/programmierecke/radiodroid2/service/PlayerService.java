package net.programmierecke.radiodroid2.service;

import android.annotation.SuppressLint;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Map;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.media.audiofx.AudioEffect;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.Parcelable;
import android.os.PowerManager;
import android.os.RemoteException;
import android.support.v4.media.MediaMetadataCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media.app.NotificationCompat.MediaStyle;
import androidx.media.session.MediaButtonReceiver;

import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import androidx.media.VolumeProviderCompat;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.widget.Toast;


import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.drawable.RoundedBitmapDrawable;
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;

import com.squareup.picasso.NetworkPolicy;
import com.squareup.picasso.Picasso;
import com.squareup.picasso.Target;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.BuildConfig;
import net.programmierecke.radiodroid2.FavouriteManager;
import net.programmierecke.radiodroid2.HistoryManager;
import net.programmierecke.radiodroid2.IPlayerService;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.StationSaveManager;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.history.TrackHistoryEntry;
import net.programmierecke.radiodroid2.history.TrackHistoryRepository;
import net.programmierecke.radiodroid2.dlna.DlnaDevice;
import net.programmierecke.radiodroid2.dlna.DlnaManager;
import net.programmierecke.radiodroid2.players.PlayStationTask;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.players.loudness.LoudnessGainController;
import net.programmierecke.radiodroid2.players.loudness.LoudnessMonitor;
import net.programmierecke.radiodroid2.players.loudness.LoudnessSessionCache;
import net.programmierecke.radiodroid2.playlist.PlaylistParser;
import net.programmierecke.radiodroid2.players.selector.PlayerType;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationUuidAliases;
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;
import net.programmierecke.radiodroid2.utils.BackgroundTask;
import net.programmierecke.radiodroid2.utils.CompatUtils;
import net.programmierecke.radiodroid2.ui.StationPlaceholderUtils;
import net.programmierecke.radiodroid2.players.RadioPlayer;
import net.programmierecke.radiodroid2.recording.RecordingsManager;
import net.programmierecke.radiodroid2.recording.RunningRecordingInfo;
import net.programmierecke.radiodroid2.ui.EqualizerActivity;

import static android.content.Intent.ACTION_MEDIA_BUTTON;

public class PlayerService extends Service implements RadioPlayer.PlayerListener {

    protected static final int NOTIFY_ID = 1;
    private static final String NOTIFICATION_CHANNEL_ID = "default";

    public static final String METERED_CONNECTION_WARNING_KEY = "warn_no_wifi";

    public static final String PLAYER_SERVICE_CONNECTION_TYPE_CHANGED = "net.programmierecke.radiodroid2.connection_type_changed";
    public static final String PLAYER_SERVICE_CONNECTION_TYPE_EXTRA = "connection_type";

    public static final String PLAYER_SERVICE_NO_NOTIFICATION_EXTRA = "no_notification";

    public static final String PLAYER_SERVICE_TIMER_UPDATE = "net.programmierecke.radiodroid2.timerupdate";
    public static final String PLAYER_SERVICE_TIMER_FINISHED = "net.programmierecke.radiodroid2.timerfinished";
    public static final String PLAYER_SERVICE_META_UPDATE = "net.programmierecke.radiodroid2.metaupdate";

    public static final String PLAYER_SERVICE_STATE_CHANGE = "net.programmierecke.radiodroid2.statechange";
    public static final String PLAYER_SERVICE_STATE_EXTRA_KEY = "state";

    public static final String PLAYER_SERVICE_BOUND = "net.programmierecke.radiodroid2.playerservicebound";

    // 外部自动化入口（PlayStationActivity）转发的命令，属于对外稳定接口
    public static final String ACTION_EXTERNAL_PLAY_STATION = "com.xueshi86.radiodroid3.action.PLAY_STATION";
    public static final String ACTION_EXTERNAL_PAUSE = "com.xueshi86.radiodroid3.action.PAUSE";
    public static final String ACTION_EXTERNAL_STOP = "com.xueshi86.radiodroid3.action.STOP";
    public static final String EXTRA_EXTERNAL_STATION_UUID = "station_uuid";

    private final String TAG = "PLAY";

    private final String ACTION_PAUSE = "pause";
    private final String ACTION_RESUME = "resume";
    private final String ACTION_SKIP_TO_NEXT = "next";
    private final String ACTION_SKIP_TO_PREVIOUS = "previous";
    private final String ACTION_STOP = "stop";

    // 最近一次实际播放的电台及其来源列表，用于服务重启后恢复切台队列（Issue #57）
    private static final String PREF_LAST_STATION_UUID = Utils.PREF_LAST_PLAYED_STATION_UUID;
    private static final String PREF_LAST_QUEUE_SOURCE = Utils.PREF_LAST_PLAYED_QUEUE_SOURCE;
    private static final String QUEUE_SOURCE_FAVORITES = Utils.QUEUE_SOURCE_FAVORITES;
    private static final String QUEUE_SOURCE_HISTORY = Utils.QUEUE_SOURCE_HISTORY;
    private static final String QUEUE_SOURCE_OTHER = Utils.QUEUE_SOURCE_OTHER;

    // 上一台/下一台去抖：冷启动时系统可能同时通过 MediaSession 回调和媒体键广播
    // 投递同一次切换请求，导致连跳两台（Issue #57）
    private final Object skipDebounceLock = new Object();
    private long lastSkipNextHandledAt = 0L;
    private long lastSkipPreviousHandledAt = 0L;
    private static final long SKIP_DEBOUNCE_MS = 300L;

    private static final float FULL_VOLUME = 100f;

    /**
     * 短暂失焦时的闪避音量。
     *
     * 音量滑杆现在是 dB 线性分布（100% = 0dB），因此这里的数值要按 dB 读：
     * 65% ≈ −12dB，与广播/通话场景常见的闪避深度一致。
     * 旧值是 40，那是按旧指数曲线（40% ≈ −1.2dB）选的，换算到新曲线等于 −20dB，
     * 会把提示音期间的电台压得几乎听不见。
     */
    private static final float DUCK_VOLUME = 65f;

    private BroadcastReceiver volumeChangeReceiver;

    private SharedPreferences sharedPref;
    private SharedPreferences.OnSharedPreferenceChangeListener preferenceChangeListener;

    /**
     * 响度均衡开关切换后的播放器重建任务。
     *
     * <p>是否挂响度处理器由 `RadioRenderersFactory` 在**创建播放器时**决定，运行中的播放器
     * 无法追加处理器。若开关切到"开"却不重建，本台会处于"开关已开、日志已打、实际零效果"
     * 的状态，必须切一次台才生效——静默失效，最难发现。因此开关变化时用同一台重走一次
     * 播放流程（`playRemote` 会新建 ExoPlayer 并按最新偏好装配音频链）。
     *
     * <p>去抖 250ms：连续拨动开关只重建一次，且以最终状态为准。
     */
    private final Runnable loudnessChainRebuildRunnable = new Runnable() {
        @Override
        public void run() {
            if (currentStation == null || currentIsAlarm || radioPlayer == null) {
                return;
            }
            Log.i("PlayerService", "Loudness toggle: rebuilding player to apply audio chain change");
            playCurrentStation(false);
        }
    };

    private TrackHistoryRepository trackHistoryRepository;

    private Context itsContext;
    private Handler handler;

    private DataRadioStation currentStation;

    // 本次点播来源列表快照（按用户点击时界面的显示顺序）。收藏页面点播就按收藏顺序、
    // 历史/本地/排行/搜索等列表同理；为空时回退到收藏/历史（见 resolveQueue）。
    private List<DataRadioStation> playbackQueue;
    @Nullable
    private String playbackQueueSource;

    // 闹钟播放时的音量渐增参数（直接控制系统音量）
    private boolean currentIsAlarm = false;
    private boolean alarmFadeApplied = false;
    private int alarmStartVolume = 1;
    private int alarmTargetVolume = 50;
    private int alarmFadeDurationMs = 30000;

    // 闹钟播放时保存/恢复系统音量
    private int savedSystemVolume = -1;
    private boolean alarmVolumeOverride = false;
    // 闹钟期间应用层（播放器）增益 0~1。渐增在此层完成：浮点精度不受系统粗档位限制，
    // 即使手机只有 13~15 档，也能平滑渐变且 24% 与 29% 听感不同。
    private float alarmAppGain = 1.0f;
    /**
     * 闹钟音量会话代次。每次 start/stop 递增。
     * 渐增 Runnable 捕获创建时的 session，执行时若 session 已过期则丢弃，
     * 避免 binder 线程 stop 与主线程 fade 竞态导致音量被再次抬高。
     */
    private volatile int alarmVolumeSession = 0;
    // 系统音量渐增用的定时任务
    private final List<Runnable> alarmFadeTasks = new java.util.ArrayList<>();

    private BitmapDrawable radioIcon;
    /** 当前 radioIcon 对应的电台 UUID，用于切台时判断是否需要先替换为占位图。 */
    private String radioIconStationUuid;
    /** 已安排过图标补试的电台 UUID：每个电台只补试一次，避免无图标电台反复重试。 */
    private String iconRetryUuid;

    private RadioPlayer radioPlayer;

    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private MediaSessionCompat mediaSession;
    /** 投放模式下把系统音量键路由到音箱音量，而不是手机媒体音量。 */
    private VolumeProviderCompat dlnaVolumeProvider;
    private PowerManager powerManager;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    private BecomingNoisyReceiver becomingNoisyReceiver = new BecomingNoisyReceiver();
    private AudioDeviceMonitor audioDeviceMonitor;
    private ConnectivityChecker connectivityChecker = new ConnectivityChecker();

    private android.media.audiofx.Equalizer serviceEqualizer;
    private android.media.audiofx.BassBoost serviceBassBoost;
    // 均衡器 attach 的 audio session id，用于复用判断（同一 session 不重建，
    // 避免 Android 5.x 上反复 attach/detach AudioEffect 触发 DSP 效果链瞬态爆音）
    private int serviceEqualizerSessionId = -1;
    private boolean eqActivityOpen = false;

    private final BroadcastReceiver eqActivityReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (EqualizerActivity.ACTION_EQ_ACTIVITY_OPENED.equals(action)) {
                eqActivityOpen = true;
                releaseServiceEqualizer();
            } else if (EqualizerActivity.ACTION_EQ_ACTIVITY_CLOSED.equals(action)) {
                eqActivityOpen = false;
                if (radioPlayer != null) {
                    int sessionId = radioPlayer.getAudioSessionId();
                    if (sessionId != 0) {
                        applyEqualizerSettings(sessionId);
                    }
                }
            }
        }
    };

    private PauseReason pauseReason = PauseReason.NONE;

    // ---- DLNA 远程输出（投放）模式 ----
    /** 投放中：本地播放器已停止，通知与 MediaSession 由 DlnaManager 的实际状态驱动。 */
    private volatile boolean remoteDlnaMode = false;
    private volatile boolean remoteDlnaPlaying = false;
    private String remoteDlnaDeviceName;

    private int lastErrorFromPlayer = -1;

    private ToneGenerator toneGenerator;
    private Runnable toneGeneratorStopRunnable;

    private CountDownTimer timer;
    private long seconds = 0;
    /**
     * 定时结束时刻（SystemClock.elapsedRealtime()；0 = 无定时）。
     * 剩余秒数按此值实时计算，避免 CountDownTimer tick 延迟导致 UI 倒计时滞后。
     */
    private volatile long timerEndElapsedRealtime = 0;

    private StreamLiveInfo liveInfo = new StreamLiveInfo(null);
    private ShoutcastInfo streamInfo;

    private boolean isHls = false;

    private long lastPlayStartTime = 0;
    private long totalPlayTimeAccumulatedMillis = 0;
    private long currentPlayingSessionStart = 0;
    private volatile boolean playStateIsPlaying = false;

    // 外部播放命令代次：连续命令只允许最新请求生效，PAUSE/STOP 也会作废未完成的查询
    private int externalPlayRequestSeq = 0;
    private volatile boolean serviceDestroyed = false;

    // ---- 电台累计收听统计（Issue #58 用户建议第 3 点）----
    /** 持久化收听统计管理器（默认 SharedPreferences，随设置导出/备份） */
    private net.programmierecke.radiodroid2.ListenStatsManager listenStatsManager;
    /** 当前会话的起始时刻（SystemClock.elapsedRealtime()；0 = 无未结算会话）。 */
    private volatile long listenStatsSessionStart = 0;
    /** 会话归属电台（uuid/名称/图标，结算时写入统计；uuid 供 UI 按电台取实时时长）。 */
    private volatile String listenStatsStationUuid = null;
    private String listenStatsStationName = null;
    private String listenStatsStationIcon = null;
    /** 周期落盘任务：播放中每 60s 结算一次，服务被杀最多丢 60 秒 */
    private Runnable listenStatsFlushRunnable;
    private static final long LISTEN_STATS_FLUSH_INTERVAL_MS = 60 * 1000;
    /**
     * 单次结算时长上限（24h）：正常每 60s 结算一次，超出即视为异常（主线程长时间阻塞等），
     * 防止一次结算把累计时长写成不合理的大值。
     */
    private static final long LISTEN_STATS_MAX_DELTA_MS = 24L * 60 * 60 * 1000;
    /**
     * 本次播放会话是否已完成“静音→均衡器附着→音量渐入”初始化。
     * ExoPlayer 对同一会话可能连续通知多次 Playing（STATE_READY 回调与
     * setPlayWhenReady 后的手动回调共两条路径）。用它避免重复初始化导致在
     * 播放过程中释放+重建 AudioEffect，触发 DSP 效果链重配置而产生爆音。
     */
    private boolean eqAndFadeInitialized = false;

    /**
     * 最近一次发出 OPEN_AUDIO_EFFECT_CONTROL_SESSION 的 audioSessionId（0=无）。
     * 用于效果会话广播去抖：同一 session 的缓冲抖动/暂停恢复不重复发 OPEN/CLOSE，
     * 避免三星 SoundAlive 等系统效果链反复 attach/detach 在 Android 5.x 上
     * 触发 AudioFlinger 效果链重配置产生全幅 DSP 瞬态爆音（应用层静音无法阻挡）。
     */
    private int lastEffectSessionId = 0;

    // ---- 响度均衡（按电台实测 LUFS，只衰减；全部状态只活在本次运行内） ----
    /**
     * 轮询间隔：测量块本身是 100ms 一步，这里 250ms 取一次即可。
     * 首次校准按 8dB/s 走，250ms 一步 2dB，最坏 -4→-12dB 也在 1 秒内到位。
     */
    private static final long LOUDNESS_TICK_INTERVAL_MS = 250;

    /** 响度开关切换后到重建播放器的延迟，用于合并连点。 */
    private static final long LOUDNESS_CHAIN_REBUILD_DELAY_MS = 250;

    private final LoudnessGainController loudnessController = new LoudnessGainController();
    /** 本次运行内的测量记忆（不落盘）。 */
    private final LoudnessSessionCache loudnessSession = new LoudnessSessionCache();
    private boolean loudnessLevelingEnabled = false;
    private long lastLoudnessTickMs = 0L;
    /** 上一台实际生效的增益（dB）；NaN 表示本次运行还没播过带均衡的电台。 */
    private double lastAppliedLoudnessGainDb = Double.NaN;
    /** 上次打印调整日志时的增益，用于抑制重复日志（变化 ≥0.5dB 才打一条）。 */
    private double lastLoudnessLogGainDb = Double.NaN;

    /**
     * 响度跟踪循环：读实测积分响度与峰值 → 限速逼近目标增益（提升量受峰值余量约束）
     * → 应用到音频处理器 → 把测量结果记进会话记忆（够长的读数才记）。
     */
    private final Runnable loudnessTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!loudnessLevelingEnabled || currentStation == null) {
                return;
            }

            final long now = SystemClock.elapsedRealtime();
            final double elapsedSeconds = lastLoudnessTickMs == 0L ? 0.0 : (now - lastLoudnessTickMs) / 1000.0;
            lastLoudnessTickMs = now;

            final String stationUuid = currentStation.StationUuid;
            // 切台时旧播放器延迟 100ms 释放，此窗口内的读数属于上一台，必须丢弃
            if (stationUuid == null || !stationUuid.equals(LoudnessMonitor.INSTANCE.sessionStationUuid())) {
                handler.postDelayed(this, LOUDNESS_TICK_INTERVAL_MS);
                return;
            }

            final Float integrated = LoudnessMonitor.INSTANCE.integratedLufs();
            final Float peak = LoudnessMonitor.INSTANCE.peakDbfs();
            loudnessController.update(
                    integrated != null ? integrated.doubleValue() : null,
                    peak != null ? peak.doubleValue() : null,
                    elapsedSeconds);
            applyLoudnessGainToPlayer();

            // 诊断：增益每变化 0.5dB 以上打一条，真机上据此确认「是否真的在提升/衰减」
            // 以及提升量是否被峰值余量卡住（release 未混淆，adb logcat -s PlayerService 可直接读）
            final double gainDb = loudnessController.getCurrentGainDb();
            if (Double.isNaN(lastLoudnessLogGainDb)
                    || Math.abs(gainDb - lastLoudnessLogGainDb) >= 0.5) {
                lastLoudnessLogGainDb = gainDb;
                Log.i("PlayerService", "Loudness adjust: lufs=" + integrated + ", peak=" + peak
                        + ", gain=" + gainDb + "dB, factor=" + LoudnessGainController.dBToFactor(gainDb)
                        + ", calibrated=" + loudnessController.isCalibrated());
            }

            // 够长的读数才写进会话记忆：不足门限时 putLufs 自己会忽略
            loudnessSession.putLufs(stationUuid, currentStation.StreamUrl,
                    integrated != null ? integrated : Float.NaN,
                    LoudnessMonitor.INSTANCE.measuredSeconds(),
                    peak != null ? peak : Float.NaN);

            handler.postDelayed(this, LOUDNESS_TICK_INTERVAL_MS);
        }
    };

    private boolean notificationIsActive = false;

    final int pendingIntentFlag =  Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;

    void sendBroadCast(String action) {
        Intent local = new Intent();
        local.setAction(action);
        LocalBroadcastManager.getInstance(itsContext).sendBroadcast(local);
    }

    private final IPlayerService.Stub itsBinder = new IPlayerService.Stub() {
        // This method exist because we need to set information about current radio station
        // and then use it in playerFragment when MPD player is working.
        public void SetStation(DataRadioStation station) {
            PlayerService.this.setStation(station);
        }

        public void SetAlarmFade(int startVolume, int targetVolume, int durationMs) throws RemoteException {
            PlayerService.this.setAlarmFade(startVolume, targetVolume, durationMs);
        }

        public void SkipToNext() throws RemoteException {
            PlayerService.this.next();
        }

        public void SkipToPrevious() throws RemoteException {
            PlayerService.this.previous();
        }

        public void Play(boolean isAlarm) throws RemoteException {
            PlayerService.this.playCurrentStation(isAlarm);
        }

        public void Pause(PauseReason pauseReason) throws RemoteException {
            PlayerService.this.pause(pauseReason);
        }

        public void Resume() throws RemoteException {
            PlayerService.this.resume();
        }

        public void Stop() throws RemoteException {
            PlayerService.this.stop();
        }

        @Override
        public void addTimer(int secondsAdd) throws RemoteException {
            PlayerService.this.addTimer(secondsAdd);
        }

        @Override
        public void clearTimer() throws RemoteException {
            PlayerService.this.clearTimer();
        }

        @Override
        public long getTimerSeconds() throws RemoteException {
            return PlayerService.this.getTimerSeconds();
        }

        @Override
        public String getCurrentStationID() throws RemoteException {
            return currentStation != null ? currentStation.StationUuid : null;
        }

        @Override
        public DataRadioStation getCurrentStation() throws RemoteException {
            return currentStation;
        }

        @Override
        public StreamLiveInfo getMetadataLive() throws RemoteException {
            return PlayerService.this.liveInfo;
        }

        @Override
        public ShoutcastInfo getShoutcastInfo() throws RemoteException {
            return streamInfo;
        }

        @Override
        public MediaSessionCompat.Token getMediaSessionToken() throws RemoteException {
            return PlayerService.this.mediaSession.getSessionToken();
        }

        @Override
        public boolean getIsHls() throws RemoteException {
            return isHls;
        }

        @Override
        public boolean isPlaying() throws RemoteException {
            if (remoteDlnaMode) {
                return remoteDlnaPlaying;
            }
            return radioPlayer.isPlaying();
        }

        @Override
        public PlayState getPlayerState() throws RemoteException {
            return radioPlayer.getPlayState();
        }

        @Override
        public void startRecording() throws RemoteException {
            if (remoteDlnaMode) {
                // 本地没有音频流可录
                toastOnUi(R.string.dlna_recording_not_supported);
                return;
            }
            if (radioPlayer != null) {
                RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
                RecordingsManager recordingsManager = radioDroidApp.getRecordingsManager();

                recordingsManager.record(PlayerService.this, radioPlayer);

                sendBroadCast(PLAYER_SERVICE_META_UPDATE);
            }
        }

        @Override
        public void stopRecording() throws RemoteException {
            if (radioPlayer != null) {
                RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
                RecordingsManager recordingsManager = radioDroidApp.getRecordingsManager();

                recordingsManager.stopRecording(radioPlayer);

                sendBroadCast(PLAYER_SERVICE_META_UPDATE);
            }
        }

        @Override
        public boolean isRecording() throws RemoteException {
            return radioPlayer != null && radioPlayer.isRecording();
        }

        @Override
        public String getCurrentRecordFileName() throws RemoteException {
            if (radioPlayer != null) {
                RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
                RecordingsManager recordingsManager = radioDroidApp.getRecordingsManager();

                RunningRecordingInfo info = recordingsManager.getRecordingInfo(radioPlayer);
                if (info != null) {
                    return info.getFileName();
                }
            }
            return null;
        }

        @Override
        public long getTransferredBytes() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.getCurrentPlaybackTransferredBytes();
            }
            return 0;
        }

        @Override
        public long getBufferedSeconds() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.getBufferedSeconds();
            }
            return 0;
        }

        @Override
        public int getAdaptiveQuality() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.getAdaptiveQualityCode();
            }
            return 0;
        }

        @Override
        public int getAdaptiveReason() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.getAdaptiveReasonCode();
            }
            return 0;
        }

        @Override
        public boolean isAdaptivePulseActive() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.isAdaptivePulseActive();
            }
            return false;
        }

        @Override
        public int getAdaptiveCushionProgressMs() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.getAdaptiveCushionProgressMs();
            }
            return 0;
        }

        @Override
        public int getAdaptiveCushionTargetMs() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.getAdaptiveCushionTargetMs();
            }
            return 0;
        }

        @Override
        public void seekToLiveEdge() throws RemoteException {
            if (radioPlayer != null) {
                radioPlayer.seekToLiveEdge();
            }
        }

        @Override
        public long getLastPlayStartTime() throws RemoteException {
            return lastPlayStartTime;
        }

        @Override
        public PauseReason getPauseReason() throws RemoteException {
            return PlayerService.this.pauseReason;
        }

        @Override
        public void enableMPD(String hostname, int port) throws RemoteException {
            if (radioPlayer != null) {
                // radioPlayer.enableMPDPlayer(hostname, port);
            }
        }

        @Override
        public void disableMPD() throws RemoteException {
            if (radioPlayer != null) {
                // radioPlayer.disableMPDPlayer();
            }
        }

        @Override
        public void EnterDlnaPlayback(DataRadioStation station, String deviceName) throws RemoteException {
            PlayerService.this.enterDlnaPlayback(station, deviceName);
        }

        @Override
        public void UpdateDlnaPlaybackState(boolean playing) throws RemoteException {
            PlayerService.this.updateDlnaPlaybackState(playing);
        }

        @Override
        public void UpdateDlnaLiveInfo(StreamLiveInfo liveInfo) throws RemoteException {
            PlayerService.this.updateDlnaLiveInfo(liveInfo);
        }

        @Override
        public void ExitDlnaPlayback() throws RemoteException {
            PlayerService.this.exitDlnaPlayback();
        }

        @Override
        public boolean isRemoteDlnaPlayback() throws RemoteException {
            return PlayerService.this.remoteDlnaMode;
        }

        @Override
        public String getRemoteDeviceName() throws RemoteException {
            return PlayerService.this.remoteDlnaDeviceName;
        }

        @Override
        public boolean isNotificationActive() throws RemoteException {
            return PlayerService.this.notificationIsActive;
        }

        @Override
        public int getAudioSessionId() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.getAudioSessionId();
            }
            return 0;
        }

        @Override
        public long getTotalPlayTime() throws RemoteException {
            long total = totalPlayTimeAccumulatedMillis;
            if (playStateIsPlaying && currentPlayingSessionStart > 0) {
                total += System.currentTimeMillis() - currentPlayingSessionStart;
            }
            return total / 1000;
        }

        @Override
        public long getStationListenExtraMillis(String stationUuid) throws RemoteException {
            // 当前电台本次收听会话中尚未落盘的部分，UI 用于实时走动显示。
            // 用单调时钟计算，避免系统时间被调整时显示值跳变；
            // 必须校验 uuid，否则查看非播放电台时会把当前会话时长加到别的电台头上。
            if (playStateIsPlaying && listenStatsSessionStart > 0
                    && stationUuid != null && stationUuid.equals(listenStatsStationUuid)) {
                return clampListenStatsDelta(SystemClock.elapsedRealtime() - listenStatsSessionStart);
            }
            return 0;
        }
    };

    private MediaSessionCompat.Callback mediaSessionCallback = null;

    private AudioManager.OnAudioFocusChangeListener afChangeListener =
            new AudioManager.OnAudioFocusChangeListener() {
                public void onAudioFocusChange(int focusChange) {
                    if (radioPlayer == null || !radioPlayer.isLocal()) {
                        return;
                    }

                    // 闹钟播放期间：不 duck、不因短暂失焦而静音。
                    // 音量由应用层浮点增益 alarmAppGain 平滑渐增（系统音量一次性设为目标档位），
                    // 因此这里始终恢复"当前渐增增益"，避免把渐增中途的增益强行拉回 100%。
                    if (currentIsAlarm || alarmVolumeOverride) {
                        switch (focusChange) {
                            case AudioManager.AUDIOFOCUS_GAIN:
                                if (pauseReason == PauseReason.FOCUS_LOSS_TRANSIENT) {
                                    enableMediaSession();
                                    resume();
                                }
                                radioPlayer.setVolumeLinear(alarmAppGain);
                                break;
                            case AudioManager.AUDIOFOCUS_LOSS:
                                // 永久失焦仍暂停（例如用户切到其他强占媒体的应用）
                                if (radioPlayer.isPlaying()) {
                                    pause(PauseReason.FOCUS_LOSS);
                                }
                                break;
                            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                                // 闹钟不 duck、不暂停短暂失焦，避免“无声播放”
                                radioPlayer.setVolumeLinear(alarmAppGain);
                                break;
                        }
                        return;
                    }

                    switch (focusChange) {
                        case AudioManager.AUDIOFOCUS_GAIN:

                            if (pauseReason == PauseReason.FOCUS_LOSS_TRANSIENT) {
                                enableMediaSession();
                                resume();
                            }

                            // 仅在播放已真正开始时做 DUCK→FULL 恢复渐入。
                            // 播放刚启动时（还在缓冲/初始化）请求焦点获得的 GAIN 回调
                            // 若立即把音量拉到 DUCK_VOLUME，会与 applyEqualizerAndFadeIn
                            // 的“静音→渐入”竞争，造成起始瞬间音量突增。
                            if (playStateIsPlaying) {
                                // 渐变恢复到满音量，避免瞬间音量突增
                                fadeInVolume(radioPlayer, DUCK_VOLUME, FULL_VOLUME, 200);
                            }
                            break;
                        case AudioManager.AUDIOFOCUS_LOSS:

                            if (radioPlayer.isPlaying()) {
                                pause(PauseReason.FOCUS_LOSS);
                            }

                            break;
                        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:

                            if (radioPlayer.isPlaying()) {
                                pause(PauseReason.FOCUS_LOSS_TRANSIENT);
                            }

                            break;
                        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                            if (BuildConfig.DEBUG)

                            // 渐变降低到duck音量
                            fadeInVolume(radioPlayer, FULL_VOLUME, DUCK_VOLUME, 100);
                            break;
                    }
                }
            };

    private ConnectivityChecker.ConnectivityCallback connectivityCallback = new ConnectivityChecker.ConnectivityCallback() {
        @Override
        public void onConnectivityChanged(boolean connected, ConnectivityChecker.ConnectionType connectionType) {
            sendConnectionTypeChangedBroadcast(connectionType);
        }
    };

    private long getTimerSeconds() {
        long end = timerEndElapsedRealtime;
        if (end <= 0) {
            return 0;
        }
        long remainingMillis = end - SystemClock.elapsedRealtime();
        return remainingMillis <= 0 ? 0 : (remainingMillis + 999) / 1000;
    }

    private void clearTimer() {
        boolean hadTimer = timer != null || seconds > 0 || timerEndElapsedRealtime > 0;
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
        seconds = 0;
        timerEndElapsedRealtime = 0;
        if (hadTimer) {
            sendBroadCast(PLAYER_SERVICE_TIMER_UPDATE);
        }
    }

    private void addTimer(int secondsAdd) {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }

        // 以单调时钟算出的当前剩余秒数叠加，避免 tick 延迟时累加值偏大
        seconds = getTimerSeconds() + secondsAdd;
        timerEndElapsedRealtime = SystemClock.elapsedRealtime() + seconds * 1000L;

        timer = new CountDownTimer(seconds * 1000, 1000) {
            public void onTick(long millisUntilFinished) {
                seconds = millisUntilFinished / 1000;

                sendBroadCast(PLAYER_SERVICE_TIMER_UPDATE);
            }

            public void onFinish() {
                // 先归零再停止：否则 UI 可能停在最后一秒（如 0:01）无法恢复按钮
                seconds = 0;
                timerEndElapsedRealtime = 0;
                timer = null;
                sendBroadCast(PLAYER_SERVICE_TIMER_UPDATE);

                stop();

                // 发送定时器完成广播
                sendBroadCast(PLAYER_SERVICE_TIMER_FINISHED);
            }
        }.start();

        // 立即通知 UI：胶囊应在开始定时后马上出现，而不是等第一次 tick
        sendBroadCast(PLAYER_SERVICE_TIMER_UPDATE);
    }

    @Override
    public IBinder onBind(Intent arg0) {
        return itsBinder;
    }

    private HeadsetConnectionReceiver dynamicHeadsetReceiver;

    @Override
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    public void onCreate() {
        super.onCreate();

        sharedPref = PreferenceManager.getDefaultSharedPreferences(this);

        handler = new Handler(getMainLooper());

        listenStatsManager = ((RadioDroidApp) getApplication()).getListenStatsManager();
        listenStatsFlushRunnable = new Runnable() {
            @Override
            public void run() {
                // 播放中周期性把未结算时长落盘，服务被杀最多丢一个周期
                if (listenStatsSessionStart > 0 && listenStatsStationUuid != null) {
                    final long now = SystemClock.elapsedRealtime();
                    listenStatsManager.addMillis(listenStatsStationUuid, listenStatsStationName,
                            listenStatsStationIcon, clampListenStatsDelta(now - listenStatsSessionStart));
                    listenStatsSessionStart = now;
                    handler.postDelayed(this, LISTEN_STATS_FLUSH_INTERVAL_MS);
                }
            }
        };

        itsContext = this;
        timer = null;
        powerManager = (PowerManager) itsContext.getSystemService(Context.POWER_SERVICE);
        audioManager = (AudioManager) itsContext.getSystemService(Context.AUDIO_SERVICE);
        radioIcon = ((BitmapDrawable) ResourcesCompat.getDrawable(getResources(), R.drawable.ic_launcher, null));

        radioPlayer = new RadioPlayer(PlayerService.this);
        radioPlayer.setPlayerListener(this);
        loudnessLevelingEnabled = sharedPref.getBoolean("settings_loudness_leveling", false);
        purgeLegacyLoudnessProfiles();

        preferenceChangeListener = new SharedPreferences.OnSharedPreferenceChangeListener() {
            @Override
            public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
                if ("settings_loudness_leveling".equals(key)) {
                    loudnessLevelingEnabled = sharedPreferences.getBoolean(key, false);
                    handler.removeCallbacks(loudnessChainRebuildRunnable);
                    if (currentStation != null && !currentIsAlarm) {
                        if (radioPlayer != null && radioPlayer.isPlaying()) {
                            // 正在播放：必须重建播放器才能换掉整条音频链（详见字段注释）。
                            // 关闭时同样要重建——否则残留的响度处理器会继续压/提音量。
                            handler.postDelayed(loudnessChainRebuildRunnable,
                                    LOUDNESS_CHAIN_REBUILD_DELAY_MS);
                        } else {
                            // 未在播放：resume() 会走 playWithoutWarnings 整台重建，这里只需同步状态
                            prepareLoudnessForStation(false);
                        }
                    } else {
                        applyLoudnessGainToPlayer();
                    }
                }
            }
        };
        sharedPref.registerOnSharedPreferenceChangeListener(preferenceChangeListener);

        mediaSessionCallback = new MediaSessionCallback(this, itsBinder);

        mediaSession = new MediaSessionCompat(getBaseContext(), getBaseContext().getPackageName());
        mediaSession.setCallback(mediaSessionCallback);
        dlnaVolumeProvider = new VolumeProviderCompat(
                VolumeProviderCompat.VOLUME_CONTROL_ABSOLUTE, 100, 50) {
            @Override
            public void onSetVolumeTo(int volume) {
                RadioDroidApp app = (RadioDroidApp) getApplication();
                if (app != null) {
                    app.getDlnaManager().setVolume(volume);
                }
                setCurrentVolume(volume);
            }

            @Override
            public void onAdjustVolume(int direction) {
                int next = Math.max(0, Math.min(100, getCurrentVolume() + direction * 10));
                onSetVolumeTo(next);
            }
        };
        // 媒体键与传输控制在 API 21+ 由系统默认启用（FLAG_HANDLES_MEDIA_BUTTONS /
        // FLAG_HANDLES_TRANSPORT_CONTROLS 已过时），外部控制器/车机蓝牙/助手可直接路由到此会话

        Intent startActivityIntent = new Intent(itsContext.getApplicationContext(), ActivityMain.class);
        mediaSession.setSessionActivity(PendingIntent.getActivity(itsContext.getApplicationContext(), 0, startActivityIntent, PendingIntent.FLAG_UPDATE_CURRENT | pendingIntentFlag));

        setMediaPlaybackState(PlaybackStateCompat.STATE_NONE);

        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        trackHistoryRepository = radioDroidApp.getTrackHistoryRepository();

        final IntentFilter eqActivityFilter = new IntentFilter();
        eqActivityFilter.addAction(EqualizerActivity.ACTION_EQ_ACTIVITY_OPENED);
        eqActivityFilter.addAction(EqualizerActivity.ACTION_EQ_ACTIVITY_CLOSED);
        // 应用内部广播，Android 13+ 必须显式指定 RECEIVER_NOT_EXPORTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(eqActivityReceiver, eqActivityFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(eqActivityReceiver, eqActivityFilter);
        }

        audioDeviceMonitor = new AudioDeviceMonitor(this);
        audioDeviceMonitor.register();

        // 监听系统音量变化：用于"音量归零自动暂停"，不再影响播放器增益
        // （增益已与系统音量解耦，只由应用内滑杆与响度补偿决定）
        registerVolumeChangeReceiver();

        NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel notificationChannel = new NotificationChannel(NOTIFICATION_CHANNEL_ID, "RadioDroid2 Player", NotificationManager.IMPORTANCE_LOW);

            // Configure the notification channel.
            notificationChannel.setDescription("Channel description");
            notificationChannel.enableLights(false);
            notificationChannel.enableVibration(false);
            notificationManager.createNotificationChannel(notificationChannel);
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // 用户划掉最近任务时，确保闹钟系统音量恢复（onDestroy 可能不被调用）
        currentIsAlarm = false;
        alarmFadeApplied = false;
        stopAlarmVolumeOverride();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        serviceDestroyed = true;
        // 服务销毁时务必先恢复系统音量，避免闹钟渐增后的 100% 残留
        currentIsAlarm = false;
        alarmFadeApplied = false;
        stopAlarmVolumeOverride();

        stop();

        settleListenStats(); // onDestroy 兜底结算：防止跳过状态回调时丢失收听时长
        if (listenStatsManager != null) {
            // apply() 只是把写入排进磁盘队列，进程紧接着被回收时可能丢失最后一次结算；
            // 服务销毁路径改为同步 commit，确保刚结算的时长已经落到磁盘。
            listenStatsManager.flushToDisk();
        }

        mediaSession.release();

        radioPlayer.destroy();

        // 兜底补发效果会话 CLOSE：stop()→Idle 通知经 handler 排队，会被下方
        // handler.removeCallbacksAndMessages 清掉而永远发不出
        if (lastEffectSessionId > 0) {
            try {
                Intent i = new Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
                i.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, lastEffectSessionId);
                i.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
                itsContext.sendBroadcast(i);
            } catch (Exception ignored) {
            }
            lastEffectSessionId = 0;
        }

        unregisterReceiver(eqActivityReceiver);
        unregisterVolumeChangeReceiver();
        if (audioDeviceMonitor != null) {
            audioDeviceMonitor.unregister();
            audioDeviceMonitor = null;
        }

        if (sharedPref != null && preferenceChangeListener != null) {
            sharedPref.unregisterOnSharedPreferenceChangeListener(preferenceChangeListener);
        }

        releaseServiceEqualizer();

        // Clean up handler to prevent memory leaks（须在音量恢复之后）
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Service could be started by external forces, e.g. when we had the last media session
        // and user presses play/pause media button.
        PlayerServiceUtil.bindService(itsContext.getApplicationContext());

        if (currentStation == null) {
            RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
            // 服务重启后按上次点播来源恢复切台队列（Issue #57）
            currentStation = Utils.getLastPlayedStation(radioDroidApp);
        }

        if (currentStation == null) {
            RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
            FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();
            currentStation = favouriteManager.getFirst();
        }

        boolean showNotification = true;
        boolean oneShotCommand = false;
        final boolean serviceWasActive = isPlaybackActive();

        if (intent != null) {
            String action = intent.getAction();
            // 媒体键若已在下方处理过，则不再交给 MediaSession 二次分发，
            // 否则服务被媒体键拉起时上一台/下一台会执行两次（Issue #57 冷启动路径）。
            boolean mediaKeyHandled = false;
            if (action != null) {
                switch (action) {
                    case ACTION_EXTERNAL_PLAY_STATION:
                        playExternalStation(intent.getStringExtra(EXTRA_EXTERNAL_STATION_UUID), serviceWasActive);
                        mediaKeyHandled = true;
                        oneShotCommand = true;
                        break;
                    case ACTION_EXTERNAL_PAUSE:
                        externalPlayRequestSeq++;
                        if (isPlaybackActive()) {
                            pause(PauseReason.USER);
                        } else {
                            stopSelf();
                        }
                        return START_NOT_STICKY;
                    case ACTION_EXTERNAL_STOP:
                        externalPlayRequestSeq++;
                        if (isPlaybackActive()) {
                            stop();
                        } else {
                            stopSelf();
                        }
                        return START_NOT_STICKY;
                    case ACTION_SKIP_TO_PREVIOUS:
                        previous();
                        break;
                    case ACTION_SKIP_TO_NEXT:
                        next();
                        break;
                    case ACTION_STOP:
                        stop();
                        return START_NOT_STICKY;
                    case ACTION_PAUSE:
                        pause(PauseReason.USER);
                        break;
                    case ACTION_RESUME:
                        resume();
                        break;
                    case ACTION_MEDIA_BUTTON:
                        KeyEvent key = CompatUtils.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent.class);
                        if (key != null && key.getAction() == KeyEvent.ACTION_UP) {
                            int keycode = key.getKeyCode();
                            switch (keycode) {
                                case KeyEvent.KEYCODE_MEDIA_PLAY:
                                    resume();
                                    mediaKeyHandled = true;
                                    break;
                                case KeyEvent.KEYCODE_MEDIA_NEXT:
                                    next();
                                    mediaKeyHandled = true;
                                    break;
                                case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                                    previous();
                                    mediaKeyHandled = true;
                                    break;
                            }
                        }
                        break;
                }
            }

            if (!mediaKeyHandled) {
                MediaButtonReceiver.handleIntent(mediaSession, intent);
            }

            showNotification = !intent.getBooleanExtra(PLAYER_SERVICE_NO_NOTIFICATION_EXTRA, false);
        }

        // It is an error for service started via Context.startForegroundService not to create
        // a notification since Android O. It must call startForeground within 5 seconds of being started.
        // Thus if we can show a notification - we always show it.
        if (showNotification && !notificationIsActive) {
            if (currentStation == null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    // On Android O+ we MUST show notification if started via startForegroundService

                    NotificationChannel channel = new NotificationChannel(NOTIFICATION_CHANNEL_ID,
                            "Temporary", NotificationManager.IMPORTANCE_DEFAULT);
                    ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).createNotificationChannel(channel);
                    Notification notification = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                            .setContentTitle("")
                            .setContentText("").build();
                    startForeground(NOTIFY_ID, notification);
                    stopForegroundCompat(true);
                } else {
                    stopSelf();
                    return START_NOT_STICKY;
                }
            } else {
                updateNotification(PlayState.Paused);
            }
        }

        // 原 JobIntentService.onStartCommand 的返回语义：服务被杀后重启并重投递 intent；
        // 外部一次性命令不应在进程重启后重放
        return oneShotCommand ? START_NOT_STICKY : START_REDELIVER_INTENT;
    }

    /**
     * 外部自动化命令：播放收藏/历史中的指定电台（不接受任意本地库电台）。
     * <p>只采用最新一次请求（{@link #externalPlayRequestSeq}），避免异步查询乱序覆盖；
     * 结果为空或电台不在收藏/历史中时给出提示并记录日志。</p>
     */
    private void playExternalStation(@Nullable String rawUuid, final boolean serviceWasActive) {
        final int requestSeq = ++externalPlayRequestSeq;
        final String uuid = rawUuid == null ? "" : rawUuid.trim();
        if (uuid.isEmpty()) {
            Log.w(TAG, "External play ignored: empty station uuid");
            toastOnUi(R.string.external_play_station_not_found);
            return;
        }

        final Context appContext = getApplicationContext();
        final RadioDroidApp app = (RadioDroidApp) getApplication();
        Log.i(TAG, "External play requested: " + uuid);
        BackgroundTask.run(() -> {
            if (app == null) {
                return null;
            }
            String resolvedUuid = StationUuidAliases.resolve(appContext, uuid);
            DataRadioStation station = app.getFavouriteManager().getById(resolvedUuid);
            if (station != null) {
                station.queue = app.getFavouriteManager();
                return station;
            }
            station = app.getHistoryManager().getById(resolvedUuid);
            if (station != null) {
                station.queue = app.getHistoryManager();
            }
            return station;
        }, station -> {
            if (serviceDestroyed || requestSeq != externalPlayRequestSeq) {
                Log.i(TAG, "External play superseded or cancelled: seq=" + requestSeq);
                return;
            }
            if (station == null) {
                Log.w(TAG, "External play: station not found in favourites/history: " + uuid);
                toastOnUi(R.string.external_play_station_not_found);
                if (!serviceWasActive) {
                    stop();
                    stopSelf();
                }
                return;
            }
            if (!remoteDlnaMode && playStateIsPlaying && currentStation != null
                    && station.StationUuid != null
                    && station.StationUuid.equals(currentStation.StationUuid)) {
                Log.i(TAG, "External play: already playing " + station.Name);
                return;
            }
            Log.i(TAG, "External play: playing " + station.Name);
            setStation(station);
            playCurrentStation(false);
        });
    }

    private boolean isPlaybackActive() {
        return playStateIsPlaying || notificationIsActive || remoteDlnaMode || remoteDlnaPlaying;
    }

    private void playWithoutWarnings(DataRadioStation station) {
        // 上一台/下一台切换：保持本次点播来源列表不变，不能走 setStation 重新取快照
        this.currentStation = station;
        playCurrentStation(false);
    }

    public void setStation(DataRadioStation station) {
        PlayerServiceUtil.QueueSnapshot snapshot = PlayerServiceUtil.takePlaybackQueue(station);
        this.playbackQueue = snapshot != null ? snapshot.stations : null;
        this.playbackQueueSource = snapshot != null ? snapshot.source : null;
        this.currentStation = station;
    }

    /**
     * 记录最近一次实际播放的电台及其来源列表。
     * 冷启动恢复 currentStation 时，历史记录会从 JSON 反序列化并把 queue 重新绑定为 HistoryManager，
     * 若不记录来源，通知栏/车机的上一台、下一台会退化为按播放历史切换（Issue #57）。
     * 来源以 resolveQueue() 实际使用的列表为准：点播收藏、搜索结果等对象即使 queue 未标记
     * 或标记过期，也与运行时的切台顺序保持一致。
     */
    private void recordPlaySource(DataRadioStation station) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        if (station == null || station.StationUuid == null || radioDroidApp == null || sharedPref == null) {
            return;
        }

        String source = QUEUE_SOURCE_OTHER;
        if (playbackQueue != null && playbackQueueSource != null) {
            // 点播时已明确记录来源（收藏/历史/其他列表），直接沿用
            source = playbackQueueSource;
        } else {
            StationSaveManager queue = resolveQueue();
            if (queue == radioDroidApp.getFavouriteManager()) {
                source = QUEUE_SOURCE_FAVORITES;
            } else if (queue == radioDroidApp.getHistoryManager()) {
                source = QUEUE_SOURCE_HISTORY;
            }
        }

        sharedPref.edit()
                .putString(PREF_LAST_STATION_UUID, station.StationUuid)
                .putString(PREF_LAST_QUEUE_SOURCE, source)
                .apply();
    }

    /**
     * 解析上一台/下一台的遍历列表（未携带点播列表快照时的兜底）。
     * 正常点播会由 {@link #neighbourFromPlaybackQueue(boolean)} 按界面列表顺序切换；
     * 服务重启、外部控制器等没有快照的场景，才回退到包含该电台的收藏/历史列表。
     */
    private StationSaveManager resolveQueue() {
        if (currentStation == null || currentStation.StationUuid == null) {
            return null;
        }

        if (currentStation.queue != null) {
            return currentStation.queue;
        }

        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        if (radioDroidApp != null) {
            FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();
            if (favouriteManager.getById(currentStation.StationUuid) != null) {
                return favouriteManager;
            }

            HistoryManager historyManager = radioDroidApp.getHistoryManager();
            if (historyManager.getById(currentStation.StationUuid) != null) {
                return historyManager;
            }
        }

        return null;
    }

    private void setAlarmFade(int startVolume, int targetVolume, int durationMs) {
        this.alarmStartVolume = Math.max(1, Math.min(100, startVolume));
        this.alarmTargetVolume = Math.max(1, Math.min(100, targetVolume));
        this.alarmFadeDurationMs = Math.max(0, durationMs);
    }

    public void playCurrentStation(final boolean isAlarm) {
        if (currentStation == null) {
            return;
        }

        if (remoteDlnaMode) {
            RadioDroidApp app = (RadioDroidApp) getApplication();
            DlnaManager dlnaManager = app != null ? app.getDlnaManager() : null;
            final DlnaDevice device = dlnaManager != null ? dlnaManager.getCurrentDevice() : null;
            final DataRadioStation station = currentStation;
            if (!isAlarm && device != null) {
                // 投放中换了电台：把新电台投到当前音箱，而不是继续让音箱放旧流
                handler.post(() -> PlayStationTask.playDLNA(station, itsContext, device).run());
                return;
            }
            // 闹钟必须在本机响；音箱也已不可用时退出投放，按本地播放处理
            if (dlnaManager != null) {
                dlnaManager.stop();
            } else {
                exitDlnaPlayback();
            }
            // 退出投放可能被投递到主线程，等它完成后再启动本地播放，避免通知/前台状态互相覆盖
            handler.post(() -> {
                if (remoteDlnaMode) {
                    exitDlnaPlayback();
                }
                playCurrentStation(isAlarm);
            });
            return;
        }

        recordPlaySource(currentStation);

        currentIsAlarm = isAlarm;
        alarmFadeApplied = false;

        prepareLoudnessForStation(isAlarm);

        if (Utils.shouldLoadIcons(itsContext))
            downloadRadioIcon();

        int result = acquireAudioFocus();
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            // Start playback.
            enableMediaSession();

            liveInfo = new StreamLiveInfo(null);
            streamInfo = null;

            acquireWakeLockAndWifiLock();

            final DataRadioStation stationToPlay = currentStation;
            if (stationToPlay.StreamUrl != null && PlaylistParser.isPlaylistUrl(stationToPlay.StreamUrl)) {
                resolvePlaylistAndPlay(stationToPlay, isAlarm);
            } else {
                radioPlayer.play(currentStation, isAlarm);
            }
        }
    }

    /**
     * 按当前电台准备响度增益。
     *
     * 三种起步方式，优先级从高到低：
     * 1. 本次运行已测过这个台 → 直接到位（[LoudnessGainController#snapTo]），零渐变；
     * 2. 没测过 → 从**上一台实际生效的增益**起步，
     *    比固定猜 -4dB 更接近，开台那一下的跳变更小；
     * 3. 本次运行还没播过带均衡的电台 → 用保守的 [LoudnessGainController#INITIAL_GAIN_DB]。
     *
     * 起步之后边测边按首次校准档（8dB/s）在约 1 秒内到位，随后降为 1dB/s 慢速跟踪。
     * 闹钟播放不参与响度均衡——响铃需要足够音量，不该被衰减。
     */
    private void prepareLoudnessForStation(boolean isAlarm) {
        loudnessLevelingEnabled = sharedPref.getBoolean("settings_loudness_leveling", false);
        lastLoudnessTickMs = 0L;
        lastLoudnessLogGainDb = Double.NaN;   // 切台后第一条调整日志必打

        final boolean applyForThisStation = loudnessLevelingEnabled && !isAlarm && currentStation != null;
        Float rememberedLufs = null;
        Float rememberedPeak = null;
        if (applyForThisStation) {
            rememberedLufs = loudnessSession.lufs(currentStation.StationUuid, currentStation.StreamUrl);
            rememberedPeak = loudnessSession.peakDbfs(currentStation.StationUuid, currentStation.StreamUrl);
            if (rememberedLufs != null) {
                loudnessController.snapTo(rememberedLufs.doubleValue(),
                        rememberedPeak != null ? rememberedPeak.doubleValue() : null);
            } else {
                loudnessController.reset(startGainForNewStation());
            }
        } else {
            loudnessController.reset();
        }
        // 诊断：真机上据此确认起步值来源（本次运行已测 / 上一台 / 首播默认），
        // 以及本台到底有没有参与均衡（enabled=false 时 start 只是控制器的占位值，未施加）
        Log.i("PlayerService", "Loudness start: uuid="
                + (currentStation == null ? "-" : currentStation.StationUuid)
                + ", enabled=" + applyForThisStation
                + ", remembered=" + rememberedLufs + ", peak=" + rememberedPeak
                + ", start=" + loudnessController.getCurrentGainDb() + "dB");
        applyLoudnessGainToPlayer();

        handler.removeCallbacks(loudnessTickRunnable);
        if (applyForThisStation) {
            handler.postDelayed(loudnessTickRunnable, LOUDNESS_TICK_INTERVAL_MS);
        }
    }

    /**
     * 清掉旧版本遗留在 SharedPreferences 里的响度档案（`loudness_profile_<uuid>`）。
     * 本版本把测量与微调放在会话内存里，这些键不再有任何用处，留着只会在诊断时误导。
     */
    private void purgeLegacyLoudnessProfiles() {
        if (sharedPref == null) {
            return;
        }
        SharedPreferences.Editor editor = null;
        for (String key : sharedPref.getAll().keySet()) {
            if (key.startsWith("loudness_profile_")) {
                if (editor == null) {
                    editor = sharedPref.edit();
                }
                editor.remove(key);
            }
        }
        if (editor != null) {
            editor.apply();
        }
    }

    /**
     * 本次运行还没测过这个台时的起步增益。
     *
     * 沿用上一台实际生效的增益，但**只继承衰减、不继承提升**：上一台是 -9dB 时
     * 带过来最多让开台那一下偏轻；上一台是 +5dB 时若照带，切到偏响的台会先过响
     * 5dB 再压回来，听感是"先炸一下"，比偏轻难受得多。详见
     * [LoudnessGainController.startGainForNewStation]。
     */
    private double startGainForNewStation() {
        return LoudnessGainController.startGainForNewStation(lastAppliedLoudnessGainDb);
    }

    /**
     * 把当前决策出的响度系数下发给音频处理器（关闭或闹钟播放时固定为 1.0）。
     *
     * 不依赖 radioPlayer 是否存在：增益写在 [LoudnessMonitor] 里，处理器在
     * onConfigure 时读取，因此"先设增益、后建播放器"的顺序也能生效。
     */
    private void applyLoudnessGainToPlayer() {
        final boolean active = loudnessLevelingEnabled && !currentIsAlarm && currentStation != null;
        final double effective = active ? loudnessController.getCurrentGainDb() : 0.0;
        if (active) {
            lastAppliedLoudnessGainDb = effective;
        }
        LoudnessMonitor.INSTANCE.setGainFactor(LoudnessGainController.dBToFactor(effective));
    }

    public void pause(PauseReason pauseReason) {
        if (BuildConfig.DEBUG) {
        }

        this.pauseReason = pauseReason;

        if (remoteDlnaMode) {
            // 投放中：暂停的是音箱，不是本地播放器
            RadioDroidApp app = (RadioDroidApp) getApplication();
            if (app != null) {
                app.getDlnaManager().pause();
            }
            return;
        }

        releaseWakeLockAndWifiLock();

        // Pausing due to focus loss means that we can gain it again
        // so we should keep the focus and the wait for callback.
        if (pauseReason != PauseReason.FOCUS_LOSS_TRANSIENT) {
            releaseAudioFocus();
        }

        // 用户手动暂停/永久暂停闹钟时：立即恢复闹钟响铃前的系统媒体音量
        // 短暂失焦（FOCUS_LOSS_TRANSIENT）保留渐增状态，以便焦点回来后继续
        if (pauseReason != PauseReason.FOCUS_LOSS_TRANSIENT) {
            currentIsAlarm = false;
            alarmFadeApplied = false;
            stopAlarmVolumeOverride();
        }

        radioPlayer.pause();
    }

    /**
     * 进入 DLNA 投放模式：本地播放器停掉，通知与媒体会话改为“正在 <设备> 上播放”，
     * 之后通知栏/车机的播放、暂停、停止都路由给 DlnaManager。
     */
    public void enterDlnaPlayback(DataRadioStation station, String deviceName) {
        // 通知图标（Picasso）与通知/媒体会话都必须在主线程操作；DLNA 侧是在 IO 线程发起调用的
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post(() -> enterDlnaPlayback(station, deviceName));
            return;
        }
        if (station != null) {
            this.currentStation = station;
        }
        remoteDlnaMode = true;
        remoteDlnaPlaying = true;
        remoteDlnaDeviceName = deviceName;
        this.pauseReason = PauseReason.NONE;

        // 清掉上一次本地播放残留的曲目信息，避免媒体卡片显示旧曲名
        liveInfo = new StreamLiveInfo(null);
        streamInfo = null;

        if (radioPlayer != null && radioPlayer.isPlaying()) {
            radioPlayer.pause();
        }
        releaseAudioFocus();
        acquireWakeLockAndWifiLock();
        enableMediaSession();
        switchVolumeControlToDlna();

        if (currentStation != null) {
            radioIcon = createPlaceholderRadioIcon();
            radioIconStationUuid = currentStation.StationUuid;
            updateNotification(PlayState.Playing);
            updateMediaSessionMetadata();
            downloadRadioIcon();
        }
        sendBroadCast(PLAYER_SERVICE_STATE_CHANGE);
    }

    public void updateDlnaPlaybackState(boolean playing) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post(() -> updateDlnaPlaybackState(playing));
            return;
        }
        if (!remoteDlnaMode || remoteDlnaPlaying == playing) {
            return;
        }
        remoteDlnaPlaying = playing;
        updateNotification(playing ? PlayState.Playing : PlayState.Paused);
        sendBroadCast(PLAYER_SERVICE_STATE_CHANGE);
    }

    /**
     * 中继投放时由 {@code StreamRelayServer} 解析上游流的实时曲目信息后回调，
     * 让投放中的全屏/迷你播放器与媒体卡片能显示当前歌曲而不是一直停在“未知”。
     */
    public void updateDlnaLiveInfo(StreamLiveInfo liveInfo) {
        if (liveInfo == null) {
            return;
        }
        handler.post(() -> {
            if (!remoteDlnaMode) {
                return;
            }
            handleLiveStreamInfo(liveInfo);
        });
    }

    public void exitDlnaPlayback() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post(this::exitDlnaPlayback);
            return;
        }
        if (!remoteDlnaMode) {
            return;
        }
        remoteDlnaMode = false;
        remoteDlnaPlaying = false;
        remoteDlnaDeviceName = null;
        // 退出投放后不再保留音箱播放期间的曲目信息，避免停止后仍显示过时内容
        liveInfo = new StreamLiveInfo(null);
        streamInfo = null;
        switchVolumeControlToLocal();
        releaseWakeLockAndWifiLock();
        notificationIsActive = false;
        stopForegroundCompat(true);
        setMediaPlaybackState(PlaybackStateCompat.STATE_STOPPED);
        sendBroadCast(PLAYER_SERVICE_STATE_CHANGE);
    }

    /**
     * 投放中把系统音量键交给音箱：否则按键只改手机媒体音量，而中继播放器是静音的，用户听不到任何变化。
     */
    private void switchVolumeControlToDlna() {
        if (mediaSession == null || dlnaVolumeProvider == null) {
            return;
        }
        int volume = 50;
        RadioDroidApp app = (RadioDroidApp) getApplication();
        if (app != null) {
            DlnaDevice device = app.getDlnaManager().getCurrentDevice();
            if (device != null && device.volume >= 0) {
                volume = device.volume;
            }
        }
        dlnaVolumeProvider.setCurrentVolume(volume);
        mediaSession.setPlaybackToRemote(dlnaVolumeProvider);
    }

    private void switchVolumeControlToLocal() {
        if (mediaSession != null) {
            mediaSession.setPlaybackToLocal(AudioManager.STREAM_MUSIC);
        }
    }

    public void next() {
        if (currentStation == null || isDuplicateSkip(true)) {
            return;
        }

        setMediaPlaybackState(PlaybackStateCompat.STATE_SKIPPING_TO_NEXT);
        DataRadioStation station = neighbourFromPlaybackQueue(true);
        if (station == null) {
            StationSaveManager queue = resolveQueue();
            station = queue != null ? queue.getNextById(currentStation.StationUuid) : null;
        }

        if (station != null) {
            playWithoutWarnings(station);
        }
    }

    public void previous() {
        if (currentStation == null || isDuplicateSkip(false)) {
            return;
        }

        DataRadioStation station = neighbourFromPlaybackQueue(false);
        if (station == null) {
            StationSaveManager queue = resolveQueue();
            station = queue != null ? queue.getPreviousById(currentStation.StationUuid) : null;
        }
        if (station != null) {
            playWithoutWarnings(station);
        }
    }

    /**
     * 按本次点播来源列表的顺序取上一台/下一台（循环）。
     * 列表来自用户点击电台时所在的页面，因此收藏页就是收藏顺序、历史页就是历史顺序，
     * 本地电台、访问/投票排行、最近更新、搜索结果等页面同理。
     */
    @Nullable
    private DataRadioStation neighbourFromPlaybackQueue(boolean next) {
        if (playbackQueue == null || playbackQueue.isEmpty() || currentStation == null
                || currentStation.StationUuid == null) {
            return null;
        }

        final int size = playbackQueue.size();
        int currentIndex = -1;
        for (int i = 0; i < size; i++) {
            DataRadioStation item = playbackQueue.get(i);
            if (item != null && currentStation.StationUuid.equals(item.StationUuid)) {
                currentIndex = i;
                break;
            }
        }
        if (currentIndex < 0) {
            return null;
        }

        int targetIndex = next
                ? (currentIndex + 1) % size
                : (currentIndex - 1 + size) % size;
        return playbackQueue.get(targetIndex);
    }

    /**
     * 同一次切换请求可能被系统从多个入口重复投递（MediaSession 回调 + 媒体键广播），
     * 在短时间窗口内忽略重复请求，避免一次按键连跳两台。
     */
    private boolean isDuplicateSkip(boolean next) {
        synchronized (skipDebounceLock) {
            long now = System.currentTimeMillis();
            if (next) {
                if (now - lastSkipNextHandledAt < SKIP_DEBOUNCE_MS) {
                    return true;
                }
                lastSkipNextHandledAt = now;
            } else {
                if (now - lastSkipPreviousHandledAt < SKIP_DEBOUNCE_MS) {
                    return true;
                }
                lastSkipPreviousHandledAt = now;
            }
            return false;
        }
    }

    public void resume() {

        this.pauseReason = PauseReason.NONE;

        if (remoteDlnaMode) {
            RadioDroidApp app = (RadioDroidApp) getApplication();
            if (app != null) {
                app.getDlnaManager().resume();
            }
            return;
        }

        if (!radioPlayer.isPlaying()) {
            RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
            DataRadioStation station = currentStation;

            if (currentStation == null) {
                station = Utils.getLastPlayedStation(radioDroidApp);
            }

            if (station != null) {
                playWithoutWarnings(station);
            }
        }
    }

    public void stop() {

        this.pauseReason = PauseReason.NONE;
        this.notificationIsActive = false;

        if (remoteDlnaMode) {
            // 停止的是音箱；DlnaManager.stop() 会回调 ExitDlnaPlayback 收尾通知与状态
            RadioDroidApp app = (RadioDroidApp) getApplication();
            if (app != null) {
                app.getDlnaManager().stop();
            }
            return;
        }

        handler.removeCallbacks(loudnessTickRunnable);

        liveInfo = new StreamLiveInfo(null);
        streamInfo = null;

        // 先恢复系统音量，再停播放器，避免停止过程中仍有渐增任务把音量改回目标值
        currentIsAlarm = false;
        alarmFadeApplied = false;
        stopAlarmVolumeOverride();

        releaseAudioFocus();
        // 对外控制打通：只要还有可续播的已选电台，就保持 MediaSession 激活，
        // 使外部控制器（车机蓝牙/MediaBrowser/助手）能触发“续播”；完全无电台才停用。
        if (currentStation == null) {
            disableMediaSession();
        }
        radioPlayer.stop();
        releaseWakeLockAndWifiLock();
        clearTimer();
        settleListenStats(); // 结算并关闭当前电台收听会话（无会话时为空操作）
        totalPlayTimeAccumulatedMillis = 0;
        currentPlayingSessionStart = 0;

        stopForegroundCompat(true);

        stopConnectionTypeListener();

        //sendBroadCast(PLAYER_SERVICE_STATE_CHANGE);
    }

    private void resolvePlaylistAndPlay(final DataRadioStation station, final boolean isAlarm) {
        BackgroundTask.pool().execute(() -> {
            RadioDroidApp app = (RadioDroidApp) getApplication();
            final String resolvedUrl = PlaylistParser.resolvePlaylistUrl(app.getHttpClient(), station.StreamUrl);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (resolvedUrl != null) {
                    station.playableUrl = resolvedUrl;
                    radioPlayer.play(station, isAlarm);
                } else {
                    Toast.makeText(itsContext, R.string.error_station_load, Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void setMediaPlaybackState(int state) {
        if (mediaSession == null) {
            return;
        }

        long actions = PlaybackStateCompat.ACTION_STOP
                | PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID
                | PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH
                | PlaybackStateCompat.ACTION_PLAY_PAUSE;

        if (!remoteDlnaMode) {
            // 投放模式下上一台/下一台需要在音箱上切换电台，暂不提供
            actions |= PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                    | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS;
        }

        if (state == PlaybackStateCompat.STATE_BUFFERING || state == PlaybackStateCompat.STATE_PLAYING) {
            actions |= PlaybackStateCompat.ACTION_PAUSE;
        } else {
            actions |= PlaybackStateCompat.ACTION_PLAY;
        }

        PlaybackStateCompat.Builder playbackStateBuilder = new PlaybackStateCompat.Builder();
        playbackStateBuilder.setActions(actions);

        if (state == PlaybackStateCompat.STATE_ERROR) {
            String error = "";

            try {
                error = itsContext.getResources().getString(lastErrorFromPlayer);
            } catch (Resources.NotFoundException ex) {
                Log.e(TAG, String.format("Unknown play error: %d", lastErrorFromPlayer), ex);
            }

            playbackStateBuilder.setErrorMessage(PlaybackStateCompat.ERROR_CODE_ACTION_ABORTED, error);
        }

        playbackStateBuilder.setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f);
        mediaSession.setPlaybackState(playbackStateBuilder.build());
    }

    private void enableMediaSession() {
        if (!mediaSession.isActive()) {

            IntentFilter becomingNoisyFilter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            registerSystemReceiver(becomingNoisyReceiver, becomingNoisyFilter);

            mediaSession.setActive(true);

            setMediaPlaybackState(PlaybackStateCompat.STATE_NONE);
        }
    }

    private void disableMediaSession() {

        if (mediaSession.isActive()) {

            mediaSession.setActive(false);

            // try-catch 保护：若 registerReceiver 抛异常（如 SecurityException），
            // mediaSession 已激活但 receiver 未注册，此处反注册会抛 IllegalArgumentException
            try {
                unregisterReceiver(becomingNoisyReceiver);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "becomingNoisyReceiver not registered");
            }
        }
    }

    // API 26 以下回退到旧版 requestAudioFocus(String,int,int)，deprecation 抑制收敛于此
    @SuppressWarnings("deprecation")
    private int acquireAudioFocus() {
        int result;
        // 闹钟与普通播放统一使用 USAGE_MEDIA + STREAM_MUSIC，
        // 使系统路由到扬声器/有线/蓝牙时都走媒体音量（与闹钟音量渐增一致）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioAttributes audioAttributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            AudioFocusRequest.Builder builder = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(audioAttributes)
                    .setOnAudioFocusChangeListener(afChangeListener)
                    .setAcceptsDelayedFocusGain(false);
            // 闹钟不因 duck 而暂停，音量由系统媒体音量线性控制
            if (currentIsAlarm) {
                builder.setWillPauseWhenDucked(false);
            }
            audioFocusRequest = builder.build();
            result = audioManager.requestAudioFocus(audioFocusRequest);
        } else {
            result = audioManager.requestAudioFocus(afChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN);
        }
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            Log.e(TAG, "acquiring audio focus failed! result=" + result + " isAlarm=" + currentIsAlarm);
            // 闹钟场景：即便焦点未授予也继续播放，避免“完全无声”
            // （部分 ROM 在锁屏/勿扰下可能拒绝 AUDIOFOCUS_GAIN）
            if (currentIsAlarm) {
                Log.w(TAG, "Alarm playback continues without exclusive audio focus");
                return AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            }
            toastOnUi(R.string.error_grant_audiofocus);
        }

        return result;
    }

    // API 26 以下回退到旧版 abandonAudioFocus，deprecation 抑制收敛于此
    @SuppressWarnings("deprecation")
    private void releaseAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
            audioManager.abandonAudioFocusRequest(audioFocusRequest);
            audioFocusRequest = null;
        } else {
            audioManager.abandonAudioFocus(afChangeListener);
        }
    }

    /**
     * 前台服务退出分档：API 29+ 用 int 模式常量，旧版本回落到 boolean 重载。
     * deprecation 抑制收敛于此。
     */
    @SuppressWarnings("deprecation")
    private void stopForegroundCompat(boolean removeNotification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            stopForeground(removeNotification ? Service.STOP_FOREGROUND_REMOVE : Service.STOP_FOREGROUND_DETACH);
        } else {
            stopForeground(removeNotification);
        }
    }

    void acquireWakeLockAndWifiLock() {

        if (wakeLock == null) {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlayerService:");
        }
        if (!wakeLock.isHeld()) {
            wakeLock.acquire();
        } else {
        }

        WifiManager wm = (WifiManager) itsContext.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            if (wifiLock == null) {
                wifiLock = CompatUtils.createWifiLock(wm, "PlayerService");
            }
            if (!wifiLock.isHeld()) {
                wifiLock.acquire();
            } else {
            }
        } else {
            Log.e(TAG, "could not acquire wifi lock, WifiManager does not exist!");
        }
    }

    private void releaseWakeLockAndWifiLock() {

        if (wakeLock != null) {
            try {
                if (wakeLock.isHeld()) {
                    wakeLock.release();
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Failed to release wake lock: " + e.getMessage());
            }
            wakeLock = null;
        }

        if (wifiLock != null) {
            try {
                if (wifiLock.isHeld()) {
                    wifiLock.release();
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Failed to release wifi lock: " + e.getMessage());
            }
            wifiLock = null;
        }
    }

    private void sendMessage(String theTitle, String theMessage, String theTicker) {
        Intent notificationIntent = new Intent(itsContext, ActivityMain.class);
        notificationIntent.putExtra("stationid", currentStation.StationUuid);
        notificationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        Intent stopIntent = new Intent(itsContext, PlayerService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent pendingIntentStop = PendingIntent.getService(itsContext, 0, stopIntent, pendingIntentFlag);


        Intent nextIntent = new Intent(itsContext, PlayerService.class);
        nextIntent.setAction(ACTION_SKIP_TO_NEXT);
        PendingIntent pendingIntentNext = PendingIntent.getService(itsContext, 0, nextIntent, pendingIntentFlag);

        Intent previousIntent = new Intent(itsContext, PlayerService.class);
        previousIntent.setAction(ACTION_SKIP_TO_PREVIOUS);
        PendingIntent pendingIntentPrevious = PendingIntent.getService(itsContext, 0, previousIntent, pendingIntentFlag);

        PlayState currentPlayerState = remoteDlnaMode
                ? (remoteDlnaPlaying ? PlayState.Playing : PlayState.Paused)
                : radioPlayer.getPlayState();

        if (lastErrorFromPlayer != -1) {
            try {
                theMessage = itsContext.getResources().getString(lastErrorFromPlayer);
            } catch (Resources.NotFoundException ex) {
                Log.e(TAG, String.format("Unknown play error: %d", lastErrorFromPlayer), ex);
            }
        }

        PendingIntent contentIntent = PendingIntent.getActivity(itsContext, 0, notificationIntent, PendingIntent.FLAG_UPDATE_CURRENT | pendingIntentFlag);
        NotificationCompat.Builder notificationBuilder = new NotificationCompat.Builder(itsContext, NOTIFICATION_CHANNEL_ID)
                .setContentIntent(contentIntent)
                .setContentTitle(theTitle)
                .setContentText(theMessage)
                .setWhen(System.currentTimeMillis())
                .setTicker(theTicker)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setSmallIcon(R.drawable.ic_play_arrow_white_24dp)
                .setLargeIcon(radioIcon.getBitmap())
                .addAction(R.drawable.ic_stop_white_24dp, getString(R.string.action_stop), pendingIntentStop);

        if (!remoteDlnaMode) {
            notificationBuilder.addAction(R.drawable.ic_skip_previous_24dp, getString(R.string.action_skip_to_previous), pendingIntentPrevious);
        }

        if (currentPlayerState == PlayState.Playing || currentPlayerState == PlayState.PrePlaying) {
            Intent pauseIntent = new Intent(itsContext, PlayerService.class);
            pauseIntent.setAction(ACTION_PAUSE);
            PendingIntent pendingIntentPause = PendingIntent.getService(itsContext, 0, pauseIntent, pendingIntentFlag);

            notificationBuilder.addAction(R.drawable.ic_pause_white_24dp, getString(R.string.action_pause), pendingIntentPause);
            notificationBuilder.setUsesChronometer(true)
                    .setOngoing(true);
        } else if (currentPlayerState == PlayState.Paused || currentPlayerState == PlayState.Idle) {
            Intent resumeIntent = new Intent(itsContext, PlayerService.class);
            resumeIntent.setAction(ACTION_RESUME);
            PendingIntent pendingIntentResume = PendingIntent.getService(itsContext, 0, resumeIntent, pendingIntentFlag);

            notificationBuilder.addAction(R.drawable.ic_play_arrow_white_24dp, getString(R.string.action_resume), pendingIntentResume);
            notificationBuilder.setUsesChronometer(false)
                    .setDeleteIntent(pendingIntentStop)
                    .setOngoing(false);
        }

        if (!remoteDlnaMode) {
            notificationBuilder.addAction(R.drawable.ic_skip_next_24dp, getString(R.string.action_skip_to_next), pendingIntentNext);
        }
        notificationBuilder
                .setStyle(new MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(remoteDlnaMode ? new int[]{0, 1} : new int[]{1, 2, 3} /* previous, play/pause, next */)
                        .setCancelButtonIntent(pendingIntentStop)
                        .setShowCancelButton(true));
        Notification notification = notificationBuilder.build();

        startForeground(NOTIFY_ID, notification);
        notificationIsActive = true;

        if (currentPlayerState == PlayState.Paused || currentPlayerState == PlayState.Idle) {
            stopForegroundCompat(false); // necessary to make notification dismissible
        }
    }

    private void toastOnUi(final int messageId) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(itsContext, itsContext.getResources().getString(messageId), Toast.LENGTH_SHORT).show();
            }
        });
    }

    /**
     * 闹钟开始时：保存系统媒体音量，把系统音量设为起始档位（向上取整），
     * 然后"系统音量逐档爬升 + 应用层浮点增益补平"双重渐增到目标%。
     * <p>
     * 为什么双轨：
     * 1) 只靠系统音量（旧方案）：档位太少（通常 13~15 档），24% 与 29% 四舍五入到
     *    同一档，听感相同；且每档一跳，不平滑。
     * 2) 只靠应用层增益（上一版）：部分机型对播放器增益不生效，导致系统音量
     *    一开始就被设为目标档位，音量"一步到位、毫无过渡"（用户实测回归）。
     * <p>
     * 双轨：系统音量始终从起始档逐档爬升（任何机型都有过渡），应用层浮点增益
     * 在档位之间把响度精确补到目标百分比（支持增益的机型上丝滑且 24%/29% 可区分）。
     * startVolume/targetVolume 是百分比（0-100）。统一使用 STREAM_MUSIC。
     */
    private void startAlarmVolumeOverride() {
        if (alarmVolumeOverride) return;
        if (audioManager == null) return;

        // 仅在首次进入闹钟音量覆盖时保存响铃前系统音量；中途重入不得覆盖
        if (savedSystemVolume < 0) {
            savedSystemVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        }
        alarmVolumeOverride = true;
        final int session = ++alarmVolumeSession;

        int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (maxVol <= 0) {
            Log.e(TAG, "startAlarmVolumeOverride: stream max volume is 0");
            return;
        }

        // 系统音量先设到起始档位（向上取整）。起始音量强制 ≥ 1：app 永远不将系统音量
        // 设为 0，这样 checkHeadsetZeroVolumePause 中任何 volume=0 必定是用户手动操作。
        int startSysVol = targetSystemVolume(alarmStartVolume, maxVol);
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, startSysVol, 0);
        } catch (SecurityException e) {
            Log.e(TAG, "Failed to set system media volume for alarm start", e);
        }

        // 起始应用层增益 = 起始% / 起始档位比例（≤1），保证起始响度恰好 = 起始%
        float startRatio = startSysVol / (float) maxVol;
        float startGain = alarmGainForVolume(alarmStartVolume, startRatio);

        alarmAppGain = startGain;
        if (radioPlayer != null) {
            radioPlayer.setVolumeLinear(alarmAppGain);
        }

        Log.i(TAG, "Alarm volume override start: start%=" + alarmStartVolume
                + " target%=" + alarmTargetVolume
                + " fadeMs=" + alarmFadeDurationMs
                + " startSysVol=" + startSysVol + "/" + maxVol
                + " startGain=" + startGain
                + " savedVol=" + savedSystemVolume
                + " session=" + session);

        // 有渐增时长且目标 > 起始：启动"系统音量逐档 + 应用层增益补平"双重渐增
        if (alarmFadeDurationMs > 0 && alarmTargetVolume > alarmStartVolume) {
            startAlarmFade(alarmStartVolume, alarmTargetVolume, alarmFadeDurationMs, session);
        } else {
            // 无渐增：系统音量直接设为目标档位，应用层增益精确到目标%
            int targetSysVol = targetSystemVolume(alarmTargetVolume, maxVol);
            try {
                if (alarmVolumeSession == session && alarmVolumeOverride) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetSysVol, 0);
                }
            } catch (SecurityException e) {
                Log.e(TAG, "Failed to set system media volume for alarm target", e);
            }
            float targetGain = alarmGainForVolume(alarmTargetVolume, targetSysVol / (float) maxVol);
            alarmAppGain = targetGain;
            if (radioPlayer != null) {
                radioPlayer.setVolumeLinear(alarmAppGain);
            }
        }
    }

    /**
     * 闹钟音量渐增（双轨）：
     * 1) 系统音量：按当前渐增进度向上取整逐档爬升——任何机型都有"逐渐变大"的过渡，
     *    不会出现"一步跳到目标"；
     * 2) 应用层增益：在档位之间把响度精确补到当前进度百分比——支持播放器增益的机型上
     *    完全平滑，且最终响度恰好等于目标%（24% 与 29% 可区分）。
     *
     * @param session 创建本轮渐增时的 alarmVolumeSession；停止后 session 失效，残留任务自动作废
     */
    private void startAlarmFade(int fromPercent, int toPercent, int durationMs, final int session) {
        cancelAlarmFade();
        if (radioPlayer == null || audioManager == null) return;
        if (toPercent <= fromPercent || durationMs <= 0) return;

        // 每约 100ms 一步；超过 60 秒的渐增放宽到 200ms，避免任务过多。
        final int steps = Math.max(10, Math.min((int) (durationMs / 100L), 600));
        final long stepInterval = Math.max(1L, durationMs / steps);

        for (int i = 1; i <= steps; i++) {
            final float percent = fromPercent + (toPercent - fromPercent) * i / (float) steps;
            Runnable step = () -> {
                // session 过期或已停止：丢弃，绝不可再改音量
                if (!alarmVolumeOverride || alarmVolumeSession != session
                        || radioPlayer == null || audioManager == null) return;
                // 用户手动把系统音量调至 0：跳过本步，不覆盖，让零音量暂停逻辑生效
                int curSys = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                if (curSys == 0) return;
                // 系统音量：当前进度对应的档位（向上取整），仅在档位变化时才写入
                int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int sysVol = targetSystemVolume(percent, maxVol);
                if (curSys != sysVol) {
                    try {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, sysVol, 0);
                    } catch (SecurityException e) {
                        Log.e(TAG, "Failed to set alarm fade system volume step", e);
                    }
                }
                // 应用层增益：精确补平到当前进度百分比
                float sysRatio = sysVol / (float) Math.max(1, maxVol);
                alarmAppGain = alarmGainForVolume(percent, sysRatio);
                radioPlayer.setVolumeLinear(alarmAppGain);
            };
            alarmFadeTasks.add(step);
            handler.postDelayed(step, stepInterval * i);
        }
    }

    /**
     * 百分比 → 系统音量档位（纯函数，便于单元测试）。
     * 向上取整：保证目标档位比例 ≥ 目标百分比，从而应用层增益 ≤ 1（只需衰减、不需放大）。
     *
     * @param percent 音量百分比（0-100，可为小数）
     * @param maxVol  系统媒体音量最大档位
     * @return 1..maxVol 的档位
     */
    static int targetSystemVolume(float percent, int maxVol) {
        int sysVol = (int) Math.ceil(percent / 100f * maxVol);
        return Math.max(1, Math.min(maxVol, sysVol));
    }

    /**
     * 百分比 → 应用层增益（纯函数，便于单元测试）。
     * 增益 = 百分比 / 系统档位比例，并限制在 [0.01, 1]，
     * 保证最终响度恰好等于目标百分比，且不同百分比（如 24% 与 29%）听感不同。
     *
     * @param percent  音量百分比（0-100，可为小数）
     * @param sysRatio 系统音量档位比例（0~1，如 4/15）
     */
    static float alarmGainForVolume(float percent, float sysRatio) {
        if (sysRatio <= 0f) return 1f;
        float gain = (percent / 100f) / sysRatio;
        return Math.max(0.01f, Math.min(1f, gain));
    }

    /**
     * 取消系统音量渐增定时器。
     */
    private void cancelAlarmFade() {
        if (handler != null) {
            for (Runnable task : alarmFadeTasks) {
                handler.removeCallbacks(task);
            }
        }
        alarmFadeTasks.clear();
    }

    /**
     * 闹钟结束/用户手动停止时：
     * 1) 取消所有系统音量渐增任务
     * 2) 把 STREAM_MUSIC 恢复到闹钟响铃前保存的档位（不能停留在目标 100%）
     * 3) 恢复普通播放的音量映射
     *
     * 幂等：可重复调用；即使 alarmVolumeOverride 标志异常，只要 savedSystemVolume 有效也会恢复。
     * 注意：必须同步执行（不可 post 到 handler），否则 onDestroy 的
     * handler.removeCallbacksAndMessages(null) 可能把恢复任务清掉，导致音量卡在 100%。
     */
    private void stopAlarmVolumeOverride() {
        final boolean wasOverride = alarmVolumeOverride;
        final int volumeToRestore = savedSystemVolume;

        // 递增 session：所有在途渐增 Runnable 立即失效，即使已通过 alarmVolumeOverride 检查也不会写音量
        alarmVolumeSession++;
        alarmVolumeOverride = false;
        currentIsAlarm = false;
        alarmFadeApplied = false;
        cancelAlarmFade();

        // 恢复闹钟响铃前的系统媒体音量（0 也是合法档位，必须用 >= 0 判断）
        // 场景：起始 0% → 目标 100%，用户停止后绝不能保持 100%，必须回到响铃前档位
        if (volumeToRestore >= 0 && audioManager != null) {
            try {
                int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int restoreVol = Math.max(0, Math.min(maxVol, volumeToRestore));
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, restoreVol, 0);
                Log.i(TAG, "Alarm stopped: restored system media volume to " + restoreVol
                        + "/" + maxVol + " (saved=" + volumeToRestore
                        + ", wasOverride=" + wasOverride
                        + ", session=" + alarmVolumeSession + ")");
            } catch (SecurityException e) {
                Log.e(TAG, "Failed to restore system media volume after alarm", e);
            }
            savedSystemVolume = -1;
        } else if (wasOverride) {
            Log.w(TAG, "Alarm stopped but no saved system volume to restore");
        }

        // 把应用层音量复位为满音量：
        // 渐增期间用的是 setVolumeLinear，不写 lastVolume，这里显式复位到满音量，
        // 避免闹钟结束后普通播放停在闹钟结束时的增益上。
        alarmAppGain = 1.0f;
        if (radioPlayer != null) {
            radioPlayer.setVolume(FULL_VOLUME);
        }
    }

    /**
     * 应用均衡器设置并渐入音量。
     * <p>
     * 注意：必须先静音再应用均衡器，避免在 Android 5.1 等低版本上
     * Equalizer 效果附着到音频会话时产生爆音（音频 DSP 管线重配置瞬间的瞬态噪声）。
     *
     * @param useAlarmFade 是否使用闹钟专属音量渐增参数
     */
    private void applyEqualizerAndFadeIn(int audioSessionId, boolean useAlarmFade) {
        // 幂等保护：ExoPlayer 对同一播放会话可能发出多次 Playing 通知
        // （STATE_READY 在 buffering→ready 切换、seek 等场景下可能重复触发）。
        // 若每次都重新执行"静音→释放/重建均衡器→渐入"，会在播放过程中反复
        // 触发 AudioFlinger 效果链重配置，低版本 Android 上会产生爆音，
        // 且音量会从渐入中途被重置回 0，表现为"开始播放不到一秒突然很大声"。
        // 对闹钟模式同样生效：第一次已完成 startAlarmVolumeOverride（设系统音量 + 启动增益渐增），
        // 重复执行只会释放并重建均衡器产生爆音。
        if (eqAndFadeInitialized) {
            return;
        }
        eqAndFadeInitialized = true;

        // 先静音，避免后续均衡器附着时产生爆音
        if (radioPlayer != null) {
            radioPlayer.setVolume(0f);
        }

        applyEqualizerSettings(audioSessionId);

        // 闹钟渐增已启动后，后续 Buffering→Playing 只重新确保应用层增益为当前渐增值，
        // 不重启渐增（避免音量被重置回起点）。
        if (useAlarmFade && alarmFadeApplied) {
            if (radioPlayer != null) {
                radioPlayer.setVolumeLinear(alarmAppGain);
            }
            return;
        }

        cancelPendingFadeIn();
        final RadioPlayer player = radioPlayer;
        if (player != null) {
            if (useAlarmFade) {
                alarmFadeApplied = true;
                // 闹钟播放：系统音量一次性设为目标档位，应用层浮点增益从起始%平滑渐增
                //（起始增益由 startAlarmVolumeOverride 内部立即设置，无需在此置满）
                startAlarmVolumeOverride();
            } else {
                // 普通播放：从静音渐入到满音量档。
                // 以前需要"临时改成线性域再反解回来"，因为旧指数曲线在低端极陡
                // （第一步就从 0 跳到 55% 增益）会产生爆音；新曲线按 dB 线性分布，
                // 第一步只有约 2.6% 增益，直接按音量步进就已经足够平滑。
                //
                // 终态必须用常量 FULL_VOLUME，**不能回头去读播放器当前音量**：
                // 上面第 1831 行刚执行过 setVolume(0f) 做消爆音，播放器记的音量已是 0，
                // 取它当目标等于"从 0 渐入到 0"——所有电台永久静音（v1.15 阶段 1 的回归）。
                Runnable fadeInTask = () -> fadeInVolume(player, 0f, FULL_VOLUME, 300);
                pendingFadeInTasks.add(fadeInTask);
                handler.postDelayed(fadeInTask, 50);
            }
        }
    }

    private void applyEqualizerSettings(int audioSessionId) {
        if (eqActivityOpen) return;

        // 均衡器已 attach 到同一 audio session 时直接复用，避免反复
        // new Equalizer + setEnabled(true) 触发效果链重配置瞬态爆音
        // （缓冲恢复、重复 Playing 通知等场景下尤其重要）
        if (serviceEqualizer != null && serviceEqualizerSessionId == audioSessionId) {
            return;
        }

        releaseServiceEqualizer();

        SharedPreferences eqPrefs = PreferenceManager.getDefaultSharedPreferences(itsContext);

        String stationUuid = currentStation != null ? currentStation.StationUuid : null;
        boolean hasStationEq = stationUuid != null && EqualizerActivity.hasStationEqualizer(itsContext, stationUuid);

        String prefEnabled, prefPreset, prefBandLevels, prefBassBoostEnabled, prefBassBoostStrength;
        if (hasStationEq) {
            prefEnabled = EqualizerActivity.getStationEqEnabledKey(stationUuid);
            prefPreset = EqualizerActivity.getStationEqPresetKey(stationUuid);
            prefBandLevels = EqualizerActivity.getStationBandLevelsKey(stationUuid);
            prefBassBoostEnabled = EqualizerActivity.getStationBassBoostEnabledKey(stationUuid);
            prefBassBoostStrength = EqualizerActivity.getStationBassBoostStrengthKey(stationUuid);
        } else {
            prefEnabled = "equalizer_enabled";
            prefPreset = "equalizer_preset";
            prefBandLevels = "equalizer_band_levels";
            prefBassBoostEnabled = "bass_boost_enabled";
            prefBassBoostStrength = "bass_boost_strength";
        }

        boolean eqEnabled = eqPrefs.getBoolean(prefEnabled, false);
        if (!eqEnabled || audioSessionId == 0) return;

        try {
            serviceEqualizer = new android.media.audiofx.Equalizer(0, audioSessionId);

            int savedPreset = eqPrefs.getInt(prefPreset, -1);
            short numPresets = serviceEqualizer.getNumberOfPresets();
            short numBands = serviceEqualizer.getNumberOfBands();

            if (savedPreset == -2) {
                short[] voiceLevels = {-600, -200, 500, 700, 200};
                for (short i = 0; i < numBands; i++) {
                    try {
                        int centerFreq = serviceEqualizer.getCenterFreq(i);
                        short level;
                        if (i < voiceLevels.length) {
                            level = voiceLevels[i];
                        } else if (centerFreq < 200000) {
                            level = -600;
                        } else if (centerFreq < 500000) {
                            level = -200;
                        } else if (centerFreq < 2000000) {
                            level = 500;
                        } else if (centerFreq < 5000000) {
                            level = 700;
                        } else {
                            level = 200;
                        }
                        serviceEqualizer.setBandLevel(i, level);
                    } catch (Exception ignored) {
                    }
                }
            } else if (savedPreset == -3) {
                short[] musicLevels = {500, 200, 0, 350, 500};
                for (short i = 0; i < numBands; i++) {
                    try {
                        int centerFreq = serviceEqualizer.getCenterFreq(i);
                        short level;
                        if (i < musicLevels.length) {
                            level = musicLevels[i];
                        } else if (centerFreq < 200000) {
                            level = 500;
                        } else if (centerFreq < 500000) {
                            level = 200;
                        } else if (centerFreq < 2000000) {
                            level = 0;
                        } else if (centerFreq < 5000000) {
                            level = 350;
                        } else {
                            level = 500;
                        }
                        serviceEqualizer.setBandLevel(i, level);
                    } catch (Exception ignored) {
                    }
                }
            } else if (savedPreset >= 0 && savedPreset < numPresets) {
                try {
                    serviceEqualizer.usePreset((short) savedPreset);
                } catch (Exception ignored) {
                }
            } else {
                String levelsStr = eqPrefs.getString(prefBandLevels, null);
                if (levelsStr != null) {
                    String[] parts = levelsStr.split(",");
                    for (short i = 0; i < numBands && i < parts.length; i++) {
                        try {
                            short level = Short.parseShort(parts[i]);
                            serviceEqualizer.setBandLevel(i, level);
                        } catch (Exception ignored) {
                        }
                    }
                }
            }

            serviceEqualizer.setEnabled(true);
            serviceEqualizerSessionId = audioSessionId;

            boolean bassBoostEnabled = eqPrefs.getBoolean(prefBassBoostEnabled, false);
            if (bassBoostEnabled) {
                try {
                    serviceBassBoost = new android.media.audiofx.BassBoost(0, audioSessionId);
                    short strength = (short) eqPrefs.getInt(prefBassBoostStrength, 0);
                    if (strength > 0) {
                        serviceBassBoost.setStrength(strength);
                    }
                    serviceBassBoost.setEnabled(true);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }

    // 取消上一次渐入的所有待执行任务，避免切换电台时旧回调乱入造成爆音
    private final List<Runnable> pendingFadeInTasks = new java.util.ArrayList<>();

    /**
     * 音量渐变，避免音量突变产生爆音。
     * 每次调用会先取消上一次未完成的渐入任务。
     */
    private void fadeInVolume(final RadioPlayer player, final float fromVolume, final float toVolume, final int durationMs) {
        cancelPendingFadeIn();

        final int steps = 15;
        final long stepInterval = durationMs / steps;
        final float volumeStep = (toVolume - fromVolume) / steps;

        player.setVolume(fromVolume);

        for (int i = 1; i <= steps; i++) {
            final float volume = fromVolume + volumeStep * i;
            final boolean isLastStep = (i == steps);
            Runnable task = () -> {
                player.setVolume(volume);
                if (isLastStep) {
                    // 诊断：渐入终态。若这里 volume=0 或 gain=0，说明终端静音了——
                    // "播放状态 PLAYING 但没有声音"先看这条，再查音频处理器
                    Log.i("PlayerService", "Volume fade done: volume=" + volume
                            + ", gain=" + net.programmierecke.radiodroid2.players.VolumeCurve.gainForVolume(volume)
                            + ", from=" + fromVolume + ", to=" + toVolume);
                }
            };
            pendingFadeInTasks.add(task);
            handler.postDelayed(task, stepInterval * i);
        }
    }

    private void cancelPendingFadeIn() {
        for (Runnable task : pendingFadeInTasks) {
            handler.removeCallbacks(task);
        }
        pendingFadeInTasks.clear();
    }

    // 旧的"线性域渐入 + 反解恢复"整段已删除：那是为旧指数曲线服务的——
    // 曲线以 50% 为对称点、低端极陡，volume 首步就从 0 跳到 55% 增益会爆音，
    // 只能临时切到线性域再按"增益不变"反解回来。新曲线按 dB 线性分布，
    // 首步只有约 2.6% 增益，普通 fadeInVolume 本身就足够平滑，无需再切换域。

    private void releaseServiceEqualizer() {
        if (serviceEqualizer != null) {
            try {
                serviceEqualizer.release();
            } catch (Exception ignored) {
            }
            serviceEqualizer = null;
        }
        if (serviceBassBoost != null) {
            try {
                serviceBassBoost.release();
            } catch (Exception ignored) {
            }
            serviceBassBoost = null;
        }
        serviceEqualizerSessionId = -1;
    }

    private void updateNotification() {
        updateNotification(radioPlayer.getPlayState());
    }

    private void updateNotification(PlayState playState) {
        if (remoteDlnaMode) {
            if (currentStation == null) {
                return;
            }
            String deviceName = remoteDlnaDeviceName == null ? "" : remoteDlnaDeviceName;
            String text = itsContext.getResources().getString(
                    remoteDlnaPlaying ? R.string.dlna_remote_playing : R.string.dlna_remote_paused, deviceName);
            sendMessage(currentStation.Name, text, text);
            setMediaPlaybackState(remoteDlnaPlaying
                    ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED);
            return;
        }

        switch (playState) {
            case Idle:
                NotificationManagerCompat notificationManager = NotificationManagerCompat.from(this);
                notificationManager.cancel(NOTIFY_ID);

                setMediaPlaybackState(PlaybackStateCompat.STATE_NONE);
                break;
            case PrePlaying:
                sendMessage(currentStation.Name, itsContext.getResources().getString(R.string.notify_pre_play), itsContext.getResources().getString(R.string.notify_pre_play));

                setMediaPlaybackState(PlaybackStateCompat.STATE_BUFFERING);
                break;
            case Playing:
                final String title = liveInfo.getTitle();
                if (!TextUtils.isEmpty(title)) {
                    sendMessage(currentStation.Name, title, title);
                } else {
                    sendMessage(currentStation.Name, itsContext.getResources().getString(R.string.notify_play), currentStation.Name);
                }

                if (mediaSession != null) {
                    updateMediaSessionMetadata();
                }

                setMediaPlaybackState(PlaybackStateCompat.STATE_PLAYING);

                break;
            case Paused:
                sendMessage(currentStation.Name, itsContext.getResources().getString(R.string.notify_paused), currentStation.Name);

                if (lastErrorFromPlayer != -1) {
                    setMediaPlaybackState(PlaybackStateCompat.STATE_ERROR);
                } else {
                    setMediaPlaybackState(PlaybackStateCompat.STATE_PAUSED);
                }

                break;
        }
    }

    /**
     * 刷新 MediaSession 的 metadata（曲目信息与封面）。
     * <p>
     * Android 13+ 的媒体卡片封面取自这里的 DISPLAY_ICON/ALBUM_ART，而不是通知的
     * largeIcon。原实现只在进入 Playing 时写入一次 metadata，图标异步加载完成、
     * 切台或曲目变化后都不刷新，导致媒体卡片（通知栏播放器）长期显示占位图或上一电台信息。
     * 因此图标加载成功、切台、曲目变化时都需要调用本方法。
     */
    private void updateMediaSessionMetadata() {
        if (mediaSession == null || currentStation == null) {
            return;
        }

        final MediaMetadataCompat.Builder builder = new MediaMetadataCompat.Builder();
        builder.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, -1);
        builder.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, currentStation.Name);

        if (liveInfo != null && liveInfo.hasArtistAndTrack()) {
            builder.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, liveInfo.getArtist());
            builder.putString(MediaMetadataCompat.METADATA_KEY_TITLE, liveInfo.getTrack());
        } else {
            final String liveTitle = liveInfo == null ? null : liveInfo.getTitle();
            builder.putString(MediaMetadataCompat.METADATA_KEY_TITLE,
                    TextUtils.isEmpty(liveTitle) ? currentStation.Name : liveTitle);
            // 部分媒体控制端需要 ARTIST 非空才显示图标
            builder.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentStation.Name);
        }

        if (radioIcon != null && radioIcon.getBitmap() != null) {
            builder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, radioIcon.getBitmap());
            builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, radioIcon.getBitmap());
        }

        mediaSession.setMetadata(builder.build());
    }

    /**
     * 无图标电台的通知大图标占位：名称关键词/首词 + UUID 稳定色（256px 方形，适配 setLargeIcon）。
     */
    private BitmapDrawable createPlaceholderRadioIcon() {
        Bitmap bmp = StationPlaceholderUtils.createPlaceholderBitmap(itsContext, currentStation.Name, currentStation.StationUuid, 256);
        final boolean useCircularIcons = Utils.useCircularIcons(itsContext);
        if (useCircularIcons) {
            RoundedBitmapDrawable rb = RoundedBitmapDrawableFactory.create(getResources(), bmp);
            rb.setCircular(true);
            return new BitmapDrawable(getResources(), rb.getBitmap());
        }
        return new BitmapDrawable(getResources(), bmp);
    }

    private void downloadRadioIcon() {
        final float px = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 70, getResources().getDisplayMetrics());

        if (currentStation == null) {
            return;
        }

        // 图标为异步加载：期间用户可能已切到别的电台，回调返回时必须校验电台身份，
        // 否则上一台的图标会覆盖当前正在播放电台的通知大图标
        final String requestedUuid = currentStation.StationUuid;

        // 切换到不同电台时，先用新电台的占位图顶掉通知栏上的旧电台图标，
        // 避免新图标加载期间通知栏仍显示上一电台的图标
        if (requestedUuid != null && !requestedUuid.equals(radioIconStationUuid)) {
            radioIconStationUuid = requestedUuid;
            radioIcon = createPlaceholderRadioIcon();
            updateNotification();
            // 切台后立即刷新媒体卡片，避免卡片仍显示上一电台的名称/封面
            updateMediaSessionMetadata();
        }

        // 先查缓存：即使电台对象缺少图标/官网字段（如搜索结果未带全），只要之前缓存过图标也应复用
        StationIconCache iconCache = StationIconCache.getInstance(itsContext);
        String cachedPath = requestedUuid == null ? null : iconCache.getIconPath(requestedUuid);
        if (cachedPath != null) {
            Picasso.get()
                    .load(Uri.fromFile(new java.io.File(cachedPath)))
                    .resize((int) px, 0)
                    .into(new Target() {
                        @Override
                        public void onBitmapLoaded(Bitmap bitmap, Picasso.LoadedFrom from) {
                            if (!isCurrentStation(requestedUuid)) {
                                return;
                            }
                            final boolean useCircularIcons = Utils.useCircularIcons(itsContext);
                            if (!useCircularIcons)
                                radioIcon = new BitmapDrawable(getResources(), bitmap);
                            else {
                                RoundedBitmapDrawable rb = RoundedBitmapDrawableFactory.create(getResources(), bitmap);
                                rb.setCircular(true);
                                radioIcon = new BitmapDrawable(getResources(), rb.getBitmap());
                            }
                            updateNotification();
                            updateMediaSessionMetadata();
                        }

                        @Override
                        public void onBitmapFailed(Exception e, Drawable errorDrawable) {
                            if (!isCurrentStation(requestedUuid)) {
                                return;
                            }
                            // 缓存文件损坏或不可读：移除后走列表缓存探测 + 网络回退，避免以后一直读坏文件
                            StationIconCache.getInstance(itsContext).removeIcon(requestedUuid);
                            tryLoadIconFromListCache(buildNotificationIconUrls(), 0, px, requestedUuid);
                        }

                        @Override
                        public void onPrepareLoad(Drawable placeHolderDrawable) {
                        }
                    });
            return;
        }

        // 文件缓存没有：先按列表侧的请求参数做纯离线探测（列表此时可能已把图标放进 Picasso 缓存），
        // 全部未命中才联网
        tryLoadIconFromListCache(buildNotificationIconUrls(), 0, px, requestedUuid);
    }

    /**
     * 复用列表侧（{@link PlayerServiceUtil#getStationIcon}）的 Picasso 缓存图标。
     * <p>
     * 列表请求为 resize(列表解码上限, 0) + onlyScaleDown()，而通知请求为 resize(px, 0)，
     * Picasso 缓存键包含 resize 参数，两者不同 —— 因此列表已显示的图标，通知侧直接请求
     * 同 URL 也会 miss，导致通知栏只能显示占位图。这里用列表的参数做一次纯离线探测，
     * 命中后缩放到通知尺寸复用。
     */
    private void tryLoadIconFromListCache(final List<String> urls, final int index, final float px,
                                          final String requestedUuid) {
        if (index >= urls.size()) {
            // 本地缓存都没有，才发起网络请求
            tryLoadIconForNotification(buildNotificationIconUrls(), 0, px, requestedUuid);
            return;
        }

        final int listPx = Math.min((int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 70,
                getResources().getDisplayMetrics()) * 3, 512);

        Picasso.get()
                .load(urls.get(index))
                .resize(listPx, 0)
                .onlyScaleDown()
                .networkPolicy(NetworkPolicy.OFFLINE)
                .into(new Target() {
                    @Override
                    public void onBitmapLoaded(Bitmap bitmap, Picasso.LoadedFrom from) {
                        if (bitmap == null || StationIconCache.isTruncated(bitmap)) {
                            tryLoadIconFromListCache(urls, index + 1, px, requestedUuid);
                            return;
                        }
                        if (!isCurrentStation(requestedUuid)) {
                            return;
                        }
                        Bitmap iconBitmap = bitmap;
                        if (bitmap.getWidth() > px) {
                            int scaledHeight = Math.max(1, (int) (bitmap.getHeight() * px / bitmap.getWidth()));
                            iconBitmap = Bitmap.createScaledBitmap(bitmap, (int) px, scaledHeight, true);
                        }
                        final boolean useCircularIcons = Utils.useCircularIcons(itsContext);
                        if (!useCircularIcons)
                            radioIcon = new BitmapDrawable(getResources(), iconBitmap);
                        else {
                            RoundedBitmapDrawable rb = RoundedBitmapDrawableFactory.create(getResources(), iconBitmap);
                            rb.setCircular(true);
                            radioIcon = new BitmapDrawable(getResources(), rb.getBitmap());
                        }
                        // 顺手写入文件缓存，后续通知/列表加载不再依赖 Picasso 缓存键
                        StationIconCache.getInstance(itsContext).saveIcon(requestedUuid, bitmap,
                                isStationFavorited(requestedUuid));
                        updateNotification();
                        updateMediaSessionMetadata();
                    }

                    @Override
                    public void onBitmapFailed(Exception e, Drawable errorDrawable) {
                        tryLoadIconFromListCache(urls, index + 1, px, requestedUuid);
                    }

                    @Override
                    public void onPrepareLoad(Drawable placeHolderDrawable) {
                    }
                });
    }

    /** 通知大图标的多渠道回退地址：电台图标 → 官网常见图标路径 → Google favicon 服务。 */
    private List<String> buildNotificationIconUrls() {
        List<String> urlsToTry = new ArrayList<>();
        if (currentStation == null) {
            return urlsToTry;
        }
        if (currentStation.hasIcon()) {
            urlsToTry.add(currentStation.IconUrl);
        }
        if (!TextUtils.isEmpty(currentStation.HomePageUrl)) {
            try {
                java.net.URI uri = new java.net.URI(currentStation.HomePageUrl);
                String domain = uri.getHost();
                if (domain != null && !domain.isEmpty()) {
                    String scheme = uri.getScheme() != null ? uri.getScheme() : "https";
                    urlsToTry.add(scheme + "://" + domain + "/apple-touch-icon.png");
                    urlsToTry.add(scheme + "://" + domain + "/apple-touch-icon-precomposed.png");
                    urlsToTry.add(scheme + "://" + domain + "/android-chrome-192x192.png");
                    urlsToTry.add(scheme + "://" + domain + "/favicon.ico");
                    urlsToTry.add("https://www.google.com/s2/favicons?domain=" + domain + "&sz=256");
                }
            } catch (Exception ignored) {}
        }
        return urlsToTry;
    }

    private void tryLoadIconForNotification(final List<String> urls, final int index, final float px,
                                            final String requestedUuid) {
        if (index >= urls.size()) {
            if (!isCurrentStation(requestedUuid)) {
                return;
            }
            radioIcon = createPlaceholderRadioIcon();
            updateNotification();
            // 所有渠道都失败：稍后补试一次。列表/历史随后可能已把图标写入缓存
            scheduleIconRetry(requestedUuid);
            return;
        }

        Picasso.get()
                .load(urls.get(index))
                .resize((int) px, 0)
                .networkPolicy(NetworkPolicy.NO_CACHE)
                .into(new Target() {
                    @Override
                    public void onBitmapLoaded(Bitmap bitmap, Picasso.LoadedFrom from) {
                        if (bitmap != null && StationIconCache.isTruncated(bitmap)) {
                            // 截断下载的半截黑图：不显示也不缓存，继续下一个回退 URL
                            Log.w(TAG, "Notification icon truncated, skipping: " + requestedUuid + " url=" + urls.get(index));
                            tryLoadIconForNotification(urls, index + 1, px, requestedUuid);
                            return;
                        }
                        if (!isCurrentStation(requestedUuid)) {
                            // 期间已切台，丢弃结果，避免旧电台图标盖住当前电台
                            return;
                        }
                        final boolean useCircularIcons = Utils.useCircularIcons(itsContext);
                        if (!useCircularIcons)
                            radioIcon = new BitmapDrawable(getResources(), bitmap);
                        else {
                            RoundedBitmapDrawable rb = RoundedBitmapDrawableFactory.create(getResources(), bitmap);
                            rb.setCircular(true);
                            radioIcon = new BitmapDrawable(getResources(), rb.getBitmap());
                        }
                        // 保存到缓存（用本次请求的电台，而非可能已变化的 currentStation）
                        boolean isFavorite = isStationFavorited(requestedUuid);
                        StationIconCache.getInstance(itsContext).saveIcon(requestedUuid, bitmap, isFavorite);
                        updateNotification();
                        updateMediaSessionMetadata();
                    }

                    @Override
                    public void onBitmapFailed(Exception e, Drawable errorDrawable) {
                        if (!isCurrentStation(requestedUuid)) {
                            return;
                        }
                        tryLoadIconForNotification(urls, index + 1, px, requestedUuid);
                    }

                    @Override
                    public void onPrepareLoad(Drawable placeHolderDrawable) {
                    }
                });
    }

    /**
     * 所有图标渠道都失败时，6 秒后补试一次（每个电台只补一次）。
     * 这段时间内列表/历史/播放页可能已把该电台图标写入磁盘缓存，补试通常能命中。
     */
    private void scheduleIconRetry(final String requestedUuid) {
        if (requestedUuid == null || requestedUuid.equals(iconRetryUuid)) {
            return;
        }
        iconRetryUuid = requestedUuid;
        if (handler == null) {
            return;
        }
        handler.postDelayed(() -> {
            if (isCurrentStation(requestedUuid)) {
                downloadRadioIcon();
            }
        }, 6000);
    }

    /**
     * 判断给定电台是否仍是当前正在加载/播放的电台。
     * 图标异步加载期间用户可能已切台，回调返回时必须据此丢弃过期结果。
     */
    private boolean isCurrentStation(String stationUuid) {
        return currentStation != null && stationUuid != null
                && stationUuid.equals(currentStation.StationUuid);
    }

    private boolean isStationFavorited(String stationUuid) {
        try {
            RadioDroidApp app = (RadioDroidApp) itsContext.getApplicationContext();
            FavouriteManager favMgr = app.getFavouriteManager();
            return favMgr != null && favMgr.has(stationUuid);
        } catch (Exception e) {
            return false;
        }
    }

    private void sendConnectionTypeChangedBroadcast(ConnectivityChecker.ConnectionType connectionType) {
        Intent broadcast = new Intent();
        broadcast.setAction(PLAYER_SERVICE_CONNECTION_TYPE_CHANGED);
        broadcast.putExtra(PLAYER_SERVICE_CONNECTION_TYPE_EXTRA, connectionType.name());
        LocalBroadcastManager.getInstance(itsContext).sendBroadcast(broadcast);
    }

    private void startConnectionTypeListener() {
        connectivityChecker.startListening(PlayerService.this, connectivityCallback);
        sendConnectionTypeChangedBroadcast(ConnectivityChecker.getCurrentConnectionType(PlayerService.this));
    }

    private void stopConnectionTypeListener() {
        connectivityChecker.stopListening(PlayerService.this);
    }

    // ---- 电台累计收听统计（Issue #58 用户建议第 3 点）----
    // 语义：自 App 安装起按电台累计的持久收听时长（区别于旧版仅服务运行期合计的 totalPlayTime）

    /**
     * 收听统计的时长基准：单调时钟。墙钟会被用户手动改时间或 NTP 校时跳变，
     * 前跳会一次性多记、后跳会漏记，极端前跳还会让累计秒数超过解析上限而被整条丢弃。
     */
    private static long listenStatsElapsedRealtime() {
        return SystemClock.elapsedRealtime();
    }

    /** 单次结算时长收敛到 [0, LISTEN_STATS_MAX_DELTA_MS]，防御异常大的时间差。 */
    private static long clampListenStatsDelta(long millis) {
        if (millis <= 0) {
            return 0;
        }
        return Math.min(millis, LISTEN_STATS_MAX_DELTA_MS);
    }

    /** 开始（或继续）当前电台的收听统计会话；换台时先结算上一台。 */
    private void openListenStatsSession() {
        final DataRadioStation station = currentStation;
        if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
            return;
        }
        if (listenStatsSessionStart > 0) {
            if (station.StationUuid.equals(listenStatsStationUuid)) {
                return; // 同一台会话继续，不重置起点
            }
            settleListenStats(); // 换台：先结算上一台
        }
        listenStatsSessionStart = listenStatsElapsedRealtime();
        listenStatsStationUuid = station.StationUuid;
        listenStatsStationName = station.Name;
        listenStatsStationIcon = station.IconUrl;
        if (listenStatsFlushRunnable != null) {
            handler.removeCallbacks(listenStatsFlushRunnable);
            handler.postDelayed(listenStatsFlushRunnable, LISTEN_STATS_FLUSH_INTERVAL_MS);
        }
    }

    /** 结算当前会话：把未落盘时长写入持久统计并关闭会话（无会话时为无害空操作）。 */
    private void settleListenStats() {
        if (listenStatsSessionStart > 0 && listenStatsStationUuid != null && listenStatsManager != null) {
            final long now = listenStatsElapsedRealtime();
            listenStatsManager.addMillis(listenStatsStationUuid, listenStatsStationName,
                    listenStatsStationIcon, clampListenStatsDelta(now - listenStatsSessionStart));
        }
        listenStatsSessionStart = 0;
        if (listenStatsFlushRunnable != null) {
            handler.removeCallbacks(listenStatsFlushRunnable);
        }
    }

    @Override
    public void onStateChanged(final PlayState state, final int audioSessionId) {
        // State changed can be called from the player's thread.

        handler.post(new Runnable() {
            @Override
            public void run() {
                lastErrorFromPlayer = -1;

                switch (state) {
                    case Paused:
                        break;
                    case Playing: {
                        if (playStateIsPlaying) {
                            currentPlayingSessionStart = System.currentTimeMillis();
                            lastPlayStartTime = currentPlayingSessionStart;
                            applyEqualizerAndFadeIn(audioSessionId, currentIsAlarm);
                            openListenStatsSession();
                            break;
                        }

                        enableMediaSession();

                        if (BuildConfig.DEBUG) {
                        }

                        playStateIsPlaying = true;
                        openListenStatsSession();

                        // 播放点击上报（5s 冷却 + 防双计 + 失败静默，异步不阻塞）
                        if (currentStation != null) {
                            ClickReporter.report(itsContext, currentStation);
                        }

                        // 效果会话广播去抖：仅当 sessionId 变化（首次播放或换台）才发 OPEN；
                        // 同一 session 的缓冲抖动、暂停恢复不再重复发送。
                        // 旧逻辑每次 BUFFERING→READY 抖动都发一对 CLOSE/OPEN，三星 SoundAlive
                        // 等系统效果链监听这对广播反复 attach/detach，在 Android 5.x 上每次
                        // 重配置都产生全幅 DSP 瞬态爆音（应用层 setVolume(0) 无法阻挡）。
                        // audioSessionId<=0 时无有效会话，跳过广播避免发出 EXTRA_AUDIO_SESSION=0
                        if (audioSessionId > 0 && audioSessionId != lastEffectSessionId) {
                            if (lastEffectSessionId > 0) {
                                // 换台：旧 session 的效果会话补发 CLOSE
                                Intent close = new Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
                                close.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, lastEffectSessionId);
                                close.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
                                itsContext.sendBroadcast(close);
                            }

                            Intent i = new Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION);
                            i.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId);
                            i.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
                            itsContext.sendBroadcast(i);
                            lastEffectSessionId = audioSessionId;
                        }

                        applyEqualizerAndFadeIn(audioSessionId, currentIsAlarm);
                        break;
                    }
                    default: {
                        // 离开 Playing 状态（缓冲/停止/出错/切换电台）后：
                        // 先取消所有待执行的渐入任务，避免旧 fade-in 回调在缓冲期间继续上调音量
                        // （Android 5.x 残留爆音根因：BUFFERING/切换电台抖动时，旧任务仍被 postDelayed
                        // 执行，用户会听到"少量初始声音"，READY 恢复时又被截断）
                        cancelPendingFadeIn();

                        if (state == PlayState.PrePlaying) {
                            // 中途缓冲抖动：不做硬静音截断。
                            // 旧逻辑 setVolume(0) 会把正在播出的波形瞬间砍到零，
                            // Android 音频栈对音量变化瞬时应用（无 ramp），满幅→0 的
                            // 数字阶跃本身就是响亮的 click。让 sink 中已缓冲的数据以
                            // 当前增益自然播完并 underrun 静音，衔接更平滑。
                        } else {
                            // 暂停/停止/出错：立即静音（无输出或即将销毁，截断无听感代价）
                            if (radioPlayer != null) {
                                radioPlayer.setVolume(0f);
                            }
                        }

                        // 缓冲（PrePlaying）时保留均衡器实例：即使不重建，反复
                        // release + attach 也会触发 Android 5.x 的 AudioFlinger
                        // 效果链瞬态爆音。仅停止（Idle）时释放，由下次 applyEqualizerSettings
                        // 在 session 变化时重建（session 复用逻辑保证同 session 不重建）。
                        if (state == PlayState.Idle) {
                            releaseServiceEqualizer();
                        }
                        // 离开 Playing 状态（缓冲/停止/出错）后，下次 Playing 需重新初始化音量与均衡器
                        eqAndFadeInitialized = false;

                        if (state != PlayState.PrePlaying) {
                            // 对外控制打通：有可续播电台（暂停/出错时）也保持会话激活，便于外部续播
                            if (currentStation == null) {
                                disableMediaSession();
                            }
                        }

                        // 效果会话广播去抖：仅在会话真正终结（Idle）时发 CLOSE。
                        // 缓冲抖动/暂停不发——效果链保持附着，恢复播放时也不再重发 OPEN，
                        // 避免 5.x 上系统效果链（三星 SoundAlive 等）反复重配置产生爆音。
                        // 换台时旧 session 的 CLOSE 由 Playing 分支按 sessionId 变化补发。
                        if (state == PlayState.Idle && lastEffectSessionId > 0) {
                            Intent i = new Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
                            i.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, lastEffectSessionId);
                            i.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
                            itsContext.sendBroadcast(i);
                            lastEffectSessionId = 0;
                        }

                        if (state == PlayState.Idle) {
                            stop();
                        }

                        break;
                    }
                }

                if (state != PlayState.Playing && playStateIsPlaying && currentPlayingSessionStart > 0) {
                    totalPlayTimeAccumulatedMillis += System.currentTimeMillis() - currentPlayingSessionStart;
                    currentPlayingSessionStart = 0;
                }
                // 离开播放态（缓冲/暂停/停止/出错）：结算当前电台收听会话并关闭周期落盘
                if (state != PlayState.Playing && listenStatsSessionStart > 0) {
                    settleListenStats();
                }
                if (state != PlayState.Playing) {
                    playStateIsPlaying = false;
                }

                if (state == PlayState.Playing) {
                    startConnectionTypeListener();
                } else {
                    stopConnectionTypeListener();
                }

                updateNotification(state);

                final Intent intent = new Intent();
                intent.setAction(PLAYER_SERVICE_STATE_CHANGE);
                intent.putExtra(PLAYER_SERVICE_STATE_EXTRA_KEY, (Parcelable) state);
                LocalBroadcastManager.getInstance(itsContext).sendBroadcast(intent);
            }
        });
    }

    @Override
    public void onPlayerWarning(int messageId) {
        onPlayerError(messageId);
    }

    @Override
    public void onPlayerError(int messageId) {
        handler.post(() -> {
            PlayerService.this.lastErrorFromPlayer = messageId;

            toastOnUi(messageId);
            updateNotification();
        });
    }

    @Override
    public void onBufferedTimeUpdate(long bufferedMs) {

    }

    @Override
    public void foundShoutcastStream(ShoutcastInfo info, boolean isHls) {
        this.streamInfo = info;
        this.isHls = isHls;
        if (info != null) {
//            if (info.audioName != null) {
//                if (!info.audioName.trim().equals("")) {
//                    currentStationName = info.audioName.trim();
//                }
//            }

            if (BuildConfig.DEBUG) {
            }
        }
        sendBroadCast(PLAYER_SERVICE_META_UPDATE);
    }

    @Override
    public void foundLiveStreamInfo(final StreamLiveInfo liveInfo) {
        // 此回调由 ExoPlayer/IcyDataSource 在子线程触发，而 currentStation、liveInfo、
        // radioPlayer.getPlayState() 等字段均在主线程修改。直接在子线程访问会引发：
        // 1) oldLiveInfo.getTitle().equals(...) 在 getTitle() 返回 null 时 NPE；
        // 2) updateNotification() 读取 currentStation.StationUuid 时 currentStation 已被切到新电台或为 null；
        // 3) 通知显示错误电台、轨道历史写入错误 stationUuid。
        // 因此将整个方法体 post 到主 handler 串行化执行
        handler.post(() -> handleLiveStreamInfo(liveInfo));
    }

    private void handleLiveStreamInfo(final StreamLiveInfo liveInfo) {
            StreamLiveInfo oldLiveInfo = this.liveInfo;
            this.liveInfo = liveInfo;

            // null 安全的 title 比较：oldLiveInfo 或其 title 为 null 时视为变化
            String oldTitle = oldLiveInfo == null ? null : oldLiveInfo.getTitle();
            String newTitle = liveInfo.getTitle();
            boolean titleChanged = oldTitle == null ? newTitle != null : !oldTitle.equals(newTitle);

            if (titleChanged) {
                sendBroadCast(PLAYER_SERVICE_META_UPDATE);
                updateNotification();
                // 曲目变化时同步刷新媒体卡片信息（否则媒体卡片仍显示上一曲或电台名）
                updateMediaSessionMetadata();

                // currentStation 可能在切台过程中被置 null，必须防御
                if (currentStation == null) {
                    return;
                }

                // 空白标题（StreamLiveInfo 已将纯空白归一为空串）不入曲目历史：
                // 电台未提供有效曲目元数据时，入库空白条目会在曲目历史列表显示为空白行
                if (TextUtils.isEmpty(newTitle)) {
                    return;
                }

                Calendar calendar = Calendar.getInstance();
                Date currentTime = calendar.getTime();

                trackHistoryRepository.getLastInsertedHistoryItem((trackHistoryEntry, dao) -> {
                    if (trackHistoryEntry != null && liveInfo.getTitle() != null
                            && liveInfo.getTitle().equals(trackHistoryEntry.title)) {
                        // Prevent from generating several same entries when rapidly doing pause and resume.
                        trackHistoryEntry.endTime = new Date(0);
                        dao.update(trackHistoryEntry);
                    } else {
                        dao.setCurrentPlayingTrackEndTime(currentTime);

                        TrackHistoryEntry newTrackHistoryEntry = new TrackHistoryEntry();
                        newTrackHistoryEntry.stationUuid = currentStation.StationUuid;
                        newTrackHistoryEntry.artist = liveInfo.getArtist();
                        newTrackHistoryEntry.title = liveInfo.getTitle();
                        newTrackHistoryEntry.track = liveInfo.getTrack();
                        newTrackHistoryEntry.stationIconUrl = currentStation.IconUrl;
                        newTrackHistoryEntry.startTime = currentTime;
                        newTrackHistoryEntry.endTime = new Date(0);

                        trackHistoryRepository.insert(newTrackHistoryEntry);
                    }
                });
            }
    }

    // ============ 音量归零自动暂停 ============

    private void registerVolumeChangeReceiver() {
        if (volumeChangeReceiver != null) return;

        volumeChangeReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                checkHeadsetZeroVolumePause();
            }
        };

        IntentFilter filter = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
        registerSystemReceiver(volumeChangeReceiver, filter);
    }

    /**
     * 注册只监听系统广播的接收器。
     * Android 13+ 对 context-registered receiver 要求显式声明导出标志，
     * targetSdk 34+ 的设备上缺省标志会抛 SecurityException 导致播放服务崩溃。
     * 这些广播只由系统发出，用 NOT_EXPORTED 即可收到，同时不允许其它应用伪造。
     */
    private void registerSystemReceiver(BroadcastReceiver receiver, IntentFilter filter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, filter);
        }
    }

    /**
     * 当系统音量调至 0 且对应音频设备连接时，根据设置自动暂停播放。
     * 优先级：有线耳机 > 蓝牙耳机 > 内置扬声器（无耳机连接时）
     */
    private void checkHeadsetZeroVolumePause() {
        // 闹钟期间不再跳过零音量暂停检查：startAlarmVolumeOverride 已确保系统音量 ≥ 1，
        // 且渐增只在应用层做、绝不写系统音量，因此任何 volume=0 必定是用户手动操作。
        if (audioManager == null) return;

        int curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (curVol > 0) return;

        // 投放模式下手机音量与音箱音量无关，不能因为手机静音就停掉音箱
        if (remoteDlnaMode) return;

        if (!PlayerServiceUtil.isPlaying()) return;

        boolean pauseOnWiredZero = sharedPref != null && sharedPref.getBoolean("pause_on_wired_headset_zero_volume", false);
        boolean pauseOnBluetoothZero = sharedPref != null && sharedPref.getBoolean("pause_on_bluetooth_headset_zero_volume", false);
        boolean pauseOnSpeakerZero = sharedPref != null && sharedPref.getBoolean("pause_on_speaker_zero_volume", false);

        if (!pauseOnWiredZero && !pauseOnBluetoothZero && !pauseOnSpeakerZero) return;

        if (pauseOnWiredZero && audioDeviceMonitor != null && audioDeviceMonitor.isWiredHeadsetConnected()) {
            Log.d(TAG, "Wired headset volume reached 0, pausing playback");
            PlayerServiceUtil.pause(PauseReason.USER);
            return;
        }

        if (pauseOnBluetoothZero && audioDeviceMonitor != null && audioDeviceMonitor.isBluetoothAudioConnected()) {
            Log.d(TAG, "Bluetooth headset volume reached 0, pausing playback");
            PlayerServiceUtil.pause(PauseReason.USER);
            return;
        }

        // 内置扬声器：仅在没有耳机连接时生效
        if (pauseOnSpeakerZero && audioDeviceMonitor != null
                && !audioDeviceMonitor.isWiredHeadsetConnected()
                && !audioDeviceMonitor.isBluetoothAudioConnected()) {
            Log.d(TAG, "Speaker volume reached 0 (no headset connected), pausing playback");
            PlayerServiceUtil.pause(PauseReason.USER);
        }
    }

    private void unregisterVolumeChangeReceiver() {
        if (volumeChangeReceiver != null) {
            try {
                unregisterReceiver(volumeChangeReceiver);
            } catch (Exception ignored) {}
            volumeChangeReceiver = null;
        }
    }
}
