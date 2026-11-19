package net.programmierecke.radiodroid2.station;

import androidx.lifecycle.LiveData;

import net.programmierecke.radiodroid2.R;

import java.util.List;

public class FragmentTopVote extends FragmentStationListBase {

    @Override
    protected LiveData<List<DataRadioStation>> createStationsQuery(boolean showBroken) {
        return repository.getTopVoteStationsAll();
    }

    @Override
    protected void onEmptyResult(boolean allFilteredOut) {
        showError(getString(allFilteredOut
                ? R.string.error_no_valid_top_vote_data
                : R.string.error_no_top_vote_data));
    }
}
