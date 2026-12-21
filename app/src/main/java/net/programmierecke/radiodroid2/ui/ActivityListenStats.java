package net.programmierecke.radiodroid2.ui;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import net.programmierecke.radiodroid2.ListenStatsManager;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.database.RadioDroidDatabase;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.StationIconMetaResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 电台收听统计页（Issue #58 用户反馈的第 3 点）。
 *
 * 紧凑模式列表：每行只显示电台图标、电台名和累计收听时长；
 * 仅列听过的电台（累计时长 &gt; 0），按累计时长从多到少排序；
 * 数据来自 ListenStatsManager（自安装起的持久累计，随设置导出/备份）。
 */
public class ActivityListenStats extends AppCompatActivity {

    private ListenStatsAdapter adapter;
    private TextView emptyView;
    private StationIconMetaResolver iconMetaResolver;
    private View layoutScopeRow;
    private CheckBox scopeButtonLocal;
    private CheckBox scopeButtonCombined;
    /** 统计范围：false=合计全部来源桶（默认），true=仅本机。仅存在多个来源桶时可切换。 */
    private boolean showLocalOnly;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 与主界面/均衡器页一致：应用用户选择的主题与配色预设（暗色/湖光等）
        setTheme(Utils.getThemeResId(this));
        // 预设配色：在 setTheme 之后、setContentView 之前叠加
        Utils.applyThemePreset(this);

        setContentView(R.layout.activity_listen_stats);
        // 系统栏颜色显式同步一次：Activity 重建时窗口装饰可能被复用，仅靠主题声明会回落成基础主题色
        Utils.applyThemePresetToSystemBars(this);

        View appBar = findViewById(R.id.appBarListenStats);
        View backButton = findViewById(R.id.buttonListenStatsBack);
        backButton.setContentDescription(getString(androidx.appcompat.R.string.abc_action_bar_up_description));
        backButton.setOnClickListener(v -> finish());

        layoutScopeRow = findViewById(R.id.layoutListenStatsScope);
        scopeButtonLocal = findViewById(R.id.buttonListenStatsScopeLocal);
        scopeButtonCombined = findViewById(R.id.buttonListenStatsScopeCombined);
        updateScopeButtonStates();
        View.OnClickListener scopeClickListener = v -> {
            boolean localOnly = v.getId() == R.id.buttonListenStatsScopeLocal;
            if (showLocalOnly == localOnly) {
                // CheckBox 点击会先自动切换勾选状态，重复点击当前项时恢复为原状态
                updateScopeButtonStates();
                return;
            }
            showLocalOnly = localOnly;
            updateScopeButtonStates();
            adapter.refresh();
        };
        scopeButtonLocal.setOnClickListener(scopeClickListener);
        scopeButtonCombined.setOnClickListener(scopeClickListener);

        // 统计条目入库时只记了 IconUrl，无 favicon 的电台需要按 uuid 回查数据库拿主页地址，
        // 才能走到与播放器一致的站点 favicon 兜底链路
        iconMetaResolver = new StationIconMetaResolver(RadioDroidDatabase.getDatabase(getApplication()));

        RecyclerView recyclerView = findViewById(R.id.recyclerViewListenStats);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ListenStatsAdapter();
        recyclerView.setAdapter(adapter);

        // targetSdk 36：顶部避让状态栏（标题可换行），列表底部避让系统导航栏
        Utils.applyEdgeToEdge(this, appBar, recyclerView);

