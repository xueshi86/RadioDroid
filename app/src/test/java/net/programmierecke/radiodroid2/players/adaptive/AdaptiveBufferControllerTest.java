package net.programmierecke.radiodroid2.players.adaptive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 自适应缓冲控制器行为测试：用虚拟时钟合成到达速率、中断时长与等待时间，
 * 验证「健康电台无成本、短抖动小幅蓄缓冲、重复中断逐步加大但有上限、
 * 亏速流不反复等待、断网不误判、蓄缓冲等待封顶与重建/回直播边缘重置」。
 */
class AdaptiveBufferControllerTest {

    private static final int NOMINAL_BITRATE_BPS = 128_000;

    private static final class FakeClock implements AdaptiveBufferController.Clock {
        long now;

        @Override
        public long elapsedRealtime() {
            return now;
        }

        void advance(long ms) {
            now += ms;
        }
    }

    private FakeClock clock;
    private AdaptiveBufferController controller;
    private long transferredBytes;

    @BeforeEach
    void setUp() {
        clock = new FakeClock();
        controller = new AdaptiveBufferController(clock);
        transferredBytes = 0L;
    }

    /** 模拟一次周期 tick：推进时间、上报累计字节与缓冲/播放位置 */
    private void tick(long advanceMs, long bytesDelta, long bufferedMs, long positionMs) {
        clock.advance(advanceMs);
        transferredBytes += bytesDelta;
        controller.onBytesTransferred(transferredBytes);
        controller.onBufferTick(bufferedMs, positionMs);
    }

    /** 起播并在约 2 秒后收到第一帧音频（位置开始前进） */
    private void startPlayback(boolean lowRam, boolean metered) {
        controller.onSessionStart(lowRam, metered, false, false, NOMINAL_BITRATE_BPS);
        clock.advance(1000);
        controller.onReady();
        tick(1000, 0, 2000, 500);
    }

    private void startPlayback() {
        startPlayback(false, false);
    }

    /** 按给定到达速率比例持续运行一段时间，触发 15 秒到达速率窗口的测量 */
    private void runArrivalRatio(double ratio, int ticks) {
        long bytesPerTick = (long) (NOMINAL_BITRATE_BPS / 8.0 * ratio * 2.0);
        long position = 1000L;
        for (int i = 0; i < ticks; i++) {
            position += 2000L;
            tick(2000, bytesPerTick, 2500, position);
        }
    }

    /** 模拟一次不带蓄缓冲的真实中断：等待 gapMs 后数据恢复再就绪 */
    private void simulateFirstGap(long gapMs) {
        controller.onBuffering(true);
        clock.advance(gapMs);
        controller.onDataArrived();
        clock.advance(500);
        controller.onReady();
    }

    @Test
    void healthyStationKeepsFastStartAndLowLatencyWithoutCushion() {
        startPlayback();

        assertEquals(1500, controller.getBufferForPlaybackMs());
        assertEquals(2500, controller.getBufferForPlaybackAfterRebufferMs());
        assertEquals(2500, controller.getMinBufferMs());
        assertEquals(8000, controller.getMaxBufferMs());
        assertEquals(0, controller.getCushionTargetMs());
        assertEquals(AdaptiveBufferController.Quality.GOOD, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.NONE, controller.getReason());

        runArrivalRatio(1.0, 10);

        assertFalse(controller.isUnderSpeed());
        assertEquals(0, controller.getCushionTargetMs());
        assertFalse(controller.isCushioning());
        assertEquals(AdaptiveBufferController.Quality.GOOD, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.NONE, controller.getReason());
        assertFalse(controller.consumeGiveUpRequest());
    }

    @Test
    void firstShortJitterOnlyLearnsSmallBoundedCushion() {
        startPlayback();
        clock.advance(2000);

        controller.onBuffering(true);
        assertFalse(controller.isCushioning(), "首次中断只学习中断时长，不改变恢复门槛");

        clock.advance(1000);
        controller.onDataArrived();
        clock.advance(1000);
        controller.onReady();

        // 1 秒中断 -> clamp(1.5 * 1s + 1s, 3s, 8s) = 3s
        assertEquals(3000, controller.getCushionTargetMs());
        assertEquals(3000, controller.getBufferForPlaybackAfterRebufferMs());
        assertEquals(3000, controller.getMinBufferMs());
        assertEquals(8000, controller.getMaxBufferMs());
        assertFalse(controller.isCushioning());
    }

