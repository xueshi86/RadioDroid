package net.programmierecke.radiodroid2.history;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.paging.DataSource;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Update;

import java.util.Date;
import java.util.List;

@Dao
public interface TrackHistoryDao {
    @Insert
    void insert(TrackHistoryEntry historyEntry);

    @Update
    void update(TrackHistoryEntry historyEntry);

    // Ordering by id because time is not really reliable for ordering - user can set it to whatever
    // they want.
    @Query("SELECT * from track_history ORDER BY uid DESC")
    LiveData<List<TrackHistoryEntry>> getAllHistory();

    @Query("SELECT * FROM track_history ORDER BY uid DESC")
    DataSource.Factory<Integer, TrackHistoryEntry> getAllHistoryPositional();

    @Query("SELECT * FROM track_history WHERE station_uuid = :stationUuid ORDER BY uid DESC")
    DataSource.Factory<Integer, TrackHistoryEntry> getStationHistoryPositional(String stationUuid);

    @Query("SELECT * FROM track_history ORDER BY uid DESC LIMIT 1")
    TrackHistoryEntry getLastInsertedHistoryItem();

    /**
     * 查找覆盖指定时刻的曲目历史条目（用于反查录音录制时所播放的电台）。
     * end_time 为 0 表示该条目仍在进行中。
     */
    @Query("SELECT * FROM track_history WHERE start_time <= :time AND (end_time >= :time OR end_time = 0) ORDER BY uid DESC LIMIT 1")
    TrackHistoryEntry getHistoryCoveringTime(Date time);

    @Query("UPDATE track_history SET end_time = :time WHERE end_time = 0")
    void setCurrentPlayingTrackEndTime(Date time);

    @Query("UPDATE track_history SET end_time = start_time + :deltaSeconds WHERE end_time = 0")
    void setLastHistoryItemEndTimeRelative(int deltaSeconds);

    @Query("UPDATE track_history SET art_url = :artUrl WHERE uid = :id")
    void setTrackArtUrl(int id, @NonNull String artUrl);

    @Query("DELETE FROM track_history WHERE uid < (SELECT MIN(uid) FROM (SELECT uid FROM track_history ORDER BY uid DESC LIMIT :limit))")
    void truncateHistory(int limit);

    /**
     * 电台 UUID 变化（数据库重建）时，把旧 UUID 下的曲目历史迁移到新 UUID，
     * 否则「本台历史」与录音归属反查会丢失这些记录。
     */
    @Query("UPDATE track_history SET station_uuid = :newUuid WHERE station_uuid = :oldUuid")
    void migrateStationUuid(String oldUuid, String newUuid);

    @Query("DELETE FROM track_history")
    void deleteHistory();
}
