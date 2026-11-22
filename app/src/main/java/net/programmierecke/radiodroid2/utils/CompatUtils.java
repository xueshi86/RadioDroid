package net.programmierecke.radiodroid2.utils;

import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;

import java.io.Serializable;

import androidx.annotation.Nullable;
import android.content.Intent;
import android.net.wifi.WifiManager;

/**
 * 按系统版本分档调用新旧 API 的兼容工具。
 * deprecation 抑制集中在此处，调用点保持无警告。
 */
public final class CompatUtils {
    private CompatUtils() {
    }

    /**
     * Thread.getId() 已过时；threadId() 按 lint API 数据库需 API 36 才可用
     * （并非自 Java 19 引入即随 API 34 暴露），Android 14/15 仍走 getId()。
     */
    @SuppressWarnings("deprecation")
    public static long threadId(Thread thread) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            return thread.threadId();
        }
        return thread.getId();
    }

    /**
     * Intent.getParcelableExtra(String) 自 API 33 起由带类型参数的重载取代。
     */
    @Nullable
    @SuppressWarnings({"deprecation", "unchecked"})
    public static <T extends Parcelable> T getParcelableExtra(Intent intent, String name, Class<T> clazz) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(name, clazz);
        }
        return (T) intent.getParcelableExtra(name);
    }

    /**
     * Bundle.getParcelable(String) 自 API 33 起由带类型参数的重载取代。
     */
    @Nullable
    @SuppressWarnings({"deprecation", "unchecked"})
    public static <T extends Parcelable> T getParcelable(Bundle bundle, String key, Class<T> clazz) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return bundle.getParcelable(key, clazz);
        }
        return (T) bundle.getParcelable(key);
    }

    /**
     * Bundle.getSerializable(String) 自 API 33 起由带类型参数的重载取代。
     */
    @Nullable
    @SuppressWarnings({"deprecation", "unchecked"})
    public static <T extends Serializable> T getSerializable(Bundle bundle, String key, Class<T> clazz) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return bundle.getSerializable(key, clazz);
        }
        return (T) bundle.getSerializable(key);
    }

    /**
     * WifiLock 模式分档：API 29+ 用 WIFI_MODE_FULL_LOW_LATENCY，旧版本回落到
     * WIFI_MODE_FULL_HIGH_PERF（原 WIFI_MODE_FULL 分支在 minSdk 23 下永不执行）。
     * deprecation 抑制收敛于此。
     */
    @SuppressWarnings("deprecation")
    public static WifiManager.WifiLock createWifiLock(WifiManager wm, String tag) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, tag);
        }
        return wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, tag);
    }
}
