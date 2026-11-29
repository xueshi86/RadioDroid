package net.programmierecke.radiodroid2.station;

import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import net.programmierecke.radiodroid2.FragmentBase;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.interfaces.IFragmentSearchable;
import net.programmierecke.radiodroid2.utils.DatabaseEmptyHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * 数据库电台列表页的公共实现：访问排行、投票排行、最近更新共用同一套
 * 视图初始化、加载/错误状态、搜索与「显示损坏电台」开关处理。
 * 子类只需提供数据查询与空结果提示。
 */
public abstract class FragmentStationListBase extends FragmentBase implements IFragmentSearchable {
    private static final String TAG = "FragmentStationListBase";

    protected RecyclerView recyclerViewStations;
    protected SwipeRefreshLayout swiperefresh;
    protected LinearLayout layoutError;
    protected TextView textErrorMessage;
    protected MaterialButton btnRetry;
    protected FloatingActionButton fabScrollToTop;

    protected ItemAdapterStation stationListAdapter;
    protected RadioStationRepository repository;

    private StationsFilter.SearchStyle lastSearchStyle = StationsFilter.SearchStyle.ByName;
    private String lastSearchQuery = "";
    private Boolean lastShowBroken;

    private LiveData<List<DataRadioStation>> activeStations;
    private LiveData<List<DataRadioStation>> activeSearchResults;

    /**
     * 提供基础列表查询。showBroken 为 false 时应只返回可用电台。
     */
    protected abstract LiveData<List<DataRadioStation>> createStationsQuery(boolean showBroken);

