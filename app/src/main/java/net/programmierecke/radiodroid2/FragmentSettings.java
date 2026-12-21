package net.programmierecke.radiodroid2;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.annotation.SuppressLint;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.EditText;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.DialogFragment;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentTransaction;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.CheckBoxPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceGroupAdapter;
import androidx.preference.PreferenceManager;
import androidx.preference.Preference.OnPreferenceClickListener;
import androidx.preference.PreferenceScreen;
import androidx.preference.PreferenceViewHolder;
import androidx.preference.SwitchPreferenceCompat;

import com.google.android.material.button.MaterialButton;
import com.mikepenz.iconics.typeface.library.community.material.CommunityMaterial;
import com.mikepenz.iconics.typeface.library.googlematerial.GoogleMaterial;
import com.bytehamster.lib.preferencesearch.SearchConfiguration;
import com.bytehamster.lib.preferencesearch.SearchPreference;
import com.rustamg.filedialogs.FileDialog;
import com.rustamg.filedialogs.OpenFileDialog;
import com.rustamg.filedialogs.SaveFileDialog;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import net.programmierecke.radiodroid2.alarm.RadioAlarmManager;
import net.programmierecke.radiodroid2.backup.SettingsBackupHelper;
import net.programmierecke.radiodroid2.interfaces.IApplicationSelected;
import net.programmierecke.radiodroid2.proxy.ProxySettingsDialog;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.lyrics.LyricsRepository;
import net.programmierecke.radiodroid2.players.exoplayer.OffloadSupportDetector;
import net.programmierecke.radiodroid2.service.ClickReporter;
import net.programmierecke.radiodroid2.service.DatabaseUpdateManager;
import net.programmierecke.radiodroid2.service.DatabaseUpdateWorker;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.service.VoteReporter;
import net.programmierecke.radiodroid2.ui.ActivityListenStats;
import net.programmierecke.radiodroid2.ui.DatabaseUpdateProgressDialog;
import net.programmierecke.radiodroid2.updater.UpdateChecker;
import net.programmierecke.radiodroid2.updater.UpdateDownloader;
import net.programmierecke.radiodroid2.updater.UpdateInfo;
import net.programmierecke.radiodroid2.webdav.WebDavBackupManager;
import net.programmierecke.radiodroid2.webdav.WebDavBackupType;
import net.programmierecke.radiodroid2.webdav.WebDavBackupWorker;
import net.programmierecke.radiodroid2.webdav.WebDavClient;
import net.programmierecke.radiodroid2.webdav.WebDavException;
import net.programmierecke.radiodroid2.utils.DocumentPicker;
import net.programmierecke.radiodroid2.webdav.WebDavSettings;
import net.programmierecke.radiodroid2.webdav.WebDavSettingsStore;

import static net.programmierecke.radiodroid2.ActivityMain.FRAGMENT_FROM_BACKSTACK;
import static net.programmierecke.radiodroid2.service.PlayerService.PLAYER_SERVICE_TIMER_FINISHED;

public class FragmentSettings extends FragmentSettingsDatabase implements SharedPreferences.OnSharedPreferenceChangeListener, IApplicationSelected, PreferenceFragmentCompat.OnPreferenceStartScreenCallback {

