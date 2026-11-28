package net.programmierecke.radiodroid2.dlna;

import android.media.MediaRoute2Info;
import android.media.MediaRoute2ProviderService;
import android.media.RouteDiscoveryPreference;
import android.media.RoutingSessionInfo;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.players.PlayStationTask;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把局域网 DLNA 音箱发布到系统“媒体输出”面板（Android 13+ 通知栏里的输出切换器）。
 * <p>
 * 只在 API 30+ 由系统绑定（清单里声明 MediaRoute2ProviderService 动作），
 * 低版本不会实例化本类。系统面板是否展示第三方路由由 ROM 决定，
 * 不支持时应用内“播放到设备”面板仍是唯一入口。
 */
@RequiresApi(Build.VERSION_CODES.R)
public class DlnaRouteProviderService extends MediaRoute2ProviderService {
    private static final String TAG = "DlnaRouteProvider";

    private DlnaManager dlnaManager;
    private final Map<String, DlnaDevice> devicesByRouteId = new HashMap<>();
    private final Map<String, MediaRoute2Info> routesById = new HashMap<>();
    private String currentSessionId;
    private String currentRouteId;
    /** 是否已向 DlnaManager 借用发现；保证 beginDiscovery/endDiscovery 严格配对。 */
    private boolean discovering;

    private final DlnaManager.Listener listener = new DlnaManager.Listener() {
        @Override
        public void onDevicesChanged(List<DlnaDevice> devices) {
            publishRoutes(devices);
        }

        @Override
        public void onDiscoveryFinished() {
        }

        @Override
        public void onPlaybackStateChanged() {
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        dlnaManager = ((RadioDroidApp) getApplication()).getDlnaManager();
    }

    @Override
    public void onDestroy() {
        if (dlnaManager != null && discovering) {
            discovering = false;
            dlnaManager.removeListener(listener);
            dlnaManager.endDiscovery();
        }
        super.onDestroy();
    }

    @Override
    public void onDiscoveryPreferenceChanged(@NonNull RouteDiscoveryPreference preference) {
        if (dlnaManager == null) {
            return;
        }
        // 系统请求发现（偏好非空）即开始扫描并发布路由；只有显式清空偏好才停止。
        // 不能只认 shouldPerformActiveScan()：部分 ROM 请求路由时使用被动发现。
        boolean shouldDiscover = !preference.getPreferredFeatures().isEmpty();
        if (shouldDiscover && !discovering) {
            // 偏好可能被系统多次更新，只在状态真正变化时启停，否则引用计数会泄漏
            discovering = true;
            dlnaManager.addListener(listener);
            dlnaManager.beginDiscovery();
        } else if (!shouldDiscover && discovering) {
            discovering = false;
            dlnaManager.removeListener(listener);
            dlnaManager.endDiscovery();
        }
    }

    /**
     * 系统接口只提供整表更新（notifyRoutes），没有增删单条的通知；
     * 这里维护完整路由表后一次性推送给系统。
     */
    private void publishRoutes(List<DlnaDevice> devices) {
        List<MediaRoute2Info> snapshot;
        synchronized (routesById) {
            List<String> alive = new ArrayList<>();
            for (DlnaDevice device : devices) {
                alive.add(routeId(device));
            }
            for (String id : new ArrayList<>(routesById.keySet())) {
                if (!alive.contains(id)) {
                    routesById.remove(id);
                    devicesByRouteId.remove(id);
                }
            }
            for (DlnaDevice device : devices) {
                String id = routeId(device);
                if (!routesById.containsKey(id)) {
                    routesById.put(id, buildRouteInfo(device, id));
                    devicesByRouteId.put(id, device);
                }
            }
            snapshot = new ArrayList<>(routesById.values());
        }
        notifyRoutes(snapshot);
    }

    @NonNull
    private MediaRoute2Info buildRouteInfo(@NonNull DlnaDevice device, @NonNull String id) {
        MediaRoute2Info.Builder builder = new MediaRoute2Info.Builder(id, device.getDisplayName())
                .setDescription("DLNA")
                .addFeature(MediaRoute2Info.FEATURE_LIVE_AUDIO)
                .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
                .setVolumeMax(100)
                .setVolume(device.volume > 0 ? device.volume : 50);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            builder.setType(MediaRoute2Info.TYPE_REMOTE_SPEAKER)
                    .addFeature(MediaRoute2Info.FEATURE_REMOTE_AUDIO_PLAYBACK);
        }
        return builder.build();
    }

    @NonNull
    private static String routeId(@NonNull DlnaDevice device) {
        return "dlna:" + device.udn;
    }

    @Nullable
    private DlnaDevice findDevice(@NonNull String routeId) {
        synchronized (routesById) {
            return devicesByRouteId.get(routeId);
        }
    }

    @Override
    public void onSetRouteVolume(long requestId, @NonNull String routeId, int volume) {
        DlnaDevice device = findDevice(routeId);
        if (device == null || dlnaManager == null) {
            notifyRequestFailed(requestId, REASON_ROUTE_NOT_AVAILABLE);
            return;
        }
        device.volume = volume;
        if (routeId.equals(currentRouteId)) {
            dlnaManager.setVolume(volume);
        }
    }

    @Override
    public void onSetSessionVolume(long requestId, @NonNull String sessionId, int volume) {
        if (dlnaManager == null) {
            notifyRequestFailed(requestId, REASON_INVALID_COMMAND);
            return;
        }
        dlnaManager.setVolume(volume);
    }

    @Override
    public void onCreateSession(long requestId, @NonNull String routeId,
                                @NonNull String sessionId, @Nullable Bundle sessionHints) {
        startPlayback(requestId, routeId, sessionId);
    }

    @Override
    public void onTransferToRoute(long requestId, @NonNull String routeId, @NonNull String sessionId) {
        startPlayback(requestId, routeId, sessionId);
    }

    @Override
    public void onSelectRoute(long requestId, @NonNull String routeId, @NonNull String sessionId) {
        startPlayback(requestId, routeId, sessionId);
    }

    private void startPlayback(long requestId, @NonNull String routeId, @NonNull String sessionId) {
        DlnaDevice device = findDevice(routeId);
        DataRadioStation station = PlayerServiceUtil.getCurrentStation();
        if (device == null || dlnaManager == null) {
            notifyRequestFailed(requestId, REASON_ROUTE_NOT_AVAILABLE);
            return;
        }
        if (station == null) {
            notifyRequestFailed(requestId, REASON_INVALID_COMMAND);
            return;
        }

        PlayStationTask.playDLNA(station, this, device).run();

        currentSessionId = sessionId;
        currentRouteId = routeId;
        RoutingSessionInfo sessionInfo = new RoutingSessionInfo.Builder(sessionId, getPackageName())
                .addSelectedRoute(routeId)
                .build();
        notifySessionCreated(requestId, sessionInfo);
    }

    @Override
    public void onReleaseSession(long requestId, @NonNull String sessionId) {
        if (dlnaManager != null) {
            dlnaManager.stop();
        }
        currentSessionId = null;
        currentRouteId = null;
        notifySessionReleased(sessionId);
    }

    @Override
    public void onDeselectRoute(long requestId, @NonNull String routeId, @NonNull String sessionId) {
        if (dlnaManager != null) {
            dlnaManager.stop();
        }
        currentRouteId = null;
    }
}
