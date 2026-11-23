package net.programmierecke.radiodroid2.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/**
 * 主页页签内垂直列表的容器（下拉刷新 + 列表），用于化解列表纵向滚动与 ViewPager2 翻页的手势争夺。
 *
 * <p>冲突成因：页签内容位于 ViewPager2 内部的水平 RecyclerView 中，该 RecyclerView 在
 * {@code onInterceptTouchEvent} 里只判断 {@code |dx| > touchSlop}，不与 {@code |dy|} 比较，
 * 因此手指带一点斜向的上下滚动（下拉刷新、上拉加载下一页）都会被父级抢先拦截，列表随即中断
 * 滚动并回弹，表现为「上下滑动被识别成左右翻页」。
 *
 * <p>处理方式：ACTION_DOWN 时先把本次手势判给本列表（禁止祖先拦截），随后按累计位移判定方向，
 * 只有<b>明确横向</b>时才把手势交还 ViewPager2。
 *
 * <p>方向判定有三条硬性约束，缺一即会重现误判：
 * <ol>
 *   <li><b>必须越过 touchSlop 才判定</b>。手指按下后的第一两个 MOVE 事件位移常只有 1~2px，
 *       此时 {@code |dx| > |dy|} 随手抖即可成立，若据此放行，父级会立刻接管整个手势。</li>
 *   <li><b>水平位移须显著占优（{@link #HORIZONTAL_BIAS} 倍）</b>，而非仅 {@code |dx| > |dy|}。
 *       纵向滚动时的斜向抖动比值通常在 0.6~0.9，真实翻页手势比值普遍大于 3，1.5 倍可干净区分。</li>
 *   <li><b>判给列表即锁定到手势结束</b>。{@code requestDisallowInterceptTouchEvent} 一旦放开就无法
 *       收回（父级已拦截、子 View 只会收到 CANCEL），因此不存在"先放行、发现不对再抢回"的余地，
 *       灰色地带一律判给列表。</li>
 * </ol>
 */
public class VerticalPrioritySwipeRefreshLayout extends SwipeRefreshLayout {

    /**
     * 判为横向翻页所需的 {@code |dx| / |dy|} 倍数。纵向滚动时手指几乎无法保持笔直，
     * 斜向抖动可达 30°~40°（比值 0.6~0.8），1.5 倍可将其全部归入纵向；而真实的横向翻页
     * 手势比值通常在 3 以上，不受影响。
     */
    private static final float HORIZONTAL_BIAS = 1.5f;

    private final int touchSlop;

    private float downX;
    private float downY;
    /** 本次手势归属已判定（判给列表后不再改判） */
    private boolean decided;
    /** 已判定为横向并交还父级（ViewPager2）处理翻页 */
    private boolean handOffToPager;

    public VerticalPrioritySwipeRefreshLayout(@NonNull Context context) {
        this(context, null);
    }

    public VerticalPrioritySwipeRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                decided = false;
                handOffToPager = false;
                // 先声明手势归属本列表，父级 ViewPager2 在本帧之后不再参与拦截判定
                holdGesture();
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                // 多指按下属于缩放/双指滚动等操作，不可能是翻页手势，整段判给列表
                decided = true;
                handOffToPager = false;
                holdGesture();
                break;
            case MotionEvent.ACTION_MOVE:
                trackDirection(ev);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                // 无需显式放行：下一次 ACTION_DOWN 时父级会自行复位拦截标志
                decided = false;
                handOffToPager = false;
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(ev);
    }

    /**
     * 按累计位移判定本次手势归属。
     * <p>
     * 只有「既越过 touchSlop、又显著横向占优」才交还父级；其余一切情况（含两方向都不足
     * touchSlop 的观察期、以及比值落在中间灰区的斜向滑动）都保持判给列表，宁可保守也不误翻页。
     */
    private void trackDirection(MotionEvent ev) {
        if (handOffToPager) {
            return;
        }
        if (decided) {
            // 已判给列表：逐帧重申，避免父级在嵌套滚动过程中复位拦截标志
            holdGesture();
            return;
        }

        final float dx = Math.abs(ev.getX() - downX);
        final float dy = Math.abs(ev.getY() - downY);

        if (dx >= touchSlop && dx > dy * HORIZONTAL_BIAS) {
            // 横向明确占优：交还 ViewPager2，由它决定是否翻页
            handOffToPager = true;
            releaseGesture();
        } else if (dx >= touchSlop || dy >= touchSlop) {
            // 方向已明确但不够横向（含纵向、斜向）：整段手势归列表
            decided = true;
            holdGesture();
        }
        // 两个方向都未达 touchSlop：位移尚不足以判定，继续观察，不改动归属
    }

    private void holdGesture() {
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(true);
        }
    }

    private void releaseGesture() {
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(false);
        }
    }
}
