package net.programmierecke.radiodroid2.players.adaptive;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.provider.Settings;
import android.view.animation.AccelerateDecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.programmierecke.radiodroid2.R;

/**
 * 网络指示灯的两个通用视觉能力：
 * <ul>
 *     <li><b>呼吸</b>：正在拉数据/蓄缓冲/重试时缓慢明暗变化，稳定或终态时保持常亮。
 *         语义是「闪=在努力，稳=放心听」。</li>
 *     <li><b>统一图标</b>：WiFi 用 {@link #connectionIconRes(boolean)} 的弧带造型、移动数据用信号条造型，
 *         两者同一尺寸同一粗细、都不含空心格，颜色（绿/黄/红）才是质量信号。</li>
 * </ul>
 */
public final class AdaptiveIndicatorPulse {

    /** 呼吸目标：迷你圆点走 View 透明度，全屏胶囊走前导图标透明度 */
    public interface Target {
        void setAlpha(float alpha);
    }

    /** 设置项：是否显示网络状况指示灯（关闭后迷你列只剩连接类型图标、胶囊恢复时钟图标） */
    public static final String PREF_VISIBLE = "network_indicator_visible";
    /** 设置项：是否允许指示灯呼吸闪烁 */
    public static final String PREF_PULSE = "network_indicator_pulse";

    /** 常规呼吸周期（一呼一吸）：慢到像呼吸而非闪烁 */
    private static final long PERIOD_NORMAL_MS = 1300L;
    /** 红色（重缓冲/重试中）节奏稍快，表达「抢救中」 */
    private static final long PERIOD_URGENT_MS = 900L;
    /** 谷底不透明度：留足底子，避免圆点在呼吸最暗时「像没有灯」 */
    private static final float MIN_ALPHA = 0.45f;

    private final Target target;
    /** 系统关闭动画（无障碍/省电）时不呼吸，只常亮 */
    private final boolean animationsAllowed;

    @Nullable
    private ValueAnimator animator;
    private boolean pulsing;
    private long currentPeriodMs;

    public AdaptiveIndicatorPulse(@NonNull Context context, @NonNull Target target) {
        this.target = target;
        this.animationsAllowed = areAnimationsAllowed(context);
    }

    private static boolean areAnimationsAllowed(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return ValueAnimator.areAnimatorsEnabled();
        }
        try {
            return Settings.Global.getFloat(context.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * 更新呼吸状态。periodMs 仅在需要时改变节奏（红色更快）。
     *
     * @param pulse    true = 呼吸，false = 常亮
     * @param periodMs 呼吸周期，常规用 {@link #PERIOD_NORMAL_MS}
     */
    public void update(boolean pulse, long periodMs) {
        if (!animationsAllowed) {
            cancel();
            target.setAlpha(1f);
            return;
        }
        if (pulse && pulsing && periodMs == currentPeriodMs) {
            return;
        }
        if (!pulse) {
            cancel();
            target.setAlpha(1f);
            return;
        }
        cancel();
        pulsing = true;
        currentPeriodMs = periodMs;
        ValueAnimator a = ValueAnimator.ofFloat(1f, MIN_ALPHA, 1f);
        a.setDuration(periodMs);
        a.setInterpolator(new AccelerateDecelerateInterpolator());
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.addUpdateListener(animation ->
                target.setAlpha((float) animation.getAnimatedValue()));
        animator = a;
        a.start();
    }

    /** 释放：停止动画并把目标恢复为常亮 */
    public void release() {
        cancel();
        target.setAlpha(1f);
    }

    private void cancel() {
        pulsing = false;
        currentPeriodMs = 0L;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    public static long normalPeriodMs() {
        return PERIOD_NORMAL_MS;
    }

    public static long urgentPeriodMs() {
        return PERIOD_URGENT_MS;
    }

    /**
     * 网络指示灯图标：WiFi 与移动数据各有一枚造型，但采用同一套视觉标准
     * （24dp 画布、满实心、无空心格、同样的视觉粗细）——形状只区分网络类型，
     * 颜色只表达网络质量，因此换网或换档时图标大小、粗细完全一致。
     *
     * @param wifi true = WiFi（弧带），false = 移动数据（信号条）
     */
    public static int connectionIconRes(boolean wifi) {
        return wifi ? R.drawable.ic_conn_wifi : R.drawable.ic_conn_signal;
    }
}
