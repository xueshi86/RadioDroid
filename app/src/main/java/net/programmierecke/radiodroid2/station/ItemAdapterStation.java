package net.programmierecke.radiodroid2.station;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.annotation.SuppressLint;
import android.text.TextUtils;
import android.util.SparseIntArray;

import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.fragment.app.FragmentActivity;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.DiffUtil;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewStub;
import android.widget.*;

import com.google.android.material.card.MaterialCardView;
import com.mikepenz.iconics.IconicsColor;
import com.mikepenz.iconics.IconicsDrawable;
import com.mikepenz.iconics.IconicsSize;
import com.mikepenz.iconics.typeface.library.community.material.CommunityMaterial;
import com.mikepenz.iconics.typeface.library.googlematerial.GoogleMaterial;

import net.programmierecke.radiodroid2.*;
import net.programmierecke.radiodroid2.interfaces.IAdapterRefreshable;
import net.programmierecke.radiodroid2.players.PlayStationTask;
import net.programmierecke.radiodroid2.players.selector.PlayerType;
import net.programmierecke.radiodroid2.utils.RecyclerItemMoveAndSwipeHelper;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.service.VoteReporter;
import net.programmierecke.radiodroid2.ui.EqualizerActivity;
import net.programmierecke.radiodroid2.utils.RecyclerItemSwipeHelper;
import net.programmierecke.radiodroid2.utils.SwipeableViewHolder;
import net.programmierecke.radiodroid2.ui.StationPlaceholderUtils;
import net.programmierecke.radiodroid2.views.TagsView;

