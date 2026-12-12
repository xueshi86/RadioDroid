package net.programmierecke.radiodroid2.players.exoplayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 「这台设备上该音频编码不能用硬件解码」的持久记忆。
 *
 * <p>背景：部分厂商硬件解码器（如骁龙 {@code c2.qti.aac.hw.decoder}）对特定码流只吃缓冲
 * 不吐 PCM，只能靠播放阶段的看门狗发现。若每次起播都先试硬件、失败再回落软件，每个同类
 * 电台都要白等数秒——用户无法接受。
 *
 * <p>因此看门狗一旦确认某编码在本机硬解不可用，就把该编码记下来（按 MIME 类型），
 * 之后所有该编码的电台在**创建解码器时**直接走软件解码，不再逐个电台重试。
 * 记录 7 天后自动过期重试一次：厂商 ROM 更新或解码器状态变化后仍有机会用回硬件，
 * 不会因为一次误判永久禁用硬解。
 */
public final class DecoderCompatibilityStore {

    private static final String TAG = "DecoderCompatibility";

    private static final String PREFS_NAME = "decoder_compatibility";
    /** 键：software_only_until:<mimeType>，值：该记忆的过期时间戳（毫秒） */
    private static final String KEY_PREFIX = "software_only_until:";

    /** 记忆有效期：到期后重新给硬件解码一次机会 */
    private static final long RETRY_AFTER_MS = 7L * 24 * 60 * 60 * 1000L;

    private DecoderCompatibilityStore() {
    }

    /** 本机已知硬解不可用、应直接使用软件解码的音频编码（未过期的） */
    @NonNull
    public static Set<String> softwareOnlyAudioMimeTypes(@NonNull Context context) {
        final long now = System.currentTimeMillis();
        final Set<String> result = new HashSet<>();
        for (Map.Entry<String, ?> entry : prefs(context).getAll().entrySet()) {
            final String key = entry.getKey();
            if (!key.startsWith(KEY_PREFIX) || !(entry.getValue() instanceof Long)) {
                continue;
            }
            if ((Long) entry.getValue() > now) {
                result.add(key.substring(KEY_PREFIX.length()));
            }
        }
        return result;
    }

    /**
     * 记住某音频编码在本机不能用硬件解码。只接受音频 MIME：
     * 视频硬解与音频硬解是两套解码器，不能互相牵连。
     */
    public static void markHardwareBroken(@NonNull Context context, @Nullable String mimeType) {
        if (mimeType == null || !mimeType.startsWith("audio/")) {
            return;
        }
        final long until = System.currentTimeMillis() + RETRY_AFTER_MS;
        prefs(context).edit().putLong(KEY_PREFIX + mimeType, until).apply();
        Log.i(TAG, "Hardware audio decoder unusable for " + mimeType
                + ", using software decoder for 7 days");
    }

    private static SharedPreferences prefs(@NonNull Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
