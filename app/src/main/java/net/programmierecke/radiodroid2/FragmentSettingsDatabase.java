package net.programmierecke.radiodroid2;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.annotation.SuppressLint;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.graphics.Typeface;
import android.Manifest;
import android.app.Activity;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.EditText;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.DialogFragment;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentTransaction;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;
import androidx.preference.Preference.OnPreferenceClickListener;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.mikepenz.iconics.typeface.library.community.material.CommunityMaterial;
import com.mikepenz.iconics.typeface.library.googlematerial.GoogleMaterial;
import com.bytehamster.lib.preferencesearch.SearchConfiguration;
import com.bytehamster.lib.preferencesearch.SearchPreference;
import com.rustamg.filedialogs.FileDialog;
import com.rustamg.filedialogs.OpenFileDialog;
import com.rustamg.filedialogs.SaveFileDialog;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import net.programmierecke.radiodroid2.alarm.RadioAlarmManager;
import net.programmierecke.radiodroid2.backup.SettingsBackupHelper;
import net.programmierecke.radiodroid2.interfaces.IApplicationSelected;
import net.programmierecke.radiodroid2.proxy.ProxySettingsDialog;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.lyrics.LyricsRepository;
import net.programmierecke.radiodroid2.players.exoplayer.OffloadSupportDetector;
import net.programmierecke.radiodroid2.service.DatabaseUpdateManager;
import net.programmierecke.radiodroid2.service.DatabaseUpdateWorker;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.ui.ActivityListenStats;
import net.programmierecke.radiodroid2.ui.DatabaseUpdateProgressDialog;
import net.programmierecke.radiodroid2.updater.UpdateChecker;
import net.programmierecke.radiodroid2.updater.UpdateDownloader;
import net.programmierecke.radiodroid2.updater.UpdateInfo;
import net.programmierecke.radiodroid2.webdav.WebDavBackupManager;
import net.programmierecke.radiodroid2.webdav.WebDavBackupType;
import net.programmierecke.radiodroid2.webdav.WebDavBackupWorker;
import net.programmierecke.radiodroid2.webdav.WebDavClient;
import net.programmierecke.radiodroid2.webdav.WebDavException;
import net.programmierecke.radiodroid2.webdav.WebDavSettings;
import net.programmierecke.radiodroid2.webdav.WebDavSettingsStore;

import static net.programmierecke.radiodroid2.ActivityMain.FRAGMENT_FROM_BACKSTACK;
import static net.programmierecke.radiodroid2.service.PlayerService.PLAYER_SERVICE_TIMER_FINISHED;

import android.os.PowerManager;

public abstract class FragmentSettingsDatabase extends FragmentSettingsWebDav implements FileDialog.OnFileSelectedListener {
    protected void updateDatabaseStatus(boolean success, String error) {
        updateDatabaseStatus(success, error, false);
    }
    
