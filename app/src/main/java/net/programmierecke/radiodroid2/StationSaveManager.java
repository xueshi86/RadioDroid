package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import androidx.preference.PreferenceManager;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.collection.ArraySet;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationDataMigrator;
import net.programmierecke.radiodroid2.station.StationIdentityResolver;
import net.programmierecke.radiodroid2.station.StationUuidAliases;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Vector;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import info.debatty.java.stringsimilarity.Cosine;
import okhttp3.OkHttpClient;

public class StationSaveManager {
    // 替代 AsyncTask 默认串行池：导入/导出/信息补全等任务排队执行，避免并发读写列表
    private final ExecutorService taskExecutor = Executors.newSingleThreadExecutor();

    protected interface StationStatusListener {
        void onStationStatusChanged(DataRadioStation station, boolean favourite);
    }

    Context context;
    // 收藏/历史可能被播放线程、导入线程与主线程并发访问，使用写时复制列表保证遍历安全
    List<DataRadioStation> listStations = new CopyOnWriteArrayList<>();

    /**
     * 电台索引：UUID（含别名解析结果）→ 电台。
     * 列表绑定时每个可见条目会调用 has() 多次，若每次都线性遍历并逐个解析别名，
     * 滚动开销会变成 O(可见条目 × 收藏数)。索引只在列表内容变化时重建（O(N)），
     * 查询降为 O(1)；列表本身仍以 CopyOnWriteArrayList 保证并发遍历安全。
     */
    private volatile Map<String, DataRadioStation> stationIndex = Collections.emptyMap();
    private volatile Set<String> uuidIndex = Collections.emptySet();

    protected StationStatusListener stationStatusListener;
    private List<StationUpdateListener> updateListeners = new CopyOnWriteArrayList<>();

    public StationSaveManager(Context ctx) {
        this.context = ctx;
        Load();
    }

    protected String getSaveId() {
        return "default";
    }
    
    // 获取默认文件名（API 16-18 自定义文件对话框的兜底），与 SAF 导出共用同一命名规则
    private String getDefaultFileName() {
        String type;
        switch (getSaveId()) {
            case "favourites":
                type = "Favorites";
                break;
            case "history":
                type = "History";
                break;
            default:
                type = "Stations";
                break;
        }
        return Utils.buildExportFileName(type, listStations.size(), "m3u");
    }

    protected void setStationStatusListener(StationStatusListener stationStatusListener) {
        this.stationStatusListener = stationStatusListener;
    }

    public void add(DataRadioStation station) {
        if (station.queue == null)
            station.queue = this;
        listStations.add(station);
        Save();

        notifyAllListeners();

        if (stationStatusListener != null) {
            stationStatusListener.onStationStatusChanged(station, true);
        }
    }

    public boolean addMultiple(List<DataRadioStation> stations) {
        if (stations == null || stations.isEmpty()) {
            Log.w("SAVE", "addMultiple called with empty list, ignoring to protect existing data");
            return false;
        }

        ArrayList<DataRadioStation> importedStations = new ArrayList<>();
        for (DataRadioStation station : stations) {
            if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
                Log.w("SAVE", "Skipping imported station with missing UUID");
                continue;
            }
            if (!containsStationWithUuid(importedStations, station.StationUuid)) {
                station.queue = this;
                importedStations.add(station);
            }
        }

        if (importedStations.isEmpty()) {
            Log.w("SAVE", "No valid stations found in import, keeping existing data");
            return false;
        }

