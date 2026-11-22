package net.programmierecke.radiodroid2;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import net.programmierecke.radiodroid2.service.PlayerServiceUtil;

import java.util.Date;
import java.util.Locale;

/**
 * 睡眠定时器底部弹层（方案 D 沉浸玻璃）：
 * 倒计时 + 120 分钟进度、6 档预设、取消/开始定时。
 * 供工具栏与全屏播放器 Hero 上的定时按钮共用。
 */
public class SleepTimerSheetDialog extends BottomSheetDialogFragment {

    public static final String FRAGMENT_TAG = "sleep_timer_sheet_dialog";

    private static final int[] PRESET_MINUTES = {5, 10, 15, 30, 60, 90};
    /** 进度条范围：1–120 分钟。SeekBar 位置从 0 起，实际分钟数 = progress + 1，避免拖到 0 分钟 */
    private static final int PROGRESS_MIN_MINUTES = 1;
    private static final int PROGRESS_MAX_MINUTES = 120;
    private static final int DEFAULT_MINUTES = 10;

    private TextView textStatus;
    private TextView textCountdown;
    private TextView textUnit;
    private SeekBar seekTimer;
    private TimerTrackDrawable trackDrawable;
    private GridLayout gridPresets;
    private boolean updatingSeekBar;

    private SharedPreferences sharedPref;

    /** 当前主题预设的明亮强调色，用于深色弹层上的进度、滑块、选中项与主按钮 */
    private int accentBright;

