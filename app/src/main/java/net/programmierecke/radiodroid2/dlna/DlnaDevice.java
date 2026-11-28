package net.programmierecke.radiodroid2.dlna;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 局域网中的一个 DLNA 渲染器（MediaRenderer）。
 */
public class DlnaDevice {
    public final String udn;
    public final String friendlyName;
    public final String modelName;
    public final String location;
    public final String avTransportControlUrl;
    public final String renderingControlUrl;

    public volatile String transportState = "UNKNOWN";
    public volatile int volume = -1;
    /** 最近一次被发现的时间（elapsedRealtime），用于清理已下线的设备。 */
    public volatile long lastSeen;

    public DlnaDevice(@NonNull String udn,
                      @Nullable String friendlyName,
                      @Nullable String modelName,
                      @NonNull String location,
                      @NonNull String avTransportControlUrl,
                      @Nullable String renderingControlUrl) {
        this.udn = udn;
        this.friendlyName = friendlyName;
        this.modelName = modelName;
        this.location = location;
        this.avTransportControlUrl = avTransportControlUrl;
        this.renderingControlUrl = renderingControlUrl;
    }

    @NonNull
    public String getDisplayName() {
        if (friendlyName != null && !friendlyName.isEmpty()) {
            return friendlyName;
        }
        if (modelName != null && !modelName.isEmpty()) {
            return modelName;
        }
        return udn;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DlnaDevice)) return false;
        return udn.equals(((DlnaDevice) o).udn);
    }

    @Override
    public int hashCode() {
        return udn.hashCode();
    }
}
