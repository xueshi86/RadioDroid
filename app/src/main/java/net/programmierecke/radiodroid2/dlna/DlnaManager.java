package net.programmierecke.radiodroid2.dlna;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;

import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * DLNA 设备发现与播放控制。
 * <p>
 * 发现按引用计数启停：应用内面板打开时开始，关闭时结束；后续系统媒体输出面板也会复用它。
 * <p>
 * 本类持有并操作 {@link StreamRelayServer}（Media3 标记 @UnstableApi 的底层 API），
 * 以 @OptIn 显式声明依赖，与其他 Media3 依赖类的处理方式一致。
 */
@OptIn(markerClass = UnstableApi.class)
public class DlnaManager {
    private static final String TAG = "DlnaManager";

    public interface Listener {
        void onDevicesChanged(List<DlnaDevice> devices);

        void onDiscoveryFinished();

        void onPlaybackStateChanged();
    }

    public interface PlaybackCallback {
        void onStarted();

        void onError(String message);
    }

    private final Context context;
    private final SsdpDiscovery discovery;
    private final DlnaSoapClient soapClient = new DlnaSoapClient();
    private final List<DlnaDevice> devices = new CopyOnWriteArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    /** 状态轮询单独一条线程，避免 SOAP 超时拖慢播放/停止操作 */
    private final ExecutorService pollExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    /**
     * 中继会话的落盘记录。音箱播放的是本机中继地址，一旦进程被系统回收或覆盖安装，
     * 中继消失而音箱仍停在 PLAYING（灯常亮、无声、时间不走），有的渲染器不会自行超时。
     * 记录中继会话后，进程下次启动时给残留会话补发一次 Stop，让音箱回到 STOPPED。
     */
    private static final String PREFS_NAME = "dlna_session";
    private static final String PREF_STALE_AVT_URL = "stale_avtransport_url";
    private static final String PREF_STALE_UDN = "stale_udn";
    /** 面板打开期间的重新扫描间隔，让后上线的音箱也能被发现。 */
    private static final long DISCOVERY_RESCAN_INTERVAL_MS = 15_000;
    /** 超过该时间未再被发现的设备视为已下线（当前正在使用的设备除外）。 */
    private static final long DEVICE_STALE_TIMEOUT_MS = 60_000;
    /** 直链投放后多久内被音箱停掉，视为“不支持该地址/编码”并自动改用中继重试。 */
    private static final long DIRECT_FALLBACK_WINDOW_MS = 15_000;

    private static final PlaybackCallback NO_OP_CALLBACK = new PlaybackCallback() {
        @Override
        public void onStarted() {
        }

        @Override
        public void onError(String message) {
        }
    };
    private final SharedPreferences sessionPrefs;
    /** 残留会话清理是否正在进行，避免发现开始时并发重试。 */
    private boolean staleCleanupInProgress;

    private int discoveryReferences;
    private boolean pollingTransport;

    /** 保护会话状态（currentDevice/currentStation/playing/paused/relay）上的复合操作。 */
    private final Object stateLock = new Object();

    private volatile DlnaDevice currentDevice;
    private volatile DataRadioStation currentStation;
    private volatile boolean playing;
    private volatile boolean paused;
    private volatile StreamRelayServer relay;
    private volatile long playRequestedAt;
    /** 播放/停止请求的代次：新请求会让在途的旧请求失效，避免停止后又被旧请求拉起来。 */
    private int sessionGeneration;
    /** 每次应用本地或轮询得到的状态时递增，用于丢弃过期的轮询结果。 */
    private long stateVersion;
    /** 本次播放的回调，中继在启动阶段失败时用它回报错误。 */
    @Nullable
    private volatile PlaybackCallback activeCallback;

    /** 本次直链投放的原始地址与是否走中继，用于失败后回退中继。 */
    @Nullable
    private String currentStreamUrl;
    private boolean currentSessionRelayed;
    /** 中继解码上游流解析到的最新曲目信息，进入会话时补发给播放服务。 */
    @Nullable
    private StreamLiveInfo currentLiveInfo;
    /** 本次会话是否已尝试过“直链失败→中继”的回退，避免反复重试。 */
    private boolean relayFallbackTried;
    /** 正在等待回退中继启动，期间忽略轮询到 STOPPED（否则会提前收掉会话）。 */
    private boolean fallbackInProgress;