    protected void updateDatabaseStatus(boolean success, String error, boolean useDatabaseTimestamp) {
        Preference statusPref = findPreference("local_database_status");
        if (statusPref != null) {
            SharedPreferences prefs = getPreferenceManager().getSharedPreferences();
            SharedPreferences.Editor editor = prefs.edit();
            
            if (success) {
                // 获取本地数据库中的电台数量和更新时间
                RadioStationRepository repository = RadioStationRepository.getInstance(getContext());
                
                // 在后台线程获取数据库状态信息
                new AsyncTask<Void, Void, DatabaseStatusInfo>() {
                    @Override
                    protected DatabaseStatusInfo doInBackground(Void... voids) {
                        // 确保update_timestamp表存在
                        repository.ensureUpdateTimestampTable();
                        
                        // 从数据库获取更新时间戳
                        long timestamp;
                        if (useDatabaseTimestamp) {
                            timestamp = repository.getDatabaseUpdateTime();
                        } else {
                            // 使用当前时间更新数据库时间戳
                            timestamp = System.currentTimeMillis();
                            repository.updateDatabaseTimestamp(timestamp);
                        }
                        
                        // 从数据库获取电台数量（统一未损坏口径，与远程数量直接可比）
                        int stationCount = repository.getWorkingStationCountSync();
                        
                        return new DatabaseStatusInfo(timestamp, stationCount);
                    }
                    
                    @Override
                    protected void onPostExecute(DatabaseStatusInfo statusInfo) {
                        // 在UI线程更新状态显示
                        if (getActivity() != null && isAdded()) {
                            getActivity().runOnUiThread(() -> {
                                // 再次检查Fragment状态，防止在UI操作中Fragment已分离
                                if (isAdded() && getContext() != null) {
                                    String updateTime;
                                    if (statusInfo.timestamp > 0) {
                                        java.text.SimpleDateFormat dateFormat = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault());
                                        updateTime = dateFormat.format(new java.util.Date(statusInfo.timestamp));
                                    } else {
                                        // 如果数据库中没有时间戳，显示"数据库尚未更新"
                                        updateTime = getString(R.string.database_not_updated);
                                    }
                                    
                                    // 更新状态显示
                                    statusPref.setSummary(formatDatabaseStatusSummary(getContext(), updateTime, statusInfo.stationCount));
                                    
                                    // 更新数据库状态摘要信息
                                    String statusSummary = getString(R.string.db_status_summary, updateTime, statusInfo.stationCount);
                                    SharedPreferences.Editor editor = getPreferenceManager().getSharedPreferences().edit();
                                    editor.putString("database_status_summary", statusSummary);
                                    editor.apply();
                                    
                                    Log.d("FragmentSettings", "Database status updated from database fields: " + statusSummary);
                                }
                            });
                        }
                    }
                }.execute();
                
                // Save status to SharedPreferences
                editor.putString("local_database_last_status", "success");
                editor.apply();
            } else {
                // 显示错误状态
                statusPref.setSummary(getString(R.string.settings_local_database_status_failed, error));
                editor.putString("local_database_last_status", "failed");
                editor.putString("local_database_last_error", error);
                editor.apply();
            }
        }
    }
    
    protected void updateDatabaseStatusOnLoad() {
        Preference statusPref = findPreference("local_database_status");
        if (statusPref != null) {
            // 每次打开本地数据库更新目录时，都重新从数据库获取最新的状态信息
            RadioStationRepository repository = RadioStationRepository.getInstance(getContext());
            
            // 使用AsyncTask在后台线程获取数据库更新时间和电台数量
            new AsyncTask<Void, Void, DatabaseStatusInfo>() {
                @Override
                protected DatabaseStatusInfo doInBackground(Void... voids) {
                    // 确保update_timestamp表存在
                    repository.ensureUpdateTimestampTable();
                    
                    // 从数据库获取更新时间戳
                    long timestamp = repository.getDatabaseUpdateTime();
                    
                    // 从数据库获取电台数量（统一未损坏口径，与远程数量直接可比）
                    int stationCount = repository.getWorkingStationCountSync();
                    
                    return new DatabaseStatusInfo(timestamp, stationCount);
                }
                
                @Override
                protected void onPostExecute(DatabaseStatusInfo statusInfo) {
                    // 在UI线程更新状态显示
                    if (getActivity() != null && isAdded()) {
                        getActivity().runOnUiThread(() -> {
                            // 再次检查Fragment状态，防止在UI操作中Fragment已分离
                            if (isAdded() && getContext() != null) {
                                String updateTime;
                                if (statusInfo.timestamp > 0) {
                                    java.text.SimpleDateFormat dateFormat = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault());
                                    updateTime = dateFormat.format(new java.util.Date(statusInfo.timestamp));
                                } else {
                                    // 如果数据库中没有时间戳，显示"数据库尚未更新"
                                    updateTime = getString(R.string.database_not_updated);
                                }
                                
                                // 更新状态显示
                                statusPref.setSummary(formatDatabaseStatusSummary(getContext(), updateTime, statusInfo.stationCount));
                                
                                // 更新数据库状态摘要信息
                                String statusSummary = getString(R.string.db_status_summary, updateTime, statusInfo.stationCount);
                                SharedPreferences.Editor editor = getPreferenceManager().getSharedPreferences().edit();
                                editor.putString("database_status_summary", statusSummary);
                                editor.apply();
                                
                                Log.d("FragmentSettings", "Database status updated from database fields: " + statusSummary);
                            }
                        });
                    }
                }
            }.execute();
        }
    }
    
    // 用于存储数据库状态信息的内部类
    protected static class DatabaseStatusInfo {
        public long timestamp;
        public int stationCount;

        public DatabaseStatusInfo(long timestamp, int stationCount) {
            this.timestamp = timestamp;
            this.stationCount = stationCount;
        }
    }

    /**
     * 组装"本地数据库状态"多行摘要：最后更新时间 + 本地电台数量 + 远程电台数量。
     * 远程数量取自 ServerStatistics（全量/增量更新与启动刷新写入）；
     * 从未获取到时回退两行版，避免显示误导性的"远程电台数量: 0"。
     * 所有数字段统一施加 tnum（等宽数字）特性：系统字体默认使用比例数字，
     * 窄"1"（宽度约为其他数字的一半）会让含 1 的数字段（如 61516）看起来
     * 比纯宽数字段（如 60976）稀疏显小，用户会误读为字号不一致。
     */
    protected static CharSequence formatDatabaseStatusSummary(Context context, String updateTime, int localCount) {
        SharedPreferences stats = context.getSharedPreferences("ServerStatistics", Context.MODE_PRIVATE);
        int remoteCount = stats.getInt("stations_total", 0);
        String text;
        if (remoteCount > 0) {
            text = context.getString(R.string.settings_local_database_status_success, updateTime, localCount, remoteCount);
        } else {
            text = context.getString(R.string.settings_local_database_status_success_no_remote, updateTime, localCount);
        }
        SpannableString summary = new SpannableString(text);
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\d+").matcher(text);
        while (matcher.find()) {
            summary.setSpan(new TabularFiguresSpan(), matcher.start(), matcher.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return summary;
    }

    /**
     * 等宽数字（tabular figures）span：让每个数字占据相同水平宽度。
     * 仅影响测量与绘制的字形特性，不改变字号、字重与字体族。
     */
    protected static class TabularFiguresSpan extends android.text.style.MetricAffectingSpan {
        @Override
        public void updateMeasureState(@NonNull android.text.TextPaint paint) {
            paint.setFontFeatureSettings("tnum");
        }

        @Override
        public void updateDrawState(@NonNull android.text.TextPaint paint) {
            paint.setFontFeatureSettings("tnum");
        }
    }

    protected void getStationCountAndUpdateStatus(String lastUpdateTime, RadioStationRepository repository, Preference statusPref) {
        // 获取电台数量
        repository.getStationCount(new RadioStationRepository.StationCountCallback() {
            @Override
            public void onStationCountReceived(int count) {
                // 在UI线程更新状态显示
                if (getActivity() != null && isAdded()) {
                    getActivity().runOnUiThread(() -> {
                        // 再次检查Fragment状态，防止在UI操作中Fragment已分离
                        if (isAdded() && getContext() != null) {
                            // 更新状态显示
                            statusPref.setSummary(formatDatabaseStatusSummary(getContext(), lastUpdateTime, count));
                            
                            // 更新数据库状态摘要信息
                            String statusSummary = getString(R.string.db_status_summary, lastUpdateTime, count);
                            SharedPreferences.Editor editor = getPreferenceManager().getSharedPreferences().edit();
                            editor.putString("database_status_summary", statusSummary);
                            editor.apply();
                            
                            Log.d("FragmentSettings", "Database status updated: " + statusSummary);
                        }
                    });
                }
            }

            @Override
            public void onError(String error) {
                // 如果获取电台数量失败，只显示错误信息
                if (getActivity() != null && isAdded()) {
                    getActivity().runOnUiThread(() -> {
                        // 再次检查Fragment状态，防止在UI操作中Fragment已分离
                        if (isAdded() && getContext() != null) {
                            statusPref.setSummary(getString(R.string.settings_local_database_status_failed, error));
                            
                            // 更新数据库状态摘要信息
                            String statusSummary = getString(R.string.db_status_error, error);
                            SharedPreferences.Editor editor = getPreferenceManager().getSharedPreferences().edit();
                            editor.putString("database_status_summary", statusSummary);
                            editor.apply();
                            
                            Log.d("FragmentSettings", "Database status update failed: " + error);
                        }
                    });
                }
            }
        });
    }

    // 导出主数据库（使用SAF让用户选择保存位置）
    protected void exportDatabase() {
        new Thread(() -> {
            try {
                RadioStationRepository repository = RadioStationRepository.getInstance(requireContext());
                repository.ensureUpdateTimestampTable();
                int stationCount = repository.getStationCountSync();
                long timestamp = repository.getDatabaseUpdateTime();
                String updateTime;
                if (timestamp > 0) {
                    java.text.SimpleDateFormat dateFormat = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault());
                    updateTime = dateFormat.format(new java.util.Date(timestamp));
                } else {
                    updateTime = "unknown";
                }
                String defaultFileName = "radio_droid_database_" + updateTime + "_" + stationCount + ".db";
                
                requireActivity().runOnUiThread(() -> {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                            // API 19+ 使用系统 SAF 文件选择器
                            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            intent.addCategory(Intent.CATEGORY_OPENABLE);
                            intent.setType("application/octet-stream");
                            intent.putExtra(Intent.EXTRA_TITLE, defaultFileName);
                            exportFileLauncher.launch(intent);
                        } else {
                            // API 16-18 使用自定义文件对话框，需先申请存储权限
                            if (Utils.verifyStoragePermissions(FragmentSettingsDatabase.this, PERM_REQ_STORAGE_DB_EXPORT)) {
                                showDatabaseSaveFileDialog();
                            }
                        }
                    } catch (Exception e) {
                        Log.e("FragmentSettings", "Error launching export dialog", e);
                        Toast.makeText(requireContext(), getString(R.string.export_failed_message, e.getMessage()), Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                Log.e("FragmentSettings", "Error preparing export", e);
                requireActivity().runOnUiThread(() -> {
                    String errorMsg = e.getMessage() != null ? e.getMessage() : getString(R.string.export_failed_title);
                    Toast.makeText(requireContext(), getString(R.string.export_failed_message, errorMsg), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }
    
    // 导出主数据库到用户选择的URI
    protected void exportDatabaseToUri(Uri uri) {
        if (uri == null || !isAdded() || getContext() == null) {
            return;
        }
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        androidx.appcompat.app.AlertDialog.Builder progressBuilder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
        progressBuilder.setTitle(R.string.export_database_title);
        progressBuilder.setMessage(getString(R.string.progress_exporting_database));
        androidx.appcompat.app.AlertDialog progressDialog = progressBuilder.create();
        progressDialog.show();
        
        new Thread(() -> {
            try {
                File mainDatabaseFile = context.getDatabasePath("radio_droid_database");
                // 不关闭数据库：播放服务运行时仍在写入（播放历史等），关闭共享单例会使
                // 其他组件持有的 DAO 失效，之后换台写历史将触发
                // "connection pool has been closed" 崩溃。
                // 改为仅做 WAL checkpoint：合并后主文件完整自包含，checkpoint 之后的新写入
                // 会进入 WAL 文件而不再触碰主文件，此时拷贝主文件与运行中的数据库安全共存。
                checkpointDatabase(mainDatabaseFile);
                validateDatabaseFile(mainDatabaseFile, true);

                try (java.io.InputStream inputStream = new java.io.FileInputStream(mainDatabaseFile);
                     java.io.OutputStream outputStream = context.getContentResolver().openOutputStream(uri)) {
                    if (outputStream == null) {
                        throw new IOException("Unable to open output stream");
                    }
                    byte[] buffer = new byte[8192];
                    int length;
                    while ((length = inputStream.read(buffer)) != -1) {
                        if (length > 0) {
                            outputStream.write(buffer, 0, length);
                        }
                    }
                    outputStream.flush();
                }
                activity.runOnUiThread(() -> {
                    if (progressDialog.isShowing()) {
                        progressDialog.dismiss();
                    }
                    if (!isAdded() || getActivity() == null) {
                        return;
                    }
                    String displayPath = getDisplayPathFromUri(uri);
                    androidx.appcompat.app.AlertDialog.Builder successBuilder = new androidx.appcompat.app.AlertDialog.Builder(
                            getContext(), Utils.getAlertDialogThemeResId(getContext()));
                    successBuilder.setTitle(R.string.export_success_title);
                    successBuilder.setMessage(getString(R.string.export_success_message, displayPath));
                    successBuilder.setPositiveButton(R.string.action_ok, null);
                    successBuilder.show();
                });
            } catch (Exception e) {
                Log.e(TAG, "Failed to export data", e);
                final String errorMessage = e.getMessage() != null
                        ? e.getMessage()
                        : e.getClass().getSimpleName();
                activity.runOnUiThread(() -> {
                    if (progressDialog.isShowing()) {
                        progressDialog.dismiss();
                    }
                    if (!isAdded() || getActivity() == null) {
                        return;
                    }
                    androidx.appcompat.app.AlertDialog.Builder errorBuilder = new androidx.appcompat.app.AlertDialog.Builder(
                            getContext(), Utils.getAlertDialogThemeResId(getContext()));
                    errorBuilder.setTitle(R.string.export_failed_title);
                    errorBuilder.setMessage(getString(R.string.export_failed_message, errorMessage));
                    errorBuilder.setPositiveButton(R.string.action_ok, null);
                    errorBuilder.show();
                });
            }
        }).start();
    }

    protected void showDatabaseOpenFileDialog() {
        OpenFileDialog dialog = new OpenFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, "db");
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(requireContext()));
        dialog.show(getChildFragmentManager(), OpenFileDialog.class.getName());
    }

    protected void showDatabaseSaveFileDialog() {
        SaveFileDialog dialog = new SaveFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, "db");
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(requireContext()));
        dialog.show(getChildFragmentManager(), SaveFileDialog.class.getName());
    }

    @Override
    public void onFileSelected(FileDialog dialog, File file) {
        if (!isAdded() || getContext() == null) {
            return;
        }
        if (TAG_SETTINGS_EXPORT_DIALOG.equals(dialog.getTag())) {
            exportSettingsToUri(Uri.fromFile(file));
        } else if (TAG_SETTINGS_IMPORT_DIALOG.equals(dialog.getTag())) {
            importSettings(Uri.fromFile(file));
        } else if (TAG_NOTES_EXPORT_DIALOG.equals(dialog.getTag())) {
            exportNotesToUri(Uri.fromFile(file));
        } else if (TAG_NOTES_IMPORT_DIALOG.equals(dialog.getTag())) {
            importNotesFromUri(Uri.fromFile(file));
        } else if (TAG_FAVOURITES_EXPORT_DIALOG.equals(dialog.getTag())) {
            exportFavouritesToUri(Uri.fromFile(file));
        } else if (TAG_FAVOURITES_IMPORT_DIALOG.equals(dialog.getTag())) {
            prepareFavouritesImportFromFile(file);
        } else if (dialog instanceof OpenFileDialog) {
            importDatabase(Uri.fromFile(file));
        } else if (dialog instanceof SaveFileDialog) {
            exportDatabaseToUri(Uri.fromFile(file));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (!isAdded() || getContext() == null) {
            return;
        }
        if (requestCode == PERM_REQ_STORAGE_DB_IMPORT || requestCode == PERM_REQ_STORAGE_DB_EXPORT) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (requestCode == PERM_REQ_STORAGE_DB_IMPORT) {
                    showDatabaseOpenFileDialog();
                } else {
                    showDatabaseSaveFileDialog();
                }
            } else {
                Toast.makeText(requireContext(), R.string.error_permission_denied, Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == PERM_REQ_STORAGE_SETTINGS_IMPORT || requestCode == PERM_REQ_STORAGE_SETTINGS_EXPORT) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (requestCode == PERM_REQ_STORAGE_SETTINGS_IMPORT) {
                    showSettingsOpenFileDialog();
                } else {
                    showSettingsSaveFileDialog();
                }
            } else {
                Toast.makeText(requireContext(), R.string.error_permission_denied, Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == PERM_REQ_STORAGE_NOTES_IMPORT || requestCode == PERM_REQ_STORAGE_NOTES_EXPORT) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (requestCode == PERM_REQ_STORAGE_NOTES_IMPORT) {
                    showNotesOpenFileDialog();
                } else {
                    showNotesSaveFileDialog();
                }
            } else {
                Toast.makeText(requireContext(), R.string.error_permission_denied, Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == PERM_REQ_STORAGE_FAVOURITES_IMPORT || requestCode == PERM_REQ_STORAGE_FAVOURITES_EXPORT) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (requestCode == PERM_REQ_STORAGE_FAVOURITES_IMPORT) {
                    showFavouritesOpenFileDialog();
                } else {
                    showFavouritesSaveFileDialog();
                }
            } else {
                Toast.makeText(requireContext(), R.string.error_permission_denied, Toast.LENGTH_LONG).show();
            }
        }
    }

    protected static final long MAX_DATABASE_IMPORT_SIZE = 512L * 1024L * 1024L;

    // exportMode=true 时用于导出流程（源数据库），使用导出专用提示；否则用于导入流程（备份/导入文件）。
    protected void validateDatabaseFile(File databaseFile, boolean exportMode) throws IOException {
        // 根据导入/导出流程选择对应的错误文案，避免导出时报出“导入…”的误导信息
        String invalidMsg = getString(exportMode ? R.string.export_database_corrupted : R.string.import_failed_invalid);
        String emptyMsg = getString(exportMode ? R.string.export_database_empty : R.string.import_failed_empty);
        String corruptedMsg = getString(exportMode ? R.string.export_database_corrupted : R.string.error_database_corrupted);
        if (databaseFile == null || !databaseFile.isFile()) {
            throw new IOException(invalidMsg);
        }
        if (databaseFile.length() <= 0 || databaseFile.length() > MAX_DATABASE_IMPORT_SIZE) {
            throw new IOException(databaseFile.length() <= 0 ? emptyMsg : invalidMsg);
        }
        try (FileInputStream inputStream = new FileInputStream(databaseFile)) {
            byte[] header = new byte[16];
            int read = inputStream.read(header);
            byte[] expected = new byte[] {
                    'S', 'Q', 'L', 'i', 't', 'e', ' ', 'f', 'o', 'r', 'm', 'a', 't', ' ', '3', 0
            };
            if (read != expected.length || !java.util.Arrays.equals(header, expected)) {
                throw new IOException(invalidMsg);
            }
        }

        SQLiteDatabase database = null;
        Cursor cursor = null;
        try {
            // 数据库含 FTS4 虚表，PRAGMA integrity_check 校验 FTS 倒排索引时会写入临时校验页，
            // 用 OPEN_READONLY 会报 "attempt to write a readonly database"（详见 WebDavBackupManager），
            // 因此导出/导入校验均使用 OPEN_READWRITE。
            database = SQLiteDatabase.openDatabase(
                    databaseFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE);
            cursor = database.rawQuery("PRAGMA integrity_check", null);
            if (!cursor.moveToFirst() || !"ok".equalsIgnoreCase(cursor.getString(0))) {
                throw new IOException(corruptedMsg);
            }
            cursor.close();
            cursor = database.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name IN (?, ?, ?, ?)",
                    new String[] {"radio_stations", "song_history", "update_timestamp", "radio_stations_fts"});
            int tableCount = cursor.getCount();
            if (tableCount < 3) {
                throw new IOException(invalidMsg);
            }
            cursor.close();
            // radio_stations 必须非空，否则导入后会出现"成功但零电台"的假成功，
            // 拦截 schema 被自动清空或工具导出的空表，避免静默导入一个空数据库。
            cursor = database.rawQuery("SELECT EXISTS(SELECT 1 FROM radio_stations LIMIT 1)", null);
            boolean hasStations = cursor.moveToFirst() && cursor.getInt(0) > 0;
            if (!hasStations) {
                throw new IOException(emptyMsg);
            }
        } catch (SQLiteException e) {
            throw new IOException(corruptedMsg, e);
        } finally {
            if (cursor != null) {
                cursor.close();
            }
            if (database != null) {
                database.close();
            }
        }
    }

    // 将 WAL 日志合并回主库文件（wal_checkpoint TRUNCATE），确保导出的 .db 文件包含全部已提交数据。
    protected void checkpointDatabase(File databaseFile) {
        SQLiteDatabase database = null;
        try {
            database = SQLiteDatabase.openDatabase(
                    databaseFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE);
            // wal_checkpoint 返回结果集，必须用 rawQuery 执行并消费游标
            try (Cursor checkpointCursor = database.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
                checkpointCursor.moveToFirst();
            }
        } catch (SQLiteException e) {
            Log.e(TAG, "checkpointDatabase: wal_checkpoint failed", e);
        } finally {
            if (database != null) {
                database.close();
            }
        }
    }



    protected void replaceDatabaseFile(File mainDatabaseFile, File importedFile) throws IOException {
        File backupFile = new File(mainDatabaseFile.getParentFile(), mainDatabaseFile.getName() + ".backup");
        File replacementFile = new File(mainDatabaseFile.getParentFile(), mainDatabaseFile.getName() + ".replacement");
        if (replacementFile.exists() && !replacementFile.delete()) {
            throw new IOException(getString(R.string.error_cannot_delete_old_db));
        }
        copyFile(importedFile, replacementFile);
        validateDatabaseFile(replacementFile, false);
        if (backupFile.exists() && !backupFile.delete()) {
            throw new IOException(getString(R.string.error_cannot_delete_old_db));
        }
        if (mainDatabaseFile.exists() && !mainDatabaseFile.renameTo(backupFile)) {
            throw new IOException(getString(R.string.error_cannot_delete_old_db));
        }
        deleteDatabaseSidecars(mainDatabaseFile);
        if (!replacementFile.renameTo(mainDatabaseFile)) {
            if (mainDatabaseFile.exists()) {
                mainDatabaseFile.delete();
            }
            if (backupFile.exists()) {
                backupFile.renameTo(mainDatabaseFile);
            }
            throw new IOException(getString(R.string.error_database_corrupted));
        }
        try {
            validateDatabaseFile(mainDatabaseFile, false);
        } catch (IOException e) {
            mainDatabaseFile.delete();
            if (backupFile.exists()) {
                backupFile.renameTo(mainDatabaseFile);
            }
            throw e;
        }
        backupFile.delete();
    }

    // 从外部存储导入主数据库
    protected void importDatabase(Uri uri) {
        if (uri == null || !isAdded() || getContext() == null) {
            return;
        }
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        androidx.appcompat.app.AlertDialog.Builder progressBuilder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
        progressBuilder.setTitle(R.string.import_database_title);
        progressBuilder.setMessage(getString(R.string.progress_importing_database));
        androidx.appcompat.app.AlertDialog progressDialog = progressBuilder.create();
        progressDialog.show();
        
        new Thread(() -> {
            try {
                File mainDatabaseFile = context.getDatabasePath("radio_droid_database");
                File databaseDir = mainDatabaseFile.getParentFile();
                if (databaseDir == null || (!databaseDir.exists() && !databaseDir.mkdirs())) {
                    throw new IOException(getString(R.string.error_target_file_not_exist));
                }

                File tempImportFile = new File(databaseDir, "radio_droid_database_import_temp.db");
                if (tempImportFile.exists() && !tempImportFile.delete()) {
                    throw new IOException(getString(R.string.import_failed_invalid));
                }

                long totalCopied = 0;
                try (java.io.InputStream inputStream = context.getContentResolver().openInputStream(uri);
                     java.io.FileOutputStream outputStream = new java.io.FileOutputStream(tempImportFile)) {
                    if (inputStream == null) {
                        throw new IOException(getString(R.string.import_failed_invalid));
                    }
                    byte[] buffer = new byte[8192];
                    int length;
                    while ((length = inputStream.read(buffer)) != -1) {
                        if (length > 0) {
                            totalCopied += length;
                            if (totalCopied > MAX_DATABASE_IMPORT_SIZE) {
                                throw new IOException(getString(R.string.import_failed_invalid));
                            }
                            outputStream.write(buffer, 0, length);
                        }
                    }
                    outputStream.getFD().sync();
                }
                if (totalCopied == 0) {
                    throw new IOException(getString(R.string.import_failed_empty));
                }
                validateDatabaseFile(tempImportFile, false);

                RadioStationRepository repository = RadioStationRepository.getInstance(context);
                repository.closeDatabase();
                replaceDatabaseFile(mainDatabaseFile, tempImportFile);
                if (tempImportFile.exists() && !tempImportFile.delete()) {
                    Log.w(TAG, "Unable to delete temporary import file");
                }
                repository.reinitializeDatabase(context);
                repository.ensureUpdateTimestampTable();
                int stationCount = repository.getStationCountSync();
                // 替换后若电台数为 0：数据库被自动迁移清空或不含数据，明确报错而非"成功但零电台"假成功
                if (stationCount <= 0) {
                    throw new IOException(getString(R.string.import_failed_empty));
                }

                Log.d(TAG, "数据库导入成功，电台数量: " + stationCount);
                final long dbUpdateTime = repository.getDatabaseUpdateTime();
                final int finalStationCount = stationCount;
                long finalUpdateTime = dbUpdateTime;
                if (finalUpdateTime <= 0) {
                    try {
                        String fileName = null;
                        try (android.database.Cursor cursor = requireContext().getContentResolver().query(uri, null, null, null, null)) {
                            if (cursor != null && cursor.moveToFirst()) {
                                int nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                                if (nameIndex >= 0) {
                                    fileName = cursor.getString(nameIndex);
                                }
                            }
                        }
                        
                        Log.d("FragmentSettings", "导入的文件名: " + fileName);
                        
                        if (fileName != null) {
                            java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("radio_droid_database_(\\d{8})_(\\d{6})_\\d+\\.db");
                            java.util.regex.Matcher matcher = pattern.matcher(fileName);
                            
                            if (matcher.find()) {
                                String dateStr = matcher.group(1);
                                String timeStr = matcher.group(2);
                                String dateTimeStr = dateStr + timeStr;
                                
                                java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.getDefault());
                                java.util.Date date = format.parse(dateTimeStr);
                                finalUpdateTime = date.getTime();
                                
                                Log.d("FragmentSettings", "从文件名提取的时间戳: " + finalUpdateTime);
                                
                                repository.updateDatabaseTimestamp(finalUpdateTime);
                                Log.d("FragmentSettings", "已更新数据库时间戳: " + finalUpdateTime);
                            } else {
                                Log.d("FragmentSettings", "无法从文件名提取时间戳");
                            }
                        }
                    } catch (Exception e) {
                        Log.e("FragmentSettings", "从文件名提取时间戳失败", e);
                    }
                }
                
                final long finalUpdateTimeForLambda = finalUpdateTime;
                
                requireActivity().runOnUiThread(() -> {
                    progressDialog.dismiss();
                    
                    String updateTime;
                    if (finalUpdateTimeForLambda > 0) {
                        java.text.SimpleDateFormat dateFormat = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault());
                        updateTime = dateFormat.format(new java.util.Date(finalUpdateTimeForLambda));
                        Log.d("FragmentSettings", "格式化的更新时间: " + updateTime);
                    } else {
                        updateTime = getString(R.string.database_not_updated);
                        Log.d("FragmentSettings", "数据库中没有时间戳且无法从文件名提取，显示数据库尚未更新");
                    }
                    
                    SharedPreferences prefs = getPreferenceManager().getSharedPreferences();
                    SharedPreferences.Editor editor = prefs.edit();
                    editor.putString("local_database_last_status", "success");
                    editor.putString("local_database_last_update", updateTime);
                    editor.putString("database_status_summary", getString(R.string.last_update, updateTime, finalStationCount));
                    editor.apply();
                    
                    Log.d("FragmentSettings", "已保存数据库状态到SharedPreferences: " + updateTime);
                    
                    androidx.appcompat.app.AlertDialog.Builder successBuilder = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
                    successBuilder.setTitle(R.string.import_success_title);
                    successBuilder.setMessage(getString(R.string.import_success_message, finalStationCount));
                    successBuilder.setPositiveButton(R.string.action_ok, (dialog, which) -> {
                        PreferenceManager.getDefaultSharedPreferences(getContext()).edit().commit();
                        
                        Intent intent = new Intent(requireContext(), ActivityMain.class);
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                        startActivity(intent);
                        requireActivity().finish();
                        System.exit(0);
                    });
                    successBuilder.setCancelable(false);
                    successBuilder.show();
                });
                
            } catch (Exception e) {
                Log.e("FragmentSettings", "导入数据库失败", e);
                final String errorMessage = e.getMessage() != null
                        ? e.getMessage()
                        : e.getClass().getSimpleName();
                activity.runOnUiThread(() -> {
                    if (progressDialog.isShowing()) {
                        progressDialog.dismiss();
                    }
                    if (!isAdded() || getActivity() == null) {
                        return;
                    }
                    androidx.appcompat.app.AlertDialog.Builder errorBuilder = new androidx.appcompat.app.AlertDialog.Builder(
                            getContext(), Utils.getAlertDialogThemeResId(getContext()));
                    errorBuilder.setTitle(R.string.import_failed_title);
                    errorBuilder.setMessage(getString(R.string.import_failed_message, errorMessage));
                    errorBuilder.setPositiveButton(R.string.action_ok, null);
                    errorBuilder.show();
                });
            }
        }).start();
    }
}
