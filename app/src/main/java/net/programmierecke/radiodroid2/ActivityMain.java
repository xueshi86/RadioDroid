package net.programmierecke.radiodroid2;


import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.text.TextUtils;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import androidx.appcompat.widget.Toolbar;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;


import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.navigation.NavigationView;
import androidx.appcompat.widget.SearchView;
import androidx.fragment.app.DialogFragment;

import com.bytehamster.lib.preferencesearch.SearchPreferenceResult;
import com.bytehamster.lib.preferencesearch.SearchPreferenceResultListener;
import com.google.android.material.tabs.TabLayout;
import com.mikepenz.iconics.Iconics;
import com.rustamg.filedialogs.FileDialog;
import com.rustamg.filedialogs.OpenFileDialog;
import com.rustamg.filedialogs.SaveFileDialog;

import net.programmierecke.radiodroid2.utils.DocumentPicker;
import net.programmierecke.radiodroid2.alarm.FragmentAlarm;
import net.programmierecke.radiodroid2.station.FragmentLocalStations;
import net.programmierecke.radiodroid2.station.FragmentMultiSearch;
import net.programmierecke.radiodroid2.FragmentStarred;
import net.programmierecke.radiodroid2.FragmentTabs;
import net.programmierecke.radiodroid2.cast.CastAwareActivity;
import net.programmierecke.radiodroid2.database.RadioDroidDatabase;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.interfaces.IFragmentSearchable;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.players.PlayStationTask;
import net.programmierecke.radiodroid2.players.mpd.MPDClient;
import net.programmierecke.radiodroid2.players.mpd.MPDServersRepository;
import net.programmierecke.radiodroid2.players.selector.PlayerType;
import net.programmierecke.radiodroid2.service.MediaSessionCallback;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationsFilter;
import net.programmierecke.radiodroid2.station.StationUuidAliases;
import net.programmierecke.radiodroid2.utils.BackgroundTask;
import net.programmierecke.radiodroid2.utils.StationFirstPlayablePicker;


import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.Charset;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;



import static net.programmierecke.radiodroid2.service.MediaSessionCallback.EXTRA_STATION_UUID;

