package net.programmierecke.radiodroid2.history;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.fragment.app.FragmentActivity;
import androidx.paging.PagingDataAdapter;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.database.RadioDroidDatabase;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.ui.StationPlaceholderUtils;

import java.text.DateFormat;
import java.util.HashMap;
import java.util.Map;

public class TrackHistoryAdapter extends PagingDataAdapter<TrackHistoryEntry, TrackHistoryAdapter.TrackHistoryItemViewHolder> {
    class TrackHistoryItemViewHolder extends RecyclerView.ViewHolder {
        final View rootview;

        final ImageView imageViewStationIcon;
        final TextView textViewTrackName;
        final TextView textViewTrackArtist;
        final TextView textViewPlayTime;

        private TrackHistoryItemViewHolder(View itemView) {
            super(itemView);

            rootview = itemView;

            imageViewStationIcon = itemView.findViewById(R.id.imageViewStationIcon);
            textViewTrackName = itemView.findViewById(R.id.textViewTrackName);
            textViewTrackArtist = itemView.findViewById(R.id.textViewTrackArtist);
            textViewPlayTime = itemView.findViewById(R.id.textViewPlayTime);
        }
    }

    private static final DateFormat DATE_FORMAT = DateFormat.getDateInstance(DateFormat.SHORT);
    private static final DateFormat TIME_FORMAT = DateFormat.getTimeInstance(DateFormat.SHORT);

    private Context context;
    private FragmentActivity activity;
    private final LayoutInflater inflater;
    private boolean shouldLoadIcons;
    private RadioDroidDatabase database;
    private final Map<String, StationMeta> stationMetaCache = new HashMap<>();

    public TrackHistoryAdapter(FragmentActivity activity) {
        super(DIFF_CALLBACK);
        this.activity = activity;
        this.context = activity;
        inflater = LayoutInflater.from(context);
        shouldLoadIcons = Utils.shouldLoadIcons(context);

        database = RadioDroidDatabase.getDatabase(activity.getApplication());
    }

