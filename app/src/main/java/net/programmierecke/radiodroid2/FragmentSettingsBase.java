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

public abstract class FragmentSettingsBase extends PreferenceFragmentCompat {
    protected static final String TAG = "FragmentSettings";

    protected static final String TAG_SETTINGS_EXPORT_DIALOG = "settings_export";
    protected static final String TAG_SETTINGS_IMPORT_DIALOG = "settings_import";
    protected static final String TAG_NOTES_EXPORT_DIALOG = "notes_export";
    protected static final String TAG_NOTES_IMPORT_DIALOG = "notes_import";
    protected static final String TAG_FAVOURITES_EXPORT_DIALOG = "favourites_export";
    protected static final String TAG_FAVOURITES_IMPORT_DIALOG = "favourites_import";

    protected DatabaseUpdateProgressDialog updateDialog;
    protected ActivityResultLauncher<String[]> filePickerLauncher;
    protected ActivityResultLauncher<Intent> exportFileLauncher;
    protected ActivityResultLauncher<Intent> exportSettingsLauncher;
    protected ActivityResultLauncher<String[]> importSettingsLauncher;
    protected ActivityResultLauncher<Intent> exportNotesLauncher;
    protected ActivityResultLauncher<String[]> importNotesLauncher;
    protected ActivityResultLauncher<Intent> exportFavouritesLauncher;
    protected ActivityResultLauncher<String[]> importFavouritesLauncher;
    protected BroadcastReceiver timerFinishedReceiver;
    protected BroadcastReceiver databaseUpdatedReceiver;
    protected ActivityResultLauncher<String> bluetoothPermissionLauncher;
    protected ActivityResultLauncher<String> notificationPermissionLauncher;
    protected ActivityResultLauncher<String> storagePermissionLauncher;

    /** 存储权限申请期间的挂起动作：授权成功后执行，拒绝则丢弃（由 launcher 回调统一 Toast） */
    protected Runnable pendingStorageAction;

    /**
     * 存储权限统一入口：已授权或 API 33+（WRITE_EXTERNAL_STORAGE 在 33 起不再生效）直接执行，
     * 否则经 ActivityResult API 申请（替代已过时的 Fragment.requestPermissions），
     * 授权后自动续跑挂起动作。
     */
    protected void withStoragePermission(Runnable action) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            action.run();
            return;
        }

        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED) {
            action.run();
            return;
        }

        pendingStorageAction = action;
        storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
    }
    protected UpdateInfo pendingUpdateInfo;
    protected boolean dialogOpenedFromCheckbox = false;

    protected boolean isActivityUsable() {
        Activity currentActivity = getActivity();
        return isAdded() && currentActivity != null && !currentActivity.isFinishing()
                && (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN
                || !currentActivity.isDestroyed());
    }

    // 将URI转换为友好的文件路径显示
    protected String getDisplayPathFromUri(Uri uri) {
        if (uri == null) {
            return "";
        }
        
        String uriString = uri.toString();
        
        // 如果是文件URI（file://），直接返回路径
        if ("file".equals(uri.getScheme())) {
            return uri.getPath();
        }
        
        // 如果是content URI，尝试解析为友好路径
        if ("content".equals(uri.getScheme())) {
            // 尝试通过DocumentsContract解析
            if (uriString.contains("com.android.externalstorage.documents")) {
                String path = uri.getLastPathSegment();
                if (path != null) {
                    // 将 "primary:Download/filename.db" 转换为 "/storage/emulated/0/Download/filename.db"
                    if (path.startsWith("primary:")) {
                        path = "/storage/emulated/0/" + path.substring("primary:".length());
                    }
                    return path;
                }
            }
            
            // 尝试通过ContentResolver查询显示名称
            try {
                android.database.Cursor cursor = requireContext().getContentResolver().query(uri, null, null, null, null);
                if (cursor != null) {
                    try {
                        if (cursor.moveToFirst()) {
                            int displayNameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                            if (displayNameIndex >= 0) {
                                String displayName = cursor.getString(displayNameIndex);
                                if (displayName != null && !displayName.isEmpty()) {
                                    // 推断文件夹路径
                                    if (uriString.contains("Download")) {
                                        return "/storage/emulated/0/Download/" + displayName;
                                    } else if (uriString.contains("Documents")) {
                                        return "/storage/emulated/0/Documents/" + displayName;
                                    } else {
                                        return displayName;
                                    }
                                }
                            }
                        }
                    } finally {
                        cursor.close();
                    }
                }
            } catch (Exception e) {
                Log.w("FragmentSettings", "Failed to resolve display path from URI", e);
            }
        }
        
        // 无法解析时返回原始URI字符串
        return uriString;
    }

    protected void copyFile(File source, File target) throws IOException {
        try (FileInputStream inputStream = new FileInputStream(source);
             FileOutputStream outputStream = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = inputStream.read(buffer)) != -1) {
                if (length > 0) {
                    outputStream.write(buffer, 0, length);
                }
            }
            outputStream.getFD().sync();
        }
    }

    protected void deleteDatabaseSidecars(File databaseFile) {
        String path = databaseFile.getAbsolutePath();
        new File(path + "-wal").delete();
        new File(path + "-shm").delete();
        new File(path + "-journal").delete();
    }
}
