package net.programmierecke.radiodroid2.players.adaptive;

/**
 * 一次播放会话使用的缓冲参数（毫秒）。
 *
 * <p>参数按“档位”生成，但档位完全由 {@link AdaptiveBufferController} 在会话内自动决定，
 * 不写入任何偏好、不向用户暴露。</p>
 */
public final class AdaptiveParams {

    /** 起播所需缓冲（媒体时长） */
    public final int bufferForPlaybackMs;
    /** 播放过程中希望维持的最低缓冲（媒体时长） */
    public final int minBufferMs;
    /** 缓冲上限（媒体时长） */
    public final int maxBufferMs;
    /** 重缓冲后恢复播放所需缓冲（媒体时长） */
    public final int bufferForPlaybackAfterRebufferMs;

    public AdaptiveParams(int bufferForPlaybackMs, int minBufferMs, int maxBufferMs,
                          int bufferForPlaybackAfterRebufferMs) {
        this.bufferForPlaybackMs = bufferForPlaybackMs;
        this.minBufferMs = minBufferMs;
        this.maxBufferMs = Math.max(maxBufferMs, minBufferMs);
        this.bufferForPlaybackAfterRebufferMs = bufferForPlaybackAfterRebufferMs;
    }

    /**
     * 档位基准参数。level 0 为默认（快速起播），1/2 为检测到不稳定后的逐级增强。
     * 所有档位的起播阈值都保持很低，韧性靠后台缓冲与重缓冲阈值，而不是让用户干等。
     */
    public static AdaptiveParams forLevel(int level) {
        switch (level) {
            case 1:
                return new AdaptiveParams(2000, 20000, 90000, 6000);
            case 2:
                return new AdaptiveParams(2500, 30000, 120000, 10000);
            case 0:
            default:
                return new AdaptiveParams(1500, 12000, 60000, 2500);
        }
    }

    /**
     * 按设备与网络条件收敛上限：
     * 低内存设备压低上限（不低于最低缓冲），计量网络压低上限避免浪费流量。
     */
    public AdaptiveParams withCaps(boolean lowRam, boolean metered) {
        int cappedMax = maxBufferMs;
        if (metered) {
            cappedMax = Math.min(cappedMax, 30000);
        }
        if (lowRam) {
            cappedMax = Math.min(cappedMax, 15000);
        }
        cappedMax = Math.max(cappedMax, minBufferMs);
        if (cappedMax == maxBufferMs) {
            return this;
        }
        return new AdaptiveParams(bufferForPlaybackMs, minBufferMs, cappedMax,
                bufferForPlaybackAfterRebufferMs);
    }

    public boolean isMaxBufferClamped(boolean lowRam, boolean metered) {
        return withCaps(lowRam, metered).maxBufferMs < maxBufferMs;
    }

    @Override
    public String toString() {
        return "AdaptiveParams{start=" + bufferForPlaybackMs + ", min=" + minBufferMs
                + ", max=" + maxBufferMs + ", rebuffer=" + bufferForPlaybackAfterRebufferMs + "}";
    }
}