    @NonNull
    @Override
    public TrackHistoryItemViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View itemView = inflater.inflate(R.layout.list_item_history_track_item, parent, false);
        return new TrackHistoryItemViewHolder(itemView);
    }


    @Override
    public void onBindViewHolder(@NonNull final TrackHistoryItemViewHolder holder, int position) {
        final TrackHistoryEntry historyEntry = getItem(position);

        if (historyEntry == null) {
            return;
        }

        if (shouldLoadIcons) {
            // 视图复用时可能残留上一轮的隐藏状态，需显式恢复显示
            holder.imageViewStationIcon.setVisibility(View.VISIBLE);
            final String stationUuid = historyEntry.stationUuid;
            String iconUrl = historyEntry.stationIconUrl;
            final StationMeta meta = TextUtils.isEmpty(stationUuid) ? null : stationMetaCache.get(stationUuid);
            if (meta != null && TextUtils.isEmpty(iconUrl)) {
                // 历史表只记录了播放当时的 IconUrl：电台在数据库中无 favicon 字段时该值为空，
                // 而播放器是靠 HomePageUrl 抓站点 favicon 才显示出图标的，此处用同源数据补齐
                iconUrl = meta.iconUrl;
            }
            final String homePageUrl = meta != null ? meta.homePageUrl : null;

            if (!TextUtils.isEmpty(iconUrl) || !TextUtils.isEmpty(homePageUrl)) {
                PlayerServiceUtil.getStationIcon(holder.imageViewStationIcon, iconUrl, homePageUrl, stationUuid, null);
            } else {
                // 视图复用：同步 tag，避免图标缓存写入后按上一轮的电台刷新到错误的图片
                holder.imageViewStationIcon.setTag(R.id.tag_station_uuid, stationUuid);
                holder.imageViewStationIcon.setImageDrawable(StationPlaceholderUtils.createPlaceholderDrawable(context, null, stationUuid));
            }

            // PagingData 无法整页遍历预载，改为按绑定条目惰性补缓存：
            // 从数据库取该电台的图标与主页地址，命中后局部刷新该行换出真实图标
            if (meta == null && !TextUtils.isEmpty(stationUuid)) {
                loadStationMeta(stationUuid, holder.getBindingAdapterPosition());
            }
        } else {
            holder.imageViewStationIcon.setVisibility(View.GONE);
        }

        String trackName = historyEntry.track;
        String artistName = historyEntry.artist;

        // 空白归一：存量空白条目（电台返回仅空格元数据，如平壤广播 FM）与
        // 「Unknown」字面值统一显示为本地化未知占位，避免历史列表出现空白行
        if (TextUtils.isEmpty(trackName) || trackName.trim().isEmpty()
                || "Unknown Track".equals(trackName) || "未知".equals(trackName)) {
            trackName = context.getString(R.string.unknown_track);
        }
        if (TextUtils.isEmpty(artistName) || artistName.trim().isEmpty()
                || "Unknown Artist".equals(artistName) || "未知".equals(artistName)) {
            artistName = context.getString(R.string.unknown_artist);
        }
        
        holder.textViewTrackName.setText(trackName);
        holder.textViewTrackArtist.setText(artistName);

        holder.textViewTrackName.setSelected(true);
        holder.textViewTrackArtist.setSelected(true);

        String dateStr = DATE_FORMAT.format(historyEntry.startTime);
        String timeStr = TIME_FORMAT.format(historyEntry.startTime);
        String combined = dateStr + " " + timeStr;
        if (combined.length() > 10) {
            holder.textViewPlayTime.setText(dateStr + "\n" + timeStr);
        } else {
            holder.textViewPlayTime.setText(combined);
        }

        holder.rootview.setOnClickListener(view -> showTrackInfoDialog(historyEntry));
    }

    /**
     * 电台图标与主页地址的补齐结果（按 stationUuid 缓存）。
     * 空结果同样缓存，避免「查不到」的电台在每次绑定/滚动时反复查库。
     */
    private static final class StationMeta {
        final String iconUrl;
        final String homePageUrl;

        StationMeta(String iconUrl, String homePageUrl) {
            this.iconUrl = iconUrl;
            this.homePageUrl = homePageUrl;
        }
    }

    /**
     * 按 stationUuid 从数据库补齐图标与主页地址，命中后局部刷新对应行。
     * <p>
     * 曲目历史表只存了入库当时的 {@code stationIconUrl}，电台在数据源侧没有 favicon 字段时
     * 该值为空，此时只能靠 {@code HomePageUrl} 抓站点 favicon——与播放器
     * （{@code FragmentPlayerFull#loadStationIconWithFallback}）保持同一套兜底链路。
     * <p>
     * 注：PagingDataAdapter 不允许 notifyDataSetChanged，只能按项刷新。
     */
    private void loadStationMeta(final String stationUuid, final int adapterPosition) {
        database.getQueryExecutor().execute(() -> {
            String queriedIconUrl = "";
            String queriedHomePageUrl = "";
            try {
                DataRadioStation station = database.radioStationDao().getStationById(stationUuid);
                if (station != null) {
                    queriedIconUrl = station.IconUrl == null ? "" : station.IconUrl;
                    queriedHomePageUrl = station.HomePageUrl == null ? "" : station.HomePageUrl;
                }
            } catch (Exception ignore) {
                // 查询失败按空处理，走占位图，不阻断列表
            }

            final StationMeta meta = new StationMeta(queriedIconUrl, queriedHomePageUrl);
            if (activity == null || activity.isFinishing()) {
                return;
            }
            activity.runOnUiThread(() -> {
                stationMetaCache.put(stationUuid, meta);
                if ((!TextUtils.isEmpty(meta.iconUrl) || !TextUtils.isEmpty(meta.homePageUrl))
                        && adapterPosition != RecyclerView.NO_POSITION) {
                    // 异步期间列表可能已滚动复用，位置必须仍是同一条目才刷新
                    TrackHistoryEntry current = getItem(adapterPosition);
                    if (current != null && stationUuid.equals(current.stationUuid)) {
                        notifyItemChanged(adapterPosition);
                    }
                }
            });
        });
    }

    private void showTrackInfoDialog(final TrackHistoryEntry historyEntry) {
        TrackHistoryInfoDialog trackHistoryInfoDialog = TrackHistoryInfoDialog.newInstance(historyEntry);
        trackHistoryInfoDialog.show(activity.getSupportFragmentManager(), TrackHistoryInfoDialog.FRAGMENT_TAG);
    }

    private static DiffUtil.ItemCallback<TrackHistoryEntry> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<TrackHistoryEntry>() {
                @Override
                public boolean areItemsTheSame(TrackHistoryEntry oldEntry, TrackHistoryEntry newEntry) {
                    return oldEntry.uid == newEntry.uid;
                }

                @Override
                public boolean areContentsTheSame(TrackHistoryEntry oldEntry,
                                                  @NonNull TrackHistoryEntry newEntry) {
                    return oldEntry.equals(newEntry);
                }
            };

}