    @Test
    void cushioningIsYellowWithProgressAndNeverRedOrGivesUp() {
        startPlayback();
        clock.advance(2000);
        simulateFirstGap(1000);
        assertEquals(3000, controller.getCushionTargetMs());

        // 第二次中断：进入蓄缓冲等待
        clock.advance(2000);
        controller.onBuffering(true);
        assertTrue(controller.isCushioning());
        assertEquals(3000, controller.getBufferForPlaybackAfterRebufferMs());

        tick(2000, 0, 800, 3000);
        assertEquals(AdaptiveBufferController.Quality.FAIR, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.CUSHIONING, controller.getReason());
        assertEquals(800, controller.getCushionProgressMs());
        assertFalse(controller.consumeGiveUpRequest());

        // 持续缓冲超过 4 秒（原本会转红的门槛）仍然保持黄灯蓄缓冲
        tick(2000, 0, 2000, 3200);
        assertEquals(AdaptiveBufferController.Quality.FAIR, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.CUSHIONING, controller.getReason());
        assertEquals(2000, controller.getCushionProgressMs());
        assertFalse(controller.consumeGiveUpRequest());

        // 数据到达并蓄满目标
        controller.onDataArrived();
        tick(1000, 4000, 3000, 3500);
        assertEquals(3000, controller.getCushionProgressMs());
        assertEquals(AdaptiveBufferController.Quality.FAIR, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.CUSHIONING, controller.getReason());

        controller.onReady();
        assertFalse(controller.isCushioning());
        assertTrue(controller.getCushionTargetMs() >= 3000
                && controller.getCushionTargetMs() <= 8000);
    }

    @Test
    void spacedStallsGrowCushionToCapThenStopAsSourceLimited() {
        startPlayback();

        // 第 1 次中断 1s：只学习 -> 目标 3s
        clock.advance(2000);
        simulateFirstGap(1000);
        assertEquals(3000, controller.getCushionTargetMs());

        // 第 2 次中断 2s：目标 3s 蓄缓冲 -> 记录 2s 后目标提升到 4s
        clock.advance(1000);
        simulateFirstGap(2000);
        assertEquals(4000, controller.getCushionTargetMs());

        // 第 3 次中断 4s：目标 4s -> 记录 4s 后目标提升到 7s
        clock.advance(1000);
        simulateFirstGap(4000);
        assertEquals(7000, controller.getCushionTargetMs());

        // 第 4 次中断 5s：目标 7s -> 记录 5s 后目标达到上限 8s
        clock.advance(1000);
        simulateFirstGap(5000);
        assertEquals(8000, controller.getCushionTargetMs());
        assertFalse(controller.isSourceLimited());

        // 第 5 次中断 5s：以最大目标 8s 蓄缓冲并恢复
        clock.advance(1000);
        simulateFirstGap(5000);
        assertEquals(8000, controller.getCushionTargetMs());
        assertFalse(controller.isSourceLimited());

        // 第 6 次中断紧接在最大蓄缓冲恢复后发生：停止继续加码，判定源站受限
        clock.advance(1000);
        controller.onBuffering(true);
        assertTrue(controller.isSourceLimited());
        assertFalse(controller.isCushioning());
        assertEquals(0, controller.getCushionTargetMs());
        assertEquals(2500, controller.getBufferForPlaybackAfterRebufferMs());
    }

    @Test
    void underSpeedAtHalfNominalSkipsCushionAndKeepsLowLatency() {
        startPlayback();
        runArrivalRatio(0.5, 9);
        assertTrue(controller.isUnderSpeed());

        clock.advance(2000);
        controller.onBuffering(true);
        assertFalse(controller.isCushioning(), "收益比不足时不蓄缓冲，保持低延迟断续播放");
        assertEquals(2500, controller.getBufferForPlaybackAfterRebufferMs());

        tick(2000, 0, 1000, 4000);
        assertEquals(AdaptiveBufferController.Quality.POOR, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.UNDER_SPEED, controller.getReason());

        controller.onDataArrived();
        clock.advance(1000);
        controller.onReady();
        assertEquals(0, controller.getCushionTargetMs());
        assertEquals(2500, controller.getBufferForPlaybackAfterRebufferMs());
    }