    private int selectedMinutes = DEFAULT_MINUTES;
    private int displaySeconds = DEFAULT_MINUTES * 60;
    private boolean timerActive;
    private boolean previewing;
    private boolean cancelled;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setStyle(STYLE_NORMAL, Utils.getBottomSheetDialogThemeResId(requireContext()));
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.layout_timer_chooser, container, false);

        sharedPref = PreferenceManager.getDefaultSharedPreferences(requireContext());
        accentBright = resolveThemeColor(R.attr.presetAccentBrightColor);

        textStatus = view.findViewById(R.id.textTimerStatus);
        textCountdown = view.findViewById(R.id.textTimerCountdown);
        textUnit = view.findViewById(R.id.textTimerUnit);
        seekTimer = view.findViewById(R.id.seekTimer);
        gridPresets = view.findViewById(R.id.gridTimerPresets);

        // 进度与滑块跟随主题强调色，浅色/深色及 8 套预设下均保持可见
        seekTimer.setMax(PROGRESS_MAX_MINUTES - PROGRESS_MIN_MINUTES);
        trackDrawable = new TimerTrackDrawable(0x40FFFFFF, accentBright, dp(4), dp(30));
        seekTimer.setProgressDrawable(trackDrawable);
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(Color.WHITE);
        thumb.setStroke(dp(5), accentBright);
        thumb.setSize(dp(20), dp(20));
        seekTimer.setThumb(thumb);
        // 清除系统/主题对 SeekBar 的默认 tint，保留自定义轨道与滑块配色（tint API 需 21+）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            seekTimer.setProgressTintList(null);
            seekTimer.setProgressBackgroundTintList(null);
            seekTimer.setThumbTintList(null);
        }

        TextView startButton = view.findViewById(R.id.textTimerStart);
        GradientDrawable startBackground = new GradientDrawable();
        startBackground.setColor(accentBright);
        startBackground.setCornerRadius(dp(14));
        startButton.setBackground(startBackground);

        view.findViewById(R.id.buttonCloseTimer).setOnClickListener(v -> dismiss());
        view.findViewById(R.id.textTimerCancel).setOnClickListener(v -> cancelTimer());
        startButton.setOnClickListener(v -> startTimer());

        seekTimer.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || updatingSeekBar) {
                    return;
                }
                selectedMinutes = progress + PROGRESS_MIN_MINUTES;
                displaySeconds = selectedMinutes * 60;
                previewing = true;
                cancelled = false;
                timerActive = PlayerServiceUtil.getTimerSeconds() > 0;
                if (trackDrawable != null) {
                    trackDrawable.setProgress(selectedMinutes, PROGRESS_MAX_MINUTES);
                }
                render();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        inflatePresets();
        bindInitialState();
        return view;
    }

    @Override
    public void onStart() {
        super.onStart();
        Dialog dialog = getDialog();
        if (dialog instanceof BottomSheetDialog) {
            BottomSheetDialog sheetDialog = (BottomSheetDialog) dialog;
            sheetDialog.getWindow().setDimAmount(0.62f);

            View sheet = sheetDialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                // 覆盖 Material 默认底色，浅色主题下也保持深色玻璃观感
                sheet.setBackgroundResource(R.drawable.bg_sleep_timer_sheet);
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                behavior.setSkipCollapsed(true);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
        }
    }

    private void inflatePresets() {
        int gap = dp(4);
        for (int minutes : PRESET_MINUTES) {
            TextView chip = (TextView) getLayoutInflater()
                    .inflate(R.layout.item_sleep_timer_preset, gridPresets, false);
            chip.setText(getString(R.string.sleep_timer_minutes_format, minutes));
            chip.setTag(minutes);
            chip.setTextColor(Color.WHITE);
            GradientDrawable chipBackground = new GradientDrawable();
            chipBackground.setCornerRadius(dp(13));
            chipBackground.setColor(0x14FFFFFF);
            chipBackground.setStroke(dp(1), 0x24FFFFFF);
            chip.setBackground(chipBackground);
            chip.setOnClickListener(v -> selectPreset((int) v.getTag()));

            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.width = 0;
            params.height = dp(52);
            params.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            params.setMargins(gap, gap, gap, gap);
            gridPresets.addView(chip, params);
        }
    }

    private void bindInitialState() {
        long remainingSeconds = PlayerServiceUtil.getTimerSeconds();
        if (remainingSeconds > 0) {
            timerActive = true;
            displaySeconds = (int) remainingSeconds;
            selectedMinutes = (int) Math.ceil(remainingSeconds / 60.0);
        } else {
            timerActive = false;
            int defaultMinutes = sharedPref.getInt("sleep_timer_default_minutes", DEFAULT_MINUTES);
            // 旧版本默认值可能是任意分钟数，这里吸附到最近的预设，保证弹层始终有选中项
            selectedMinutes = nearestPresetMinutes(Math.max(1, Math.min(defaultMinutes, 240)));
            displaySeconds = selectedMinutes * 60;
        }
        render();
    }

    private void selectPreset(int minutes) {
        selectedMinutes = minutes;
        displaySeconds = minutes * 60;
        previewing = true;
        cancelled = false;
        timerActive = PlayerServiceUtil.getTimerSeconds() > 0;
        render();
    }

    private void cancelTimer() {
        PlayerServiceUtil.clearTimer();
        timerActive = false;
        previewing = false;
        cancelled = true;
        displaySeconds = 0;
        render();
    }

    private void startTimer() {
        int minutes = Math.max(selectedMinutes, 0);
        PlayerServiceUtil.clearTimer();
        if (minutes > 0) {
            PlayerServiceUtil.addTimer(minutes * 60);
            sharedPref.edit().putInt("sleep_timer_default_minutes", minutes).apply();
        }
        dismiss();
    }

    private void render() {
        if (cancelled) {
            textStatus.setText(R.string.sleep_timer_status_cancelled);
            textCountdown.setText(formatDuration(0));
            textUnit.setText(R.string.sleep_timer_unit_cancelled);
            updateSeekBar(0);
            updatePresetStates();
            return;
        }

        String stopAt = formatStopTime(displaySeconds);
        if (timerActive && !previewing) {
            textStatus.setText(getString(R.string.sleep_timer_status_running, stopAt));
        } else {
            textStatus.setText(getString(R.string.sleep_timer_status_preview, stopAt));
        }
        textCountdown.setText(formatDuration(displaySeconds));
        textUnit.setText(R.string.sleep_timer_remaining);
        updateSeekBar(Math.min(displaySeconds / 60, PROGRESS_MAX_MINUTES));
        updatePresetStates();
    }

    private void updatePresetStates() {
        for (int i = 0; i < gridPresets.getChildCount(); i++) {
            TextView chip = (TextView) gridPresets.getChildAt(i);
            int minutes = (int) chip.getTag();
            boolean selected = !cancelled && displaySeconds == minutes * 60;

            GradientDrawable background = (GradientDrawable) chip.getBackground();
            if (selected) {
                background.setColor(accentBright);
                background.setStroke(0, Color.TRANSPARENT);
                chip.setTextColor(0xFF12151C);
            } else {
                background.setColor(0x14FFFFFF);
                background.setStroke(dp(1), 0x24FFFFFF);
                chip.setTextColor(Color.WHITE);
            }
        }
    }

    private void updateSeekBar(int minutes) {
        int clamped = Math.max(0, Math.min(minutes, PROGRESS_MAX_MINUTES));
        if (trackDrawable != null) {
            trackDrawable.setProgress(clamped, PROGRESS_MAX_MINUTES);
        }
        // 0 仅用于「已取消」空进度；其余状态最小为 1 分钟，对应 SeekBar 位置 0
        int seekProgress = clamped == 0 ? 0 : clamped - PROGRESS_MIN_MINUTES;
        if (seekTimer.getProgress() == seekProgress) {
            return;
        }
        updatingSeekBar = true;
        seekTimer.setProgress(seekProgress);
        updatingSeekBar = false;
    }

    private int nearestPresetMinutes(int minutes) {
        int nearest = PRESET_MINUTES[0];
        for (int preset : PRESET_MINUTES) {
            if (Math.abs(preset - minutes) < Math.abs(nearest - minutes)) {
                nearest = preset;
            }
        }
        return nearest;
    }

    private String formatStopTime(int secondsFromNow) {
        Date date = new Date(System.currentTimeMillis() + secondsFromNow * 1000L);
        return DateFormat.getTimeFormat(requireContext()).format(date);
    }

    private String formatDuration(int totalSeconds) {
        int hours = totalSeconds / 3600;
        int minutes = (totalSeconds % 3600) / 60;
        int seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds);
    }

    private int resolveThemeColor(int attr) {
        TypedValue value = new TypedValue();
        requireContext().getTheme().resolveAttribute(attr, value, true);
        if (value.resourceId != 0) {
            return ContextCompat.getColor(requireContext(), value.resourceId);
        }
        return value.data;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /**
     * SeekBar 轨道绘制：固定 4dp 细线 + 主题强调色进度。
     * 自行绘制可避免不同主题/系统版本对 progressDrawable 的 tint 差异。
     */
    private static class TimerTrackDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int trackColor;
        private final int progressColor;
        private final float trackHeight;
        private final int intrinsicHeight;

        TimerTrackDrawable(int trackColor, int progressColor, int trackHeight, int intrinsicHeight) {
            this.trackColor = trackColor;
            this.progressColor = progressColor;
            this.trackHeight = trackHeight;
            this.intrinsicHeight = intrinsicHeight;
        }

        private float ratio;

        void setProgress(int progress, int max) {
            ratio = max > 0 ? Math.min(1f, Math.max(0f, progress / (float) max)) : 0f;
            invalidateSelf();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) {
                return;
            }
            float centerY = bounds.exactCenterY();
            float half = trackHeight / 2f;
            paint.setColor(trackColor);
            rect.set(bounds.left, centerY - half, bounds.right, centerY + half);
            canvas.drawRoundRect(rect, half, half, paint);

            if (ratio > 0) {
                paint.setColor(progressColor);
                rect.set(bounds.left, centerY - half,
                        bounds.left + bounds.width() * ratio, centerY + half);
                canvas.drawRoundRect(rect, half, half, paint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        // minSdk 23 下 Drawable.getOpacity 仍是抽象方法，必须实现；API 29 起该方法过时
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        protected boolean onLevelChange(int level) {
            invalidateSelf();
            return true;
        }

        @Override
        public int getIntrinsicHeight() {
            return intrinsicHeight;
        }
    }
}
