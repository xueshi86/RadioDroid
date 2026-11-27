package net.programmierecke.radiodroid2.dlna;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;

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
 */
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
    private final SharedPreferences sessionPrefs;

    private int discoveryReferences;
    private boolean pollingTransport;

    private volatile DlnaDevice currentDevice;
    private volatile DataRadioStation currentStation;
    private volatile boolean playing;
    private volatile boolean paused;
    private volatile StreamRelayServer relay;
    private volatile long playRequestedAt;
    /** 本次播放的回调，中继在启动阶段失败时用它回报错误。 */
    @Nullable
    private volatile PlaybackCallback activeCallback;

    public DlnaManager(Context context) {
        this.context = context.getApplicationContext();
        this.discovery = new SsdpDiscovery(this.context);
        this.sessionPrefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        cleanupStaleRelaySession();
    }

    /**
     * 上次进程结束前若仍有中继投放，音箱可能停在“播放中”等待一个已不存在的流。
     * 启动时补发 Stop（仅中继会话，直链投放不受影响）。
     */
    private void cleanupStaleRelaySession() {
        final String avtUrl = sessionPrefs.getString(PREF_STALE_AVT_URL, null);
        final String udn = sessionPrefs.getString(PREF_STALE_UDN, null);
        if (avtUrl == null || udn == null) {
            return;
        }
        sessionPrefs.edit().clear().apply();
        executor.execute(() -> {
            DlnaDevice stale = new DlnaDevice(udn, null, null, "", avtUrl, null);
            try {
                soapClient.stop(stale);
                Log.i(TAG, "Stopped stale relay session on " + udn);
            } catch (IOException e) {
                Log.w(TAG, "Unable to stop stale relay session on " + udn, e);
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
            discovery.start(new SsdpDiscovery.Listener() {
                @Override
                public void onDeviceFound(DlnaDevice device) {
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
                    for (Listener listener : listeners) {
                        listener.onDiscoveryFinished();
                    }
                }
            });
            updateTransportPolling();
        }
    }

    public synchronized void endDiscovery() {
        if (discoveryReferences > 0) {
            discoveryReferences--;
        }
        if (discoveryReferences == 0) {
            Log.d(TAG, "Stopping DLNA discovery");
            discovery.stop();
            updateTransportPolling();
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
            DlnaDevice device = currentDevice;
            if (device != null) {
                pollExecutor.execute(() -> refreshTransportState(device));
            }
            mainHandler.postDelayed(this, 2000);
        }
    };

    private void refreshTransportState(@NonNull DlnaDevice device) {
        String state;
        try {
            state = soapClient.getTransportState(device);
        } catch (IOException e) {
            return;
        }
        device.transportState = state;

        if ("PLAYING".equalsIgnoreCase(state) || "TRANSITIONING".equalsIgnoreCase(state)) {
            if (!playing || paused) {
                playing = true;
                paused = false;
                PlayerServiceUtil.updateDlnaPlaybackState(true);
                notifyPlaybackStateChanged();
            }
        } else if (state != null && state.toUpperCase(Locale.US).startsWith("PAUSED")) {
            if (playing || !paused) {
                playing = false;
                paused = true;
                PlayerServiceUtil.updateDlnaPlaybackState(false);
                notifyPlaybackStateChanged();
            }
        } else {
            // 刚下发播放时渲染器可能还停留在 STOPPED，给它几秒切换时间
            if (SystemClock.elapsedRealtime() - playRequestedAt < 6000) {
                return;
            }
            if (playing) {
                // 播放中被动停止（音箱按键/语音关机等）：收掉中继并清空会话，界面回到“未投放”
                playing = false;
                paused = false;
                stopRelay();
                currentDevice = null;
                currentStation = null;
                notifyPlaybackStateChanged();
                updateTransportPolling();
                PlayerServiceUtil.exitDlnaPlayback();
            } else if (paused) {
                // 是我们自己暂停的（部分设备暂停后上报 STOPPED），保留状态等待用户点播放
                Log.d(TAG, "Device reported " + state + " while paused, keep paused state");
            }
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
        executor.execute(() -> {
            String targetUrl = url;
            activeCallback = callback;
            if (needsRelay(station, url)) {
                stopRelay();
                StreamRelayServer newRelay = new StreamRelayServer(context);
                newRelay.setListener(message -> handleRelayFailure(newRelay, message));
                try {
                    targetUrl = newRelay.start(url);
                    relay = newRelay;
                } catch (IOException e) {
                    newRelay.stop();
                    activeCallback = null;
                    Log.e(TAG, "Unable to start DLNA relay", e);
                    mainHandler.post(() -> callback.onError(e.getMessage()));
                    return;
                }
            } else {
                stopRelay();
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
                if (relay != null) {
                    // 中继投放：音箱依赖本机进程，记录会话以便进程被结束后自愈
                    rememberRelaySession(device);
                }
                playRequestedAt = SystemClock.elapsedRealtime();
                device.transportState = "PLAYING";
                currentDevice = device;
                currentStation = station;
                playing = true;
                paused = false;
                updateTransportPolling();
                // 通知栏/媒体会话切到“正在 <设备> 上播放”，播放控制路由回 DlnaManager
                PlayerServiceUtil.enterDlnaPlayback(station, device.getDisplayName());
                // 保留 activeCallback：中继在播放中失败（上游断开/格式异常）时还要用它提示用户
                mainHandler.post(callback::onStarted);
                notifyPlaybackStateChanged();
            } catch (IOException e) {
                stopRelay();
                activeCallback = null;
                Log.w(TAG, "Unable to play on " + device.getDisplayName(), e);
                mainHandler.post(() -> callback.onError(e.getMessage()));
            }
        });
    }

    /**
     * 中继无法解码上游流（例如电台本身无响应）。回滚 DLNA 状态、让音箱停下，
     * 并通过本次播放的回调提示用户，而不是让音箱停在“播放中”却无声。
     */
    private void handleRelayFailure(@NonNull StreamRelayServer source, @NonNull String message) {
        if (relay != source) {
            // 已经切到别的电台/设备，旧会话的失败忽略
            return;
        }
        DlnaDevice device = currentDevice;
        PlaybackCallback callback = activeCallback;

        relay = null;
        currentDevice = null;
        currentStation = null;
        playing = false;
        paused = false;
        activeCallback = null;
        notifyPlaybackStateChanged();
        PlayerServiceUtil.exitDlnaPlayback();

        if (device != null) {
            executor.execute(() -> {
                try {
                    soapClient.stop(device);
                    device.transportState = "STOPPED";
                } catch (IOException e) {
                    Log.w(TAG, "Unable to stop DLNA device after relay failure", e);
                }
            });
        }

        if (callback != null) {
            callback.onError(message);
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
        StreamRelayServer currentRelay = relay;
        relay = null;
        if (currentRelay != null) {
            // 主动停止时不应再回报“中继失败”
            currentRelay.setListener(null);
            currentRelay.stop();
            forgetRelaySession();
        }
    }

    public void pause() {
        DlnaDevice device = currentDevice;
        if (device == null) {
            return;
        }
        StreamRelayServer currentRelay = relay;
        if (currentRelay != null) {
            currentRelay.pause();
        }
        executor.execute(() -> {
            try {
                soapClient.pause(device);
                device.transportState = "PAUSED_PLAYBACK";
                playing = false;
                paused = true;
                PlayerServiceUtil.updateDlnaPlaybackState(false);
                notifyPlaybackStateChanged();
            } catch (IOException e) {
                Log.w(TAG, "Unable to pause DLNA playback", e);
            }
        });
    }

    public void resume() {
        DlnaDevice device = currentDevice;
        if (device == null) {
            return;
        }
        StreamRelayServer currentRelay = relay;
        if (currentRelay != null) {
            currentRelay.resume();
        }
        executor.execute(() -> {
            try {
                soapClient.play(device);
                device.transportState = "PLAYING";
                playing = true;
                paused = false;
                PlayerServiceUtil.updateDlnaPlaybackState(true);
                notifyPlaybackStateChanged();
            } catch (IOException e) {
                Log.w(TAG, "Unable to resume DLNA playback", e);
            }
        });
    }

    public void stop() {
        DlnaDevice device = currentDevice;
        currentDevice = null;
        currentStation = null;
        playing = false;
        paused = false;
        activeCallback = null;
        stopRelay();
        notifyPlaybackStateChanged();
        updateTransportPolling();
        PlayerServiceUtil.exitDlnaPlayback();
        if (device == null) {
            return;
        }
        executor.execute(() -> {
            try {
                soapClient.stop(device);
                device.transportState = "STOPPED";
            } catch (IOException e) {
                Log.w(TAG, "Unable to stop DLNA playback", e);
            }
        });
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