    @Test
    void arrivalRatioNinetyPercentAllowsCushion() {
        startPlayback();
        runArrivalRatio(0.9, 9);
        assertFalse(controller.isUnderSpeed());

        clock.advance(2000);
        simulateFirstGap(5000);
        assertEquals(8000, controller.getCushionTargetMs());

        clock.advance(1000);
        controller.onBuffering(true);
        assertTrue(controller.isCushioning());
        assertEquals(8000, controller.getBufferForPlaybackAfterRebufferMs());
    }

    @Test
    void arrivalRatioAtSeventyFivePercentLimitsTargetByWaitCap() {
        startPlayback();
        runArrivalRatio(0.75, 9);
        assertFalse(controller.isUnderSpeed(), "75% 为允许蓄缓冲的收益比边界");

        clock.advance(2000);
        simulateFirstGap(5000);
        // 原始目标 8s，但 75% 到达速率下 10 秒最多蓄 7.5 秒媒体数据
        assertEquals(7500, controller.getCushionTargetMs());
    }

    @Test
    void offlineNeverStartsCushioningOrGivesUp() {
        startPlayback();
        clock.advance(2000);
        simulateFirstGap(2000);
        assertEquals(4000, controller.getCushionTargetMs());

        controller.onConnectivityChanged(false);
        assertEquals(AdaptiveBufferController.Quality.POOR, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.OFFLINE, controller.getReason());

        clock.advance(2000);
        controller.onBuffering(true);
        assertFalse(controller.isCushioning());
        for (int i = 0; i < 20; i++) {
            tick(2000, 0, 0, 3000);
        }
        assertEquals(AdaptiveBufferController.Reason.OFFLINE, controller.getReason());
        assertFalse(controller.consumeGiveUpRequest());

        controller.onConnectivityChanged(true);
        controller.onDataArrived();
        controller.onReady();
        clock.advance(1000);
        controller.onReady();
        tick(2000, 32000, 2000, 5000);
        tick(2000, 32000, 2500, 7000);
        tick(2000, 32000, 2500, 9000);
        assertNotEquals(AdaptiveBufferController.Reason.OFFLINE, controller.getReason());
        assertFalse(controller.isUnderSpeed(), "离线零字节不应被算成源站速度不足");
    }

    @Test
    void cushionWaitIsCappedAtTenSecondsThenResumesWithAvailableData() {
        startPlayback();
        clock.advance(2000);
        simulateFirstGap(2000);
        assertEquals(4000, controller.getCushionTargetMs());

        clock.advance(1000);
        controller.onBuffering(true);
        assertTrue(controller.isCushioning());

        tick(2000, 0, 100, 3000);
        tick(2000, 0, 500, 3200);
        tick(2000, 0, 1000, 3400);
        tick(2000, 0, 1500, 3600);
        assertTrue(controller.isCushioning());
        assertEquals(1500, controller.getCushionProgressMs());
        assertEquals(AdaptiveBufferController.Quality.FAIR, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.CUSHIONING, controller.getReason());

        // 达到单次 10 秒等待上限：放行已有缓冲
        tick(2000, 0, 1800, 3800);
        assertFalse(controller.isCushioning());
        assertEquals(AdaptiveBufferController.AFTER_WAIT_CAP_RESUME_MS,
                controller.getBufferForPlaybackAfterRebufferMs());
        assertEquals(AdaptiveBufferController.Quality.FAIR, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.BUFFERING, controller.getReason());
        assertFalse(controller.consumeGiveUpRequest());
    }

