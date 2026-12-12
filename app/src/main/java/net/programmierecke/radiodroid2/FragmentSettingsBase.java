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
import androidx.annotation.Nullable;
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
import java.util.List;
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
import net.programmierecke.radiodroid2.utils.DocumentPicker;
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

    /** 导入文件回调：接收文件 URI 执行导入。 */
    protected interface ImportUriConsumer {
        void accept(Uri uri);
    }

    protected ActivityResultLauncher<Uri> importTreePickerLauncher;
    /** 备用导入方案（小米等厂商）挂起状态：文件夹选择结果返回后续跑对应类型的列表展示 */
    protected String pendingImportExtension;
    /** 备用导入方案挂起状态：文件名特征（区分同为 .json 的设置备份与备注备份） */
    protected String pendingImportFileNameHint;
    protected ImportUriConsumer pendingImportConsumer;
    protected Runnable pendingImportSafAction;

    /**
     * 导入入口统一调度：
     * <ul>
     * <li>原生等支持 {@code EXTRA_INITIAL_URI} 的设备：直接执行 {@code safAction}
     * （SAF 选择器带初始目录定位），行为与原先完全一致；</li>
     * <li>小米/Redmi/POCO 等厂商选择器忽略该参数的设备：走备用方案——已记住备份
     * 文件夹时在应用内直接列出对应类型文件供点选（不经过厂商选择器），否则先经
     * {@code ACTION_OPEN_DOCUMENT_TREE} 选一次文件夹（持久化授权，仅首次）。</li>
     * </ul>
     *
     * @param extension    目标文件扩展名（如 "db"、"json"、"m3u"）
     * @param importAction 备用方案点选文件后的导入动作
     * @param safAction    原生设备与兜底路径：启动 SAF 文件选择器的动作
     */
    protected void importFromTreeOrPicker(@NonNull String extension,
                                          @NonNull ImportUriConsumer importAction,
                                          @NonNull Runnable safAction) {
        importFromTreeOrPicker(extension, null, importAction, safAction);
    }

    /**
     * 同上，附带文件名特征过滤：设置备份与电台备注备份扩展名相同，
     * 选文件时必须只列各自类型的备份，避免互相混入选错文件。
     *
     * @param fileNameHint 文件名特征（如 "Settings"、"Notes"），为 null 时只按扩展名过滤
     */
    protected void importFromTreeOrPicker(@NonNull String extension,
                                          @Nullable String fileNameHint,
                                          @NonNull ImportUriConsumer importAction,
                                          @NonNull Runnable safAction) {
        if (!DocumentPicker.needsAltImportFlow()) {
            safAction.run();
            return;
        }
        final Context appContext = requireContext().getApplicationContext();
        final Uri treeUri = DocumentPicker.getImportTreeUri(appContext);
        if (treeUri != null) {
            List<DocumentPicker.BackupDocument> files =
                    DocumentPicker.listTreeBackups(appContext, treeUri, extension, fileNameHint);
            if (!files.isEmpty()) {
                showTreeImportListDialog(extension, fileNameHint, importAction, files, safAction);
                return;
            }
        }
        // 首次使用备用方案（或记住的文件夹里没有对应类型文件）：选一次备份文件夹
        pendingImportExtension = extension;
        pendingImportFileNameHint = fileNameHint;
        pendingImportConsumer = importAction;
        pendingImportSafAction = safAction;
        if (importTreePickerLauncher != null) {
            importTreePickerLauncher.launch(null);
        } else {
            safAction.run();
        }
    }

    /** 备用方案的应用内文件列表对话框：点选即导入，可更换文件夹或退回系统选择器。 */
    protected void showTreeImportListDialog(@NonNull String extension,
                                            @Nullable String fileNameHint,
                                            @NonNull ImportUriConsumer importAction,
                                            @NonNull List<DocumentPicker.BackupDocument> files,
                                            @NonNull Runnable safAction) {
        CharSequence[] items = new CharSequence[files.size()];
        for (int i = 0; i < files.size(); i++) {
            items[i] = files.get(i).displayName;
        }
        new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.import_backup_list_title)
                .setItems(items, (dialog, which) -> importAction.accept(files.get(which).uri))
                .setNeutralButton(R.string.import_backup_pick_folder, (dialog, which) -> {
                    // 更换备份文件夹：重新走一次文件夹选择并续跑当前导入类型
                    pendingImportExtension = extension;
                    pendingImportFileNameHint = fileNameHint;
                    pendingImportConsumer = importAction;
                    pendingImportSafAction = safAction;
                    if (importTreePickerLauncher != null) {
                        importTreePickerLauncher.launch(null);
                    }
                })
                .setNegativeButton(R.string.import_backup_use_system_picker, (dialog, which) -> safAction.run())
                .show();
    }

    /** 清理备用导入方案的挂起状态（文件夹选择结果返回后由 FragmentSettings 调用）。 */
    protected void clearPendingImportState() {
        pendingImportExtension = null;
        pendingImportFileNameHint = null;
        pendingImportConsumer = null;
        pendingImportSafAction = null;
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