public class ItemAdapterStation
        extends RecyclerView.Adapter<ItemAdapterStation.StationViewHolder>
        implements RecyclerItemMoveAndSwipeHelper.MoveAndSwipeCallback<ItemAdapterStation.StationViewHolder> {

    public interface StationActionsListener {
        void onStationClick(DataRadioStation station, int pos);

        void onStationMoved(int from, int to);

        void onStationSwiped(DataRadioStation station);

        void onStationMoveFinished();
    }

    public interface FilterListener {
        void onSearchCompleted(StationsFilter.SearchStatus searchStatus);
    }

    private final String TAG = "AdapterStations";

    List<DataRadioStation> stationsList;
    List<DataRadioStation> filteredStationsList = new ArrayList<>();

    int resourceId;

    StationActionsListener stationActionsListener;
    private FilterListener filterListener;
    private boolean supportsStationRemoval = false;
    protected RecyclerItemMoveAndSwipeHelper<StationViewHolder> moveAndSwipeHelper;

    private boolean shouldLoadIcons;

    /**
     * 超过该条数不做主线程 DiffUtil：差异计算（含移动检测）在数千条时开销很大，
     * 低配机上会长时间卡顿甚至 OOM（Issue #61）。
     */
    private static final int MAX_DIFF_ITEMS = 300;

    private IAdapterRefreshable refreshable;
    FragmentActivity activity;

    private BroadcastReceiver updateUIReceiver;

    private int expandedPosition = -1;
    public int playingStationPosition = -1;

    private FavouriteManager favouriteManager;
    private StationNoteManager stationNoteManager;

    private RecyclerView snackbarRecyclerView;

    private StationsFilter filter;

    // 主题色在适配器生命周期内稳定，避免每次 bind 都解析主题属性
    private final SparseIntArray themeColors = new SparseIntArray();

    private TagsView.TagSelectionCallback tagSelectionCallback = new TagsView.TagSelectionCallback() {
        @Override
        public void onTagSelected(String tag) {
            Intent i = new Intent(getContext(), ActivityMain.class);
            i.putExtra(ActivityMain.EXTRA_SEARCH_TAG, tag);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        }
    };

    class StationViewHolder extends RecyclerView.ViewHolder implements View.OnClickListener, SwipeableViewHolder {
        View viewForeground;
        LinearLayout layoutMain;
        FrameLayout frameLayout;

        ImageView imageViewIcon;
        ImageView transparentImageView;
        ImageView starredStatusIcon;
        ImageButton buttonVote;
        ImageView playingOverlay;
        TextView textViewTitle;
        TextView textViewShortDescription;
        TextView textViewTags;
        TextView textViewNote;
        ImageButton buttonMore;

        View viewDetails;
        ViewStub stubDetails;
        ImageButton buttonVisitWebsite;
        ImageButton buttonBookmark;
        ImageButton buttonShare;
        ImageView imageTrend;
        ImageButton buttonAddAlarm;
        TagsView viewTags;
        ImageButton buttonEqualizerSettings;
        ImageButton buttonPlayInternalOrExternal;
        ImageButton buttonRefreshIcon;
        TextView textNoteDetail;
        // 图标按钮的垂直容器（图标+短标签，UI 审查 P1-1）：
        // 动态隐藏按钮时需作用于容器，避免图标隐藏后留下孤儿标签
        View wrapperBookmark;
        View wrapperEqualizer;
        // IconicsImageButton 继承自 IconicsImageView 而非 ImageButton，声明为 View 避免类型转换崩溃
        View buttonEditNote;

        StationViewHolder(View itemView) {
            super(itemView);

            viewForeground = itemView.findViewById(R.id.station_foreground);
            layoutMain = itemView.findViewById(R.id.layoutMain);
            frameLayout = itemView.findViewById(R.id.frameLayout);

            imageViewIcon = itemView.findViewById(R.id.imageViewIcon);
            imageTrend = itemView.findViewById(R.id.trendStatusIcon);
            transparentImageView = itemView.findViewById(R.id.transparentCircle);
            starredStatusIcon = itemView.findViewById(R.id.starredStatusIcon);
            playingOverlay = itemView.findViewById(R.id.playingOverlay);
            textViewTitle = itemView.findViewById(R.id.textViewTitle);
            textViewShortDescription = itemView.findViewById(R.id.textViewShortDescription);
            textViewTags = itemView.findViewById(R.id.textViewTags);
            textViewNote = itemView.findViewById(R.id.textViewNote);
            buttonMore = itemView.findViewById(R.id.buttonMore);
            stubDetails = itemView.findViewById(R.id.stubDetails);

            itemView.setOnClickListener(this);
        }

        @Override
        public void onClick(View view) {
            if (stationActionsListener != null) {
                int pos = getBindingAdapterPosition();
                // 列表更新期间（DiffUtil 派发、全量刷新中）点按会拿到 NO_POSITION(-1)，
                // 直接 get(-1) 会抛 IndexOutOfBoundsException（Issue #61 滚动中崩溃的诱因之一）
                if (pos == RecyclerView.NO_POSITION || pos >= filteredStationsList.size()) {
                    return;
                }
                // 记录点播来源列表（当前显示顺序）：收藏/历史/本地/排行/搜索等页面
                // 共用此适配器，播放服务据此决定「上一台/下一台」的遍历顺序。
                PlayerServiceUtil.setPlaybackQueue(getDisplayedStations());
                stationActionsListener.onStationClick(filteredStationsList.get(pos), pos);
            }
        }

        @Override
        public View getForegroundView() {
            return viewForeground;
        }
    }

    public ItemAdapterStation(FragmentActivity fragmentActivity, int resourceId) {
        this.activity = fragmentActivity;
        this.resourceId = resourceId;

        RadioDroidApp radioDroidApp = (RadioDroidApp) fragmentActivity.getApplication();
        favouriteManager = radioDroidApp.getFavouriteManager();
        stationNoteManager = radioDroidApp.getStationNoteManager();
        IntentFilter filter = new IntentFilter();
        filter.addAction(PlayerService.PLAYER_SERVICE_META_UPDATE);
        // 投放模式下切台/停止只发状态广播，不监听会导致「正在播放」高亮停在旧电台
        filter.addAction(PlayerService.PLAYER_SERVICE_STATE_CHANGE);
        filter.addAction(DataRadioStation.RADIO_STATION_LOCAL_INFO_CHAGED);

        this.updateUIReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) {
                    return;
                }

                switch (intent.getAction()) {
                    case PlayerService.PLAYER_SERVICE_META_UPDATE:
                    case PlayerService.PLAYER_SERVICE_STATE_CHANGE:
                        highlightCurrentStation();
                        break;
                    case DataRadioStation.RADIO_STATION_LOCAL_INFO_CHAGED:
                        String uuid = intent.getStringExtra(DataRadioStation.RADIO_STATION_UUID);
                        notifyChangedByStationUuid(uuid);
                        break;
                }

            }
        };

        LocalBroadcastManager.getInstance(getContext()).registerReceiver(this.updateUIReceiver, filter);
    }

    public void setStationActionsListener(StationActionsListener stationActionsListener) {
        this.stationActionsListener = stationActionsListener;
    }

    public void setFilterListener(FilterListener filterListener) {
        this.filterListener = filterListener;
    }

    public void enableItemRemoval(RecyclerView recyclerView) {
        if (!supportsStationRemoval) {
            supportsStationRemoval = true;
            this.snackbarRecyclerView = recyclerView;

            RecyclerItemSwipeHelper<StationViewHolder> swipeHelper = new RecyclerItemSwipeHelper<>(getContext(), 0, ItemTouchHelper.LEFT + ItemTouchHelper.RIGHT, this);
            new ItemTouchHelper(swipeHelper).attachToRecyclerView(recyclerView);
        }
    }

    public void enableItemMoveAndRemoval(RecyclerView recyclerView) {
        if (!supportsStationRemoval) {
            supportsStationRemoval = true;
            this.snackbarRecyclerView = recyclerView;

            moveAndSwipeHelper = new RecyclerItemMoveAndSwipeHelper<>(getContext(), ItemTouchHelper.UP | ItemTouchHelper.DOWN, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, this);
            new ItemTouchHelper(moveAndSwipeHelper).attachToRecyclerView(recyclerView);
        }
    }

    /**
     * 返回当前正在显示的电台列表（可能是排序副本），供拖拽时固化显示顺序。
     */
    public List<DataRadioStation> getDisplayedStations() {
        // 返回副本：调用方（如收藏拖拽排序）会把该列表交给管理器持有，
        // 若返回内部实例会造成共享可变列表，破坏 DiffUtil 的比较基线
        return new ArrayList<>(filteredStationsList);
    }

    public void updateList(FragmentStarred refreshableList, List<DataRadioStation> stationsList) {
        this.refreshable = refreshableList;

        List<DataRadioStation> oldList = this.filteredStationsList;
        this.stationsList = stationsList;
        // 收藏/历史页传入的是管理器内部的可变列表，直接持有同一实例会让旧基线随增删一起变化，
        // DiffUtil 将比较不出任何差异；这里始终保存独立副本作为下次比较的基线
        this.filteredStationsList = new ArrayList<>(stationsList);

        shouldLoadIcons = Utils.shouldLoadIcons(getContext());

        // 有展开项时需要整表重绑才能正确收起；大列表（本地电台/全库列表达上千条）同理：
        // 主线程 DiffUtil 的移动检测在上述规模下会卡顿甚至 OOM，退回全量刷新（Issue #61）
        if (oldList == null || oldList.isEmpty() || expandedPosition >= 0
                || oldList.size() > MAX_DIFF_ITEMS || stationsList.size() > MAX_DIFF_ITEMS) {
            notifyStationsChanged();
            return;
        }

        DiffUtil.DiffResult diffResult = DiffUtil.calculateDiff(
                new StationDiffCallback(oldList, stationsList), true);
        diffResult.dispatchUpdatesTo(this);
        highlightCurrentStation();
    }

    private int getThemeColor(int attr) {
        int index = themeColors.indexOfKey(attr);
        if (index >= 0) {
            return themeColors.valueAt(index);
        }
        int color = Utils.getThemeColor(getContext(), attr);
        themeColors.put(attr, color);
        return color;
    }

    private static class StationDiffCallback extends DiffUtil.Callback {
        private final List<DataRadioStation> oldList;
        private final List<DataRadioStation> newList;

        StationDiffCallback(List<DataRadioStation> oldList, List<DataRadioStation> newList) {
            this.oldList = oldList;
            this.newList = newList;
        }

        @Override
        public int getOldListSize() {
            return oldList.size();
        }

        @Override
        public int getNewListSize() {
            return newList.size();
        }

        @Override
        // 无 UUID 旧电台按 StationId 回退比较，与 DataRadioStation 的回退查询路径一致
        @SuppressWarnings("deprecation")
        public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
            DataRadioStation oldItem = oldList.get(oldItemPosition);
            DataRadioStation newItem = newList.get(newItemPosition);
            if (!TextUtils.isEmpty(oldItem.StationUuid) || !TextUtils.isEmpty(newItem.StationUuid)) {
                return TextUtils.equals(oldItem.StationUuid, newItem.StationUuid);
            }
            return TextUtils.equals(oldItem.StationId, newItem.StationId)
                    && TextUtils.equals(oldItem.Name, newItem.Name);
        }

        @Override
        public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
            DataRadioStation a = oldList.get(oldItemPosition);
            DataRadioStation b = newList.get(newItemPosition);
            return TextUtils.equals(a.Name, b.Name)
                    && TextUtils.equals(a.Country, b.Country)
                    && TextUtils.equals(a.CountryCode, b.CountryCode)
                    && TextUtils.equals(a.State, b.State)
                    && TextUtils.equals(a.TagsAll, b.TagsAll)
                    && TextUtils.equals(a.Language, b.Language)
                    && TextUtils.equals(a.IconUrl, b.IconUrl)
                    && TextUtils.equals(a.HomePageUrl, b.HomePageUrl)
                    && TextUtils.equals(a.LastChangeTime, b.LastChangeTime)
                    && a.ClickCount == b.ClickCount
                    && a.ClickTrend == b.ClickTrend
                    && a.Votes == b.Votes
                    && a.Bitrate == b.Bitrate
                    && TextUtils.equals(a.Codec, b.Codec)
                    && a.Working == b.Working
                    && a.Hls == b.Hls
                    && a.DeletedOnServer == b.DeletedOnServer;
        }
    }

    private void notifyStationsChanged() {
        expandedPosition = -1;
        playingStationPosition = -1;

        shouldLoadIcons = Utils.shouldLoadIcons(getContext());

        highlightCurrentStation();

        notifyDataSetChanged();
    }

    @Override
    public StationViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        View v = inflater.inflate(resourceId, parent, false);

        return new StationViewHolder(v);
    }

    @SuppressLint("NewApi")
    private boolean isActivityUsable() {
        return activity != null && !activity.isFinishing()
                && (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN
                || !activity.isDestroyed());
    }

    @Override
    public void onBindViewHolder(final StationViewHolder holder, int position) {
        if (filteredStationsList == null || position < 0 || position >= filteredStationsList.size()) {
            return;
        }
        final DataRadioStation station = filteredStationsList.get(position);

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getContext().getApplicationContext());
        boolean useCircularIcons = Utils.useCircularIcons(getContext());
        // 电台自定义备注（Issue #54）：独立存储，按 uuid 读取；紧凑/网格模式不展示
        final String customNote = stationNoteManager.getNote(station.StationUuid);
        // 收藏状态每个条目只查一次：绑定路径上此前会重复查询 2~3 次
        final boolean inFavourites = favouriteManager.has(station.StationUuid);
        // 列表项根节点已是卡片：直接对 itemView 设背景色会抹掉圆角与卡片面色，改为设置卡片背景色。
        // 失效/已删除的标记底色统一走主题属性：亮色主题浅底深字，暗色主题深底浅字，避免文字与底色撞色。
        if (holder.itemView instanceof MaterialCardView) {
            MaterialCardView card = (MaterialCardView) holder.itemView;
            if (station.DeletedOnServer) {
                // 已被服务器删除
                card.setCardBackgroundColor(getThemeColor(R.attr.colorStationDeleted));
            } else if (!station.Working) {
                // 当前不可用
                card.setCardBackgroundColor(getThemeColor(R.attr.colorStationUnavailable));
            } else {
                card.setCardBackgroundColor(getThemeColor(R.attr.colorSurfaceCard));
            }
        } else if (station.DeletedOnServer) {
            holder.itemView.setBackgroundColor(getThemeColor(R.attr.colorStationDeleted));
        } else if (!station.Working) {
            holder.itemView.setBackgroundColor(getThemeColor(R.attr.colorStationUnavailable));
        } else {
            holder.itemView.setBackgroundColor(0x00000000);
        }

        if (!shouldLoadIcons) {
            holder.imageViewIcon.setVisibility(View.GONE);
        } else {
            // 视图复用时可能残留上一轮的隐藏状态，需显式恢复显示
            holder.imageViewIcon.setVisibility(View.VISIBLE);
            if (station.hasIcon()) {
                setupIcon(useCircularIcons, holder.imageViewIcon, holder.transparentImageView);
                PlayerServiceUtil.getStationIcon(holder.imageViewIcon, station.IconUrl, station.HomePageUrl, station.StationUuid, station.Name);
            } else if (!TextUtils.isEmpty(station.HomePageUrl)) {
                setupIcon(useCircularIcons, holder.imageViewIcon, holder.transparentImageView);
                PlayerServiceUtil.getStationIcon(holder.imageViewIcon, null, station.HomePageUrl, station.StationUuid, station.Name);
            } else {
                // 视图复用：同步 tag，避免图标缓存写入后按上一轮的电台刷新到错误的图片
                holder.imageViewIcon.setTag(R.id.tag_station_uuid, station.StationUuid);
                holder.imageViewIcon.setImageDrawable(StationPlaceholderUtils.createPlaceholderDrawable(getContext(), station.Name, station.StationUuid));
                // 占位底色跟随卡片表面色（主题属性），避免暗色下硬编码底色比卡片色更黑露出方框
                holder.imageViewIcon.setBackgroundColor(getThemeColor(R.attr.colorSurfaceCard));
                if (useCircularIcons) {
                    Utils.applyCircularIcon(holder.imageViewIcon, holder.transparentImageView);
                } else {
                    Utils.clearCircularIcon(holder.imageViewIcon, holder.transparentImageView);
                }
            }

            // 两种模式下的行高、图标尺寸与详情行可见性都必须显式设定：
            // 它们会被写进 ViewHolder 的 LayoutParams，仅设置紧凑模式的话，
            // 复用到的（或模式切换前已绑定的）条目会残留紧凑尺寸，外观与大图标模式几乎无差别
            if (prefs.getBoolean("compact_style", false))
                setupCompactStyle(holder);
            else
                setupStandardStyle(holder, prefs.getBoolean("station_notes_visible", false), customNote != null);

            if (prefs.getBoolean("icon_click_toggles_favorite", true)) {

                holder.imageViewIcon.setContentDescription(getContext().getApplicationContext().getString(inFavourites ? R.string.detail_unstar : R.string.detail_star));
                holder.imageViewIcon.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        if (favouriteManager.has(station.StationUuid)) {
                            StationActions.removeFromFavourites(getContext(), view, snackbarRecyclerView, station);
                        } else {
                            StationActions.markAsFavourite(getContext(), station);
                        }

                        int position = holder.getBindingAdapterPosition();
                        notifyItemChanged(position);
                    }
                });
            }
        }

        final boolean isExpanded = position == expandedPosition;
        holder.textViewTags.setVisibility(isExpanded ? View.GONE : View.VISIBLE);

        holder.buttonMore.setImageResource(isExpanded ? R.drawable.ic_expand_less_black_24dp : R.drawable.ic_expand_more_black_24dp);
        holder.buttonMore.setContentDescription(getContext().getApplicationContext().getString(isExpanded ? R.string.image_button_less : R.string.image_button_more));
        holder.buttonMore.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                // Notify prev item change
                if (expandedPosition != -1) {
                    notifyItemChanged(expandedPosition);
                }

                int position = holder.getBindingAdapterPosition();
                expandedPosition = isExpanded ? -1 : position;

                // Notify current item changed
                if (expandedPosition != -1) {
                    notifyItemChanged(expandedPosition);
                }
            }
        });

        // 确保电台名称可见（数据库里带 emoji 也按原样显示，避免与全屏播放器不一致）
        holder.textViewTitle.setText(station.Name != null ? station.Name : activity.getString(R.string.unknown_station));
        
        // 文字颜色统一走主题角色，不再按亮/暗主题硬编码
        // “正在播放”高亮色跟随预设配色（强调色）
        int highlightColor = getThemeColor(R.attr.presetAccentColor);

        if (playingStationPosition == position) {
            holder.textViewTitle.setTextColor(highlightColor);
            holder.textViewTitle.setTypeface(null, Typeface.BOLD);
            holder.frameLayout.setBackground(buildPlayingBorderDrawable(highlightColor));
            // 图标上的同色淡遮盖（约 30% 强调色）：恢复改版前“正在播放”图标的着色效果
            int overlayColor = Color.argb(80, Color.red(highlightColor), Color.green(highlightColor), Color.blue(highlightColor));
            holder.playingOverlay.setBackgroundColor(overlayColor);
            holder.playingOverlay.setVisibility(View.VISIBLE);
        } else {
            // 还原主题主文字色，避免 ViewHolder 复用残留上一首的强调色
            holder.textViewTitle.setTextColor(getThemeColor(R.attr.colorTextPrimary));
            holder.textViewTitle.setTypeface(null, Typeface.NORMAL);
            holder.frameLayout.setBackground(null);
            holder.playingOverlay.setVisibility(View.GONE);
        }

        // 圆形图标下高亮蒙层也要跟着裁成圆形，否则蒙层会在圆形图标四周露出方形色块
        if (useCircularIcons) {
            Utils.applyCircularIcon(holder.playingOverlay, null);
        } else {
            Utils.clearCircularIcon(holder.playingOverlay, null);
        }

        holder.textViewShortDescription.setText(station.getShortDetails(getContext()));
        holder.textViewTags.setText(station.TagsAll != null ? station.TagsAll.replace(",", ", ") : "");

        // 详情/标签为空时收起空行（收藏、历史中可能存在缺少码率、语言或标签的条目，
        // 例如旧版 M3U 导入的电台）：空 TextView 仍会占满一整行，
        // 会让电台名下方空出一片、卡片重心偏移。收起后标题在行内居中。
        // 国旗仍然显示在详情行起始位置；只要国家代码有效，即使码率/语言/州为空，
        // 也保留该行，避免旗帜被“空行收起”逻辑一起隐藏。
        Drawable flag = CountryFlagsLoader.getInstance().getFlag(activity, station.CountryCode);
        if (flag != null && flag.getMinimumHeight() > 0) {
            float k = flag.getMinimumWidth() / (float) flag.getMinimumHeight();
            float viewHeight = holder.textViewShortDescription.getTextSize();
            flag.setBounds(0, 0, (int) (k * viewHeight), (int) viewHeight);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            holder.textViewShortDescription.setCompoundDrawablesRelative(flag, null, null, null);
        } else {
            holder.textViewShortDescription.setCompoundDrawables(flag, null, null, null);
        }

        boolean compactStyle = prefs.getBoolean("compact_style", false);
        holder.textViewShortDescription.setVisibility(
                !compactStyle && (!TextUtils.isEmpty(holder.textViewShortDescription.getText()) || flag != null)
                        ? View.VISIBLE : View.GONE);
        holder.textViewTags.setVisibility(
                !isExpanded && !TextUtils.isEmpty(holder.textViewTags.getText())
                        ? View.VISIBLE : View.GONE);

        // 备注行内容：可见性由 setupStandard/CompactStyle 决定；
        // 显示开关打开时无备注也保留占位（空文本），保证所有卡片高度一致
        holder.textViewNote.setText(customNote != null ? customNote : "");
        holder.textViewNote.setCompoundDrawablesRelativeWithIntrinsicBounds(buildNoteIcon(), null, null, null);
        if (!shouldLoadIcons) {
            // 无图标模式不走 setupStandard/CompactStyle：显式隐藏备注行，避免复用残留可见性
            holder.textViewNote.setVisibility(View.GONE);
        }


        holder.starredStatusIcon.setVisibility(inFavourites ? View.VISIBLE : View.GONE);
        holder.starredStatusIcon.setContentDescription(inFavourites ? getContext().getString(R.string.action_favorite) : "");
        if (prefs.getBoolean("click_trend_icon_visible", true)) {
            if (station.ClickTrend < 0) {
                holder.imageTrend.setImageResource(R.drawable.ic_trending_down_black_24dp);
                holder.imageTrend.setContentDescription(getContext().getString(R.string.icon_click_trend_decreasing));
            } else if (station.ClickTrend > 0) {
                holder.imageTrend.setImageResource(R.drawable.ic_trending_up_black_24dp);
                holder.imageTrend.setContentDescription(getContext().getString(R.string.icon_click_trend_increasing));
            } else {
                holder.imageTrend.setImageResource(R.drawable.ic_trending_flat_black_24dp);
                holder.imageTrend.setContentDescription(getContext().getString(R.string.icon_click_trend_stable));
            }
        } else {
            holder.imageTrend.setVisibility(View.GONE);
        }

        if (isExpanded) {
            holder.viewDetails = holder.stubDetails == null ? holder.viewDetails : holder.stubDetails.inflate();
            holder.stubDetails = null;
            holder.viewTags = (TagsView) holder.viewDetails.findViewById(R.id.viewTags);
            holder.buttonVisitWebsite = holder.viewDetails.findViewById(R.id.buttonVisitWebsite);
            holder.buttonShare = holder.viewDetails.findViewById(R.id.buttonShare);
            holder.buttonBookmark = holder.viewDetails.findViewById(R.id.buttonBookmark);
            holder.buttonAddAlarm = holder.viewDetails.findViewById(R.id.buttonAddAlarm);
            holder.buttonEqualizerSettings = holder.viewDetails.findViewById(R.id.buttonEqualizerSettings);
            holder.buttonPlayInternalOrExternal = holder.viewDetails.findViewById(R.id.buttonPlayInRadioDroid);
            holder.buttonRefreshIcon = holder.viewDetails.findViewById(R.id.buttonRefreshIcon);
            holder.wrapperBookmark = holder.viewDetails.findViewById(R.id.wrapperBookmark);
            holder.wrapperEqualizer = holder.viewDetails.findViewById(R.id.wrapperEqualizer);

            holder.buttonVisitWebsite.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (isActivityUsable()) {
                        StationActions.openStationHomeUrl(activity, station);
                    }
                }
            });

            holder.buttonShare.setOnClickListener(view -> {
                if (isActivityUsable()) {
                    StationActions.share(activity, station);
                }
            });

            if (inFavourites) {
                // favorite stations should only be removed in the favorites view
                holder.wrapperBookmark.setVisibility(View.GONE);
            } else {
                // 视图复用时可能残留上一轮的隐藏状态，需显式恢复显示
                holder.wrapperBookmark.setVisibility(View.VISIBLE);
                holder.buttonBookmark.setOnClickListener(view -> {
                    StationActions.markAsFavourite(getContext(), station);
                    int position1 = holder.getBindingAdapterPosition();
                    notifyItemChanged(position1);
                });
            }

            holder.buttonEqualizerSettings.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (isActivityUsable()) {
                        Intent intent = new Intent(activity, net.programmierecke.radiodroid2.ui.EqualizerActivity.class);
                        intent.putExtra(EqualizerActivity.EXTRA_STATION_UUID, station.StationUuid);
                        intent.putExtra(EqualizerActivity.EXTRA_STATION_NAME, station.Name);
                        activity.startActivity(intent);
                    }
                }
            });

            holder.buttonAddAlarm.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    if (isActivityUsable()) {
                        StationActions.setAsAlarm(activity, station);
                    }
                }
            });

            if (prefs.getBoolean("play_external", false)) {
                holder.buttonPlayInternalOrExternal.setOnClickListener(v -> {
                    StationActions.playInRadioDroid(getContext(), station);
                });
            } else {
                Context context = getContext();
                holder.buttonPlayInternalOrExternal.setContentDescription(getContext().getString(R.string.detail_play_in_external_player));
                holder.buttonPlayInternalOrExternal.setImageDrawable(new IconicsDrawable(getContext(), CommunityMaterial.Icon2.cmd_play_box_outline).size(IconicsSize.dp(24)));
                holder.buttonPlayInternalOrExternal.setOnClickListener(v -> PlayStationTask.playExternal(station, context).run());
            }

            holder.buttonRefreshIcon.setOnClickListener(v -> {
                PlayerServiceUtil.forceRefreshStationIcon(station, holder.imageViewIcon);
            });

            // 社区投票按钮位于展开的详情操作行末位，与其它操作按钮同列
            holder.buttonVote = holder.viewDetails.findViewById(R.id.buttonVote);
            bindVoteButton(holder, station);
            String[] tags = station.TagsAll == null || station.TagsAll.isEmpty() ? new String[0] : station.TagsAll.split(",");
            holder.viewTags.setTags(Arrays.asList(tags));
            holder.viewTags.setTagSelectionCallback(tagSelectionCallback);

            // 备注行 + 编辑入口（Issue #54）：点击整行或铅笔图标弹出编辑对话框
            holder.textNoteDetail = holder.viewDetails.findViewById(R.id.textNoteDetail);
            holder.buttonEditNote = holder.viewDetails.findViewById(R.id.buttonEditNote);
            holder.textNoteDetail.setCompoundDrawablesRelativeWithIntrinsicBounds(buildNoteIcon(), null, null, null);
            if (TextUtils.isEmpty(customNote)) {
                holder.textNoteDetail.setText(R.string.note_add_hint);
                // 空备注占位提示用次要色弱化，不与正文备注争夺注意力
                holder.textNoteDetail.setTextColor(getThemeColor(R.attr.colorTextSecondary));
            } else {
                holder.textNoteDetail.setText(customNote);
                // 正文备注与 TextAppearance.RadioDroid.Note 及行首图标同用强调色
                holder.textNoteDetail.setTextColor(getThemeColor(R.attr.presetAccentColor));
            }
            View.OnClickListener editNoteListener = v -> {
                if (isActivityUsable()) {
                    StationNoteDialog.show(activity, station, null);
                }
            };
            holder.textNoteDetail.setOnClickListener(editNoteListener);
            holder.buttonEditNote.setOnClickListener(editNoteListener);
        }
        if (holder.viewDetails != null)
            holder.viewDetails.setVisibility(isExpanded ? View.VISIBLE : View.GONE);
    }

    @Override
    public int getItemCount() {
        if (filteredStationsList != null) {
            return filteredStationsList.size();
        }
        return 0;
    }

    @Override
    public void onSwiped(StationViewHolder viewHolder, int direction) {
        int pos = viewHolder.getBindingAdapterPosition();
        // 与 onClick 同类防护：列表更新期间（DiffUtil 派发、全量刷新中）侧滑到位会拿到
        // NO_POSITION(-1)，直接 get(-1) 会抛 IndexOutOfBoundsException（Issue #61 同类诱因）
        if (pos == RecyclerView.NO_POSITION || pos >= filteredStationsList.size()) {
            return;
        }
        stationActionsListener.onStationSwiped(filteredStationsList.get(pos));
    }

    @Override
    public void onDragged(RecyclerView recyclerView, RecyclerView.ViewHolder viewHolder, double dX, double dY) {

    }

    @Override
    public void onMoved(StationViewHolder viewHolder, int from, int to) {
        stationActionsListener.onStationMoved(from, to);

        // 同步内部显示列表，避免拖拽结束后再做 DiffUtil 时重复应用这次移动
        int low = Math.min(from, to);
        int high = Math.max(from, to);
        if (low >= 0 && high < filteredStationsList.size()) {
            Collections.rotate(filteredStationsList.subList(low, high + 1), Integer.signum(from - to));
        }

        notifyItemMoved(from, to);
    }

    @Override
    public void onMoveEnded(StationViewHolder viewHolder) {
        stationActionsListener.onStationMoveFinished();
    }

    @Override
    public void onDetachedFromRecyclerView(RecyclerView recyclerView) {
        LocalBroadcastManager.getInstance(getContext()).unregisterReceiver(updateUIReceiver);
    }

    public StationsFilter getFilter() {
        if (filter == null) {
            filter = new StationsFilter(getContext(), new StationsFilter.DataProvider() {
                @Override
                public List<DataRadioStation> getOriginalStationList() {
                    return stationsList;
                }

                @Override
                public void notifyFilteredStationsChanged(StationsFilter.SearchStatus status, List<DataRadioStation> filteredStations) {
                    filteredStationsList = filteredStations;

                    notifyStationsChanged();

                    if (filterListener != null) {
                        filterListener.onSearchCompleted(status);
                    }
                }
            });
        }

        return filter;
    }

    Context getContext() {
        return activity;
    }

    void setupIcon(boolean useCircularIcons, ImageView imageView, ImageView transparentImageView) {
        // 图标底色跟随卡片表面色（主题属性）：此前暗色硬编码 windowBackgroundDark(#121214)
        // 比卡片色(#1E1E20)更黑，无图标/图标未覆盖整格时露出“黑色方框”；
        // 浅色两值恰好同为白色掩盖了问题。改走主题属性后 8 套配色 × 亮暗自动一致
        imageView.setBackgroundColor(getThemeColor(R.attr.colorSurfaceCard));
        // 圆形图标优先用 Outline 真裁剪（背景与位图一起裁成圆形，不依赖容器底色，故不会出现方框色差）；
        // 低版本回退到「透明圆环遮罩」方案。非圆形时必须清除裁剪，否则视图复用时残留圆形外观。
        if (useCircularIcons) {
            Utils.applyCircularIcon(imageView, transparentImageView);
        } else {
            Utils.clearCircularIcon(imageView, transparentImageView);
        }
    }

    /**
     * 构建“正在播放”高亮方框：直角（不圆角）细描边，与图标留出空隙。
     * 描边宽度用 dp 换算：此前直接传 px（3px，高密度屏上过细），后来修正成 3dp 又偏粗，现取 2dp。
     */
    GradientDrawable buildPlayingBorderDrawable(int color) {
        float density = getContext().getResources().getDisplayMetrics().density;
        GradientDrawable borderDrawable = new GradientDrawable();
        borderDrawable.setShape(GradientDrawable.RECTANGLE);
        borderDrawable.setCornerRadius(0);
        borderDrawable.setStroke(Math.max(1, Math.round(2 * density)), color);
        borderDrawable.setColor(Color.TRANSPARENT);
        return borderDrawable;
    }

    private void setupCompactStyle(final StationViewHolder holder) {
        int containerSize = (int) getContext().getResources().getDimension(R.dimen.compact_style_icon_container_width);
        int iconSize = (int) getContext().getResources().getDimension(R.dimen.compact_style_icon_width);

        holder.layoutMain.setMinimumHeight((int) getContext().getResources().getDimension(R.dimen.compact_style_item_minimum_height));
        // 图标容器必须宽高相等，否则“正在播放”高亮方框会出现缺边
        holder.frameLayout.getLayoutParams().width = containerSize;
        holder.frameLayout.getLayoutParams().height = containerSize;
        holder.imageViewIcon.getLayoutParams().width = iconSize;
        holder.imageViewIcon.getLayoutParams().height = iconSize;
        // 高亮遮罩与圆形遮罩需与图标同尺寸，保证方框紧贴图标
        holder.playingOverlay.getLayoutParams().width = iconSize;
        holder.playingOverlay.getLayoutParams().height = iconSize;
        holder.transparentImageView.getLayoutParams().width = (int) getContext().getResources().getDimension(R.dimen.compact_style_icon_width);
        holder.transparentImageView.getLayoutParams().height = (int) getContext().getResources().getDimension(R.dimen.compact_style_icon_height);

        holder.textViewShortDescription.setVisibility(View.GONE);
        // 紧凑模式始终不显示备注行（Issue #54）
        holder.textViewNote.setVisibility(View.GONE);
    }

    /**
     * 大图标模式（未勾选「紧凑模式」）：大图标 + 行高按布局默认值，并显示电台详情行。
     * 与 {@link #setupCompactStyle} 成对，保证两种模式相互切换、条目复用时外观一致。
     *
     * @param showNoteRow 备注显示开关（station_notes_visible）：关闭时不渲染备注行，卡片维持原高度；
     *                    打开时所有卡片统一放下一行备注，无备注的以 INVISIBLE 占位保持高度整齐
     * @param hasNote     当前电台是否有备注内容
     */
    private void setupStandardStyle(final StationViewHolder holder, boolean showNoteRow, boolean hasNote) {
        int iconSize = (int) getContext().getResources().getDimension(R.dimen.icon_station_list);
        // 图标容器必须比图标大，否则「正在播放」高亮边框（画在容器背景上，位于子视图之下）会被图标盖住
        int frameSize = (int) getContext().getResources().getDimension(R.dimen.icon_station_list_frame);

        holder.layoutMain.setMinimumHeight((int) getContext().getResources().getDimension(R.dimen.item_height_standard));
        holder.frameLayout.getLayoutParams().width = frameSize;
        holder.frameLayout.getLayoutParams().height = frameSize;
        holder.imageViewIcon.getLayoutParams().width = iconSize;
        holder.imageViewIcon.getLayoutParams().height = iconSize;
        holder.playingOverlay.getLayoutParams().width = iconSize;
        holder.playingOverlay.getLayoutParams().height = iconSize;
        holder.transparentImageView.getLayoutParams().width = iconSize;
        holder.transparentImageView.getLayoutParams().height = iconSize;

        holder.textViewShortDescription.setVisibility(View.VISIBLE);

        if (showNoteRow) {
            // 无备注时以 INVISIBLE 占位（与 VISIBLE 同高），保证列表高度整齐；
            // 复用时必须双向重设，避免残留上一条目的可见状态
            holder.textViewNote.setVisibility(hasNote ? View.VISIBLE : View.INVISIBLE);
        } else {
            holder.textViewNote.setVisibility(View.GONE);
        }
    }

    /**
     * 备注行首小图标：跟随预设强调色，便于与官方标签/详情区分识别。
     */
    private Drawable buildNoteIcon() {
        return new IconicsDrawable(getContext(), GoogleMaterial.Icon.gmd_description)
                .size(IconicsSize.dp(12))
                .color(IconicsColor.colorInt(getThemeColor(R.attr.presetAccentColor)));
    }

    /**
     * 社区点赞投票按钮（位于展开的详情操作行）：未投票为空心心形，已投票（含撤销窗口）为红色实心心形
     * （与黄色收藏五角星区分）。点击后进入撤销窗口，窗口内再次点击即撤销。
     */
    private void bindVoteButton(final StationViewHolder holder, final DataRadioStation station) {
        if (holder.buttonVote == null) {
            return;
        }
        final Context voteContext = holder.itemView.getContext();
        final boolean active = VoteReporter.isActive(voteContext, station.StationUuid);
        holder.buttonVote.setImageResource(active ? R.drawable.ic_heart_24dp : R.drawable.ic_heart_border_24dp);
        ImageViewCompat.setImageTintList(holder.buttonVote, ColorStateList.valueOf(active
                ? ContextCompat.getColor(voteContext, R.color.vote_heart_red)
                : getThemeColor(R.attr.iconsInItemBackgroundColor)));
        holder.buttonVote.setContentDescription(voteContext.getString(active ? R.string.action_voted : R.string.action_vote));
        // 状态变化通过 RADIO_STATION_LOCAL_INFO_CHAGED 广播回到本行刷新（见 VoteReporter）
        holder.buttonVote.setOnClickListener(v -> {
            if (VoteReporter.isVoted(voteContext, station.StationUuid)) {
                // 票已上报，社区端点没有减票能力，只如实提示
                Toast.makeText(voteContext, R.string.vote_already, Toast.LENGTH_SHORT).show();
                return;
            }
            if (VoteReporter.isPending(voteContext, station.StationUuid)) {
                // 撤销窗口内再次点击视为反悔
                VoteReporter.undo(voteContext, station.StationUuid);
                return;
            }
            if (VoteReporter.voteDeferred(voteContext, station, null)) {
                VoteReporter.showUndoSnackbar(voteContext, holder.itemView, station);
            }
        });
    }

    private void highlightCurrentStation() {
        if (!PlayerServiceUtil.isPlaying()) {
            if (playingStationPosition != -1) {
                int oldPosition = playingStationPosition;
                playingStationPosition = -1;
                if (oldPosition > -1)
                    notifyItemChanged(oldPosition);
            }
            return;
        }
        if (filteredStationsList == null) return;

        int oldPlayingStationPosition = playingStationPosition;
        playingStationPosition = -1;

        String currentStationUuid = PlayerServiceUtil.getStationId();
        for (int i = 0; i < filteredStationsList.size(); i++) {
            if (filteredStationsList.get(i).StationUuid.equals(currentStationUuid)) {
                playingStationPosition = i;
                break;
            }
        }
        if (playingStationPosition != oldPlayingStationPosition) {
            if (oldPlayingStationPosition > -1)
                notifyItemChanged(oldPlayingStationPosition);
            if (playingStationPosition > -1)
                notifyItemChanged(playingStationPosition);
        }
    }

    private void notifyChangedByStationUuid(String uuid) {
        // TODO: Iterate through view holders instead of whole collection
        for (int i = 0; i < filteredStationsList.size(); i++) {
            if (filteredStationsList.get(i).StationUuid.equals(uuid)) {
                notifyItemChanged(i);
                break;
            }
        }
    }
}
