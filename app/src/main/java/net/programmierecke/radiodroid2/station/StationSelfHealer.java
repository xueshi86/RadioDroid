package net.programmierecke.radiodroid2.station;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import android.util.Log;

import net.programmierecke.radiodroid2.ListenStatsManager;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.database.RadioStationRepository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 启动自愈：检查以 UUID 为键的本地数据是否指向了已失效的电台 UUID。
 *
 * <p>收藏/历史的 UUID 由 {@link StationIdentityResolver} 在加载时自行处理；本类补充覆盖
 * 那些「不在收藏/历史里」的数据。可用的身份线索按可靠程度排列：</p>
 * <ol>
 *     <li>备注自身记录的名称/流地址（新版本保存备注时写入）；</li>
 *     <li>收听统计里保存的电台名称；</li>
 *     <li>闹钟里保存的完整电台对象（名称 + 流地址）。</li>
 * </ol>
 *
 * <p>只有 {@link StationIdentityResolver} 能可靠匹配到当前数据库中的同一电台时才会迁移，
 * 匹配不到的数据保持原样，不会被删除。</p>
 */
public final class StationSelfHealer {
    private static final String TAG = "StationSelfHealer";
    private static final String ALARM_IDS_KEY = "alarm.ids";
    private static final String ALARM_STATION_KEY = "alarm.%s.station";

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private StationSelfHealer() {
    }

    /** 在后台线程执行一次自愈；同一时刻只允许一个实例运行。 */
    public static void healAsync(Context context) {
        final Context appContext = context.getApplicationContext();
        if (!RUNNING.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            try {
                int migrated = heal(appContext);
                if (migrated > 0) {
                    Log.i(TAG, "self-heal migrated " + migrated + " station uuids");
                }
            } catch (Exception e) {
                Log.w(TAG, "self-heal failed", e);
            } finally {
                RUNNING.set(false);
            }
        }, "station-self-heal").start();
    }

    /** @return 实际迁移的电台数量 */
    static int heal(Context context) {
        RadioStationRepository repository = RadioStationRepository.getInstance(context);
        if (repository.getStationCountSync() == 0) {
            // 数据库尚未同步，无法判断 UUID 是否仍有效
            return 0;
        }

        RadioDroidApp app = context instanceof RadioDroidApp ? (RadioDroidApp) context : null;
        StationNoteManager noteManager = app != null ? app.getStationNoteManager() : null;
        ListenStatsManager statsManager = app != null ? app.getListenStatsManager() : null;

        Map<String, DataRadioStation> hints = new LinkedHashMap<>();

        // 1) 有备注的电台：UUID 仍有效时顺手补记身份，失效时用已记录的身份或别名找回
        if (noteManager != null) {
            List<String> noteUuids = noteManager.getNoteUuids();
            for (String uuid : noteUuids) {
                DataRadioStation current = repository.getStationByUuid(uuid);
                if (current != null) {
                    noteManager.rememberStation(current);
                    continue;
                }
                DataRadioStation identity = noteManager.getIdentity(uuid);
                if (identity != null) {
                    hints.put(uuid, identity);
                } else {
                    hints.put(uuid, buildStation(uuid, null, null));
                }
            }
        }

        // 2) 收听统计：条目自带电台名称，可作为名称回查的线索
        if (statsManager != null) {
            for (ListenStatsManager.Entry entry : statsManager.getEntriesSortedByTime()) {
                if (entry.stationUuid == null || entry.stationUuid.isEmpty()
                        || hints.containsKey(entry.stationUuid)) {
                    continue;
                }
                if (repository.getStationByUuid(entry.stationUuid) != null) {
                    continue;
                }
                hints.put(entry.stationUuid, buildStation(entry.stationUuid, entry.stationName, null));
            }
        }

        // 3) 闹钟：保存了完整电台对象，名称与流地址都可用于回查
        addAlarmHints(context, repository, hints);

        int migrated = 0;
        for (Map.Entry<String, DataRadioStation> entry : hints.entrySet()) {
            DataRadioStation hint = entry.getValue();
            DataRadioStation details = StationIdentityResolver.resolve(context, repository, hint);
            if (details == null || !StationIdentityResolver.hasText(details.StationUuid)
                    || details.StationUuid.equals(entry.getKey())) {
                continue;
            }
            StationDataMigrator.migrateUuid(context, entry.getKey(), details.StationUuid);
            migrated++;
        }
        return migrated;
    }

    private static void addAlarmHints(Context context, RadioStationRepository repository,
                                      Map<String, DataRadioStation> hints) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String ids = prefs.getString(ALARM_IDS_KEY, "");
        if (ids == null || ids.isEmpty()) {
            return;
        }
        for (String id : ids.split(",")) {
            if (id.trim().isEmpty()) {
                continue;
            }
            String stationJson = prefs.getString(String.format(ALARM_STATION_KEY, id.trim()), null);
            if (stationJson == null) {
                continue;
            }
            try {
                DataRadioStation station = DataRadioStation.DecodeJsonSingle(stationJson);
                if (station == null || !StationIdentityResolver.hasText(station.StationUuid)
                        || hints.containsKey(station.StationUuid)) {
                    continue;
                }
                if (repository.getStationByUuid(station.StationUuid) != null) {
                    continue;
                }
                hints.put(station.StationUuid, station);
            } catch (Exception e) {
                Log.w(TAG, "invalid alarm station json for alarm " + id, e);
            }
        }
    }

    private static DataRadioStation buildStation(String uuid, String name, String url) {
        DataRadioStation station = new DataRadioStation();
        station.StationUuid = uuid;
        station.Name = name != null ? name : "";
        station.StreamUrl = url != null ? url : "";
        return station;
    }
}
