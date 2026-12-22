package net.programmierecke.radiodroid2;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextPaint;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.animation.ValueAnimator;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.AnimationUtils;
import android.view.animation.LinearInterpolator;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.ImageViewCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.paging.PagingData;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.shape.RelativeCornerSize;
import com.google.android.material.shape.RoundedCornerTreatment;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.google.android.material.tabs.TabLayout;
import com.mikepenz.iconics.IconicsColor;
import com.mikepenz.iconics.IconicsSize;
import com.mikepenz.iconics.IconicsDrawable;
import com.mikepenz.iconics.typeface.library.googlematerial.GoogleMaterial;
import com.squareup.picasso.Picasso;

import net.programmierecke.radiodroid2.history.TrackHistoryAdapter;
import net.programmierecke.radiodroid2.history.TrackHistoryEntry;
import net.programmierecke.radiodroid2.history.TrackHistoryInfoDialog;
import net.programmierecke.radiodroid2.history.TrackHistoryRepository;
import net.programmierecke.radiodroid2.history.TrackHistoryViewModel;
import net.programmierecke.radiodroid2.lyrics.LyricsAutoQueryController;
import net.programmierecke.radiodroid2.lyrics.LyricsSheetDialog;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.recording.DataRecording;
import net.programmierecke.radiodroid2.recording.Recordable;
import net.programmierecke.radiodroid2.recording.RecordingsAdapter;
import net.programmierecke.radiodroid2.recording.RecordingsManager;
import net.programmierecke.radiodroid2.recording.RunningRecordingInfo;
import net.programmierecke.radiodroid2.service.ConnectivityChecker;
import net.programmierecke.radiodroid2.service.PauseReason;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.service.VoteReporter;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationNoteDialog;
import net.programmierecke.radiodroid2.station.StationNoteManager;
import net.programmierecke.radiodroid2.ui.StationPlaceholderUtils;
import net.programmierecke.radiodroid2.station.StationActions;
import net.programmierecke.radiodroid2.station.StationSwitchSheetDialog;
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;
import net.programmierecke.radiodroid2.station.live.metadata.TrackMetadata;
import net.programmierecke.radiodroid2.station.live.metadata.TrackMetadataCallback;
import net.programmierecke.radiodroid2.station.live.metadata.TrackMetadataSearcher;
import net.programmierecke.radiodroid2.utils.RefreshHandler;
import net.programmierecke.radiodroid2.views.RecyclerAwareNestedScrollView;
import net.programmierecke.radiodroid2.views.TagsView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class FragmentPlayerFull extends Fragment {
    private final String TAG = "FragmentPlayerFull";

    /**
     * Fragment may be a part of another view which could be dragged/scrolled
     * and certain hacks may require the fragment to request them to stop
     * intercepting touch events to not end up confused.
     */
    public interface TouchInterceptListener {
        void requestDisallowInterceptTouchEvent(boolean disallow);
    }

    private TouchInterceptListener touchInterceptListener;

    private BroadcastReceiver updateUIReceiver;

    private boolean initialized = false;

    private RefreshHandler refreshHandler = new RefreshHandler();
    private TimedUpdateTask timedUpdateTask = new TimedUpdateTask(this);
    private static final int TIMED_UPDATE_INTERVAL = 1000; // 1 second

    private PlayerTrackMetadataCallback trackMetadataCallback;
    private TrackMetadataCallback.FailureType trackMetadataLastFailureType = null;
    private StreamLiveInfo lastLiveInfoForTrackMetadata = null;

    private RecordingsManager recordingsManager;
    private RecordingsManager.RecordingsChangedListener recordingsChangedListener;

    private FavouriteManager favouriteManager;

    private TrackHistoryRepository trackHistoryRepository;
    private TrackHistoryAdapter trackHistoryAdapter;
    private TrackHistoryAdapter stationHistoryAdapter;
    private String lastStationUuid;

    private RecordingsAdapter recordingsAdapter;

    private ActivityResultLauncher<String> exportRecordingLauncher;
    private DataRecording pendingExportRecording;

    private RecyclerAwareNestedScrollView scrollViewContent;

    // 「电台信息」页视图（作为四页内容 pager 的第 0 页，由 HistoryAndRecordsPagerAdapter 管理）：
    // 字段从原 ArtAndInfoPagerAdapter 上移为 Fragment 字段
    private ViewGroup stationInfoPage;
    private ImageView imageViewArt;
    private ViewGroup layoutStationNoteRow;
    private TextView textViewStationNote;

    // 「电台信息」页 v4.1 整页 Hero：背景（logo 放大模糊 / 主题渐变兜底）铺满分段条到
    // 控制条之间；前景自上而下为方形电台图标展示卡 → 电台名 → 正在播放 →
    // 元数据胶囊 → 缓冲/流量状态胶囊（挨在一起居中）→ 备注行（贴底）
    private ImageView heroBgImage;
    private View heroLogoCard;
    /** 信息组上方弹性空隙：高度由代码计算，使信息组中心对齐 Hero 高度 55% */
    private View heroTopSpacer;
    private TextView heroStationName;
    private TextView heroNowPlaying;
    /** 「正在录音」行（信息组末行）：录音中显示，与录音列表页录音块互斥呈现 */
    private TextView heroNowRecording;
    private TagsView heroMetaChips;
    private TextView statBufferChip;
    private TextView statTrafficChip;
    /** 缓冲胶囊的行首图标：固定时钟，避免每秒重建 */
    private Drawable cachedBufferClockIcon;
    /** 顶栏连接图标的呼吸动画控制器（网络状况与连接类型合并于该图标） */
    private net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse adaptivePulse;
    /** 设置项变化即时生效：显示指示灯 / 呼吸开关 */
    private final SharedPreferences.OnSharedPreferenceChangeListener adaptivePrefListener =
            (prefs, key) -> {
                if (net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.PREF_VISIBLE.equals(key)
                        || net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.PREF_PULSE.equals(key)) {
                    updateConnectionTypeIcon();
                }
            };
    private TextView statListenChip;
    /** 电台累计收听统计（自安装起按电台累计，随设置导出/备份） */
    private ListenStatsManager listenStats;
    /** 缓冲/流量状态胶囊行（信息组下沿参照，用于 55% 定位计算） */
    private View statRow;

    /** 内容 pager 真实页数（电台信息/本台曲目/曲目历史/录音列表） */
    private static final int PAGER_REAL_COUNT = 4;
    /** 循环副本份数：虚拟页数 = 真实页数 × 副本数，实现首尾循环拖动 */
    private static final int PAGER_COPIES = 7;
    /** 中心副本区起点（初始位置与边缘归一化回跳位置） */
    private static final int PAGER_CENTER_BASE = PAGER_REAL_COUNT * (PAGER_COPIES / 2);
    /** 程序化同步分段高亮中（onPageSelected → selectTab），onTabSelected 不翻页 */
    private boolean suppressTabJump;

    /** 文字护盾层：中央椭圆软渐变，保证信息组区域背景亮度恒定（白字可读） */
    private ImageView heroBlobShield;

    /** Hero「反向呼吸」光晕层：位于背景与文字护盾之间，播放时与背景缩放反相明灭；
     *  静止时不可见（不透明度 0） */
    private ImageView heroGlow;

    /** Hero 背景的基准不透明度（模糊位图 0.75 / 主题渐变兜底 1.0）。呼吸的亮度脉冲
     *  以此为基准做减法，落回静止时也按它复位。 */
    private float heroBaseAlpha = 1f;

    /** Hero 背景呼吸缩放的上限倍率。下限恒为 1.0（原尺寸）——centerCrop 的图标
     *  缩到 1.0 以下会在四边露出下层背景，故呼吸只在「原尺寸 ↔ 放大」之间往复。
     *  取 1.28：背景是柔性的模糊色块，小幅缩放看不出位移，8%、18% 两档都反馈「不明显」，
     *  故加大到 28%，让呼吸一眼可辨。 */
    private static final float HERO_BREATH_MAX_SCALE = 1.28f;
    /** 一整轮「吸 → 停 → 呼」的时长：慢到像呼吸而非抖动。幅度加大后周期相应放长，
     *  否则快速的大幅缩合更像「脉动」而非呼吸。现为整体循环降速一半后的时长——
     *  各阶段占周期的比例不变，节奏形态一致，只是整轮拉长。 */
    private static final long HERO_BREATH_PERIOD_MS = 6800;
    /** 吸气阶段占整个周期的比例：吸气比呼气长，是「像呼吸」而非「像机械脉冲」的关键 */
    private static final float HERO_BREATH_INHALE_END = 0.55f;
    /** 吸气到顶后的短暂停顿占周期比例：让 1.28 的峰值被看见，呼吸才有「满」的感觉 */
    private static final float HERO_BREATH_HOLD_END = 0.63f;
    /** 亮度/光晕相对缩放的相位滞后（占周期比例，约 300ms）：形体先膨胀、光后到，
     *  模拟真实呼吸中胸腔扩张与气流之间的时间差，去掉缩放与亮度「一起卡点」的机械感 */
    private static final float HERO_BREATH_LIGHT_LAG = 0.044f;
    /** 停止/暂停时从当前倍率平滑落回原尺寸的时长（避免硬跳） */
    private static final long HERO_BREATH_RESET_MS = 520;
    /** 「双轴呼吸」的亮度脉冲幅度：背景随膨胀同步压暗该幅度（膨胀到最大时最暗，
     *  回缩时回到基准）。缩放的可见度取决于背景图的边缘纹理——主题渐变兜底与
     *  少纹理的背景被模糊放大后近似均匀色块，整体缩放时像素几乎不变；
     *  而亮度是视觉系统最敏感的通道且不依赖图像内容，故用它兜底，
     *  同时也给单一的缩放轴补上层次。 */
    private static final float HERO_BREATH_ALPHA_DIP = 0.14f;
    /** 光晕层「反向呼吸」的峰值不透明度：背景膨胀到最大时光晕最亮，静止/回缩时为 0 */
    private static final float HERO_GLOW_MAX_ALPHA = 0.20f;
    /** 光晕层的最大外扩比例：静止态（不可见）时外扩该值，膨胀到最大时收拢为 1.0
     *  ——与背景缩放反相，读起来像「光被收拢聚焦 / 光向外弥散」 */
    private static final float HERO_GLOW_SCALE_SPREAD = 0.10f;

    /** Hero 背景「呼吸」缩放动画：播放时放大 ↔ 回缩，停止/暂停平滑落回原尺寸 */
    private ValueAnimator heroBreathAnimator;
    /** 当前是否正处于呼吸循环（与「落回原尺寸」的一次性动画区分，避免误判为已呼吸） */
    private boolean heroBreathing;

    /** Hero 背景形态：LOGO = imageViewArt 位图放大模糊；GRADIENT = 主题色渐变兜底 */
    private enum HeroArtMode { LOGO, GRADIENT }

    private HeroArtMode heroArtMode = HeroArtMode.GRADIENT;
    /** 上次镜像到 Hero 背景的 imageViewArt 内容（同一 Drawable 不重复模糊） */
    private Drawable lastMirroredDrawable;
    /** 主题渐变兜底是否已应用到 Hero 背景（避免重复设置触发无效重绘） */
    private boolean heroGradientApplied = false;

    private TabLayout segmentTabs;

    /** 底部弹层行为：监听展开/收起以刷新顶栏联动；onDestroyView 反注册 */
    @Nullable
    private BottomSheetBehavior<View> sheetBehavior;

    private final BottomSheetBehavior.BottomSheetCallback bottomSheetCallback = new BottomSheetBehavior.BottomSheetCallback() {
        @Override
        public void onStateChanged(@NonNull View bottomSheet, int newState) {
            updateNowPlayingRowVisibility();
        }

        @Override
        public void onSlide(@NonNull View bottomSheet, float slideOffset) {
        }
    };

    @Override
    public void onDestroyView() {
        if (sheetBehavior != null) {
            sheetBehavior.removeBottomSheetCallback(bottomSheetCallback);
            sheetBehavior = null;
        }
        // Hero 背景呼吸动画随视图销毁终止，避免泄漏/空指针
        if (heroBreathAnimator != null) {
            heroBreathAnimator.cancel();
            heroBreathAnimator = null;
        }
        if (lyricsAutoQueryController != null) {
            lyricsAutoQueryController.destroy();
            lyricsAutoQueryController = null;
        }
        super.onDestroyView();
    }

    // 主布局通用标题行（正在播放 / 电台名 + 连接类型图标）：
    // 「电台信息」段由 Hero 承担身份信息，本行隐藏；其余三段恢复显示
    private ViewGroup rowNowPlaying;
    private TextView textViewGeneralInfo;

    /** 播放器「电台信息」页 logo 的解码目标尺寸（dp）：供 Hero 背景模糊取图保留清晰度 */
    private static final int PLAYER_ART_ICON_SIZE_DP = 180;

    private ImageView imageViewConnectionTypeFull;

    // 录音状态块（分隔线 + 录音图标/大小/文件名）：仅「电台信息 / 录音」段且录音进行中时显示
    private ViewGroup blockRecording;
    /** 录音行是否有内容可显示（录音进行中），与「当前段是否属于录音行」共同决定录音块可见性 */
    private boolean recordingRowActive;
    private ImageView imgRecordingIcon;
    private TextView textViewRecordingSize;
    private TextView textViewRecordingName;

    // 内容 pager（电台信息 / 本台曲目 / 曲目历史 / 录音列表四页，支持横滑翻页）
    private ViewPager pagerContent;
    private HistoryAndRecordsPagerAdapter historyAndRecordsPagerAdapter;

    private TrackHistoryViewModel trackHistoryViewModel;

    private ImageButton btnPlay;
    private ImageButton btnRecord;
    /** 收藏：v1.15 起位于「电台信息」页 Hero 右上角 */
    private ImageButton btnFavourite;
    /** Hero 左上角社区投票按钮：已投票点亮为红心（区别于黄色收藏星） */
    private ImageButton btnVote;
    /** 投票撤销条：位于投票按钮正下方（底部提示距离按钮过远），10 秒后自动收起 */
    private View voteUndoBar;
    private TextView textVoteUndoHint;
    /** 撤销条当前展示的那台电台（切台后仍指向点击时的电台） */
    private String voteUndoBarStationUuid;
    private final Runnable hideVoteUndoBarTask = this::hideVoteUndoBar;
    /** 睡眠定时：v1.15 起位于 Hero 底部备注行左方；计时中就地展开为「月亮 + 倒计时」胶囊 */
    private LinearLayout layoutSleepTimer;
    private ImageView imageSleepTimerIcon;
    private TextView textSleepTimerCountdown;
    /** 胶囊当前状态（避免每秒重复换背景/触发动画） */
    private boolean sleepTimerChipActive = false;
    private boolean sleepTimerChipLowTime = false;
    private String sleepTimerChipText = "";
    /** 歌词：Hero 底部备注行右方，点击复用内置歌词面板 */
    private ImageButton btnLyrics;
    /** 歌词自动查询：开关开启时按当前曲目预取，找到歌词则点亮按钮 */
    @Nullable
    private LyricsAutoQueryController lyricsAutoQueryController;
    private ImageButton btnPreviousStation;
    private ImageButton btnNextStation;
    private ImageButton btnSwitchStation;

    /**
     * 收藏变化监听：用固定字段（而非方法引用）注册/注销，
     * 保证同一实例重复注册时能被去重并成功注销（旧版 Observable 观察者行为）。
     */
    private final StationUpdateListener favouriteUpdateListener = new StationUpdateListener() {
        @Override
        public void onStationListUpdated() {
            updateFavouriteButton();
        }
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 在 onCreate 中注册，保证同一 Fragment 实例只注册一次
        exportRecordingLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("*/*"),
                uri -> {
                    DataRecording recording = pendingExportRecording;
                    pendingExportRecording = null;
                    if (recording != null && uri != null) {
                        recordingsManager.exportRecordingToUri(requireContext(), recording, uri);
                    }
                });
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();

        recordingsManager = radioDroidApp.getRecordingsManager();
        recordingsChangedListener = this::updateRecordings;

        favouriteManager = radioDroidApp.getFavouriteManager();

        listenStats = radioDroidApp.getListenStatsManager();

        trackHistoryAdapter = new TrackHistoryAdapter(requireActivity());
        trackHistoryAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            public void onItemRangeInserted(int positionStart, int itemCount) {
                final LinearLayoutManager lm = (LinearLayoutManager) historyAndRecordsPagerAdapter.recyclerViewSongHistory.getLayoutManager();
                if (lm.findFirstVisibleItemPosition() < 2) {
                    historyAndRecordsPagerAdapter.recyclerViewSongHistory.scrollToPosition(0);
                }
            }
        });

        stationHistoryAdapter = new TrackHistoryAdapter(requireActivity());
        stationHistoryAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            public void onItemRangeInserted(int positionStart, int itemCount) {
                final LinearLayoutManager lm = (LinearLayoutManager) historyAndRecordsPagerAdapter.recyclerViewCurrentStationHistory.getLayoutManager();
                if (lm != null && lm.findFirstVisibleItemPosition() < 2) {
                    historyAndRecordsPagerAdapter.recyclerViewCurrentStationHistory.scrollToPosition(0);
                }
            }
        });

        trackHistoryRepository = radioDroidApp.getTrackHistoryRepository();

        updateUIReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                switch (intent.getAction()) {
                    case PlayerService.PLAYER_SERVICE_TIMER_UPDATE:
                    case PlayerService.PLAYER_SERVICE_TIMER_FINISHED: {
                        // 开始/取消/到点：立即刷新定时胶囊，无需等下一次每秒轮询
                        updateSleepTimerChip();
                        break;
                    }
                    case PlayerService.PLAYER_SERVICE_STATE_CHANGE: {
                        
                        fullUpdate();
                        
                        break;
                    }
                    case PlayerService.PLAYER_SERVICE_META_UPDATE: {
                        fullUpdate();
                        break;
                    }
                    case DataRadioStation.RADIO_STATION_LOCAL_INFO_CHAGED: {
                        // 投票开始 / 撤销 / 上报结果都会广播：刷新心形，与列表保持一致
                        updateVoteButton();
                        break;
                    }
                    case PlayerService.PLAYER_SERVICE_BOUND: {
                        // 服务（重）绑定完成：改语言/主题等 Activity recreate 后
                        // PlayerServiceUtil 异步重绑，此前的 fullUpdate 查询播放状态
                        // 得到 Idle（服务未连）导致 Hero 游走动画不建且按钮/行状态
                        // 失真；绑定完成即全量刷新补齐
                        fullUpdate();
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

        View view = inflater.inflate(R.layout.layout_player_full, container, false);

        // 状态栏避让由上方充当顶栏的迷你播放条（Role.HEADER）负责：
        // 展开态顶栏已把 ⋮ 菜单行压到状态栏下方，这里不能再重复加顶部 padding，
        // 否则会在顶栏与内容之间多出一条空白带。

        scrollViewContent = view.findViewById(R.id.scrollViewContent);

        // 「电台信息」页：inflate 后作为内容 pager 的第 0 页（不预先 attach，由 adapter 管理），
        // 取代原先被合并的「专辑封面 / 信息」两个 ViewPager 页
        stationInfoPage = (ViewGroup) inflater.inflate(R.layout.page_player_station_info, (ViewGroup) view, false);
        imageViewArt = stationInfoPage.findViewById(R.id.imageViewArt);
        applyHeroIconShape();
        heroBgImage = stationInfoPage.findViewById(R.id.heroBgImage);
        heroLogoCard = stationInfoPage.findViewById(R.id.heroLogoCard);
        heroTopSpacer = stationInfoPage.findViewById(R.id.heroTopSpacer);
        heroStationName = stationInfoPage.findViewById(R.id.heroStationName);
        heroNowPlaying = stationInfoPage.findViewById(R.id.heroNowPlaying);
        heroNowRecording = stationInfoPage.findViewById(R.id.heroNowRecording);
        heroBlobShield = stationInfoPage.findViewById(R.id.heroBlobShield);
        heroGlow = stationInfoPage.findViewById(R.id.heroGlow);
        applyHeroShield();
        applyHeroGlow();
        // 护盾与光晕的渐变半径都依赖实际视口尺寸，而 onCreateView 阶段尺寸仍为 0，
        // 故在布局就绪后（且尺寸变化时）校正一次
        heroBlobShield.addOnLayoutChangeListener(
                (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                    if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                        applyHeroShield();
                        applyHeroGlow();
                    }
                });
        heroMetaChips = stationInfoPage.findViewById(R.id.heroMetaChips);
        statBufferChip = stationInfoPage.findViewById(R.id.statBufferChip);
        // 行首图标固定为时钟：网络状况已合并到顶栏的连接图标
        updateBufferChipIcon();
        statTrafficChip = stationInfoPage.findViewById(R.id.statTrafficChip);
        // 缓冲胶囊即网络状况入口（图标固定为时钟，网络状况由顶栏连接图标表达）
        statBufferChip.setOnClickListener(v ->
                net.programmierecke.radiodroid2.players.adaptive.AdaptiveQualityDialog.show(requireContext()));
        adaptivePulse = new net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse(
                requireContext(),
                alpha -> {
                    if (imageViewConnectionTypeFull != null) {
                        imageViewConnectionTypeFull.setAlpha(alpha);
                    }
                });
        statListenChip = stationInfoPage.findViewById(R.id.statListenChip);
        statRow = stationInfoPage.findViewById(R.id.statRow);
        layoutStationNoteRow = stationInfoPage.findViewById(R.id.layoutStationNoteRow);
        textViewStationNote = stationInfoPage.findViewById(R.id.textViewStationNote);

        // 电台信息页布局定位（用户指定）：
        // ① 图标中心对齐 Hero 区（分段条↔控制条）高度的 25%；
        // ② 信息组（电台名→正在播放→元数据胶囊→状态胶囊）中心对齐 Hero 高度的 55%。
        // Hero 高度随设备/屏幕方向变化，XML 固定边距/等分权重均无法表达，改为布局
        // 回调里动态计算：图标设 topMargin、顶部弹性 Space 设精确高度（剩余空间由
        // 底部 weight=1 Space 吸收、备注行贴底）。topMargin/spacer 高度收敛后回调
        // 不再改值，监听自然空转，无循环布局风险。
        stationInfoPage.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                final int heroHeight = stationInfoPage.getHeight();
                if (heroLogoCard == null || heroHeight <= 0 || heroLogoCard.getHeight() <= 0) {
                    return;
                }

                // ③ 走马灯行宽度上限（用户要求）：「正在播放/正在录音」行保持
                // wrap_content（呼吸点与文字整体居中），但需可滚动上限——超宽文本
                // 以 85% 页宽封顶，走马灯在封顶宽度内循环滚动；文本不超宽时不受影响
                final int marqueeMax = Math.round(stationInfoPage.getWidth() * 0.85f);
                if (heroNowPlaying.getMaxWidth() != marqueeMax) {
                    heroNowPlaying.setMaxWidth(marqueeMax);
                }
                if (heroNowRecording.getMaxWidth() != marqueeMax) {
                    heroNowRecording.setMaxWidth(marqueeMax);
                }

                // ① 图标中心 → Hero 高度 25% 处
                int iconTop = Math.round(heroHeight * 0.25f) - heroLogoCard.getHeight() / 2;
                LinearLayout.LayoutParams iconLp = (LinearLayout.LayoutParams) heroLogoCard.getLayoutParams();
                if (iconLp != null && iconLp.topMargin != iconTop) {
                    iconLp.topMargin = Math.max(iconTop, dp(8));
                    heroLogoCard.setLayoutParams(iconLp);
                    return; // 图标占位变化会触发下一轮回调，届时再算 spacer
                }

                // ② 信息组中心 → Hero 高度 55% 处
                //    spacer 高度 = 目标中心 - 信息组高一半 - 图标底
                //    组高下沿动态取：正在播放行可见时含它（组末行），隐藏时到状态胶囊
                if (heroTopSpacer == null || heroStationName.getTop() <= 0) {
                    return;
                }
                int groupBottom = statRow.getBottom();
                if (heroNowPlaying != null && heroNowPlaying.getVisibility() == View.VISIBLE) {
                    groupBottom = heroNowPlaying.getBottom();
                }
                if (heroNowRecording != null && heroNowRecording.getVisibility() == View.VISIBLE) {
                    groupBottom = heroNowRecording.getBottom();
                }
                int infoGroupHeight = groupBottom - heroStationName.getTop();
                if (infoGroupHeight <= 0) {
                    return;
                }
                int spacerHeight = Math.round(heroHeight * 0.55f) - infoGroupHeight / 2 - heroLogoCard.getBottom();
                if (heroTopSpacer.getHeight() != spacerHeight && spacerHeight >= 0) {
                    heroTopSpacer.getLayoutParams().height = spacerHeight;
                    heroTopSpacer.setLayoutParams(heroTopSpacer.getLayoutParams());
                }
            }
        });

        // Hero 背景跟随 imageViewArt 内容：在其绘制前监听位图变化（初始加载 /
        // 图标缓存刷新 / 专辑封面替换 / 占位图都会触发绘制），统一镜像到背景层
        imageViewArt.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                updateHeroBackgroundFromArt();
                return true;
            }
        });

        // 播放状态胶囊（缓冲 / 流量）位于信息页布局内；电台标题行在主布局
        textViewGeneralInfo = view.findViewById(R.id.textViewGeneralInfo);
        // 顶栏电台名恒置选中态：长名超出单行宽度时走马灯循环滚动
        textViewGeneralInfo.setSelected(true);

        // 状态胶囊与元数据胶囊（TagsView）样式统一：同底色、同圆角、同字号、
        // 同 20sp 高、无描边；保留行首图标（时钟/流量，白色与文字同调）帮助辨识
        // 数值使用等宽（tabular）数字，每秒刷新时数字步进不跳动（API21+ 生效）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            String tnum = "tnum";
            statBufferChip.setFontFeatureSettings(tnum);
            statTrafficChip.setFontFeatureSettings(tnum);
            statListenChip.setFontFeatureSettings(tnum);
        }

        // 行首图标：时钟（缓冲）与上下箭头（流量），白色 85% 与胶囊文字同调
        statBufferChip.setCompoundDrawablesRelativeWithIntrinsicBounds(
                new IconicsDrawable(requireContext(), GoogleMaterial.Icon.gmd_access_time)
                        .size(IconicsSize.dp(12))
                        .color(IconicsColor.colorInt(0xD9FFFFFF)), null, null, null);
        statTrafficChip.setCompoundDrawablesRelativeWithIntrinsicBounds(
                new IconicsDrawable(requireContext(), GoogleMaterial.Icon.gmd_swap_vert)
                        .size(IconicsSize.dp(12))
                        .color(IconicsColor.colorInt(0xD9FFFFFF)), null, null, null);
        // 累计收听胶囊行首图标：历史时钟（gmd_history），与缓冲时钟区分
        statListenChip.setCompoundDrawablesRelativeWithIntrinsicBounds(
                new IconicsDrawable(requireContext(), GoogleMaterial.Icon.gmd_history)
                        .size(IconicsSize.dp(12))
                        .color(IconicsColor.colorInt(0xD9FFFFFF)), null, null, null);

        // 「正在播放」行首固定引导标签：强调色呼吸点（尺寸对齐设计稿 hero-now）+
        // 「正在播放：」引导词合成一张 compound drawable——drawable 不参与走马灯
        // 滚动，只有其后的内容文本滚动，满足「引导词固定、冒号后内容走马灯」；
        // 文字字号/颜色/阴影取自行 TextView 本身，与滚动内容同款视觉
        GradientDrawable nowDot = new GradientDrawable();
        nowDot.setShape(GradientDrawable.OVAL);
        nowDot.setColor(Utils.getThemeColor(requireContext(), R.attr.presetAccentBrightColor));
        nowDot.setSize(dp(7), dp(7));
        heroNowPlaying.setCompoundDrawablesRelativeWithIntrinsicBounds(
                createFixedLabelDrawable(heroNowPlaying, nowDot, getString(R.string.player_hero_now_playing, "")),
                null, null, null);
        heroNowPlaying.setCompoundDrawablePadding(dp(4));

        // 「正在录音」行首固定引导标签：录音警示色红点 + 「正在录音：」引导词（同上）
        GradientDrawable recDot = new GradientDrawable();
        recDot.setShape(GradientDrawable.OVAL);
        recDot.setColor(0xFFE53935);
        recDot.setSize(dp(7), dp(7));
        heroNowRecording.setCompoundDrawablesRelativeWithIntrinsicBounds(
                createFixedLabelDrawable(heroNowRecording, recDot, getString(R.string.player_hero_now_recording, "")),
                null, null, null);
        heroNowRecording.setCompoundDrawablePadding(dp(4));

        // 监听底部弹层状态：展开/收起会改变顶栏（FragmentPlayerSmall）的收起条件，
        // 但不触发分段切换，需在此手动刷新联动（见 updateNowPlayingRowVisibility）
        final View bottomSheet = requireActivity().findViewById(R.id.bottom_sheet);
        if (bottomSheet != null) {
            sheetBehavior = BottomSheetBehavior.from(bottomSheet);
            sheetBehavior.addBottomSheetCallback(bottomSheetCallback);
        }

        rowNowPlaying = view.findViewById(R.id.rowNowPlaying);
        imageViewConnectionTypeFull = view.findViewById(R.id.imageViewConnectionTypeFull);

        blockRecording = view.findViewById(R.id.blockRecording);
        imgRecordingIcon = view.findViewById(R.id.imgRecordingIcon);
        textViewRecordingSize = view.findViewById(R.id.textViewRecordingSize);
        textViewRecordingName = view.findViewById(R.id.textViewRecordingName);

        // 信息页主题派生样式（含录音块浮层底/描边）：需在 blockRecording 赋值后调用
        applyInfoPageThemeStyles();

        pagerContent = view.findViewById(R.id.pagerContent);
        historyAndRecordsPagerAdapter = new HistoryAndRecordsPagerAdapter(requireContext(), pagerContent, stationInfoPage);
        pagerContent.setAdapter(historyAndRecordsPagerAdapter);
        // 无限循环：初始落在中心副本区的「电台信息」页，两侧各留 3 份完整副本，
        // 「电台信息」继续右滑到「录音列表」、「录音列表」继续左滑到「电台信息」
        pagerContent.setCurrentItem(PAGER_CENTER_BASE, false);

        // 单行四段分段控件（UI 审查 P1-2）：取代原先两行 PagerTabStrip，四个页面全部保留
        setupSegmentTabs(view);

        // "本台曲目"顶部的正在播放头也可点击，与历史列表条目一致弹出曲目详情（含歌词入口）
        historyAndRecordsPagerAdapter.layoutCurrentPlaying.setOnClickListener(v -> showCurrentTrackInfoDialog());

        btnPlay = view.findViewById(R.id.buttonPlay);
        btnRecord = view.findViewById(R.id.buttonRecord);
        btnPreviousStation = view.findViewById(R.id.buttonPreviousStation);
        btnNextStation = view.findViewById(R.id.buttonNextStation);
        btnSwitchStation = view.findViewById(R.id.buttonSwitchStation);
        // 收藏/定时/歌词已迁入「电台信息」页 Hero，需从该页的视图树中查找
        btnFavourite = stationInfoPage.findViewById(R.id.buttonFavorite);
        btnVote = stationInfoPage.findViewById(R.id.buttonVote);
        voteUndoBar = stationInfoPage.findViewById(R.id.voteUndoBar);
        textVoteUndoHint = stationInfoPage.findViewById(R.id.textVoteUndoHint);
        TextView buttonVoteUndo = stationInfoPage.findViewById(R.id.buttonVoteUndo);
        if (buttonVoteUndo != null) {
            buttonVoteUndo.setOnClickListener(v -> {
                if (voteUndoBarStationUuid != null) {
                    VoteReporter.undo(requireContext(), voteUndoBarStationUuid);
                }
                hideVoteUndoBar();
                updateVoteButton();
            });
        }
        layoutSleepTimer = stationInfoPage.findViewById(R.id.layoutSleepTimer);
        imageSleepTimerIcon = stationInfoPage.findViewById(R.id.imageSleepTimerIcon);
        textSleepTimerCountdown = stationInfoPage.findViewById(R.id.textSleepTimerCountdown);
        btnLyrics = stationInfoPage.findViewById(R.id.buttonLyrics);

        historyAndRecordsPagerAdapter.recyclerViewCurrentStationHistory.setAdapter(stationHistoryAdapter);

        LinearLayoutManager llmCurrentStationHistory = new LinearLayoutManager(getContext());
        llmCurrentStationHistory.setOrientation(RecyclerView.VERTICAL);
        historyAndRecordsPagerAdapter.recyclerViewCurrentStationHistory.setLayoutManager(llmCurrentStationHistory);

        historyAndRecordsPagerAdapter.recyclerViewSongHistory.setAdapter(trackHistoryAdapter);

        LinearLayoutManager llmHistory = new LinearLayoutManager(getContext());
        llmHistory.setOrientation(RecyclerView.VERTICAL);
        historyAndRecordsPagerAdapter.recyclerViewSongHistory.setLayoutManager(llmHistory);

        // 曲目历史空态（UI 美化）：跟随适配器条目数切换居中空态
        trackHistoryAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onChanged() {
                updateEmptyState(historyAndRecordsPagerAdapter.emptySongHistory, historyAndRecordsPagerAdapter.recyclerViewSongHistory);
            }

            @Override
            public void onItemRangeInserted(int positionStart, int itemCount) {
                updateEmptyState(historyAndRecordsPagerAdapter.emptySongHistory, historyAndRecordsPagerAdapter.recyclerViewSongHistory);
            }

            @Override
            public void onItemRangeRemoved(int positionStart, int itemCount) {
                updateEmptyState(historyAndRecordsPagerAdapter.emptySongHistory, historyAndRecordsPagerAdapter.recyclerViewSongHistory);
            }
        });
        updateEmptyState(historyAndRecordsPagerAdapter.emptySongHistory, historyAndRecordsPagerAdapter.recyclerViewSongHistory);

        trackHistoryViewModel = new ViewModelProvider(this).get(TrackHistoryViewModel.class);
        trackHistoryViewModel.getStationHistoryPaged().observe(getViewLifecycleOwner(), new Observer<PagingData<TrackHistoryEntry>>() {
            @Override
            public void onChanged(@Nullable PagingData<TrackHistoryEntry> songHistoryEntries) {
                stationHistoryAdapter.submitData(getViewLifecycleOwner().getLifecycle(), songHistoryEntries);
            }
        });
        trackHistoryViewModel.getAllHistoryPaged().observe(getViewLifecycleOwner(), new Observer<PagingData<TrackHistoryEntry>>() {
            @Override
            public void onChanged(@Nullable PagingData<TrackHistoryEntry> songHistoryEntries) {
                trackHistoryAdapter.submitData(getViewLifecycleOwner().getLifecycle(), songHistoryEntries);
            }
        });

        recordingsAdapter = new RecordingsAdapter(requireContext(), recordingsManager);
        recordingsAdapter.setOnExportRequestedListener(recording -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                pendingExportRecording = recording;
                // MIME 用 "*/*"：录音扩展名随流类型变化（mp3/aac/ogg/ts 等），
                // 固定 MIME 会导致部分文件被置灰不可选，文件类型由文件名保证。
                exportRecordingLauncher.launch(recording.Name);
            } else {
                recordingsManager.exportRecordingToPublicDir(requireContext(), recording);
            }
        });
        recordingsAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            public void onItemRangeInserted(int positionStart, int itemCount) {
                updateEmptyState(historyAndRecordsPagerAdapter.emptyRecordings, historyAndRecordsPagerAdapter.recyclerViewRecordings);
                final LinearLayoutManager lm = (LinearLayoutManager) historyAndRecordsPagerAdapter.recyclerViewRecordings.getLayoutManager();
                if (lm.findFirstVisibleItemPosition() < 2) {
                    historyAndRecordsPagerAdapter.recyclerViewRecordings.scrollToPosition(0);
                }
            }

            @Override
            public void onChanged() {
                updateEmptyState(historyAndRecordsPagerAdapter.emptyRecordings, historyAndRecordsPagerAdapter.recyclerViewRecordings);
            }

            @Override
            public void onItemRangeRemoved(int positionStart, int itemCount) {
                updateEmptyState(historyAndRecordsPagerAdapter.emptyRecordings, historyAndRecordsPagerAdapter.recyclerViewRecordings);
            }
        });

        historyAndRecordsPagerAdapter.recyclerViewRecordings.setAdapter(recordingsAdapter);

        LinearLayoutManager llmRecordings = new LinearLayoutManager(getContext());
        llmRecordings.setOrientation(RecyclerView.VERTICAL);
        historyAndRecordsPagerAdapter.recyclerViewRecordings.setLayoutManager(llmRecordings);

        // 录音空态（UI 美化）：跟随适配器条目数切换居中空态
        updateEmptyState(historyAndRecordsPagerAdapter.emptyRecordings, historyAndRecordsPagerAdapter.recyclerViewRecordings);

        // 「电台信息」pane 与分页列表（本台曲目 / 曲目历史 / 录音）应占据其上方内容
        // 与录音状态块之外的剩余可视高度，只能在运行时确定。
        // 若剩余空间不足（如横屏），退化为与可视区等高，由外层滚动查看，保持原有行为。
        ViewTreeObserver viewTreeObserver = scrollViewContent.getViewTreeObserver();
        if (viewTreeObserver.isAlive()) {
            viewTreeObserver.addOnGlobalLayoutListener(this::applyContentHeights);
        }

        return view;
    }

    public void init() {
        if (!initialized) {
            fullUpdate();
        }

        // 每次从收起态展开都会走到这里（ActivityMain 的 EXPANDED 分支）。
        // 展开瞬间 Fragment 的 show() 事务尚未执行完，onHiddenChanged 里那次
        // fullUpdate 调 updateHeroFlow 时 isVisible() 往往还不为真，于是播放中的
        // 呼吸被跳过、且此后没有新的状态广播把它唤醒——表现就是「展开播放器后
        // 背景一动不动」。这里在事务落定后补一次判定，让呼吸必然起得来。
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            updateHeroFlow(PlayerServiceUtil.isPlaying());
            // 同理：show() 落定后再判定自动查歌词，避免展开瞬间 isHidden 仍为 true 导致错过本次曲目
            updateLyricsAutoQuery();
        }, 250);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        btnPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                
                
                if (PlayerServiceUtil.isPlaying()) {
                    
                    if (PlayerServiceUtil.isRecording()) {
                        
                        PlayerServiceUtil.stopRecording();
                        updateRunningRecording();
                    }

                    PlayerServiceUtil.pause(PauseReason.USER);
                } else {
                    
                    playLastFromHistory();
                }
                
                // 添加延迟检查，看看状态是否改变
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        
                    }
                }, 500);
            }
        });

        // 播放键按压缩放反馈（v3.1）：按下 scale(0.96) + 轻触感，抬起/取消回弹；
        // 返回 false 交回默认处理，点击与涟漪行为不变
        btnPlay.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(60).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                    break;
            }
            return false;
        });

        btnRecord.setOnClickListener(v -> {
            if (PlayerServiceUtil.isPlaying()) {
                if (PlayerServiceUtil.isRecording()) {
                    PlayerServiceUtil.stopRecording();
                } else {
                    // 录音写入应用专属外部目录，无需存储权限
                    PlayerServiceUtil.startRecording();
                }

                // 用户要求：点击录音不再跳转录音列表，停留当前页——信息页通过
                // 「正在录音」行（正在播放行下方）呈现录音状态，录音列表页仍有录音块
                updateRunningRecording();
            } else {
                Toast.makeText(getActivity(), getResources().getString(R.string.error_record_not_playing), Toast.LENGTH_SHORT).show();
            }
        });

        btnFavourite.setOnClickListener(v -> {
            DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());

            if (station == null) {
                return;
            }

            if (favouriteManager.has(station.StationUuid)) {
                StationActions.removeFromFavourites(requireContext(), v, v, station);
            } else {
                StationActions.markAsFavourite(requireContext(), station);
            }
        });

        // 社区投票：点击后进入 5 秒撤销窗口（窗口内再次点击即撤销），超时才真正上报
        btnVote.setOnClickListener(v -> {
            DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());
            if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
                return;
            }
            if (VoteReporter.isVoted(requireContext(), station.StationUuid)) {
                // 票已上报，社区端点没有减票能力，只如实提示
                Toast.makeText(requireContext(), R.string.vote_already, Toast.LENGTH_SHORT).show();
                return;
            }
            if (VoteReporter.isPending(requireContext(), station.StationUuid)) {
                VoteReporter.undo(requireContext(), station.StationUuid);
                updateVoteButton();
                return;
            }
            if (VoteReporter.voteDeferred(requireContext(), station, success -> {
                if (isAdded()) {
                    updateVoteButton();
                }
            })) {
                updateVoteButton();
                showVoteUndoBar(station);
            }
        });

        // 睡眠定时：复用主界面「在选定的分钟后停止播放」对话框；
        // 计时中点击胶囊同样打开弹层，可查看剩余、调整或取消
        layoutSleepTimer.setOnClickListener(v -> {
            if (getActivity() instanceof ActivityMain) {
                ((ActivityMain) getActivity()).showSleepTimerDialog();
            }
        });

        // 换台：弹出「我的收藏 / 最近收听」底部弹窗（按标签去重，避免重复弹出）
        btnSwitchStation.setOnClickListener(v -> {
            if (!isAdded()) {
                return;
            }
            FragmentManager fm = requireActivity().getSupportFragmentManager();
            Fragment old = fm.findFragmentByTag(StationSwitchSheetDialog.FRAGMENT_TAG);
            if (old != null && old.isVisible()) {
                return;
            }
            new StationSwitchSheetDialog().show(fm, StationSwitchSheetDialog.FRAGMENT_TAG);
        });

        // 上一台 / 下一台：沿当前点播列表（收藏或历史）顺序切换，服务内部已做无队列保护
        btnPreviousStation.setOnClickListener(v -> PlayerServiceUtil.skipToPrevious());
        btnNextStation.setOnClickListener(v -> PlayerServiceUtil.skipToNext());

        // 歌词：打开内置歌词面板（复用曲目详情中的歌词弹层）
        lyricsAutoQueryController = new LyricsAutoQueryController(requireContext(), btnLyrics);
        btnLyrics.setOnClickListener(v -> showLyricsForCurrentTrack());
    }

    /**
     * 打开当前曲目的内置歌词面板：艺术家/曲目取自实时元数据，缺解析结果时
     * 以原始标题兜底，再退到电台名；与「本台曲目」头部显示口径一致。
     */
    private void showLyricsForCurrentTrack() {
        if (!isAdded()) {
            return;
        }

        final StreamLiveInfo liveInfo = PlayerServiceUtil.getMetadataLive();
        String artist = liveInfo.getArtist();
        String track = liveInfo.getTrack();
        final String title = liveInfo.getTitle();

        if ("Unknown Track".equals(track) || TextUtils.isEmpty(track)) {
            track = title;
        }
        if ("Unknown Artist".equals(artist)) {
            artist = "";
        }
        if (TextUtils.isEmpty(track)) {
            DataRadioStation station = PlayerServiceUtil.getCurrentStation();
            if (station == null) {
                station = Utils.getCurrentOrLastStation(requireContext());
            }
            track = station != null ? station.Name : "";
        }
        if (TextUtils.isEmpty(track)) {
            return;
        }

        FragmentManager fm = getParentFragmentManager();
        Fragment existing = fm.findFragmentByTag(LyricsSheetDialog.FRAGMENT_TAG);
        if (existing != null && existing.isVisible()) {
            return;
        }
        LyricsSheetDialog.newInstance(artist, track, null).show(fm, LyricsSheetDialog.FRAGMENT_TAG);
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);

        if (hidden) {
            stopUpdating();
        } else {
            startUpdating();
        }

        if (touchInterceptListener != null) {
            touchInterceptListener.requestDisallowInterceptTouchEvent(false);
        }
    }

    @Override
    public void onResume() {
        super.onResume();

        startUpdating();
    }

    @Override
    public void onPause() {
        super.onPause();
        stopUpdating();
        // 停止呼吸动画，避免不可见时持续耗电
        if (adaptivePulse != null) {
            adaptivePulse.release();
        }
    }

    public void setTouchInterceptListener(TouchInterceptListener touchInterceptListener) {
        this.touchInterceptListener = touchInterceptListener;
    }

    private void startUpdating() {
        
        // Temporarily remove visibility check to ensure broadcast receiver is registered
        // if (!isVisible()) {
        //     Log.d("FragmentPlayerFull", "Fragment not visible, returning early");
        //     return;
        // }

        fullUpdate();

        refreshHandler.executePeriodically(timedUpdateTask, TIMED_UPDATE_INTERVAL);

        IntentFilter filter = new IntentFilter();

        filter.addAction(PlayerService.PLAYER_SERVICE_TIMER_UPDATE);
        filter.addAction(PlayerService.PLAYER_SERVICE_TIMER_FINISHED);
        filter.addAction(PlayerService.PLAYER_SERVICE_STATE_CHANGE);
        filter.addAction(PlayerService.PLAYER_SERVICE_META_UPDATE);
        filter.addAction(PlayerService.PLAYER_SERVICE_CONNECTION_TYPE_CHANGED);
        filter.addAction(PlayerService.PLAYER_SERVICE_BOUND);
        filter.addAction(DataRadioStation.RADIO_STATION_LOCAL_INFO_CHAGED);

        
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(updateUIReceiver, filter);
        

        recordingsManager.addRecordingsChangedListener(recordingsChangedListener);

        favouriteManager.addStationUpdateListener(favouriteUpdateListener);

        // 设置项变化即时生效：显示指示灯 / 呼吸开关
        PreferenceManager.getDefaultSharedPreferences(requireContext())
                .registerOnSharedPreferenceChangeListener(adaptivePrefListener);
    }

    private void stopUpdating() {
        if (getView() == null) {
            return;
        }

        // 播放器退到后台/收起：一并停掉 Hero 呼吸（隐藏后不会再收到 fullUpdate）
        setHeroBreathing(false);

        PreferenceManager.getDefaultSharedPreferences(requireContext())
                .unregisterOnSharedPreferenceChangeListener(adaptivePrefListener);

        if (lyricsAutoQueryController != null) {
            lyricsAutoQueryController.stop();
        }

        refreshHandler.cancel();

        if (trackMetadataCallback != null) {
            trackMetadataCallback.cancel();
        }

        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(updateUIReceiver);

        recordingsManager.removeRecordingsChangedListener(recordingsChangedListener);

        favouriteManager.removeStationUpdateListener(favouriteUpdateListener);

    }

    public void resetScroll() {
        scrollViewContent.scrollTo(0, 0);
        // v4.1 信息页为固定布局（无滚动容器），无需重置其内部滚动位置
        historyAndRecordsPagerAdapter.recyclerViewCurrentStationHistory.scrollToPosition(0);
        historyAndRecordsPagerAdapter.recyclerViewSongHistory.scrollToPosition(0);
        historyAndRecordsPagerAdapter.recyclerViewRecordings.scrollToPosition(0);
    }

    public boolean isScrolled() {
        return scrollViewContent.getScrollY() > 0;
    }

    private void playLastFromHistory() {
        RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
        DataRadioStation station = PlayerServiceUtil.getCurrentStation();

        if (station == null) {
            station = Utils.getLastPlayedStation(radioDroidApp);
        }

        if (station != null) {
            Utils.showPlaySelection(radioDroidApp, station, getActivity().getSupportFragmentManager());
        }
    }

    /**
     * 信息页备注行（Issue #54，v4.1 贴底 Hero）：居中轻量文字行——空态白 62%「添加备注」
     * 提示（行首备注图标），有备注时强调色亮变体正文；无卡片底，避免破坏沉浸感。
     * 点击整行弹出编辑对话框，保存后原地刷新。
     */
    private void updateStationNoteRow(DataRadioStation station) {
        StationNoteManager noteManager = ((RadioDroidApp) requireActivity().getApplication()).getStationNoteManager();
        String note = noteManager.getNote(station.StationUuid);
        final boolean hasNote = !TextUtils.isEmpty(note);

        textViewStationNote.setCompoundDrawablesRelativeWithIntrinsicBounds(buildNoteIcon(), null, null, null);
        if (!hasNote) {
            textViewStationNote.setText(R.string.note_add_hint);
            // Hero 沉浸背景上的空态占位提示：白 62% 弱化，不与正文争夺注意力
            textViewStationNote.setTextColor(ContextCompat.getColor(requireContext(), R.color.player_hero_text_faint));
        } else {
            textViewStationNote.setText(note);
            // 正文备注与行首图标同用强调色亮变体（Hero 深色底上保持可读，随配色方案联动）
            textViewStationNote.setTextColor(Utils.getThemeColor(requireContext(), R.attr.presetAccentBrightColor));
        }

        layoutStationNoteRow.setOnClickListener(v -> StationNoteDialog.show(requireContext(), station,
                newNote -> updateStationNoteRow(station)));
    }

    /**
     * 备注行首小图标：跟随预设强调色亮变体，与备注文字形成统一视觉锚点。
     */
    private Drawable buildNoteIcon() {
        return new IconicsDrawable(requireContext(), GoogleMaterial.Icon.gmd_description)
                .size(IconicsSize.dp(12))
                .color(IconicsColor.colorInt(Utils.getThemeColor(requireContext(), R.attr.presetAccentBrightColor)));
    }

    private void fullUpdate() {
        DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());

        if (station != null) {
            if (!station.StationUuid.equals(lastStationUuid)) {
                lastStationUuid = station.StationUuid;
                trackHistoryViewModel.setStationUuid(station.StationUuid);
            }
        }

        updateCurrentPlayingHeader();

        // 状态广播（点播放/点停止）到达时立即刷新顶栏的连接/网络状况图标
        updateConnectionTypeIcon();

        if (station != null) {
            final ShoutcastInfo shoutcastInfo = PlayerServiceUtil.getShoutcastInfo();
            // TODO: add some of shoutcast info

            final StreamLiveInfo liveInfo = PlayerServiceUtil.getMetadataLive();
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
                    // 投放模式下只显示真实曲目信息：解析出未知占位（或直链投放拿不到元数据）时
                    // 隐藏整行，不再显示“未知艺术家 - 未知歌曲”或过时内容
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
                // 播放中但元数据缺失/空白：显示未知占位而非留空（空白元数据已在
                // StreamLiveInfo 源头归一，此处兜底无元数据电台与存量场景）
                displayText = getString(R.string.unknown_artist) + " - " + getString(R.string.unknown_track);
                displayTextForAccessibility = getString(R.string.now_playing_all_unknown);
            }

            // 顶栏标题行恒显电台名（用户要求恢复；长名走马灯滚动）；曲目信息由
            // Hero「正在播放」行承担，顶栏不再重复
            textViewGeneralInfo.setText(station.Name);
            // 设置无障碍内容描述
            textViewGeneralInfo.setContentDescription(getString(R.string.content_desc_listening_station, station.Name));

            // 「正在播放」行置于状态胶囊下一行（信息组末尾）：播放中且有曲目时显示；
            // 停止/暂停后元数据仍是最后缓存曲目，继续显示会让用户误解电台仍在播出，
            // 隐藏时只影响该行自身（GONE），上方电台名与胶囊位置不动
            if (PlayerServiceUtil.isPlaying() && !TextUtils.isEmpty(displayText)) {
                // 引导词「正在播放：」已合成进行首 compound drawable（固定不滚动），
                // 文本区只放冒号后的内容
                String nowPlayingText = displayText;
                boolean textChanged = !TextUtils.equals(nowPlayingText, heroNowPlaying.getText());
                if (textChanged) {
                    heroNowPlaying.setText(nowPlayingText);
                }
                // 恒置选中态：文本超宽时走马灯循环滚动（TextView 跑马灯需要 selected/focused）
                heroNowPlaying.setSelected(true);
                if (heroNowPlaying.getVisibility() != View.VISIBLE) {
                    heroNowPlaying.setVisibility(View.VISIBLE);
                    restartMarqueeAfterLayout(heroNowPlaying); // 转可见：补启走马灯
                } else if (textChanged) {
                    restartMarqueeAfterLayout(heroNowPlaying); // 文本变化：重测起滚
                }
            } else {
                heroNowPlaying.setVisibility(View.GONE);
            }

            // Hero 电台名：电台身份的唯一大字标识（顶栏另恒显单行走马灯电台名）
            heroStationName.setText(station.Name);

            // Hero 元数据胶囊行：比特率 · 编码 · 地区 · 语言（空值跳过）
            List<String> metaChips = new ArrayList<>();
            int liveBitrate = (shoutcastInfo != null && shoutcastInfo.bitrate > 0)
                    ? shoutcastInfo.bitrate : station.Bitrate;
            if (liveBitrate > 0) {
                metaChips.add(getString(R.string.station_detail_bitrate, liveBitrate));
            }
            if (!TextUtils.isEmpty(station.Codec)) {
                metaChips.add(station.Codec);
            }
            String regionChip = buildRegionChip(station);
            if (!TextUtils.isEmpty(regionChip)) {
                metaChips.add(regionChip);
            }
            if (!TextUtils.isEmpty(station.Language)) {
                metaChips.add(station.Language);
            }
            heroMetaChips.setTags(metaChips);

            // 电台信息页正文里不再重复比特率/编码/地区/语言（getLongDetails 已由胶囊行承担）
            // v4.1：风格标签已按设计移除，不再展示

            // 备注行（Issue #54）：展示当前电台备注并提供编辑入口
            updateStationNoteRow(station);
        }

        updateAlbumArt();
        updateRecordings();

        // 直接更新播放按钮，类似于小播放器的实现

        if (PlayerServiceUtil.isPlaying()) {

            btnPlay.setImageResource(R.drawable.ic_pause_circle);
            btnPlay.setContentDescription(getResources().getString(R.string.detail_pause));
        } else {

            btnPlay.setImageResource(R.drawable.ic_play_circle);
            btnPlay.setContentDescription(getResources().getString(R.string.detail_play));
        }

        updateRecordButton(PlayerServiceUtil.isPlaying(), PlayerServiceUtil.isRecording());
        updateFavouriteButton();
        updateVoteButton();

        updateConnectionTypeIcon();

        // 未播放时状态胶囊只显示标签名（「缓冲时长」「流量」），播放中由
        // TimedUpdateTask 每秒填充「标签 + 数值」，停止/暂停后恢复为纯标签
        if (!PlayerServiceUtil.isPlaying()) {
            statBufferChip.setText(R.string.player_stat_buffer);
            statTrafficChip.setText(R.string.player_stat_data);
        }

        // Hero 背景动态层：仅真正播放（Playing）时背景虚化图标呼吸缩放，暂停（Paused）
        // 与停止（Idle）平滑落回原尺寸并静止（用户要求暂停也回静态）；
        // 「正在播放」行与状态胶囊仍按 isPlaying() 处理（暂停即隐藏/回退标签名）
        PlayState state = PlayerServiceUtil.getPlayerState();
        updateHeroFlow(state == PlayState.Playing);

        timedUpdateTask.run();

        // 累计收听胶囊：播放中/未播放均常显（从未听过显示 00:00:00），
        // 播放中由 TimedUpdateTask 每秒实时走动
        updateListenChip(station);
        updateSleepTimerChip();

        updateLyricsAutoQuery();

        initialized = true;
    }

    /**
     * 自动查询仅在"全屏播放器可见 + 正在播放 + 开关开启 + 内置来源"时触发；
     * 元数据是否有效由控制器统一复用歌词仓库的校验逻辑。
     */
    private void updateLyricsAutoQuery() {
        if (lyricsAutoQueryController == null) {
            return;
        }
        boolean active = isAdded() && isResumed() && !isHidden() && PlayerServiceUtil.isPlaying();
        final StreamLiveInfo liveInfo = PlayerServiceUtil.getMetadataLive();
        lyricsAutoQueryController.update(active, liveInfo.getArtist(), liveInfo.getTrack());
    }

    /**
     * 更新「累计收听」胶囊：数据 = 持久累计（ListenStatsManager）+ 播放中会话
     * 未落盘部分（PlayerServiceUtil.getStationListenExtraMillis，仅当会话属于本电台）。
     * 无选中电台时隐藏；格式恒为 HH:MM:SS（时:分:秒，等宽数字防跳动）。
     */
    private void updateListenChip(DataRadioStation station) {
        if (statListenChip == null) {
            return;
        }
        if (station == null) {
            statListenChip.setVisibility(View.GONE);
            return;
        }
        statListenChip.setVisibility(View.VISIBLE);

        long totalSeconds = listenStats.getSeconds(station.StationUuid);
        if (PlayerServiceUtil.isPlaying()) {
            totalSeconds += PlayerServiceUtil.getStationListenExtraMillis(station.StationUuid) / 1000;
        }
        statListenChip.setText(getString(R.string.player_stat_listen_total, formatElapsedHMS(totalSeconds)));
    }

    /**
     * 更新睡眠定时按钮/胶囊：
     * 无定时时为原 40dp 圆形按钮；计时中就地展开为「月亮图标 + 剩余时间」胶囊，
     * 最后 60 秒改用主题强调色。数据只取服务端剩余秒数，每秒由 TimedUpdateTask
     * 调用，开始/取消/到点的广播到达时也会立即调用。
     */
    private void updateSleepTimerChip() {
        if (layoutSleepTimer == null || imageSleepTimerIcon == null || textSleepTimerCountdown == null) {
            return;
        }
        long remainingSeconds = PlayerServiceUtil.getTimerSeconds();
        boolean active = remainingSeconds > 0;
        boolean lowTime = active && remainingSeconds <= 60;
        String text = active ? formatSleepTimerCountdown(remainingSeconds) : "";

        if (!text.equals(sleepTimerChipText)) {
            sleepTimerChipText = text;
            textSleepTimerCountdown.setText(text);
        }

        boolean stateChanged = active != sleepTimerChipActive || lowTime != sleepTimerChipLowTime;
        if (stateChanged) {
            sleepTimerChipActive = active;
            sleepTimerChipLowTime = lowTime;

            textSleepTimerCountdown.setVisibility(active ? View.VISIBLE : View.GONE);
            if (active) {
                int accent = resolveThemeColor(R.attr.presetAccentBrightColor);
                layoutSleepTimer.setBackground(buildSleepTimerPillBackground(lowTime, accent));
                layoutSleepTimer.setPadding(dp(7), 0, dp(12), 0);
                textSleepTimerCountdown.setTextColor(lowTime ? accent : 0xEBFFFFFF);
                ImageViewCompat.setImageTintList(imageSleepTimerIcon,
                        ColorStateList.valueOf(lowTime ? accent : Color.WHITE));
            } else {
                layoutSleepTimer.setBackground(ContextCompat.getDrawable(requireContext(),
                        R.drawable.bg_player_hero_button));
                layoutSleepTimer.setPadding(dp(7), 0, dp(7), 0);
                ImageViewCompat.setImageTintList(imageSleepTimerIcon,
                        ColorStateList.valueOf(Color.WHITE));
            }
            animateSleepTimerChip();
        }

        layoutSleepTimer.setContentDescription(active
                ? getString(R.string.sleep_timer_chip_content_desc, text)
                : getString(R.string.nav_item_add_sleep));
    }

    /** 胶囊底：半透明白玻璃 + 1dp 描边（低时间态描边取主题强调色），保留按下反馈。 */
    private Drawable buildSleepTimerPillBackground(boolean lowTime, int accent) {
        int strokeColor = lowTime ? accent : 0x26FFFFFF;
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_pressed},
                createSleepTimerPillShape(0x4DFFFFFF, strokeColor));
        background.addState(new int[]{},
                createSleepTimerPillShape(0x2BFFFFFF, strokeColor));
        return background;
    }

    private GradientDrawable createSleepTimerPillShape(int fillColor, int strokeColor) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setCornerRadius(dp(20));
        shape.setColor(fillColor);
        shape.setStroke(dp(1), strokeColor);
        return shape;
    }

    /** 状态切换时做一次轻微缩放/淡入，避免宽度突变显得生硬；系统关闭动画时自动跳过。 */
    private void animateSleepTimerChip() {
        if (layoutSleepTimer == null) {
            return;
        }
        layoutSleepTimer.animate().cancel();
        layoutSleepTimer.setScaleX(0.94f);
        layoutSleepTimer.setScaleY(0.94f);
        layoutSleepTimer.setAlpha(0.85f);
        layoutSleepTimer.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140).start();
    }

    /** 剩余时间格式：不足 1 小时用 m:ss，超过 1 小时用 h:mm:ss（与胶囊宽度上限匹配）。 */
    private static String formatSleepTimerCountdown(long totalSeconds) {
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(java.util.Locale.US, "%d:%02d", minutes, seconds);
    }

    /** 解析主题属性颜色（低时间态的强调色需适配 8 套配色预设）。 */
    private int resolveThemeColor(int attr) {
        TypedValue value = new TypedValue();
        requireContext().getTheme().resolveAttribute(attr, value, true);
        return value.resourceId != 0
                ? ContextCompat.getColor(requireContext(), value.resourceId)
                : value.data;
    }

    /** 秒数格式化为恒定宽度的 HH:MM:SS（时:分:秒，超过 999 小时顺延小时位）。 */
    private static String formatElapsedHMS(long totalSeconds) {
        if (totalSeconds < 0) {
            totalSeconds = 0;
        }
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        return String.format(java.util.Locale.US, "%02d:%02d:%02d", hours, minutes, seconds);
    }

    private void updateCurrentPlayingHeader() {
        if (historyAndRecordsPagerAdapter == null || historyAndRecordsPagerAdapter.textViewCurrentTrack == null) {
            return;
        }

        DataRadioStation station = PlayerServiceUtil.getCurrentStation();
        if (station == null) {
            station = Utils.getCurrentOrLastStation(requireContext());
        }

        final StreamLiveInfo liveInfo = PlayerServiceUtil.getMetadataLive();
        String trackDisplay = liveInfo.getTrack();
        String artistDisplay = liveInfo.getArtist();
        final boolean remoteDlna = PlayerServiceUtil.isRemoteDlnaPlayback();

        if ("Unknown Track".equals(trackDisplay) || "未知".equals(trackDisplay)) {
            trackDisplay = getString(R.string.unknown_track);
        }
        if ("Unknown Artist".equals(artistDisplay) || "未知".equals(artistDisplay)) {
            artistDisplay = getString(R.string.unknown_artist);
        }

        boolean hasArtistAndTrack = liveInfo.hasArtistAndTrack()
                && !(remoteDlna && isUnknownMetadata(liveInfo.getArtist()) && isUnknownMetadata(liveInfo.getTrack()));
        if (hasArtistAndTrack) {
            historyAndRecordsPagerAdapter.textViewCurrentTrack.setText(trackDisplay);
            historyAndRecordsPagerAdapter.textViewCurrentArtist.setText(artistDisplay);
        } else {
            String streamTitle = liveInfo.getTitle();
            if (!TextUtils.isEmpty(streamTitle)) {
                historyAndRecordsPagerAdapter.textViewCurrentTrack.setText(streamTitle);
                historyAndRecordsPagerAdapter.textViewCurrentArtist.setText(station != null ? station.Name : "");
            } else {
                historyAndRecordsPagerAdapter.textViewCurrentTrack.setText(station != null ? station.Name : getString(R.string.unknown_track));
                historyAndRecordsPagerAdapter.textViewCurrentArtist.setText("");
            }
        }

        if (station != null) {
            loadStationIconWithFallback(historyAndRecordsPagerAdapter.imageViewCurrentPlayingIcon, station.IconUrl, station.HomePageUrl, station.StationUuid, station.Name);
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

    private void showCurrentTrackInfoDialog() {
        DataRadioStation station = PlayerServiceUtil.getCurrentStation();
        if (station == null) {
            station = Utils.getCurrentOrLastStation(requireContext());
        }
        if (station == null) {
            return;
        }

        final StreamLiveInfo liveInfo = PlayerServiceUtil.getMetadataLive();
        String artist = liveInfo.getArtist();
        String track = liveInfo.getTrack();
        String title = liveInfo.getTitle();

        // 与头部显示一致的兜底：元数据缺解析结果时，以原始标题作为曲目名
        if ("Unknown Track".equals(track) || track.isEmpty()) {
            if (TextUtils.isEmpty(title)) {
                return;
            }
            track = title;
        }
        if ("Unknown Artist".equals(artist) || artist.isEmpty()) {
            artist = "";
        }

        TrackHistoryEntry entry = new TrackHistoryEntry();
        entry.stationUuid = station.StationUuid;
        entry.stationIconUrl = station.IconUrl;
        entry.artist = artist;
        entry.track = track;
        entry.title = title;
        entry.startTime = new Date();
        // endTime 早于 startTime 表示曲目仍在播放，与曲目历史的"正在播放"语义一致
        entry.endTime = new Date(0);

        TrackHistoryInfoDialog.newInstance(entry).show(requireActivity().getSupportFragmentManager(), TrackHistoryInfoDialog.FRAGMENT_TAG);
    }

    private void updateConnectionTypeIcon() {
        updateConnectionTypeIcon(ConnectivityChecker.getCurrentConnectionType(requireContext()));
    }

    /**
     * 顶栏的「连接状态 + 网络状况」合并图标：WiFi 用弧带造型、移动数据用信号条造型，
     * 两者同一尺寸同一粗细、都不含空心格——形状区分网络类型，质量只由颜色表达（绿/黄/红），
     * 正在拉数据、蓄缓冲或重试时缓慢呼吸。全屏播放器信息页不再单独显示指示灯。
     */
    private void updateConnectionTypeIcon(ConnectivityChecker.ConnectionType connectionType) {
        if (imageViewConnectionTypeFull == null) {
            return;
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext().getApplicationContext());
        final boolean showType = prefs.getBoolean(PlayerService.METERED_CONNECTION_WARNING_KEY, false);
        final boolean showQuality = prefs.getBoolean(
                net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.PREF_VISIBLE, true);

        if ((!showType && !showQuality) || connectionType == null
                || connectionType == ConnectivityChecker.ConnectionType.NONE || !PlayerServiceUtil.isPlaying()) {
            if (adaptivePulse != null) {
                adaptivePulse.release();
            }
            imageViewConnectionTypeFull.setVisibility(View.GONE);
            return;
        }

        final int quality = showQuality ? PlayerServiceUtil.getAdaptiveQuality() : 1;
        final int color = showQuality
                ? net.programmierecke.radiodroid2.players.adaptive.AdaptiveQualityDialog.colorForQuality(quality)
                : Utils.getThemeColor(requireContext(), android.R.attr.colorAccent);

        final boolean wifi = connectionType == ConnectivityChecker.ConnectionType.NOT_METERED;
        imageViewConnectionTypeFull.setImageResource(
                net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.connectionIconRes(wifi));
        ImageViewCompat.setImageTintList(imageViewConnectionTypeFull, ColorStateList.valueOf(color));
        imageViewConnectionTypeFull.setContentDescription(getString(wifi
                ? R.string.content_desc_connection_type_wifi : R.string.content_desc_connection_type_mobile) + (showQuality
                ? "，" + getString(net.programmierecke.radiodroid2.players.adaptive.AdaptiveQualityDialog.qualityDescriptionRes(quality))
                : ""));
        imageViewConnectionTypeFull.setVisibility(View.VISIBLE);

        if (adaptivePulse != null) {
            final boolean pulseAllowed = prefs.getBoolean(
                    net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.PREF_PULSE, true);
            adaptivePulse.update(showQuality && pulseAllowed && PlayerServiceUtil.isAdaptivePulseActive(),
                    quality == 3
                            ? net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.urgentPeriodMs()
                            : net.programmierecke.radiodroid2.players.adaptive.AdaptiveIndicatorPulse.normalPeriodMs());
        }
    }

    private void updatePlaybackButtons(boolean playing, boolean recording) {
        updatePlayButton(playing);
        updateRecordButton(playing, recording);
    }

    private void updatePlayButton(boolean playing) {
        
        if (playing) {
            
            btnPlay.setImageResource(R.drawable.ic_pause_circle);
            btnPlay.setContentDescription(getResources().getString(R.string.detail_pause));
            
        } else {
            
            btnPlay.setImageResource(R.drawable.ic_play_circle);
            btnPlay.setContentDescription(getResources().getString(R.string.detail_play));
            
        }
    }

    private void updateRecordButton(boolean playing, boolean recording) {
        btnRecord.setEnabled(true);

        if (recording) {
            btnRecord.setImageResource(R.drawable.ic_stop_recording);
            btnRecord.setContentDescription(getResources().getString(R.string.detail_stop));
            btnRecord.setAlpha(1.0f);
        } else {
            btnRecord.setImageResource(R.drawable.ic_start_recording);

            if (!playing) {
                btnRecord.setAlpha(0.5f);
                btnRecord.setContentDescription(getResources().getString(R.string.error_record_not_playing));
            } else {
                btnRecord.setAlpha(1.0f);
                btnRecord.setContentDescription(getResources().getString(R.string.image_button_record));
            }
        }
    }

    private void updateRecordings() {
        final android.app.Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        // 录音列表更新可能来自后台线程（启动扫描/信息补全），统一切回主线程
        activity.runOnUiThread(() -> {
            if (!isAdded() || getView() == null || recordingsAdapter == null) {
                return;
            }
            recordingsAdapter.setRecordings(recordingsManager.getSavedRecordings());
            updateRunningRecording();
        });
    }

    private void updateRunningRecording() {
        recordingRowActive = PlayerServiceUtil.isRecording();
        if (recordingRowActive) {
            final Map<Recordable, RunningRecordingInfo> runningRecordings = recordingsManager.getRunningRecordings();
            final RunningRecordingInfo recordingInfo = runningRecordings.entrySet().iterator().next().getValue();

            imgRecordingIcon.startAnimation(AnimationUtils.loadAnimation(getContext(), R.anim.blink_recording));
            textViewRecordingSize.setText(Utils.getReadableBytes(recordingInfo.getBytesWritten()));
            textViewRecordingName.setText(recordingInfo.getFileName());
            // 「正在录音」行与录音块共用同一录音状态，文件名同源同命名规则；
            // 引导词「正在录音：」已合成进行首 drawable（固定不滚动），文本区只放文件名
            if (heroNowRecording != null) {
                String recText = recordingInfo.getFileName();
                if (!TextUtils.equals(recText, heroNowRecording.getText())) {
                    // 文本变化才 setText + 补启走马灯：录音块每秒刷新字节数会连带
                    // 走到这里，重复切换选中态会把滚动节拍永远卡在起滚延迟上
                    heroNowRecording.setText(recText);
                    heroNowRecording.setSelected(true);
                    restartMarqueeAfterLayout(heroNowRecording);
                }
            }
        } else {
            imgRecordingIcon.clearAnimation();
        }
        updateRecordingRowVisibility();
    }

    /**
     * 录音状态呈现（用户要求）：录音行与录音块是同一录音状态的两种呈现——
     * 同显同隐、按分段互斥：信息页显示「正在录音」行（正在播放行下方），
     * 录音列表页显示录音块，其余页隐藏；切换标签即可看到不同呈现。
     * 显隐变化会触发外层全局布局回调，内容 pager 高度随之自动重算。
     */
    private void updateRecordingRowVisibility() {
        if (segmentTabs == null || blockRecording == null) {
            return;
        }
        final int position = segmentTabs.getSelectedTabPosition();
        blockRecording.setVisibility(
                position == 3 && recordingRowActive ? View.VISIBLE : View.GONE);
        if (heroNowRecording != null) {
            final boolean wantVisible = position == 0 && recordingRowActive;
            if (wantVisible && heroNowRecording.getVisibility() != View.VISIBLE) {
                // 转可见（如切回电台信息分段）：补启走马灯——文本未变时 setText 侧
                // 不会触发，此处兜底；隐藏行跳过，转可见时由本分支触发
                heroNowRecording.setVisibility(View.VISIBLE);
                restartMarqueeAfterLayout(heroNowRecording);
            } else if (!wantVisible) {
                heroNowRecording.setVisibility(View.GONE);
            }
        }
        updateNowPlayingRowVisibility();
    }

    /**
     * 「正在播放/正在录音」行走马灯补启：TextView 跑马灯要求在布局完成、行宽最终
     * 确定后发生选中态切换才会真正起滚——setText 后立刻 setSelected(true) 时若行
     * 尚未完成布局（mLayout 为空或仍是旧文本的布局），startMarquee 会静默放弃，
     * 且后续布局不会重试（真机实测两行恒为静态省略号）。改为 post 到布局完成之后
     * （setText/显隐变化已排入遍历同步屏障，post 任务必然晚于本轮 layout 执行），
     * 强制 false→true 的选中态转换触发 startMarquee 重新测量起滚。隐藏行不起滚，
     * 转可见时由显隐切换点再触发；文本未变不调用，避免高频刷新重置滚动节拍。
     */
    private void restartMarqueeAfterLayout(final TextView row) {
        if (row == null) {
            return;
        }
        row.post(new Runnable() {
            @Override
            public void run() {
                if (row.getVisibility() != View.VISIBLE || row.getWidth() <= 0) {
                    return;
                }
                row.setSelected(false);
                row.setSelected(true); // false→true 转换触发 startMarquee（此刻布局已完成）
            }
        });
    }

    /**
     * 行首固定引导标签（圆点 + 引导词文字合成一张位图）：compound drawable 位于
     * 走马灯文本区之外天然不滚动，实现「引导词固定、冒号后内容走马灯」。
     * 文字的字号/字体/颜色/阴影全部取自行 TextView 本身，保证与滚动内容同款视觉；
     * 位图四周预留阴影晕开空间，避免暗晕被裁切后引导词看起来比内容更"硬"。
     */
    private Drawable createFixedLabelDrawable(@NonNull TextView row, @NonNull GradientDrawable dot,
                                              @NonNull String label) {
        final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTypeface(row.getTypeface());
        paint.setTextSize(row.getTextSize());
        paint.setColor(row.getCurrentTextColor());

        final float shadowRadius = row.getShadowRadius();
        final float shadowDx = row.getShadowDx();
        final float shadowDy = row.getShadowDy();
        final int shadowColor = row.getShadowColor();
        final boolean hasShadow = shadowColor != 0 && shadowRadius > 0;
        if (hasShadow) {
            paint.setShadowLayer(shadowRadius, shadowDx, shadowDy, shadowColor);
        }

        final Paint.FontMetrics fm = paint.getFontMetrics();
        final float textWidth = paint.measureText(label);
        final float textHeight = fm.descent - fm.ascent;
        // 阴影晕开余量：半径 + 偏移绝对值 + 1px 保底
        final float shadowPad = hasShadow
                ? (float) Math.ceil(shadowRadius + Math.abs(shadowDx) + Math.abs(shadowDy) + 1)
                : 0;
        final int dotSize = dp(7);
        final int dotGap = dp(6); // 圆点与引导词的间距（原行首圆点样式不变）
        final int width = (int) Math.ceil(shadowPad * 2 + dotSize + dotGap + textWidth);
        final int height = (int) Math.ceil(shadowPad * 2 + Math.max(dotSize, textHeight));

        final Bitmap bmp = Bitmap.createBitmap(Math.max(1, width), Math.max(1, height),
                Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bmp);
        dot.setBounds((int) shadowPad, (int) ((height - dotSize) / 2f),
                (int) shadowPad + dotSize, (int) ((height + dotSize) / 2f));
        dot.draw(canvas);
        final float baseline = (height - textHeight) / 2f - fm.ascent;
        canvas.drawText(label, shadowPad + dotSize + dotGap, baseline, paint);

        final BitmapDrawable d = new BitmapDrawable(getResources(), bmp);
        d.setBounds(0, 0, width, height);
        return d;
    }

    /**
     * 主布局通用标题行（rowNowPlaying）恒隐藏（用户要求）：电台名只显示在展开态
     * 顶栏（FragmentPlayerSmall HEADER，电台图标 + 电台名 + 连接图标 + ⋮ 菜单），
     * 不再在分段条上方重复显示一行电台名。行保留在布局中（textViewGeneralInfo
     * 等引用仍在），仅恒 GONE 不占位。
     */
    private void updateNowPlayingRowVisibility() {
        if (rowNowPlaying == null) {
            return;
        }
        rowNowPlaying.setVisibility(View.GONE);

        // 迷你条 header（FragmentPlayerSmall）恒展开：展开态顶栏常显电台图标 +
        // 电台名 + 连接图标 + ⋮，不再按分段收起
        if (getActivity() != null) {
            androidx.fragment.app.Fragment headerFragment =
                    getActivity().getSupportFragmentManager().findFragmentById(R.id.fragment_player_small);
            if (headerFragment instanceof FragmentPlayerSmall) {
                ((FragmentPlayerSmall) headerFragment).setHeaderContentCollapsed(false);
            }
        }
    }

    /**
     * Hero 背景镜像（v3.1）：与 imageViewArt 共用同一位图——imageViewArt 每次内容
     * 变化都会触发绘制前回调，在此把当前位图缩小并轻度模糊后铺到背景层（60% 透明度）。
     * 占位态 / 无 logo 电台改用主题色渐变兜底，保证 Hero 任何时刻都有完整背景。
     */
    private void updateHeroBackgroundFromArt() {
        if (heroBgImage == null) {
            return;
        }
        if (heroArtMode != HeroArtMode.LOGO || imageViewArt == null) {
            applyHeroGradient();
            return;
        }

        Drawable current = imageViewArt.getDrawable();
        if (current == null || current == lastMirroredDrawable) {
            return;
        }
        if (!(current instanceof BitmapDrawable)) {
            // 占位图等非位图内容：不镜像，走主题渐变兜底
            applyHeroGradient();
            return;
        }

        heroGradientApplied = false;
        lastMirroredDrawable = current;
        Bitmap source = ((BitmapDrawable) current).getBitmap();
        Bitmap blurred = blurHeroBitmap(source);
        if (blurred == null) {
            applyHeroGradient();
            return;
        }
        // 0.75：早先 0.6 的透明度叠加大面积模糊后整体对比度过低，背景只剩一团糊，
        // 提高不透明度让虚化图标的明暗层次透出来（仍是毛玻璃，不与前景卡片抢注意力）
        heroBaseAlpha = 0.75f;
        heroBgImage.setAlpha(heroBaseAlpha);
        heroBgImage.setImageBitmap(blurred);
    }

    /** Hero 无位图时的兜底背景：按预设强调色生成的对角渐变（亮/暗主题分别派生）。 */
    private void applyHeroGradient() {
        if (heroGradientApplied || heroBgImage == null) {
            return;
        }
        heroGradientApplied = true;
        lastMirroredDrawable = null;

        final int accent = Utils.getThemeColor(requireContext(), R.attr.presetAccentColor);
        final boolean dark = Utils.isCurrentThemeDark(requireContext());
        // 亮色：800 阶主体 + 两端向黑/白微偏移制造纵深；暗色：整体压暗保持沉浸
        final int startColor = ColorUtils.blendARGB(accent, Color.BLACK, dark ? 0.45f : 0.22f);
        final int endColor = ColorUtils.blendARGB(accent, dark ? Color.BLACK : Color.WHITE, dark ? 0.12f : 0.22f);
        GradientDrawable gradient = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{startColor, accent, endColor});
        heroBaseAlpha = 1f;
        heroBgImage.setAlpha(heroBaseAlpha);
        heroBgImage.setImageDrawable(gradient);
    }

    /**
     * Hero 背景动态化：仅真正播放（Playing）时，被「毛玻璃」压住的虚化电台图标做
     * 缓慢的「双轴呼吸」——缩放（放大 ↔ 回缩）+ 同相亮度脉冲（膨胀最暗、回缩最亮），
     * 同时光晕层反相明灭（膨胀最亮且收拢）；暂停（Paused）与停止（Idle）平滑落回原尺寸
     * 并静止。系统开启「减少动态效果」（动画时长缩放 = 0）时不启动呼吸。
     */
    private void updateHeroFlow(boolean playing) {
        // 仅在播放器确实可见（未收起/未隐藏/窗口可见）时呼吸：不可见的无限动画只白烧电量
        if (heroBgImage == null || !isVisible()) {
            return;
        }
        // 页码守卫：呼吸只属「电台信息」页——停在其他分段页时背景已离屏，不启动
        // （pager 未创建时放行：初始尚无翻页概念，见 suspendHeroFlowForPaging）
        if (pagerContent != null
                && pagerContent.getCurrentItem() % PAGER_REAL_COUNT != 0) {
            return;
        }
        // 系统「减少动态效果」→ 不起呼吸，保持静态模糊背景
        // boolean reduceMotion = Settings.Global.getFloat(requireContext().getContentResolver(),
        //         Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        // 播放态呼吸动画暂时关闭：播放时背景保持静止（仅 Hero 背景），不再缩放/明灭
        // setHeroBreathing(playing && !reduceMotion);
        setHeroBreathing(false);
    }

    /**
     * 呼吸开关。开：按「慢吸 → 短暂停顿 → 较快呼出」的非对称曲线无限循环
     * （1.0 → {@link #HERO_BREATH_MAX_SCALE} → 1.0）；关：从当前倍率平滑落回 1.0 后冻结。
     * 已在呼吸时不重启——updateHeroFlow 会随播放状态广播反复调用，重启会打断呼吸节奏。
     *
     * 之所以不用 ofFloat(1, 1.28) + REVERSE：REVERSE 的往返严格等长且对称，读起来像
     * 匀速机械脉冲；真实呼吸吸气略长、到顶有停顿、呼气略快，故改用 0→1 的线性进度，
     * 由 {@link #breathExpand(float)} 自行把进度映射成非对称的膨胀曲线。
     */
    private void setHeroBreathing(boolean on) {
        if (heroBgImage == null) {
            return;
        }
        if (on) {
            // 除 heroBreathing 标志外还要确认动画真的在跑：动画曾被 cancel 而标志
            // 未同步复位时，只看标志会让呼吸永久起不来（无任何状态广播可唤醒）。
            if (heroBreathing && heroBreathAnimator != null && heroBreathAnimator.isRunning()) {
                return; // 已在呼吸，不打断
            }
            heroBreathing = true;
            startBreathAnimator();
            return;
        }
        if (!heroBreathing && heroBgImage.getScaleX() == 1f) {
            return; // 本就静止且在原尺寸
        }
        heroBreathing = false;
        startBreathResetAnimator();
    }

    /** 启动无限循环的呼吸：动画值只是 0→1 的线性相位，形态由 {@link #breathExpand(float)} 决定 */
    private void startBreathAnimator() {
        if (heroBreathAnimator != null) {
            heroBreathAnimator.cancel();
        }
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(HERO_BREATH_PERIOD_MS);
        animator.setInterpolator(new LinearInterpolator());
        animator.setRepeatCount(-1);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.addUpdateListener(animation -> applyBreathFrame((float) animation.getAnimatedValue()));
        heroBreathAnimator = animator;
        animator.start();
    }

    /**
     * 把周期相位 t（0~1）映射为膨胀量（0~1）：
     * 0 ~ 55% 慢吸（半余弦，起步与到顶都自然减速）→ 55% ~ 63% 停在全满 →
     * 63% ~ 100% 较快呼出（半余弦落回 0）。
     */
    private static float breathExpand(float t) {
        if (t < 0f) {
            t += 1f;
        } else if (t >= 1f) {
            t -= 1f;
        }
        if (t < HERO_BREATH_INHALE_END) {
            return 0.5f - 0.5f * (float) Math.cos(Math.PI * t / HERO_BREATH_INHALE_END);
        }
        if (t < HERO_BREATH_HOLD_END) {
            return 1f;
        }
        final float p = (t - HERO_BREATH_HOLD_END) / (1f - HERO_BREATH_HOLD_END);
        return 0.5f + 0.5f * (float) Math.cos(Math.PI * p);
    }

    /** 按周期相位施加一帧呼吸：缩放用当前相位，亮度与光晕用滞后相位 */
    private void applyBreathFrame(float t) {
        final float expand = breathExpand(t);
        final float scale = 1f + (HERO_BREATH_MAX_SCALE - 1f) * expand;
        heroBgImage.setScaleX(scale);
        heroBgImage.setScaleY(scale);

        // 亮度与光晕取「滞后相位」：形体先膨胀、光后到（约 150ms）
        final float lightExpand = breathExpand(t - HERO_BREATH_LIGHT_LAG);
        heroBgImage.setAlpha(heroBaseAlpha - HERO_BREATH_ALPHA_DIP * lightExpand);

        if (heroGlow != null) {
            // 光晕与缩放反相：背景膨胀到最大时光晕最亮且收拢（=1.0，光被聚焦），
            // 回缩时光晕随之淡出并外扩（光弥散）；静止时完全不透明度为 0
            heroGlow.setAlpha(HERO_GLOW_MAX_ALPHA * lightExpand);
            final float glowScale = 1f + HERO_GLOW_SCALE_SPREAD * (1f - lightExpand);
            heroGlow.setScaleX(glowScale);
            heroGlow.setScaleY(glowScale);
        }
    }

    /** 停止呼吸：从当前倍率用与呼吸同构的方式平滑落回原尺寸，避免硬跳 */
    private void startBreathResetAnimator() {
        if (heroBreathAnimator != null) {
            heroBreathAnimator.cancel();
        }
        ValueAnimator animator = ValueAnimator.ofFloat(heroBgImage.getScaleX(), 1f);
        animator.setDuration(HERO_BREATH_RESET_MS);
        animator.setInterpolator(new AccelerateDecelerateInterpolator());
        animator.addUpdateListener(animation -> {
            final float scale = (float) animation.getAnimatedValue();
            heroBgImage.setScaleX(scale);
            heroBgImage.setScaleY(scale);

            final float expand = Math.max(0f, Math.min(1f,
                    (scale - 1f) / (HERO_BREATH_MAX_SCALE - 1f)));
            heroBgImage.setAlpha(heroBaseAlpha - HERO_BREATH_ALPHA_DIP * expand);

            if (heroGlow != null) {
                heroGlow.setAlpha(HERO_GLOW_MAX_ALPHA * expand);
                final float glowScale = 1f + HERO_GLOW_SCALE_SPREAD * (1f - expand);
                heroGlow.setScaleX(glowScale);
                heroGlow.setScaleY(glowScale);
            }
        });
        heroBreathAnimator = animator;
        animator.start();
    }

    /**
     * 翻页离开「电台信息」页时停掉呼吸（背景已离屏，继续跑无意义）：硬停动画并复位
     * 尺寸，避免滑回时从中间倍率接着跳。
     */
    private void suspendHeroFlowForPaging() {
        if (heroBgImage == null) {
            return;
        }
        heroBreathing = false;
        if (heroBreathAnimator != null) {
            heroBreathAnimator.cancel();
            heroBreathAnimator = null;
        }
        heroBgImage.setScaleX(1f);
        heroBgImage.setScaleY(1f);
        heroBgImage.setAlpha(heroBaseAlpha);
        if (heroGlow != null) {
            heroGlow.setAlpha(0f);
            heroGlow.setScaleX(1f + HERO_GLOW_SCALE_SPREAD);
            heroGlow.setScaleY(1f + HERO_GLOW_SCALE_SPREAD);
        }
    }

    /** 滑回「电台信息」页：按当前播放状态恢复背景呼吸（未播放则保持静止背景）。 */
    private void resumeHeroFlowAfterPaging() {
        updateHeroFlow(PlayerServiceUtil.isPlaying());
    }

    /**
     * Hero 电台图标形状跟随设置 →「外观 → 圆形图标」：开启时裁成圆形，关闭时保持方形。
     * 用 {@link ShapeableImageView} 的形状遮罩实现，各系统版本表现一致（Outline 裁剪仅 API 21+）。
     */
    private void applyHeroIconShape() {
        if (!(imageViewArt instanceof ShapeableImageView)) {
            return;
        }
        final ShapeableImageView art = (ShapeableImageView) imageViewArt;
        final ShapeAppearanceModel model = Utils.useCircularIcons(requireContext())
                ? new ShapeAppearanceModel.Builder()
                        .setAllCorners(new RoundedCornerTreatment())
                        .setAllCornerSizes(new RelativeCornerSize(0.5f))
                        .build()
                : new ShapeAppearanceModel();
        art.setShapeAppearanceModel(model);
    }

    /**
     * 文字护盾层（可读性根治）：中央（55% 高度处，即信息组中心）最暗的椭圆径向
     * 软渐变、向外羽化至全透明——无论背景图标如何呼吸缩放，中段信息组的背景亮度恒定。
     */
    private void applyHeroShield() {
        if (heroBlobShield == null) {
            return;
        }
        GradientDrawable shield = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x4D000000, 0x1A000000, 0x00000000});
        shield.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        shield.setGradientCenter(0.5f, 0.55f);
        // 护盾与 Hero 背景同尺寸（都是整页铺满），故直接取其自身尺寸即可
        final int w = heroBlobShield.getWidth();
        final int h = heroBlobShield.getHeight();
        shield.setGradientRadius(w > 0 && h > 0 ? Math.max(w, h) * 0.52f : 1f);
        heroBlobShield.setImageDrawable(shield);
    }

    /**
     * 「反向呼吸」光晕层：中心亮、向外羽化至全透明的径向软渐变，常驻不可见
     * （不透明度由呼吸动画驱动）。渐变中心对齐 Hero 高度 30% 处（即方形图标卡附近），
     * 半径取视口长边的 0.34 倍——收得较紧，光晕集中在图标卡周围，膨胀时形成
     * 「光被收拢聚焦」的观感，不去抢中段信息组的注意力。
     */
    private void applyHeroGlow() {
        if (heroGlow == null) {
            return;
        }
        GradientDrawable glow = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFFFFFFF, 0x66FFFFFF, 0x00000000});
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientCenter(0.5f, 0.30f);
        // 与护盾同尺寸（都是整页铺满），直接取自身尺寸即可
        final int w = heroGlow.getWidth();
        final int h = heroGlow.getHeight();
        glow.setGradientRadius(w > 0 && h > 0 ? Math.max(w, h) * 0.34f : 1f);
        heroGlow.setImageDrawable(glow);
        heroGlow.setScaleX(1f + HERO_GLOW_SCALE_SPREAD);
        heroGlow.setScaleY(1f + HERO_GLOW_SCALE_SPREAD);
        heroGlow.setAlpha(0f);
    }

    /** Hero 背景虚化的三个旋钮：低分辨率位图的采样宽度、盒式模糊半径与模糊次数。
     *  整体虚化 ≈（半径 + 1）× 放大倍率，放大倍率 = Hero 高度 / 采样宽度，
     *  故采样宽度是主要旋钮：64px 位图放大 34×、85px 放大 26× 时都仍是一片糊
     *  （两档都被反馈「太模糊」），提到 128px 后放大倍率降到约 17×，
     *  盒式模糊再由 3 次减为 2 次，整体虚化约为最初的 4 成。 */
    private static final int HERO_BLUR_WIDTH = 128;
    /** 盒式模糊半径（作用于上面的低分辨率位图），水平、垂直各 {@link #HERO_BLUR_PASSES} 次。
     *  由 4 提到 6：整体虚化约为原来的 1.4 倍（约等于模糊度 50% → 75%），
     *  采样宽度不变，故背景的色彩层次与明暗保留不变，仅更柔和。 */
    private static final int HERO_BLUR_RADIUS = 6;
    /** 盒式模糊次数：3 次近似高斯更柔和，2 次更透亮（配合更大的采样宽度） */
    private static final int HERO_BLUR_PASSES = 2;

    /**
     * Hero 背景模糊：先把源图缩到 {@link #HERO_BLUR_WIDTH} px 宽，再做
     * {@link #HERO_BLUR_PASSES} 次盒式模糊（近似高斯）。输入极小，UI 线程开销可忽略；
     * 盒式模糊用滑动窗口求和，无需额外依赖。
     */
    @Nullable
    private static Bitmap blurHeroBitmap(@Nullable Bitmap source) {
        if (source == null || source.isRecycled() || source.getWidth() <= 0 || source.getHeight() <= 0) {
            return null;
        }
        final int targetWidth = HERO_BLUR_WIDTH;
        int targetHeight = Math.max(1, Math.round(source.getHeight() * (targetWidth / (float) source.getWidth())));
        Bitmap small;
        try {
            small = Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true);
        } catch (IllegalArgumentException e) {
            return null;
        }

        int w = small.getWidth(), h = small.getHeight();
        int[] pixels = new int[w * h];
        small.getPixels(pixels, 0, w, 0, 0, w, h);
        int[] temp = new int[pixels.length];
        for (int pass = 0; pass < HERO_BLUR_PASSES; pass++) {
            boxBlurHorizontal(pixels, temp, w, h, HERO_BLUR_RADIUS);
            boxBlurVertical(temp, pixels, w, h, HERO_BLUR_RADIUS);
        }
        small.setPixels(pixels, 0, w, 0, 0, w, h);
        return small;
    }

    private static void boxBlurHorizontal(int[] src, int[] dst, int w, int h, int radius) {
        final int div = radius * 2 + 1;
        for (int y = 0; y < h; y++) {
            final int rowStart = y * w;
            int sr = 0, sg = 0, sb = 0, sa = 0;
            for (int i = -radius; i <= radius; i++) {
                int c = src[rowStart + Math.min(w - 1, Math.max(0, i))];
                sa += (c >>> 24);
                sr += (c >> 16) & 0xFF;
                sg += (c >> 8) & 0xFF;
                sb += c & 0xFF;
            }
            for (int x = 0; x < w; x++) {
                dst[rowStart + x] = ((sa / div) << 24)
                        | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int out = src[rowStart + Math.min(w - 1, Math.max(0, x - radius))];
                int in = src[rowStart + Math.min(w - 1, Math.max(0, x + radius + 1))];
                sa += (in >>> 24) - (out >>> 24);
                sr += ((in >> 16) & 0xFF) - ((out >> 16) & 0xFF);
                sg += ((in >> 8) & 0xFF) - ((out >> 8) & 0xFF);
                sb += (in & 0xFF) - (out & 0xFF);
            }
        }
    }

    private static void boxBlurVertical(int[] src, int[] dst, int w, int h, int radius) {
        final int div = radius * 2 + 1;
        for (int x = 0; x < w; x++) {
            int sr = 0, sg = 0, sb = 0, sa = 0;
            for (int i = -radius; i <= radius; i++) {
                int c = src[Math.min(h - 1, Math.max(0, i)) * w + x];
                sa += (c >>> 24);
                sr += (c >> 16) & 0xFF;
                sg += (c >> 8) & 0xFF;
                sb += c & 0xFF;
            }
            for (int y = 0; y < h; y++) {
                dst[y * w + x] = ((sa / div) << 24)
                        | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int out = src[Math.min(h - 1, Math.max(0, y - radius)) * w + x];
                int in = src[Math.min(h - 1, Math.max(0, y + radius + 1)) * w + x];
                sa += (in >>> 24) - (out >>> 24);
                sr += ((in >> 16) & 0xFF) - ((out >> 16) & 0xFF);
                sg += ((in >> 8) & 0xFF) - ((out >> 8) & 0xFF);
                sb += (in & 0xFF) - (out & 0xFF);
            }
        }
    }

    /**
     * 信息页主题派生样式（v4.1，全部从预设属性取值、随配色方案联动）：
     * 缓冲/流量状态胶囊 = 半透明白底纯胶囊（与元数据胶囊 TagsView 样式统一）；
     * 录音状态块 = 圆角半透明深底 + 强调色 28% 细描边（浮层样式）。
     */
    private void applyInfoPageThemeStyles() {
        final Context context = requireContext();
        final int accentBright = Utils.getThemeColor(context, R.attr.presetAccentBrightColor);

        // 缓冲 / 流量状态胶囊：半透明白底、无描边（与元数据胶囊样式完全统一）
        if (statBufferChip != null && statTrafficChip != null) {
            statBufferChip.setBackground(makeStatChipBackground());
            statTrafficChip.setBackground(makeStatChipBackground());
            statListenChip.setBackground(makeStatChipBackground());
        }

        // 录音状态块浮层底：圆角半透明深底 + 强调色 28% 细描边（主题无关的深色覆盖层）
        if (blockRecording != null) {
            GradientDrawable recBackground = new GradientDrawable();
            recBackground.setCornerRadius(dp(10));
            recBackground.setColor(ContextCompat.getColor(context, R.color.player_hero_rec_bg));
            recBackground.setStroke(dp(1), ColorUtils.setAlphaComponent(accentBright, 72));
            blockRecording.setBackground(recBackground);
        }
    }

    /** 状态胶囊底形：全圆角 + 半透明白底（与元数据胶囊 TagsView 样式统一，无描边） */
    private GradientDrawable makeStatChipBackground() {
        GradientDrawable chip = new GradientDrawable();
        chip.setCornerRadius(dp(99));
        chip.setColor(ContextCompat.getColor(requireContext(), R.color.player_hero_chip_bg));
        return chip;
    }

    /** 地区胶囊文案：国家显示名（· 州/省），数据缺失时回退原始码。 */
    private String buildRegionChip(@NonNull DataRadioStation station) {
        String country = "";
        if (!TextUtils.isEmpty(station.CountryCode)) {
            try {
                // Builder.setRegion 替代已过时的 new Locale("", region) 构造，无效码由已有 try-catch 兜底
                country = new Locale.Builder().setRegion(station.CountryCode).build().getDisplayCountry();
            } catch (Exception e) {
                country = station.CountryCode;
            }
            if (TextUtils.isEmpty(country)) {
                country = station.CountryCode;
            }
        }
        String state = station.State == null ? "" : station.State.trim();
        if (!TextUtils.isEmpty(state) && !state.equalsIgnoreCase(country)) {
            return TextUtils.isEmpty(country) ? state : country + " · " + state;
        }
        return country;
    }

    private void updateAlbumArt() {
        DataRadioStation station = PlayerServiceUtil.getCurrentStation();
        if (station == null) {
            // 未播放时回退到最后播放的电台（UI 审查 P0-2）：同屏标题、顶栏图标、曲目历史
            // 均取 getCurrentOrLastStation()，封面独用 getCurrentStation() 会在未播放时整页空白
            station = Utils.getCurrentOrLastStation(requireContext());
            if (station == null) {
                return;
            }
        }

        final StreamLiveInfo liveInfo = PlayerServiceUtil.getMetadataLive();

        if (lastLiveInfoForTrackMetadata != null &&
                TextUtils.equals(lastLiveInfoForTrackMetadata.getArtist(), liveInfo.getArtist()) &&
                TextUtils.equals(lastLiveInfoForTrackMetadata.getTrack(), liveInfo.getTrack()) &&
                !TrackMetadataCallback.FailureType.RECOVERABLE.equals(trackMetadataLastFailureType)) {
            return;
        }

        final RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(radioDroidApp);
        String LastFMApiKey = sharedPref.getString("last_fm_api_key", "");

        if (TextUtils.isEmpty(liveInfo.getArtist()) || TextUtils.isEmpty(liveInfo.getTrack()) ||
                LastFMApiKey.isEmpty()) {
            if (station.hasIcon()) {
                heroArtMode = HeroArtMode.LOGO;
                loadStationIconWithFallback(imageViewArt, station.IconUrl, station.HomePageUrl, station.StationUuid, station.Name, PLAYER_ART_ICON_SIZE_DP);
            } else if (!TextUtils.isEmpty(station.HomePageUrl)) {
                heroArtMode = HeroArtMode.LOGO;
                loadStationIconWithFallback(imageViewArt, null, station.HomePageUrl, station.StationUuid, station.Name, PLAYER_ART_ICON_SIZE_DP);
            } else {
                // 同步 tag，避免图标缓存写入后按旧电台刷新到错误的图片
                heroArtMode = HeroArtMode.GRADIENT;
                imageViewArt.setTag(R.id.tag_station_uuid, station.StationUuid);
                imageViewArt.setImageDrawable(StationPlaceholderUtils.createPlaceholderDrawable(getContext(), station.Name, station.StationUuid));
            }
            return;
        }

        trackMetadataLastFailureType = null;
        lastLiveInfoForTrackMetadata = liveInfo;

        if (trackMetadataCallback != null) {
            trackMetadataCallback.cancel();
        }

        TrackMetadataSearcher trackMetadataSearcher = radioDroidApp.getTrackMetadataSearcher();

        final WeakReference<FragmentPlayerFull> fragmentWeakReference = new WeakReference<>(this);
        trackHistoryRepository.getLastInsertedHistoryItem((trackHistoryEntry, dao) -> {
            if (trackHistoryEntry == null) {
                Log.e(TAG, "trackHistoryEntry is null in updateAlbumArt which should not happen.");
                return;
            }

            if (!TextUtils.isEmpty(trackHistoryEntry.artUrl)) {
                return;
            }

            FragmentPlayerFull fragment = fragmentWeakReference.get();
            if (fragment != null) {
                // 不能直接 requireActivity()：异步回调返回时 Fragment 可能已 detach，
                // 会抛 IllegalStateException 导致崩溃
                final androidx.fragment.app.FragmentActivity activity = fragment.getActivity();
                if (activity == null) {
                    return;
                }
                activity.runOnUiThread(() -> {
                    if (fragment.isAdded() && fragment.isResumed()) {
                        fragment.trackMetadataCallback = new PlayerTrackMetadataCallback(fragmentWeakReference, trackHistoryEntry);
                        trackMetadataSearcher.fetchTrackMetadata(LastFMApiKey, liveInfo.getArtist(), liveInfo.getTrack(), fragment.trackMetadataCallback);
                    }
                });
            }
        });
    }

    private void updateFavouriteButton() {
        DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());

        if (station != null && favouriteManager.has(station.StationUuid)) {
            // 已收藏：金黄色实心星（与列表中的收藏星标同色），
            // 白色实心星在深色 Hero 上容易被误认为「未收藏」
            btnFavourite.setImageResource(R.drawable.ic_star_24dp);
            ImageViewCompat.setImageTintList(btnFavourite, ColorStateList.valueOf(
                    ContextCompat.getColor(requireContext(), R.color.favorite_star_gold)));
            btnFavourite.setContentDescription(requireContext().getApplicationContext().getString(R.string.detail_unstar));
        } else {
            btnFavourite.setImageResource(R.drawable.ic_star_border_24dp);
            ImageViewCompat.setImageTintList(btnFavourite,
                    ColorStateList.valueOf(android.graphics.Color.WHITE));
            btnFavourite.setContentDescription(requireContext().getApplicationContext().getString(R.string.detail_star));
        }
    }

    /**
     * 显示投票撤销条：紧贴投票按钮下方，避免用户点完左上角按钮后还要去屏幕底部找提示。
     * 与撤销窗口同时结束，10 秒后自动收起。
     */
    private void showVoteUndoBar(DataRadioStation station) {
        if (voteUndoBar == null || textVoteUndoHint == null) {
            return;
        }
        voteUndoBarStationUuid = station.StationUuid;
        textVoteUndoHint.setText(getString(R.string.vote_snackbar_voted,
                station.Name == null ? "" : station.Name));
        voteUndoBar.setVisibility(View.VISIBLE);
        voteUndoBar.removeCallbacks(hideVoteUndoBarTask);
        voteUndoBar.postDelayed(hideVoteUndoBarTask, VoteReporter.UNDO_WINDOW_MS);
    }

    private void hideVoteUndoBar() {
        if (voteUndoBar == null) {
            return;
        }
        voteUndoBar.removeCallbacks(hideVoteUndoBarTask);
        voteUndoBar.setVisibility(View.GONE);
        voteUndoBarStationUuid = null;
    }

    /**
     * 社区投票按钮状态：已投票为红色实心心形，未投票为白色空心心形。
     * 每次播放/换台后按当前电台重新计算，避免残留上一台的投票状态。
     */
    private void updateVoteButton() {
        if (btnVote == null) {
            return;
        }
        DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());
        boolean voted = station != null && VoteReporter.isActive(requireContext(), station.StationUuid);

        if (voted) {
            btnVote.setImageResource(R.drawable.ic_heart_24dp);
            ImageViewCompat.setImageTintList(btnVote, ColorStateList.valueOf(
                    ContextCompat.getColor(requireContext(), R.color.vote_heart_red)));
            btnVote.setContentDescription(requireContext().getApplicationContext().getString(R.string.action_voted));
        } else {
            btnVote.setImageResource(R.drawable.ic_heart_border_24dp);
            ImageViewCompat.setImageTintList(btnVote,
                    ColorStateList.valueOf(android.graphics.Color.WHITE));
            btnVote.setContentDescription(requireContext().getApplicationContext().getString(R.string.action_vote));
        }
    }

    private static class PlayerTrackMetadataCallback implements TrackMetadataCallback {
        private boolean canceled = false;
        private WeakReference<FragmentPlayerFull> fragmentWeakReference;
        private TrackHistoryEntry trackHistoryEntry;

        private PlayerTrackMetadataCallback(@NonNull WeakReference<FragmentPlayerFull> fragmentWeakReference, TrackHistoryEntry trackHistoryEntry) {
            this.fragmentWeakReference = fragmentWeakReference;
            this.trackHistoryEntry = trackHistoryEntry;
        }

        public void cancel() {
            canceled = true;
        }

        @Override
        public void onFailure(@NonNull FailureType failureType) {
            FragmentPlayerFull fragment = fragmentWeakReference.get();
            if (fragment != null) {
                final androidx.fragment.app.FragmentActivity activity = fragment.getActivity();
                if (activity == null) {
                    return;
                }
                activity.runOnUiThread(() -> {
                    if (canceled || !fragment.isAdded()) {
                        return;
                    }

                    fragment.trackMetadataLastFailureType = failureType;

                    DataRadioStation station = Utils.getCurrentOrLastStation(fragment.requireContext());

                    if (station != null && station.hasIcon()) {
                        fragment.heroArtMode = HeroArtMode.LOGO;
                        fragment.loadStationIconWithFallback(fragment.imageViewArt, station.IconUrl, station.HomePageUrl, station.StationUuid, station.Name, PLAYER_ART_ICON_SIZE_DP);
                    } else if (station != null && !TextUtils.isEmpty(station.HomePageUrl)) {
                        fragment.heroArtMode = HeroArtMode.LOGO;
                        fragment.loadStationIconWithFallback(fragment.imageViewArt, null, station.HomePageUrl, station.StationUuid, station.Name, PLAYER_ART_ICON_SIZE_DP);
                    } else if (station != null) {
                        fragment.heroArtMode = HeroArtMode.GRADIENT;
                        fragment.imageViewArt.setTag(R.id.tag_station_uuid, station.StationUuid);
                        fragment.imageViewArt.setImageDrawable(StationPlaceholderUtils.createPlaceholderDrawable(fragment.getContext(), station.Name, station.StationUuid));
                    } else {
                        // 应用图标不属于电台视觉素材：Hero 背景仍用主题渐变兜底
                        fragment.heroArtMode = HeroArtMode.GRADIENT;
                        fragment.imageViewArt.setTag(R.id.tag_station_uuid, null);
                        fragment.imageViewArt.setImageResource(R.drawable.ic_launcher);
                    }

                    fragment.trackMetadataCallback = null;
                });
            }
        }

        @Override
        public void onSuccess(@NonNull final TrackMetadata trackMetadata) {
            FragmentPlayerFull fragment = fragmentWeakReference.get();
            if (fragment != null) {
                final androidx.fragment.app.FragmentActivity activity = fragment.getActivity();
                if (activity == null) {
                    return;
                }
                activity.runOnUiThread(() -> {
                    if (canceled || !fragment.isAdded()) {
                        return;
                    }

                    final List<TrackMetadata.AlbumArt> albumArts = trackMetadata.getAlbumArts();
                    if (!albumArts.isEmpty()) {
                        final String albumArtUrl = albumArts.get(0).url;

                        if (!TextUtils.isEmpty(albumArtUrl)) {
                            // 专辑封面与电台图标无关：清除 tag，避免电台图标缓存写入后覆盖专辑封面
                            fragment.imageViewArt.setTag(R.id.tag_station_uuid, null);
                            fragment.heroArtMode = HeroArtMode.LOGO;
                            Picasso.get()
                                    .load(albumArtUrl)
                                    .into(fragment.imageViewArt);

                            if (!albumArtUrl.equals(trackHistoryEntry.stationIconUrl)) {
                                fragment.trackHistoryRepository.setTrackArtUrl(trackHistoryEntry.uid, albumArtUrl);
                            }

                            fragment.trackMetadataCallback = null;

                            return;
                        }
                    }

                    onFailure(FailureType.UNRECOVERABLE);
                });
            }
        }
    }

    /**
     * 录音 / 曲目历史空态（UI 美化）：适配器无条目时显示居中空态，否则隐藏。
     * 只切换空态自身可见性，不改动列表可见性与数据。
     */
    private void updateEmptyState(View emptyView, RecyclerView list) {
        if (emptyView == null || list == null || list.getAdapter() == null) {
            return;
        }
        emptyView.setVisibility(list.getAdapter().getItemCount() == 0 ? View.VISIBLE : View.GONE);
    }

    private class HistoryAndRecordsPagerAdapter extends PagerAdapter {
        private ViewGroup layoutStationInfo;
        private ViewGroup layoutCurrentStationHistory;
        private ViewGroup layoutSongHistory;
        private ViewGroup layoutRecordings;

        /** 各真实页最近一次 instantiate 的虚拟 position（destroy 时效守卫，见 destroyItem） */
        private final int[] lastInstantiatedAt = new int[PAGER_REAL_COUNT];

        ViewGroup layoutCurrentPlaying;

        RecyclerView recyclerViewCurrentStationHistory;
        RecyclerView recyclerViewSongHistory;
        RecyclerView recyclerViewRecordings;

        View emptySongHistory;
        View emptyRecordings;

        ImageView imageViewCurrentPlayingIcon;
        TextView textViewCurrentTrack;
        TextView textViewCurrentArtist;

        HistoryAndRecordsPagerAdapter(@NonNull Context context, @NonNull ViewGroup parent, @NonNull ViewGroup stationInfoPage) {
            LayoutInflater inflater = LayoutInflater.from(context);

            // 第 0 页「电台信息」（大尺寸图标卡 + 可滚动信息区 + 播放状态块）由 Fragment 预先
            // inflate 后传入，使 Fragment 可直接持有其内部控件引用；其余三页在此 inflate
            layoutStationInfo = stationInfoPage;
            layoutCurrentStationHistory = (ViewGroup) inflater.inflate(R.layout.page_player_current_history, parent, false);
            layoutSongHistory = (ViewGroup) inflater.inflate(R.layout.page_player_history, parent, false);
            layoutRecordings = (ViewGroup) inflater.inflate(R.layout.page_player_recordings, parent, false);

            recyclerViewCurrentStationHistory = layoutCurrentStationHistory.findViewById(R.id.recyclerViewCurrentStationHistory);
            recyclerViewSongHistory = layoutSongHistory.findViewById(R.id.recyclerViewSongHistory);
            recyclerViewRecordings = layoutRecordings.findViewById(R.id.recyclerViewRecordings);

            emptySongHistory = layoutSongHistory.findViewById(R.id.emptySongHistory);
            emptyRecordings = layoutRecordings.findViewById(R.id.emptyRecordings);

            layoutCurrentPlaying = layoutCurrentStationHistory.findViewById(R.id.layoutCurrentPlaying);
            imageViewCurrentPlayingIcon = layoutCurrentStationHistory.findViewById(R.id.imageViewCurrentPlayingIcon);
            textViewCurrentTrack = layoutCurrentStationHistory.findViewById(R.id.textViewCurrentTrack);
            textViewCurrentArtist = layoutCurrentStationHistory.findViewById(R.id.textViewCurrentArtist);
        }

        @NonNull
        @Override
        public Object instantiateItem(@NonNull ViewGroup collection, int position) {
            // 无限循环：虚拟 position 对真实页数取模；四个页面均为单实例 view 复用，
            // 先从容器摘除已在挂载中的副本页（ViewPager 先 instantiate 新页后 destroy
            // 旧页，同实例直接重复 add 会抛「already has a parent」）
            final View page;
            switch (position % PAGER_REAL_COUNT) {
                case 0:
                    page = layoutStationInfo;
                    break;
                case 1:
                    page = layoutCurrentStationHistory;
                    break;
                case 2:
                    page = layoutSongHistory;
                    break;
                default:
                    page = layoutRecordings;
                    break;
            }
            if (page.getParent() == collection) {
                collection.removeView(page);
            }
            collection.addView(page);
            lastInstantiatedAt[position % PAGER_REAL_COUNT] = position;
            return page;
        }

        @Override
        public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object view) {
            // 时效守卫：同一真实页的 view 单实例复用，若该页已被更近一次 instantiate
            // 挂到新副本 position（回跳归一化时可能发生），旧副本的 destroy 不能把
            // view 从新副本位置摘走——否则新页当场空白
            if (lastInstantiatedAt[position % PAGER_REAL_COUNT] != position) {
                return;
            }
            container.removeView((View) view);
        }

        @Override
        public int getCount() {
            return PAGER_REAL_COUNT * PAGER_COPIES;
        }

        @Override
        public boolean isViewFromObject(@NonNull View view, @NonNull Object object) {
            return view == object;
        }
    }

    private Drawable getBufferClockIcon() {
        if (cachedBufferClockIcon == null) {
            cachedBufferClockIcon = new IconicsDrawable(statBufferChip.getContext(), GoogleMaterial.Icon.gmd_access_time)
                    .size(IconicsSize.dp(12))
                    .color(IconicsColor.colorInt(0xD9FFFFFF));
        }
        return cachedBufferClockIcon;
    }

    /**
     * 缓冲胶囊行首图标固定为时钟（网络状况已合并到顶栏的连接图标），
     * 恢复加入指示灯之前的原样式。
     */
    private void updateBufferChipIcon() {
        if (statBufferChip == null) {
            return;
        }
        statBufferChip.setCompoundDrawablesRelativeWithIntrinsicBounds(
                getBufferClockIcon(), null, null, null);
    }

    private static class TimedUpdateTask extends RefreshHandler.ObjectBoundRunnable<FragmentPlayerFull> {
        TimedUpdateTask(FragmentPlayerFull fragmentPlayerFull) {
            super(fragmentPlayerFull);
        }

        @Override
        protected void run(FragmentPlayerFull fragmentPlayerFull) {
            // v4.1 状态胶囊：缓冲 / 流量两枚挨在一起居中，文案 =「标签 + 数值」
            if (PlayerServiceUtil.isPlaying()) {
                fragmentPlayerFull.statBufferChip.setText(
                        fragmentPlayerFull.getString(R.string.player_stat_buffer) + " "
                                + DateUtils.formatElapsedTime(PlayerServiceUtil.getBufferedSeconds()));

                fragmentPlayerFull.statTrafficChip.setText(
                        fragmentPlayerFull.getString(R.string.player_stat_data) + " "
                                + Utils.getReadableBytes(PlayerServiceUtil.getTransferredBytes()));

                fragmentPlayerFull.updateRunningRecording();
            }

            // 累计收听胶囊：播放中每秒实时走动（持久累计 + 会话未落盘部分）；
            // 停止/暂停后由 fullUpdate 恢复为纯持久累计值。
            // 电台引用回退到"当前或最后播放"，服务未运行时胶囊仍随当前查看的电台显示
            DataRadioStation listenChipStation = PlayerServiceUtil.getCurrentStation();
            if (listenChipStation == null) {
                listenChipStation = Utils.getCurrentOrLastStation(fragmentPlayerFull.requireContext());
            }
            fragmentPlayerFull.updateListenChip(listenChipStation);
            // 睡眠定时胶囊：每秒同步服务端剩余时间
            fragmentPlayerFull.updateSleepTimerChip();
            // 顶栏连接图标随当前网络/缓冲状况每秒刷新（颜色 + 实心格数 + 呼吸）
            fragmentPlayerFull.updateConnectionTypeIcon();
        }
    }

    private void loadStationIconWithFallback(final ImageView target, final String iconUrl, final String homePageUrl) {
        loadStationIconWithFallback(target, iconUrl, homePageUrl, null, null);
    }

    private void loadStationIconWithFallback(final ImageView target, final String iconUrl, final String homePageUrl, final String stationUuid) {
        loadStationIconWithFallback(target, iconUrl, homePageUrl, stationUuid, null);
    }

    private void loadStationIconWithFallback(final ImageView target, final String iconUrl, final String homePageUrl, final String stationUuid, final String stationName) {
        loadStationIconWithFallback(target, iconUrl, homePageUrl, stationUuid, stationName, 70);
    }

    private void loadStationIconWithFallback(final ImageView target, final String iconUrl, final String homePageUrl, final String stationUuid, final String stationName, final int targetSizeDp) {
        PlayerServiceUtil.getStationIcon(target, iconUrl, homePageUrl, stationUuid, stationName, targetSizeDp);
    }

    /**
     * 单行四段分段控件（UI 审查 P1-2 及后续调整）：合并原先两行 PagerTabStrip，
     * 「电台信息 | 本台曲目 | 曲目历史 | 录音列表」四页全部承载于单个内容 pager
     * （「电台信息」页合并了原专辑封面与信息两页内容），点击分段翻页、横滑翻页
     * 同步分段高亮，双向联动；四页支持**无限循环拖动**（副本取模 + 边缘归一化：
     * 「电台信息」继续右滑到「录音列表」、「录音列表」继续左滑到「电台信息」）；
     * 录音状态块仅随「电台信息 / 录音列表」显示。
     * 胶囊背景用当前主题强调色（配色方案联动），胶囊文字
     * 按 WCAG 亮度自动取黑/白（与项目既有「色块取字色」规则一致）；未选中段用次要文字色。
     */
    private void setupSegmentTabs(@NonNull View view) {
        segmentTabs = view.findViewById(R.id.segmentTabs);

        final int accent = Utils.getThemeColor(requireContext(), R.attr.presetAccentColor);
        final int onAccent = contrastColorFor(accent);
        final int secondary = Utils.getThemeColor(requireContext(), R.attr.colorTextSecondary);

        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(dp(12));
        pill.setColor(accent);

        String[] titles = new String[]{
                getResources().getString(R.string.tab_player_station_info),
                getResources().getString(R.string.tab_player_current_history),
                getResources().getString(R.string.tab_player_history),
                getResources().getString(R.string.tab_player_recordings)};

        for (int i = 0; i < titles.length; i++) {
            TextView label = new TextView(requireContext());
            label.setText(titles[i]);
            label.setGravity(android.view.Gravity.CENTER);
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
            // 四段均分后每段较窄，4 字标题禁止换行（换行会把胶囊撑成两行高）
            label.setMaxLines(1);
            label.setPadding(dp(2), dp(8), dp(2), dp(8));
            label.setBackground(i == 0 ? pill : null);
            label.setTextColor(i == 0 ? onAccent : secondary);
            segmentTabs.addTab(segmentTabs.newTab().setCustomView(label));
        }

        segmentTabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(@NonNull TabLayout.Tab tab) {
                updateSegmentStyles(tab.getPosition());
                // 用户点击分段 → 翻页（同位置时 setCurrentItem 为无操作）；post 到
                // 下一拍执行，避免 onPageSelected → selectTab 触发本回调时在 populate
                // 过程中重入 setCurrentItem；程序化同步（suppressTabJump）不翻页
                if (!suppressTabJump) {
                    final int target = PAGER_CENTER_BASE + tab.getPosition();
                    pagerContent.post(() -> pagerContent.setCurrentItem(target, false));
                }
            }

            @Override
            public void onTabUnselected(@NonNull TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(@NonNull TabLayout.Tab tab) {
            }
        });

        // 内容 pager 横滑翻页 → 同步分段高亮与录音状态块显隐
        // （selectTab 已选中时为静默操作，onTabSelected 不再触发，不会形成循环）
        pagerContent.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override
            public void onPageSelected(int position) {
                final int real = position % PAGER_REAL_COUNT;
                // Hero 背景呼吸只属「电台信息」页：离开即停（背景已离屏），
                // 滑回按播放状态恢复
                if (real == 0) {
                    resumeHeroFlowAfterPaging();
                } else {
                    suspendHeroFlowForPaging();
                }
                // 静默同步分段高亮（程序化选择，不触发 onTabSelected 的翻页路径）
                suppressTabJump = true;
                try {
                    TabLayout.Tab tab = segmentTabs.getTabAt(real);
                    if (tab != null && segmentTabs.getSelectedTabPosition() != real) {
                        segmentTabs.selectTab(tab);
                    }
                } finally {
                    suppressTabJump = false;
                }
                updateRecordingRowVisibility();
                // 无限循环：拖进边缘副本区（首尾各 1 份之外）→ 无动画跳回中心副本区
                // 的同一真实页。观感上即「电台信息」继续右滑出「录音列表」、
                // 「录音列表」继续左滑出「电台信息」，画面不变、无回卷闪烁。
                // post 到下一拍执行：onPageSelected 在 populate 内触发，此处同步
                // setCurrentItem 会重入 populate 导致单实例页 view 摘挂错乱（白页）
                pagerContent.post(() -> {
                    final int cur = pagerContent.getCurrentItem();
                    if (cur < PAGER_REAL_COUNT
                            || cur >= PAGER_REAL_COUNT * (PAGER_COPIES - 1)) {
                        pagerContent.setCurrentItem(
                                PAGER_CENTER_BASE + (cur % PAGER_REAL_COUNT), false);
                    }
                });
            }
        });

        // 初始态：选中第一段「电台信息」（同位置 setCurrentItem 无回调，需手动同步录音状态块）
        TabLayout.Tab first = segmentTabs.getTabAt(0);
        if (first != null) {
            segmentTabs.selectTab(first);
        }
        updateRecordingRowVisibility();
    }

    /**
     * 按剩余可视空间设置内容 pager 的高度：
     * 可视高度 − pager 顶部偏移 −（可见时的）录音状态块高度。录音状态块显隐等布局
     * 变化都会触发全局布局回调，本方法幂等收敛。
     */
    private void applyContentHeights() {
        if (scrollViewContent == null || pagerContent == null) {
            return;
        }
        final int visibleHeight = scrollViewContent.getHeight();
        if (visibleHeight == 0) {
            return;
        }
        // v4.1 录音状态块为浮层样式（自带水平/底部外边距），高度需连同下边距一起扣除
        int recordingExtra = 0;
        if (blockRecording.getVisibility() == View.VISIBLE) {
            ViewGroup.MarginLayoutParams recParams = (ViewGroup.MarginLayoutParams) blockRecording.getLayoutParams();
            recordingExtra = blockRecording.getHeight() + recParams.bottomMargin;
        }
        final int available = visibleHeight - pagerContent.getTop() - recordingExtra;
        final int newHeight = available > 0 ? available : visibleHeight;
        ViewGroup.LayoutParams layoutParams = pagerContent.getLayoutParams();
        if (newHeight != layoutParams.height) {
            layoutParams.height = newHeight;
            pagerContent.setLayoutParams(layoutParams);
        }
    }

    /** 重绘四个分段的外观：选中段为强调色胶囊 + 反色文字，未选中段透明底 + 次要文字色。 */
    private void updateSegmentStyles(int selectedPosition) {
        final int accent = Utils.getThemeColor(requireContext(), R.attr.presetAccentColor);
        final int onAccent = contrastColorFor(accent);
        final int secondary = Utils.getThemeColor(requireContext(), R.attr.colorTextSecondary);
        for (int i = 0; i < segmentTabs.getTabCount(); i++) {
            TabLayout.Tab tab = segmentTabs.getTabAt(i);
            if (tab == null || tab.getCustomView() == null) {
                continue;
            }
            TextView label = (TextView) tab.getCustomView();
            boolean selected = i == selectedPosition;
            if (selected) {
                GradientDrawable pill = new GradientDrawable();
                pill.setCornerRadius(dp(12));
                pill.setColor(accent);
                label.setBackground(pill);
                label.setTextColor(onAccent);
            } else {
                label.setBackground(null);
                label.setTextColor(secondary);
            }
        }
    }

    /** 按 WCAG 相对亮度取黑或白（亮度大于 0.179 用黑），与项目既有「色块取字色」规则一致 */
    private static int contrastColorFor(int color) {
        double luminance = 0.2126 * linearize(Color.red(color) / 255.0)
                + 0.7152 * linearize(Color.green(color) / 255.0)
                + 0.0722 * linearize(Color.blue(color) / 255.0);
        return luminance > 0.179 ? Color.BLACK : Color.WHITE;
    }

    private static double linearize(double channel) {
        return channel <= 0.03928 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
