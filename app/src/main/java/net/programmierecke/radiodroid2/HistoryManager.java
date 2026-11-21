package net.programmierecke.radiodroid2;

import android.content.Context;

import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationDataMigrator;
import net.programmierecke.radiodroid2.station.StationIdentityResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public class HistoryManager extends StationSaveManager{
    // 历史上限：只记录最近播放过的不同电台，超出后裁剪最旧记录
    private static final int MAXSIZE = 100;

    @Override
    protected String getSaveId(){
        return "history";
    }

    public HistoryManager(Context ctx) {
        super(ctx);
    }

    @Override
    public void add(DataRadioStation station){
        DataRadioStation stationFromHistory = getById(station.StationUuid);
        if (stationFromHistory != null) {
            listStations.remove(stationFromHistory);
            listStations.add(0, stationFromHistory);
            Save();
            return;
        }

        cutList(MAXSIZE - 1);
        super.addFront(station);
    }

    /**
     * 合并导入历史（设置备份文件中的播放历史）：
     * - 同一电台只保留一条记录，本地已有（视为较新）时保留本地，不重复追加；
     * - 导入文件内部重复出现的同一电台只保留首次出现的一条；
     * - 当前电台数据库中已不存在的电台直接丢弃，不并入历史；
     * - 合并后仍遵守历史条数上限。
     * 本地数据库尚未同步（0 条）时无法判断电台是否存在，此时不做丢弃，避免误删全部历史。
     */
    @Override
    public boolean mergeMultiple(List<DataRadioStation> stations) {
        if (stations == null || stations.isEmpty()) {
            return false;
        }

        RadioStationRepository repository = RadioStationRepository.getInstance(context);
        boolean canValidate = repository.getStationCountSync() > 0;
        List<DataRadioStation> importable = new ArrayList<>();
        for (DataRadioStation station : stations) {
            if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
                continue;
            }
            if (canValidate) {
                // UUID 可能因数据库重建而失效：按别名/名称/流地址找回当前电台，丢弃真正不存在的条目
                DataRadioStation current = StationIdentityResolver.resolve(context, repository, station);
                if (current == null) {
                    continue;
                }
                if (!station.StationUuid.equals(current.StationUuid)) {
                    StationDataMigrator.migrateUuid(context, station.StationUuid, current.StationUuid);
                    station.StationUuid = current.StationUuid;
                }
            }
            importable.add(station);
        }

        if (importable.isEmpty()) {
            return false;
        }

        if (!super.mergeMultiple(importable)) {
            return false;
        }
        if (listStations.size() > MAXSIZE) {
            cutList(MAXSIZE);
            SaveBlocking();
            notifyAllListeners();
        }
        return true;
    }

    private void cutList(int count){
        if (listStations.size() > count){
            listStations = new CopyOnWriteArrayList<>(listStations.subList(0, count));
        }
    }
}