    /**
     * 查询结果为空，或结果在「显示损坏电台」关闭时被全部过滤。
     */
    protected abstract void onEmptyResult(boolean allFilteredOut);

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_stations, container, false);

        recyclerViewStations = view.findViewById(R.id.recyclerViewStations);
        swiperefresh = view.findViewById(R.id.swiperefresh);
        layoutError = view.findViewById(R.id.layoutError);
        textErrorMessage = view.findViewById(R.id.textErrorMessage);
        btnRetry = view.findViewById(R.id.btnRetry);
        fabScrollToTop = view.findViewById(R.id.fabScrollToTop);

        recyclerViewStations.setAdapter(null);
        // 本地数据不需要下拉刷新
        swiperefresh.setEnabled(false);

        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (getContext() == null) {
            Log.e(TAG, "Context is null in onViewCreated");
            return;
        }
        repository = RadioStationRepository.getInstance(getContext());

        if (getActivity() == null) {
            Log.e(TAG, "Activity is null in onViewCreated, cannot initialize adapter");
            return;
        }

        stationListAdapter = new ItemAdapterStation(getActivity(), R.layout.list_item_station);
        stationListAdapter.setStationActionsListener(new ItemAdapterStation.StationActionsListener() {
            @Override
            public void onStationClick(DataRadioStation station, int pos) {
                FragmentStationListBase.this.onStationClick(station);
            }

            @Override
            public void onStationSwiped(DataRadioStation station) {
            }

            @Override
            public void onStationMoved(int from, int to) {
            }

            @Override
            public void onStationMoveFinished() {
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
                    // 长列表平滑滚动会经过大量 item，低端机上表现为按钮无响应；直接跳顶
                    recyclerViewStations.scrollToPosition(0);
                }
            });
        }

        loadData();
    }

    @Override
    public void onDestroyView() {
        // 观察者会随 view lifecycle 自动注销，这里释放视图引用，避免 Fragment 持有已销毁的视图树
        activeStations = null;
        activeSearchResults = null;
        stationListAdapter = null;
        recyclerViewStations = null;
        swiperefresh = null;
        layoutError = null;
        textErrorMessage = null;
        btnRetry = null;
        fabScrollToTop = null;
        super.onDestroyView();
    }

    @Override
    public void onResume() {
        super.onResume();

        // 从设置页返回时按最新的「显示损坏电台」开关重新加载，避免沿用旧过滤结果
        if (getContext() == null) {
            return;
        }
        boolean showBroken = PreferenceManager.getDefaultSharedPreferences(getContext())
                .getBoolean("show_broken", false);
        if (lastShowBroken != null && lastShowBroken != showBroken) {
            refreshList();
        }
        lastShowBroken = showBroken;
    }

    private void refreshList() {
        if (lastSearchQuery != null && !lastSearchQuery.isEmpty()) {
            search(lastSearchStyle, lastSearchQuery);
        } else {
            loadData();
        }
    }

    private void onStationClick(DataRadioStation station) {
        if (getActivity() == null) {
            return;
        }
        RadioDroidApp radioDroidApp = (RadioDroidApp) getActivity().getApplication();
        if (radioDroidApp == null) {
            return;
        }
        Utils.showPlaySelection(radioDroidApp, station, getActivity().getSupportFragmentManager());
    }

    private void loadData() {
        showLoading(true);

        if (!isAdded() || getView() == null) {
            return;
        }

        DatabaseEmptyHelper.checkAndShowEmptyDatabaseError(this, layoutError, recyclerViewStations,
                new DatabaseEmptyHelper.DatabaseCheckCallback() {
                    @Override
                    public void onCheckCompleted(boolean isEmpty, int count) {
                        if (!isEmpty) {
                            loadStations();
                        }
                    }

                    @Override
                    public void onCheckError(String error) {
                        showError(getString(R.string.error_checking_database, error));
                    }
                });
    }

    private void loadStations() {
        if (!isAdded() || getView() == null || stationListAdapter == null) {
            return;
        }
        boolean showBroken = isShowingBrokenStations();

        // 重新加载前先注销上一次查询，避免重复刷新时观察者叠加
        if (activeStations != null) {
            activeStations.removeObservers(getViewLifecycleOwner());
        }
        if (activeSearchResults != null) {
            activeSearchResults.removeObservers(getViewLifecycleOwner());
            activeSearchResults = null;
        }
        activeStations = createStationsQuery(showBroken);
        activeStations.observe(getViewLifecycleOwner(), this::handleStations);
    }

    private void handleStations(List<DataRadioStation> radioStations) {
        if (!isAdded() || getView() == null || stationListAdapter == null) {
            return;
        }
        showLoading(false);

        if (radioStations == null || radioStations.isEmpty()) {
            onEmptyResult(false);
            return;
        }

        List<DataRadioStation> stations = toDataStations(radioStations, isShowingBrokenStations());
        if (stations.isEmpty()) {
            onEmptyResult(true);
            return;
        }

        stationListAdapter.updateList(null, stations);
        showContent(true);
    }

    @Override
    public void search(StationsFilter.SearchStyle searchStyle, String query) {
        lastSearchStyle = searchStyle;
        lastSearchQuery = query;

        if (query == null || query.isEmpty()) {
            loadData();
            return;
        }
        if (!isAdded() || getView() == null || stationListAdapter == null) {
            return;
        }

        showLoading(true);

        LiveData<List<DataRadioStation>> results = createSearchQuery(searchStyle, query);
        // 重复搜索时先解绑上一次查询，避免 Observer 在页面存活期间不断叠加
        if (activeSearchResults != null) {
            activeSearchResults.removeObservers(getViewLifecycleOwner());
        }
        if (activeStations != null) {
            activeStations.removeObservers(getViewLifecycleOwner());
            activeStations = null;
        }
        activeSearchResults = results;
        activeSearchResults.observe(getViewLifecycleOwner(), this::handleSearchResults);
    }

    private LiveData<List<DataRadioStation>> createSearchQuery(StationsFilter.SearchStyle searchStyle, String query) {
        switch (searchStyle) {
            case ByTagExact:
                return repository.searchStationsByTags(query);
            case ByCountryCodeExact:
                return repository.searchStationsByCountry(query);
            case ByLanguageExact:
                return repository.searchStationsByLanguage(query);
            case ByName:
            default:
                return repository.searchStationsByName(query);
        }
    }

    private void handleSearchResults(List<DataRadioStation> radioStations) {
        if (!isAdded() || getView() == null || stationListAdapter == null) {
            return;
        }
        showLoading(false);

        List<DataRadioStation> stations = radioStations == null
                ? new ArrayList<>()
                : toDataStations(radioStations, isShowingBrokenStations());

        stationListAdapter.updateList(null, stations);
        showContent(true);
    }

    private List<DataRadioStation> toDataStations(List<DataRadioStation> radioStations, boolean showBroken) {
        List<DataRadioStation> dataStations = new ArrayList<>();
        for (DataRadioStation radioStation : radioStations) {
            if (radioStation == null) {
                continue;
            }
            DataRadioStation dataStation = radioStation;
            if (dataStation != null && (showBroken || dataStation.Working)) {
                dataStations.add(dataStation);
            }
        }
        return dataStations;
    }

    private boolean isShowingBrokenStations() {
        return PreferenceManager.getDefaultSharedPreferences(requireContext())
                .getBoolean("show_broken", false);
    }

    private void showLoading(boolean show) {
        if (recyclerViewStations == null) {
            return;
        }
        if (show) {
            recyclerViewStations.setVisibility(View.GONE);
            if (layoutError != null) {
                layoutError.setVisibility(View.GONE);
            }
            if (swiperefresh != null) {
                swiperefresh.setRefreshing(true);
            }
        } else if (swiperefresh != null) {
            swiperefresh.setRefreshing(false);
        }
    }

    protected void showContent(boolean show) {
        showLoading(false);
        if (recyclerViewStations == null || layoutError == null) {
            return;
        }
        recyclerViewStations.setVisibility(show ? View.VISIBLE : View.GONE);
        layoutError.setVisibility(show ? View.GONE : View.VISIBLE);
    }

    protected void showError(String message) {
        showLoading(false);
        if (recyclerViewStations == null || layoutError == null) {
            return;
        }
        recyclerViewStations.setVisibility(View.GONE);
        layoutError.setVisibility(View.VISIBLE);

        if (textErrorMessage != null && message != null) {
            textErrorMessage.setText(message);
        }
        if (btnRetry != null) {
            btnRetry.setOnClickListener(v -> {
                layoutError.setVisibility(View.GONE);
                loadData();
            });
        }
    }
}