    @Test
    void lowRamAndMeteredStillAllowBoundedCushioning() {
        startPlayback(true, true);
        assertEquals(1500, controller.getBufferForPlaybackMs());
        assertEquals(8000, controller.getMaxBufferMs());

        clock.advance(2000);
        controller.onBuffering(true);
        clock.advance(5000);
        controller.onDataArrived();
        clock.advance(500);
        controller.onReady();
        assertEquals(8000, controller.getCushionTargetMs());
        assertTrue(controller.getCushionTargetMs() <= AdaptiveBufferController.MAX_CUSHION_MS);
        assertEquals(8000, controller.getMaxBufferMs());

        clock.advance(1000);
        controller.onBuffering(true);
        assertTrue(controller.isCushioning(), "低内存/计量网络允许有限蓄缓冲");
        for (int i = 0; i < 5; i++) {
            tick(2000, 0, 1000, 5000);
        }
        assertFalse(controller.isCushioning());
        assertEquals(AdaptiveBufferController.AFTER_WAIT_CAP_RESUME_MS,
                controller.getBufferForPlaybackAfterRebufferMs());
    }

    @Test
    void startupBufferingDoesNotLearnAndFirstAudioResetsCounters() {
        controller.onSessionStart(false, false, false, false, NOMINAL_BITRATE_BPS);
        clock.advance(100);
        controller.onBuffering(true);
        clock.advance(5000);
        controller.onDataArrived();
        clock.advance(1000);
        controller.onReady();
        assertEquals(0, controller.getCushionTargetMs());

        // 尚未出声：不算中断，不生成缓冲目标
        tick(1000, 0, 2000, 0);
        assertEquals(0, controller.getCushionTargetMs());
        assertEquals(AdaptiveBufferController.Quality.UNKNOWN, controller.getQuality());

        // 第一声出现：绿灯，统计清零
        clock.advance(2000);
        controller.onBufferTick(2000, 100);
        assertEquals(AdaptiveBufferController.Quality.GOOD, controller.getQuality());
        assertEquals(0, controller.getCushionTargetMs());

        // 学习到一次 1 秒中断 -> 目标 3s
        clock.advance(2000);
        simulateFirstGap(1000);
        assertEquals(3000, controller.getCushionTargetMs());
    }

    @Test
    void rebuildAndNewSessionResetAdaptiveState() {
        startPlayback();
        clock.advance(2000);
        simulateFirstGap(1000);
        assertEquals(3000, controller.getCushionTargetMs());

        // 进入蓄缓冲等待后播放器被重建（如解码器回退）
        clock.advance(2000);
        controller.onBuffering(true);
        assertTrue(controller.isCushioning());
        clock.advance(1000);
        controller.onPlayerRecreated();

        assertFalse(controller.isCushioning());
        assertEquals(0, controller.getCushionTargetMs());
        assertEquals(1500, controller.getBufferForPlaybackMs());
        assertEquals(2500, controller.getBufferForPlaybackAfterRebufferMs());
        assertEquals(2500, controller.getMinBufferMs());

        // 重建后恢复播放：重建造成的断档不记入中断历史
        controller.onReady();
        tick(1000, 0, 2000, 600);
        assertEquals(0, controller.getCushionTargetMs());
        assertEquals(AdaptiveBufferController.Quality.GOOD, controller.getQuality());

        // 地址兜底重新起播走 onSessionStart：完整重置
        clock.advance(2000);
        simulateFirstGap(2000);
        assertEquals(4000, controller.getCushionTargetMs());
        controller.onSessionStart(false, false, false, false, NOMINAL_BITRATE_BPS);
        assertEquals(0, controller.getCushionTargetMs());
        assertEquals(AdaptiveBufferController.Reason.WARMUP, controller.getReason());
    }

    @Test
    void seekToLiveEdgeRestoresLowLatencyBaseline() {
        startPlayback();
        runArrivalRatio(0.5, 9);
        assertTrue(controller.isUnderSpeed());
        controller.onSeekToLiveEdge();

        assertEquals(0, controller.getCushionTargetMs());
        assertFalse(controller.isUnderSpeed());
        assertEquals(1500, controller.getBufferForPlaybackMs());
        assertEquals(2500, controller.getBufferForPlaybackAfterRebufferMs());
        assertEquals(2500, controller.getMinBufferMs());
        assertEquals(8000, controller.getMaxBufferMs());
        assertEquals(AdaptiveBufferController.Quality.UNKNOWN, controller.getQuality());
        assertEquals(AdaptiveBufferController.Reason.WARMUP, controller.getReason());
    }
}