        List<DataRadioStation> previousStations = listStations;
        listStations = new CopyOnWriteArrayList<>(importedStations);
        try {
            if (!SaveBlocking()) {
                listStations = previousStations;
                Log.e("SAVE", "Unable to persist imported stations");
                return false;
            }
            notifyAllListeners();
            return true;
        } catch (RuntimeException e) {
            listStations = previousStations;
            Log.e("SAVE", "Unable to import stations", e);
            return false;
        }
    }

    // 合并导入：本地列表保持不变，仅追加本地没有的电台（按 UUID 去重）；与 addMultiple 的整体替换语义不同
    public boolean mergeMultiple(List<DataRadioStation> stations) {
        if (stations == null) {
            Log.w("SAVE", "mergeMultiple called with null list, keeping existing data");
            return false;
        }

        ArrayList<DataRadioStation> mergedStations = new ArrayList<>(listStations);
        boolean changed = false;
        for (DataRadioStation station : stations) {
            if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
                Log.w("SAVE", "Skipping merged station with missing UUID");
                continue;
            }
            if (containsStationWithUuid(mergedStations, station.StationUuid)) {
                continue;
            }
            station.queue = this;
            mergedStations.add(station);
            changed = true;
        }

        if (!changed) {
            return true;
        }

        List<DataRadioStation> previousStations = listStations;
        listStations = new CopyOnWriteArrayList<>(mergedStations);
        try {
            if (!SaveBlocking()) {
                listStations = previousStations;
                Log.e("SAVE", "Unable to persist merged stations");
                return false;
            }
            notifyAllListeners();
            return true;
        } catch (RuntimeException e) {
            listStations = previousStations;
            Log.e("SAVE", "Unable to merge stations", e);
            return false;
        }
    }

    private boolean containsStationWithUuid(List<DataRadioStation> stations, String stationUuid) {
        String resolvedUuid = StationUuidAliases.resolve(context, stationUuid);
        for (DataRadioStation station : stations) {
            if (resolvedUuid.equals(StationUuidAliases.resolve(context, station.StationUuid))) {
                return true;
            }
        }
        return false;
    }

    public void replaceList(List<DataRadioStation> stations_new) {
        for (DataRadioStation station_new: stations_new) {
            // 设置 queue 字段，避免 PlayerService 调用 getNextById/getPreviousById 时 NPE
            if (station_new.queue == null) {
                station_new.queue = this;
            }
            for (int i = 0; i < listStations.size(); i++) {
                if (listStations.get(i).StationUuid.equals(station_new.StationUuid)){
                    listStations.set(i, station_new);
                    break;
                }
            }
        }
        Save();

        notifyAllListeners();
    }

    public void addFront(DataRadioStation station) {
        if (station.queue == null)
            station.queue = this;
        listStations.add(0, station);
        Save();

        notifyAllListeners();

        if (stationStatusListener != null) {
            stationStatusListener.onStationStatusChanged(station, true);
        }
    }

        public void addAll(List<DataRadioStation> stations) {
        if (stations == null)
            return;
        for (DataRadioStation station : stations) {
            station.queue = this;
        }
        listStations.addAll(stations);
        rebuildIndex();
    }
    
    public DataRadioStation getLast() {
        if (!listStations.isEmpty()) {
            return listStations.get(listStations.size() - 1);
        }

        return null;
    }

    public DataRadioStation getFirst() {
        if (!listStations.isEmpty()) {
            return listStations.get(0);
        }

        return null;
    }

    public DataRadioStation getById(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        // 先查索引（命中为 O(1)）；未命中才走别名解析后的二次查找，
        // 最后保留线性扫描兜底，保证别名表刚变化、索引尚未重建时结果依然正确
        DataRadioStation station = stationIndex.get(id);
        if (station != null) {
            return station;
        }
        // UUID 可能因数据库重建而变化，按别名表解析后再比较，避免同一电台重复入列
        String resolvedId = StationUuidAliases.resolve(context, id);
        if (!resolvedId.equals(id)) {
            station = stationIndex.get(resolvedId);
            if (station != null) {
                return station;
            }
        }
        for (DataRadioStation candidate : listStations) {
            if (resolvedId.equals(StationUuidAliases.resolve(context, candidate.StationUuid))) {
                return candidate;
            }
        }
        return null;
    }

    public DataRadioStation getNextById(String id) {
        if (listStations.isEmpty())
            return null;

        for (int i = 0; i < listStations.size() - 1; i++) {
            if (listStations.get(i).StationUuid.equals(id)) {
                return listStations.get(i + 1);
            }
        }
        return listStations.get(0);
    }

    public DataRadioStation getPreviousById(String id) {
        if (listStations.isEmpty())
            return null;

        for (int i = 1; i < listStations.size(); i++) {
            if (listStations.get(i).StationUuid.equals(id)) {
                return listStations.get(i - 1);
            }
        }
        return listStations.get(listStations.size() - 1);
    }

    public void moveWithoutNotify(int fromPos, int toPos) {
        if (fromPos == toPos || fromPos < 0 || toPos < 0
                || fromPos >= listStations.size() || toPos >= listStations.size()) {
            return;
        }
        // 不能对 CopyOnWriteArrayList 的 subList 视图做 Collections.rotate：
        // 子列表首次 set 后底层数组被替换，后续操作会抛 ConcurrentModificationException。
        // 这里用等价的「取出再插入」实现移动。
        DataRadioStation moved = listStations.remove(fromPos);
        listStations.add(toPos, moved);
    }

    public void move(int fromPos, int toPos) {
        moveWithoutNotify(fromPos, toPos);
        notifyAllListeners();
    }

    public @Nullable
    DataRadioStation getBestNameMatch(String query) {
        DataRadioStation bestStation = null;

        if (query == null || query.trim().isEmpty()) {
            return null;
        }

        // 精确匹配优先（忽略大小写、去除首尾空白），命中即返回，避免近似匹配选错电台
        final String upperQuery = query.trim().toUpperCase();
        for (DataRadioStation station : listStations) {
            if (station.Name != null && station.Name.trim().toUpperCase().equals(upperQuery)) {
                return station;
            }
        }

        // 未命中精确匹配，退回余弦相似度模糊匹配
        double smallesDistance = Double.MAX_VALUE;

        Cosine distMeasure = new Cosine(); // must be in the loop for some measures (e.g. Sift4)
        for (DataRadioStation station : listStations) {
            double distance = distMeasure.distance(station.Name.toUpperCase(), upperQuery);
            if (distance < smallesDistance) {
                bestStation = station;
                smallesDistance = distance;
            }
        }

        return bestStation;
    }

    public int remove(String id) {
        for (int i = 0; i < listStations.size(); i++) {
            DataRadioStation station = listStations.get(i);
            if (station.StationUuid.equals(id)) {
                listStations.remove(i);
                Save();
                notifyAllListeners();

                if (stationStatusListener != null) {
                    stationStatusListener.onStationStatusChanged(station, false);
                }

                return i;
            }
        }

        return -1;
    }

    public void restore(DataRadioStation station, int pos) {
        station.queue = this;
        listStations.add(pos, station);
        Save();

        notifyAllListeners();

        if (stationStatusListener != null) {
            stationStatusListener.onStationStatusChanged(station, false);
        }
    }

    public void clear() {
        List<DataRadioStation> oldStation = listStations;
        listStations = new CopyOnWriteArrayList<>();
        Save();

        notifyAllListeners();

        if (stationStatusListener != null) {
            for (DataRadioStation station : oldStation) {
                stationStatusListener.onStationStatusChanged(station, false);
            }
        }
    }

    /**
     * 通知所有监听器（自 java.util.Observable 迁移到 StationUpdateListener 列表）。
     * 同时保证在后台线程（如 WebDAV 恢复 Worker）触发时，回调统一切回主线程执行，
     * 避免在非 UI 线程操作 RecyclerView。
     */
    public void notifyAllListeners() {
        rebuildIndex();
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatchNotifyAllListeners();
        } else {
            new Handler(Looper.getMainLooper()).post(this::dispatchNotifyAllListeners);
        }
    }

    private void dispatchNotifyAllListeners() {
        for (StationUpdateListener listener : updateListeners) {
            listener.onStationListUpdated();
        }
    }

    public int size() {
        return listStations.size();
    }

    public boolean isEmpty() {
        return listStations.size() == 0;
    }

    public boolean has(String id) {
        if (id == null || id.isEmpty()) {
            return false;
        }
        // O(1) 命中；未命中时再解析别名，避免绑定期间对每个条目做全表扫描
        Set<String> index = uuidIndex;
        if (index.contains(id)) {
            return true;
        }
        String resolvedId = StationUuidAliases.resolve(context, id);
        return !resolvedId.equals(id) && index.contains(resolvedId);
    }

    /** 依据当前列表重建 UUID 索引；列表内容变化后调用（顺序变化无需重建）。 */
    private void rebuildIndex() {
        Map<String, DataRadioStation> map = new HashMap<>(Math.max(16, listStations.size() * 2));
        // putIfAbsent：与原先线性扫描「返回第一条匹配」的语义保持一致
        for (DataRadioStation station : listStations) {
            if (station == null || station.StationUuid == null || station.StationUuid.isEmpty()) {
                continue;
            }
            String resolved = StationUuidAliases.resolve(context, station.StationUuid);
            map.putIfAbsent(resolved, station);
            map.putIfAbsent(station.StationUuid, station);
        }
        stationIndex = map;
        uuidIndex = map.keySet();
    }

    /**
     * 添加电台更新监听器
     * @param listener 监听器
     */
    public void addStationUpdateListener(StationUpdateListener listener) {
        if (!updateListeners.contains(listener)) {
            updateListeners.add(listener);
        }
    }

    /**
     * 移除电台更新监听器
     * @param listener 监听器
     */
    public void removeStationUpdateListener(StationUpdateListener listener) {
        updateListeners.remove(listener);
    }

    private boolean hasInvalidUuids() {
        for (DataRadioStation station : listStations) {
            if (!station.hasValidUuid()) {
                return true;
            }
        }

        return false;
    }

    /**
     * 收藏/历史电台缺少图标、主页或电台元信息（标签、语言、地区、编码、码率）时，
     * 按 UUID 从本地数据库补全。用于导入旧版 M3U（无图标扩展行、只含名称与地址）、
     * 或旧版本保存的条目不完整等场景：下次启动加载列表时自动补齐并持久化，
     * 无需重新导入文件。
     */
    private void fillMissingStationInfoAsync() {
        final List<DataRadioStation> stationsToFix = new ArrayList<>(listStations);
        taskExecutor.execute(() -> {
            RadioStationRepository repository = RadioStationRepository.getInstance(context);
            // 本地数据库尚未同步时直接跳过，避免无意义的逐条查询
            if (repository.getStationCountSync() == 0) {
                return;
            }

            boolean changed = false;
            for (DataRadioStation station : stationsToFix) {
                if (!station.hasValidUuid()) {
                    continue;
                }
                DataRadioStation details = StationIdentityResolver.resolve(context, repository, station);
                if (details == null) {
                    continue;
                }
                if (hasText(details.StationUuid) && !details.StationUuid.equals(station.StationUuid)) {
                    // 电台在数据库中被重建后 UUID 已变化：把旧 UUID 下的本地数据（备注、收听统计、
                    // 曲目历史、逐台音效、闹钟）迁移到当前 UUID，并把条目改用当前 UUID，
                    // 否则快捷方式、统计、备注等按 UUID 查找的功能会继续失效
                    StationDataMigrator.migrateUuid(context, station.StationUuid, details.StationUuid);
                    station.StationUuid = details.StationUuid;
                    changed = true;
                }
                if (hasText(details.StreamUrl) && !details.StreamUrl.equals(station.StreamUrl)) {
                    // 数据库更新了同一电台的播放地址（如同 UUID 的 http→https 或地址迁移）：同步回写快照
                    station.StreamUrl = details.StreamUrl;
                    station.Hls = details.Hls;
                    changed = true;
                }
                if (!station.hasIcon() && details.hasIcon()) {
                    station.IconUrl = details.IconUrl;
                    changed = true;
                }
                if (!hasText(station.HomePageUrl) && hasText(details.HomePageUrl)) {
                    station.HomePageUrl = details.HomePageUrl;
                    changed = true;
                }
                // 国家/国家代码影响列表卡片详情行前的国旗图标，与本地电台等列表保持一致
                if (!hasText(station.Country) && hasText(details.Country)) {
                    station.Country = details.Country;
                    changed = true;
                }
                if (!hasText(station.CountryCode) && hasText(details.CountryCode)) {
                    station.CountryCode = details.CountryCode;
                    changed = true;
                }
                if (!hasText(station.TagsAll) && hasText(details.TagsAll)) {
                    station.TagsAll = details.TagsAll;
                    changed = true;
                }
                if (!hasText(station.Language) && hasText(details.Language)) {
                    station.Language = details.Language;
                    changed = true;
                }
                if (!hasText(station.State) && hasText(details.State)) {
                    station.State = details.State;
                    changed = true;
                }
                if (!hasText(station.Codec) && hasText(details.Codec)) {
                    station.Codec = details.Codec;
                    changed = true;
                }
                if (station.Bitrate <= 0 && details.Bitrate > 0) {
                    station.Bitrate = details.Bitrate;
                    changed = true;
                }
            }
            if (changed) {
                // UUID 迁移后可能与已有的同类目重合，去重后只保留靠前的一条
                dedupeStationsByUuid();
            }
            final boolean changedFinal = changed;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (changedFinal) {
                    Save();
                    notifyAllListeners();
                }
            });
        });
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /** 按 UUID 去重收藏/历史列表，保留靠前（较新）的一条。 */
    private void dedupeStationsByUuid() {
        Set<String> seen = new HashSet<>();
        List<DataRadioStation> deduped = new ArrayList<>(listStations.size());
        for (DataRadioStation station : listStations) {
            String uuid = station.StationUuid != null ? station.StationUuid : "";
            if (!uuid.isEmpty() && !seen.add(uuid)) {
                continue;
            }
            deduped.add(station);
        }
        if (deduped.size() != listStations.size()) {
            listStations = new CopyOnWriteArrayList<>(deduped);
        }
    }

    public List<DataRadioStation> getList() {
        return Collections.unmodifiableList(listStations);
    }

    /**
     * 播放前解析到本地数据库/通用兜底解析得到的新地址时，回写收藏/历史快照并持久化。
     * 仅更新 UUID 匹配的条目，在主线程合并写入，避免播放线程直接改列表。
     */
    public void updateStreamUrlIfChanged(String stationUuid, String newStreamUrl) {
        if (!hasText(stationUuid) || !hasText(newStreamUrl)) {
            return;
        }
        final String targetUrl = newStreamUrl.trim();
        final Context appContext = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> {
            final String targetUuid = StationUuidAliases.resolve(appContext, stationUuid);
            boolean changed = false;
            for (DataRadioStation station : listStations) {
                if (station == null || !station.hasValidUuid()) {
                    continue;
                }
                String uuid = StationUuidAliases.resolve(appContext, station.StationUuid);
                if (!targetUuid.equals(uuid)) {
                    continue;
                }
                if (!targetUrl.equals(station.StreamUrl)) {
                    station.StreamUrl = targetUrl;
                    changed = true;
                }
            }
            if (changed) {
                Save();
                notifyAllListeners();
            }
        });
    }

    private void refreshStationsFromServer() {
        final RadioDroidApp radioDroidApp = (RadioDroidApp) context.getApplicationContext();
        final OkHttpClient httpClient = radioDroidApp.getHttpClient();
        LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(ActivityMain.ACTION_SHOW_LOADING));

        final ArrayList<DataRadioStation> savedStations = new ArrayList<>(listStations);
        taskExecutor.execute(() -> {
            ArrayList<DataRadioStation> stationsToRemove = new ArrayList<>();
            for (DataRadioStation station : savedStations) {
                if (!station.refresh(httpClient, context) && !station.hasValidUuid() && station.RefreshRetryCount > DataRadioStation.MAX_REFRESH_RETRIES) {
                    stationsToRemove.add(station);
                }
            }

            new Handler(Looper.getMainLooper()).post(() -> {
                listStations.removeAll(stationsToRemove);

                Save();

                notifyAllListeners();

                LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
            });
        });
    }

    void Load() {
        listStations.clear();

        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
        String str = sharedPref.getString(getSaveId(), null);
        if (str != null) {
            List<DataRadioStation> arr = DataRadioStation.DecodeJson(str);
            for (DataRadioStation station : arr) {
                station.queue = this;
            }
            listStations.addAll(arr);
            if (hasInvalidUuids() && Utils.hasAnyConnection(context)) {
                refreshStationsFromServer();
            } else {
                fillMissingStationInfoAsync();
            }
        } else {
            Log.w("SAVE", "Load() no stations to load");
        }
        rebuildIndex();
    }

    /**
     * 设置/备份导入写回默认 SharedPreferences 后，重新加载本队列的内存列表。
     * 与 {@link #Load()} 不同：不触发补全电台信息的异步网络任务，避免在后台导入线程
     * 出现「写回偏好 → 重新加载 → 再次写回」的自激循环；随后统一通知 UI 观察者刷新。
     */
    public void reloadFromPreferences() {
        listStations.clear();
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
        String str = sharedPref.getString(getSaveId(), null);
        if (str != null) {
            List<DataRadioStation> arr = DataRadioStation.DecodeJson(str);
            for (DataRadioStation station : arr) {
                station.queue = this;
            }
            listStations.addAll(arr);
        }
        notifyAllListeners();
    }

    boolean Save() {
        writeStationsToPreferences().apply();
        return true;
    }

    /**
     * 同步写盘版本：导入/恢复需要立即确认持久化结果并支持失败回滚，
     * 普通收藏/历史变更走异步的 {@link #Save()}。
     */
    boolean SaveBlocking() {
        return writeStationsToPreferences().commit();
    }

    private SharedPreferences.Editor writeStationsToPreferences() {
        JSONArray arr = new JSONArray();
        for (DataRadioStation station : listStations) {
            arr.put(station.toJson());
        }

        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor editor = sharedPref.edit();
        String str = arr.toString();
        if (BuildConfig.DEBUG) {
            Log.d("SAVE", "wrote: " + str);
        }
        editor.putString(getSaveId(), str);
        return editor;
    }

    public static String getSaveDir() {
        String path = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC) + "";
        File folder = new File(path);
        if (!folder.exists()) {
            if (!folder.mkdirs()) {
                Log.e("SAVE", "could not create dir:" + path);
            }
        }
        return path;
    }

    public void SaveM3U(final String filePath, final String fileName) {
        // 如果文件名为空，使用数据库更新时间作为默认文件名
        final String finalFileName;
        if (fileName == null || fileName.isEmpty()) {
            finalFileName = getDefaultFileName();
        } else {
            finalFileName = fileName;
        }
        
        Toast toast = Toast.makeText(context, context.getResources().getString(R.string.notify_save_playlist_now, filePath, finalFileName), Toast.LENGTH_LONG);
        toast.show();

        taskExecutor.execute(() -> {
            final boolean ok = SaveM3UInternal(filePath, finalFileName);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (ok) {
                    Log.i("SAVE", "OK");
                    Toast.makeText(context, context.getResources().getString(R.string.notify_save_playlist_ok, filePath, finalFileName), Toast.LENGTH_LONG).show();
                } else {
                    Log.i("SAVE", "NOK");
                    Toast.makeText(context, context.getResources().getString(R.string.notify_save_playlist_nok, filePath, finalFileName), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    public void SaveM3USimple(final String filePath, final String fileName) {
        // 如果文件名为空，使用数据库更新时间作为默认文件名
        final String finalFileName;
        if (fileName == null || fileName.isEmpty()) {
            finalFileName = getDefaultFileName();
        } else {
            finalFileName = fileName;
        }

        Toast toast = Toast.makeText(context, context.getResources().getString(R.string.notify_save_playlist_now, filePath, finalFileName), Toast.LENGTH_LONG);
        toast.show();

        taskExecutor.execute(() -> {
            final boolean ok = SaveM3UInternal(filePath, finalFileName);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (ok) {
                    Log.i("SAVE", "OK");
                    Toast.makeText(context, context.getResources().getString(R.string.notify_save_playlist_ok, filePath, finalFileName), Toast.LENGTH_LONG).show();
                } else {
                    Log.i("SAVE", "NOK");
                    Toast.makeText(context, context.getResources().getString(R.string.notify_save_playlist_nok, filePath, finalFileName), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    public void LoadM3U(final String filePath, final String fileName) {
        Toast toast = Toast.makeText(context, context.getResources().getString(R.string.notify_load_playlist_now, filePath, fileName), Toast.LENGTH_LONG);
        toast.show();

        taskExecutor.execute(() -> {
            List<DataRadioStation> result;
            try {
                result = LoadM3UInternal(filePath, fileName);
            } catch (RuntimeException e) {
                Log.e("LOAD", "Import failed", e);
                result = null;
            }
            final List<DataRadioStation> finalResult = result;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (finalResult != null && !finalResult.isEmpty() && addMultiple(finalResult)) {
                    Log.i("LOAD", "Loaded " + finalResult.size() + " stations");
                    Toast.makeText(context, context.getResources().getString(R.string.notify_load_playlist_ok, finalResult.size(), filePath, fileName), Toast.LENGTH_LONG).show();
                } else {
                    Log.e("LOAD", "Load failed");
                    Toast.makeText(context, context.getResources().getString(R.string.notify_load_playlist_nok, filePath, fileName), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    public void LoadM3USimple(final Reader reader) {
        LoadM3USimpleWithFileName(reader, "", "");
    }
    
    public void LoadM3USimpleWithFileName(final Reader reader, final String filePath, final String fileName) {
        Toast toast = Toast.makeText(context, context.getResources().getString(R.string.notify_load_playlist_now, filePath, fileName), Toast.LENGTH_LONG);
        toast.show();

        taskExecutor.execute(() -> {
            final List<DataRadioStation> result = LoadM3UReader(reader);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (result != null && !result.isEmpty() && addMultiple(result)) {
                    Toast.makeText(context, context.getResources().getString(R.string.notify_load_playlist_ok, result.size(), filePath, fileName), Toast.LENGTH_LONG).show();
                } else {
                    Log.e("LOAD", "Load failed");
                    Toast.makeText(context, context.getResources().getString(R.string.notify_load_playlist_nok, filePath, fileName), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    protected final String M3U_PREFIX = "#RADIOBROWSERUUID:";
    // 电台图标地址扩展行：M3U 标准没有封面字段，本地数据库未同步时靠它保留封面
    protected final String M3U_ICON_PREFIX = "#RADIOBROWSERICON:";

    boolean SaveM3UInternal(String filePath, String fileName) {
        final RadioDroidApp radioDroidApp = (RadioDroidApp) context.getApplicationContext();
        final OkHttpClient httpClient = radioDroidApp.getHttpClient();

        File f = new File(filePath, fileName);
        // 显式指定 UTF-8 字符集，与 SaveM3UToStream 保持一致，避免默认字符集导致乱码
        try (BufferedWriter bw = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(f), Charset.forName("UTF-8")))) {
            SaveM3UWriter(bw);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT) {
                context.sendBroadcast(new Intent(Intent.ACTION_MEDIA_MOUNTED, Uri.parse("file://" + Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC))));
            } else {
                MediaScannerConnection
                        .scanFile(context, new String[]{f.getAbsolutePath()}, null, null);
            }
            return true;
        } catch (Exception e) {
            Log.e("Exception", "File write failed: " + e.toString());
            return false;
        }
    }

    public boolean SaveM3UWriter(Writer bw) {
        try {
            // 对 listStations 做快照，避免导出过程中主线程修改列表触发 ConcurrentModificationException
            List<DataRadioStation> snapshot;
            synchronized (this) {
                snapshot = new ArrayList<>(listStations);
            }
            bw.write("#EXTM3U\n");
            for (DataRadioStation station : snapshot) {
                // 转义 Name/StreamUrl 中的换行符，避免破坏 M3U 格式
                String safeName = station.Name == null ? "" : station.Name.replaceAll("[\\r\\n]", " ");
                String safeUrl = station.StreamUrl == null ? "" : station.StreamUrl.replaceAll("[\\r\\n]", "");
                bw.write(M3U_PREFIX + station.StationUuid + "\n");
                bw.write("#EXTINF:-1," + safeName + "\n");
                // 图标地址随文件导出，旧版本播放器会忽略该扩展行
                if (station.hasIcon()) {
                    bw.write(M3U_ICON_PREFIX + station.IconUrl.replaceAll("[\\r\\n]", "") + "\n");
                }
                bw.write(safeUrl + "\n\n");
            }
            bw.flush();

            return true;
        } catch (Exception e) {
            Log.e("Exception", "File write failed: " + e.toString());
            return false;
        }
    }

    public boolean SaveM3UToStream(OutputStream outputStream) {
        // 注意：不关闭底层 outputStream（调用方负责），仅确保 BufferedWriter 的缓冲被刷新
        BufferedWriter bw = null;
        try {
            bw = new BufferedWriter(new OutputStreamWriter(outputStream, Charset.forName("UTF-8")));
            return SaveM3UWriter(bw);
        } catch (Exception e) {
            Log.e("Exception", "Stream write failed: " + e.toString());
            return false;
        } finally {
            if (bw != null) {
                try {
                    bw.flush();
                } catch (IOException ignored) {
                }
            }
        }
    }

    List<DataRadioStation> LoadM3UInternal(String filePath, String fileName) {
        // 显式指定 UTF-8 字符集，与 SaveM3U 保持一致
        try (InputStream is = new FileInputStream(new File(filePath, fileName))) {
            return LoadM3UReader(new InputStreamReader(is, Charset.forName("UTF-8")));
        } catch (Exception e) {
            Log.e("LOAD", "File read failed: " + e.toString());
            return null;
        }
    }

    protected List<DataRadioStation> LoadM3UReader(Reader reader) {
        List<String> listUuids = new ArrayList<>();
        // UUID → (名称, URL, 图标) 映射：用于 API 查询失败时的离线 fallback
        // （电台下线/UUID 变更/断网/本地数据库未同步时仍可基于 M3U 中的信息导入）
        Map<String, String> uuidToName = new HashMap<>();
        Map<String, String> uuidToUrl = new HashMap<>();
        Map<String, String> uuidToIcon = new HashMap<>();

        // 用 try-with-resources 关闭 BufferedReader，避免异常路径下文件句柄泄漏
        try (BufferedReader br = new BufferedReader(reader)) {
            String line;
            boolean firstLine = true;
            String pendingUuid = null;
            boolean pendingUrlSeen = false;
            while ((line = br.readLine()) != null) {
                // 跳过 UTF-8 BOM（如有），避免首行 #EXTM3U 或 #RADIOBROWSERUUID 解析失败
                if (firstLine) {
                    if (line.startsWith("\uFEFF")) {
                        line = line.substring(1);
                    }
                    firstLine = false;
                }
                if (line.startsWith(M3U_PREFIX) && line.length() > M3U_PREFIX.length()) {
                    String uuid = line.substring(M3U_PREFIX.length()).trim();
                    listUuids.add(uuid);
                    pendingUuid = uuid;
                    pendingUrlSeen = false;
                } else if (pendingUuid != null && line.startsWith("#EXTINF:")) {
                    int commaIdx = line.indexOf(',');
                    if (commaIdx >= 0) {
                        String name = line.substring(commaIdx + 1).trim();
                        if (!name.isEmpty()) {
                            uuidToName.put(pendingUuid, name);
                        }
                    }
                } else if (pendingUuid != null && line.startsWith(M3U_ICON_PREFIX)) {
                    String icon = line.substring(M3U_ICON_PREFIX.length()).trim();
                    if (!icon.isEmpty()) {
                        uuidToIcon.put(pendingUuid, icon);
                    }
                } else if (pendingUuid != null && !pendingUrlSeen
                        && !line.startsWith("#") && !line.trim().isEmpty()) {
                    String url = line.trim();
                    uuidToUrl.put(pendingUuid, url);
                    pendingUrlSeen = true;
                }
            }
        } catch (Exception e) {
            Log.e("LOAD", "File read failed: " + e.toString());
            return null;
        }

        // M3U 中无 UUID 时直接返回空列表，避免发起空 uuids 的网络请求
        if (listUuids.isEmpty()) {
            return new ArrayList<>();
        }

        // 纯本地导入：本地数据库 → M3U 内 URL，完全不需要网络。
        // 本地数据库是 radio-browser 全量镜像，M3U 文件自带 URL + 名称，
        // 两者足以完成导入（与 ActivityMain 通过 UUID 播放电台的"本地优先"策略一致）。
        RadioStationRepository repository = RadioStationRepository.getInstance(context);
        Map<String, DataRadioStation> localByUuid = new HashMap<>();
        for (String uuid : listUuids) {
            DataRadioStation localStation = repository.getStationByUuid(uuid);
            if (localStation != null) {
                localByUuid.put(uuid, localStation);
            }
        }

        // 按 M3U 文件中的顺序组装：本地数据库 → M3U 内 URL fallback（纯离线）
        List<DataRadioStation> listStationsSorted = new ArrayList<>();
        for (String uuid : listUuids) {
            DataRadioStation s = localByUuid.get(uuid);
            if (s != null) {
                listStationsSorted.add(s);
            } else {
                // 本地数据库查不到（电台未同步/手动添加/已下线）时，用 M3U
                // 中的 URL + 名称创建电台，保证文件可离线导入
                String url = uuidToUrl.get(uuid);
                if (url != null && !url.isEmpty()) {
                    DataRadioStation fallback = new DataRadioStation();
                    fallback.StationUuid = uuid;
                    fallback.Name = uuidToName.get(uuid);
                    if (fallback.Name == null || fallback.Name.isEmpty()) {
                        fallback.Name = url;
                    }
                    fallback.StreamUrl = url;
                    fallback.TagsAll = "";
                    // 优先使用 M3U 中导出的图标地址，避免本地数据库未同步时只剩占位封面
                    String icon = uuidToIcon.get(uuid);
                    if (icon != null && !icon.isEmpty()) {
                        fallback.IconUrl = icon;
                    }
                    listStationsSorted.add(fallback);
                }
            }
        }
        return listStationsSorted;
    }
}
