package net.programmierecke.radiodroid2.station;

import androidx.lifecycle.LiveData;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.database.RadioStation;

import java.util.ArrayList;
import java.util.List;

public class FragmentRecentlyChanged extends FragmentStationListBase {

    @Override
    protected LiveData<List<RadioStation>> createStationsQuery(boolean showBroken) {
        return showBroken
                ? repository.getRecentlyChangedStationsAll()
                : repository.getRecentlyChangedWorkingStationsAll();
    }

    @Override
    protected void onEmptyResult(boolean allFilteredOut) {
        // 没有最近更新数据时展示一行占位提示，而不是整页错误
        ArrayList<DataRadioStation> stations = new ArrayList<>();
        DataRadioStation emptyMessage = new DataRadioStation();
        emptyMessage.Name = getString(R.string.no_recently_updated_stations);
        emptyMessage.HomePageUrl = getString(R.string.db_update_incomplete_hint);
        stations.add(emptyMessage);

        stationListAdapter.updateList(null, stations);
        showContent(true);
    }
}
