package net.programmierecke.radiodroid2.cast;

import androidx.annotation.NonNull;

/**
 * 与 flavor 无关的 Cast 路由描述，供统一设备面板使用。
 */
public class CastRoute {
    public final String id;
    public final String name;

    public CastRoute(@NonNull String id, @NonNull String name) {
        this.id = id;
        this.name = name;
    }
}