    public DlnaManager(Context context) {
        this.context = context.getApplicationContext();
        this.discovery = new SsdpDiscovery(this.context);
        this.sessionPrefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        cleanupStaleRelaySession();
    }

    /**
     * 上次进程结束前若仍有中继投放，音箱可能停在“播放中”等待一个已不存在的流。
     * 启动时补发 Stop（仅中继会话，直链投放不受影响）。
     * <p>
     * 只有 Stop 成功才清除落盘记录：启动时 Wi-Fi 往往尚未就绪，失败后保留记录，
     * 待下次发现开始（即用户打开面板）时重试，否则音箱会一直停在中继死链上。
     */
    private void cleanupStaleRelaySession() {
        synchronized (stateLock) {
            if (staleCleanupInProgress) {
                return;
            }
            staleCleanupInProgress = true;
        }
        executor.execute(() -> {
            String avtUrl;
            String udn;
            boolean stopped = false;
            synchronized (stateLock) {
                // 本进程已开始投放（或刚写入新记录）时，落盘记录属于当前会话，不能当残留清理
                if (relay != null || currentDevice != null) {
                    staleCleanupInProgress = false;
                    return;
                }
                avtUrl = sessionPrefs.getString(PREF_STALE_AVT_URL, null);
                udn = sessionPrefs.getString(PREF_STALE_UDN, null);
            }
            if (avtUrl != null && udn != null) {
                try {
                    soapClient.stop(new DlnaDevice(udn, null, null, "", avtUrl, null));
                    stopped = true;
                    Log.i(TAG, "Stopped stale relay session on " + udn);
                } catch (IOException e) {
                    Log.w(TAG, "Unable to stop stale relay session on " + udn + ", will retry later", e);
                }
            }
            synchronized (stateLock) {
                staleCleanupInProgress = false;
                if (stopped) {
                    sessionPrefs.edit().clear().apply();
                }
            }
        });
    }

    /** 中继投放期间落盘音箱地址，供进程异常结束后自愈。 */
    private void rememberRelaySession(@NonNull DlnaDevice device) {
        sessionPrefs.edit()
                .putString(PREF_STALE_AVT_URL, device.avTransportControlUrl)
                .putString(PREF_STALE_UDN, device.udn)
                .apply();
    }

    private void forgetRelaySession() {
        if (sessionPrefs.contains(PREF_STALE_AVT_URL)) {
            sessionPrefs.edit().clear().apply();
        }
    }

