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
import net.programmierecke.radiodroid2.station.StationIconMetaResolver;
import net.programmierecke.radiodroid2.ui.StationPlaceholderUtils;

import java.text.DateFormat;
import java.util.Collection;
import java.util.Collections;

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
    private final StationIconMetaResolver iconMetaResolver;

    public TrackHistoryAdapter(FragmentActivity activity) {
        super(DIFF_CALLBACK);
        this.activity = activity;
        this.context = activity;
        inflater = LayoutInflater.from(context);
        shouldLoadIcons = Utils.shouldLoadIcons(context);

        iconMetaResolver = new StationIconMetaResolver(RadioDroidDatabase.getDatabase(activity.getApplication()));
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
            final StationIconMetaResolver.Meta meta = iconMetaResolver.getCached(stationUuid);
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
            // 命中后按 uuid 局部刷新对应行，换出真实电台图标
            if (meta == null && !TextUtils.isEmpty(stationUuid)) {
                resolveIconMeta(stationUuid);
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
     * 按 stationUuid 补齐图标与主页地址，命中后只刷新受影响的行。
     * <p>
     * 曲目历史表只存了入库当时的 {@code stationIconUrl}，电台在数据源侧没有 favicon 字段时
     * 该值为空，此时只能靠 {@code HomePageUrl} 抓站点 favicon——与播放器
     * （{@code FragmentPlayerFull#loadStationIconWithFallback}）保持同一套兜底链路。
     * <p>
     * 注：PagingDataAdapter 不允许 notifyDataSetChanged，只能按项刷新；已加载但尚未绑定的
     * 条目同样刷新，等滚到可见位置时直接渲染正确图标。
     */
    private void resolveIconMeta(final String stationUuid) {
        iconMetaResolver.resolve(Collections.singletonList(stationUuid), this::refreshResolvedItems);
    }

    private void refreshResolvedItems(Collection<String> resolvedUuids) {
        if (activity == null || activity.isFinishing() || resolvedUuids.isEmpty()) {
            return;
        }
        for (int position = 0; position < getItemCount(); position++) {
            TrackHistoryEntry item = getItem(position);
            if (item == null || !resolvedUuids.contains(item.stationUuid)) {
                continue;
            }
            StationIconMetaResolver.Meta meta = iconMetaResolver.getCached(item.stationUuid);
            // 只刷新真的补到了地址的行，避免空结果反复触发无意义的重绑
            if (meta != null && meta.hasAnyUrl()) {
                notifyItemChanged(position);
            }
        }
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
