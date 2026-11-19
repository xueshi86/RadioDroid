package net.programmierecke.radiodroid2.tests.utils;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.espresso.PerformException;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.espresso.action.GeneralLocation;
import androidx.test.espresso.action.MotionEvents;
import androidx.test.espresso.action.PrecisionDescriber;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Swipe;
import androidx.test.espresso.action.Swiper;
import androidx.test.espresso.util.HumanReadables;

import org.hamcrest.Matcher;

import java.util.Objects;

import static androidx.test.espresso.core.internal.deps.guava.base.Preconditions.checkElementIndex;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast;

public class RecyclerDragAndDropAction implements ViewAction {

    /**
     * The minimum amount of a view that must be displayed in order to swipe across it.
     */
    private static final int VIEW_DISPLAY_PERCENTAGE = 50;

    /**
     * The number of motion events to send for each swipe.
     */
    private static final int DRAG_EVENT_COUNT = 10;

    private static final int DRAG_DURATION = 600;

    private final Swiper swiper;
    private final int idxFrom;
    private final int idxTo;
    private final PrecisionDescriber precisionDescriber;

    public static ViewAction recyclerDragAndDrop(int idxFrom, int idxTo) {
        return new RecyclerDragAndDropAction(Swipe.FAST, idxFrom, idxTo, Press.FINGER);
    }

    public RecyclerDragAndDropAction(Swiper swiper, int idxFrom, int idxTo, PrecisionDescriber precisionDescriber) {
        this.swiper = swiper;
        this.idxFrom = idxFrom;
        this.idxTo = idxTo;
        this.precisionDescriber = precisionDescriber;
    }

    @Override
    public Matcher<View> getConstraints() {
        return isDisplayingAtLeast(VIEW_DISPLAY_PERCENTAGE);
    }

    private static float[][] interpolate(float[] start, float[] end, int steps) {
        checkElementIndex(1, start.length);
        checkElementIndex(1, end.length);

        float[][] res = new float[steps][2];

        for (int i = 1; i < steps + 1; i++) {
            res[i - 1][0] = start[0] + (end[0] - start[0]) * i / (steps);
            res[i - 1][1] = start[1] + (end[1] - start[1]) * i / (steps);
        }

        return res;
    }

