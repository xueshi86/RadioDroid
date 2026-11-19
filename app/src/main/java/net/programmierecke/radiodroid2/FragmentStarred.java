package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.floatingactionbutton.FloatingActionButton;

import android.util.DisplayMetrics;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import net.programmierecke.radiodroid2.station.ItemAdapterStation;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.ItemAdapterIconOnlyStation;
import net.programmierecke.radiodroid2.interfaces.IAdapterRefreshable;
import net.programmierecke.radiodroid2.station.StationActions;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Observable;
import java.util.Observer;

public class FragmentStarred extends Fragment implements IAdapterRefreshable, Observer {
    private static final String TAG = "FragmentStarred";

    private static final String PREF_SORT_MODE = "favorites_sort_mode";
    private static final String PREF_SORT_ASCENDING = "favorites_sort_ascending";
    static final int SORT_NONE = 0;
    static final int SORT_NAME = 1;
    static final int SORT_CLICK_COUNT = 2;
    static final int SORT_VOTES = 3;
    static final int SORT_RECENT = 4;

    private RecyclerView rvStations;
    private FloatingActionButton fabScrollToTop;
    private View layoutEmptyStarred;

    private FavouriteManager favouriteManager;
    private int currentSortMode = SORT_NONE;
    private boolean sortAscending = true;

    int getCurrentSortMode() {
        return currentSortMode;
    }

    boolean isSortAscending() {
        return sortAscending;
    }

    void setSortMode(int mode) {
        if (currentSortMode == mode && mode != SORT_NONE) {
            sortAscending = !sortAscending;
        } else {
            currentSortMode = mode;
            sortAscending = true;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getContext());
        prefs.edit()
                .putInt(PREF_SORT_MODE, currentSortMode)
                .putBoolean(PREF_SORT_ASCENDING, sortAscending)
                .apply();
        RefreshListGui();
    }

    /**
     * 排序状态下开始手动拖拽时，将当前显示顺序（排序副本）固化到底层收藏列表，
     * 并切换为"自定义顺序"，使拖拽即时生效且不被重新排序覆盖。
     * 注意：这里拿到的是显示列表的副本，底层列表与适配器各自维护顺序，
     * 拖拽时的移动由 adapter.onMoved 同步到显示列表（避免共享可变列表破坏 DiffUtil 基线）。
     */
    private void bakeDisplayedOrderAsCustomOrder() {
        RecyclerView.Adapter<?> adapter = rvStations.getAdapter();
        if (adapter instanceof ItemAdapterStation) {
            List<DataRadioStation> displayed = ((ItemAdapterStation) adapter).getDisplayedStations();
            if (displayed != null) {
                favouriteManager.listStations = new java.util.concurrent.CopyOnWriteArrayList<>(displayed);
            }
        }
        currentSortMode = SORT_NONE;
        PreferenceManager.getDefaultSharedPreferences(getContext())
                .edit().putInt(PREF_SORT_MODE, SORT_NONE).apply();
    }