public class ActivityMain extends AppCompatActivity implements SearchView.OnQueryTextListener,
        NavigationView.OnNavigationItemSelectedListener,
        BottomNavigationView.OnItemSelectedListener,
        FileDialog.OnFileSelectedListener,
        SearchPreferenceResultListener,
        CastAwareActivity {

    public static final String EXTRA_SEARCH_TAG = "search_tag";

    public static final int LAUNCH_EQUALIZER_REQUEST = 1;

    public final static int MAX_DYNAMIC_LAUNCHER_SHORTCUTS = 4;

    public static final int FRAGMENT_FROM_BACKSTACK = 777;

    public static final String ACTION_SHOW_LOADING = "net.programmierecke.radiodroid2.show_loading";
    public static final String ACTION_HIDE_LOADING = "net.programmierecke.radiodroid2.hide_loading";

    private static final String TAG = "RadioDroid";

    private final String TAG_SEARCH_URL = "json/stations/bytagexact";
    private final String SAVE_LAST_MENU_ITEM = "LAST_MENU_ITEM";

    public static final int PERM_REQ_STORAGE_FAV_SAVE = 1;
    public static final int PERM_REQ_STORAGE_FAV_LOAD = 2;

    // Request code for creating a PDF document.
    /**
     * SAF 文件选择（收藏导出/导入）：ActivityResult API 替代已过时的
     * ComponentActivity.startActivityForResult。
     */
    private final ActivityResultLauncher<Intent> saveFileLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK) {
                    handleSaveFileResult(result.getData());
                }
            });

    private final ActivityResultLauncher<Intent> loadFileLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK) {
                    handleLoadFileResult(result.getData());
                }
            });


    private SearchView mSearchView;

    private AppBarLayout appBarLayout;
    private TabLayout tabsView;

    DrawerLayout mDrawerLayout;
    NavigationView mNavigationView;
    BottomNavigationView mBottomNavigationView;
    FragmentManager mFragmentManager;

    private BottomSheetBehavior playerBottomSheet;

    private FragmentPlayerSmall smallPlayerFragment;
    private FragmentPlayerFull fullPlayerFragment;

    BroadcastReceiver broadcastReceiver;

    MenuItem menuItemSearch;
    MenuItem menuItemDelete;
    MenuItem menuItemSleepTimer;
    MenuItem menuItemSave;
    MenuItem menuItemLoad;
    MenuItem menuItemIconsView;
    MenuItem menuItemListView;
    MenuItem menuItemAddAlarm;
    MenuItem menuItemMpd;
    MenuItem menuItemRandomPlay;
    MenuItem menuItemSort;
    MenuItem menuItemCast;

    private SharedPreferences sharedPref;

    private int selectedMenuItem;

    private boolean instanceStateWasSaved;

    private Date lastExitTry;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Iconics.init(this);

        if (getIntent() != null && getIntent().getBooleanExtra("close_app", false)) {
            super.onCreate(savedInstanceState);
            finishAffinity();
            System.exit(0);
            return;
        }

        // 启动时静默刷新远程电台总数（轻量 stats 请求，供设置页"本地/远程电台数量"比对）。
        // 全部失败/离线/中途被杀均静默保留旧值；10 分钟节流防止 Activity 重建引发请求风暴
        new Thread(() -> {
            try {
                RadioStationRepository repository = RadioStationRepository.getInstance(getApplicationContext());
                if (!repository.isRemoteStationCountFresh()) {
                    repository.refreshRemoteStationCountQuietly(getApplicationContext());
                }
            } catch (Exception e) {
                Log.w("ActivityMain", "Remote station count refresh skipped: " + e.getMessage());
            }
        }, "StartupRemoteCountRefresh").start();

        super.onCreate(savedInstanceState);

        if (sharedPref == null) {
            PreferenceManager.setDefaultValues(this, R.xml.preferences, false);
            sharedPref = PreferenceManager.getDefaultSharedPreferences(this);
            // v1.17：「图标呼吸提示」默认改为关闭。旧版本首次启动时已把 true 写进默认值，
            // 这里一次性清掉该键，让新默认值对老用户同样生效（之后手动开启会正常保存）
            if (!sharedPref.getBoolean("network_indicator_pulse_default_off", false)) {
                sharedPref.edit()
                        .remove("network_indicator_pulse")
                        .putBoolean("network_indicator_pulse_default_off", true)
                        .apply();
            }
        }
        setTheme(Utils.getThemeResId(this));
        // 预设配色：在 setTheme 之后、setContentView 之前叠加，保证窗口底色/顶栏/播放条等一次到位
        Utils.applyThemePreset(this);
        setContentView(R.layout.layout_main);
        // 系统栏颜色显式同步一次：Activity 重建时窗口装饰可能被复用，仅靠主题声明会回落成基础主题色
        Utils.applyThemePresetToSystemBars(this);

        Log.d(TAG, "FilesDir: "+getFilesDir().getAbsolutePath());
        Log.d(TAG, "CacheDir: "+getCacheDir().getAbsolutePath());
        // 此前这里会遍历 filesDir 并删除所有顶层文件，但：
        // 1) 该操作在每次 onCreate（包括旋转重建）都执行；
        // 2) filesDir 实际存放了 StationIconCache 的永久/半永久图标目录等应用数据；
        // 3) File.delete() 虽不会递归删除子目录，但任何写入 filesDir 顶层的未来文件都会被静默清空。
        // 如需清理缓存应使用 getCacheDir()，目前没有此需求，故移除该循环。

        final Toolbar myToolbar = findViewById(R.id.my_awesome_toolbar);
        setSupportActionBar(myToolbar);

        PlayerServiceUtil.startService(getApplicationContext());

        selectedMenuItem = sharedPref.getInt("last_selectedMenuItem", -1);
        instanceStateWasSaved = savedInstanceState != null;
        mFragmentManager = getSupportFragmentManager();

        appBarLayout = findViewById(R.id.app_bar_layout);
        tabsView = findViewById(R.id.tabs);
        mDrawerLayout = findViewById(R.id.drawerLayout);
        mNavigationView = findViewById(R.id.my_navigation_view);
        mBottomNavigationView = findViewById(R.id.bottom_navigation);

        // targetSdk 36：Android 15/16 强制 edge-to-edge。
        // 顶栏由 AppBarLayout 的 fitsSystemWindows 处理状态栏内边距（并绘制主色背景），
        // 这里只负责底栏避让导航栏。
        Utils.applyEdgeToEdge(this, null, mBottomNavigationView);

        // 列表/收藏滚动时内容会从状态栏下方经过，固定一条主色 scrim，
        // 避免电台文字或卡片与系统状态栏图标重叠；全屏播放器 BottomSheet 会绘制在它之上。
        final View statusBarScrim = findViewById(R.id.statusBarScrim);
        ViewCompat.setOnApplyWindowInsetsListener(statusBarScrim, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp.height != bars.top) {
                lp.height = bars.top;
                v.setLayoutParams(lp);
            }
            return insets;
        });
        ViewCompat.requestApplyInsets(statusBarScrim);

        if (Utils.bottomNavigationEnabled(this)) {
            mBottomNavigationView.setOnItemSelectedListener(this);
            mNavigationView.setVisibility(View.GONE);
            mNavigationView.getLayoutParams().width = 0;
        } else {
            mNavigationView.setNavigationItemSelectedListener(this);
            mBottomNavigationView.setVisibility(View.GONE);
            // 底栏隐藏后，其上方的 1dp 分隔线会残留在屏幕最底部
            findViewById(R.id.bottomNavDivider).setVisibility(View.GONE);

            ActionBarDrawerToggle mDrawerToggle = new ActionBarDrawerToggle(this, mDrawerLayout, R.string.app_name, R.string.app_name);
            mDrawerLayout.addDrawerListener(mDrawerToggle);
            mDrawerToggle.syncState();

            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }

        smallPlayerFragment = (FragmentPlayerSmall) mFragmentManager.findFragmentById(R.id.fragment_player_small);
        fullPlayerFragment = (FragmentPlayerFull) mFragmentManager.findFragmentById(R.id.fragment_player_full);

        if (smallPlayerFragment == null || fullPlayerFragment == null) {
            smallPlayerFragment = new FragmentPlayerSmall();
            fullPlayerFragment = new FragmentPlayerFull();

            FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
            // Hide it at start to make .onHiddenChanged be called on first show
            fragmentTransaction.hide(fullPlayerFragment);
            fragmentTransaction.replace(R.id.fragment_player_small, smallPlayerFragment);
            fragmentTransaction.replace(R.id.fragment_player_full, fullPlayerFragment);
            fragmentTransaction.commit();
        }

        smallPlayerFragment.setCallback(new FragmentPlayerSmall.Callback() {
            @Override
            public void onToggle() {
                toggleBottomSheetState();
            }
        });
        fullPlayerFragment.setTouchInterceptListener(new FragmentPlayerFull.TouchInterceptListener() {
            @Override
            public void requestDisallowInterceptTouchEvent(boolean disallow) {
                findViewById(R.id.bottom_sheet).getParent().requestDisallowInterceptTouchEvent(disallow);
            }
        });

        // Disable ability of ToolBar to follow bottom sheet because it doesn't work well with
        // our custom RecyclerAwareNestedScrollView
        CoordinatorLayout.LayoutParams coordinatorLayoutParams = (CoordinatorLayout.LayoutParams) appBarLayout.getLayoutParams();
        AppBarLayout.Behavior appBarLayoutBehavior = new AppBarLayout.Behavior() {
            @Override
            public boolean onStartNestedScroll(CoordinatorLayout parent, AppBarLayout child, View directTargetChild, View target, int nestedScrollAxes, int type) {
                return playerBottomSheet.getState() == BottomSheetBehavior.STATE_COLLAPSED;
            }
        };

        coordinatorLayoutParams.setBehavior(appBarLayoutBehavior);

        playerBottomSheet = BottomSheetBehavior.from(findViewById(R.id.bottom_sheet));

        // 底栏关闭时，原本承担导航栏内边距的 BottomNavigationView 已隐藏，edge-to-edge 下
        // 收起态迷你条（peek 64dp）与展开态底部控制栏会直接压在系统导航栏上（Issue #66）。
        // 给 BottomSheet 预留底部系统栏高度，并同步抬高 peek 与列表底边距；
        // 底栏开启时由 BottomNavigationView 处理，此处不注册监听以免双重避让。
        if (!Utils.bottomNavigationEnabled(this)) {
            final View bottomSheet = findViewById(R.id.bottom_sheet);
            final View containerView = findViewById(R.id.containerView);
            final int miniPlayerHeight = getResources().getDimensionPixelSize(R.dimen.mini_player_height);
            final int[] appliedBottomInset = {-1};
            ViewCompat.setOnApplyWindowInsetsListener(bottomSheet, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                int bottom = bars.bottom;
                if (appliedBottomInset[0] != bottom) {
                    appliedBottomInset[0] = bottom;
                    v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottom);
                    // 覆盖 BottomSheetBehavior 恢复出的旧 peek 值
                    playerBottomSheet.setPeekHeight(miniPlayerHeight + bottom, false);
                    ViewGroup.LayoutParams lp = containerView.getLayoutParams();
                    if (lp instanceof ViewGroup.MarginLayoutParams) {
                        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) lp;
                        if (margins.bottomMargin != miniPlayerHeight + bottom) {
                            margins.bottomMargin = miniPlayerHeight + bottom;
                            containerView.setLayoutParams(margins);
                        }
                    }
                }
                return insets;
            });
            ViewCompat.requestApplyInsets(bottomSheet);
        }

        playerBottomSheet.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            private int oldState = BottomSheetBehavior.STATE_COLLAPSED;

            @Override
            public void onStateChanged(@NonNull View bottomSheet, int newState) {
                // Prevent bottom sheet from minimizing if its content isn't scrolled to the top
                // Essentially this is a cheap hack to prevent bottom sheet from being dragged by non-scrolling elements.
                if (newState == BottomSheetBehavior.STATE_DRAGGING && oldState == BottomSheetBehavior.STATE_EXPANDED) {
                    if (fullPlayerFragment.isScrolled()) {
                        playerBottomSheet.setState(BottomSheetBehavior.STATE_EXPANDED);
                        return;
                    }
                }

                // Small player should serve as header if full screen player is expanded.
                // Hide full screen player's fragment if it is not visible to reduce resource usage.

                if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    if (smallPlayerFragment.getContext() == null)
                        return;

                    appBarLayout.setExpanded(false);
                    smallPlayerFragment.setRole(FragmentPlayerSmall.Role.HEADER);

                    FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
                    applyPlayerFadeAnimation(fragmentTransaction);
                    fragmentTransaction.hide(mFragmentManager.findFragmentById(R.id.containerView));
                    // 与收起态对称：真实拖拽展开会先派发 DRAGGING / SETTLING，把 oldState
                    // 覆盖掉，于是真正落到 EXPANDED 时下面 `oldState == STATE_COLLAPSED`
                    // 的判断失效，fullPlayerFragment 既不 show 也不 init——表现就是展开后
                    // 全屏播放器不出现、Hero 呼吸也起不来。show 幂等，这里无条件补上。
                    fragmentTransaction.show(fullPlayerFragment);
                    fragmentTransaction.commit();
                    fullPlayerFragment.init();
                } else if (newState == BottomSheetBehavior.STATE_COLLAPSED) {
                    appBarLayout.setExpanded(true);
                    smallPlayerFragment.setRole(FragmentPlayerSmall.Role.PLAYER);
                    fullPlayerFragment.resetScroll();

                    FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
                    applyPlayerFadeAnimation(fragmentTransaction);
                    fragmentTransaction.hide(fullPlayerFragment);
                    // 收起态同时无条件 show 主内容区（show 是幂等操作）：只靠下面
                    // `oldState == STATE_EXPANDED` 的判断不够稳——真实拖拽收起会先经过
                    // DRAGGING / SETTLING，这两个中间态会把 oldState 覆盖掉，于是真正落到
                    // COLLAPSED 时漏掉 show(containerView)，表现就是「从播放器收起后
                    // 收藏列表整片空白」，再收起一次又正常。
                    fragmentTransaction.show(mFragmentManager.findFragmentById(R.id.containerView));
                    fragmentTransaction.commit();
                }

                if (oldState == BottomSheetBehavior.STATE_EXPANDED && newState != BottomSheetBehavior.STATE_EXPANDED) {
                    FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
                    applyPlayerFadeAnimation(fragmentTransaction);
                    fragmentTransaction.show(mFragmentManager.findFragmentById(R.id.containerView));
                    fragmentTransaction.commit();
                }

                if (oldState == BottomSheetBehavior.STATE_COLLAPSED && newState != oldState) {
                    fullPlayerFragment.init();

                    FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
                    applyPlayerFadeAnimation(fragmentTransaction);
                    fragmentTransaction.show(fullPlayerFragment);
                    fragmentTransaction.commit();
                }

                oldState = newState;
            }

            @Override
            public void onSlide(@NonNull View bottomSheet, float slideOffset) {

            }
        });

        ((RadioDroidApp) getApplication()).getCastHandler().onCreate(this);

        // 处理启动时的Intent
        Intent intent = getIntent();
        if (intent != null) {
            handleIntent(intent);
            // 不在这里setIntent(null)，让onResume也能处理
        }

        setupStartUpFragment();
    }



    @Override
    public boolean onNavigationItemSelected(MenuItem menuItem) {
        // If menuItem == null method was executed manually
        if (menuItem != null)
            selectedMenuItem = menuItem.getItemId();

        if (playerBottomSheet.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            playerBottomSheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
        }

        if (mSearchView != null) {
            mSearchView.clearFocus();
        }

        mDrawerLayout.closeDrawers();
        Fragment f = null;
        String backStackTag = String.valueOf(selectedMenuItem);

        if (selectedMenuItem == R.id.nav_item_stations) {
            f = new FragmentTabs();
            // 如果是从搜索按钮点击进入的，需要自动切换到搜索标签页
            if (menuItem == null && selectedMenuItem == R.id.nav_item_stations) {
                // 延迟执行，确保FragmentTabs已经完全初始化
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                    Fragment currentFragment = mFragmentManager.findFragmentById(R.id.containerView);
                    if (currentFragment instanceof FragmentTabs) {
                        ((FragmentTabs) currentFragment).search(StationsFilter.SearchStyle.ByName, "");
                    }
                }, 100);
            }
        } else if (selectedMenuItem == R.id.nav_item_multi_search) {
            f = new net.programmierecke.radiodroid2.station.FragmentMultiSearch();
        } else if (selectedMenuItem == R.id.nav_item_starred) {
            f = new FragmentStarred();
        } else if (selectedMenuItem == R.id.nav_item_history) {
            f = new FragmentHistory();
        } else if (selectedMenuItem == R.id.nav_item_alarm) {
            f = new FragmentAlarm();
        } else if (selectedMenuItem == R.id.nav_item_settings) {
            f = new FragmentSettings();
        }

        // Without "Immediate", "Settings" fragment may become forever stuck in limbo receiving onResume.
        // I'm not sure why.
        mFragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
        if (Utils.bottomNavigationEnabled(this))
            fragmentTransaction.replace(R.id.containerView, f).commit();
        else
            fragmentTransaction.replace(R.id.containerView, f).addToBackStack(backStackTag).commit();

        // User selected a menuItem. Let's hide progressBar
        LocalBroadcastManager.getInstance(this).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
        invalidateOptionsMenu();
        checkMenuItems();

        appBarLayout.setExpanded(true);

        return false;
    }

    @Override
    public void onBackPressed() {
        if (playerBottomSheet.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            playerBottomSheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
            return;
        }

        int backStackCount = mFragmentManager.getBackStackEntryCount();
        FragmentManager.BackStackEntry backStackEntry;

        if (backStackCount > 0) {
            // FRAGMENT_FROM_BACKSTACK value added as a backstack name for non-root fragments like Recordings, About, etc
            backStackEntry = mFragmentManager.getBackStackEntryAt(mFragmentManager.getBackStackEntryCount() - 1);
            if (backStackEntry.getName().equals("SearchPreferenceFragment")) {
                super.onBackPressed();
                return;
            }
            int parsedId = Integer.parseInt(backStackEntry.getName());
            if (parsedId == FRAGMENT_FROM_BACKSTACK) {
                super.onBackPressed();
                invalidateOptionsMenu();
                return;
            }
        }

        // Don't support backstack with BottomNavigationView
        if (Utils.bottomNavigationEnabled(this)) {
            // I'm giving 3 seconds on making a choice
            if (lastExitTry != null && new Date().getTime() < lastExitTry.getTime() + 3 * 1000) {
                PlayerServiceUtil.shutdownService();
                finish();
            } else {
                Toast.makeText(this, R.string.alert_press_back_to_exit, Toast.LENGTH_SHORT).show();
                lastExitTry = new Date();
                return;
            }
        }

        if (backStackCount > 1) {
            backStackEntry = mFragmentManager.getBackStackEntryAt(mFragmentManager.getBackStackEntryCount() - 2);

            selectedMenuItem = Integer.parseInt(backStackEntry.getName());

            if (!Utils.bottomNavigationEnabled(this)) {
                mNavigationView.setCheckedItem(selectedMenuItem);
            }
            invalidateOptionsMenu();

        } else {
            finish();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra("close_app", false)) {
            finishAffinity();
            System.exit(0);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode,
                                           String permissions[], int[] grantResults) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "on request permissions result:" + requestCode);
        }

        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        switch (requestCode) {
            case PERM_REQ_STORAGE_FAV_LOAD: {
                if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    showOpenFileDialog();
                } else {
                    Toast.makeText(this, R.string.error_permission_denied, Toast.LENGTH_LONG).show();
                }
                return;
            }
            case PERM_REQ_STORAGE_FAV_SAVE: {
                if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    showSaveFileDialog();
                } else {
                    Toast.makeText(this, R.string.error_permission_denied, Toast.LENGTH_LONG).show();
                }
                return;
            }
        }
    }
    
    /**
     * 导航到设置页面
     */
    private void navigateToSettings() {
        Fragment f = new FragmentSettings();
        
        // 清除回退栈并添加设置片段
        mFragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
        if (Utils.bottomNavigationEnabled(this))
            fragmentTransaction.replace(R.id.containerView, f).commit();
        else
            fragmentTransaction.replace(R.id.containerView, f).addToBackStack(null).commit();
            
        // 隐藏加载进度条
        LocalBroadcastManager.getInstance(this).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
        invalidateOptionsMenu();
    }

    /**
     * 导航到设置页面的数据库更新部分
     */
    private void navigateToDatabaseUpdate() {
        // 直接打开数据库更新子屏幕
        FragmentSettings fragmentSettings = new FragmentSettings();
        
        // 创建Bundle并设置要打开的子屏幕
        Bundle args = new Bundle();
        args.putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, "pref_category_local_database_update");
        fragmentSettings.setArguments(args);
        
        // 清除回退栈并添加设置片段
        mFragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
        if (Utils.bottomNavigationEnabled(this))
            fragmentTransaction.replace(R.id.containerView, fragmentSettings).commit();
        else
            fragmentTransaction.replace(R.id.containerView, fragmentSettings).addToBackStack(null).commit();
            
        // 隐藏加载进度条
        LocalBroadcastManager.getInstance(this).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
        invalidateOptionsMenu();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        if (!PlayerServiceUtil.isNotificationActive()) {
            /* If at this point if for whatever reason we have the service without a notification,
             * we must shut it down because user doesn't have a way to interact with it.
             * This is a safeguard since such service should have been destroyed in onPause()
             */
            PlayerServiceUtil.shutdownService();
        }
    }

    @Override
    protected void onPause() {
        SharedPreferences.Editor ed = sharedPref.edit();
        ed.putInt("last_selectedMenuItem", selectedMenuItem);
        ed.apply();

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "PAUSED");
        }

        LocalBroadcastManager.getInstance(this).unregisterReceiver(broadcastReceiver);

        super.onPause();

        if (PlayerServiceUtil.getPlayerState() == PlayState.Idle) {
            PlayerServiceUtil.shutdownService();
        }

        CastHandler castHandler = ((RadioDroidApp) getApplication()).getCastHandler();
        castHandler.onPause();
        castHandler.setActivity(null);
    }

    private void handleIntent(@NonNull Intent intent) {
        String action = intent.getAction();
        final Bundle extras = intent.getExtras();
        if (extras == null) {
            return;
        }
        
        // 检查是否需要打开设置页面
        if (extras.getBoolean("open_settings", false)) {
            if (extras.getBoolean("open_database_update", false)) {
                navigateToDatabaseUpdate();
            } else {
                navigateToSettings();
            }
            return;
        }

        if (MediaSessionCallback.ACTION_PLAY_STATION_BY_UUID.equals(action)) {
            final Context context = getApplicationContext();
            final String stationUUID = extras.getString(EXTRA_STATION_UUID);
            if (TextUtils.isEmpty(stationUUID))
                return;
            intent.removeExtra(EXTRA_STATION_UUID); // mark intent as consumed
            RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
            // 使用本地数据库获取电台信息，不再进行网络查询
            BackgroundTask.run(() -> {
                // 从本地数据库获取电台信息；快捷方式/媒体会话里的 UUID 可能已过期，先按别名解析
                RadioStationRepository repository = RadioStationRepository.getInstance(context);
                String resolvedUuid = StationUuidAliases.resolve(context, stationUUID);
                return repository.getStationByUuid(resolvedUuid);
            }, station -> {
                if (!isFinishing()) {
                    if (station != null) {
                        Utils.showPlaySelection(radioDroidApp, station, getSupportFragmentManager());

                        Fragment currentFragment = mFragmentManager.getFragments().get(mFragmentManager.getFragments().size() - 1);
                        if (currentFragment instanceof FragmentHistory) {
                            ((FragmentHistory) currentFragment).RefreshListGui();
                        }
                    }
                }
            });
        } else {
            final String searchTag = extras.getString(EXTRA_SEARCH_TAG);
            Log.d("MAIN","received search request for tag 1: "+searchTag);
            if (searchTag != null) {
                Log.d("MAIN","received search request for tag 2: "+searchTag);
                search(StationsFilter.SearchStyle.ByTagExact, searchTag);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "RESUMED");
        }

        setupBroadcastReceiver();

        PlayerServiceUtil.startService(getApplicationContext());
        CastHandler castHandler = ((RadioDroidApp) getApplication()).getCastHandler();
        castHandler.onResume();
        castHandler.setActivity(this);

        if (playerBottomSheet.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            appBarLayout.setExpanded(false);
            // recreate（横竖屏/改语言/改主题）恢复时 BottomSheet 直接以展开态呈现、
            // 不触发 onStateChanged，迷你条 role 卡在默认 PLAYER——展开态顶栏因此
            // 显示播放暂停按钮而非 ⋮ 收纳按钮；此处按实际 sheet 状态补一次校正
            if (smallPlayerFragment != null && smallPlayerFragment.isAdded()) {
                smallPlayerFragment.setRole(FragmentPlayerSmall.Role.HEADER);
            }
        }

        Intent intent = getIntent();
        if (intent != null) {
            handleIntent(intent);
            setIntent(null);
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        super.onCreateOptionsMenu(menu);
        // Inflate the menu; this adds items to the action bar if it is present.
        getMenuInflater().inflate(R.menu.menu_main, menu);

        final Toolbar myToolbar = (Toolbar) findViewById(R.id.my_awesome_toolbar);
        menuItemSleepTimer = menu.findItem(R.id.action_set_sleep_timer);
        menuItemSearch = menu.findItem(R.id.action_search);
        menuItemDelete = menu.findItem(R.id.action_delete);
        menuItemSave = menu.findItem(R.id.action_save);
        menuItemLoad = menu.findItem(R.id.action_load);
        menuItemListView = menu.findItem(R.id.action_list_view);
        menuItemIconsView = menu.findItem(R.id.action_icons_view);
        menuItemAddAlarm = menu.findItem(R.id.action_add_alarm);
        menuItemMpd = menu.findItem(R.id.action_mpd);
        menuItemRandomPlay = menu.findItem(R.id.action_random_play);
        menuItemSort = menu.findItem(R.id.action_sort);
        menuItemCast = menu.findItem(R.id.media_route_menu_item);
        // 移除SearchView，直接使用onOptionsItemSelected处理点击事件跳转到多条件搜索界面
        menuItemSearch.setActionView(null);

        menuItemSleepTimer.setVisible(false);
        menuItemSearch.setVisible(false);
        menuItemDelete.setVisible(false);
        menuItemSave.setVisible(false);
        menuItemLoad.setVisible(false);
        menuItemListView.setVisible(false);
        menuItemIconsView.setVisible(false);
        menuItemAddAlarm.setVisible(false);
        menuItemRandomPlay.setVisible(false);
        menuItemSort.setVisible(false);

        boolean mpd_is_visible = false;
        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        if (radioDroidApp != null) {
            MPDClient mpdClient = radioDroidApp.getMpdClient();
            if (mpdClient != null) {
                MPDServersRepository repository = mpdClient.getMpdServersRepository();
                mpd_is_visible = !repository.isEmpty();
            }
        }
        menuItemMpd.setVisible(mpd_is_visible);

        if (selectedMenuItem == R.id.nav_item_stations) {
            if (sharedPref.getBoolean("toolbar_show_sleep_timer", true)) menuItemSleepTimer.setVisible(true);
            if (sharedPref.getBoolean("toolbar_show_search", true)) menuItemSearch.setVisible(true);
            if (sharedPref.getBoolean("toolbar_show_random_play", true)) menuItemRandomPlay.setVisible(true);
            boolean shouldShowSort = true;
            Fragment topFragment = mFragmentManager.findFragmentById(R.id.containerView);
            if (topFragment instanceof FragmentTabs) {
                Fragment currentTab = ((FragmentTabs) topFragment).getCurrentVisibleFragment();
                // 本地电台列表与多条件搜索页均支持排序
                if (currentTab != null && !(currentTab instanceof FragmentLocalStations)
                        && !(currentTab instanceof FragmentMultiSearch)) {
                    shouldShowSort = false;
                }
            }
            if (shouldShowSort && sharedPref.getBoolean("toolbar_show_sort", true)) menuItemSort.setVisible(true);
            myToolbar.setTitle(R.string.nav_item_stations);
        } else if (selectedMenuItem == R.id.nav_item_starred) {
            if (sharedPref.getBoolean("toolbar_show_sleep_timer", true)) menuItemSleepTimer.setVisible(true);
            if (sharedPref.getBoolean("toolbar_show_sort", true)) menuItemSort.setVisible(true);
            //menuItemSearch.setVisible(true);
            menuItemSave.setVisible(true);
            menuItemLoad.setVisible(true);
            menuItemSave.setTitle(R.string.nav_item_save_playlist);

            if (sharedPref.getBoolean("toolbar_show_toggle_view", true)) {
                // 切换视图图标不再依赖 load_icons：仅在"图标模式"下显示列表视图切换，
                // 其余情况（含未启用图标加载）一律显示网格视图切换，避免图标从工具条消失。
                if (sharedPref.getBoolean("icons_only_favorites_style", false)) {
                    menuItemListView.setVisible(true);
                } else {
                    menuItemIconsView.setVisible(true);
                }
            }
            if (radioDroidApp.getFavouriteManager().isEmpty()) {
                menuItemDelete.setVisible(false);
            } else {
                menuItemDelete.setVisible(true).setTitle(R.string.action_delete_favorites);
            }
            myToolbar.setTitle(R.string.nav_item_starred);
        } else if (selectedMenuItem == R.id.nav_item_history) {
            if (sharedPref.getBoolean("toolbar_show_sleep_timer", true)) menuItemSleepTimer.setVisible(true);
            menuItemSort.setVisible(false);
            //menuItemSearch.setVisible(true);
            // 历史不再提供导出入口：播放历史随应用设置备份一起导出

            if (!radioDroidApp.getHistoryManager().isEmpty()) {
                menuItemDelete.setVisible(true).setTitle(R.string.action_delete_history);
            }
            myToolbar.setTitle(R.string.nav_item_history);
        } else if (selectedMenuItem == R.id.nav_item_alarm) {
            menuItemSort.setVisible(false);
            menuItemAddAlarm.setVisible(true);
            myToolbar.setTitle(R.string.nav_item_alarm);
        }
 /* settings fragment sets the toolbar title depending on the current preference screen
        else if (selectedMenuItem == R.id.nav_item_settings) {
            myToolbar.setTitle(R.string.nav_item_settings);
        }
 */

        if (menuItemCast != null) {
            // 投屏属于播放操作：只在电台相关页面显示，设置页等页面隐藏，避免误导
            menuItemCast.setVisible(selectedMenuItem != R.id.nav_item_settings
                    && sharedPref.getBoolean("toolbar_show_cast", true));
        }

        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        if (menuItemRandomPlay == null) {
            menuItemRandomPlay = menu.findItem(R.id.action_random_play);
        }
        if (menuItemCast == null) {
            menuItemCast = menu.findItem(R.id.media_route_menu_item);
        }

        menuItemRandomPlay.setVisible(selectedMenuItem == R.id.nav_item_stations && sharedPref.getBoolean("toolbar_show_random_play", true));
        if (menuItemCast != null) {
            // 投屏属于播放操作：只在电台相关页面显示，设置页等页面隐藏，避免误导
            menuItemCast.setVisible(selectedMenuItem != R.id.nav_item_settings
                    && sharedPref.getBoolean("toolbar_show_cast", true));
        }

        return super.onPrepareOptionsMenu(menu);
    }

    /** 收藏导出：SAF 选择器返回后写出 M3U 文件 */
    private void handleSaveFileResult(Intent resultData) {
        if (resultData != null) {
            final Uri finalUri = resultData.getData();
            Log.d(TAG, "Choosen save path: " + finalUri);

            // 立即返回应用，在后台执行导出操作
            final String[] errorHolder = new String[1];
            final String[] fileNameHolder = new String[1];
            BackgroundTask.run(() -> {
                try {
                    // 在后台线程中获取文件名
                    fileNameHolder[0] = getFileNameFromUri(finalUri);

                    OutputStream outputStream = getContentResolver().openOutputStream(finalUri);
                    if (outputStream != null) {
                        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
                        FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();

                        boolean success;
                        if (selectedMenuItem == R.id.nav_item_starred) {
                            // 直接写入到输出流
                            success = favouriteManager.SaveM3UToStream(outputStream);
                        } else {
                            success = false;
                        }

                        outputStream.close();
                        return success;
                    }
                } catch (Exception e) {
                    errorHolder[0] = e.getMessage();
                    Log.e(TAG, "Unable to write to file " + e);
                }
                return false;
            }, result -> {
                if (errorHolder[0] != null) {
                    Toast.makeText(ActivityMain.this, getResources().getString(R.string.error_save_file_failed), Toast.LENGTH_LONG).show();
                } else if (result) {
                    DocumentPicker.rememberExport(ActivityMain.this, DocumentPicker.KEY_FAVOURITES, finalUri);
                    Toast.makeText(ActivityMain.this, getResources().getString(R.string.notify_save_playlist_ok, getString(R.string.export_type_file), fileNameHolder[0]), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(ActivityMain.this, getResources().getString(R.string.notify_save_playlist_nok, getString(R.string.export_type_file), fileNameHolder[0]), Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    /** 收藏导入：SAF 选择器返回后解析 M3U，再由用户选择合并或覆盖 */
    private void handleLoadFileResult(Intent resultData) {
        if (resultData == null || resultData.getData() == null) {
            Toast.makeText(this, R.string.error_import_failed_parse, Toast.LENGTH_SHORT).show();
            return;
        }
        final Uri finalUri = resultData.getData();
        Log.d(TAG, "Choosen load path: " + finalUri);

        final String[] errorHolder = new String[1];
        final String[] fileNameHolder = new String[1];
        BackgroundTask.run(() -> {
            try {
                fileNameHolder[0] = getFileNameFromUri(finalUri);
                if (fileNameHolder[0] == null || fileNameHolder[0].isEmpty()) {
                    errorHolder[0] = getResources().getString(R.string.error_invalid_file_format);
                    return null;
                }

                if (!fileNameHolder[0].toLowerCase(Locale.ROOT).endsWith(".m3u")) {
                    errorHolder[0] = getResources().getString(R.string.error_invalid_file_format);
                    return null;
                }

                RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
                FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();
                List<DataRadioStation> imported;
                try (InputStream is = getContentResolver().openInputStream(finalUri)) {
                    if (is == null) {
                        throw new IOException("Unable to open selected file");
                    }
                    try (InputStreamReader reader = new InputStreamReader(is, Charset.forName("UTF-8"))) {
                        imported = favouriteManager.LoadM3UReader(reader);
                    }
                }
                if (imported == null || imported.isEmpty()) {
                    errorHolder[0] = getResources().getString(R.string.error_import_failed_parse);
                }
                return imported;
            } catch (Exception e) {
                errorHolder[0] = e.getMessage();
                Log.e(TAG, "Unable to load file", e);
                return null;
            }
        }, stations -> {
            if (errorHolder[0] != null) {
                Toast.makeText(ActivityMain.this, getResources().getString(R.string.error_import_failed), Toast.LENGTH_SHORT).show();
                return;
            }
            // 收藏导入必须先让用户选择合并或覆盖
            showFavouritesImportModeDialog(stations, fileNameHolder[0]);
        });
    }

    private void showFavouritesImportModeDialog(final List<DataRadioStation> stations, final String fileName) {
        if (stations == null || stations.isEmpty()) {
            Toast.makeText(this, R.string.error_import_failed_parse, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this, Utils.getAlertDialogThemeResId(this))
                .setTitle(R.string.nav_item_load_playlist)
                .setMessage(R.string.favourites_import_confirm)
                .setPositiveButton(R.string.webdav_restore_overwrite,
                        (dialog, which) -> applyFavouritesImport(stations, fileName, false))
                .setNeutralButton(R.string.webdav_restore_merge,
                        (dialog, which) -> applyFavouritesImport(stations, fileName, true))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void applyFavouritesImport(List<DataRadioStation> stations, String fileName, boolean merge) {
        try {
            RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
            FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();
            boolean success = merge
                    ? favouriteManager.mergeMultiple(stations)
                    : favouriteManager.addMultiple(stations);
            if (!success) {
                Toast.makeText(this, R.string.error_import_failed_parse, Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(this, getResources().getString(R.string.success_imported_stations, stations.size(), fileName), Toast.LENGTH_LONG).show();
        } catch (RuntimeException e) {
            Log.e(TAG, "Unable to apply imported stations", e);
            Toast.makeText(this, getResources().getString(R.string.error_import_failed), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onFileSelected(FileDialog dialog, File file) {
        try {
            Log.i("MAIN", "save to " + file.getParent() + "/" + file.getName());
            RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
            FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();

            if (dialog instanceof SaveFileDialog) {
                if (selectedMenuItem == R.id.nav_item_starred) {
                    favouriteManager.SaveM3U(file.getParent(), file.getName());
                }
            } else if (dialog instanceof OpenFileDialog) {
                importFavouritesFromFile(file);
            }
        } catch (Exception e) {
            Log.e("MAIN", "Unable to select file", e);
            Toast.makeText(this, getResources().getString(R.string.error_import_failed), Toast.LENGTH_SHORT).show();
        }
    }

    /** API 16-18 自定义文件选择器：先解析 M3U，再让用户选择合并或覆盖。 */
    private void importFavouritesFromFile(final File file) {
        final String[] errorHolder = new String[1];
        BackgroundTask.run(() -> {
            try (InputStreamReader reader = new InputStreamReader(
                    new java.io.FileInputStream(file), Charset.forName("UTF-8"))) {
                return ((RadioDroidApp) getApplication()).getFavouriteManager().LoadM3UReader(reader);
            } catch (Exception e) {
                errorHolder[0] = e.getMessage();
                Log.e(TAG, "Unable to load file", e);
                return null;
            }
        }, stations -> {
            if (errorHolder[0] != null) {
                Toast.makeText(ActivityMain.this, getResources().getString(R.string.error_import_failed), Toast.LENGTH_SHORT).show();
                return;
            }
            showFavouritesImportModeDialog(stations, file.getName());
        });
    }

    void SaveFavourites() {
        // 仅收藏页可导出；历史导出已统一收敛到「设置 → 备份和恢复 → 应用设置备份」
        RadioDroidApp app = (RadioDroidApp) getApplication();
        int count = app.getFavouriteManager().getList().size();
        String defaultFileName = Utils.buildExportFileName("Favorites", count, "m3u");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            // API 19+ 使用系统 SAF 文件选择器
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("audio/x-mpegurl");
            intent.putExtra(Intent.EXTRA_TITLE, defaultFileName);
            DocumentPicker.applyInitialUri(this, intent, DocumentPicker.KEY_FAVOURITES);
            saveFileLauncher.launch(intent);
        } else {
            // API 16-18 使用自定义文件对话框，需先申请存储权限
            if (Utils.verifyStoragePermissions(this, PERM_REQ_STORAGE_FAV_SAVE)) {
                showSaveFileDialog();
            }
        }
    }

    void LoadFavourites() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            // API 19+ 使用系统 SAF 文件选择器
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            // 不限制 MIME 类型：Android 各版本/各厂商文件管理器对 .m3u 的 MIME 映射不统一
            // （audio/x-mpegurl / application/octet-stream / application/vnd.apple.mpegurl 等），
            // 任何 MIME 过滤都可能把 .m3u 文件置灰不可选。用 "*/*" 确保所有文件都可选，
            // 文件有效性在 LoadM3U 解析阶段保证（无效行自动跳过）。
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_TITLE, "playlist.m3u");
            // 定位到上次导出收藏的目录，避免用户从根目录开始翻找
            DocumentPicker.applyInitialUri(this, intent, DocumentPicker.KEY_FAVOURITES);
            loadFileLauncher.launch(intent);
        } else {
            // API 16-18 使用自定义文件对话框，需先申请存储权限
            if (Utils.verifyStoragePermissions(this, PERM_REQ_STORAGE_FAV_LOAD)) {
                showOpenFileDialog();
            }
        }
    }

    private void showSaveFileDialog() {
        SaveFileDialog dialog = new SaveFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, "m3u");
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(this));
        dialog.show(getSupportFragmentManager(), SaveFileDialog.class.getName());
    }

    private void showOpenFileDialog() {
        OpenFileDialog dialog = new OpenFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, "m3u");
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(this));
        dialog.show(getSupportFragmentManager(), OpenFileDialog.class.getName());
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem menuItem) {
        int itemId = menuItem.getItemId();
        if (itemId == android.R.id.home) {
            mDrawerLayout.openDrawer(GravityCompat.START);  // OPEN DRAWER
            return true;
        } else if (itemId == R.id.action_search) {
                // 点击搜索按钮，导航到电台界面的搜索标签页
                selectedMenuItem = R.id.nav_item_stations;
                onNavigationItemSelected(null);
                return true;
        } else if (itemId == R.id.action_save) {
            try {
                SaveFavourites();
            } catch (Exception e) {
                Log.e("MAIN", e.toString());
            }

            return true;
        } else if (itemId == R.id.action_load) {
                try {
                    LoadFavourites();
                } catch (Exception e) {
                    Log.e("MAIN", e.toString());
                }
                return true;
        } else if (itemId == R.id.action_set_sleep_timer) {
            changeTimer();
            return true;
        } else if (itemId == R.id.action_random_play) {
            playRandomStation();
            return true;
        } else if (itemId == R.id.action_mpd) {
            selectMPDServer();
            return true;
        } else if (itemId == R.id.media_route_menu_item) {
            Utils.showPlayDevicesDialog((RadioDroidApp) getApplication(), getSupportFragmentManager(), null);
            return true;
        } else if (itemId == R.id.action_delete) {
                if (selectedMenuItem == R.id.nav_item_history) {
                    new AlertDialog.Builder(this, Utils.getAlertDialogThemeResId(this))
                            .setMessage(this.getString(R.string.alert_delete_history))
                            .setCancelable(true)
                            .setPositiveButton(this.getString(R.string.yes), new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface dialog, int id) {
                                    RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
                                    HistoryManager historyManager = radioDroidApp.getHistoryManager();

                                    historyManager.clear();

                                    Toast toast = Toast.makeText(getApplicationContext(), getString(R.string.notify_deleted_history), Toast.LENGTH_SHORT);
                                    toast.show();
                                    recreate();
                                }
                            })
                            .setNegativeButton(this.getString(R.string.no), null)
                            .show();
                } else if (selectedMenuItem == R.id.nav_item_starred) {
                    new AlertDialog.Builder(this, Utils.getAlertDialogThemeResId(this))
                            .setMessage(this.getString(R.string.alert_delete_favorites))
                            .setCancelable(true)
                            .setPositiveButton(this.getString(R.string.yes), new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface dialog, int id) {
                                    RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
                                    FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();

                                    favouriteManager.clear();

                                    Toast toast = Toast.makeText(getApplicationContext(), getString(R.string.notify_deleted_favorites), Toast.LENGTH_SHORT);
                                    toast.show();
                                    recreate();
                                }
                            })
                            .setNegativeButton(this.getString(R.string.no), null)
                            .show();
                }
                return true;
        } else if (itemId == R.id.action_list_view) {
            sharedPref.edit().putBoolean("icons_only_favorites_style", false).apply();
            recreate();
            return true;
        } else if (itemId == R.id.action_icons_view) {
            sharedPref.edit().putBoolean("icons_only_favorites_style", true).apply();
            recreate();
            return true;
        } else if (itemId == R.id.action_sort) {
            showSortDialog();
            return true;
        } else if (itemId == R.id.action_add_alarm) {
            // 新建闹钟直接进入闹钟设置界面（时间在界面内点时间按钮再选）
            openNewAlarmEditor();
            return true;
        } else {
            return super.onOptionsItemSelected(menuItem);
        }
    }

    public void toggleBottomSheetState() {
        if (playerBottomSheet.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            playerBottomSheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
        } else {
            playerBottomSheet.setState(BottomSheetBehavior.STATE_EXPANDED);
        }
    }

    private void showSortDialog() {
        Fragment topFragment = mFragmentManager.findFragmentById(R.id.containerView);

        Fragment currentFragment = null;

        if (topFragment instanceof FragmentStarred) {
            currentFragment = topFragment;
        } else if (topFragment instanceof FragmentTabs) {
            currentFragment = ((FragmentTabs) topFragment).getCurrentVisibleFragment();
        }

        if (currentFragment == null) {
            return;
        }

        String[] sortOptions = {
                getString(R.string.sort_by_name),
                getString(R.string.sort_by_click_count),
                getString(R.string.sort_by_votes),
                getString(R.string.sort_by_recent)
        };

        int currentMode;
        boolean isAscending;
        final int[] sortModes;

        if (currentFragment instanceof FragmentStarred) {
            final FragmentStarred starredFragment = (FragmentStarred) currentFragment;
            sortModes = new int[]{
                    FragmentStarred.SORT_NONE,
                    FragmentStarred.SORT_NAME,
                    FragmentStarred.SORT_CLICK_COUNT,
                    FragmentStarred.SORT_VOTES,
                    FragmentStarred.SORT_RECENT
            };
            currentMode = starredFragment.getCurrentSortMode();
            isAscending = starredFragment.isSortAscending();

            String[] displayOptions = new String[sortModes.length];
            for (int i = 0; i < sortModes.length; i++) {
                String label = (i == 0) ? getString(R.string.sort_by_none) : sortOptions[i - 1];
                String indicator = "";
                if (sortModes[i] == currentMode && sortModes[i] != FragmentStarred.SORT_NONE) {
                    indicator = isAscending ? " ↑" : " ↓";
                }
                displayOptions[i] = label + indicator;
            }

            int checkedItem = -1;
            for (int i = 0; i < sortModes.length; i++) {
                if (sortModes[i] == currentMode) {
                    checkedItem = i;
                    break;
                }
            }

            new AlertDialog.Builder(this, Utils.getAlertDialogThemeResId(this))
                    .setTitle(R.string.action_sort)
                    .setSingleChoiceItems(displayOptions, checkedItem, (dialog, which) -> {
                        starredFragment.setSortMode(sortModes[which]);
                        dialog.dismiss();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        } else if (currentFragment instanceof FragmentLocalStations) {
            final FragmentLocalStations localFragment = (FragmentLocalStations) currentFragment;
            sortModes = new int[]{
                    FragmentLocalStations.SORT_NAME,
                    FragmentLocalStations.SORT_CLICK_COUNT,
                    FragmentLocalStations.SORT_VOTES,
                    FragmentLocalStations.SORT_RECENT
            };
            currentMode = localFragment.getCurrentSortMode();
            isAscending = localFragment.isSortAscending();

            String[] displayOptions = new String[sortOptions.length];
            for (int i = 0; i < sortOptions.length; i++) {
                String indicator = "";
                if (sortModes[i] == currentMode) {
                    indicator = isAscending ? " ↑" : " ↓";
                }
                displayOptions[i] = sortOptions[i] + indicator;
            }

            int checkedItem = -1;
            for (int i = 0; i < sortModes.length; i++) {
                if (sortModes[i] == currentMode) {
                    checkedItem = i;
                    break;
                }
            }

            new AlertDialog.Builder(this, Utils.getAlertDialogThemeResId(this))
                    .setTitle(R.string.action_sort)
                    .setSingleChoiceItems(displayOptions, checkedItem, (dialog, which) -> {
                        localFragment.setSortMode(sortModes[which]);
                        dialog.dismiss();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        } else if (currentFragment instanceof FragmentMultiSearch) {
            // 多条件搜索页：首项为"默认排序"（数据库相关度加权序），其余与本地电台列表一致
            final FragmentMultiSearch searchFragment = (FragmentMultiSearch) currentFragment;
            sortModes = new int[]{
                    FragmentMultiSearch.SORT_NONE,
                    FragmentMultiSearch.SORT_NAME,
                    FragmentMultiSearch.SORT_CLICK_COUNT,
                    FragmentMultiSearch.SORT_VOTES,
                    FragmentMultiSearch.SORT_RECENT
            };
            currentMode = searchFragment.getCurrentSortMode();
            isAscending = searchFragment.isSortAscending();

            String[] displayOptions = new String[sortModes.length];
            for (int i = 0; i < sortModes.length; i++) {
                String label = (i == 0) ? getString(R.string.sort_by_default) : sortOptions[i - 1];
                String indicator = "";
                if (sortModes[i] == currentMode && sortModes[i] != FragmentMultiSearch.SORT_NONE) {
                    indicator = isAscending ? " ↑" : " ↓";
                }
                displayOptions[i] = label + indicator;
            }

            int checkedItem = -1;
            for (int i = 0; i < sortModes.length; i++) {
                if (sortModes[i] == currentMode) {
                    checkedItem = i;
                    break;
                }
            }

            new AlertDialog.Builder(this, Utils.getAlertDialogThemeResId(this))
                    .setTitle(R.string.action_sort)
                    .setSingleChoiceItems(displayOptions, checkedItem, (dialog, which) -> {
                        searchFragment.setSortMode(sortModes[which]);
                        dialog.dismiss();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        }
    }

    /**
     * 新建闹钟：直接打开闹钟设置界面（电台 / 时间 / 音量渐增等设置项完整可见），
     * 时间在界面内点时间按钮再选，与「点击已有闹钟条目」进入的是同一个界面。
     */
    private void openNewAlarmEditor() {
        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        HistoryManager historyManager = radioDroidApp.getHistoryManager();
        // 必须取容器里的当前顶层 Fragment：getFragments() 还包含播放器小/大 Fragment
        Fragment currentFragment = mFragmentManager.findFragmentById(R.id.containerView);
        if (!(currentFragment instanceof FragmentAlarm)) {
            return;
        }
        final FragmentAlarm alarmFragment = (FragmentAlarm) currentFragment;

        Calendar calendar = Calendar.getInstance();
        final int hour = calendar.get(Calendar.HOUR_OF_DAY);
        final int minute = calendar.get(Calendar.MINUTE);

        if (historyManager.size() > 0) {
            // 有播放历史：使用最近播放的电台作为闹钟电台
            DataRadioStation station = historyManager.getList().get(0);
            alarmFragment.addAlarmAndShowEditor(station, hour, minute);
            return;
        }

        // 无播放历史（如首次安装）：优先从"本地电台"页当前显示的列表取第一个可播放电台
        //（与用户看到的列表一致，并尊重用户选择的排序方式）。
        Fragment topFragment = mFragmentManager.findFragmentById(R.id.containerView);
        if (topFragment instanceof FragmentTabs) {
            FragmentLocalStations localFragment = ((FragmentTabs) topFragment).getLocalStationsFragment();
            if (localFragment != null) {
                DataRadioStation firstPlayable = localFragment.getFirstPlayableStation();
                if (firstPlayable != null) {
                    Toast.makeText(this, getString(R.string.alarm_no_history_auto_pick), Toast.LENGTH_LONG).show();
                    alarmFragment.addAlarmAndShowEditor(firstPlayable, hour, minute);
                    return;
                }
            }
        }

        // 列表从未加载过（用户还没打开过该 Tab）：按列表页相同的加载链路
        //（系统国家→系统语言→全部，均按点击量降序）在后台线程取第一个可播放电台，
        // 避免历史为空时闹钟静默创建失败。Room 同步查询不能在主线程执行，故切换至查询线程。
        RadioDroidDatabase.getDatabase(this).getQueryExecutor().execute(() -> {
            RadioStationRepository repo = RadioStationRepository.getInstance(this);
            DataRadioStation fallback = null;
            String systemCountry = Utils.getSystemCountryCode(this);
            String systemLanguage = java.util.Locale.getDefault().getLanguage();
            String languageCode = Utils.getRadioBrowserLanguageName(systemLanguage);

            if (systemCountry != null && !systemCountry.isEmpty()) {
                fallback = StationFirstPlayablePicker.firstPlayableOf(repo.getStationsByCountryCodeAllSync(systemCountry));
            }
            if (fallback == null && systemLanguage != null && !systemLanguage.isEmpty()) {
                fallback = StationFirstPlayablePicker.firstPlayableOf(repo.getStationsByLanguageAllSync(languageCode));
            }
            if (fallback == null) {
                fallback = StationFirstPlayablePicker.firstPlayableOf(repo.getAllStationsByClickCountSync());
            }

            final DataRadioStation picked = fallback;
            runOnUiThread(() -> {
                if (picked != null) {
                    Toast.makeText(this, getString(R.string.alarm_no_history_auto_pick), Toast.LENGTH_LONG).show();
                    alarmFragment.addAlarmAndShowEditor(picked, hour, minute);
                } else {
                    Toast.makeText(this, getString(R.string.alarm_no_available_station), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    @Override
    public boolean onQueryTextSubmit(String query) {
        return true;
    }

    @Override
    public boolean onQueryTextChange(String newText) {
        return true;
    }

    @Override
    public void onSearchResultClicked(SearchPreferenceResult result) {
        result.closeSearchPage(this);
        getSupportFragmentManager().popBackStack();
        FragmentSettings f = FragmentSettings.openNewSettingsSubFragment(this, result.getScreen());
        result.highlight(f);
    }

    private void setupStartUpFragment() {
        // This will restore fragment that was shown before activity was recreated
        if (instanceStateWasSaved) {
            invalidateOptionsMenu();
            checkMenuItems();
            return;
        }

        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        HistoryManager hm = radioDroidApp.getHistoryManager();
        FavouriteManager fm = radioDroidApp.getFavouriteManager();

        final String startupAction = Utils.getStartupAction(this);

        if (Utils.STARTUP_ACTION_PLAYER.equals(startupAction)) {
            selectMenuItem(R.id.nav_item_stations);
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> playerBottomSheet.setState(BottomSheetBehavior.STATE_EXPANDED), 300);
            return;
        }

        if (Utils.STARTUP_ACTION_HISTORY.equals(startupAction) && hm.isEmpty()) {
            selectMenuItem(R.id.nav_item_stations);
            return;
        }

        if (Utils.STARTUP_ACTION_FAVORITES.equals(startupAction) && fm.isEmpty()) {
            selectMenuItem(R.id.nav_item_stations);
            return;
        }

        if (Utils.STARTUP_ACTION_HISTORY.equals(startupAction)) {
            selectMenuItem(R.id.nav_item_history);
        } else if (Utils.STARTUP_ACTION_FAVORITES.equals(startupAction)) {
            selectMenuItem(R.id.nav_item_starred);
        } else if (Utils.STARTUP_ACTION_ALL_STATIONS.equals(startupAction) || selectedMenuItem < 0) {
            selectMenuItem(R.id.nav_item_stations);
        } else {
            selectMenuItem(selectedMenuItem);
        }
    }

    private void selectMenuItem(int itemId) {
        MenuItem item;
        if (Utils.bottomNavigationEnabled(this))
            item = mBottomNavigationView.getMenu().findItem(itemId);
        else
            item = mNavigationView.getMenu().findItem(itemId);

        if (item != null) {
            onNavigationItemSelected(item);
        } else {
            selectedMenuItem = R.id.nav_item_stations;
            onNavigationItemSelected(null);
        }
    }

    private void checkMenuItems() {
        if (mBottomNavigationView.getMenu().findItem(selectedMenuItem) != null)
            mBottomNavigationView.getMenu().findItem(selectedMenuItem).setChecked(true);

        if (mNavigationView.getMenu().findItem(selectedMenuItem) != null)
            mNavigationView.getMenu().findItem(selectedMenuItem).setChecked(true);
    }

    public void search(StationsFilter.SearchStyle searchStyle, String query) {
        Log.d("MAIN", "Search() searchstyle=" + searchStyle + " query=" + query);
        Fragment currentFragment = mFragmentManager.getFragments().get(mFragmentManager.getFragments().size() - 1);
        if (currentFragment instanceof FragmentTabs) {
            ((FragmentTabs) currentFragment).search(searchStyle, query);
        } else {
            String backStackTag = String.valueOf(R.id.nav_item_stations);
            FragmentTabs f = new FragmentTabs();
            FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
            if (Utils.bottomNavigationEnabled(this)) {
                fragmentTransaction.replace(R.id.containerView, f).commit();
                mBottomNavigationView.getMenu().findItem(R.id.nav_item_stations).setChecked(true);
            } else {
                fragmentTransaction.replace(R.id.containerView, f).addToBackStack(backStackTag).commit();
                mNavigationView.getMenu().findItem(R.id.nav_item_stations).setChecked(true);
            }

            f.search(searchStyle, query);
            selectedMenuItem = R.id.nav_item_stations;
            invalidateOptionsMenu();
        }

    }

    public void SearchStations(@NonNull String query) {
        Log.d("MAIN", "SearchStations() " + query);
        
        // 检查FragmentManager是否为空
        if (mFragmentManager == null) {
            Log.e("MAIN", "FragmentManager is null, cannot search");
            return;
        }
        
        // 检查Fragment列表是否为空
        if (mFragmentManager.getFragments() == null || mFragmentManager.getFragments().isEmpty()) {
            Log.e("MAIN", "No fragments available, cannot search");
            return;
        }
        
        try {
            Fragment currentFragment = mFragmentManager.getFragments().get(mFragmentManager.getFragments().size() - 1);
            if (currentFragment instanceof IFragmentSearchable) {
                ((IFragmentSearchable) currentFragment).search(StationsFilter.SearchStyle.ByName, query);
            } else {
                Log.w("MAIN", "Current fragment does not implement IFragmentSearchable: " + 
                     (currentFragment != null ? currentFragment.getClass().getSimpleName() : "null"));
            }
        } catch (Exception e) {
            Log.e("MAIN", "Error during search", e);
        }
    }



    private void setupBroadcastReceiver() {
        if (broadcastReceiver != null) {
            try {
                LocalBroadcastManager.getInstance(this).unregisterReceiver(broadcastReceiver);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "Receiver was not registered: " + e.getMessage());
            }
        }

        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_HIDE_LOADING);
        filter.addAction(ACTION_SHOW_LOADING);
        filter.addAction(PlayerService.PLAYER_SERVICE_STATE_CHANGE);
        broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent.getAction().equals(ACTION_HIDE_LOADING)) {
                    hideLoadingIcon();
                } else if (intent.getAction().equals(ACTION_SHOW_LOADING)) {
                    showLoadingIcon();
                }
            }
        };

        LocalBroadcastManager.getInstance(this).registerReceiver(broadcastReceiver, filter);
    }

    // Loading listener
    private void showLoadingIcon() {
        findViewById(R.id.progressBarLoading).setVisibility(View.VISIBLE);
    }

    private void hideLoadingIcon() {
        findViewById(R.id.progressBarLoading).setVisibility(View.GONE);
    }

    /**
     * 迷你播放条 <-> 全屏播放器切换时补一次淡入淡出（UI 美化 Phase 7）。
     * 仍沿用 BottomSheetBehavior 原有的展开/收起方式，只给 Fragment 的显示/隐藏叠一层 150ms 过渡，
     * 让内容区的进出更连贯；系统关闭动画时不加动画，避免出现空白过渡帧。
     */
    private void applyPlayerFadeAnimation(FragmentTransaction transaction) {
        if (Utils.areAnimationsEnabled(this)) {
            transaction.setCustomAnimations(R.anim.fade_in, R.anim.fade_out);
        }
    }
    
    // 从URI获取文件路径
    private String getPathFromUri(Uri uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            String docId = DocumentsContract.getTreeDocumentId(uri);
            if (docId.startsWith(":")) {
                // 如果是相对路径，返回空字符串，让SaveM3UInternal方法处理
                return "";
            }
        }
        
        // 尝试从URI中提取路径
        String path = uri.getPath();
        if (path != null) {
            int lastSlash = path.lastIndexOf('/');
            if (lastSlash > 0) {
                return path.substring(0, lastSlash);
            }
        }
        
        return "";
    }
    
    // 从URI获取文件名
    private String getFileNameFromUri(Uri uri) {
        String displayName = null;
        
        // 尝试从URI中获取显示名称
        try {
            String[] projection = {android.provider.OpenableColumns.DISPLAY_NAME};
            try (android.database.Cursor cursor = getContentResolver().query(uri, projection, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int columnIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if (columnIndex >= 0) {
                        displayName = cursor.getString(columnIndex);
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getting file name from URI: " + e.toString());
        }
        
        // 如果无法获取显示名称，返回空字符串，让SaveM3UInternal方法使用默认文件名
        if (displayName == null || displayName.isEmpty()) {
            return "";
        }
        
        return displayName;
    }

    /**
     * 供全屏播放器「定时」按钮调起睡眠定时对话框（与工具栏入口共用 changeTimer）
     */
    public void showSleepTimerDialog() {
        changeTimer();
    }

    /**
     * 供换台弹窗「显示全部」跳转到收藏 / 历史界面（导航过程会同时收起播放器）
     */
    public void openStationList(int navItemId) {
        selectMenuItem(navItemId);
    }

    private void changeTimer() {
        if (getSupportFragmentManager().findFragmentByTag(SleepTimerSheetDialog.FRAGMENT_TAG) != null) {
            return;
        }
        new SleepTimerSheetDialog().show(getSupportFragmentManager(), SleepTimerSheetDialog.FRAGMENT_TAG);
    }

    private void playRandomStation() {
        Toast.makeText(this, R.string.action_random_play, Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            RadioStationRepository repository;
            try {
                repository = RadioStationRepository.getInstance(ActivityMain.this);
            } catch (Exception e) {
                Log.e(TAG, "Failed to get repository", e);
                showToastOnUiThread(R.string.error_station_load);
                return;
            }

            if (repository == null) {
                showToastOnUiThread(R.string.error_station_load);
                return;
            }

            int stationCount;
            try {
                stationCount = repository.getStationCountSync();
            } catch (Exception e) {
                Log.e(TAG, "Failed to get station count", e);
                showToastOnUiThread(R.string.error_station_load);
                return;
            }

            if (stationCount == 0) {
                showToastOnUiThread(R.string.error_station_load);
                return;
            }

            final int MAX_ATTEMPTS = 10;
            int attempts = 0;
            final boolean[] foundWorkingStation = {false};

            while (attempts < MAX_ATTEMPTS && !foundWorkingStation[0]) {
                attempts++;
                Log.d(TAG, "Attempt " + attempts + " to find working station");

                DataRadioStation randomStation;
                try {
                    randomStation = repository.getRandomStationSync();
                } catch (Exception e) {
                    Log.e(TAG, "Failed to get random station", e);
                    continue;
                }

                if (randomStation == null) {
                    continue;
                }

                DataRadioStation dataStation;
                try {
                    dataStation = randomStation;
                } catch (Exception e) {
                    Log.e(TAG, "Failed to convert station", e);
                    continue;
                }

                if (dataStation == null) {
                    continue;
                }

                final DataRadioStation finalStation = dataStation;
                final boolean[] stationPlayed = {false};
                final Object lock = new Object();

                runOnUiThread(() -> {
                    new PlayStationTask(finalStation, ActivityMain.this,
                            url -> {
                                finalStation.playableUrl = url;
                                PlayerServiceUtil.play(finalStation);
                                synchronized (lock) {
                                    stationPlayed[0] = true;
                                    foundWorkingStation[0] = true;
                                    lock.notify();
                                }
                            },
                            result -> {
                                synchronized (lock) {
                                    if (result == PlayStationTask.ExecutionResult.FAILURE) {
                                        Log.d(TAG, "Station failed to play, trying next");
                                    } else {
                                        stationPlayed[0] = true;
                                        foundWorkingStation[0] = true;
                                    }
                                    lock.notify();
                                }
                            }).run();
                });

                synchronized (lock) {
                    try {
                        lock.wait(10000); // Wait up to 10 seconds for result
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }

                if (foundWorkingStation[0]) {
                    break;
                }
            }

            if (!foundWorkingStation[0]) {
                showToastOnUiThread(R.string.error_station_load);
                Log.e(TAG, "Failed to find working station after " + MAX_ATTEMPTS + " attempts");
            }
        }).start();
    }

    private void showToastOnUiThread(int resId) {
        runOnUiThread(() -> Toast.makeText(ActivityMain.this, resId, Toast.LENGTH_SHORT).show());
    }

    private void selectMPDServer() {
        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        Utils.showPlayDevicesDialog(radioDroidApp, getSupportFragmentManager(), null);
    }

    public final Toolbar getToolbar() {
        return (Toolbar) findViewById(R.id.my_awesome_toolbar);
    }

    @Override
    public void invalidateOptionsMenuForCast() {
        invalidateOptionsMenu();
    }
    
    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(applyAppLanguage(base));
    }

    /**
     * 应用内语言：读偏好生成 Configuration，经 createConfigurationContext 注入
     * 基础 Context（替代已过时的 Resources.updateConfiguration 模式）。
     * 切换语言走 FragmentSettings 的 recreate()，重建时本方法重新执行生效。
     * Locale.setDefault 仍需全局设置，供服务/工具类等非 Activity 场景跟随。
     */
    private static Context applyAppLanguage(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String language = prefs.getString("app_language", "system");

        Locale locale;
        if (language.equals("system") || language.isEmpty()) {
            locale = Locale.getDefault();
        } else {
            // forLanguageTag 替代已过时的 new Locale(String) 构造（"en"/"zh" 等单语言码即合法 BCP-47 标签）
            locale = Locale.forLanguageTag(language);
        }

        Locale.setDefault(locale);
        android.content.res.Configuration config = new android.content.res.Configuration();
        config.setLocale(locale);
        return context.createConfigurationContext(config);
    }
}
