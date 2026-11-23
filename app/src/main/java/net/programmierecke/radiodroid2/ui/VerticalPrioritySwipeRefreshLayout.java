package net.programmierecke.radiodroid2.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/**
 * 主页页签内垂直列表的容器（下拉刷新 + 列表）。
 *
 * 页签内容位于 ViewPager2 之内，而 ViewPager2 内部的水平 RecyclerView 在事件拦截阶段
 * 只看水平位移是否超过 touchSlop，不比较水平/垂直位移大小。因此上拉加载下一页时
 * 手指稍带角度（尤其向右上方划动）就会被判定为翻页手势，事件被父级抢走后列表中断滚动
 * 并回弹，表现为「上拉一下就被识别成左右滑动」。
 *
 * 处理方式：ACTION_DOWN 时先声明手势归属本列表，让父级不参与拦截；待位移方向明确为
 * 水平（|dx| > |dy|）后再放行给 ViewPager2，垂直滚动始终优先，左右翻页仍可用。
 */
public class VerticalPrioritySwipeRefreshLayout extends SwipeRefreshLayout {

    private float downX;
    private float downY;
    /** 本次手势是否已放行给父级（ViewPager2）处理翻页 */
    private boolean horizontalReleased;

    public VerticalPrioritySwipeRefreshLayout(@NonNull Context context) {
        super(context);
    }

    public VerticalPrioritySwipeRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                horizontalReleased = false;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (!horizontalReleased) {
                    float dx = Math.abs(ev.getX() - downX);
                    float dy = Math.abs(ev.getY() - downY);
                    if (dx > dy) {
                        // 水平意图明确，交还父级判断是否翻页；之后本手势不再抢回
                        horizontalReleased = true;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(false);
                        }
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                horizontalReleased = false;
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(ev);
    }
}
