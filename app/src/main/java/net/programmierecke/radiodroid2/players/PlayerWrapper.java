package net.programmierecke.radiodroid2.players;

import android.content.Context;

import androidx.annotation.NonNull;

import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;
import net.programmierecke.radiodroid2.recording.Recordable;

import okhttp3.OkHttpClient;

public interface PlayerWrapper extends Recordable {
    interface PlayListener {
        void onStateChanged(PlayState state);

        void onPlayerWarning(final int messageId);

        void onPlayerError(final int messageId);

        void onDataSourceShoutcastInfo(ShoutcastInfo shoutcastInfo, boolean isHls);

        void onDataSourceStreamLiveInfo(StreamLiveInfo liveInfo);
    }

    void playRemote(@NonNull OkHttpClient httpClient, @NonNull String streamUrl, @NonNull Context context, boolean isAlarm);

    void playRemote(@NonNull OkHttpClient httpClient, @NonNull String streamUrl, @NonNull Context context, boolean isAlarm, @NonNull String stationUuid);

    void pause();

    void stop();

    boolean isPlaying();

    long getBufferedMs();

    /** 自适应网络质量：0 未知 / 1 良好 / 2 一般 / 3 较差 */
    default int getAdaptiveQualityCode() {
        return 0;
    }

    /** 自适应网络质量原因码，见 AdaptiveBufferController.Reason 的枚举顺序 */
    default int getAdaptiveReasonCode() {
        return 0;
    }

    /** 跳回直播边缘（HLS 直接 seek，渐进流由实现方决定是否重连） */
    default void seekToLiveEdge() {
    }

    /** 网络指示灯是否呼吸：正在拉数据/蓄缓冲/重试 = true；稳定或终态 = false */
    default boolean isAdaptivePulseActive() {
        return false;
    }

    /** 自适应蓄缓冲当前已达到的缓冲时长（毫秒） */
    default int getAdaptiveCushionProgressMs() {
        return 0;
    }

    /** 自适应蓄缓冲本次目标时长（毫秒）；0 表示当前未蓄缓冲 */
    default int getAdaptiveCushionTargetMs() {
        return 0;
    }

    int getAudioSessionId();

    long getTotalTransferredBytes();

    long getCurrentPlaybackTransferredBytes();

    boolean isLocal();

    void setVolume(float newVolume);

    void setStateListener(PlayListener listener);
}
