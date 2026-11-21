package net.programmierecke.radiodroid2.database;

import androidx.lifecycle.LiveData;
import androidx.paging.DataSource;
import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Transaction;
import androidx.room.Update;

import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.util.List;

@Dao
public interface RadioStationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertAll(List<DataRadioStation> stations);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insert(DataRadioStation station);

    @Update
    void update(DataRadioStation station);

    // 播放点击上报成功后本地计数 +1，并刷新 lastclicktime
    @Query("UPDATE radio_stations SET clickcount = clickcount + 1, lastclicktime = :now WHERE station_uuid = :uuid")
    void incrementClickCount(String uuid, String now);

    @Delete
    void delete(DataRadioStation station);

    @Query("DELETE FROM radio_stations")
    void deleteAll();

    @Query("SELECT COUNT(*) FROM radio_stations")
    int getCount();

    @Query("SELECT * FROM radio_stations ORDER BY name ASC LIMIT 1000")
    LiveData<List<DataRadioStation>> getAllStationsByName();

    @Query("SELECT * FROM radio_stations ORDER BY clickcount DESC")
    LiveData<List<DataRadioStation>> getAllStationsByClickCount();

    @Query("SELECT * FROM radio_stations WHERE lastcheckok = 1 ORDER BY RANDOM() LIMIT 1")
    DataRadioStation getRandomStationSync();


    @Query("SELECT * FROM radio_stations ORDER BY clickcount DESC LIMIT 1000")
    LiveData<List<DataRadioStation>> getStationsByClickCount();

    @Query("SELECT * FROM radio_stations ORDER BY clickcount DESC LIMIT :limit")
    LiveData<List<DataRadioStation>> getTopClickStations(int limit);

    @Query("SELECT * FROM radio_stations ORDER BY clickcount DESC LIMIT 1000")
    LiveData<List<DataRadioStation>> getTopClickStationsAll();

    @Query("SELECT * FROM radio_stations ORDER BY votes DESC LIMIT 1000")
    LiveData<List<DataRadioStation>> getStationsByVotes();

    @Query("SELECT * FROM radio_stations ORDER BY votes DESC LIMIT :limit")
    LiveData<List<DataRadioStation>> getTopVoteStations(int limit);

    @Query("SELECT * FROM radio_stations ORDER BY votes DESC LIMIT 1000")
    LiveData<List<DataRadioStation>> getTopVoteStationsAll();

    @Query("SELECT * FROM radio_stations ORDER BY lastchangetime DESC LIMIT 1000")
    LiveData<List<DataRadioStation>> getStationsByLastChangeTime();

    @Query("SELECT * FROM radio_stations ORDER BY lastchangetime DESC LIMIT :limit")
    LiveData<List<DataRadioStation>> getRecentlyChangedStations(int limit);

    @Query("SELECT * FROM radio_stations ORDER BY lastchangetime DESC LIMIT 1000")
    LiveData<List<DataRadioStation>> getRecentlyChangedStationsAll();

    @Query("SELECT * FROM radio_stations WHERE lastcheckok = 1 ORDER BY lastchangetime DESC LIMIT :limit")
    LiveData<List<DataRadioStation>> getRecentlyChangedWorkingStations(int limit);

    @Query("SELECT * FROM radio_stations WHERE lastcheckok = 1 ORDER BY lastchangetime DESC LIMIT 1000")
    LiveData<List<DataRadioStation>> getRecentlyChangedWorkingStationsAll();

    @Query("SELECT * FROM radio_stations ORDER BY lastclicktime DESC LIMIT :limit")
    LiveData<List<DataRadioStation>> getRecentlyPlayedStations(int limit);

    @Query("SELECT DISTINCT country FROM radio_stations WHERE country != '' ORDER BY country ASC")
    LiveData<List<String>> getAllCountries();
    
    @Query("SELECT DISTINCT country FROM radio_stations WHERE country != '' ORDER BY country ASC")
    List<String> getAllCountriesSync();

    @Query("SELECT * FROM radio_stations WHERE country = :country ORDER BY clickcount DESC LIMIT 500")
    LiveData<List<DataRadioStation>> getStationsByCountry(String country);

    @Query("SELECT DISTINCT language FROM radio_stations WHERE language != '' ORDER BY language ASC")
    LiveData<List<String>> getAllLanguages();
    
    @Query("SELECT DISTINCT language FROM radio_stations WHERE language != '' ORDER BY language ASC")
    List<String> getAllLanguagesSync();

    @Query("SELECT * FROM radio_stations WHERE language = :language ORDER BY clickcount DESC LIMIT 500")
    LiveData<List<DataRadioStation>> getStationsByLanguage(String language);

    @Query("SELECT * FROM radio_stations WHERE language = :language OR language LIKE :language || ',%' OR language LIKE '%,' || :language OR language LIKE '%,' || :language || ',%' ORDER BY clickcount DESC")
    LiveData<List<DataRadioStation>> getStationsByLanguageAll(String language);

    @Query("SELECT * FROM radio_stations WHERE language = :language ORDER BY clickcount DESC LIMIT :limit")
    LiveData<List<DataRadioStation>> getStationsByLanguageWithLimit(String language, int limit);
    
    @Query("SELECT * FROM radio_stations WHERE language = :language AND UPPER(countrycode) = UPPER(:countryCode) ORDER BY clickcount DESC LIMIT :limit")
    LiveData<List<DataRadioStation>> getStationsByLanguageAndCountry(String language, String countryCode, int limit);
    
    // language 字段是 "english,german" 这类逗号分隔英文全名，本地分类按系统语言降级时
    // 需按逗号分词匹配（= 精确匹配多语言字段会恒为空），与 getStationCountByTagSync 的 tags 模式一致
    @Query("SELECT * FROM radio_stations WHERE (language = :language OR language LIKE :language || ',%' OR language LIKE '%,' || :language OR language LIKE '%,' || :language || ',%') AND UPPER(countrycode) = UPPER(:countryCode) ORDER BY clickcount DESC")
    LiveData<List<DataRadioStation>> getStationsByLanguageAndCountry(String language, String countryCode);
    
    @Query("SELECT * FROM radio_stations WHERE UPPER(countrycode) = UPPER(:countryCode) ORDER BY clickcount DESC LIMIT :limit")
    LiveData<List<DataRadioStation>> getStationsByCountryWithLimit(String countryCode, int limit);

    @Query("SELECT * FROM radio_stations WHERE UPPER(countrycode) = UPPER(:countryCode) ORDER BY clickcount DESC")
    LiveData<List<DataRadioStation>> getStationsByCountryCodeAll(String countryCode);

    // 以下三个同步查询与"本地电台"列表页的加载链路（国家→语言→全部，点击量降序）保持一致，
    // 供无播放历史时在后台线程取"列表中第一个可播放电台"（LIMIT 与列表页最大显示数一致）。
    @Query("SELECT * FROM radio_stations WHERE countrycode = :countryCode ORDER BY clickcount DESC LIMIT 1000")
    List<DataRadioStation> getStationsByCountryCodeAllSync(String countryCode);

    // 与本地分类列表页 getStationsByLanguageAll 的分词匹配保持一致（闹钟兜底链路一致性）
    @Query("SELECT * FROM radio_stations WHERE language = :language OR language LIKE :language || ',%' OR language LIKE '%,' || :language OR language LIKE '%,' || :language || ',%' ORDER BY clickcount DESC LIMIT 1000")
    List<DataRadioStation> getStationsByLanguageAllSync(String language);

    @Query("SELECT * FROM radio_stations ORDER BY clickcount DESC LIMIT 1000")
    List<DataRadioStation> getAllStationsByClickCountSync();

    @Query("SELECT DISTINCT tags FROM radio_stations WHERE tags != ''")
    LiveData<List<String>> getAllTags();
    
    @Query("SELECT * FROM radio_stations WHERE tags LIKE '%' || :tag || '%' ORDER BY clickcount DESC LIMIT 500")
    LiveData<List<DataRadioStation>> getStationsByTag(String tag);
    
    @Query("SELECT COUNT(*) FROM radio_stations")
    int getStationCount();
    
    @Query("SELECT COUNT(*) FROM radio_stations WHERE tags LIKE '%' || :tag || '%'")
    LiveData<Integer> getStationCountByTag(String tag);
    
    @Query("SELECT COUNT(*) FROM radio_stations WHERE tags LIKE '%' || :tag || ',%' OR tags LIKE :tag || ',%' OR tags LIKE '%,' || :tag OR tags = :tag")
    int getStationCountByTagSync(String tag);
    
    // 更精确的标签查询，处理特殊字符如#
    @Query("SELECT COUNT(*) FROM radio_stations WHERE tags LIKE ',' || :tag || ',' OR tags LIKE :tag || ',%' OR tags LIKE '%,' || :tag OR tags = :tag")
    int getStationCountByTagPreciseSync(String tag);
    
    @Query("SELECT COUNT(*) FROM radio_stations WHERE country = :country")
    LiveData<Integer> getStationCountByCountry(String country);
    
    @Query("SELECT COUNT(*) FROM radio_stations WHERE country = :country")
    int getStationCountByCountrySync(String country);
    
    @Query("SELECT COUNT(*) FROM radio_stations WHERE language = :language")
    LiveData<Integer> getStationCountByLanguage(String language);
    
    @Query("SELECT COUNT(*) FROM radio_stations WHERE language = :language")
    int getStationCountByLanguageSync(String language);
    
    @Query("SELECT COUNT(*) FROM radio_stations WHERE lastcheckok = 1")
    int getWorkingStationCount();
    
    @Query("SELECT COUNT(*) FROM radio_stations WHERE lastcheckok = 0")
    int getBrokenStationCount();

    
    // 优化的查询方法 - 一次性获取所有国家及其电台数量
    @Query("SELECT country, COUNT(*) as stationCount FROM radio_stations WHERE country != '' GROUP BY country HAVING COUNT(*) > 0 ORDER BY country ASC")
    List<CountryCount> getAllCountriesWithCountSync();

    /**
     * 按 ISO 国家代码分组统计（country 列复用为代码值）。
     * 供搜索筛选下拉使用：同一代码下的英文国名变体（如 "Russia"/"Russian Federation"）
     * 合并为一个选项，计数更准确，且筛选可按 countrycode 精确匹配。
     * radio-browser 存量数据存在同一国家大小写两种代码（如 "BR" 与 "br"），
     * 直接 GROUP BY countrycode（BINARY 排序规则）会分成两组，本地化后显示为重复项
     * （如两个"巴西"），故按 UPPER(countrycode) 归一分组。
     */
    @Query("SELECT UPPER(countrycode) AS country, COUNT(*) AS stationCount FROM radio_stations WHERE countrycode != '' GROUP BY UPPER(countrycode) HAVING COUNT(*) > 0 ORDER BY COUNT(*) DESC")
    List<CountryCount> getAllCountriesWithCountByCodeSync();

    // 优化的查询方法 - 一次性获取所有语言及其电台数量
    @Query("SELECT language, COUNT(*) as stationCount FROM radio_stations WHERE language != '' GROUP BY language HAVING COUNT(*) > 0 ORDER BY language ASC")
    List<LanguageCount> getAllLanguagesWithCountSync();
    
    // 获取所有标签字符串（原始格式，包含逗号分隔的多个标签）
    @Query("SELECT DISTINCT tags FROM radio_stations WHERE tags != '' AND tags != ','")
    List<String> getAllTagStringsSync();

    // 加权搜索：前缀匹配(0) > 词边界(1) > 包含(2) > 标签前缀(3) > 标签等值(4)；clickcount 次级排序
    @Query("SELECT * FROM radio_stations WHERE name LIKE :query || '%' ESCAPE '\\' OR name LIKE '%' || :query || '%' ESCAPE '\\' OR tags LIKE '%' || :query || ',%' ESCAPE '\\' OR tags LIKE :query || ',%' ESCAPE '\\' OR tags LIKE '%,' || :query ESCAPE '\\' OR tags = :query OR country LIKE :query || '%' ESCAPE '\\' OR country LIKE '%' || :query || '%' ESCAPE '\\' OR state LIKE :query || '%' ESCAPE '\\' OR state LIKE '%' || :query || '%' ESCAPE '\\' OR language LIKE :query || '%' ESCAPE '\\' OR language LIKE '%' || :query || '%' ESCAPE '\\' ORDER BY CASE WHEN name LIKE :query || '%' ESCAPE '\\' THEN 0 WHEN name LIKE '% ' || :query || '%' ESCAPE '\\' OR name LIKE '%-' || :query || '%' ESCAPE '\\' OR name LIKE '%(' || :query || '%' ESCAPE '\\' OR name LIKE '%.' || :query || '%' ESCAPE '\\' THEN 1 WHEN name LIKE '%' || :query || '%' ESCAPE '\\' THEN 2 WHEN tags LIKE :query || ',%' ESCAPE '\\' THEN 3 WHEN tags = :query THEN 4 ELSE 5 END, clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStations(String query);
    
    // 使用FTS进行快速搜索（前缀 token + 加权排序）
    @Query("SELECT * FROM (SELECT rs.* FROM radio_stations rs JOIN radio_stations_fts fts ON rs.station_uuid = fts.station_uuid WHERE radio_stations_fts MATCH :query || '*' UNION SELECT rs.* FROM radio_stations rs WHERE rs.state LIKE '%' || :query || '%' ESCAPE '\\') ORDER BY CASE WHEN name LIKE :query || '%' ESCAPE '\\' THEN 0 WHEN name LIKE '% ' || :query || '%' ESCAPE '\\' OR name LIKE '%-' || :query || '%' ESCAPE '\\' OR name LIKE '%(' || :query || '%' ESCAPE '\\' OR name LIKE '%.' || :query || '%' ESCAPE '\\' THEN 1 ELSE 2 END, clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStationsFast(String query);
    
    // 使用FTS按名称搜索
    @Query("SELECT rs.* FROM radio_stations rs JOIN radio_stations_fts fts ON rs.station_uuid = fts.station_uuid WHERE radio_stations_fts MATCH :query || '*' ORDER BY CASE WHEN rs.name LIKE :query || '%' ESCAPE '\\' THEN 0 WHEN rs.name LIKE '% ' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%-' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%(' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%.' || :query || '%' ESCAPE '\\' THEN 1 ELSE 2 END, rs.clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStationsByNameFast(String query);
    
    // 使用FTS按标签搜索
    @Query("SELECT rs.* FROM radio_stations rs JOIN radio_stations_fts fts ON rs.station_uuid = fts.station_uuid WHERE radio_stations_fts MATCH :query || '*' ORDER BY CASE WHEN rs.name LIKE :query || '%' ESCAPE '\\' THEN 0 WHEN rs.name LIKE '% ' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%-' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%(' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%.' || :query || '%' ESCAPE '\\' THEN 1 ELSE 2 END, rs.clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStationsByTagsFast(String query);
    
    // 使用FTS按国家搜索
    @Query("SELECT rs.* FROM radio_stations rs JOIN radio_stations_fts fts ON rs.station_uuid = fts.station_uuid WHERE radio_stations_fts MATCH :query || '*' ORDER BY CASE WHEN rs.name LIKE :query || '%' ESCAPE '\\' THEN 0 WHEN rs.name LIKE '% ' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%-' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%(' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%.' || :query || '%' ESCAPE '\\' THEN 1 ELSE 2 END, rs.clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStationsByCountryFast(String query);
    
    // 使用FTS按语言搜索
    @Query("SELECT rs.* FROM radio_stations rs JOIN radio_stations_fts fts ON rs.station_uuid = fts.station_uuid WHERE radio_stations_fts MATCH :query || '*' ORDER BY CASE WHEN rs.name LIKE :query || '%' ESCAPE '\\' THEN 0 WHEN rs.name LIKE '% ' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%-' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%(' || :query || '%' ESCAPE '\\' OR rs.name LIKE '%.' || :query || '%' ESCAPE '\\' THEN 1 ELSE 2 END, rs.clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStationsByLanguageFast(String query);

    @Query("SELECT * FROM radio_stations WHERE name LIKE :query || '%' ESCAPE '\\' OR name LIKE '%' || :query || '%' ESCAPE '\\' OR tags LIKE '%' || :query || ',%' ESCAPE '\\' OR tags LIKE :query || ',%' ESCAPE '\\' OR tags LIKE '%,' || :query ESCAPE '\\' OR tags = :query ORDER BY CASE WHEN name LIKE :query || '%' ESCAPE '\\' THEN 0 WHEN name LIKE '% ' || :query || '%' ESCAPE '\\' OR name LIKE '%-' || :query || '%' ESCAPE '\\' OR name LIKE '%(' || :query || '%' ESCAPE '\\' OR name LIKE '%.' || :query || '%' ESCAPE '\\' THEN 1 WHEN name LIKE '%' || :query || '%' ESCAPE '\\' THEN 2 WHEN tags LIKE :query || ',%' ESCAPE '\\' THEN 3 WHEN tags = :query THEN 4 ELSE 5 END, clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStationsByName(String query);

    @Query("SELECT * FROM radio_stations WHERE tags LIKE '%' || :query || ',%' ESCAPE '\\' OR tags LIKE :query || ',%' ESCAPE '\\' OR tags LIKE '%,' || :query ESCAPE '\\' OR tags = :query ORDER BY clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStationsByTags(String query);

    @Query("SELECT * FROM radio_stations WHERE country LIKE :query || '%' ESCAPE '\\' OR country LIKE '%' || :query || '%' ESCAPE '\\' ORDER BY CASE WHEN country LIKE :query || '%' ESCAPE '\\' THEN 0 ELSE 1 END, clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStationsByCountry(String query);

    @Query("SELECT * FROM radio_stations WHERE language LIKE :query || '%' ESCAPE '\\' OR language LIKE '%' || :query || '%' ESCAPE '\\' ORDER BY CASE WHEN language LIKE :query || '%' ESCAPE '\\' THEN 0 ELSE 1 END, clickcount DESC LIMIT 100")
    LiveData<List<DataRadioStation>> searchStationsByLanguage(String query);

    @Query("SELECT * FROM radio_stations WHERE country = :countryCode ORDER BY clickcount DESC LIMIT 500")
    LiveData<List<DataRadioStation>> getStationsByCountryCode(String countryCode);

    @Query("SELECT * FROM radio_stations WHERE language = :language ORDER BY clickcount DESC LIMIT 500")
    LiveData<List<DataRadioStation>> getStationsByLanguageExact(String language);

    @Query("SELECT * FROM radio_stations WHERE tags LIKE '%' || :tag || '%' ORDER BY clickcount DESC LIMIT 500")
    LiveData<List<DataRadioStation>> getStationsByTagExact(String tag);

    // 用于分页查询的方法
    @Query("SELECT * FROM radio_stations ORDER BY name ASC")
    DataSource.Factory<Integer, DataRadioStation> getAllStationsPaged();
    
    // 获取所有电台数据的方法
    @Query("SELECT * FROM radio_stations")
    List<DataRadioStation> getAllStations();

    @Query("SELECT * FROM radio_stations ORDER BY clickcount DESC")
    DataSource.Factory<Integer, DataRadioStation> getStationsByClickCountPaged();

    @Query("SELECT * FROM radio_stations ORDER BY votes DESC")
    DataSource.Factory<Integer, DataRadioStation> getStationsByVotesPaged();

    @Query("SELECT * FROM radio_stations ORDER BY lastchangetime DESC")
    DataSource.Factory<Integer, DataRadioStation> getStationsByLastChangeTimePaged();

    @Query("SELECT * FROM radio_stations WHERE name LIKE '%' || :query || '%' ESCAPE '\\' OR tags LIKE '%' || :query || '%' ESCAPE '\\' OR country LIKE '%' || :query || '%' ESCAPE '\\' OR state LIKE '%' || :query || '%' ESCAPE '\\' OR language LIKE '%' || :query || '%' ESCAPE '\\' ORDER BY CASE WHEN name LIKE :query || '%' ESCAPE '\\' THEN 0 WHEN name LIKE '% ' || :query || '%' ESCAPE '\\' OR name LIKE '%-' || :query || '%' ESCAPE '\\' OR name LIKE '%(' || :query || '%' ESCAPE '\\' OR name LIKE '%.' || :query || '%' ESCAPE '\\' THEN 1 ELSE 2 END, clickcount DESC")
    DataSource.Factory<Integer, DataRadioStation> searchStationsPaged(String query);

    @Query("SELECT * FROM radio_stations WHERE station_uuid = :stationId")
    DataRadioStation getStationById(String stationId);

    /**
     * 收藏/历史条目兜底：按电台名精确匹配（忽略 ASCII 大小写）。
     * 电台重建后 UUID 会变化，旧条目按 UUID 已查不到，需要按名称回查本地数据库。
     */
    @Query("SELECT * FROM radio_stations WHERE name = :name COLLATE NOCASE ORDER BY clickcount DESC LIMIT 1")
    DataRadioStation getStationByName(String name);

    /**
     * 收藏/历史条目兜底：按流地址查找候选电台。
     * 同一路流在数据库里可能同时存在 http/https 多行（也可能是不同电台复用同一地址），
     * 由调用方再按名称筛选，避免张冠李戴。
     */
    @Query("SELECT * FROM radio_stations WHERE REPLACE(url, 'https://', 'http://') = REPLACE(:url, 'https://', 'http://') LIMIT 50")
    List<DataRadioStation> getStationsByUrl(String url);

    /**
     * 按名称前缀查找电台（用于旧录音按文件名中的电台名反查所属电台）。
     */
    @Query("SELECT * FROM radio_stations WHERE name LIKE :namePrefix || '%' LIMIT 100")
    List<DataRadioStation> getStationsByRawNamePrefix(String namePrefix);

    @Query("SELECT station_uuid FROM radio_stations")
    List<String> getAllStationIds();
    
    @Query("SELECT DISTINCT url FROM radio_stations WHERE url IS NOT NULL AND url != ''")
    List<String> getAllStationUrls();

    @Query("DELETE FROM radio_stations WHERE station_uuid IN (:stationIds)")
    void deleteStationsByIds(List<String> stationIds);

    /**
     * FTS4 外部内容表索引重建（'rebuild' 命令）。
     * F-1 修复：全量/增量更新后必须调用，否则 FTS 索引与主表失步，新台 FTS 搜不到。
     * 5 万行实测数秒级，应在后台线程执行。
     */
    @Query("INSERT INTO radio_stations_fts(radio_stations_fts) VALUES('rebuild')")
    void rebuildFtsIndex();

    /**
     * 获取本地库中最大的 lastchangetime（增量更新时间水位锚点）。
     * 格式 YYYY-MM-DD HH:mm:ss，定宽字符串可直接比较。
     */
    @Query("SELECT lastchangetime FROM radio_stations ORDER BY lastchangetime DESC LIMIT 1")
    String getMaxLastChangeTime();
    
    /**
     * 多条件搜索电台
     * @param country 国家筛选条件（ISO 2 位代码，匹配 countrycode 列），为空表示不筛选
     * @param language 语言筛选条件，为空表示不筛选
     * @param tag 标签筛选条件，为空表示不筛选
     * @param keyword 关键词搜索，为空表示不搜索
     * @return 符合条件的电台列表
     */
    @Query("SELECT * FROM radio_stations WHERE (:country = '' OR UPPER(countrycode) = UPPER(:country)) AND (:language = '' OR language = :language) AND (:tag = '' OR tags LIKE ',' || :tag || ',' OR tags LIKE :tag || ',%' OR tags LIKE '%,' || :tag OR tags = :tag) AND (:keyword = '' OR name LIKE :keyword || '%' ESCAPE '\\' OR name LIKE '%' || :keyword || '%' ESCAPE '\\' OR country LIKE :keyword || '%' ESCAPE '\\' OR country LIKE '%' || :keyword || '%' ESCAPE '\\' OR state LIKE :keyword || '%' ESCAPE '\\' OR state LIKE '%' || :keyword || '%' ESCAPE '\\' OR language LIKE :keyword || '%' ESCAPE '\\' OR language LIKE '%' || :keyword || '%' ESCAPE '\\' OR tags LIKE '%' || :keyword || '%' ESCAPE '\\') ORDER BY CASE WHEN :keyword != '' AND name LIKE :keyword || '%' ESCAPE '\\' THEN 0 WHEN :keyword != '' AND (name LIKE '% ' || :keyword || '%' ESCAPE '\\' OR name LIKE '%-' || :keyword || '%' ESCAPE '\\' OR name LIKE '%(' || :keyword || '%' ESCAPE '\\' OR name LIKE '%.' || :keyword || '%' ESCAPE '\\') THEN 1 WHEN :keyword != '' AND name LIKE '%' || :keyword || '%' ESCAPE '\\' THEN 2 ELSE 3 END, clickcount DESC LIMIT 1000")
    LiveData<List<DataRadioStation>> searchStationsByMultiCriteria(String country, String language, String tag, String keyword);
    
    // 获取搜索建议
    @Query("SELECT DISTINCT name FROM radio_stations WHERE name LIKE :query || '%' ORDER BY name ASC LIMIT 5")
    LiveData<List<String>> getSearchSuggestions(String query);
    
    // 获取标签建议
    @Query("SELECT DISTINCT tags FROM radio_stations WHERE tags LIKE '%' || :query || '%' LIMIT 10")
    LiveData<List<String>> getTagSuggestions(String query);
}