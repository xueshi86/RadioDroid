package net.programmierecke.radiodroid2.station;

import androidx.lifecycle.LiveData;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.database.RadioStation;

import java.util.List;

public class FragmentTopClick extends FragmentStationListBase {

    @Override
    protected LiveData<List<RadioStation>> createStationsQuery(boolean showBroken) {
        return repository.getTopClickStationsAll();
    }

    @Override
    protected void onEmptyResult(boolean allFilteredOut) {
        showError(getString(allFilteredOut
                ? R.string.error_no_valid_top_click_data
                : R.string.error_no_top_click_data));
    }
}