        emptyView = findViewById(R.id.textListenStatsEmpty);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateScopeUi();
        adapter.refresh();
    }

    /**
     * 统计范围分段选择：存在多个来源桶（本机 + 导入）时显示顶栏下方的选择行，
     * 「仅本机」只统计本机，「合计」合计本机与导入来源；只有本机桶时整行隐藏。
     */
    private void updateScopeUi() {
        ListenStatsManager manager = ((RadioDroidApp) getApplication()).getListenStatsManager();
        if (manager.getBucketCount() <= 1) {
            layoutScopeRow.setVisibility(View.GONE);
            return;
        }
        layoutScopeRow.setVisibility(View.VISIBLE);
        updateScopeButtonStates();
    }

    /** 同步胶囊开关两个分段的选中状态：选中项显示强调色胶囊滑块。 */
    private void updateScopeButtonStates() {
        scopeButtonLocal.setChecked(showLocalOnly);
        scopeButtonCombined.setChecked(!showLocalOnly);
    }

    /** 紧凑模式列表适配器：图标 · 名称 · 累计时长（HH:MM:SS）。 */
    private class ListenStatsAdapter extends RecyclerView.Adapter<ListenStatsAdapter.Holder> {

        private final List<ListenStatsManager.Entry> entries = new ArrayList<>();

        void refresh() {
            entries.clear();
            // 只列听过的电台（已过滤累计时长为 0 的条目）并按累计时长从多到少排序；
            // 存在导入来源时按统计范围分段选择取合计视图或仅本机视图
            ListenStatsManager manager = ((RadioDroidApp) getApplication()).getListenStatsManager();
            entries.addAll(showLocalOnly
                    ? manager.getLocalEntriesSortedByTime()
                    : manager.getEntriesSortedByTime());
            emptyView.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
            notifyDataSetChanged();
            resolveIconMeta();
        }

        /**
         * 批量补齐本页所有电台的图标与主页地址，解析完成后整体重建列表。
         * 条目全在内存里，一次查完比逐行惰性查询更简单；命中的结果由 resolver 缓存，
         * 再次进入本页或再次绑定都不会重复查库。
         */
        private void resolveIconMeta() {
            if (entries.isEmpty()) {
                return;
            }
            List<String> stationUuids = new ArrayList<>(entries.size());
            for (ListenStatsManager.Entry entry : entries) {
                stationUuids.add(entry.stationUuid);
            }
            iconMetaResolver.resolve(stationUuids, resolvedUuids -> {
                if (!isFinishing() && !isDestroyed()) {
                    notifyDataSetChanged();
                }
            });
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.list_item_listen_stats, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            final ListenStatsManager.Entry entry = entries.get(position);

            holder.textStationName.setText(entry.stationName.isEmpty()
                    ? entry.stationUuid : entry.stationName);
            holder.textListenSeconds.setText(
                    getString(R.string.player_stat_listen_total, formatElapsedHMS(entry.seconds)));

            // 图标加载复用播放服务的图标管线（缓存 + 占位图回退）。
            // 条目里的 IconUrl 为空时（电台在数据源侧无 favicon），用按 uuid 回查到的
            // 主页地址抓站点 favicon，与播放器保持同一套兜底链路。
            StationIconMetaResolver.Meta meta = iconMetaResolver.getCached(entry.stationUuid);
            String iconUrl = entry.stationIconUrl;
            if (meta != null && TextUtils.isEmpty(iconUrl)) {
                iconUrl = meta.iconUrl;
            }
            String homePageUrl = meta != null ? meta.homePageUrl : null;
            PlayerServiceUtil.getStationIcon(holder.imageStationIcon, iconUrl,
                    homePageUrl, entry.stationUuid, entry.stationName);
        }

        @Override
        public int getItemCount() {
            return entries.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final ImageView imageStationIcon;
            final TextView textStationName;
            final TextView textListenSeconds;

            Holder(View itemView) {
                super(itemView);
                imageStationIcon = itemView.findViewById(R.id.imageStationIcon);
                textStationName = itemView.findViewById(R.id.textStationName);
                textListenSeconds = itemView.findViewById(R.id.textListenSeconds);
            }
        }
    }

    /** 秒数格式化为恒定宽度的 HH:MM:SS（时:分:秒），与 Hero 胶囊口径一致。 */
    static String formatElapsedHMS(long totalSeconds) {
        if (totalSeconds < 0) {
            totalSeconds = 0;
        }
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds);
    }
}
