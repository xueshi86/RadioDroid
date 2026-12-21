package net.programmierecke.radiodroid2;

import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;


import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Observer;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import net.programmierecke.radiodroid2.adapters.ItemAdapterStatistics;
import net.programmierecke.radiodroid2.data.DataStatistics;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.interfaces.IFragmentRefreshable;

import java.util.ArrayList;
import java.util.List;

public class FragmentServerInfo extends Fragment implements IFragmentRefreshable {
    private static final String TAG = "FragmentServerInfo";
    private ItemAdapterStatistics itemAdapterStatistics;
    private RadioStationRepository repository;

    @Nullable
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.layout_statistics,null);

        if (itemAdapterStatistics == null) {
            itemAdapterStatistics = new ItemAdapterStatistics(getActivity(), R.layout.list_item_statistic);
        }

        ListView lv = (ListView)view.findViewById(R.id.listViewStatistics);
        lv.setAdapter(itemAdapterStatistics);

        // 初始化仓库
        if (getContext() != null) {
            repository = RadioStationRepository.getInstance(getContext());
            loadLocalStatistics();
        }

        return view;
    }

    private void loadLocalStatistics() {
        if (repository == null) {
            Log.e(TAG, "Repository is null, cannot load statistics");
            return;
        }

        // 统计页面统一显示本地数据库的三个口径数字：全部（含损坏）、未损坏、损坏。
        // 线上 /json/stats 不返回 stations_working 字段，无法提供一致的三数字，
        // 故不使用 ServerStatistics，直接读取本地库（本地库为全量镜像，三数字即实际状态）。
        // 收藏数在进入方法时取好，避免后台线程访问已 detach 的 Fragment。
        final RadioDroidApp app = getActivity() == null
                ? null
                : (RadioDroidApp) getActivity().getApplication();
        // 备注数量在主线程读取，避免后台线程与备注编辑同时访问 JSONObject（Issue #64）
        final int noteCount = app == null || app.getStationNoteManager() == null
                ? 0
                : app.getStationNoteManager().count();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    // 获取所有统计数据
                    final int totalCount = repository.getStationCountSync();
                    final int workingCount = repository.getWorkingStationCountSync();
                    final int brokenCount = repository.getBrokenStationCountSync();

                    // 用户收藏数（本地保存列表的长度，Issue #56）
                    final int favouriteCount = app == null ? 0 : app.getFavouriteManager().size();

                    // 在主线程更新UI
                    if (getActivity() != null) {
                        getActivity().runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                updateStatisticsUI(totalCount, workingCount, brokenCount, favouriteCount, noteCount);
                            }
                        });
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error loading statistics", e);
                }
            }
        }).start();
    }
    
    private void updateStatisticsUI(int totalCount, int workingCount, int brokenCount, int favouriteCount, int noteCount) {
        // 创建统计数据
        ArrayList<DataStatistics> statistics = new ArrayList<>();
        
        // 全部电台数（含损坏）
        DataStatistics totalStations = new DataStatistics();
        totalStations.Name = getString(R.string.statistics_total_stations);
        totalStations.Value = String.valueOf(totalCount);
        statistics.add(totalStations);
            
        // 未损坏电台数
        DataStatistics workingStations = new DataStatistics();
        workingStations.Name = getString(R.string.statistics_working_stations);
        workingStations.Value = String.valueOf(workingCount);
        statistics.add(workingStations);
            
        // 损坏电台数
        DataStatistics brokenStations = new DataStatistics();
        brokenStations.Name = getString(R.string.statistics_broken_stations);
        brokenStations.Value = String.valueOf(brokenCount);
        statistics.add(brokenStations);

        // 用户收藏的电台数（Issue #56）
        DataStatistics favouriteStations = new DataStatistics();
        favouriteStations.Name = getString(R.string.statistics_favourite_stations);
        favouriteStations.Value = String.valueOf(favouriteCount);
        statistics.add(favouriteStations);

        // 用户添加备注的电台数（Issue #64）
        DataStatistics noteStations = new DataStatistics();
        noteStations.Name = getString(R.string.statistics_note_stations);
        noteStations.Value = String.valueOf(noteCount);
        statistics.add(noteStations);
            
        // 更新UI
        itemAdapterStatistics.clear();
        for (DataStatistics item : statistics) {
            itemAdapterStatistics.add(item);
        }
            
        Log.d(TAG, "Loaded statistics: " + totalCount + " total stations, " + workingCount + " working, " + brokenCount + " broken, " + favouriteCount + " favourite, " + noteCount + " with notes");
    }



    @Override
    public void Refresh() {
        loadLocalStatistics();
    }
}