    void onStationClick(DataRadioStation theStation) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) getActivity().getApplication();
        // 点播时显式绑定收藏列表（Issue #57）：收藏列表里可能残留从历史/搜索结果收藏进来的
        // 电台对象，其 queue 仍指向播放历史，会导致方向键按历史顺序切换
        theStation.queue = favouriteManager;
        Utils.showPlaySelection(radioDroidApp, theStation, getActivity().getSupportFragmentManager());
    }

    public void RefreshListGui() {
        if (BuildConfig.DEBUG) Log.d(TAG, "refreshing the stations list.");

        ItemAdapterStation adapter = (ItemAdapterStation) rvStations.getAdapter();
        if (adapter == null) return;

        if (BuildConfig.DEBUG) Log.d(TAG, "stations count:" + favouriteManager.listStations.size());

        List<DataRadioStation> stations;
        if (currentSortMode != SORT_NONE) {
            stations = getSortedStations();
        } else {
            stations = favouriteManager.listStations;
        }

        adapter.updateList(this, stations);
        updateEmptyState(stations == null || stations.isEmpty());
    }

    /**
     * 空态视图（UI 审查 P0-3）：无收藏时显示引导文案，避免静默空白。
     */
    private void updateEmptyState(boolean empty) {
        if (layoutEmptyStarred != null) {
            layoutEmptyStarred.setVisibility(empty ? View.VISIBLE : View.GONE);
        }
        if (fabScrollToTop != null && empty) {
            fabScrollToTop.setVisibility(View.GONE);
        }
    }

    private List<DataRadioStation> getSortedStations() {
        List<DataRadioStation> sorted = new java.util.ArrayList<>(favouriteManager.listStations);
        Comparator<DataRadioStation> comparator = null;

        switch (currentSortMode) {
            case SORT_NAME:
                comparator = Comparator.comparing(s -> s.Name == null ? "" : s.Name.toLowerCase());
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

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {

        RadioDroidApp radioDroidApp = null;
        if (getActivity() != null) {
            radioDroidApp = (RadioDroidApp) getActivity().getApplication();
        }

        if (radioDroidApp == null) {
            Log.e(TAG, "Cannot get RadioDroidApp, Activity is null");
            return new View(getContext());
        }

        favouriteManager = radioDroidApp.getFavouriteManager();
        favouriteManager.addObserver(this);

        // 收藏夹为本地数据，使用无 SwipeRefreshLayout 容器的专用布局，
        // 避免下拉刷新容器拦截长按向下拖拽手势
        View view = inflater.inflate(R.layout.fragment_stations_starred, container, false);
        rvStations = (RecyclerView) view.findViewById(R.id.recyclerViewStations);
        fabScrollToTop = view.findViewById(R.id.fabScrollToTop);
        layoutEmptyStarred = view.findViewById(R.id.layoutEmptyStarred);
        rvStations.setAdapter(null);

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getContext());
        currentSortMode = prefs.getInt(PREF_SORT_MODE, SORT_NONE);
        sortAscending = prefs.getBoolean(PREF_SORT_ASCENDING, true);

        return view;
    }

    @Override
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);

        if (getActivity() != null) {
            ItemAdapterStation adapter;
            SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(getContext());
            if (sharedPref.getBoolean("load_icons", false) && sharedPref.getBoolean("icons_only_favorites_style", false)) {
                adapter = new ItemAdapterIconOnlyStation(getActivity(), R.layout.list_item_icon_only_station);
                Context ctx = getContext();
                DisplayMetrics displayMetrics = ctx.getResources().getDisplayMetrics();
                int itemWidth = (int) ctx.getResources().getDimension(R.dimen.regular_style_icon_container_width);
                int noOfColumns = displayMetrics.widthPixels / itemWidth;
                rvStations.setAdapter(adapter);
                rvStations.setLayoutManager(new GridLayoutManager(ctx, noOfColumns));
                ((ItemAdapterIconOnlyStation)adapter).enableItemMove(rvStations);
            } else {
                adapter = new ItemAdapterStation(getActivity(), R.layout.list_item_station);
                LinearLayoutManager llm = new LinearLayoutManager(getContext());
                llm.setOrientation(RecyclerView.VERTICAL);
                rvStations.setAdapter(adapter);
                rvStations.setLayoutManager(llm);
                adapter.enableItemMoveAndRemoval(rvStations);
            }

            adapter.setStationActionsListener(new ItemAdapterStation.StationActionsListener() {
                @Override
                public void onStationClick(DataRadioStation station, int pos) {
                    FragmentStarred.this.onStationClick(station);
                }

                @Override
                public void onStationSwiped(final DataRadioStation station) {
                    if (getContext() != null && rvStations != null) {
                        StationActions.removeFromFavourites(getContext(), rvStations, rvStations, station);
                    }
                }

                @Override
                public void onStationMoved(int from, int to) {
                    // 排序状态下拖拽：先把当前显示顺序固化为自定义顺序，再执行移动
                    if (currentSortMode != SORT_NONE) {
                        bakeDisplayedOrderAsCustomOrder();
                    }
                    favouriteManager.moveWithoutNotify(from, to);
                }

                @Override
                public void onStationMoveFinished() {
                    if (getView() != null) {
                        getView().post(() -> {
                            favouriteManager.Save();
                            favouriteManager.notifyObservers();
                        });
                    }
                }
            });

            rvStations.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    if (fabScrollToTop != null) {
                        fabScrollToTop.setVisibility(recyclerView.canScrollVertically(-1) ? View.VISIBLE : View.GONE);
                    }
                }
            });

            if (fabScrollToTop != null) {
                fabScrollToTop.setOnClickListener(v -> {
                    if (rvStations != null) {
                        rvStations.smoothScrollToPosition(0);
                    }
                });
            }

            if (favouriteManager.listStations.size() > 0) {
                if (getActivity() instanceof ActivityMain) {
                    ((ActivityMain) getActivity()).invalidateOptionsMenu();
                }
            }
            RefreshListGui();
        } else {
            Log.e(TAG, "Activity is null in onActivityCreated, cannot initialize adapter");
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (rvStations != null) {
            RefreshListGui();
        }
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);

        // 全屏播放器展开时主内容区被 hide()、收起时再 show()，而 hide/show 不会触发
        // onResume，所以列表隐藏期间若数据被重建、或首次渲染时收藏尚未加载完，
        // 重新回到列表页就会看到一片空白。这里每次重新显示都按当前数据重绘一次。
        if (!hidden && rvStations != null) {
            RefreshListGui();
        }
    }

    @Override
    public void onDestroyView() {
        if (rvStations != null) {
            rvStations.setAdapter(null);
        }
        super.onDestroyView();
        if (favouriteManager != null) {
            favouriteManager.deleteObserver(this);
        }
        rvStations = null;
        fabScrollToTop = null;
        layoutEmptyStarred = null;
    }

    @Override
    public void update(Observable o, Object arg) {
        if (getActivity() instanceof ActivityMain) {
            ((ActivityMain) getActivity()).invalidateOptionsMenu();
        }
        RefreshListGui();
    }
}
