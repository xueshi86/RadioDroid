package net.programmierecke.radiodroid2.players.adaptive;

import android.content.Context;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.util.HashMap;
import java.util.Map;

/**
 * 网络状况说明弹窗：解释指示灯当前颜色（原因 + 落后直播秒数），
 * 并提供「回到最新」动作。迷你播放器与全屏播放器共用。
 *
 * <p>地址失效时额外提供「重新解析地址」：按 UUID 从 radio-browser 重新拉取电台资料。
 * 这是播放路径上唯一的远程动作，仅在用户显式点击时执行——本应用正是因为在线查询
 * 慢才采用离线数据库方案，绝不能在播放路径上自动发起这类查询。</p>
 */
public final class AdaptiveQualityDialog {

    /** 同一电台重新解析的限频：24 小时内最多一次（内存态，不落盘） */
    private static final long REPARSE_INTERVAL_MS = 24 * 60 * 60 * 1000L;
    private static final Map<String, Long> lastReparseAt = new HashMap<>();

    /** HLS 直播落后不足该秒数时不额外提示 */
    private static final long HLS_BEHIND_NOTICE_SECONDS = 3L;

    private AdaptiveQualityDialog() {
    }

    /** 指示灯颜色：与四态（未知/良好/一般/较差）一一对应 */
    public static int colorForQuality(int quality) {
        switch (quality) {
            case 1:
                return 0xFF4CAF50;
            case 2:
                return 0xFFFFC107;
            case 3:
                return 0xFFF44336;
            case 0:
            default:
                // 只保留黄/红/绿三色：检测中、连接中并入黄灯（同为「还不能放心听」），
                // 颜色之外用无障碍描述区分「检测中」与「一般」
                return 0xFFFFC107;
        }
    }

    public static int qualityDescriptionRes(int quality) {
        switch (quality) {
            case 1:
                return R.string.adaptive_quality_good;
            case 2:
                return R.string.adaptive_quality_fair;
            case 3:
                return R.string.adaptive_quality_poor;
            case 0:
            default:
                return R.string.adaptive_quality_unknown;
        }
    }

    /** 原因码与 {@link AdaptiveBufferController.Reason} 枚举顺序一一对应 */
    public static int reasonStringRes(int reason) {
        switch (reason) {
            case 1:
                return R.string.adaptive_reason_warmup;
            case 2:
                return R.string.adaptive_reason_buffering;
            case 3:
                return R.string.adaptive_reason_low_bandwidth;
            case 4:
                return R.string.adaptive_reason_unstable;
            case 5:
                return R.string.adaptive_reason_offline;
            case 6:
                return R.string.adaptive_reason_stalled;
            case 7:
                return R.string.adaptive_reason_url_invalid;
            case 8:
                return R.string.adaptive_reason_low_buffer;
            case 9:
                return R.string.adaptive_reason_under_speed;
            case 10:
                return R.string.adaptive_reason_cushioning;
            case 0:
            default:
                return R.string.adaptive_reason_none;
        }
    }

