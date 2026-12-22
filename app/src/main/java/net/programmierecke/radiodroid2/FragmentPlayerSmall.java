package net.programmierecke.radiodroid2;

import android.app.Activity;
import android.app.Application;
import android.content.*;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.*;
import android.widget.*;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.fragment.app.Fragment;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;


import net.programmierecke.radiodroid2.history.TrackHistoryRepository;
import net.programmierecke.radiodroid2.players.mpd.MPDClient;
import net.programmierecke.radiodroid2.service.ConnectivityChecker;
import net.programmierecke.radiodroid2.service.ConnectivityChecker.ConnectionType;
import net.programmierecke.radiodroid2.service.PauseReason;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.ui.StationPlaceholderUtils;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationActions;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;


public class FragmentPlayerSmall extends Fragment {
    /** 设置项：是否显示网络状况指示灯 */
    private static final String PREF_NETWORK_INDICATOR_VISIBLE =
            net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.PREF_VISIBLE;
    /** 设置项：是否允许指示灯呼吸闪烁 */
    private static final String PREF_NETWORK_INDICATOR_PULSE =
            net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.PREF_PULSE;

    private TrackHistoryRepository trackHistoryRepository;

    public enum Role {
        HEADER,
        PLAYER
    }

    public interface Callback {
        void onToggle();
    }

    private MPDClient mpdClient;

    private BroadcastReceiver updateUIReceiver;

    private Callback callback;

    private Role role = Role.PLAYER;

    private TextView textViewStationName;
    private TextView textViewLiveInfo;

    private TextView textViewLiveInfoBig;

    private ImageView imageViewIcon;

    private ImageButton buttonPlay;
    private ImageButton buttonMore;
    private ImageView imageViewConnectionType;
    private View connectionStatusColumn;
    /** 网络指示灯呼吸动画（点播放立即出现、点停止立即消失，由状态广播驱动刷新） */
    private net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse adaptivePulse;

    /** 迷你播放器上的自适应质量圆点：仅在可见时低频轮询，避免额外耗电 */
    private final Handler adaptiveQualityHandler = new Handler(Looper.getMainLooper());
    private final Runnable adaptiveQualityPoll = new Runnable() {
        @Override
        public void run() {
            updateConnectionTypeIcon();
            // 与全屏播放器（每秒刷新）保持同一响应速度：黄绿切换慢半拍本身就是困惑源
            adaptiveQualityHandler.postDelayed(this, 1000);
        }
    };

    /** 设置项变化即时生效（不必等 3 秒轮询）：显示指示灯 / 呼吸开关 */
    private final SharedPreferences.OnSharedPreferenceChangeListener adaptivePrefListener =
            (prefs, key) -> {
                if (PREF_NETWORK_INDICATOR_VISIBLE.equals(key) || PREF_NETWORK_INDICATOR_PULSE.equals(key)) {
                    updateConnectionTypeIcon();
                }
            };

    private boolean firstPlayAttempted = false;

    /** 展开态 +「电台信息」段：收起顶栏文字与封面（Hero 已承载同源信息），仅保留 ⋮ 菜单 */
    private boolean headerContentCollapsed = false;

    /** 顶栏（Android 15/16 强制 edge-to-edge）需要避让的系统状态栏高度 */
    private int headerTopInset = 0;

    /** 迷你播放条的设计高度（展开态顶栏在此基础上再加上状态栏高度） */
    private int miniPlayerHeight = 0;

    // 持有 LifecycleCallbacks 引用，便于在 Fragment 销毁时反注册，
    // 避免 Application 永久持有 Fragment 实例导致内存泄漏
    private LifecycleCallbacks lifecycleCallbacks;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        // Inflate the layout for this fragment
        View view = inflater.inflate(R.layout.layout_player_small, container, false);

