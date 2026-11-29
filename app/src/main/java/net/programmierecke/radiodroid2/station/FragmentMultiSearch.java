package net.programmierecke.radiodroid2.station;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import net.programmierecke.radiodroid2.FragmentBase;
import net.programmierecke.radiodroid2.CountryCodeDictionary;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.database.CountryCount;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.ui.SearchableListDialogFragment;
import net.programmierecke.radiodroid2.utils.DatabaseEmptyHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class FragmentMultiSearch extends FragmentBase {
    private static final String TAG = "FragmentMultiSearch";

    private static final int FILTER_TYPE_COUNTRY = 0;
    private static final int FILTER_TYPE_LANGUAGE = 1;
    private static final int FILTER_TYPE_TAG = 2;

    // 结果排序模式：SORT_NONE 表示数据库默认排序（相关度加权），其余与本地电台列表一致
    public static final int SORT_NONE = 0;
    public static final int SORT_NAME = 1;
    public static final int SORT_CLICK_COUNT = 2;
    public static final int SORT_VOTES = 3;
    public static final int SORT_RECENT = 4;
    private static final String PREF_SORT_MODE = "search_sort_mode";
    private static final String PREF_SORT_ASCENDING = "search_sort_ascending";

    private RecyclerView recyclerViewStations;
    private EditText etSearchQuery;
    private MaterialButton spinnerCountry;
    private MaterialButton spinnerLanguage;
    private MaterialButton spinnerTag;
    private MaterialButton btnResetFilters;
    // 首次打开搜索界面是否已加载"全部电台"列表（旧版行为：打开即显示全部，输入后筛选）
    private boolean hasLoadedInitialList = false;
    private MaterialButton btnToggleFilters;
    private MaterialButton btnExpandFilters;
    private ScrollView scrollViewFilters;
    private androidx.swiperefreshlayout.widget.SwipeRefreshLayout swipeRefreshLayout;
    private FloatingActionButton fabScrollToTop;
    // 居中加载态（UI 美化 Phase 7）：与空/错误态互斥，避免结果回来前先闪出空态
    private View layoutLoading;

    private ItemAdapterStation stationListAdapter;
    private RadioStationRepository repository;

    // 筛选条件（selectedCountry 存 ISO 代码，selectedCountryLabel 存本地化显示名）
    private String selectedCountry = "";
    private String selectedCountryLabel = "";
    private String selectedLanguage = "";
    private String selectedTag = "";
    private String searchQuery = "";

    // 当前排序状态（持久化，与本地电台列表行为一致）
    private int currentSortMode = SORT_NONE;
    private boolean sortAscending = true;
    // 最近一次搜索的原始结果（数据库序 + 备注补全），排序在其副本上进行
    private List<DataRadioStation> lastResults = new ArrayList<>();

    // 只保留一个搜索结果观察者；否则每次输入都会叠加旧查询的观察者，
    // 数据库更新时旧结果（如“全部电台”）和新结果会交替刷新，列表表现为抖动。
    private LiveData<List<DataRadioStation>> searchResultsLiveData;
    private int searchGeneration = 0;

    // 选项列表（首项为"全部"）
    private List<SearchableListDialogFragment.FilterOption> countriesList = new ArrayList<>();
    private List<SearchableListDialogFragment.FilterOption> languagesList = new ArrayList<>();
    private List<SearchableListDialogFragment.FilterOption> tagsList = new ArrayList<>();
    private boolean tagsLoaded = false;

    // 防抖处理
    private Handler searchHandler = new Handler(Looper.getMainLooper());
    private static final long DEBOUNCE_DELAY = 500; // 500ms
    private Runnable searchRunnable;

    private String allLabel = "";

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_multi_search, container, false);

        recyclerViewStations = view.findViewById(R.id.recyclerViewStations);
        etSearchQuery = view.findViewById(R.id.etSearchQuery);
        spinnerCountry = view.findViewById(R.id.spinnerCountry);
        spinnerLanguage = view.findViewById(R.id.spinnerLanguage);
        spinnerTag = view.findViewById(R.id.spinnerTag);
        btnResetFilters = view.findViewById(R.id.btnResetFilters);
        btnToggleFilters = view.findViewById(R.id.btnToggleFilters);
        btnExpandFilters = view.findViewById(R.id.btnExpandFilters);
        scrollViewFilters = view.findViewById(R.id.scrollViewFilters);
        swipeRefreshLayout = view.findViewById(R.id.swiperefresh);
        fabScrollToTop = view.findViewById(R.id.fabScrollToTop);
        layoutLoading = view.findViewById(R.id.layoutLoading);

        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        // 初始化Repository和Adapter
        if (getContext() != null) {
            repository = RadioStationRepository.getInstance(getContext());

            // 初始化Adapter
            if (getActivity() != null) {
                stationListAdapter = new ItemAdapterStation(getActivity(), R.layout.list_item_station);
                stationListAdapter.setStationActionsListener(new ItemAdapterStation.StationActionsListener() {
                    @Override
                    public void onStationClick(DataRadioStation station, int pos) {
                        if (getActivity() == null) {
                            Log.e(TAG, "Activity is null, cannot play station");
                            return;
                        }

                        RadioDroidApp radioDroidApp = (RadioDroidApp) getActivity().getApplication();
                        if (radioDroidApp == null) {
                            Log.e(TAG, "RadioDroidApp is null, cannot play station");
                            return;
                        }

                        Utils.showPlaySelection(radioDroidApp, station, getActivity().getSupportFragmentManager());
                    }

                    @Override
                    public void onStationSwiped(DataRadioStation station) {
                        // 处理电台滑动事件
                    }

                    @Override
                    public void onStationMoved(int from, int to) {
                        // 处理电台移动事件
                    }

                    @Override
                    public void onStationMoveFinished() {
                        // 处理电台移动完成事件
                    }
                });
                recyclerViewStations.setAdapter(stationListAdapter);
                recyclerViewStations.setLayoutManager(new LinearLayoutManager(getActivity()));

                recyclerViewStations.addOnScrollListener(new RecyclerView.OnScrollListener() {
                    @Override
                    public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                        if (fabScrollToTop != null) {
                            fabScrollToTop.setVisibility(recyclerView.canScrollVertically(-1) ? View.VISIBLE : View.GONE);
                        }
                    }
                });

                if (fabScrollToTop != null) {
                    fabScrollToTop.setOnClickListener(v -> {
                        if (recyclerViewStations != null) {
                            recyclerViewStations.smoothScrollToPosition(0);
                        }
                    });
                }
            }

            allLabel = getString(R.string.multi_search_all);

            // 读取持久化的排序偏好
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getContext());
            currentSortMode = prefs.getInt(PREF_SORT_MODE, SORT_NONE);
            sortAscending = prefs.getBoolean(PREF_SORT_ASCENDING, true);

            // 加载所有国家、语言和标签
            loadFilterOptions();

            // 禁用下拉刷新功能
            swipeRefreshLayout.setEnabled(false);
            swipeRefreshLayout.setRefreshing(false);

            // 根据当前界面实际主题设置按钮文字颜色
            boolean isDarkTheme = Utils.isCurrentThemeDark(getContext());
            if (isDarkTheme) {
                // 暗色主题下使用白色文字
                btnResetFilters.setTextColor(android.graphics.Color.WHITE);
                btnToggleFilters.setTextColor(android.graphics.Color.WHITE);
                btnExpandFilters.setTextColor(android.graphics.Color.WHITE);
            }

            // 设置事件监听器
            setupEventListeners();

            // 设置初始按钮文本和可见性
            btnToggleFilters.setText(getString(R.string.multi_search_collapse_filters));
            scrollViewFilters.setVisibility(View.VISIBLE);
            btnExpandFilters.setVisibility(View.GONE);

            updateAllFilterButtonTexts();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        // 重新加载筛选选项，确保下拉选择框内容不丢失
        if (countriesList.size() <= 1 || languagesList.size() <= 1 || tagsList.size() <= 1) {
            loadFilterOptions();
        }
        // 首次打开搜索界面即显示本地数据库全部电台（与旧版"打开即显示全部、输入关键词或选择条件后筛选"行为一致）
        if (!hasLoadedInitialList) {
            hasLoadedInitialList = true;
            performMultiSearch();
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        // 清理防抖任务，防止视图销毁后触发 performMultiSearch
        if (searchHandler != null && searchRunnable != null) {
            searchHandler.removeCallbacks(searchRunnable);
        }
    }

    private void loadFilterOptions() {
        // 清空列表，重新加载数据
        countriesList.clear();
        languagesList.clear();
        tagsList.clear();

        // 加载国家列表（首项为"全部"）。
        // 按 ISO 代码分组取计数：name=代码（筛选值），label=本地化国名（显示值），
        // 中文界面显示"中国 (1234)"而非"China"；后台线程执行（同步 Room 全表分组查询）
        countriesList.add(new SearchableListDialogFragment.FilterOption(allLabel, 0));
        new Thread(() -> {
            try {
                final List<CountryCount> counts = repository.getAllCountriesWithCountByCodeSync();
                final java.text.Collator collator = java.text.Collator.getInstance(java.util.Locale.getDefault());
                final List<SearchableListDialogFragment.FilterOption> options = new ArrayList<>(counts == null ? 0 : counts.size());
                if (counts != null) {
                    for (CountryCount cc : counts) {
                        if (cc == null || cc.country == null || cc.country.isEmpty()) {
                            continue;
                        }
                        String label = CountryCodeDictionary.getLocalizedCountryName(cc.country);
                        if (label == null) {
                            label = cc.country; // 系统不认识的代码，兜底显示代码本身
                        }
                        options.add(new SearchableListDialogFragment.FilterOption(cc.country, label, cc.stationCount));
                    }
                }
                // 按本地化名排序（Collator 支持中文拼音序）
                java.util.Collections.sort(options, (a, b) -> collator.compare(a.displayText(), b.displayText()));
                if (getActivity() != null) {
                    getActivity().runOnUiThread(() -> {
                        if (countriesList.size() > 0 && allLabel.equals(countriesList.get(0).name)) {
                            countriesList.clear();
                            countriesList.add(new SearchableListDialogFragment.FilterOption(allLabel, 0));
                        }
                        countriesList.addAll(options);
                        updateAllFilterButtonTexts();
                    });
                }
            } catch (Exception e) {
                Log.e(TAG, "加载国家列表失败", e);
            }
        }, "LoadCountryOptions").start();

        // 加载语言列表
        languagesList.add(new SearchableListDialogFragment.FilterOption(allLabel, 0));
        repository.getAllLanguages().observe(getViewLifecycleOwner(), new Observer<List<String>>() {
            @Override
            public void onChanged(List<String> languages) {
                if (languages != null && !languages.isEmpty()) {
                    if (languagesList.size() > 0 && allLabel.equals(languagesList.get(0).name)) {
                        languagesList.clear();
                        languagesList.add(new SearchableListDialogFragment.FilterOption(allLabel, 0));
                    }
                    for (String l : languages) {
                        languagesList.add(new SearchableListDialogFragment.FilterOption(l, 0));
                    }
                    updateAllFilterButtonTexts();
                }
            }
        });

        // 加载标签列表（后台拆分+计数，避免主线程全库扫描；F-2 修复：单标签而非逗号组合串）
        tagsList.add(new SearchableListDialogFragment.FilterOption(allLabel, 0));
        tagsLoaded = false;
        new Thread(() -> {
            try {
                final List<RadioStationRepository.SearchableListOption> options = repository.getTagOptionsSortedByCount();
                if (getActivity() != null) {
                    getActivity().runOnUiThread(() -> {
                        if (options != null) {
                            if (tagsList.size() > 0 && allLabel.equals(tagsList.get(0).name)) {
                                tagsList.clear();
                                tagsList.add(new SearchableListDialogFragment.FilterOption(allLabel, 0));
                            }
                            for (RadioStationRepository.SearchableListOption o : options) {
                                tagsList.add(new SearchableListDialogFragment.FilterOption(o.name, o.count));
                            }
                            tagsLoaded = true;
                            updateAllFilterButtonTexts();
                        }
                    });
                }
            } catch (Exception e) {
                Log.e(TAG, "加载标签列表失败", e);
            }
        }).start();
    }

    private void updateAllFilterButtonTexts() {
        if (getView() == null) return;
        String allText = allLabel;
        // 国家按钮显示本地化名（选中值为 ISO 代码）
        spinnerCountry.setText(selectedCountry.isEmpty() ? allText
                : (selectedCountryLabel.isEmpty() ? findCountryLabel(selectedCountry) : selectedCountryLabel));
        spinnerLanguage.setText(selectedLanguage.isEmpty() ? allText : selectedLanguage);
        spinnerTag.setText(selectedTag.isEmpty() ? allText : selectedTag);
    }

    private void showFilterDialog(final int filterType) {
        if (getContext() == null) return;

        String title;
        List<SearchableListDialogFragment.FilterOption> options;
        String selected;

        switch (filterType) {
            case FILTER_TYPE_COUNTRY:
                title = getString(R.string.multi_search_country);
                options = countriesList;
                selected = selectedCountry;
                break;
            case FILTER_TYPE_LANGUAGE:
                title = getString(R.string.multi_search_language);
                options = languagesList;
                selected = selectedLanguage;
                break;
            default:
                title = getString(R.string.multi_search_tag);
                options = tagsList;
                selected = selectedTag;
                break;
        }

        if (options == null || options.isEmpty()) {
            return;
        }

        SearchableListDialogFragment dialog = SearchableListDialogFragment.newInstance(title, options, filterType == FILTER_TYPE_COUNTRY ? selectedCountry : selected);
        dialog.setOnOptionSelectedListener(name -> {
            if (name == null) return;
            String value = allLabel.equals(name) ? "" : name;
            switch (filterType) {
                case FILTER_TYPE_COUNTRY:
                    selectedCountry = value;
                    selectedCountryLabel = findCountryLabel(value);
                    break;
                case FILTER_TYPE_LANGUAGE:
                    selectedLanguage = value;
                    break;
                default:
                    selectedTag = value;
                    break;
            }
            updateAllFilterButtonTexts();
            performMultiSearch();
        });
        dialog.show(getChildFragmentManager(), "searchable_list");
    }

    /** 按筛选值（ISO 代码）查选项的本地化显示名；"全部"或未找到返回空串 */
    private String findCountryLabel(String code) {
        if (code == null || code.isEmpty()) {
            return "";
        }
        for (SearchableListDialogFragment.FilterOption option : countriesList) {
            if (code.equals(option.name)) {
                return option.displayText();
            }
        }
        return code; // 列表尚未加载完成时兜底显示代码
    }

    private void setupEventListeners() {
        // 国家选择
        spinnerCountry.setOnClickListener(v -> showFilterDialog(FILTER_TYPE_COUNTRY));
        // 语言选择
        spinnerLanguage.setOnClickListener(v -> showFilterDialog(FILTER_TYPE_LANGUAGE));
        // 标签选择
        spinnerTag.setOnClickListener(v -> showFilterDialog(FILTER_TYPE_TAG));

        // 搜索关键词监听器
        etSearchQuery.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s.toString();

                // 防抖处理
                if (searchRunnable != null) {
                    searchHandler.removeCallbacks(searchRunnable);
                }

                searchRunnable = new Runnable() {
                    @Override
                    public void run() {
                        performMultiSearch();
                    }
                };

                searchHandler.postDelayed(searchRunnable, DEBOUNCE_DELAY);
            }
        });

        // 搜索框焦点监听器
        etSearchQuery.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                // 移除自动折叠筛选条件的逻辑，允许用户在筛选条件展开时输入关键词
            }
        });

        // 重置筛选条件按钮
        btnResetFilters.setOnClickListener(v -> resetFilters());

        // 筛选条件折叠/展开按钮
        btnToggleFilters.setOnClickListener(v -> toggleFilters());

        // 展开筛选条件按钮
        btnExpandFilters.setOnClickListener(v -> toggleFilters());
    }

    /**
     * 切换筛选条件区域的显示/隐藏
     */
    private void toggleFilters() {
        if (scrollViewFilters.getVisibility() == View.VISIBLE) {
            // 隐藏筛选条件区域
            scrollViewFilters.setVisibility(View.GONE);
            btnToggleFilters.setText(getString(R.string.multi_search_expand_filters));
            btnExpandFilters.setVisibility(View.VISIBLE);
        } else {
            // 显示筛选条件区域
            scrollViewFilters.setVisibility(View.VISIBLE);
            btnToggleFilters.setText(getString(R.string.multi_search_collapse_filters));
            btnExpandFilters.setVisibility(View.GONE);
        }
    }

    private void performMultiSearch() {
        if (getView() == null) {
            return; // 视图已销毁（防抖任务延迟触发窗口）
        }
        Log.d(TAG, "执行多条件搜索: 国家=" + selectedCountry + ", 语言=" + selectedLanguage + ", 标签=" + selectedTag + ", 关键词=" + searchQuery);
        final int generation = ++searchGeneration;

        // 先进入加载态并收起旧结果/空态，等结果回来再决定展示内容，避免空态误闪
        setLoading(true);

        // 使用统一的空数据库检查
        LinearLayout errorLayout = getView().findViewById(R.id.layoutError);
        DatabaseEmptyHelper.checkAndShowEmptyDatabaseError(this, errorLayout, recyclerViewStations,
            new DatabaseEmptyHelper.DatabaseCheckCallback() {
                @Override
                public void onCheckCompleted(boolean isEmpty, int count) {
                    if (generation != searchGeneration || getView() == null) {
                        return;
                    }
                    if (!isEmpty) {
                        // 先移除上一次查询的观察者，避免旧查询和当前查询同时刷新列表
                        if (searchResultsLiveData != null) {
                            searchResultsLiveData.removeObservers(getViewLifecycleOwner());
                        }
                        searchResultsLiveData = repository.searchStationsByMultiCriteria(
                                selectedCountry, selectedLanguage, selectedTag, searchQuery);
                        searchResultsLiveData.observe(getViewLifecycleOwner(), stations -> {
                            if (generation == searchGeneration) {
                                handleSearchResults(stations);
                            }
                        });
                    } else {
                        // 数据库为空：空态由 EmptyDatabaseView 接管，收起居中加载态
                        setLoading(false);
                    }
                }

                @Override
                public void onCheckError(String error) {
                    if (generation != searchGeneration) {
                        return;
                    }
                    Log.e(TAG, "数据库检查错误: " + error);
                    setLoading(false);
                }
            });
    }

    /**
     * 切换居中加载态；加载中同时收起错误/空态，保证三态互斥（UI 美化 Phase 7）。
     */
    private void setLoading(boolean loading) {
        if (getView() == null || layoutLoading == null) {
            return;
        }
        layoutLoading.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (loading) {
            getView().findViewById(R.id.layoutError).setVisibility(View.GONE);
        }
    }

    private void handleSearchResults(List<DataRadioStation> radioStations) {
        if (getView() == null) {
            return; // 异步回调返回时视图可能已销毁
        }
        // 结果已回来，收起加载态后再决定展示列表还是空态
        setLoading(false);
        lastResults = new ArrayList<>();
        if (radioStations != null && !radioStations.isEmpty()) {
            // 无效电台过滤：用户可在设置中关闭"在列表中显示无效电台"
            boolean showBroken = PreferenceManager.getDefaultSharedPreferences(getContext())
                    .getBoolean("show_broken", false);
            // 转换为DataRadioStation
            for (DataRadioStation radioStation : radioStations) {
                if (radioStation != null) {
                    DataRadioStation dataStation = radioStation;
                    if (dataStation != null && (showBroken || dataStation.Working)) {
                        lastResults.add(dataStation);
                    }
                }
            }
        }

        refreshResultList();

        // 备注搜索补全（Issue #54）：开关打开时追加备注命中但 DB 查询未返回的电台（异步，主线程回调）
        StationsFilter.appendNoteMatches(requireContext(), searchQuery, lastResults, appended -> {
            if (getView() == null) {
                return; // 异步回调返回时视图可能已销毁
            }
            lastResults.addAll(appended);
            refreshResultList();
        });
    }

    /**
     * 按当前排序模式刷新结果列表（备注补全结果一并参与排序）。
     */
    private void refreshResultList() {
        if (getView() == null) {
            return;
        }
        List<DataRadioStation> displayList = getSortedStations();
        stationListAdapter.updateList(null, displayList);
        recyclerViewStations.setVisibility(View.VISIBLE);

        if (displayList.isEmpty()) {
            // 没有搜索结果
            getView().findViewById(R.id.layoutError).setVisibility(View.VISIBLE);
        } else {
            getView().findViewById(R.id.layoutError).setVisibility(View.GONE);
        }
    }

    public int getCurrentSortMode() {
        return currentSortMode;
    }

    public boolean isSortAscending() {
        return sortAscending;
    }

    /**
     * 与本地电台列表一致：同模式再选一次切换升降序，否则切换模式并默认升序。
     */
    public void setSortMode(int mode) {
        if (currentSortMode == mode) {
            sortAscending = !sortAscending;
        } else {
            currentSortMode = mode;
            sortAscending = true;
        }
        PreferenceManager.getDefaultSharedPreferences(getContext()).edit()
                .putInt(PREF_SORT_MODE, currentSortMode)
                .putBoolean(PREF_SORT_ASCENDING, sortAscending)
                .apply();
        refreshResultList();
    }

    private List<DataRadioStation> getSortedStations() {
        List<DataRadioStation> sorted = new ArrayList<>(lastResults);
        Comparator<DataRadioStation> comparator = null;
        switch (currentSortMode) {
            case SORT_NAME:
                comparator = Comparator.comparing(s -> s.Name.toLowerCase());
                break;
            case SORT_CLICK_COUNT:
                comparator = Comparator.comparingInt(s -> s.ClickCount);
                break;
            case SORT_VOTES:
                comparator = Comparator.comparingInt(s -> s.Votes);
                break;
            case SORT_RECENT:
                comparator = Comparator.comparing(s -> s.LastChangeTime, Comparator.nullsLast(Comparator.reverseOrder()));
                break;
        }
        if (comparator != null) {
            if (!sortAscending) {
                comparator = comparator.reversed();
            }
            Collections.sort(sorted, comparator);
        }
        return sorted;
    }

    private void resetFilters() {
        // 重置所有筛选条件
        selectedCountry = "";
        selectedCountryLabel = "";
        selectedLanguage = "";
        selectedTag = "";
        searchQuery = "";
        etSearchQuery.setText("");

        updateAllFilterButtonTexts();

        // 执行搜索
        performMultiSearch();
    }
}