    public void addListener(@NonNull Listener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(@NonNull Listener listener) {
        listeners.remove(listener);
    }

    public synchronized void beginDiscovery() {
        discoveryReferences++;
        if (discoveryReferences == 1) {
            Log.d(TAG, "Starting DLNA discovery");
            // 启动时 Wi-Fi 可能还没就绪，打开面板（网络通常已可用）时再补一次残留清理
            cleanupStaleRelaySession();
            discovery.start(new SsdpDiscovery.Listener() {
                @Override
                public void onDeviceFound(DlnaDevice device) {
                    device.lastSeen = SystemClock.elapsedRealtime();
                    boolean replaced = false;
                    for (int i = 0; i < devices.size(); i++) {
                        if (devices.get(i).udn.equals(device.udn)) {
                            devices.set(i, device);
                            replaced = true;
                            break;
                        }
                    }
                    if (!replaced) {
                        devices.add(device);
                    }
                    notifyDevicesChanged();
                }

                @Override
                public void onFinished() {
                    // 每轮扫描结束后清掉一段时间内没再出现的设备，避免面板长期显示已下线音箱
                    pruneStaleDevices();
                    for (Listener listener : listeners) {
                        listener.onDiscoveryFinished();
                    }
                }
            });
            mainHandler.removeCallbacks(discoveryRescan);
            mainHandler.postDelayed(discoveryRescan, DISCOVERY_RESCAN_INTERVAL_MS);
            updateTransportPolling();
        }
    }

    public synchronized void endDiscovery() {
        if (discoveryReferences > 0) {
            discoveryReferences--;
        }
        if (discoveryReferences == 0) {
            Log.d(TAG, "Stopping DLNA discovery");
            mainHandler.removeCallbacks(discoveryRescan);
            discovery.stop();
            updateTransportPolling();
        }
    }

    /** 面板打开期间周期性重扫，覆盖“音箱在首次扫描之后才上电”的情况。 */
    private final Runnable discoveryRescan = new Runnable() {
        @Override
        public void run() {
            if (discoveryReferences <= 0) {
                return;
            }
            discovery.restart();
            mainHandler.postDelayed(this, DISCOVERY_RESCAN_INTERVAL_MS);
        }
    };

    /** 移除超过阈值未再被发现的设备；正在投放/暂停的设备保留，它由 SOAP 状态轮询负责。 */
    private void pruneStaleDevices() {
        long now = SystemClock.elapsedRealtime();
        DlnaDevice current = currentDevice;
        boolean removed = false;
        for (DlnaDevice device : devices) {
            if (current != null && current.udn.equals(device.udn)) {
                continue;
            }
            if (device.lastSeen > 0 && now - device.lastSeen > DEVICE_STALE_TIMEOUT_MS) {
                if (devices.remove(device)) {
                    removed = true;
                }
            }
        }
        if (removed) {
            notifyDevicesChanged();
        }
    }

    /**
     * 面板打开期间、以及存在活动投放设备期间都要轮询：音箱端也可能被遥控器/语音停掉，
     * 界面与中继都必须跟随设备的真实状态。
     */
    private synchronized void updateTransportPolling() {
        boolean shouldPoll = discoveryReferences > 0 || currentDevice != null;
        if (shouldPoll && !pollingTransport) {
            pollingTransport = true;
            mainHandler.removeCallbacks(transportPoll);
            mainHandler.post(transportPoll);
        } else if (!shouldPoll && pollingTransport) {
            pollingTransport = false;
            mainHandler.removeCallbacks(transportPoll);
        }
    }

    /**
     * 轮询音箱的真实传输状态。
     */
    private final Runnable transportPoll = new Runnable() {
        @Override
        public void run() {
            if (!pollingTransport) {
                return;
            }
            DlnaDevice device;
            int generation;
            long version;
            synchronized (stateLock) {
                device = currentDevice;
                generation = sessionGeneration;
                version = stateVersion;
            }
            if (device != null) {
                pollExecutor.execute(() -> refreshTransportState(device, generation, version));
            }
            mainHandler.postDelayed(this, 2000);
        }
    };

    private void refreshTransportState(@NonNull DlnaDevice device, int generation, long version) {
        String state;
        try {
            state = soapClient.getTransportState(device);
        } catch (IOException e) {
            return;
        }
        device.transportState = state;

        Boolean newPlaying = null;
        boolean exitSession = false;
        boolean doFallback = false;
        DataRadioStation fallbackStation = null;
        String fallbackUrl = null;
        DlnaDevice fallbackDevice = null;
        PlaybackCallback fallbackCallback = null;
        synchronized (stateLock) {
            // 轮询期间用户可能已停止/切换投放：过期结果必须丢弃，
            // 否则 currentDevice 已清空还会被写回“播放中”，而轮询已停，状态再无机会纠正。
            if (generation != sessionGeneration || version != stateVersion || device != currentDevice) {
                return;
            }

            if ("PLAYING".equalsIgnoreCase(state) || "TRANSITIONING".equalsIgnoreCase(state)) {
                if (!playing || paused) {
                    playing = true;
                    paused = false;
                    newPlaying = true;
                }
            } else if (state != null && state.toUpperCase(Locale.US).startsWith("PAUSED")) {
                if (playing || !paused) {
                    playing = false;
                    paused = true;
                    newPlaying = false;
                }
            } else {
                // 回退中继启动期间音箱仍是 STOPPED，不能据此收掉会话
                if (fallbackInProgress) {
                    return;
                }
                // 刚下发播放时渲染器可能还停留在 STOPPED，给它几秒切换时间
                if (SystemClock.elapsedRealtime() - playRequestedAt < 6000) {
                    return;
                }
                if (!playing) {
                    if (paused) {
                        // 是我们自己暂停的（部分设备暂停后上报 STOPPED），保留状态等待用户点播放
                        Log.d(TAG, "Device reported " + state + " while paused, keep paused state");
                    }
                    return;
                }
                long sincePlay = SystemClock.elapsedRealtime() - playRequestedAt;
                if (!currentSessionRelayed && !relayFallbackTried
                        && sincePlay < DIRECT_FALLBACK_WINDOW_MS
                        && currentStation != null && currentStreamUrl != null) {
                    // 直链刚下发就被音箱停掉：多半是不支持该地址/编码，自动改用中继重试一次
                    relayFallbackTried = true;
                    fallbackInProgress = true;
                    doFallback = true;
                    fallbackStation = currentStation;
                    fallbackUrl = currentStreamUrl;
                    fallbackDevice = currentDevice;
                    fallbackCallback = activeCallback;
                    Log.i(TAG, "Direct playback stopped early, retry via relay");
                } else {
                    // 播放中被动停止（音箱按键/语音关机等）：收掉中继并清空会话，界面回到“未投放”
                    playing = false;
                    paused = false;
                    stopRelay();
                    currentDevice = null;
                    currentStation = null;
                    currentStreamUrl = null;
                    currentSessionRelayed = false;
                    currentLiveInfo = null;
                    relayFallbackTried = false;
                    exitSession = true;
                }
            }
            stateVersion++;
        }

        if (doFallback) {
            final DataRadioStation station = fallbackStation;
            final String url = fallbackUrl;
            final DlnaDevice deviceForFallback = fallbackDevice;
            final PlaybackCallback callback = fallbackCallback != null ? fallbackCallback : NO_OP_CALLBACK;
            executor.execute(() -> playInternal(station, url, deviceForFallback, callback, true));
        } else if (exitSession) {
            notifyPlaybackStateChanged();
            updateTransportPolling();
            PlayerServiceUtil.exitDlnaPlayback();
        } else if (newPlaying != null) {
            PlayerServiceUtil.updateDlnaPlaybackState(newPlaying);
            notifyPlaybackStateChanged();
        }
    }

    @NonNull
    public List<DlnaDevice> getDevices() {
        return new ArrayList<>(devices);
    }

    public boolean isDiscovering() {
        return discovery.isRunning();
    }

    @Nullable
    public DlnaDevice getCurrentDevice() {
        return currentDevice;
    }

    public boolean isPlaying() {
        return playing;
    }

    public boolean isPaused() {
        return paused;
    }

    public boolean isCurrentDevice(@NonNull DlnaDevice device) {
        DlnaDevice current = currentDevice;
        return current != null && current.udn.equals(device.udn);
    }

    /**
     * 当前 DLNA 会话是否正在播放指定电台。用于区分“同一电台的暂停/继续”
     * 与“把音箱切换到另一个电台”。
     */
    public boolean isCurrentStation(@Nullable DataRadioStation station) {
        DataRadioStation current = currentStation;
        if (current == null || station == null) {
            return false;
        }
        if (!current.StationUuid.isEmpty() && !station.StationUuid.isEmpty()) {
            return current.StationUuid.equals(station.StationUuid);
        }
        return current.Name != null && current.Name.equals(station.Name)
                && current.StreamUrl != null && current.StreamUrl.equals(station.StreamUrl);
    }

    @Nullable
    public DataRadioStation getCurrentStation() {
        return currentStation;
    }

    public void play(@NonNull DataRadioStation station, @NonNull String url,
                     @NonNull DlnaDevice device, @NonNull PlaybackCallback callback) {
        playInternal(station, url, device, callback, false);
    }

    /**
     * @param forceRelay true 表示忽略 {@link #needsRelay} 强制走中继，
     *                   用于“直链投放失败后自动回退中继”的场景。
     */
    private void playInternal(@NonNull DataRadioStation station, @NonNull String url,
                              @NonNull DlnaDevice device, @NonNull PlaybackCallback callback,
                              boolean forceRelay) {
        final int generation;
        synchronized (stateLock) {
            generation = ++sessionGeneration;
            activeCallback = callback;
            // 新会话开始先清掉上一台电台的曲目信息，避免界面短暂显示过时内容
            currentLiveInfo = null;
            if (!forceRelay) {
                // 新的用户点播：重置本次会话的回退标记
                relayFallbackTried = false;
                fallbackInProgress = false;
            }
        }

        executor.execute(() -> {
            String targetUrl = url;
            StreamRelayServer startedRelay = null;

            if (forceRelay || needsRelay(station, url)) {
                stopRelay();
                StreamRelayServer newRelay = new StreamRelayServer(context);
                newRelay.setListener(new StreamRelayServer.Listener() {
                    @Override
                    public void onRelayFailed(@NonNull String message) {
                        handleRelayFailure(newRelay, message);
                    }

                    @Override
                    public void onStreamLiveInfo(@NonNull StreamLiveInfo liveInfo) {
                        handleRelayLiveInfo(newRelay, liveInfo);
                    }
                });
                try {
                    targetUrl = newRelay.start(url);
                } catch (IOException e) {
                    newRelay.setListener(null);
                    newRelay.stop();
                    Log.e(TAG, "Unable to start DLNA relay", e);
                    reportPlayError(generation, callback, e.getMessage());
                    abortFallbackSession(generation, forceRelay);
                    return;
                }
                startedRelay = newRelay;

                boolean superseded;
                synchronized (stateLock) {
                    superseded = generation != sessionGeneration;
                    if (!superseded) {
                        relay = newRelay;
                    }
                }
                if (superseded) {
                    newRelay.setListener(null);
                    newRelay.stop();
                    return;
                }
            } else {
                stopRelay();
                // 直链投放不写落盘记录；先清掉上个进程遗留的残留记录，避免之后的清理误停新会话
                forgetRelaySession();
            }

            // 切换到别的音箱时先停掉前一个：直链投放没有中继可断，不显式 Stop 会一直响下去
            DlnaDevice previous;
            synchronized (stateLock) {
                previous = currentDevice;
            }
            if (previous != null && !previous.udn.equals(device.udn)) {
                stopDeviceWithRetry(previous);
                if (isSuperseded(generation)) {
                    releaseRelay(startedRelay);
                    return;
                }
            }

            try {
                Log.i(TAG, "Playing " + station.Name + " on " + device.getDisplayName()
                        + ", url=" + url + ", target=" + targetUrl);
                // 部分渲染器在暂停/播放状态下直接换 URI 会忽略随后的 Play，先 Stop 一次保证状态干净
                try {
                    soapClient.stop(device);
                } catch (IOException e) {
                    Log.w(TAG, "Unable to stop before switching station", e);
                }
                soapClient.setAvTransportUri(device, targetUrl, station.Name);
                soapClient.play(device);
            } catch (IOException e) {
                releaseRelay(startedRelay);
                Log.w(TAG, "Unable to play on " + device.getDisplayName(), e);
                reportPlayError(generation, callback, e.getMessage());
                abortFallbackSession(generation, forceRelay);
                return;
            }

            final StreamRelayServer sessionRelay = startedRelay;
            mainHandler.post(() -> {
                boolean superseded;
                synchronized (stateLock) {
                    superseded = generation != sessionGeneration;
                    if (!superseded) {
                        playRequestedAt = SystemClock.elapsedRealtime();
                        device.transportState = "PLAYING";
                        currentDevice = device;
                        currentStation = station;
                        currentStreamUrl = url;
                        currentSessionRelayed = sessionRelay != null;
                        relayFallbackTried = false;
                        fallbackInProgress = false;
                        playing = true;
                        paused = false;
                        stateVersion++;
                        if (sessionRelay != null) {
                            // 中继投放：音箱依赖本机进程，记录会话以便进程被结束后自愈
                            rememberRelaySession(device);
                        }
                    }
                }
                if (superseded) {
                    // 只回收本次请求创建的中继，别误停后来请求创建的那一个
                    releaseRelay(sessionRelay);
                    return;
                }
                updateTransportPolling();
                // 通知栏/媒体会话切到“正在 <设备> 上播放”，播放控制路由回 DlnaManager
                PlayerServiceUtil.enterDlnaPlayback(station, device.getDisplayName());
                StreamLiveInfo pendingLiveInfo;
                synchronized (stateLock) {
                    pendingLiveInfo = currentLiveInfo;
                }
                if (pendingLiveInfo != null) {
                    // 中继在会话建立前就已解析到曲目信息时补发一次，避免 enterDlnaPlayback 清空后丢失
                    PlayerServiceUtil.updateDlnaLiveInfo(pendingLiveInfo);
                }
                notifyPlaybackStateChanged();
                // 保留 activeCallback：中继在播放中失败（上游断开/格式异常）时还要用它提示用户
                callback.onStarted();
            });
        });
    }

    /**
     * 转发放置中继解析到的实时曲目信息。切到主线程串行处理，
     * 保证与“建立新投放会话”的先后顺序一致，旧中继的迟到回调不会覆盖新电台。
     */
    private void handleRelayLiveInfo(@NonNull StreamRelayServer source, @NonNull StreamLiveInfo liveInfo) {
        mainHandler.post(() -> {
            synchronized (stateLock) {
                if (relay != source) {
                    return;
                }
                currentLiveInfo = liveInfo;
            }
            PlayerServiceUtil.updateDlnaLiveInfo(liveInfo);
        });
    }

    /** 回退中继也启动失败时，回滚整个投放会话，避免界面停在“播放中”。 */
    private void abortFallbackSession(int generation, boolean fallbackAttempt) {
        if (!fallbackAttempt) {
            return;
        }
        synchronized (stateLock) {
            if (generation != sessionGeneration) {
                return;
            }
            fallbackInProgress = false;
        }
        stop();
    }

    private boolean isSuperseded(int generation) {
        synchronized (stateLock) {
            return generation != sessionGeneration;
        }
    }

    private void reportPlayError(int generation, @NonNull PlaybackCallback callback,
                                 @Nullable String message) {
        boolean current;
        synchronized (stateLock) {
            current = generation == sessionGeneration;
            if (current) {
                activeCallback = null;
            }
        }
        if (current) {
            mainHandler.post(() -> callback.onError(message));
        }
    }

    /** 停止并回收指定中继；只有它仍是当前中继时才清除落盘的自愈记录。 */
    private void releaseRelay(@Nullable StreamRelayServer server) {
        if (server == null) {
            return;
        }
        boolean wasCurrent;
        synchronized (stateLock) {
            wasCurrent = relay == server;
            if (wasCurrent) {
                relay = null;
            }
        }
        server.setListener(null);
        server.stop();
        if (wasCurrent) {
            forgetRelaySession();
        }
    }

    /**
     * 中继无法解码上游流（例如电台本身无响应）。回滚 DLNA 状态、让音箱停下，
     * 并通过本次播放的回调提示用户，而不是让音箱停在“播放中”却无声。
     */
    private void handleRelayFailure(@NonNull StreamRelayServer source, @NonNull String message) {
        DlnaDevice device;
        PlaybackCallback callback;
        synchronized (stateLock) {
            if (relay != source) {
                // 已经切到别的电台/设备，旧会话的失败忽略
                return;
            }
            device = currentDevice;
            callback = activeCallback;
            relay = null;
            currentDevice = null;
            currentStation = null;
            currentStreamUrl = null;
            currentSessionRelayed = false;
            currentLiveInfo = null;
            relayFallbackTried = false;
            fallbackInProgress = false;
            playing = false;
            paused = false;
            activeCallback = null;
            sessionGeneration++;
            stateVersion++;
            forgetRelaySession();
        }

        notifyPlaybackStateChanged();
        // 清空 currentDevice 后必须重算轮询，否则轮询线程会每 2 秒空转下去
        updateTransportPolling();
        PlayerServiceUtil.exitDlnaPlayback();

        if (device != null) {
            executor.execute(() -> stopDeviceWithRetry(device));
        }

        if (callback != null) {
            callback.onError(message);
        }
    }

    /**
     * 停止渲染器，失败时重试一次。直链投放没有中继断流兜底，
     * 首次 Stop 因网络抖动失败会让音箱一直播放，且界面上已经没有控制入口。
     */
    private void stopDeviceWithRetry(@NonNull DlnaDevice device) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                soapClient.stop(device);
                device.transportState = "STOPPED";
                return;
            } catch (IOException e) {
                Log.w(TAG, "Unable to stop DLNA device " + device.getDisplayName()
                        + " (attempt " + attempt + ")", e);
                if (attempt == 2) {
                    return;
                }
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * HTTPS、AAC/AAC+、HLS 等音箱无法直接处理的流，通过本机中继解码为 WAV 再推送。
     */
    private boolean needsRelay(@NonNull DataRadioStation station, @NonNull String url) {
        String lowerUrl = url.toLowerCase(Locale.US);
        if (lowerUrl.startsWith("https://")) {
            return true;
        }
        if (station.Hls || lowerUrl.contains(".m3u8")) {
            return true;
        }
        String codec = station.Codec == null ? "" : station.Codec.toUpperCase(Locale.US);
        return codec.contains("AAC") || codec.contains("OPUS") || codec.contains("VORBIS");
    }

    private void stopRelay() {
        StreamRelayServer currentRelay;
        synchronized (stateLock) {
            currentRelay = relay;
            relay = null;
        }
        if (currentRelay != null) {
            // 主动停止时不应再回报“中继失败”
            currentRelay.setListener(null);
            currentRelay.stop();
            forgetRelaySession();
        }
    }

    public void pause() {
        final DlnaDevice device;
        final int generation;
        synchronized (stateLock) {
            device = currentDevice;
            if (device == null) {
                return;
            }
            generation = sessionGeneration;
            StreamRelayServer currentRelay = relay;
            if (currentRelay != null) {
                currentRelay.pause();
            }
        }
        executor.execute(() -> {
            try {
                soapClient.pause(device);
            } catch (IOException e) {
                Log.w(TAG, "Unable to pause DLNA playback", e);
                return;
            }
            synchronized (stateLock) {
                // 期间可能已停止/切换到别的设备，避免把旧会话状态写回新会话
                if (generation != sessionGeneration || device != currentDevice) {
                    return;
                }
                device.transportState = "PAUSED_PLAYBACK";
                playing = false;
                paused = true;
                stateVersion++;
            }
            PlayerServiceUtil.updateDlnaPlaybackState(false);
            notifyPlaybackStateChanged();
        });
    }

    public void resume() {
        final DlnaDevice device;
        final int generation;
        synchronized (stateLock) {
            device = currentDevice;
            if (device == null) {
                return;
            }
            generation = sessionGeneration;
            StreamRelayServer currentRelay = relay;
            if (currentRelay != null) {
                currentRelay.resume();
            }
        }
        executor.execute(() -> {
            try {
                soapClient.play(device);
            } catch (IOException e) {
                Log.w(TAG, "Unable to resume DLNA playback", e);
                return;
            }
            synchronized (stateLock) {
                if (generation != sessionGeneration || device != currentDevice) {
                    return;
                }
                device.transportState = "PLAYING";
                playing = true;
                paused = false;
                stateVersion++;
            }
            PlayerServiceUtil.updateDlnaPlaybackState(true);
            notifyPlaybackStateChanged();
        });
    }

    public void stop() {
        DlnaDevice device;
        synchronized (stateLock) {
            // 递增代次，让仍在途的播放请求作废，避免“停止”后音箱又被拉起来
            sessionGeneration++;
            stateVersion++;
            device = currentDevice;
            currentDevice = null;
            currentStation = null;
            currentStreamUrl = null;
            currentSessionRelayed = false;
            currentLiveInfo = null;
            relayFallbackTried = false;
            fallbackInProgress = false;
            playing = false;
            paused = false;
            activeCallback = null;
        }
        stopRelay();
        notifyPlaybackStateChanged();
        updateTransportPolling();
        PlayerServiceUtil.exitDlnaPlayback();
        if (device == null) {
            return;
        }
        executor.execute(() -> stopDeviceWithRetry(device));
    }

    public void setVolume(int volume) {
        DlnaDevice device = currentDevice;
        if (device == null) {
            return;
        }
        executor.execute(() -> {
            try {
                soapClient.setVolume(device, volume);
                device.volume = volume;
            } catch (IOException e) {
                Log.w(TAG, "Unable to set DLNA volume", e);
            }
        });
    }

    /** 以 10 为步进调节当前音箱音量；设备音量未知时从 50 开始。 */
    public void adjustVolume(int delta) {
        DlnaDevice device = currentDevice;
        if (device == null) {
            return;
        }
        int base = device.volume >= 0 ? device.volume : 50;
        setVolume(Math.max(0, Math.min(100, base + delta)));
    }

    private void notifyDevicesChanged() {
        List<DlnaDevice> snapshot = new ArrayList<>(devices);
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onDevicesChanged(snapshot);
            }
        });
    }

    private void notifyPlaybackStateChanged() {
        mainHandler.post(() -> {
            for (Listener listener : listeners) {
                listener.onPlaybackStateChanged();
            }
        });
    }
}