        // 展开态时这条播放条同时充当全屏播放器的顶栏（Role.HEADER），
        // 而 BottomSheet 会覆盖到状态栏之上，需要自己把顶栏内容压到状态栏下方，
        // 否则 ⋮ 菜单行会与手机通知栏重叠。
        miniPlayerHeight = getResources().getDimensionPixelSize(R.dimen.mini_player_height);
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            if (headerTopInset != bars.top) {
                headerTopInset = bars.top;
                applyHeaderInset();
            }
            return insets;
        });
        ViewCompat.requestApplyInsets(view);

        RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
        mpdClient = radioDroidApp.getMpdClient();

        trackHistoryRepository = radioDroidApp.getTrackHistoryRepository();

        updateUIReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                switch (intent.getAction()) {
//                    case PlayerService.PLAYER_SERVICE_TIMER_UPDATE: {
//                        timerUpdate();
//                    }
                    case PlayerService.PLAYER_SERVICE_STATE_CHANGE: {
                        fullUpdate();
                        break;
                    }
                    case PlayerService.PLAYER_SERVICE_META_UPDATE: {
                        fullUpdate();
                        break;
                    }
                    case PlayerService.PLAYER_SERVICE_BOUND: {
                        tryPlayAtStart();
                        break;
                    }
                    case PlayerService.PLAYER_SERVICE_CONNECTION_TYPE_CHANGED: {
                        String connectionTypeName = intent.getStringExtra(PlayerService.PLAYER_SERVICE_CONNECTION_TYPE_EXTRA);
                        if (connectionTypeName != null) {
                            // 防御非法 enum 名：valueOf 遇到未知字符串会抛 IllegalArgumentException 导致主线程崩溃
                            ConnectivityChecker.ConnectionType type;
                            try {
                                type = ConnectivityChecker.ConnectionType.valueOf(connectionTypeName);
                            } catch (IllegalArgumentException e) {
                                type = ConnectivityChecker.ConnectionType.NONE;
                            }
                            updateConnectionTypeIcon(type);
                        }
                        break;
                    }
                }
            }
        };

        textViewStationName = view.findViewById(R.id.textViewStationName);
        textViewLiveInfo = view.findViewById(R.id.textViewLiveInfo);
        textViewLiveInfoBig = view.findViewById(R.id.textViewLiveInfoBig);
        imageViewIcon = view.findViewById(R.id.playerRadioImage);

        buttonPlay = view.findViewById(R.id.buttonPlay);
        buttonMore = view.findViewById(R.id.buttonMore);
        imageViewConnectionType = view.findViewById(R.id.imageViewConnectionType);
        connectionStatusColumn = view.findViewById(R.id.connectionStatusColumn);
        if (connectionStatusColumn != null) {
            connectionStatusColumn.setOnClickListener(v ->
                    net.programmierecke.radiodroid2.players.adaptive.AdaptiveQualityDialog.show(requireContext()));
        }
        adaptivePulse = new net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse(
                requireContext(),
                alpha -> {
                    if (imageViewConnectionType != null) {
                        imageViewConnectionType.setAlpha(alpha);
                    }
                });

        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        lifecycleCallbacks = new LifecycleCallbacks();
        requireActivity().getApplication().registerActivityLifecycleCallbacks(lifecycleCallbacks);

        buttonPlay.setOnClickListener(v -> {
            if (PlayerServiceUtil.isPlaying()) {
                if (PlayerServiceUtil.isRecording()) {
                    PlayerServiceUtil.stopRecording();
                }

                PlayerServiceUtil.pause(PauseReason.USER);
            } else {
                playLastFromHistory();
            }
        });

        buttonMore.setOnClickListener(v -> {
            DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());
            if (station == null) {
                return;
            }

            RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
            FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();
            boolean isInFavorites = favouriteManager.has(station.StationUuid);

            showPlayerMenu(station, isInFavorites);
        });

        requireView().setOnClickListener(v -> {
            if (callback != null) {
                callback.onToggle();
            }
        });

        tryPlayAtStart();
        fullUpdate();
        setupStationIcon();
    }

    @Override
    public void onResume() {
        super.onResume();

        IntentFilter filter = new IntentFilter();

        filter.addAction(PlayerService.PLAYER_SERVICE_STATE_CHANGE);
        filter.addAction(PlayerService.PLAYER_SERVICE_META_UPDATE);
        filter.addAction(PlayerService.PLAYER_SERVICE_BOUND);
        filter.addAction(PlayerService.PLAYER_SERVICE_CONNECTION_TYPE_CHANGED);

        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(updateUIReceiver, filter);

        fullUpdate();

        adaptiveQualityHandler.removeCallbacks(adaptiveQualityPoll);
        adaptiveQualityHandler.post(adaptiveQualityPoll);
        PreferenceManager.getDefaultSharedPreferences(requireContext())
                .registerOnSharedPreferenceChangeListener(adaptivePrefListener);
    }

    @Override
    public void onPause() {
        super.onPause();

        adaptiveQualityHandler.removeCallbacks(adaptiveQualityPoll);
        PreferenceManager.getDefaultSharedPreferences(requireContext())
                .unregisterOnSharedPreferenceChangeListener(adaptivePrefListener);
        // 停止呼吸动画，避免不可见时持续耗电
        if (adaptivePulse != null) {
            adaptivePulse.release();
        }
        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(updateUIReceiver);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        // 反注册 LifecycleCallbacks：否则 Application 永久持有 Fragment 实例，
        // 每次旋转/重建都会新增一个回调，导致内存泄漏与重复触发 tryPlayAtStart
        if (lifecycleCallbacks != null) {
            // 使用 getActivity() 而非 requireActivity()：onDestroy 时 Fragment 可能已 detach，
            // requireActivity() 会抛 IllegalStateException；此时通过 Application 引用反注册
            Activity host = getActivity();
            if (host != null) {
                try {
                    host.getApplication().unregisterActivityLifecycleCallbacks(lifecycleCallbacks);
                } catch (Exception ignored) {
                }
            }
            lifecycleCallbacks = null;
        }
    }

    public void setCallback(Callback callback) {
        this.callback = callback;
    }

    public void setRole(Role role) {
        this.role = role;
        fullUpdate();
        applyHeaderInset();
    }

    /**
     * 只在展开态（顶栏）为状态栏留出高度：
     * 收起态的迷你条位于屏幕底部，不需要避让状态栏。
     */
    private void applyHeaderInset() {
        View root = getView();
        if (root == null || miniPlayerHeight <= 0) {
            return;
        }

        int inset = (role == Role.HEADER) ? headerTopInset : 0;
        if (root.getPaddingTop() != inset) {
            root.setPadding(0, inset, 0, 0);
        }

        ViewGroup.LayoutParams lp = root.getLayoutParams();
        if (lp != null && lp.height != miniPlayerHeight + inset) {
            lp.height = miniPlayerHeight + inset;
            root.setLayoutParams(lp);
        }
    }

    /**
     * 收起/恢复展开态顶栏的电台名与封面（v3.1 沉浸式 Hero）：
     * 「电台信息」段由页内 Hero 沉浸区承担电台名与正在播放，顶栏若再显示同源长文本
     * 会显得杂乱且割裂。收起后顶栏仅保留右上角 ⋮ 菜单（拖拽手柄区域）；
     * 恢复显示无需特殊处理——role 切换（收起 sheet 时回 PLAYER）与本方法的
     * fullUpdate 重跑都会按正常逻辑重新设置所有元素可见性。
     */
    public void setHeaderContentCollapsed(boolean collapsed) {
        if (headerContentCollapsed == collapsed) {
            return;
        }
        headerContentCollapsed = collapsed;
        fullUpdate();
    }

    private void playLastFromHistory() {
        RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
        DataRadioStation station = PlayerServiceUtil.getCurrentStation();

        if (station == null) {
            station = Utils.getLastPlayedStation(radioDroidApp);
        }

        if (station != null && !PlayerServiceUtil.isPlaying()) {
            Utils.showPlaySelection(radioDroidApp, station, getActivity().getSupportFragmentManager());
        }
    }

    private void tryPlayAtStart() {
        boolean play = false;
	boolean auto_off = false;

        SharedPreferences sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext().getApplicationContext());
        if (!firstPlayAttempted && PlayerServiceUtil.isServiceBound()) {
            firstPlayAttempted = true;

            if (!PlayerServiceUtil.isPlaying()) {
                play = sharedPreferences.getBoolean("auto_play_on_startup", false);
            }
        }

        if (play) {
            auto_off = sharedPreferences.getBoolean("auto_off_on_startup", false);
            if (auto_off) {
                int timeout;
                try {
                    timeout = Integer.parseInt(sharedPreferences.getString("auto_off_timeout", "10"));
                } catch(Exception e) {
                    timeout=10;
                }
                PlayerServiceUtil.addTimer(timeout * 60);
            }
            playLastFromHistory();
        }
    }

    private void setupStationIcon() {
        boolean useCircularIcons = Utils.useCircularIcons(requireContext());
        // 封面底色跟随迷你播放器条背景（主题属性）：此前暗色硬编码 windowBackgroundDark
        // 与播放条背景(presetPrimaryColor)不一致露出方框；浅色两值同为白色掩盖了问题
        imageViewIcon.setBackgroundColor(Utils.getThemeColor(requireContext(), R.attr.colorPlayerBackground));

        ImageView transparentCircle = requireView().findViewById(R.id.transparentCircle);
        // 圆形图标优先用 Outline 真裁剪（背景与位图一起裁成圆形，不依赖容器底色，故不会出现方框色差）；
        // 低版本回退到「透明圆环遮罩」方案。
        if (useCircularIcons) {
            Utils.applyCircularIcon(imageViewIcon, transparentCircle);
        } else {
            Utils.clearCircularIcon(imageViewIcon, transparentCircle);
        }
    }

    /** 曲目解析结果中的未知占位（含历史遗留的中文“未知”）。 */
    private static boolean isUnknownMetadata(@Nullable String value) {
        if (TextUtils.isEmpty(value)) {
            return true;
        }
        String trimmed = value.trim();
        return "Unknown Artist".equalsIgnoreCase(trimmed)
                || "Unknown Track".equalsIgnoreCase(trimmed)
                || "未知".equals(trimmed)
                || "未知艺术家".equals(trimmed)
                || "未知歌曲".equals(trimmed);
    }

    private void fullUpdate() {
        if (PlayerServiceUtil.isPlaying()) {
            buttonPlay.setImageResource(R.drawable.ic_pause_circle);
            buttonPlay.setContentDescription(getResources().getString(R.string.detail_pause));
            
            // 为无障碍服务提供更多上下文
            DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());
            if (station != null) {
                buttonPlay.setContentDescription(getString(R.string.content_desc_pause_station, station.Name));
            } else {
                buttonPlay.setContentDescription(getString(R.string.content_desc_pause));
            }
        } else {
            buttonPlay.setImageResource(R.drawable.ic_play_circle);
            buttonPlay.setContentDescription(getResources().getString(R.string.detail_play));
            
            DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());
            if (station != null) {
                buttonPlay.setContentDescription(getString(R.string.content_desc_play_station, station.Name));
            } else {
                buttonPlay.setContentDescription(getString(R.string.content_desc_play));
            }
        }

        DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());

        final String stationName = station != null ? station.Name : "";

        textViewStationName.setText(stationName);
        
        // 为无障碍服务提供更多上下文信息
        if (station != null) {
            String stationDescription = getString(R.string.content_desc_station_format, stationName);
            if (!TextUtils.isEmpty(station.Country)) {
                stationDescription += ", " + station.Country;
            }
            if (!TextUtils.isEmpty(station.TagsAll)) {
                String[] tags = station.TagsAll.split(",");
                if (tags.length > 0) {
                    stationDescription += ", " + tags[0];
                }
            }
            textViewStationName.setContentDescription(stationDescription);
        } else {
            textViewStationName.setContentDescription(getString(R.string.content_desc_no_station_selected));
        }

        StreamLiveInfo liveInfo = PlayerServiceUtil.getMetadataLive();
        String streamTitle = liveInfo.getTitle();
        final boolean remoteDlna = PlayerServiceUtil.isRemoteDlnaPlayback();
        
        // 使用解析后的艺术家和歌曲信息，而不是原始标题
        String displayText = "";
        String displayTextForAccessibility = "";
        
        // 获取本地化的艺术家和歌曲名
        String artistDisplay = liveInfo.getArtist();
        String trackDisplay = liveInfo.getTrack();
        
        // 如果是英文的Unknown值或中文的"未知"，替换为本地化的Unknown
        if ("Unknown Artist".equals(artistDisplay) || "未知".equals(artistDisplay)) {
            artistDisplay = getString(R.string.unknown_artist);
        }
        if ("Unknown Track".equals(trackDisplay) || "未知".equals(trackDisplay)) {
            trackDisplay = getString(R.string.unknown_track);
        }
        
        if (liveInfo.hasArtistAndTrack()) {
            if (remoteDlna) {
                // 投放模式下只显示真实曲目信息：解析出未知占位或拿不到元数据时直接隐藏
                boolean artistUnknown = isUnknownMetadata(liveInfo.getArtist());
                boolean trackUnknown = isUnknownMetadata(liveInfo.getTrack());
                if (artistUnknown && trackUnknown) {
                    displayText = "";
                } else if (artistUnknown) {
                    displayText = liveInfo.getTrack();
                } else if (trackUnknown) {
                    displayText = liveInfo.getArtist();
                } else {
                    displayText = artistDisplay + " - " + trackDisplay;
                }
                if (!TextUtils.isEmpty(displayText)) {
                    displayTextForAccessibility = getString(R.string.now_playing_stream, displayText);
                }
            } else {
                displayText = artistDisplay + " - " + trackDisplay;
                // 为无障碍服务提供更详细的信息
                displayTextForAccessibility = getString(R.string.now_playing_accessibility, trackDisplay, artistDisplay);
                
                // 如果艺术家或歌曲名包含"未知"信息，提供更友好的提示
                if (("Unknown Artist".equals(liveInfo.getArtist()) || "未知".equals(liveInfo.getArtist())) && 
                    !("Unknown Track".equals(liveInfo.getTrack()) || "未知".equals(liveInfo.getTrack()))) {
                    displayTextForAccessibility = getString(R.string.now_playing_artist_unknown, trackDisplay);
                } else if (!("Unknown Artist".equals(liveInfo.getArtist()) || "未知".equals(liveInfo.getArtist())) && 
                           ("Unknown Track".equals(liveInfo.getTrack()) || "未知".equals(liveInfo.getTrack()))) {
                    displayTextForAccessibility = getString(R.string.now_playing_track_unknown, artistDisplay);
                } else if (("Unknown Artist".equals(liveInfo.getArtist()) || "未知".equals(liveInfo.getArtist())) && 
                           ("Unknown Track".equals(liveInfo.getTrack()) || "未知".equals(liveInfo.getTrack()))) {
                    displayTextForAccessibility = getString(R.string.now_playing_all_unknown);
                }
            }
        } else if (!TextUtils.isEmpty(streamTitle)) {
            if (!remoteDlna || !isUnknownMetadata(streamTitle)) {
                displayText = streamTitle;
                displayTextForAccessibility = getString(R.string.now_playing_stream, streamTitle);
            }
        } else if (PlayerServiceUtil.isPlaying() && !remoteDlna) {
            // 播放中但元数据缺失/空白：显示未知占位而非留空
            displayText = getString(R.string.unknown_artist) + " - " + getString(R.string.unknown_track);
            displayTextForAccessibility = getString(R.string.now_playing_all_unknown);
        }
        
        if (!TextUtils.isEmpty(displayText)) {
            textViewLiveInfo.setVisibility(View.VISIBLE);
            textViewLiveInfo.setText(displayText);
            // 设置无障碍内容描述
            textViewLiveInfo.setContentDescription(displayTextForAccessibility);
            textViewStationName.setGravity(Gravity.BOTTOM);
        } else {
            textViewLiveInfo.setVisibility(View.GONE);
            textViewStationName.setGravity(Gravity.CENTER_VERTICAL);
        }

        textViewLiveInfoBig.setText(stationName);
        // 恒置选中态：展开态顶栏走马灯（TextView 跑马灯需要 selected/focused 才滚动），
        // 文本超宽时循环滚动，否则静态居中
        textViewLiveInfoBig.setSelected(true);

        if (!Utils.shouldLoadIcons(getContext())) {
            imageViewIcon.setVisibility(View.GONE);
        } else if (station != null && station.hasIcon()) {
            imageViewIcon.setVisibility(View.VISIBLE);
            PlayerServiceUtil.getStationIcon(imageViewIcon, station.IconUrl, station.HomePageUrl, station.StationUuid, station.Name);
        } else if (station != null && !TextUtils.isEmpty(station.HomePageUrl)) {
            imageViewIcon.setVisibility(View.VISIBLE);
            PlayerServiceUtil.getStationIcon(imageViewIcon, null, station.HomePageUrl, station.StationUuid, station.Name);
        } else {
            imageViewIcon.setVisibility(View.VISIBLE);
            if (station != null) {
                // 同步 tag，避免图标缓存写入后按旧电台刷新到错误的图片
                imageViewIcon.setTag(R.id.tag_station_uuid, station.StationUuid);
                imageViewIcon.setImageDrawable(StationPlaceholderUtils.createPlaceholderDrawable(getContext(), station.Name, station.StationUuid));
            } else {
                imageViewIcon.setTag(R.id.tag_station_uuid, null);
                imageViewIcon.setImageResource(R.drawable.ic_launcher);
            }
        }

        if (role == Role.PLAYER) {
            buttonPlay.setVisibility(View.VISIBLE);
            buttonMore.setVisibility(View.GONE);

            textViewStationName.setVisibility(View.VISIBLE);
            textViewLiveInfoBig.setVisibility(View.GONE);

            updateConnectionTypeIcon();
        } else if (role == Role.HEADER) {
            buttonPlay.setVisibility(View.GONE);
            buttonMore.setVisibility(View.VISIBLE);

            textViewLiveInfo.setVisibility(View.GONE);
            textViewStationName.setVisibility(View.GONE);
            textViewLiveInfoBig.setVisibility(headerContentCollapsed ? View.GONE : View.VISIBLE);

            if (headerContentCollapsed) {
                // Hero 沉浸态：封面一并隐藏，顶栏仅留 ⋮（上行已按图标加载逻辑设置，这里覆盖）
                imageViewIcon.setVisibility(View.GONE);
            }

            // 展开态顶栏（用户要求）：⋮ 收纳按钮左侧显示连接状态图标（WiFi/流量）
            updateConnectionTypeIcon();
        }

        // 状态广播（点播放/点停止）到达时立即刷新指示灯，不再等 3 秒轮询
        updateConnectionTypeIcon();
    }

    /**
     * 连接状态图标与网络指示灯合并为同一个图标：
     * WiFi 用弧带造型、移动数据用信号条造型，两者同一尺寸同一粗细、都不含空心格；
     * 形状区分网络类型（并体现在无障碍描述里），质量只由颜色表达（绿/黄/红），
     * 正在拉数据、蓄缓冲或重试时缓慢呼吸。
     * 顶栏（全屏播放器标题行）不放指示灯，退化为单色完整图标。
     */
    private void updateConnectionTypeIcon() {
        updateConnectionTypeIcon(ConnectivityChecker.getCurrentConnectionType(requireContext()));
    }

    private void updateConnectionTypeIcon(ConnectionType type) {
        if (imageViewConnectionType == null || connectionStatusColumn == null || adaptivePulse == null
                || (role != Role.PLAYER && role != Role.HEADER)) {
            return;
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
        final boolean showType = prefs.getBoolean(PlayerService.METERED_CONNECTION_WARNING_KEY, false);
        // 迷你播放器与全屏播放器顶栏使用同一套「单一图标 + 颜色」表达网络状况
        final boolean showQuality = prefs.getBoolean(PREF_NETWORK_INDICATOR_VISIBLE, true);

        if ((!showType && !showQuality) || type == null
                || type == ConnectionType.NONE || !PlayerServiceUtil.isPlaying()) {
            adaptivePulse.release();
            imageViewConnectionType.setVisibility(View.GONE);
            connectionStatusColumn.setContentDescription(getString(R.string.content_desc_connection_type));
            return;
        }

        final int quality = showQuality ? PlayerServiceUtil.getAdaptiveQuality() : 1;
        final int color = showQuality
                ? net.programmierecke.radiodroid2.players.adaptive.AdaptiveQualityDialog.colorForQuality(quality)
                : Utils.getThemeColor(requireContext(), android.R.attr.colorAccent);

        final boolean wifi = type == ConnectionType.NOT_METERED;
        imageViewConnectionType.setImageResource(
                net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.connectionIconRes(wifi));
        ImageViewCompat.setImageTintList(imageViewConnectionType, ColorStateList.valueOf(color));
        imageViewConnectionType.setVisibility(View.VISIBLE);
        imageViewConnectionType.setContentDescription(getString(wifi
                ? R.string.content_desc_connection_type_wifi : R.string.content_desc_connection_type_mobile));

        final String typeDesc = getString(wifi
                ? R.string.content_desc_connection_type_wifi : R.string.content_desc_connection_type_mobile);
        connectionStatusColumn.setContentDescription(showQuality
                ? typeDesc + "，" + getString(
                        net.programmierecke.radiodroid2.players.adaptive.AdaptiveQualityDialog.qualityDescriptionRes(quality))
                : typeDesc);

        final boolean pulseAllowed = prefs.getBoolean(PREF_NETWORK_INDICATOR_PULSE, false);
        final boolean pulse = showQuality && pulseAllowed && PlayerServiceUtil.isAdaptivePulseActive();
        final long period = quality == 3
                ? net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.urgentPeriodMs()
                : net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.normalPeriodMs();
        adaptivePulse.update(pulse, period);
    }

    private void showPlayerMenu(@NonNull final DataRadioStation currentStation, final boolean stationIsInFavourites) {
        final PopupMenu dropDownMenu = new PopupMenu(getContext(), buttonMore);
        dropDownMenu.getMenuInflater().inflate(R.menu.menu_player, dropDownMenu.getMenu());
        dropDownMenu.setOnMenuItemClickListener(menuItem -> {
            int itemId = menuItem.getItemId();
            if (itemId == R.id.action_homepage) {
                StationActions.showWebLinks(requireActivity(), currentStation);
            } else if (itemId == R.id.action_share) {
                StationActions.share(requireContext(), currentStation);
            } else if (itemId == R.id.action_set_alarm) {
                StationActions.setAsAlarm(requireActivity(), currentStation);
            } else if (itemId == R.id.action_delete_stream_history) {
                trackHistoryRepository.deleteHistory();
            }

            return true;
        });

        dropDownMenu.show();
    }

    class LifecycleCallbacks implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityCreated(Activity activity, Bundle savedInstanceState) {

        }

        @Override
        public void onActivityStarted(Activity activity) {
            Context ctx = getContext();
            if (ctx == null) {
                return;
            }

            tryPlayAtStart();
        }

        @Override
        public void onActivityResumed(Activity activity) {

        }

        @Override
        public void onActivityPaused(Activity activity) {

        }

        @Override
        public void onActivityStopped(Activity activity) {

        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle outState) {

        }

        @Override
        public void onActivityDestroyed(Activity activity) {

        }
    }
}