    @Override
    public void perform(UiController uiController, View view) {
        final RecyclerView recyclerView = (RecyclerView) view;

        // 必须在按下之前完成滚动：按住期间滚动会让被拖拽的 item 脱离 RecyclerView 被回收，
        // ItemTouchHelper 检测到拖拽中的 item 被 detach 会直接取消拖拽。
        TestUtils.centerItemInRecycler(uiController, recyclerView, idxFrom);
        uiController.loopMainThreadUntilIdle();

        final View fromView = Objects.requireNonNull(recyclerView.findViewHolderForAdapterPosition(idxFrom)).itemView;
        final float[] fromViewPosition = GeneralLocation.VISIBLE_CENTER.calculateCoordinates(fromView);

        final float[] precision = precisionDescriber.describePrecision();

        MotionEvents.DownResultHolder downEvent = null;

        boolean success = false;
        for (int i = 0; i < 3 && !success; i++) {
            try {
                downEvent = MotionEvents.sendDown(uiController, fromViewPosition, precision);

                final int longPressTimeout = (int) (ViewConfiguration.getLongPressTimeout() * 1.5f);
                uiController.loopMainThreadForAtLeast(longPressTimeout);

                // 目标项可能在可视区之外（如横屏时列表较矮）：把指针推向对应边缘，
                // 触发 ItemTouchHelper 的自动滚动，直到目标项被布局出来。
                float[] lastPosition = fromViewPosition;
                View toView = findViewHolder(recyclerView, idxTo);
                if (toView == null) {
                    int[] rvLocation = new int[2];
                    recyclerView.getLocationOnScreen(rvLocation);
                    final float edgeY = idxTo > idxFrom
                            ? rvLocation[1] + recyclerView.getHeight() - 10
                            : rvLocation[1] + 10;
                    lastPosition = new float[]{fromViewPosition[0], fromViewPosition[1]};
                    for (int guard = 0; guard < 200 && toView == null; guard++) {
                        float delta = edgeY - lastPosition[1];
                        lastPosition[1] += Math.signum(delta) * Math.min(40f, Math.abs(delta));
                        if (!injectMotionEvent(uiController, downEvent.down, MotionEvent.ACTION_MOVE, lastPosition)) {
                            break;
                        }
                        uiController.loopMainThreadForAtLeast(30);
                        toView = findViewHolder(recyclerView, idxTo);
                    }
                }
                if (toView == null) {
                    throw new IllegalStateException("Target item " + idxTo + " is not laid out");
                }

                // 向下拖时指针需越过目标项的底边才满足 ItemTouchHelper 的换位条件；
                // 若停在目标项顶部（TOP_CENTER）只会移动半个条目，不会触发换位。
                final GeneralLocation toLocation = idxTo > idxFrom
                        ? GeneralLocation.BOTTOM_CENTER
                        : GeneralLocation.TOP_CENTER;
                final float[] toViewPosition = toLocation.calculateCoordinates(toView);

                final float[][] steps = interpolate(lastPosition, toViewPosition, DRAG_EVENT_COUNT);
                final long intervalMS = DRAG_DURATION / steps.length;

                // 逐个事件按真实时间注入，并显式带上与 DOWN 相同的 source。
                // 否则 Android 12+ 的 InputDispatcher 会因「source 从 TOUCHSCREEN 变为默认值」
                // 判定事件流不一致，丢弃 MOVE 并发送 ACTION_CANCEL，拖拽随即被取消。
                for (float[] step : steps) {
                    if (!injectMotionEvent(uiController, downEvent.down, MotionEvent.ACTION_MOVE, step)) {
                        throw new IllegalStateException("Failed to inject drag move");
                    }
                    uiController.loopMainThreadForAtLeast(intervalMS);
                }
                if (!injectMotionEvent(uiController, downEvent.down, MotionEvent.ACTION_UP, toViewPosition)) {
                    throw new IllegalStateException("Failed to inject drag up");
                }
                success = true;
            } catch (Exception e) {
                throw new PerformException.Builder()
                        .withActionDescription(this.getDescription())
                        .withViewDescription(HumanReadables.describe(view))
                        .withCause(e)
                        .build();
            } finally {
                if (downEvent != null) {
                    downEvent.down.recycle();
                }
            }
        }

        int duration = ViewConfiguration.getPressedStateDuration();
        // ensures that all work enqueued to process the swipe has been run.
        if (duration > 0) {
            uiController.loopMainThreadForAtLeast(duration);
        }
    }

    @Override
    public String getDescription() {
        return swiper.toString().toLowerCase() + " recycler-drag-and-drop";
    }

    private static View findViewHolder(RecyclerView recyclerView, int position) {
        RecyclerView.ViewHolder holder = recyclerView.findViewHolderForAdapterPosition(position);
        return holder == null ? null : holder.itemView;
    }

    /**
     * 构造并注入与 DOWN 同一手势流的事件：沿用其 downTime/source/deviceId，eventTime 取当前真实时间，
     * 避免 InputDispatcher 判定事件不一致。
     */
    private static boolean injectMotionEvent(UiController uiController, MotionEvent downEvent, int action, float[] coordinates) throws Exception {
        MotionEvent event = MotionEvent.obtain(
                downEvent.getDownTime(),
                SystemClock.uptimeMillis(),
                action,
                coordinates[0],
                coordinates[1],
                0);
        event.setSource(downEvent.getSource());
        try {
            return uiController.injectMotionEvent(event);
        } finally {
            event.recycle();
        }
    }
}