    public static FragmentSettings openNewSettingsSubFragment(ActivityMain activity, String key) {
        FragmentSettings f = new FragmentSettings();
        Bundle args = new Bundle();
        args.putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, key);
        f.setArguments(args);
        FragmentTransaction fragmentTransaction = activity.getSupportFragmentManager().beginTransaction();
        fragmentTransaction.replace(R.id.containerView, f).addToBackStack(String.valueOf(FRAGMENT_FROM_BACKSTACK)).commit();
        return f;
    }

    /** 设置项从属层级：键 → 缩进级数（每级 16dp），显式依赖与运行期逻辑从属都列在这里 */
    private static final Map<String, Integer> SETTING_INDENT_LEVELS = buildSettingIndentLevels();

    private static Map<String, Integer> buildSettingIndentLevels() {
        Map<String, Integer> levels = new HashMap<>();
        // 本地数据库更新
        levels.put("incremental_update_note", 1);
        levels.put("auto_incremental_wifi_only", 1);
        // WebDAV 备份与恢复
        levels.put("webdav_backup", 1);
        levels.put("webdav_restore", 1);
        // 外观
        levels.put("network_indicator_pulse", 1);
        levels.put("station_notes_visible", 1);
        // 启动行为（两级）
        levels.put("auto_off_on_startup", 1);
        levels.put("auto_off_timeout", 2);
        // 交互
        levels.put("clear_icon_cache", 1);
        levels.put("icon_click_toggles_favorite", 1);
        levels.put("report_stats_summary", 1);
        // 播放
        levels.put("close_when_noisy", 1);
        levels.put("auto_resume_on_wired_headset_connection", 1);
        levels.put("close_on_bluetooth_disconnect", 1);
        levels.put("auto_resume_on_bluetooth_a2dp_connection", 1);
        // 歌词
        levels.put("lyrics_lrclib_base_url", 1);
        levels.put("lyrics_lrcapi_base_url", 1);
        levels.put("lyrics_netease_enabled", 1);
        levels.put("lyrics_auto_query_enabled", 1);
        // 闹钟与其他
        levels.put("shareapp_package", 1);
        levels.put("auto_check_wifi_only", 1);
        return levels;
    }

    @NonNull
    @Override
    protected androidx.recyclerview.widget.RecyclerView.Adapter onCreateAdapter(@NonNull PreferenceScreen preferenceScreen) {
        return new CardPreferenceGroupAdapter(preferenceScreen);
    }

    /**
     * 在默认偏好适配器绑定完成后套用「整组圆角卡片」分组样式：
     * 父项与其从属子项合并在同一张卡片内，分组边界用卡片底色、圆角和组间间隙表达。
     */
    private final class CardPreferenceGroupAdapter extends PreferenceGroupAdapter {
        CardPreferenceGroupAdapter(@NonNull PreferenceGroup preferenceGroup) {
            super(preferenceGroup);
        }

        @Override
        public void onBindViewHolder(@NonNull PreferenceViewHolder holder, int position) {
            super.onBindViewHolder(holder, position);
            Preference preference = getItem(position);
            if (preference != null) {
                bindPreferenceCard(holder.itemView, position, preference);
            }
        }

        private int indentLevelOf(@Nullable Preference preference) {
            String key = preference == null ? null : preference.getKey();
            Integer mappedLevel = key == null ? null : SETTING_INDENT_LEVELS.get(key);
            return mappedLevel == null ? 0 : mappedLevel;
        }

        /** 分类标题与搜索栏保持原生样式，不包进卡片；嵌套设置页入口作为单行卡片显示。 */
        private boolean isCardPreference(@Nullable Preference preference) {
            return preference != null
                    && !(preference instanceof PreferenceCategory)
                    && !(preference instanceof SearchPreference);
        }

        private boolean isCardItem(int position) {
            if (position < 0 || position >= getItemCount()) {
                return false;
            }
            return isCardPreference(getItem(position));
        }

        private boolean isChildInCard(int position) {
            if (position < 0 || position >= getItemCount()) {
                return false;
            }
            Preference preference = getItem(position);
            return isCardPreference(preference) && indentLevelOf(preference) > 0;
        }

        /**
         * 为每个设置行套用圆角卡片分段背景、缩进与左侧短横线标记。
         * 视图会被 RecyclerView 复用，因此原始背景、边距、内边距与标题颜色都在首次绑定时缓存。
         */
        private void bindPreferenceCard(View itemView, int position, Preference preference) {
            int level = indentLevelOf(preference);
            boolean cardItem = isCardPreference(preference);
            Context context = itemView.getContext();

            // 缓存原始背景（分类标题等非卡片行需要恢复）
            if (itemView.getTag(R.id.tag_preference_base_background_captured) == null) {
                itemView.setTag(R.id.tag_preference_base_background_captured, Boolean.TRUE);
                itemView.setTag(R.id.tag_preference_base_background, itemView.getBackground());
            }
            // 缓存原始边距
            ViewGroup.LayoutParams rawLp = itemView.getLayoutParams();
            ViewGroup.MarginLayoutParams marginLp = rawLp instanceof ViewGroup.MarginLayoutParams
                    ? (ViewGroup.MarginLayoutParams) rawLp : null;
            if (marginLp != null) {
                Integer baseLeft = (Integer) itemView.getTag(R.id.tag_preference_base_margin_left);
                Integer baseRight = (Integer) itemView.getTag(R.id.tag_preference_base_margin_right);
                Integer baseTop = (Integer) itemView.getTag(R.id.tag_preference_base_margin_top);
                Integer baseBottom = (Integer) itemView.getTag(R.id.tag_preference_base_margin_bottom);
                if (baseLeft == null || baseRight == null || baseTop == null || baseBottom == null) {
                    baseLeft = marginLp.leftMargin;
                    baseRight = marginLp.rightMargin;
                    baseTop = marginLp.topMargin;
                    baseBottom = marginLp.bottomMargin;
                    itemView.setTag(R.id.tag_preference_base_margin_left, baseLeft);
                    itemView.setTag(R.id.tag_preference_base_margin_right, baseRight);
                    itemView.setTag(R.id.tag_preference_base_margin_top, baseTop);
                    itemView.setTag(R.id.tag_preference_base_margin_bottom, baseBottom);
                }

                if (cardItem) {
                    // 紧凑卡片：左右各 4dp 留边，组与组之间仅 4dp 间隙，接近原列表密度
                    int cardSideMargin = getResources().getDimensionPixelSize(R.dimen.space_xs);
                    int cardGap = getResources().getDimensionPixelSize(R.dimen.space_xs);
                    boolean firstInGroup = level == 0 || !isCardItem(position - 1);
                    boolean lastInGroup = !isChildInCard(position + 1);
                    boolean nextIsCard = isCardItem(position + 1);
                    marginLp.leftMargin = baseLeft + cardSideMargin;
                    marginLp.rightMargin = baseRight + cardSideMargin;
                    marginLp.topMargin = baseTop + (firstInGroup ? cardGap : 0);
                    // 下一项仍是卡片时，由下一组顶部间距提供组间间隙，避免叠加成双倍空隙
                    marginLp.bottomMargin = baseBottom + (lastInGroup && !nextIsCard ? cardGap : 0);
                } else {
                    marginLp.leftMargin = baseLeft;
                    marginLp.rightMargin = baseRight;
                    marginLp.topMargin = baseTop;
                    marginLp.bottomMargin = baseBottom;
                }
                itemView.setLayoutParams(marginLp);
            }

            // 缓存原始内边距并套用层级缩进
            Integer baseStart = (Integer) itemView.getTag(R.id.tag_preference_base_padding_start);
            Integer baseEnd = (Integer) itemView.getTag(R.id.tag_preference_base_padding_end);
            if (baseStart == null || baseEnd == null) {
                baseStart = itemView.getPaddingStart();
                baseEnd = itemView.getPaddingEnd();
                itemView.setTag(R.id.tag_preference_base_padding_start, baseStart);
                itemView.setTag(R.id.tag_preference_base_padding_end, baseEnd);
            }
            int indentStep = getResources().getDimensionPixelSize(R.dimen.space_lg);
            itemView.setPaddingRelative(baseStart + indentStep * level, itemView.getPaddingTop(),
                    baseEnd, itemView.getPaddingBottom());

            if (cardItem) {
                boolean firstInGroup = level == 0 || !isCardItem(position - 1);
                boolean lastInGroup = !isChildInCard(position + 1);
                itemView.setBackground(createCardBackground(itemView, context, level,
                        firstInGroup, lastInGroup));
            } else {
                itemView.setBackground((Drawable) itemView.getTag(R.id.tag_preference_base_background));
            }
            itemView.setForeground(null);

            TextView title = itemView.findViewById(android.R.id.title);
            if (title != null) {
                ColorStateList originalColors = (ColorStateList) itemView.getTag(R.id.tag_preference_title_colors);
                if (originalColors == null) {
                    originalColors = title.getTextColors();
                    itemView.setTag(R.id.tag_preference_title_colors, originalColors);
                }
                if (level > 0 && !preference.isSelectable()) {
                    title.setTextColor(Utils.getThemeColor(context, R.attr.colorTextSecondary));
                } else {
                    title.setTextColor(originalColors);
                }
            }
        }

        /** 构建带圆角、外边框、组内分隔线和子项短横线标记的卡片分段背景。 */
        private Drawable createCardBackground(View itemView, Context context, int level,
                                              boolean firstInGroup, boolean lastInGroup) {
            float radius = getResources().getDimension(R.dimen.radius_card);
            int strokeWidth = Math.max(1, getResources().getDimensionPixelSize(R.dimen.divider_thickness));
            int surfaceColor = Utils.getThemeColor(context, R.attr.colorSurfaceCard);
            int borderColor = Utils.getThemeColor(context, R.attr.colorSeparator);
            int markerColor = (Utils.getThemeColor(context, R.attr.colorTextTertiary) & 0x00FFFFFF) | 0x99000000;
            boolean rtl = itemView.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;

            PreferenceCardDrawable content = new PreferenceCardDrawable(
                    surfaceColor, borderColor, radius, strokeWidth,
                    firstInGroup, lastInGroup, level > 0,
                    markerColor, itemView.getPaddingStart(),
                    getResources().getDimensionPixelSize(R.dimen.space_sm),
                    getResources().getDimensionPixelSize(R.dimen.space_sm),
                    rtl);

            float cornerRadius = radius;
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.RECTANGLE);
            mask.setColor(Color.WHITE);
            mask.setCornerRadii(new float[]{
                    firstInGroup ? cornerRadius : 0f, firstInGroup ? cornerRadius : 0f,
                    firstInGroup ? cornerRadius : 0f, firstInGroup ? cornerRadius : 0f,
                    lastInGroup ? cornerRadius : 0f, lastInGroup ? cornerRadius : 0f,
                    lastInGroup ? cornerRadius : 0f, lastInGroup ? cornerRadius : 0f
            });

            int rippleColor = Utils.getThemeColor(context, R.attr.colorRipple);
            return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
        }
    }

    /**
     * 设置项卡片分段背景：填充圆角底色并绘制外边框与组内顶部细分隔线；
     * 从属子项在缩进处额外绘制一条短横线作为层级标记（不再使用连续引导线）。
     */
    private static final class PreferenceCardDrawable extends Drawable {
        private final Paint fillPaint;
        private final Paint strokePaint;
        private final Paint markerPaint;
        private final float radius;
        private final float strokeWidth;
        private final boolean firstInGroup;
        private final boolean lastInGroup;
        private final boolean hasMarker;
        private final int paddingStartPx;
        private final int markerGapPx;
        private final int markerLengthPx;
        private final boolean rtl;
        private final Path fillPath = new Path();
        private final RectF rect = new RectF();
        private final RectF arcRect = new RectF();

        PreferenceCardDrawable(int fillColor, int borderColor, float radius, float strokeWidth,
                               boolean firstInGroup, boolean lastInGroup, boolean hasMarker,
                               int markerColor, int paddingStartPx, int markerGapPx,
                               int markerLengthPx, boolean rtl) {
            this.radius = radius;
            this.strokeWidth = strokeWidth;
            this.firstInGroup = firstInGroup;
            this.lastInGroup = lastInGroup;
            this.hasMarker = hasMarker;
            this.paddingStartPx = paddingStartPx;
            this.markerGapPx = markerGapPx;
            this.markerLengthPx = markerLengthPx;
            this.rtl = rtl;

            fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(fillColor);

            strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(strokeWidth);
            strokePaint.setColor(borderColor);

            markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            markerPaint.setStyle(Paint.Style.STROKE);
            markerPaint.setStrokeCap(Paint.Cap.ROUND);
            markerPaint.setStrokeWidth(strokeWidth);
            markerPaint.setColor(markerColor);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            float width = bounds.width();
            float height = bounds.height();
            if (width <= 0 || height <= 0) {
                return;
            }
            float r = Math.min(radius, Math.min(width, height) / 2f);
            float[] radii = {
                    firstInGroup ? r : 0f, firstInGroup ? r : 0f,
                    firstInGroup ? r : 0f, firstInGroup ? r : 0f,
                    lastInGroup ? r : 0f, lastInGroup ? r : 0f,
                    lastInGroup ? r : 0f, lastInGroup ? r : 0f
            };
            rect.set(bounds);
            fillPath.reset();
            fillPath.addRoundRect(rect, radii, Path.Direction.CW);
            canvas.drawPath(fillPath, fillPaint);

            float inset = strokeWidth / 2f;
            float left = bounds.left + inset;
            float top = bounds.top + inset;
            float right = bounds.right - inset;
            float bottom = bounds.bottom - inset;
            float arcRadius = Math.max(0f, r - inset);

            float sideTop = firstInGroup ? bounds.top + r : bounds.top;
            float sideBottom = lastInGroup ? bounds.bottom - r : bounds.bottom;
            canvas.drawLine(left, sideTop, left, sideBottom, strokePaint);
            canvas.drawLine(right, sideTop, right, sideBottom, strokePaint);

            if (firstInGroup) {
                canvas.drawLine(bounds.left + r, top, bounds.right - r, top, strokePaint);
                if (arcRadius > 0f) {
                    arcRect.set(left, top, left + 2f * arcRadius, top + 2f * arcRadius);
                    canvas.drawArc(arcRect, 180f, 90f, false, strokePaint);
                    arcRect.set(right - 2f * arcRadius, top, right, top + 2f * arcRadius);
                    canvas.drawArc(arcRect, 270f, 90f, false, strokePaint);
                }
            } else {
                // 组内后续行的顶部线条同时充当行间分隔线
                canvas.drawLine(bounds.left, top, bounds.right, top, strokePaint);
            }

            if (lastInGroup) {
                canvas.drawLine(bounds.left + r, bottom, bounds.right - r, bottom, strokePaint);
                if (arcRadius > 0f) {
                    arcRect.set(right - 2f * arcRadius, bottom - 2f * arcRadius, right, bottom);
                    canvas.drawArc(arcRect, 0f, 90f, false, strokePaint);
                    arcRect.set(left, bottom - 2f * arcRadius, left + 2f * arcRadius, bottom);
                    canvas.drawArc(arcRect, 90f, 90f, false, strokePaint);
                }
            }

            if (hasMarker) {
                float centerY = bounds.top + height / 2f;
                float markerStart;
                float markerEnd;
                if (rtl) {
                    markerStart = bounds.right - paddingStartPx + markerGapPx;
                    markerEnd = markerStart + markerLengthPx;
                } else {
                    markerEnd = bounds.left + paddingStartPx - markerGapPx;
                    markerStart = markerEnd - markerLengthPx;
                }
                canvas.drawLine(markerStart, centerY, markerEnd, centerY, markerPaint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            strokePaint.setAlpha(alpha);
            markerPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            strokePaint.setColorFilter(colorFilter);
            markerPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
    
    /**
     * 检查是否有正在进行的数据库更新，如果有则恢复显示进度对话框
     */
    private void checkAndRestoreUpdateDialog() {
        Log.d("FragmentSettings", "checkAndRestoreUpdateDialog called");
        
        // 检查是否有正在进行的更新
        boolean isUpdating = DatabaseUpdateManager.isUpdating(requireContext());
        Log.d("FragmentSettings", "DatabaseUpdateManager.isUpdating() returned: " + isUpdating);
        
        // 只有在真正有更新进行时才恢复显示对话框
        if (isUpdating) {
            Log.d("FragmentSettings", "Restoring dialog - isUpdating: " + isUpdating);
            // 如果有正在进行的更新，显示进度对话框
            try {
                // 先检查是否已有对话框实例
                if (updateDialog == null) {
                    Log.d("FragmentSettings", "Creating new DatabaseUpdateProgressDialog");
                    updateDialog = new DatabaseUpdateProgressDialog(requireContext());
                } else {
                    Log.d("FragmentSettings", "Reusing existing DatabaseUpdateProgressDialog, isShowing=" + updateDialog.isShowing());
                }
                
                // 如果对话框未显示或已隐藏，重新显示
                if (!updateDialog.isShowing()) {
                    Log.d("FragmentSettings", "Dialog is not showing, calling show()");
                    // 确保在主线程中显示对话框
                    if (isActivityUsable()) {
                        // 添加一个小延迟，确保UI准备好
                        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    // 再次检查所有条件，确保状态没有改变
                                    Log.d("FragmentSettings", "In delayed runnable: updateDialog.isShowing=" + (updateDialog != null ? updateDialog.isShowing() : "null"));
                                    
                                    // 只有在真正有更新进行时才显示对话框
                                    if (updateDialog != null && DatabaseUpdateManager.isUpdating(requireContext()) &&
                                        isActivityUsable()) {
                                        updateDialog.show();
                                        Log.d("FragmentSettings", "Dialog shown successfully");
                                    } else {
                                        Log.d("FragmentSettings", "Cannot show dialog: conditions not met - updateDialog=" + (updateDialog != null ? "not null" : "null") + 
                                                  ", isUpdating=" + DatabaseUpdateManager.isUpdating(requireContext()) + 
                                                  ", isAdded=" + isAdded() + 
                                                  ", activity=" + (getActivity() != null ? "not null" : "null"));
                                    }
                                } catch (Exception e) {
                                    Log.e("FragmentSettings", "Error showing dialog in delayed runnable", e);
                                }
                            }
                        }, 500); // 增加延迟到500毫秒，确保UI完全准备好
                    } else {
                        Log.d("FragmentSettings", "Cannot show dialog: fragment not added or activity not available - isAdded=" + isAdded() + 
                                  ", activity=" + (getActivity() != null ? "not null" : "null"));
                    }
                } else {
                    Log.d("FragmentSettings", "Dialog is already showing");
                }
            } catch (Exception e) {
                Log.e("FragmentSettings", "Error showing dialog", e);
            }
        } else {
            Log.d("FragmentSettings", "No database update in progress");
            // 如果没有更新在进行，清理对话框
            if (updateDialog != null) {
                if (updateDialog.isShowing()) {
                    updateDialog.dismiss();
                }
                updateDialog = null;
            }
        }
    }

    @Override
    public boolean onPreferenceStartScreen(PreferenceFragmentCompat preferenceFragmentCompat,
                                           PreferenceScreen preferenceScreen) {
        openNewSettingsSubFragment((ActivityMain) getActivity(), preferenceScreen.getKey());
        return true;
    }

    private void setupLyricsSourceMode() {
        Preference sourceModePref = findPreference("lyrics_source_mode");
        final Preference lrclibPref = findPreference("lyrics_lrclib_base_url");
        final Preference lrcapiPref = findPreference("lyrics_lrcapi_base_url");
        final Preference neteasePref = findPreference("lyrics_netease_enabled");
        final CheckBoxPreference autoQueryPref = findPreference("lyrics_auto_query_enabled");
        if (sourceModePref == null || lrclibPref == null || lrcapiPref == null || neteasePref == null) {
            return;
        }

        Preference.OnPreferenceChangeListener listener = (preference, newValue) -> {
            boolean external = LyricsRepository.LYRICS_SOURCE_MODE_EXTERNAL.equals(String.valueOf(newValue));
            // 外部歌词应用模式下，内置来源的实例地址与网易云开关不再生效，禁用以免用户误配
            lrclibPref.setEnabled(!external);
            lrcapiPref.setEnabled(!external);
            neteasePref.setEnabled(!external);
            // 自动查询依赖内置来源；外部模式下无法在后台静默查询，禁用并说明原因
            if (autoQueryPref != null) {
                autoQueryPref.setEnabled(!external);
                if (external) {
                    CharSequence externalSummary = getString(R.string.lyrics_auto_query_summary_external);
                    autoQueryPref.setSummaryOn(externalSummary);
                    autoQueryPref.setSummaryOff(externalSummary);
                } else {
                    autoQueryPref.setSummaryOn(getString(R.string.lyrics_auto_query_summary_on));
                    autoQueryPref.setSummaryOff(getString(R.string.lyrics_auto_query_summary_off));
                }
            }
            return true;
        };
        sourceModePref.setOnPreferenceChangeListener(listener);
        // 进入页面时按当前已保存的值同步一次禁用状态
        listener.onPreferenceChange(sourceModePref,
                getPreferenceManager().getSharedPreferences().getString(LyricsRepository.PREF_LYRICS_SOURCE_MODE, LyricsRepository.LYRICS_SOURCE_MODE_INTERNAL));
    }

    private boolean isToplevel() {
        return getPreferenceScreen() == null || getPreferenceScreen().getKey().equals("pref_toplevel");
    }

    private void refreshToplevelIcons() {
        findPreference("shareapp_package").setSummary(getAppDisplayName(getPreferenceManager().getSharedPreferences().getString("shareapp_package", "")));
        findPreference("pref_category_ui").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_monitor));
        findPreference("pref_category_startup").setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_flight_takeoff));
        findPreference("pref_category_interaction").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon.cmd_gesture_tap));
        findPreference("pref_category_player").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_play));
        findPreference("pref_category_lyrics").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_music));
        findPreference("pref_category_alarm").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon.cmd_clock_outline));
        findPreference("pref_category_connectivity").setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_import_export));
        findPreference("pref_category_recordings").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_record_rec));
        findPreference("pref_category_mpd").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_speaker_wireless));
        findPreference("pref_category_local_database_update").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_refresh));
        findPreference("pref_category_webdav_backup_restore").setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_cloud_upload));
        findPreference("pref_category_other").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_information_outline));
    }

    /**
     * 社区上报可见性：在开关下方显示本机已上报的播放点击次数与已投票电台数。
     */
    private void updateCommunityStatsSummary() {
        Preference statsPref = findPreference("report_stats_summary");
        Context context = getContext();
        if (statsPref == null || context == null) {
            return;
        }
        statsPref.setSummary(getString(R.string.settings_report_stats_summary,
                ClickReporter.getReportedClickCount(context),
                VoteReporter.getVotedCount(context)));
    }

    private void refreshToolbar() {
        ActivityMain activity = (ActivityMain) getActivity();
        final Toolbar myToolbar = activity.getToolbar(); //findViewById(R.id.my_awesome_toolbar);

        if (myToolbar == null || getPreferenceScreen() == null)
            return;

        myToolbar.setTitle(getPreferenceScreen().getTitle());

        if (Utils.bottomNavigationEnabled(activity)) {
            if (isToplevel()) {
                activity.getSupportActionBar().setDisplayHomeAsUpEnabled(false);
                activity.getSupportActionBar().setDisplayShowHomeEnabled(false);
                myToolbar.setNavigationOnClickListener(v -> activity.onBackPressed());
            } else {
                activity.getSupportActionBar().setDisplayHomeAsUpEnabled(true);
                activity.getSupportActionBar().setDisplayShowHomeEnabled(true);
                myToolbar.setNavigationOnClickListener(v -> activity.onBackPressed());
            }
        }
    }

    @SuppressLint("NewApi")
    @Override
    public void onCreatePreferences(Bundle bundle, String s) {
        setPreferencesFromResource(R.xml.preferences, s);

        // 投屏按钮同时用于 DLNA，play/free 两个 flavor 均可使用；工具栏开关无需按 flavor 隐藏。

        // 初始化文件选择器（使用OpenDocument替代GetContent，兼容Android 13+）
        filePickerLauncher = registerForActivityResult(
            new DocumentPicker.OpenDocumentAtLastExport(DocumentPicker.KEY_DATABASE),
            uri -> {
                if (uri != null) {
                    importDatabase(uri);
                }
            }
        );
        
        // 初始化导出文件选择器（使用CreateDocument，兼容Android 10+ Scoped Storage）
        exportFileLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK && result.getData() != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        exportDatabaseToUri(uri);
                    }
                }
            }
        );

        // 设置备份文件导出选择器（与数据库导出同款 CreateDocument 模式）
        exportSettingsLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK && result.getData() != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        exportSettingsToUri(uri);
                    }
                }
            }
        );

        // 设置备份文件导入选择器（OpenDocument，不做 MIME 过滤，与数据库导入一致）
        importSettingsLauncher = registerForActivityResult(
            new DocumentPicker.OpenDocumentAtLastExport(DocumentPicker.KEY_SETTINGS),
            uri -> {
                if (uri != null) {
                    importSettings(uri);
                }
            }
        );

        // 电台备注导出选择器（Issue #54）：独立文件，与设置备份同款 CreateDocument 模式
        exportNotesLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK && result.getData() != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        exportNotesToUri(uri);
                    }
                }
            }
        );

        // 电台备注导入选择器（OpenDocument，不做 MIME 过滤）
        importNotesLauncher = registerForActivityResult(
            new DocumentPicker.OpenDocumentAtLastExport(DocumentPicker.KEY_NOTES),
            uri -> {
                if (uri != null) {
                    importNotesFromUri(uri);
                }
            }
        );

        // 收藏电台导出选择器：独立 M3U 文件，与收藏页导出共用同一格式
        exportFavouritesLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == android.app.Activity.RESULT_OK && result.getData() != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        exportFavouritesToUri(uri);
                    }
                }
            }
        );

        // 收藏电台导入选择器：不做 MIME 过滤，由解析阶段校验文件
        importFavouritesLauncher = registerForActivityResult(
            new DocumentPicker.OpenDocumentAtLastExport(DocumentPicker.KEY_FAVOURITES),
            uri -> {
                if (uri != null) {
                    prepareFavouritesImportFromUri(uri);
                }
            }
        );

        bluetoothPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    updateBluetoothPermissionState();
                    if (!granted) {
                        SharedPreferences.Editor editor = getPreferenceManager().getSharedPreferences().edit();
                        editor.putBoolean("pause_on_bluetooth_disconnect", false);
                        editor.putBoolean("close_on_bluetooth_disconnect", false);
                        editor.putBoolean("auto_resume_on_bluetooth_a2dp_connection", false);
                        editor.apply();
                    }
                }
        );

        // Android 13+ 通知权限：下载更新前申请，确保下载进度与完成通知可见（Issue #55）
        notificationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    UpdateInfo info = pendingUpdateInfo;
                    pendingUpdateInfo = null;
                    if (info != null) {
                        startUpdateDownload(info);
                    }
                }
        );

        // 旧版存储权限（API 26~32）：数据库/设置/备注/收藏的文件导入导出统一走这里续跑
        storagePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    Runnable pending = pendingStorageAction;
                    pendingStorageAction = null;
                    if (granted && pending != null) {
                        pending.run();
                    } else if (!granted) {
                        Toast.makeText(requireContext(), R.string.error_permission_denied, Toast.LENGTH_SHORT).show();
                    }
                }
        );

        // 备用导入方案（小米等忽略 EXTRA_INITIAL_URI 的厂商）：选择备份文件夹后
        // 持久化授权并续跑挂起的导入类型；取消则回退系统文件选择器
        importTreePickerLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocumentTree(),
                uri -> {
                    Runnable saf = pendingImportSafAction;
                    String extension = pendingImportExtension;
                    String fileNameHint = pendingImportFileNameHint;
                    ImportUriConsumer consumer = pendingImportConsumer;
                    clearPendingImportState();
                    if (uri == null || extension == null || consumer == null) {
                        // 用户取消选文件夹：回退系统文件选择器
                        if (saf != null) {
                            saf.run();
                        }
                        return;
                    }
                    Context appContext = requireContext().getApplicationContext();
                    DocumentPicker.rememberImportTree(appContext, uri);
                    java.util.List<DocumentPicker.BackupDocument> files =
                            DocumentPicker.listTreeBackups(appContext, uri, extension, fileNameHint);
                    if (files.isEmpty()) {
                        Toast.makeText(requireContext(), R.string.import_backup_folder_empty, Toast.LENGTH_LONG).show();
                        if (saf != null) {
                            saf.run();
                        }
                        return;
                    }
                    showTreeImportListDialog(extension, fileNameHint, consumer, files, saf);
                }
        );


        refreshToolbar();
        if (s == null) {
            refreshToplevelIcons();
            SearchPreference searchPreference = (SearchPreference) findPreference("searchPreference");
            SearchConfiguration config = searchPreference.getSearchConfiguration();
            config.setActivity((AppCompatActivity) getActivity());
            config.index(R.xml.preferences);
        } else if (s.equals("pref_category_player")) {
            Preference equalizerPref = findPreference("equalizer");
            if (equalizerPref == null) return;

            equalizerPref.setEnabled(true);
            equalizerPref.setSummary(R.string.equalizer_use_builtin);
            equalizerPref.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    Intent intent = new Intent(getContext(), net.programmierecke.radiodroid2.ui.EqualizerActivity.class);
                    startActivity(intent);
                    return true;
                }
            });


            setupBluetoothPermissionPreference();

            // 初始化睡眠定时器摘要文本
            Preference sleepTimerPref = findPreference("sleep_timer");
            if (sleepTimerPref != null) {
                long currenTimerSeconds = PlayerServiceUtil.getTimerSeconds();
                if (currenTimerSeconds > 0) {
                    int minutes = (int) (currenTimerSeconds < 60 ? 1 : currenTimerSeconds / 60);
                    sleepTimerPref.setSummary(getString(R.string.settings_sleep_timer_desc).replace("%1$s", String.valueOf(minutes)));
                } else {
                    sleepTimerPref.setSummary(getString(R.string.settings_sleep_timer_desc_not_set));
                }
            }

            findPreference("sleep_timer").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    showSleepTimerDialog();
                    return true;
                }
            });

            // 音频卸载为实验性功能：仅在设备支持时允许开启并展示副作用说明，否则显示为禁用状态
            SwitchPreferenceCompat offloadPref = findPreference("settings_audio_offload");
            final boolean offloadSupported = OffloadSupportDetector.isSupported(getContext());
            if (offloadPref != null) {
                offloadPref.setEnabled(offloadSupported);
                offloadPref.setSummary(offloadSupported
                        ? R.string.settings_audio_offload_summary_supported
                        : R.string.settings_audio_offload_summary_unsupported);
            }

            // 响度均衡需要在解码链内挂 AudioProcessor，而音频卸载会把 PCM 直通硬件、处理器
            // 根本不会执行，两者互斥：开启响度均衡时自动关闭并禁用卸载开关
            SwitchPreferenceCompat loudnessPref = findPreference("settings_loudness_leveling");
            if (loudnessPref != null) {
                applyLoudnessOffloadExclusion(loudnessPref, offloadPref, offloadSupported, loudnessPref.isChecked());
                loudnessPref.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                    @Override
                    public boolean onPreferenceChange(Preference preference, Object newValue) {
                        applyLoudnessOffloadExclusion(loudnessPref, offloadPref, offloadSupported,
                                Boolean.TRUE.equals(newValue));
                        return true;
                    }
                });
            }
        } else if (s.equals("pref_category_lyrics")) {
            setupLyricsSourceMode();
        } else if (s.equals("pref_category_interaction")) {
            Preference clearIconCachePref = findPreference("clear_icon_cache");
            if (clearIconCachePref != null) {
                clearIconCachePref.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                    @Override
                    public boolean onPreferenceClick(Preference preference) {
                        int count = net.programmierecke.radiodroid2.service.PlayerServiceUtil.clearAllIconCache();
                        android.widget.Toast.makeText(getContext(),
                                getString(R.string.icon_cache_cleared),
                                android.widget.Toast.LENGTH_SHORT).show();
                        return true;
                    }
                });
            }


        } else if (s.equals("pref_category_connectivity")) {
            //final ListPreference servers = (ListPreference) findPreference("radiobrowser_server");
            //updateDnsList(servers);

            findPreference("settings_proxy").setOnPreferenceClickListener(new OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    ProxySettingsDialog proxySettingsDialog = new ProxySettingsDialog();
                    proxySettingsDialog.setCancelable(true);
                    proxySettingsDialog.show(getParentFragmentManager(), "");
                    return false;
                }
            });

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN) {
                findPreference("settings_retry_timeout").setVisible(false);
                findPreference("settings_retry_delay").setVisible(false);
            }
        } else if (s.equals("pref_category_webdav_backup_restore")) {
            setupWebDavPreferences();
        } else if (s.equals("pref_category_mpd")) {
            findPreference("mpd_servers_viewer").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
                    Utils.showPlayDevicesDialog(radioDroidApp, requireActivity().getSupportFragmentManager(), null);
                    return false;
                }
            });
        } else if (s.equals("pref_category_local_database_update")) {
            // 不在这里调用updateDatabaseStatusOnLoad()，而是在onResume中调用
            // updateDatabaseStatusOnLoad();
            
            findPreference("update_local_database").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    startDatabaseUpdate();
                    return false;
                }
            });

            // 增量更新入口（lastchange 端点，轻量）
            findPreference("incremental_update").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    startIncrementalUpdate();
                    return false;
                }
            });

            findPreference("check_network_connection").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    // First check if there are saved results
                    NetworkCheckResults savedResultsData = loadNetworkCheckResults();
                    
                    if (savedResultsData != null) {
                        // There are saved results, ask user if they want to view them or run a new test
                        androidx.appcompat.app.AlertDialog.Builder choiceBuilder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
                        choiceBuilder.setTitle(R.string.network_check_title);
                        
                        // Calculate when the test was performed
                        String timeString = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                            .format(new java.util.Date(savedResultsData.timestamp));
                        
                        choiceBuilder.setMessage(getString(R.string.network_check_saved_results, timeString));
                        
                        choiceBuilder.setPositiveButton(R.string.network_check_view_saved, (dialog, which) -> {
                            showNetworkConnectionResults(savedResultsData.results, savedResultsData.timestamp);
                        });
                        
                        choiceBuilder.setNegativeButton(R.string.network_check_new_test, (dialog, which) -> {
                            performNewNetworkTest();
                        });
                        
                        choiceBuilder.setNeutralButton(R.string.network_check_cancel, null);
                        choiceBuilder.show();
                    } else {
                        // No saved results, perform a new test directly
                        performNewNetworkTest();
                    }
                    
                    return false;
                }
            });
            
            // 导出数据库按钮处理程序
            findPreference("export_database").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    // 显示确认对话框
                    androidx.appcompat.app.AlertDialog.Builder confirmBuilder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
                    confirmBuilder.setTitle(getString(R.string.export_database_title));
                    confirmBuilder.setMessage(getString(R.string.export_database_message));
                    
                    confirmBuilder.setPositiveButton(getString(R.string.export_database_button), (dialog, which) -> {
                        exportDatabase();
                    });
                    
                    confirmBuilder.setNegativeButton(getString(android.R.string.cancel), null);
                    confirmBuilder.show();
                    
                    return false;
                }
            });
            
            // 导入数据库按钮处理程序
            findPreference("import_database").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    // 显示确认对话框
                    androidx.appcompat.app.AlertDialog.Builder confirmBuilder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
                    confirmBuilder.setTitle(getString(R.string.import_database_title));
                    confirmBuilder.setMessage(getString(R.string.import_database_message));
                    
                    confirmBuilder.setPositiveButton(getString(R.string.import_database_button), (dialog, which) -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                            // 原生设备：SAF 选择器带初始目录定位，行为不变；
                            // 小米等厂商：选一次备份文件夹后应用内直接列文件导入
                            importFromTreeOrPicker("db",
                                    uri -> importDatabase(uri),
                                    () -> filePickerLauncher.launch(new String[]{"*/*"}));
                        } else {
                            // API 16-18 使用自定义文件对话框，需先申请存储权限
                            withStoragePermission(FragmentSettings.this::showDatabaseOpenFileDialog);
                        }
                    });
                    
                    confirmBuilder.setNegativeButton(getString(android.R.string.cancel), null);
                    confirmBuilder.show();
                    
                    return false;
                }
            });
        } else if (s.equals("pref_category_alarm")) {
            Preference shareappPref = findPreference("shareapp_package");
            if (shareappPref != null) {
                shareappPref.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                    @Override
                    public boolean onPreferenceClick(Preference preference) {
                        ApplicationSelectorDialog newFragment = new ApplicationSelectorDialog();
                        newFragment.setCallback(FragmentSettings.this);
                        newFragment.show(getActivity().getSupportFragmentManager(), "appPicker");
                        return true;
                    }
                });
            }
        } else if (s.equals("pref_category_other")) {
            Preference versionPref = findPreference("settings_version");
            if (versionPref != null) {
                // 只读信息行：显示当前安装的版本与变体（如 1.13 Free / 1.13 Play），Issue #56
                versionPref.setSummary(RadioDroidApp.getVersionLabel());
            }

            findPreference("show_statistics").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    ((ActivityMain) getActivity()).getToolbar().setTitle(R.string.settings_statistics);
                    FragmentServerInfo f = new FragmentServerInfo();
                    FragmentTransaction fragmentTransaction = getParentFragmentManager().beginTransaction();
                    fragmentTransaction.replace(R.id.containerView, f).addToBackStack(String.valueOf(FRAGMENT_FROM_BACKSTACK)).commit();
                    return false;
                }
            });

            // 电台收听统计：独立列表页，只列听过的电台并按累计时长从多到少排序（Issue #58）
            findPreference("listen_stats").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    startActivity(new Intent(getActivity(), ActivityListenStats.class));
                    return false;
                }
            });

            findPreference("show_about").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    ((ActivityMain) getActivity()).getToolbar().setTitle(R.string.settings_about);
                    FragmentAbout f = new FragmentAbout();
                    FragmentTransaction fragmentTransaction = getParentFragmentManager().beginTransaction();
                    fragmentTransaction.replace(R.id.containerView, f).addToBackStack(String.valueOf(FRAGMENT_FROM_BACKSTACK)).commit();
                    return false;
                }
            });

            findPreference("check_app_update").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    checkForAppUpdate();
                    return true;
                }
            });

            // 2027 年起 Android 开发者验证将拦截未注册应用的侧载安装/更新，
            // 提供应用内说明入口，引导用户完成一次性预授权设置
            findPreference("install_policy_info").setOnPreferenceClickListener(preference -> {
                showInstallPolicyDialog();
                return true;
            });
        }

        Preference batPref = getPreferenceScreen().findPreference(getString(R.string.key_ignore_battery_optimization));
        if (batPref != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                updateBatteryPrefDescription(batPref);
                batPref.setOnPreferenceClickListener(preference -> {
                    Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                    startActivity(intent);
                    updateBatteryPrefDescription(batPref);
                    return true;
                });
            } else {
                batPref.getParent().removePreference(batPref);
            }
        }

        // 紧凑模式选中时禁用「电台备注」开关（Issue #54）：紧凑/网格模式始终不显示备注行，
        // 开关仅对标准模式生效，保持禁用态避免用户误以为设置无效
        updateNotesVisibleEnabled();
    }

    /**
     * 依据「紧凑模式」当前值同步「电台备注」开关的可用状态：
     * 紧凑模式开启 → 灰色禁用；关闭 → 恢复可点。进页面与实时变更两个时机都调用。
     */
    private void updateNotesVisibleEnabled() {
        androidx.preference.Preference notesPref = findPreference("station_notes_visible");
        if (notesPref == null) {
            return;
        }
        boolean compact = getPreferenceManager().getSharedPreferences().getBoolean("compact_style", false);
        notesPref.setEnabled(!compact);
    }

    private void checkForAppUpdate() {
        // 后台线程不能直接调用 requireContext()/requireActivity()：Fragment 可能在检查期间 detach
        final android.content.Context appContext = requireContext().getApplicationContext();
        final androidx.fragment.app.FragmentActivity activity = requireActivity();
        new Thread(() -> {
            final UpdateInfo info = UpdateChecker.check(appContext);
            activity.runOnUiThread(() -> {
                if (!isAdded()) {
                    return;
                }
                if (info == null) {
                    showUpdateDialog(getString(R.string.update_check_failed), null, null);
                } else if (!info.hasUpdate) {
                    showUpdateDialog(getString(R.string.update_check_no_update, BuildConfig.VERSION_NAME), null, null);
                } else {
                    showUpdateDialog(getString(R.string.update_found_title, info.latestVersion), buildUpdateMessage(info), info);
                }
            });
        }, "CheckForUpdate").start();
    }

    private String buildUpdateMessage(UpdateInfo info) {
        // 不在应用内展示 Release 正文：项目只维护中文更新说明，直接显示会让其他语言用户看到中文。
        // 完整说明通过「查看更新详情」按钮打开 GitHub Release 页面查看。
        return getString(R.string.update_found_message, info.latestVersion, formatFileSize(info.apkSize));
    }

    private String formatFileSize(long bytes) {
        if (bytes <= 0) {
            return "—";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void showUpdateDialog(String title, String message, UpdateInfo info) {
        androidx.appcompat.app.AlertDialog.Builder builder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
        builder.setTitle(title);
        if (message != null) {
            builder.setMessage(message);
        }
        if (info != null) {
            builder.setPositiveButton(R.string.update_download, (dialog, which) -> requestUpdateDownload(info));
            if (info.releaseUrl != null && !info.releaseUrl.isEmpty()) {
                builder.setNeutralButton(R.string.update_view_details,
                        (dialog, which) -> openReleasePage(info.releaseUrl));
            }
        }
        builder.setNegativeButton(android.R.string.cancel, null);
        builder.show();
    }

    private void openReleasePage(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), R.string.update_open_details_failed, Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 先确保通知权限（Android 13+）再开始下载，否则下载过程与完成提示对用户完全不可见（Issue #55）。
     */
    private void requestUpdateDownload(UpdateInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingUpdateInfo = info;
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        startUpdateDownload(info);
    }

    /**
     * Android 10+ 通过 MediaStore 写入系统「下载」目录，不需要存储权限；
     * Android 9 及以下写公共下载目录时才需要旧版存储权限。
     */
    private void startUpdateDownload(UpdateInfo info) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            withStoragePermission(() -> doStartUpdateDownload(info));
        } else {
            doStartUpdateDownload(info);
        }
    }

    private void doStartUpdateDownload(UpdateInfo info) {
        if (!isAdded() || info == null) {
            return;
        }
        UpdateDownloader.startDownload(requireContext(), info);
    }

    /**
     * 下载完成后提示用户到系统「下载」目录手动完成安装（应用不再申请安装未知应用权限）。
     */
    private void showUpdateDownloadedDialog(final String savedLocation) {
        if (!isAdded() || !isResumed()) {
            return;
        }
        new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.update_download_complete_title)
                // 追加 2027 年起「未验证开发者」拦截的处理提示，避免用户把拦截误判为下载损坏
                .setMessage(getString(R.string.update_download_complete_message, savedLocation)
                        + "\n\n" + getString(R.string.update_download_complete_hint))
                .setPositiveButton(R.string.update_install_now, (dialog, which) -> UpdateDownloader.openDownloadsFolder(requireContext()))
                .setNegativeButton(R.string.update_install_later, null)
                .show();
    }

    /**
     * 2027 年起 Android 开发者验证政策说明：
     * 本应用未在 Google 注册，认证设备上的侧载安装/更新可能被拦截；
     * 引导用户完成一次性预授权（高级流程），并提供 adb/Shizuku 备选路径。
     */
    private void showInstallPolicyDialog() {
        int themeResId = Utils.getAlertDialogThemeResId(requireContext());
        Dialog dialog = new Dialog(requireContext(), themeResId);
        View dialogView = View.inflate(dialog.getContext(), R.layout.dialog_install_policy, null);
        dialog.setContentView(dialogView);

        View.OnClickListener dismissListener = v -> dialog.dismiss();
        dialogView.findViewById(R.id.buttonInstallPolicyGuide).setOnClickListener(v -> {
            dialog.dismiss();
            openReleasePage("https://github.com/xueshi86/RadioDroid#install-notes-android-developer-verification-2027");
        });
        dialogView.findViewById(R.id.buttonInstallPolicyOk).setOnClickListener(dismissListener);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
        dialog.show();
        fitInstallPolicyDialog(dialog, dialogView);
    }

    /**
     * 安装政策对话框自适应尺寸：按钮在可用宽度不足时由横排改为竖排；
     * 正文按内容高度显示，超出屏幕可用高度时在独立区域滚动，避免长翻译/大字号下被裁切。
     */
    private void fitInstallPolicyDialog(Dialog dialog, View dialogView) {
        ScrollView scrollView = dialogView.findViewById(R.id.scrollInstallPolicyMessage);
        TextView messageView = dialogView.findViewById(R.id.textInstallPolicyMessage);
        LinearLayout actionsView = dialogView.findViewById(R.id.layoutInstallPolicyActions);
        MaterialButton guideButton = dialogView.findViewById(R.id.buttonInstallPolicyGuide);
        MaterialButton okButton = dialogView.findViewById(R.id.buttonInstallPolicyOk);
        int padLg = getResources().getDimensionPixelSize(R.dimen.space_lg);
        int padXl = getResources().getDimensionPixelSize(R.dimen.space_xl);
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int maxDialogWidth = Math.min(screenWidth, getResources().getDimensionPixelSize(R.dimen.dialog_max_width));
        int dialogWidth = Math.max(1, maxDialogWidth);

        // 先给出初始窗口宽度并收起正文高度，避免首帧以超高内容展示被裁切
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        scrollView.getLayoutParams().height = 0;

        dialogView.post(() -> {
            if (!dialog.isShowing()) {
                return;
            }
            WindowInsetsCompat insetsCompat = ViewCompat.getRootWindowInsets(dialogView);
            int insetTop = 0;
            int insetBottom = 0;
            int insetLeft = 0;
            int insetRight = 0;
            if (insetsCompat != null) {
                Insets bars = insetsCompat.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                insetTop = bars.top;
                insetBottom = bars.bottom;
                insetLeft = bars.left;
                insetRight = bars.right;
            }
            dialogView.setPadding(padLg + insetLeft, padLg + insetTop,
                    padLg + insetRight, padLg + insetBottom);

            int contentWidth = Math.max(1, dialogWidth - (padLg + insetLeft) - (padLg + insetRight) - 2 * padXl);
            configureInstallPolicyActions(actionsView, guideButton, okButton, contentWidth);
            messageView.measure(
                    View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int desiredMessageHeight = messageView.getMeasuredHeight();

            // 正文高度置 0 时测量其余固定区域（标题、按钮栏）的总高度
            ViewGroup.LayoutParams scrollParams = scrollView.getLayoutParams();
            scrollParams.height = 0;
            scrollView.setLayoutParams(scrollParams);
            dialogView.measure(
                    View.MeasureSpec.makeMeasureSpec(dialogWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int fixedHeight = dialogView.getMeasuredHeight();
            int maxTotalHeight = getResources().getDisplayMetrics().heightPixels - insetTop - insetBottom;
            int maxScrollHeight = Math.max(1, maxTotalHeight - fixedHeight);
            scrollParams.height = Math.min(desiredMessageHeight, maxScrollHeight);
            scrollView.setLayoutParams(scrollParams);

            Window currentWindow = dialog.getWindow();
            if (currentWindow != null) {
                currentWindow.setLayout(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            dialogView.requestLayout();
        });
    }

    /**
     * 按钮栏自适应：两个按钮并排宽度超出可用宽度时改为上下排列并撑满，
     * 让长翻译或大字号下按钮文案完整显示而不被截断。
     */
    private void configureInstallPolicyActions(LinearLayout actionsView, MaterialButton guideButton,
                                               MaterialButton okButton, int availableWidth) {
        int gap = getResources().getDimensionPixelSize(R.dimen.space_sm);
        int unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        guideButton.measure(unspecified, unspecified);
        okButton.measure(unspecified, unspecified);
        boolean stack = guideButton.getMeasuredWidth() + okButton.getMeasuredWidth() + gap > availableWidth;

        LinearLayout.LayoutParams guideParams;
        LinearLayout.LayoutParams okParams;
        if (stack) {
            actionsView.setOrientation(LinearLayout.VERTICAL);
            guideParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            guideParams.bottomMargin = gap;
            okParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        } else {
            actionsView.setOrientation(LinearLayout.HORIZONTAL);
            guideParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            guideParams.setMarginEnd(gap);
            okParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        guideButton.setGravity(Gravity.CENTER);
        okButton.setGravity(Gravity.CENTER);
        guideButton.setLayoutParams(guideParams);
        okButton.setLayoutParams(okParams);
    }

    // Method to show network connection results
    private void showNetworkConnectionResults(Map<String, Long> results, long timestamp) {
        // Create a custom view for the results
        ScrollView scrollView = new ScrollView(requireContext());
        LinearLayout linearLayout = new LinearLayout(requireContext());
        linearLayout.setOrientation(LinearLayout.VERTICAL);
        // 内边距统一取自设计令牌（UI 美化），不再使用裸 px
        int padXl = getResources().getDimensionPixelSize(R.dimen.space_xl);
        int padLg = getResources().getDimensionPixelSize(R.dimen.space_lg);
        int padMd = getResources().getDimensionPixelSize(R.dimen.space_md);
        int padSm = getResources().getDimensionPixelSize(R.dimen.space_sm);
        int padXs = getResources().getDimensionPixelSize(R.dimen.space_xs);
        linearLayout.setPadding(padXl, padSm, padXl, padSm);

        // 颜色统一从主题派生（UI 美化），随亮暗主题与配色方案联动
        int textColor = Utils.getThemeColor(requireContext(), R.attr.colorTextPrimary);
        int grayColor = Utils.getThemeColor(requireContext(), R.attr.colorTextSecondary);
        int successColor = statusColor(STATUS_OK);
        int errorColor = statusColor(STATUS_ERROR);

        // Title
        TextView titleView = new TextView(requireContext());
        titleView.setText(R.string.network_check_results_title);
        titleView.setTextSize(20);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setPadding(0, 0, 0, padMd);
        titleView.setTextColor(textColor);
        linearLayout.addView(titleView);
        
        // Test time
        TextView timeView = new TextView(requireContext());
        if (timestamp > 0) {
            String timeString = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                .format(new java.util.Date(timestamp));
            timeView.setText(getString(R.string.network_check_time, timeString));
        } else {
            timeView.setText(getString(R.string.network_check_time, new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                .format(new java.util.Date())));
        }
        timeView.setTextSize(14);
        timeView.setPadding(0, 0, 0, padSm);
        timeView.setTextColor(grayColor);
        linearLayout.addView(timeView);
        
        // 动态显示DNS返回的服务器的测试结果
        Map<String, Map<String, Long>> serverResults = new HashMap<>();
        
        // 按服务器分组结果
        for (Map.Entry<String, Long> entry : results.entrySet()) {
            String[] parts = entry.getKey().split("_");
            if (parts.length == 2) {
                String server = parts[0];
                String protocol = parts[1];
                
                if (!serverResults.containsKey(server)) {
                    serverResults.put(server, new HashMap<>());
                }
                serverResults.get(server).put(protocol, entry.getValue());
            }
        }
        
        // 显示每个服务器的结果
        int serverIndex = 1;
        for (Map.Entry<String, Map<String, Long>> serverEntry : serverResults.entrySet()) {
            String server = serverEntry.getKey();
            Map<String, Long> protocolResults = serverEntry.getValue();
            
            // Server title
            TextView serverTitle = new TextView(requireContext());
            serverTitle.setText(String.format(requireContext().getString(R.string.network_check_server_label), serverIndex) + ": " + server);
            serverTitle.setTextSize(16);
            serverTitle.setTypeface(null, Typeface.BOLD);
            serverTitle.setPadding(0, padLg, 0, padSm);
            serverTitle.setTextColor(textColor);
            linearLayout.addView(serverTitle);
            
            // HTTP result
            long httpTime = protocolResults.getOrDefault("HTTP", Long.MAX_VALUE);
            TextView httpView = new TextView(requireContext());
            httpView.setText("HTTP: " + (httpTime == Long.MAX_VALUE ? requireContext().getString(R.string.network_check_connection_failed) : httpTime + " ms"));
            httpView.setTextSize(14);
            httpView.setPadding(padMd, padXs, 0, padXs);
            httpView.setTextColor(httpTime == Long.MAX_VALUE ? errorColor : textColor);
            linearLayout.addView(httpView);
            
            // HTTPS result
            long httpsTime = protocolResults.getOrDefault("HTTPS", Long.MAX_VALUE);
            TextView httpsView = new TextView(requireContext());
            httpsView.setText("HTTPS: " + (httpsTime == Long.MAX_VALUE ? requireContext().getString(R.string.network_check_connection_failed) : httpsTime + " ms"));
            httpsView.setTextSize(14);
            httpsView.setPadding(padMd, padXs, 0, padXs);
            httpsView.setTextColor(httpsTime == Long.MAX_VALUE ? errorColor : textColor);
            linearLayout.addView(httpsView);
            
            serverIndex++;
        }
        
        // 如果没有服务器结果，显示提示
        if (serverResults.isEmpty()) {
            TextView noResultsView = new TextView(requireContext());
            noResultsView.setText(requireContext().getString(R.string.network_check_no_available));
            noResultsView.setTextSize(14);
            noResultsView.setPadding(padMd, padXs, 0, padXs);
            noResultsView.setTextColor(errorColor);
            linearLayout.addView(noResultsView);
        }
        
        // Fastest connection
        TextView fastestTitle = new TextView(requireContext());
        fastestTitle.setText(requireContext().getString(R.string.network_check_fastest_label) + ":");
        fastestTitle.setTextSize(16);
        fastestTitle.setTypeface(null, Typeface.BOLD);
        fastestTitle.setPadding(0, padLg, 0, padSm);
        fastestTitle.setTextColor(textColor);
        linearLayout.addView(fastestTitle);
        
        // Find the fastest connection
        long minTime = Long.MAX_VALUE;
        String fastestConnection = requireContext().getString(R.string.network_check_no_connection);
        
        for (Map.Entry<String, Long> entry : results.entrySet()) {
            if (entry.getValue() < minTime) {
                minTime = entry.getValue();
                String[] parts = entry.getKey().split("_");
                if (parts.length >= 2) {
                    fastestConnection = parts[0] + " (" + parts[1] + ")";
                } else {
                    fastestConnection = entry.getKey();
                }
            }
        }
        
        TextView fastestResult = new TextView(requireContext());
        fastestResult.setText(fastestConnection + " - " + (minTime == Long.MAX_VALUE ? requireContext().getString(R.string.network_check_no_available) : minTime + " ms"));
        fastestResult.setTextSize(14);
        fastestResult.setPadding(padMd, padXs, 0, padXs);
        fastestResult.setTextColor(minTime == Long.MAX_VALUE ? errorColor : successColor);
        linearLayout.addView(fastestResult);
        
        scrollView.addView(linearLayout);

        
        // Create and show the dialog
        androidx.appcompat.app.AlertDialog.Builder resultsBuilder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
        resultsBuilder.setView(scrollView);
        resultsBuilder.setPositiveButton(requireContext().getString(R.string.action_ok), null);
        resultsBuilder.show();
    }
    
    private void startDatabaseUpdate() {
        // startUpdate 返回 false 表示已有更新在运行（已提示用户），此时不要再弹出进度对话框
        if (!DatabaseUpdateManager.startUpdate(requireContext())) {
            return;
        }
        if (updateDialog != null && updateDialog.isShowing()) {
            // 对话框已在显示
        } else if (isActivityUsable()) {
            updateDialog = new DatabaseUpdateProgressDialog(requireContext());
            updateDialog.show();
        }
    }

    /**
     * 手动触发增量更新（lastchange 端点）。若无水位则提示先执行全量更新。
     * 水位检查含同步 Room 查询，须在后台线程执行，避免主线程禁令崩溃。
     * context 统一在 UI 线程捕获：Fragment.requireContext() 只允许主线程调用，
     * 后台线程触发时会抛 IllegalStateException 导致未捕获异常。
     */
    private void startIncrementalUpdate() {
        final RadioStationRepository repository = RadioStationRepository.getInstance(requireContext());
        final android.content.Context appContext = requireContext().getApplicationContext();
        new Thread(() -> {
            // 网络预检：离线时 WorkManager 因 CONNECTED 约束只会无限期排队，
            // 进度框将永远停在"准备中"且无任何提示，故此处提前拦截并明确报错
            if (!isNetworkAvailableForUpdate(appContext)) {
                if (getActivity() == null) {
                    return;
                }
                getActivity().runOnUiThread(() -> {
                    if (!isAdded()) {
                        return;
                    }
                    androidx.appcompat.app.AlertDialog.Builder builder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
                    builder.setTitle(R.string.settings_incremental_update);
                    builder.setMessage(R.string.error_network_unavailable);
                    builder.setPositiveButton(android.R.string.ok, null);
                    builder.show();
                });
                return;
            }
            boolean hasWatermark = false;
            try {
                hasWatermark = repository.hasIncrementalWatermark(appContext);
            } catch (Exception e) {
                android.util.Log.w("FragmentSettings", "hasIncrementalWatermark failed: " + e.getMessage());
            }
            final boolean canIncremental = hasWatermark;
            if (getActivity() == null) {
                return;
            }
            getActivity().runOnUiThread(() -> {
                if (!isAdded()) {
                    return;
                }
                if (!canIncremental) {
                    androidx.appcompat.app.AlertDialog.Builder builder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
                    builder.setTitle(R.string.settings_incremental_update);
                    builder.setMessage(R.string.error_inc_update_need_full);
                    builder.setPositiveButton(android.R.string.ok, null);
                    builder.show();
                    return;
                }
                DatabaseUpdateManager.startIncrementalUpdate(requireContext());
                if (updateDialog != null && updateDialog.isShowing()) {
                    // 对话框已在显示
                } else if (isActivityUsable()) {
                    updateDialog = new DatabaseUpdateProgressDialog(requireContext());
                    updateDialog.show();
                }
            });
        }, "ManualIncrementalUpdate").start();
    }

    /**
     * 增量更新前的网络可用性预检（后台线程调用）。
     * 与 WorkManager 的 CONNECTED 约束语义保持一致：有任一可用网络即认为可用。
     */
    private boolean isNetworkAvailableForUpdate(android.content.Context ctx) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            // getActiveNetworkInfo/isConnected 已过时；活动网络存在即视为已连接（对等语义）
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null;
        } catch (Exception e) {
            android.util.Log.w("FragmentSettings", "isNetworkAvailableForUpdate failed: " + e.getMessage());
            // 检查失败时不阻断更新，交由 WorkManager 约束与 Worker 内部网络检查兜底
            return true;
        }
    }

    // Method to perform a new network test
    private void performNewNetworkTest() {
        final android.content.Context appContext = requireContext().getApplicationContext();
        final androidx.fragment.app.FragmentActivity activity = requireActivity();
        // Show progress dialog
        androidx.appcompat.app.AlertDialog.Builder builder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
        builder.setTitle(R.string.settings_check_network_connection);
        builder.setMessage(R.string.network_check_testing);
        androidx.appcompat.app.AlertDialog dialog = builder.create();
        dialog.show();
        
        // Check network connection speeds in background thread
        new Thread(() -> {
            try {
                // Test all connection speeds
                Map<String, Long> results = RadioBrowserServerManager.testAllConnectionSpeeds(appContext);
                
                // Save the results
                long currentTime = System.currentTimeMillis();
                saveNetworkCheckResults(results, currentTime);
                
                activity.runOnUiThread(() -> {
                    if (!isAdded()) {
                        return;
                    }
                    dialog.dismiss();
                    showNetworkConnectionResults(results, currentTime);
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> {
                    if (!isAdded()) {
                        return;
                    }
                    dialog.dismiss();
                    androidx.appcompat.app.AlertDialog.Builder errorBuilder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
                    errorBuilder.setTitle(R.string.network_check_failed);
                    errorBuilder.setMessage(getString(R.string.network_check_error));
                    errorBuilder.setPositiveButton(R.string.action_ok, null);
                    errorBuilder.show();
                });
            }
        }).start();
    }
    
    // 内部类，用于保存网络检查结果和时间戳
    private static class NetworkCheckResults {
        public Map<String, Long> results;
        public long timestamp;
        
        public NetworkCheckResults(Map<String, Long> results, long timestamp) {
            this.results = results;
            this.timestamp = timestamp;
        }
    }
    
    // 使用SharedPreferences保存网络检查结果
    private void saveNetworkCheckResults(Map<String, Long> results, long timestamp) {
        SharedPreferences sharedPref = requireContext().getSharedPreferences(
            "NetworkCheckResults", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = sharedPref.edit();
        
        // 清除之前的所有结果，确保只保存最新的测试结果
        editor.clear();
        
        // 保存每个服务器和协议的结果
        for (Map.Entry<String, Long> entry : results.entrySet()) {
            editor.putLong(entry.getKey(), entry.getValue());
        }
        
        // 保存结果的时间戳
        editor.putLong("timestamp", timestamp);
        editor.apply();
    }
    
    // 加载保存的网络检查结果
    private NetworkCheckResults loadNetworkCheckResults() {
        SharedPreferences sharedPref = requireContext().getSharedPreferences(
            "NetworkCheckResults", Context.MODE_PRIVATE);
        
        // 检查是否有保存的结果
        long timestamp = sharedPref.getLong("timestamp", 0);
        if (timestamp == 0) {
            return null; // 没有保存的结果
        }
        
        Map<String, Long> results = new HashMap<>();
        
        // 加载所有保存的服务器和协议的结果
        Map<String, ?> allEntries = sharedPref.getAll();
        for (Map.Entry<String, ?> entry : allEntries.entrySet()) {
            String key = entry.getKey();
            // 跳过timestamp键，只加载服务器测试结果
            if (!key.equals("timestamp") && entry.getValue() instanceof Long) {
                results.put(key, (Long) entry.getValue());
            }
        }
        
        return new NetworkCheckResults(results, timestamp);
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        
        // 检查是否需要滚动到特定的偏好设置
        Bundle args = getArguments();
        if (args != null && args.containsKey("scroll_to_preference")) {
            String preferenceKey = args.getString("scroll_to_preference");
            if (preferenceKey != null) {
                // 延迟滚动，确保UI已经完全加载
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    scrollToPreference(preferenceKey);
                }, 300);
            }
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        Log.d("FragmentSettings", "onResume called");
        
        getPreferenceManager().getSharedPreferences().registerOnSharedPreferenceChangeListener(this);

        // 监听更新下载结果，在应用内弹出「下载完成」提示
        UpdateDownloader.setDownloadCallback(new UpdateDownloader.DownloadCallback() {
            @Override
            public void onDownloadFinished(String savedLocation) {
                showUpdateDownloadedDialog(savedLocation);
            }

            @Override
            public void onDownloadFailed() {
            }
        });

        // 注册定时器完成广播接收器
        timerFinishedReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (PLAYER_SERVICE_TIMER_FINISHED.equals(intent.getAction())) {
                    // 更新睡眠定时器摘要文本
                    Preference sleepTimerPref = findPreference("sleep_timer");
                    if (sleepTimerPref != null) {
                        sleepTimerPref.setSummary(getString(R.string.settings_sleep_timer_desc_not_set));
                    }
                }
            }
        };
        IntentFilter filter = new IntentFilter(PLAYER_SERVICE_TIMER_FINISHED);
        // 使用 LocalBroadcastManager 注册：PlayerService.sendBroadCast() 通过 LocalBroadcastManager 发送，
        // 必须用 LocalBroadcastManager.registerReceiver 才能收到；同时避免 Android 14+ 上
        // Context.registerReceiver(receiver, filter) 二参重载抛 SecurityException
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(timerFinishedReceiver, filter);
        
        // 初始化并注册数据库更新广播接收器
        databaseUpdatedReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if ("net.programmierecke.radiodroid2.DATABASE_UPDATED".equals(intent.getAction())) {
                    Log.d("FragmentSettings", "Received database updated broadcast");
                    // 数据库更新完成，更新状态显示
                    updateDatabaseStatusOnLoad();
                }
            }
        };
        IntentFilter databaseUpdateFilter = new IntentFilter("net.programmierecke.radiodroid2.DATABASE_UPDATED");
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(databaseUpdatedReceiver, databaseUpdateFilter);

        refreshToolbar();

        if (getArguments() != null && "pref_category_webdav_backup_restore".equals(getArguments().getString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT))) {
            refreshWebDavSummary();
            registerWebDavWorkStatus();
            showWebDavTaskResultIfAny();
        }

        if (isToplevel())
            refreshToplevelIcons();

        if(findPreference("shareapp_package") != null)
            findPreference("shareapp_package").setSummary(getAppDisplayName(getPreferenceManager().getSharedPreferences().getString("shareapp_package", "")));

        updateCommunityStatsSummary();

        // 恢复数据库更新进度对话框
        checkAndRestoreUpdateDialog();

        Preference batPref = getPreferenceScreen().findPreference(getString(R.string.key_ignore_battery_optimization));
        if (batPref != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            updateBatteryPrefDescription(batPref);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            updateBluetoothPermissionState();
        }
        
        // 每次打开设置界面都更新数据库状态，确保状态信息是最新的
        updateDatabaseStatusOnLoad();
        
        // 更新应用前台时间 - 移到checkAndRestoreUpdateDialog之后，避免取消正在进行的更新
        DatabaseUpdateWorker.updateAppForegroundTime(requireContext());
    }

    @Override
    public void onPause() {
        UpdateDownloader.setDownloadCallback(null);
        ++webDavCheckVersion;
        webDavCheckActive = false;
        webDavHandler.removeCallbacks(webDavBlinkRunnable);
        webDavHandler.removeCallbacksAndMessages(null);
        getPreferenceManager().getSharedPreferences().unregisterOnSharedPreferenceChangeListener(this);
        
        // 注销广播接收器
        if (timerFinishedReceiver != null) {
            // 与注册对应，使用 LocalBroadcastManager 注销；try-catch 防御未注册情况
            try {
                LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(timerFinishedReceiver);
            } catch (IllegalArgumentException ignored) {
            }
        }

        if (databaseUpdatedReceiver != null) {
            try {
                LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(databaseUpdatedReceiver);
            } catch (IllegalArgumentException ignored) {
            }
        }
        
        // 隐藏进度对话框但不取消更新
        if (updateDialog != null) {
            if (updateDialog.isShowing()) {
                updateDialog.hide();
                Log.d("FragmentSettings", "Dialog hidden in onPause");
            }
            // 不设置为null，以便在onResume时可以重新显示
        }
        
        super.onPause();
    }

    @RequiresApi(23)
    private void updateBatteryPrefDescription(Preference batPref) {
        PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        if (pm.isIgnoringBatteryOptimizations(getContext().getPackageName())) {
            batPref.setSummary(R.string.settings_ignore_battery_optimization_summary_on);
        } else {
            batPref.setSummary(R.string.settings_ignore_battery_optimization_summary_off);
        }
    }

 private void setupBluetoothPermissionPreference() {
        androidx.preference.SwitchPreferenceCompat btPermPref = findPreference("bluetooth_connect_permission");
        if (btPermPref == null) return;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            btPermPref.setVisible(false);
            return;
        }

        btPermPref.setOnPreferenceChangeListener((preference, newValue) -> {
            boolean isChecked = (Boolean) newValue;
            if (isChecked) {
                if (!hasBluetoothConnectPermission()) {
                    bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT);
                }
                return false;
            } else {
                if (hasBluetoothConnectPermission()) {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
                    startActivity(intent);
                }
                return false;
            }
        });

        updateBluetoothPermissionState();
    }

    private boolean hasBluetoothConnectPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        return requireContext().checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void updateBluetoothPermissionState() {
        androidx.preference.SwitchPreferenceCompat btPermPref = findPreference("bluetooth_connect_permission");
        if (btPermPref == null) return;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            btPermPref.setVisible(false);
            return;
        }

        boolean hasPermission = hasBluetoothConnectPermission();

        btPermPref.setChecked(hasPermission);

        if (hasPermission) {
            btPermPref.setSummary(R.string.settings_bluetooth_connect_permission_summary);
        } else {
            btPermPref.setSummary(R.string.settings_bluetooth_connect_permission_denied);
        }

        androidx.preference.CheckBoxPreference pauseBtPref = findPreference("pause_on_bluetooth_disconnect");
        androidx.preference.CheckBoxPreference closeBtPref = findPreference("close_on_bluetooth_disconnect");
        androidx.preference.CheckBoxPreference resumeBtPref = findPreference("auto_resume_on_bluetooth_a2dp_connection");

        if (pauseBtPref != null) pauseBtPref.setEnabled(hasPermission);
        if (closeBtPref != null) closeBtPref.setEnabled(hasPermission);
        if (resumeBtPref != null) resumeBtPref.setEnabled(hasPermission);

        if (!hasPermission) {
            SharedPreferences.Editor editor = getPreferenceManager().getSharedPreferences().edit();
            editor.putBoolean("pause_on_bluetooth_disconnect", false);
            editor.putBoolean("close_on_bluetooth_disconnect", false);
            editor.putBoolean("auto_resume_on_bluetooth_a2dp_connection", false);
            editor.apply();
            if (pauseBtPref != null) pauseBtPref.setChecked(false);
            if (closeBtPref != null) closeBtPref.setChecked(false);
            if (resumeBtPref != null) resumeBtPref.setChecked(false);
        }
    }
    
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences,
                                          String key) {
        if (BuildConfig.DEBUG) {
            Log.d("AAA", "changed key:" + key);
        }
        if (key.equals("alarm_external")) {
            boolean active = sharedPreferences.getBoolean(key, false);
            if (active) {
                dialogOpenedFromCheckbox = true;
                ApplicationSelectorDialog newFragment = new ApplicationSelectorDialog();
                newFragment.setCallback(this);
                newFragment.show(getActivity().getSupportFragmentManager(), "appPicker");
            }
        }
        if (key.equals("compact_style")) {
            // 紧凑模式切换时实时联动「电台备注」开关的禁用状态（Issue #54）
            updateNotesVisibleEnabled();
        }
        if (key.equals("theme_name") || key.equals(Utils.PREF_THEME_PRESET) || key.equals("circular_icons") || key.equals("bottom_navigation")) {
            if (key.equals("circular_icons"))
                ((RadioDroidApp) getActivity().getApplication()).getFavouriteManager().updateShortcuts();
            getActivity().recreate();
        }
        if (key.equals("app_language")) {
            String language = sharedPreferences.getString(key, "system");
            updateAppLanguage(language);
            getActivity().recreate();
        }
        if (key != null && key.startsWith("toolbar_show_")) {
            androidx.fragment.app.FragmentActivity activity = getActivity();
            if (activity != null) {
                activity.invalidateOptionsMenu();
            }
        }
    }
    
    /**
     * 仅同步全局 Locale；资源 Configuration 由 ActivityMain.attachBaseContext
     * 经 createConfigurationContext 统一应用（替代已过时的 Resources.updateConfiguration
     * 与 new Locale(String) 构造），随其后的 recreate() 重新生效。
     */
    private void updateAppLanguage(String language) {
        Locale locale;
        if (language.equals("system") || language.isEmpty()) {
            locale = Locale.getDefault();
        } else {
            locale = Locale.forLanguageTag(language);
        }

        Locale.setDefault(locale);
    }

    @Override
    public void onAppSelected(String packageName, String activityName) {
        if (BuildConfig.DEBUG) {
            Log.d("SEL", "selected:" + packageName + "/" + activityName);
        }
        dialogOpenedFromCheckbox = false;
        SharedPreferences.Editor ed = getPreferenceManager().getSharedPreferences().edit();
        ed.putString("shareapp_package", packageName);
        ed.putString("shareapp_activity", activityName);
        ed.commit();

        findPreference("shareapp_package").setSummary(getAppDisplayName(packageName));
    }

    @Override
    public void onAppSelectionCancelled() {
        if (dialogOpenedFromCheckbox) {
            dialogOpenedFromCheckbox = false;
            String currentPackage = getPreferenceManager().getSharedPreferences().getString("shareapp_package", "");
            if (currentPackage.isEmpty()) {
                androidx.preference.CheckBoxPreference alarmExtPref = findPreference("alarm_external");
                if (alarmExtPref != null) {
                    alarmExtPref.setChecked(false);
                }
            }
        }
    }

    private String getAppDisplayName(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return getString(R.string.settings_alarm_audio_player_not_selected);
        }
        try {
            PackageManager pm = requireContext().getPackageManager();
            ApplicationInfo appInfo = pm.getApplicationInfo(packageName, 0);
            return pm.getApplicationLabel(appInfo).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return packageName;
        }
    }

    /**
     * 应用「响度均衡 ↔ 音频卸载」互斥关系的界面呈现。
     *
     * 响度均衡需要在解码链内挂 AudioProcessor 测量 PCM，而音频卸载把数据直通硬件、
     * 处理器不会执行。因此开启响度均衡时自动关闭卸载，并在两个条目上都给出说明。
     *
     * @param loudnessEnabled 响度均衡开关的当前（或即将生效的）状态
     */
    private void applyLoudnessOffloadExclusion(SwitchPreferenceCompat loudnessPref,
                                               SwitchPreferenceCompat offloadPref,
                                               boolean offloadSupported,
                                               boolean loudnessEnabled) {
        final boolean offloadWasOn = offloadPref != null && offloadPref.isChecked();
        if (loudnessEnabled && offloadWasOn) {
            offloadPref.setChecked(false);
        }
        if (offloadPref != null) {
            offloadPref.setEnabled(!loudnessEnabled && offloadSupported);
            offloadPref.setSummary(loudnessEnabled
                    ? R.string.settings_audio_offload_summary_blocked_by_loudness
                    : (offloadSupported ? R.string.settings_audio_offload_summary_supported
                                        : R.string.settings_audio_offload_summary_unsupported));
        }
        // 互斥提示追加在主说明之后，而不是替换它：开启后仍需保留作用机理与持久化说明，
        // 否则用户一旦打开开关就再也看不到这项功能到底做什么
        CharSequence loudnessSummary = getString(R.string.settings_loudness_leveling_summary);
        if (loudnessEnabled && offloadWasOn) {
            loudnessSummary = loudnessSummary + "\n"
                    + getString(R.string.settings_loudness_leveling_summary_conflict);
        }
        loudnessPref.setSummary(loudnessSummary);
    }

    private void showSleepTimerDialog() {
        if (getParentFragmentManager().findFragmentByTag(SleepTimerSheetDialog.FRAGMENT_TAG) != null) {
            return;
        }
        new SleepTimerSheetDialog().show(getParentFragmentManager(), SleepTimerSheetDialog.FRAGMENT_TAG);
    }
}
