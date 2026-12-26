package net.programmierecke.radiodroid2.players.adaptive;

/**
 * 一次播放会话当前生效的缓冲参数（毫秒）。
 *
 * <p>参数完全由 {@link AdaptiveBufferController} 在会话内按实测中断与到达速率动态决定，
 * 不写入任何偏好、不向用户暴露；播放器通过可动态读取这些阈值的 LoadControl 直接生效。</p>
 */
public final class AdaptiveParams {

    /** 起播所需缓冲（媒体时长） */
    public final int bufferForPlaybackMs;
    /** 播放过程中希望维持的最低缓冲（媒体时长） */
    public final int minBufferMs;
    /** 缓冲上限（媒体时长），同时也是有意落后直播的上限 */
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

    @Override
    public String toString() {
        return "AdaptiveParams{start=" + bufferForPlaybackMs + ", min=" + minBufferMs
                + ", max=" + maxBufferMs + ", rebuffer=" + bufferForPlaybackAfterRebufferMs + "}";
    }
}
