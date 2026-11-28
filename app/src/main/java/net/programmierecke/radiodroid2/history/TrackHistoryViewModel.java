package net.programmierecke.radiodroid2.history;

import android.app.Application;

import androidx.annotation.Nullable;
import androidx.arch.core.util.Function;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Transformations;
import androidx.paging.PagingData;
import androidx.paging.PagingLiveData;

import net.programmierecke.radiodroid2.RadioDroidApp;

public class TrackHistoryViewModel extends AndroidViewModel {
    private final TrackHistoryRepository repository;

    private final MutableLiveData<String> stationUuidLiveData = new MutableLiveData<>();
    private final LiveData<PagingData<TrackHistoryEntry>> stationHistoryPaged;
    private final LiveData<PagingData<TrackHistoryEntry>> allHistoryPaged;

    public TrackHistoryViewModel(Application application) {
        super(application);

        RadioDroidApp radioDroidApp = getApplication();
        repository = radioDroidApp.getTrackHistoryRepository();

        // 分页流必须 cachedIn：Activity 重建（切换收藏视图、旋转屏幕、切换主题等）后，
        // LiveData 会把上一次的 PagingData 再次下发给新的视图观察者，未缓存的 PagingData
        // 被第二次 submitData 收集时会抛 "Attempt to collect twice from pageEventFlow"。
        // 以 ViewModel 为作用域缓存后，同一 PagingData 可被多次收集。
        allHistoryPaged = PagingLiveData.cachedIn(repository.getAllHistoryPaged(), this);

        stationHistoryPaged = PagingLiveData.cachedIn(
                Transformations.switchMap(stationUuidLiveData,
                        new Function<String, LiveData<PagingData<TrackHistoryEntry>>>() {
                            @Override
                            public LiveData<PagingData<TrackHistoryEntry>> apply(@Nullable String stationUuid) {
                                return repository.getStationHistoryPaged(stationUuid);
                            }
                        }),
                this);
    }

    public LiveData<PagingData<TrackHistoryEntry>> getAllHistoryPaged() {
        return allHistoryPaged;
    }

    public LiveData<PagingData<TrackHistoryEntry>> getStationHistoryPaged() {
        return stationHistoryPaged;
    }

    public void setStationUuid(String stationUuid) {
        stationUuidLiveData.setValue(stationUuid);
    }
}
