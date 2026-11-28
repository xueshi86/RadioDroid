package net.programmierecke.radiodroid2.players.selector;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.cast.CastRoute;
import net.programmierecke.radiodroid2.dlna.DlnaDevice;
import net.programmierecke.radiodroid2.dlna.DlnaManager;
import net.programmierecke.radiodroid2.players.PlayStationTask;
import net.programmierecke.radiodroid2.players.mpd.MPDClient;
import net.programmierecke.radiodroid2.players.mpd.MPDServerData;
import net.programmierecke.radiodroid2.players.mpd.tasks.MPDChangeVolumeTask;
import net.programmierecke.radiodroid2.players.mpd.tasks.MPDPauseTask;
import net.programmierecke.radiodroid2.players.mpd.tasks.MPDResumeTask;
import net.programmierecke.radiodroid2.players.mpd.tasks.MPDStopTask;
import net.programmierecke.radiodroid2.service.PauseReason;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class PlayerSelectorAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    /** DLNA 分区的占位行（搜索中 / 未找到设备），不属于 PlayerType 枚举。 */
    private static final int TYPE_DLNA_HINT = 100;

    interface ActionListener {
        void editServer(@NonNull MPDServerData mpdServerData);

        void removeServer(@NonNull MPDServerData mpdServerData);
    }

    /**
     * 固定行（本机 / 外部 / Cast 会话 / Cast 设备 / DLNA 设备 / 分组标题）。
     * 与 PlayerType 的区别是这里可以携带标题资源或具体设备对象，避免用下标差去猜位置。
     */
    private static class Row {
        final int type;
        @StringRes
        final int headerRes;
        @Nullable
        final CastRoute castRoute;
        @Nullable
        final DlnaDevice dlnaDevice;

        private Row(int type, @StringRes int headerRes, @Nullable CastRoute castRoute,
                    @Nullable DlnaDevice dlnaDevice) {
            this.type = type;
            this.headerRes = headerRes;
            this.castRoute = castRoute;
            this.dlnaDevice = dlnaDevice;
        }

        static Row of(int type) {
            return new Row(type, 0, null, null);
        }

        static Row header(@StringRes int headerRes) {
            return new Row(PlayerType.SECTION_HEADER.getValue(), headerRes, null, null);
        }

        static Row cast(@NonNull CastRoute route) {
            return new Row(PlayerType.CAST_DEVICE.getValue(), 0, route, null);
        }

        static Row dlna(@NonNull DlnaDevice device) {
            return new Row(PlayerType.DLNA_DEVICE.getValue(), 0, null, device);
        }

        static Row hint(@StringRes int textRes) {
            return new Row(TYPE_DLNA_HINT, textRes, null, null);
        }
    }

    private class RowViewHolder extends RecyclerView.ViewHolder {
        final ImageView imgType;
        final TextView textViewTitle;
        final TextView textViewSubtitle;
        final ImageButton btnPlay;
        final ImageButton btnMore;

        RowViewHolder(@NonNull View itemView) {
            super(itemView);

            imgType = itemView.findViewById(R.id.imgType);
            textViewTitle = itemView.findViewById(R.id.textViewTitle);
            textViewSubtitle = itemView.findViewById(R.id.textViewSubtitle);
            btnPlay = itemView.findViewById(R.id.buttonPlay);
            btnMore = itemView.findViewById(R.id.buttonMore);
        }
    }

    private class HeaderViewHolder extends RecyclerView.ViewHolder {
        final TextView textViewHeader;

        HeaderViewHolder(@NonNull View itemView) {
            super(itemView);
            textViewHeader = (TextView) itemView;
        }
    }

    private final LayoutInflater inflater;
    private final Context context;
    private final RadioDroidApp radioDroidApp;

    private final boolean showPlayInExternal;

    private final List<Row> rows = new ArrayList<>();

    private DataRadioStation stationToPlay;

    private ActionListener actionListener;

    private final MPDClient mpdClient;
    private List<MPDServerData> mpdServers = new ArrayList<>();
    private List<CastRoute> castRoutes = new ArrayList<>();
    private List<DlnaDevice> dlnaDevices = new ArrayList<>();

    private boolean mpdSectionVisible;

    protected PlayerSelectorAdapter(@NonNull Context context, @Nullable DataRadioStation stationToPlay) {
        this.radioDroidApp = (RadioDroidApp) context.getApplicationContext();

        this.context = context;
        this.inflater = LayoutInflater.from(context);

        this.mpdClient = radioDroidApp.getMpdClient();
        this.stationToPlay = stationToPlay;

        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
        showPlayInExternal = sharedPref.getBoolean("play_external", false) && stationToPlay != null;

        rebuildRows();
    }

    public void setActionListener(ActionListener actionListener) {
        this.actionListener = actionListener;
    }

    public void setCastRoutes(@Nullable List<CastRoute> routes) {
        List<CastRoute> next = routes == null ? new ArrayList<>() : new ArrayList<>(routes);
        if (sameCastRoutes(castRoutes, next)) {
            return;
        }
        castRoutes = next;
        rebuildRows();
    }

    public void setDlnaDevices(@Nullable List<DlnaDevice> devices) {
        List<DlnaDevice> next = devices == null ? new ArrayList<>() : new ArrayList<>(devices);
        if (sameDlnaDevices(dlnaDevices, next)) {
            return;
        }
        dlnaDevices = next;
        rebuildRows();
    }

    void setEntries(List<MPDServerData> mpdServers) {
        this.mpdServers = mpdServers == null ? new ArrayList<>() : mpdServers;

        boolean showMpdSection = mpdClient.isMpdEnabled() || !this.mpdServers.isEmpty();
        if (showMpdSection != mpdSectionVisible) {
            rebuildRows();
        } else {
            notifyDataSetChanged();
        }
    }

    /** MPD 启用状态变化后刷新分组标题（启用后即使还没有服务器也显示 MPD 分区）。 */
    void refreshSections() {
        rebuildRows();
    }

    /** 发现开始/结束后刷新 DLNA 分区的“搜索中 / 未找到”占位提示。 */
    void refreshDlnaSection() {
        rebuildRows();
    }

    private static boolean sameCastRoutes(@NonNull List<CastRoute> a, @NonNull List<CastRoute> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).id.equals(b.get(i).id) || !a.get(i).name.equals(b.get(i).name)) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameDlnaDevices(@NonNull List<DlnaDevice> a, @NonNull List<DlnaDevice> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            DlnaDevice left = a.get(i);
            DlnaDevice right = b.get(i);
            // 除名字外还要比较控制地址：设备换 IP 后 DlnaManager 会替换成新对象，
            // 只比 UDN+名字会把旧对象留在适配器里，点击时用的是失效的控制地址。
            if (!left.udn.equals(right.udn)
                    || !left.getDisplayName().equals(right.getDisplayName())
                    || !left.location.equals(right.location)
                    || !left.avTransportControlUrl.equals(right.avTransportControlUrl)
                    || !Objects.equals(left.renderingControlUrl, right.renderingControlUrl)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 重新构建固定行：本机与外部 → Cast → DLNA → MPD 分区标题（MPD 服务器行由 LiveData 追加在末尾）。
     */
    private void rebuildRows() {
        rows.clear();

        if (stationToPlay != null) {
            rows.add(Row.of(PlayerType.RADIODROID.getValue()));
            if (showPlayInExternal) {
                rows.add(Row.of(PlayerType.EXTERNAL.getValue()));
            }
        }

        boolean castSession = radioDroidApp.getCastHandler().isCastSessionAvailable();
        if (castSession || !castRoutes.isEmpty()) {
            rows.add(Row.header(R.string.player_selector_section_cast));
            if (castSession) {
                rows.add(Row.of(PlayerType.CAST.getValue()));
            }
            for (CastRoute route : castRoutes) {
                rows.add(Row.cast(route));
            }
        }

        if (!dlnaDevices.isEmpty()) {
            rows.add(Row.header(R.string.player_selector_section_dlna));
            for (DlnaDevice device : dlnaDevices) {
                rows.add(Row.dlna(device));
            }
        } else {
            // 始终显示 DLNA 分区：没有设备时给出“搜索中/未找到”提示，避免功能看起来不存在
            rows.add(Row.header(R.string.player_selector_section_dlna));
            boolean discovering = radioDroidApp.getDlnaManager().isDiscovering();
            rows.add(Row.hint(discovering ? R.string.dlna_searching : R.string.dlna_no_devices));
        }

        mpdSectionVisible = mpdClient.isMpdEnabled() || !mpdServers.isEmpty();
        if (mpdSectionVisible) {
            rows.add(Row.header(R.string.player_selector_section_mpd));
        }

        notifyDataSetChanged();
    }

    public void notifyRadioDroidPlaybackStateChanged() {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).type == PlayerType.RADIODROID.getValue()) {
                notifyItemChanged(i);
                return;
            }
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == PlayerType.SECTION_HEADER.getValue()) {
            View headerView = inflater.inflate(R.layout.list_item_section_header, parent, false);
            return new HeaderViewHolder(headerView);
        }

        View itemView = inflater.inflate(R.layout.list_item_play_in, parent, false);
        return new RowViewHolder(itemView);
    }

    @Override
    public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, int position) {
        if (holder.getItemViewType() == PlayerType.SECTION_HEADER.getValue()) {
            HeaderViewHolder headerHolder = (HeaderViewHolder) holder;
            headerHolder.textViewHeader.setText(rows.get(position).headerRes);
            return;
        }

        RowViewHolder rowHolder = (RowViewHolder) holder;
        rowHolder.imgType.setVisibility(View.VISIBLE);

        // MPD 服务器行来自 LiveData，排在固定行之后
        if (holder.getItemViewType() == PlayerType.MPD_SERVER.getValue()) {
            holder.itemView.setOnClickListener(null);
            rowHolder.btnMore.setVisibility(View.GONE);
            rowHolder.btnMore.setOnClickListener(null);
            rowHolder.btnPlay.setVisibility(View.VISIBLE);
            rowHolder.btnPlay.setOnClickListener(null);
            rowHolder.textViewSubtitle.setVisibility(View.GONE);
            bindMpdServer(rowHolder, position);
            return;
        }

        Row row = rows.get(position);

        // 复用时先把可选项复位，避免上一行状态残留
        rowHolder.itemView.setOnClickListener(null);
        rowHolder.btnMore.setOnClickListener(null);
        rowHolder.btnMore.setVisibility(View.GONE);
        rowHolder.btnPlay.setVisibility(View.VISIBLE);
        rowHolder.textViewSubtitle.setVisibility(View.GONE);

        if (row.type == TYPE_DLNA_HINT) {
            bindDlnaHint(rowHolder, row.headerRes);
        } else if (row.type == PlayerType.RADIODROID.getValue()) {
            bindRadioDroid(rowHolder);
        } else if (row.type == PlayerType.EXTERNAL.getValue()) {
            bindExternal(rowHolder);
        } else if (row.type == PlayerType.CAST.getValue()) {
            bindCastSession(rowHolder);
        } else if (row.type == PlayerType.CAST_DEVICE.getValue() && row.castRoute != null) {
            bindCastDevice(rowHolder, row.castRoute);
        } else if (row.type == PlayerType.DLNA_DEVICE.getValue() && row.dlnaDevice != null) {
            bindDlnaDevice(rowHolder, row.dlnaDevice);
        }
    }

    private void bindDlnaHint(@NonNull RowViewHolder holder, @StringRes int textRes) {
        holder.imgType.setVisibility(View.GONE);
        holder.btnPlay.setVisibility(View.GONE);
        holder.textViewTitle.setText(textRes);
        holder.textViewSubtitle.setVisibility(View.GONE);
    }

    private void bindRadioDroid(@NonNull RowViewHolder holder) {
        applyIconTint(holder.imgType, true);
        holder.imgType.setImageResource(R.drawable.ic_play_in_radiodroid_24dp);
        holder.textViewTitle.setText(R.string.app_name);

        // isPlaying() 在投放模式下返回的是音箱状态，本地行必须只看本地播放器
        boolean remoteDlna = PlayerServiceUtil.isRemoteDlnaPlayback();
        boolean localPlaying = !remoteDlna && PlayerServiceUtil.isPlaying();
        setAction(holder, localPlaying ? R.drawable.ic_pause_24dp : R.drawable.ic_play_arrow_24dp,
                localPlaying ? R.string.detail_pause : R.string.detail_play);

        Runnable action = () -> {
            if (PlayerServiceUtil.isRemoteDlnaPlayback()) {
                // 投放中本机是空闲的：停止投放，并在手机上播放当前电台
                DataRadioStation station = resolveStationToPlay();
                radioDroidApp.getDlnaManager().stop();
                if (station != null) {
                    // 等退出投放的主线程任务完成后再启动本地播放
                    holder.itemView.post(() -> Utils.play(radioDroidApp, station));
                }
                return;
            }
            if (PlayerServiceUtil.isPlaying()) {
                if (PlayerServiceUtil.isRecording()) {
                    PlayerServiceUtil.stopRecording();
                }
                PlayerServiceUtil.pause(PauseReason.USER);
            } else {
                radioDroidApp.getDlnaManager().stop();
                DataRadioStation station = resolveStationToPlay();
                if (station != null) {
                    Utils.play(radioDroidApp, station);
                }
            }
        };
        holder.btnPlay.setOnClickListener(view -> action.run());
        holder.itemView.setOnClickListener(view -> action.run());
    }

    private void bindExternal(@NonNull RowViewHolder holder) {
        applyIconTint(holder.imgType, true);
        holder.imgType.setImageResource(R.drawable.ic_share_24dp);
        holder.textViewTitle.setText(R.string.action_play_in_external);
        setAction(holder, R.drawable.ic_play_arrow_24dp, R.string.detail_play);

        Runnable action = () -> PlayStationTask.playExternal(resolveStationToPlay(), context).run();
        holder.btnPlay.setOnClickListener(view -> action.run());
        holder.itemView.setOnClickListener(view -> action.run());
    }

    private void bindCastSession(@NonNull RowViewHolder holder) {
        applyIconTint(holder.imgType, true);
        holder.imgType.setImageResource(R.drawable.ic_cast_24dp);
        holder.textViewTitle.setText(R.string.cast_session_row_title);
        setAction(holder, R.drawable.ic_play_arrow_24dp, R.string.detail_play);

        Runnable action = () -> PlayStationTask.playCAST(resolveStationToPlay(), context).run();
        holder.btnPlay.setOnClickListener(view -> action.run());
        holder.itemView.setOnClickListener(view -> action.run());
    }

    private void bindCastDevice(@NonNull RowViewHolder holder, @NonNull CastRoute route) {
        applyIconTint(holder.imgType, true);
        holder.imgType.setImageResource(R.drawable.ic_cast_24dp);
        holder.textViewTitle.setText(route.name);
        setAction(holder, R.drawable.ic_play_arrow_24dp, R.string.detail_play);

        Runnable action = () -> {
            DataRadioStation station = resolveStationToPlay();
            if (station != null) {
                PlayStationTask.playCASTOnRoute(station, context, route).run();
            }
        };
        holder.btnPlay.setOnClickListener(view -> action.run());
        holder.itemView.setOnClickListener(view -> action.run());
    }

    private void bindDlnaDevice(@NonNull RowViewHolder holder, @NonNull DlnaDevice device) {
        DlnaManager dlnaManager = radioDroidApp.getDlnaManager();
        boolean isCurrentDevice = dlnaManager.isCurrentDevice(device);
        boolean isCurrentStation = stationToPlay != null && dlnaManager.isCurrentStation(stationToPlay);

        applyIconTint(holder.imgType, true);
        holder.imgType.setImageResource(R.drawable.ic_volume_up_24dp);
        holder.textViewTitle.setText(device.getDisplayName());

        DataRadioStation dlnaStation = dlnaManager.getCurrentStation();
        boolean devicePlaying = isCurrentDevice && dlnaManager.isPlaying();
        boolean sameStation = stationToPlay == null || isCurrentStation;

        // 音箱正在放“别的电台”时，给出提示但按钮仍是播放三角：点它把当前电台投过去覆盖
        if (devicePlaying && !isCurrentStation && dlnaStation != null) {
            holder.textViewSubtitle.setVisibility(View.VISIBLE);
            holder.textViewSubtitle.setText(context.getString(R.string.dlna_now_playing, dlnaStation.Name));
        }

        if (devicePlaying && sameStation) {
            // 音箱放的就是当前电台：显示暂停，点击停止
            setAction(holder, R.drawable.ic_pause_24dp, R.string.detail_pause);
            holder.btnPlay.setOnClickListener(view -> dlnaManager.pause());
            holder.itemView.setOnClickListener(view -> dlnaManager.pause());
        } else if (isCurrentDevice && dlnaManager.isPaused() && sameStation) {
            setAction(holder, R.drawable.ic_play_arrow_24dp, R.string.detail_play);
            holder.btnPlay.setOnClickListener(view -> dlnaManager.resume());
            holder.itemView.setOnClickListener(view -> dlnaManager.resume());
        } else {
            // 音箱空闲/已停止，或正在放别的电台：显示播放，点击把当前电台投过去
            setAction(holder, R.drawable.ic_play_arrow_24dp, R.string.detail_play);
            Runnable action = () -> {
                DataRadioStation station = resolveStationToPlay();
                if (station != null) {
                    PlayStationTask.playDLNA(station, context, device).run();
                }
            };
            holder.btnPlay.setOnClickListener(view -> action.run());
            holder.itemView.setOnClickListener(view -> action.run());
        }

        // 当前正在使用的音箱提供溢出菜单：停止投放、音量增减
        if (isCurrentDevice) {
            holder.btnMore.setVisibility(View.VISIBLE);
            holder.btnMore.setOnClickListener(view -> showDlnaMenu(view, dlnaManager));
        }
    }

    private void showDlnaMenu(@NonNull View anchor, @NonNull DlnaManager dlnaManager) {
        PopupMenu menu = new PopupMenu(context, anchor);
        menu.getMenuInflater().inflate(R.menu.menu_dlna_device, menu.getMenu());
        menu.setOnMenuItemClickListener(menuItem -> {
            int itemId = menuItem.getItemId();
            if (itemId == R.id.action_stop) {
                dlnaManager.stop();
            } else if (itemId == R.id.action_volume_down) {
                dlnaManager.adjustVolume(-10);
            } else if (itemId == R.id.action_volume_up) {
                dlnaManager.adjustVolume(10);
            }
            return true;
        });
        menu.show();
    }

    private void bindMpdServer(@NonNull RowViewHolder holder, int position) {
        if (position < rows.size()) {
            return;
        }
        final MPDServerData mpdServerData = mpdServers.get(position - rows.size());

        holder.textViewTitle.setText(mpdServerData.name);
        holder.textViewSubtitle.setVisibility(View.VISIBLE);
        holder.btnMore.setVisibility(View.VISIBLE);

        if (mpdServerData.connected) {
            holder.textViewSubtitle.setText(mpdServerData.volume + "%");
            holder.imgType.setImageTintList(null);
            holder.imgType.setImageResource(R.drawable.ic_mpd_connected_24dp);
        } else {
            holder.textViewSubtitle.setText(R.string.mpd_no_connection);
            holder.imgType.setImageTintList(null);
            holder.imgType.setImageResource(R.drawable.ic_mpd_disconnected_24dp);
        }

        boolean playing = mpdServerData.status == MPDServerData.Status.Playing;
        boolean canControl = mpdServerData.connected
                && (stationToPlay != null || mpdServerData.status != MPDServerData.Status.Idle);

        if (canControl) {
            holder.btnPlay.setVisibility(View.VISIBLE);
            if (playing) {
                setAction(holder, R.drawable.ic_pause_24dp, R.string.detail_pause);
                Runnable action = () -> mpdClient.enqueueTask(mpdServerData, new MPDPauseTask(null));
                holder.btnPlay.setOnClickListener(view -> action.run());
                holder.itemView.setOnClickListener(view -> action.run());
            } else if (stationToPlay == null) {
                setAction(holder, R.drawable.ic_play_arrow_24dp, R.string.detail_play);
                Runnable action = () -> mpdClient.enqueueTask(mpdServerData, new MPDResumeTask(null));
                holder.btnPlay.setOnClickListener(view -> action.run());
                holder.itemView.setOnClickListener(view -> action.run());
            } else {
                setAction(holder, R.drawable.ic_play_arrow_24dp, R.string.detail_play);
                Runnable action = () -> PlayStationTask.playMPD(mpdClient, mpdServerData, stationToPlay, context).run();
                holder.btnPlay.setOnClickListener(view -> action.run());
                holder.itemView.setOnClickListener(view -> action.run());
            }
        } else {
            holder.btnPlay.setVisibility(View.GONE);
        }

        holder.btnMore.setOnClickListener(view -> showMpdMenu(view, mpdServerData));
    }

    private void showMpdMenu(@NonNull View anchor, @NonNull MPDServerData mpdServerData) {
        final PopupMenu dropDownMenu = new PopupMenu(context, anchor);
        dropDownMenu.getMenuInflater().inflate(R.menu.menu_mpd_server, dropDownMenu.getMenu());

        boolean playing = mpdServerData.status == MPDServerData.Status.Playing;
        boolean idle = mpdServerData.status == MPDServerData.Status.Idle;

        dropDownMenu.getMenu().findItem(R.id.action_play).setVisible(stationToPlay != null && !playing);
        dropDownMenu.getMenu().findItem(R.id.action_pause).setVisible(playing);
        dropDownMenu.getMenu().findItem(R.id.action_stop).setVisible(mpdServerData.connected && !idle);
        dropDownMenu.getMenu().findItem(R.id.action_volume_down).setVisible(mpdServerData.connected && !idle);
        dropDownMenu.getMenu().findItem(R.id.action_volume_up).setVisible(mpdServerData.connected && !idle);

        dropDownMenu.setOnMenuItemClickListener(menuItem -> {
            int itemId = menuItem.getItemId();
            if (itemId == R.id.action_edit) {
                if (actionListener != null) {
                    actionListener.editServer(mpdServerData);
                }
            } else if (itemId == R.id.action_remove) {
                if (actionListener != null) {
                    actionListener.removeServer(mpdServerData);
                }
            } else if (itemId == R.id.action_play) {
                if (stationToPlay != null) {
                    PlayStationTask.playMPD(mpdClient, mpdServerData, stationToPlay, context).run();
                }
            } else if (itemId == R.id.action_pause) {
                mpdClient.enqueueTask(mpdServerData, new MPDPauseTask(null));
            } else if (itemId == R.id.action_stop) {
                mpdClient.enqueueTask(mpdServerData, new MPDStopTask(null));
            } else if (itemId == R.id.action_volume_down) {
                mpdClient.enqueueTask(mpdServerData, new MPDChangeVolumeTask(-10, null, mpdServerData));
            } else if (itemId == R.id.action_volume_up) {
                mpdClient.enqueueTask(mpdServerData, new MPDChangeVolumeTask(10, null, mpdServerData));
            }

            return true;
        });

        dropDownMenu.show();
    }

    private void setAction(@NonNull RowViewHolder holder, int iconRes, int contentDescriptionRes) {
        holder.btnPlay.setImageResource(iconRes);
        holder.btnPlay.setContentDescription(context.getString(contentDescriptionRes));
    }

    private void applyIconTint(@NonNull ImageView imageView, boolean tinted) {
        if (tinted) {
            int color = MaterialColors.getColor(imageView, R.attr.colorTextSecondary);
            imageView.setImageTintList(ColorStateList.valueOf(color));
        } else {
            imageView.setImageTintList(null);
        }
    }

    @Nullable
    private DataRadioStation resolveStationToPlay() {
        if (stationToPlay != null) {
            return stationToPlay;
        }
        return PlayerServiceUtil.getCurrentStation();
    }

    @Override
    public int getItemViewType(int position) {
        if (position >= rows.size()) {
            return PlayerType.MPD_SERVER.getValue();
        }
        return rows.get(position).type;
    }

    @Override
    public int getItemCount() {
        return mpdServers.size() + rows.size();
    }
}
