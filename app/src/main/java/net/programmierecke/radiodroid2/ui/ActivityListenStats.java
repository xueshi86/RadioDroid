package net.programmierecke.radiodroid2.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;

import net.programmierecke.radiodroid2.ListenStatsManager;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;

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

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(R.string.settings_listen_stats);
        toolbar.setNavigationOnClickListener(v -> finish());

        RecyclerView recyclerView = findViewById(R.id.recyclerViewListenStats);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ListenStatsAdapter();
        recyclerView.setAdapter(adapter);

        emptyView = findViewById(R.id.textListenStatsEmpty);
    }

    @Override
    protected void onResume() {
        super.onResume();
        adapter.refresh();
    }

    /** 紧凑模式列表适配器：图标 · 名称 · 累计时长（HH:MM:SS）。 */
    private class ListenStatsAdapter extends RecyclerView.Adapter<ListenStatsAdapter.Holder> {

        private final List<ListenStatsManager.Entry> entries = new ArrayList<>();

        void refresh() {
            entries.clear();
            // 只列听过的电台（已过滤累计时长为 0 的条目）并按累计时长从多到少排序
            entries.addAll(((RadioDroidApp) getApplication())
                    .getListenStatsManager().getEntriesSortedByTime());
            emptyView.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
            notifyDataSetChanged();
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
            // 图标加载复用播放服务的图标管线（缓存 + 占位图回退）
            PlayerServiceUtil.getStationIcon(holder.imageStationIcon, entry.stationIconUrl,
                    null, entry.stationUuid, entry.stationName);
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