    public static void show(Context context) {
        int reason = PlayerServiceUtil.getAdaptiveReason();
        String message = context.getString(reasonStringRes(reason));
        if (PlayerServiceUtil.isPlaying()) {
            long buffered = PlayerServiceUtil.getBufferedSeconds();
            // 只有 HLS 直播才有「落后直播」的语义；普通直连流（mp3/aac）这秒数就是缓冲深度，
            // 说成「落后直播」会让人以为听的不是当前节目
            DataRadioStation station = PlayerServiceUtil.getCurrentStation();
            boolean liveHls = station != null && Utils.urlIndicatesHlsStream(station.StreamUrl);
            if (reason == AdaptiveBufferController.Reason.CUSHIONING.ordinal()) {
                int targetMs = PlayerServiceUtil.getAdaptiveCushionTargetMs();
                int progressMs = PlayerServiceUtil.getAdaptiveCushionProgressMs();
                if (targetMs > 0) {
                    int targetSec = Math.max(1, (int) Math.ceil(targetMs / 1000.0));
                    int progressSec = Math.max(0, Math.min(targetSec,
                            (int) Math.floor(progressMs / 1000.0)));
                    message += "\n" + context.getString(R.string.adaptive_cushion_progress,
                            progressSec, targetSec);
                }
            }
            if (liveHls) {
                if (buffered >= HLS_BEHIND_NOTICE_SECONDS) {
                    message += "\n" + context.getString(R.string.adaptive_behind_live, (int) buffered);
                }
            } else if (reason == AdaptiveBufferController.Reason.LOW_BUFFER.ordinal()
                    && buffered > 0) {
                // 不另设固定秒数阈值：以控制器的缓冲不足判定为准，避免稳定维持 3~5 秒的低缓冲被误报；
                // 正常缓冲秒数已在全屏胶囊持续显示，仅在控制器判定有风险时补充当前余量
                message += "\n" + context.getString(R.string.adaptive_buffer_depth, (int) buffered);
            }
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context)
                .setTitle(R.string.adaptive_quality_title)
                .setMessage(message)
                .setPositiveButton(R.string.adaptive_dialog_close, null);

        if (shouldOfferRetry(reason)) {
            // 「重新连接」放在左侧、右侧留给更常用的「关闭」：更符合右利手点击习惯
            builder.setNegativeButton(R.string.adaptive_back_to_live,
                    (dialog, which) -> PlayerServiceUtil.seekToLiveEdge());
        }

        if (reason == AdaptiveBufferController.Reason.URL_INVALID.ordinal()) {
            builder.setNeutralButton(R.string.adaptive_reparse_address, (dialog, which) ->
                    reparseStationAddress(context));
        }
        builder.show();
    }

    /** 仅在网络/播放异常时提供重试，正常状态不显示无意义的操作 */
    private static boolean shouldOfferRetry(int reason) {
        return reason == AdaptiveBufferController.Reason.BUFFERING.ordinal()
                || reason == AdaptiveBufferController.Reason.LOW_BANDWIDTH.ordinal()
                || reason == AdaptiveBufferController.Reason.UNSTABLE.ordinal()
                || reason == AdaptiveBufferController.Reason.OFFLINE.ordinal()
                || reason == AdaptiveBufferController.Reason.STALLED.ordinal()
                || reason == AdaptiveBufferController.Reason.URL_INVALID.ordinal()
                || reason == AdaptiveBufferController.Reason.LOW_BUFFER.ordinal();
    }

    /**
     * 用户显式触发的地址重解析：异步、短超时（走应用 OkHttp 配置）、24h 限频；
     * 成功后用新地址重启播放，失败提示保持现状。绝不阻塞播放路径。
     */
    private static void reparseStationAddress(Context context) {
        final DataRadioStation station = PlayerServiceUtil.getCurrentStation();
        if (station == null || !station.hasValidUuid()) {
            return;
        }
        final String uuid = station.StationUuid;
        final Long last = lastReparseAt.get(uuid);
        if (last != null && System.currentTimeMillis() - last < REPARSE_INTERVAL_MS) {
            Toast.makeText(context, R.string.adaptive_reason_url_invalid, Toast.LENGTH_SHORT).show();
            return;
        }
        lastReparseAt.put(uuid, System.currentTimeMillis());

        final Context appContext = context.getApplicationContext();
        Thread thread = new Thread(() -> {
            final boolean success = station.refresh(
                    ((RadioDroidApp) appContext).getHttpClient(), appContext);
            if (success) {
                PlayerServiceUtil.play(station);
            } else {
                android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
                ui.post(() -> Toast.makeText(appContext,
                        R.string.adaptive_reason_url_invalid, Toast.LENGTH_SHORT).show());
            }
        }, "adaptive-reparse");
        thread.setDaemon(true);
        thread.start();
    }
}
