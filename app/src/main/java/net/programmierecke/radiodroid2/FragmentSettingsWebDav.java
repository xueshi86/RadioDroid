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
import android.os.Looper;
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
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.programmierecke.radiodroid2.utils.DocumentPicker;
import net.programmierecke.radiodroid2.alarm.RadioAlarmManager;
import net.programmierecke.radiodroid2.backup.SettingsBackupHelper;
import net.programmierecke.radiodroid2.interfaces.IApplicationSelected;
import net.programmierecke.radiodroid2.proxy.ProxySettingsDialog;
import net.programmierecke.radiodroid2.database.RadioStationRepository;
import net.programmierecke.radiodroid2.station.StationNoteManager;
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

public abstract class FragmentSettingsWebDav extends FragmentSettingsBase {
    protected final Handler webDavHandler = new Handler(Looper.getMainLooper());
    protected int webDavCheckVersion;
    protected boolean webDavCheckActive;
    protected boolean webDavBlinkGreen;
    /** 是否有 WebDAV 备份/恢复任务正在进行（进行中禁止再次发起） */
    protected boolean webDavTaskActive;
    protected androidx.lifecycle.LiveData<java.util.List<androidx.work.WorkInfo>> webDavWorkLiveData;
    protected androidx.lifecycle.Observer<java.util.List<androidx.work.WorkInfo>> webDavWorkObserver;
    protected final Runnable webDavBlinkRunnable = new Runnable() {
        @Override
        public void run() {
            if (!webDavCheckActive || !isAdded()) return;
            webDavBlinkGreen = !webDavBlinkGreen;
            Preference preference = findPreference("webdav_configure");
            if (preference != null) {
                try {
                    WebDavSettings settings = new WebDavSettingsStore(requireContext()).load();
                    if (settings != null) {
                        preference.setSummary(statusSummary(getString(R.string.webdav_connectivity_checking, settings.getUsername()), webDavBlinkGreen ? statusColor(STATUS_OK) : statusColor(STATUS_NEUTRAL)));
                    }
                } catch (WebDavException ignored) {
                    return;
                }
            }
            webDavHandler.postDelayed(this, 500);
        }
    };

    protected void setupWebDavPreferences() {
        Preference configure = findPreference("webdav_configure");
        Preference backup = findPreference("webdav_backup");
        Preference restore = findPreference("webdav_restore");
        if (configure == null || backup == null || restore == null) return;
        refreshWebDavSummary();
        configure.setOnPreferenceClickListener(preference -> {
            showWebDavConfigurationDialog();
            return true;
        });
        backup.setOnPreferenceClickListener(preference -> {
            showWebDavOperationDialog(false);
            return true;
        });
        restore.setOnPreferenceClickListener(preference -> {
            showWebDavOperationDialog(true);
            return true;
        });
        // 「应用设置备份」分组：本机单独导入/导出全部设置（与 WebDAV 无关）
        Preference exportSettingsPref = findPreference("export_settings");
        if (exportSettingsPref != null) {
            exportSettingsPref.setOnPreferenceClickListener(preference -> {
                startSettingsExport();
                return true;
            });
        }
        Preference importSettingsPref = findPreference("import_settings");
        if (importSettingsPref != null) {
            importSettingsPref.setOnPreferenceClickListener(preference -> {
                confirmSettingsImport();
                return true;
            });
        }
        // 电台备注独立导入/导出（Issue #54）
        Preference exportNotesPref = findPreference("export_notes");
        if (exportNotesPref != null) {
            exportNotesPref.setOnPreferenceClickListener(preference -> {
                startNotesExport();
                return true;
            });
        }
        Preference importNotesPref = findPreference("import_notes");
        if (importNotesPref != null) {
            importNotesPref.setOnPreferenceClickListener(preference -> {
                startNotesImport();
                return true;
            });
        }
        // 收藏电台独立导入/导出（M3U）：与应用设置、电台备注文件互不混合
        Preference exportFavouritesPref = findPreference("export_favourites");
        if (exportFavouritesPref != null) {
            exportFavouritesPref.setOnPreferenceClickListener(preference -> {
                startFavouritesExport();
                return true;
            });
        }
        Preference importFavouritesPref = findPreference("import_favourites");
        if (importFavouritesPref != null) {
            importFavouritesPref.setOnPreferenceClickListener(preference -> {
                startFavouritesImport();
                return true;
            });
        }
    }

    // ==================== 本机应用设置导入 / 导出（复用 SettingsBackupHelper） ====================

    protected void startSettingsExport() {
        if (!isActivityUsable()) return;
        // 数量段表示本次实际导出的设置项数量
        int settingsCount = SettingsBackupHelper.countExportableKeys(requireContext());
        String defaultFileName = Utils.buildExportFileName("Settings", settingsCount, SettingsBackupHelper.FILE_EXTENSION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            try {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/json");
                intent.putExtra(Intent.EXTRA_TITLE, defaultFileName);
                // 与导入一致：优先定位到上次导出目录
                DocumentPicker.applyInitialUri(requireContext(), intent, DocumentPicker.KEY_SETTINGS);
                exportSettingsLauncher.launch(intent);
            } catch (Exception e) {
                Log.e(TAG, "Error launching settings export dialog", e);
                Toast.makeText(requireContext(), getString(R.string.settings_export_failed, String.valueOf(e.getMessage())), Toast.LENGTH_LONG).show();
            }
        } else {
            withStoragePermission(this::showSettingsSaveFileDialog);
        }
    }

    protected void confirmSettingsImport() {
        if (!isActivityUsable()) return;
        new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.import_settings_title)
                .setMessage(R.string.settings_import_message)
                .setPositiveButton(R.string.import_settings_title, (dialog, which) -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                        // 原生设备：SAF 选择器带初始目录定位，行为不变；
                        // 小米等厂商：选一次备份文件夹后应用内直接列文件导入
                        // 文件名特征 "Settings"：与电台备注（同为 .json）互不交叉
                        importFromTreeOrPicker(SettingsBackupHelper.FILE_EXTENSION, "Settings",
                                FragmentSettingsWebDav.this::importSettings,
                                () -> importSettingsLauncher.launch(new String[]{"*/*"}));
                    } else {
                        withStoragePermission(FragmentSettingsWebDav.this::showSettingsOpenFileDialog);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    protected void exportSettingsToUri(Uri uri) {
        if (uri == null || !isAdded() || getContext() == null) return;
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) return;
        androidx.appcompat.app.AlertDialog progressDialog = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.export_settings_title)
                .setMessage(R.string.settings_export_in_progress)
                .create();
        progressDialog.show();
        new Thread(() -> {
            int count = 0;
            Exception failure = null;
            try {
                java.io.OutputStream output = context.getContentResolver().openOutputStream(uri);
                if (output == null) throw new IOException("Unable to open output stream");
                try {
                    count = SettingsBackupHelper.export(context, output);
                } finally {
                    output.close();
                }
            } catch (Exception e) {
                failure = e;
            }
            final int exportedCount = count;
            final Exception error = failure;
            if (error == null) {
                DocumentPicker.rememberExport(context, DocumentPicker.KEY_SETTINGS, uri);
            }
            activity.runOnUiThread(() -> {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (!isAdded()) return;
                if (error == null) {
                    showSimpleDialog(R.string.export_settings_title,
                            getString(R.string.settings_export_success, getDisplayPathFromUri(uri), exportedCount));
                } else {
                    showSimpleDialog(R.string.export_settings_title,
                            getString(R.string.settings_export_failed, String.valueOf(error.getMessage())));
                }
            });
        }, "SettingsExport").start();
    }

    protected void importSettings(Uri uri) {
        if (uri == null || !isAdded() || getContext() == null) return;
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) return;
        androidx.appcompat.app.AlertDialog progressDialog = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.import_settings_title)
                .setMessage(R.string.settings_import_in_progress)
                .create();
        progressDialog.show();
        new Thread(() -> {
            int count = 0;
            Exception failure = null;
            try {
                java.io.InputStream input = context.getContentResolver().openInputStream(uri);
                if (input == null) throw new IOException("Unable to open input stream");
                try {
                    count = SettingsBackupHelper.importFrom(context, input);
                    // 闹钟已随设置写入本地，但只注册在开机/响铃后，这里补一次注册
                    RadioAlarmManager.reregisterAll(context);
                } finally {
                    input.close();
                }
            } catch (Exception e) {
                failure = e;
            }
            final int importedCount = count;
            final Exception error = failure;
            activity.runOnUiThread(() -> {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (!isAdded()) return;
                if (error == null) {
                    // 导入写回的是默认 SharedPreferences；刷新常驻内存的收藏/历史，
                    // 否则界面仍是旧列表，且下一次保存会把刚导入的内容覆盖回去
                    ((RadioDroidApp) context).reloadUserDataFromPreferences();
                    Toast.makeText(context, getString(R.string.settings_import_success, importedCount), Toast.LENGTH_SHORT).show();
                    // 设置导入后自动重启应用，使主题/语言/紧凑模式等全部设置生效
                    restartApplicationForSettings();
                } else {
                    boolean invalid = error instanceof IOException;
                    showSimpleDialog(R.string.import_settings_title,
                            getString(invalid ? R.string.settings_import_invalid : R.string.settings_import_failed, String.valueOf(error.getMessage())));
                }
            });
        }, "SettingsImport").start();
    }

    /**
     * 应用设置导入成功后自动重启界面。
     * 与原先「立即重启」按钮的行为一致：重建 Activity 会重新读取主题、语言、紧凑模式等设置，
     * 无需用户再手动确认。
     */
    protected void restartApplicationForSettings() {
        Activity activity = getActivity();
        if (activity != null) {
            activity.recreate();
        }
    }

    protected void showSimpleDialog(int titleRes, String message) {
        new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(titleRes)
                .setMessage(message)
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }

    protected void showSettingsSaveFileDialog() {
        SaveFileDialog dialog = new SaveFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, SettingsBackupHelper.FILE_EXTENSION);
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(requireContext()));
        dialog.show(getChildFragmentManager(), TAG_SETTINGS_EXPORT_DIALOG);
    }

    protected void showSettingsOpenFileDialog() {
        OpenFileDialog dialog = new OpenFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, SettingsBackupHelper.FILE_EXTENSION);
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(requireContext()));
        dialog.show(getChildFragmentManager(), TAG_SETTINGS_IMPORT_DIALOG);
    }

    // ==================== 电台备注独立导入 / 导出（Issue #54） ====================
    // 备注数据独立存放（SharedPreferences 的 station_notes 键），
    // 文件格式 {"version":1,"notes":{uuid:note}}，与收藏/数据库/设置文件互不混合。

    protected void startNotesExport() {
        if (!isActivityUsable()) return;
        RadioDroidApp app = (RadioDroidApp) requireActivity().getApplication();
        if (app.getStationNoteManager().isEmpty()) {
            // 无任何备注：明确告知导出文件将为空，避免误以为备份了数据
            new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                    .setTitle(R.string.note_export_title)
                    .setMessage(R.string.note_export_empty_confirm)
                    .setPositiveButton(R.string.note_export_empty_proceed, (dialog, which) -> launchNotesExportPicker())
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        launchNotesExportPicker();
    }

    protected void launchNotesExportPicker() {
        if (!isActivityUsable()) return;
        int noteCount = ((RadioDroidApp) requireContext().getApplicationContext()).getStationNoteManager().count();
        String defaultFileName = Utils.buildExportFileName("Notes", noteCount, "json");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            try {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/json");
                intent.putExtra(Intent.EXTRA_TITLE, defaultFileName);
                // 与导入一致：优先定位到上次导出目录
                DocumentPicker.applyInitialUri(requireContext(), intent, DocumentPicker.KEY_NOTES);
                exportNotesLauncher.launch(intent);
            } catch (Exception e) {
                Log.e(TAG, "Error launching notes export dialog", e);
                Toast.makeText(requireContext(), getString(R.string.note_export_failed, String.valueOf(e.getMessage())), Toast.LENGTH_LONG).show();
            }
        } else {
            withStoragePermission(this::showNotesSaveFileDialog);
        }
    }

    protected void startNotesImport() {
        if (!isActivityUsable()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            // 原生设备：SAF 选择器带初始目录定位，行为不变；
            // 小米等厂商：选一次备份文件夹后应用内直接列文件导入
            // 文件名特征 "Notes"：与设置备份（同为 .json）互不交叉
            importFromTreeOrPicker("json", "Notes",
                    this::importNotesFromUri,
                    () -> importNotesLauncher.launch(new String[]{"*/*"}));
        } else {
            withStoragePermission(this::showNotesOpenFileDialog);
        }
    }

    protected void showNotesSaveFileDialog() {
        SaveFileDialog dialog = new SaveFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, "json");
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(requireContext()));
        dialog.show(getChildFragmentManager(), TAG_NOTES_EXPORT_DIALOG);
    }

    protected void showNotesOpenFileDialog() {
        OpenFileDialog dialog = new OpenFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, "json");
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(requireContext()));
        dialog.show(getChildFragmentManager(), TAG_NOTES_IMPORT_DIALOG);
    }

    protected void exportNotesToUri(Uri uri) {
        if (uri == null || !isAdded() || getContext() == null) return;
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) return;
        new Thread(() -> {
            Exception failure = null;
            int count = 0;
            try {
                RadioDroidApp app = (RadioDroidApp) context;
                count = app.getStationNoteManager().count();
                java.io.OutputStream output = context.getContentResolver().openOutputStream(uri);
                if (output == null) throw new java.io.IOException("Unable to open output stream");
                try {
                    output.write(app.getStationNoteManager().exportToJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    output.flush();
                } finally {
                    output.close();
                }
            } catch (Exception e) {
                failure = e;
            }
            final Exception error = failure;
            final int exportedCount = count;
            if (error == null) {
                DocumentPicker.rememberExport(context, DocumentPicker.KEY_NOTES, uri);
            }
            activity.runOnUiThread(() -> {
                if (!isAdded()) return;
                if (error == null) {
                    showSimpleDialog(R.string.note_export_title,
                            getString(R.string.note_export_success, getDisplayPathFromUri(uri), exportedCount));
                } else {
                    showSimpleDialog(R.string.note_export_title,
                            getString(R.string.note_export_failed, String.valueOf(error.getMessage())));
                }
            });
        }, "NotesExport").start();
    }

    protected void importNotesFromUri(Uri uri) {
        if (uri == null || !isAdded() || getContext() == null) return;
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) return;
        new Thread(() -> {
            Exception failure = null;
            int imported = 0;
            int skipped = 0;
            try {
                java.io.InputStream input = context.getContentResolver().openInputStream(uri);
                if (input == null) throw new java.io.IOException("Unable to open input stream");
                String json;
                try {
                    java.util.Scanner scanner = new java.util.Scanner(input, "UTF-8").useDelimiter("\\A");
                    json = scanner.hasNext() ? scanner.next() : "";
                } finally {
                    input.close();
                }
                // 先解析后落盘：格式无效时本地备注不受影响
                RadioDroidApp app = (RadioDroidApp) context;
                // 空文件（0 字节）视为空集导入：合法但无数据，本地备注不变
                if (!json.trim().isEmpty()) {
                    StationNoteManager.ImportResult result = app.getStationNoteManager().importFromJson(json);
                    imported = result.imported;
                    skipped = result.skipped;
                }
            } catch (org.json.JSONException e) {
                failure = e;
            } catch (Exception e) {
                failure = e;
            }
            final Exception error = failure;
            final int importedCount = imported;
            final int skippedCount = skipped;
            activity.runOnUiThread(() -> {
                if (!isAdded()) return;
                if (error == null) {
                    if (importedCount > 0 || skippedCount > 0) {
                        showSimpleDialog(R.string.note_import_title,
                                getString(R.string.note_import_success, importedCount, skippedCount));
                    } else {
                        // 空文件/无有效条目：合法但无数据，明确告知本地备注未被改动
                        showSimpleDialog(R.string.note_import_title, getString(R.string.note_import_empty));
                    }
                } else if (error instanceof org.json.JSONException) {
                    showSimpleDialog(R.string.note_import_title, getString(R.string.note_import_invalid));
                } else {
                    showSimpleDialog(R.string.note_import_title,
                            getString(R.string.note_import_failed, String.valueOf(error.getMessage())));
                }
            });
        }, "NotesImport").start();
    }

    // ==================== 收藏电台独立导入 / 导出（M3U） ====================
    // 收藏不再包含在应用设置备份文件中：这里提供与收藏页导出按钮完全一致的 M3U 文件，
    // 导入时统一让用户选择「合并」或「覆盖」。

    protected void startFavouritesExport() {
        if (!isActivityUsable()) return;
        RadioDroidApp app = (RadioDroidApp) requireActivity().getApplication();
        int count = app.getFavouriteManager().getList().size();
        String defaultFileName = Utils.buildExportFileName("Favorites", count, "m3u");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            try {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("audio/x-mpegurl");
                intent.putExtra(Intent.EXTRA_TITLE, defaultFileName);
                // 与导入一致：优先定位到上次导出目录
                DocumentPicker.applyInitialUri(requireContext(), intent, DocumentPicker.KEY_FAVOURITES);
                exportFavouritesLauncher.launch(intent);
            } catch (Exception e) {
                Log.e(TAG, "Error launching favourites export dialog", e);
                Toast.makeText(requireContext(), getString(R.string.error_save_file_failed, String.valueOf(e.getMessage())), Toast.LENGTH_LONG).show();
            }
        } else {
            withStoragePermission(this::showFavouritesSaveFileDialog);
        }
    }

    protected void startFavouritesImport() {
        if (!isActivityUsable()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            // 原生设备：SAF 选择器带初始目录定位，行为不变；
            // 小米等厂商：选一次备份文件夹后应用内直接列文件导入
            importFromTreeOrPicker("m3u",
                    this::prepareFavouritesImportFromUri,
                    () -> importFavouritesLauncher.launch(new String[]{"*/*"}));
        } else {
            withStoragePermission(this::showFavouritesOpenFileDialog);
        }
    }

    protected void showFavouritesSaveFileDialog() {
        SaveFileDialog dialog = new SaveFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, "m3u");
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(requireContext()));
        dialog.show(getChildFragmentManager(), TAG_FAVOURITES_EXPORT_DIALOG);
    }

    protected void showFavouritesOpenFileDialog() {
        OpenFileDialog dialog = new OpenFileDialog();
        Bundle args = new Bundle();
        args.putString(FileDialog.EXTENSION, "m3u");
        args.putSerializable(FileDialog.START_DIRECTORY, Environment.getExternalStorageDirectory());
        dialog.setArguments(args);
        dialog.setStyle(DialogFragment.STYLE_NO_TITLE, Utils.getAlertDialogThemeResId(requireContext()));
        dialog.show(getChildFragmentManager(), TAG_FAVOURITES_IMPORT_DIALOG);
    }

    protected void exportFavouritesToUri(Uri uri) {
        if (uri == null || !isAdded() || getContext() == null) return;
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) return;
        new Thread(() -> {
            Exception failure = null;
            int count = 0;
            try {
                RadioDroidApp app = (RadioDroidApp) context;
                count = app.getFavouriteManager().getList().size();
                java.io.OutputStream output = context.getContentResolver().openOutputStream(uri);
                if (output == null) throw new IOException("Unable to open output stream");
                try {
                    if (!app.getFavouriteManager().SaveM3UToStream(output)) {
                        throw new IOException("Unable to write playlist");
                    }
                } finally {
                    output.close();
                }
            } catch (Exception e) {
                failure = e;
            }
            final Exception error = failure;
            final int exportedCount = count;
            if (error == null) {
                DocumentPicker.rememberExport(context, DocumentPicker.KEY_FAVOURITES, uri);
            }
            activity.runOnUiThread(() -> {
                if (!isAdded()) return;
                if (error == null) {
                    showSimpleDialog(R.string.nav_item_save_playlist,
                            getString(R.string.favourites_export_success, getDisplayPathFromUri(uri), exportedCount));
                } else {
                    showSimpleDialog(R.string.nav_item_save_playlist,
                            getString(R.string.error_save_file_failed, String.valueOf(error.getMessage())));
                }
            });
        }, "FavouritesExport").start();
    }

    /** 先解析文件，再让用户选择合并或覆盖；解析失败时本地收藏不受影响。 */
    protected void prepareFavouritesImportFromUri(Uri uri) {
        if (uri == null || !isAdded() || getContext() == null) return;
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) return;
        new Thread(() -> {
            List<net.programmierecke.radiodroid2.station.DataRadioStation> stations = null;
            Exception failure = null;
            try {
                RadioDroidApp app = (RadioDroidApp) context;
                java.io.InputStream input = context.getContentResolver().openInputStream(uri);
                if (input == null) throw new IOException("Unable to open input stream");
                try (java.io.InputStreamReader reader = new java.io.InputStreamReader(input, java.nio.charset.Charset.forName("UTF-8"))) {
                    stations = app.getFavouriteManager().LoadM3UReader(reader);
                }
            } catch (Exception e) {
                failure = e;
            }
            final List<net.programmierecke.radiodroid2.station.DataRadioStation> parsed = stations;
            final Exception error = failure;
            activity.runOnUiThread(() -> {
                if (!isAdded()) return;
                if (error != null) {
                    showSimpleDialog(R.string.nav_item_load_playlist,
                            getString(R.string.error_import_failed, String.valueOf(error.getMessage())));
                } else if (parsed == null || parsed.isEmpty()) {
                    showSimpleDialog(R.string.nav_item_load_playlist, getString(R.string.error_import_failed_parse));
                } else {
                    showFavouritesImportModeDialog(parsed);
                }
            });
        }, "FavouritesImportParse").start();
    }

    /** API 16-18 自定义文件选择器回调：同样走「先解析、再选择合并/覆盖」。 */
    protected void prepareFavouritesImportFromFile(File file) {
        if (file == null || !isAdded() || getContext() == null) return;
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) return;
        new Thread(() -> {
            List<net.programmierecke.radiodroid2.station.DataRadioStation> stations = null;
            Exception failure = null;
            try {
                RadioDroidApp app = (RadioDroidApp) context;
                try (java.io.InputStreamReader reader = new java.io.InputStreamReader(
                        new java.io.FileInputStream(file), java.nio.charset.Charset.forName("UTF-8"))) {
                    stations = app.getFavouriteManager().LoadM3UReader(reader);
                }
            } catch (Exception e) {
                failure = e;
            }
            final List<net.programmierecke.radiodroid2.station.DataRadioStation> parsed = stations;
            final Exception error = failure;
            activity.runOnUiThread(() -> {
                if (!isAdded()) return;
                if (error != null) {
                    showSimpleDialog(R.string.nav_item_load_playlist,
                            getString(R.string.error_import_failed, String.valueOf(error.getMessage())));
                } else if (parsed == null || parsed.isEmpty()) {
                    showSimpleDialog(R.string.nav_item_load_playlist, getString(R.string.error_import_failed_parse));
                } else {
                    showFavouritesImportModeDialog(parsed);
                }
            });
        }, "FavouritesImportParse").start();
    }

    private void showFavouritesImportModeDialog(List<net.programmierecke.radiodroid2.station.DataRadioStation> stations) {
        if (!isActivityUsable()) return;
        android.view.ContextThemeWrapper themedContext = new android.view.ContextThemeWrapper(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
        View dialogView = android.view.LayoutInflater.from(themedContext)
                .inflate(R.layout.dialog_webdav_restore_favourites, null, false);
        ((TextView) dialogView.findViewById(R.id.textViewRestoreFavouritesMessage)).setText(R.string.favourites_import_confirm);

        androidx.appcompat.app.AlertDialog dialog = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.nav_item_load_playlist)
                .setView(dialogView)
                .create();
        dialogView.findViewById(R.id.buttonRestoreOverwrite).setOnClickListener(v -> {
            dialog.dismiss();
            applyFavouritesImport(stations, false);
        });
        dialogView.findViewById(R.id.buttonRestoreMerge).setOnClickListener(v -> {
            dialog.dismiss();
            applyFavouritesImport(stations, true);
        });
        dialogView.findViewById(R.id.buttonRestoreCancel).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private void applyFavouritesImport(List<net.programmierecke.radiodroid2.station.DataRadioStation> stations, boolean merge) {
        RadioDroidApp app = (RadioDroidApp) requireContext().getApplicationContext();
        boolean success = merge
                ? app.getFavouriteManager().mergeMultiple(stations)
                : app.getFavouriteManager().addMultiple(stations);
        if (success) {
            showSimpleDialog(R.string.nav_item_load_playlist,
                    getString(R.string.favourites_import_success, stations.size()));
        } else {
            showSimpleDialog(R.string.nav_item_load_playlist, getString(R.string.error_import_failed_parse));
        }
    }

    protected void refreshWebDavSummary() {
        Preference preference = findPreference("webdav_configure");
        if (preference == null || !isAdded()) return;
        // 每次刷新都作废上一轮检测（连同「检测中」闪烁）：否则旧检测晚到会把
        // 保存后刚显示的新结果覆盖回上一次的错误信息
        ++webDavCheckVersion;
        webDavCheckActive = false;
        webDavHandler.removeCallbacks(webDavBlinkRunnable);
        WebDavSettings settings = null;
        try {
            settings = new WebDavSettingsStore(requireContext()).load();
        } catch (WebDavException e) {
            Log.w(TAG, "WebDAV configuration unavailable", e);
        }
        if (settings == null) {
            // 未配置，或导入设置后只有地址/账号而没有密码（密码无法随备份迁移）
            preference.setSummary(statusSummary(getString(R.string.webdav_not_configured), statusColor(STATUS_NEUTRAL)));
            return;
        }
        preference.setSummary(statusSummary(getString(R.string.webdav_connectivity_checking, settings.getUsername()), statusColor(STATUS_NEUTRAL)));
        webDavBlinkGreen = false;
        webDavHandler.postDelayed(webDavBlinkRunnable, 500);
        startWebDavConnectionCheck(settings);
    }

    /**
     * 配置缺失（从未配置，或导入设置后缺少密码）时的引导。
     * 直接打开配置表单让用户补全，而不是让用户选完备份类型才发现无法执行。
     */
    protected void promptWebDavConfigIncomplete() {
        if (!isActivityUsable()) return;
        new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.webdav_configure)
                .setMessage(R.string.webdav_config_incomplete)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.action_edit, (dialog, which) -> showWebDavConfigurationDialog())
                .show();
    }

    protected void startWebDavConnectionCheck(WebDavSettings settings) {
        final int version = ++webDavCheckVersion;
        webDavCheckActive = true;
        new Thread(() -> {
            boolean success = false;
            String failureReason = null;
            try {
                new WebDavClient(settings).ensureConnection();
                success = true;
            } catch (WebDavException e) {
                failureReason = webDavErrorText(e.getKind());
            } catch (Exception ignored) {
            }
            final boolean result = success;
            final String reason = failureReason;
            webDavHandler.post(() -> {
                if (!isAdded() || !webDavCheckActive || version != webDavCheckVersion) return;
                webDavCheckActive = false;
                webDavHandler.removeCallbacks(webDavBlinkRunnable);
                Preference preference = findPreference("webdav_configure");
                if (preference != null) {
                    String text;
                    int color;
                    if (result) {
                        text = getString(R.string.webdav_connectivity_ok, settings.getUsername());
                        color = statusColor(STATUS_OK);
                    } else if (reason != null) {
                        text = getString(R.string.webdav_connectivity_failed_reason, settings.getUsername(), reason);
                        color = statusColor(STATUS_ERROR);
                    } else {
                        text = getString(R.string.webdav_connectivity_failed, settings.getUsername());
                        color = statusColor(STATUS_ERROR);
                    }
                    preference.setSummary(statusSummary(text, color));
                }
            });
        }, "WebDavConnectionCheck").start();
    }

    protected String webDavErrorText(WebDavException.Kind kind) {
        switch (kind) {
            case AUTHENTICATION: return getString(R.string.webdav_error_authentication);
            case PERMISSION: return getString(R.string.webdav_error_permission);
            case NOT_FOUND: return getString(R.string.webdav_error_not_found);
            case PROTOCOL: return getString(R.string.webdav_error_protocol);
            case NETWORK: return getString(R.string.webdav_error_network);
            case LOCAL_DATABASE: return getString(R.string.webdav_error_local_database);
            case STORAGE: return getString(R.string.webdav_error_storage);
            case CONFIGURATION: return getString(R.string.webdav_error_configuration);
            case EMPTY_FILE: return getString(R.string.webdav_error_empty_favourites);
            default: return getString(R.string.webdav_error_invalid_data);
        }
    }

    protected CharSequence statusSummary(String text, int color) {
        SpannableString summary = new SpannableString("● " + text);
        summary.setSpan(new ForegroundColorSpan(color), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return summary;
    }

    /** WebDAV 状态指示色种类（UI 美化）：中性 / 成功 / 失败。 */
    protected static final int STATUS_NEUTRAL = 0;
    protected static final int STATUS_OK = 1;
    protected static final int STATUS_ERROR = 2;

    /**
     * 状态指示色（UI 美化）：统一从主题派生，不再硬编码 Color.GREEN / GRAY / RED，
     * 保证随亮暗主题与配色方案联动。
     */
    protected int statusColor(int kind) {
        Context context = requireContext();
        if (kind == STATUS_OK) {
            return ContextCompat.getColor(context,
                    Utils.isCurrentThemeDark(context) ? R.color.colorStatusOkDark : R.color.colorStatusOk);
        }
        if (kind == STATUS_ERROR) {
            // AGP 8 默认 nonTransitiveRClass，库的 attr 需从库自身 R 引用
            return Utils.getThemeColor(context, androidx.appcompat.R.attr.colorError);
        }
        return Utils.getThemeColor(context, R.attr.colorTextTertiary);
    }

    protected void registerWebDavWorkStatus() {
        if (!isAdded()) return;
        Preference backup = findPreference("webdav_backup");
        Preference restore = findPreference("webdav_restore");
        if (backup == null || restore == null) return;
        if (webDavWorkLiveData != null && webDavWorkObserver != null) webDavWorkLiveData.removeObserver(webDavWorkObserver);
        webDavWorkLiveData = androidx.work.WorkManager.getInstance(requireContext()).getWorkInfosForUniqueWorkLiveData(WebDavBackupWorker.WORK_NAME);
        webDavWorkObserver = infos -> {
            if (!isAdded() || infos == null) return;
            boolean active = false;
            boolean running = false;
            for (androidx.work.WorkInfo info : infos) {
                androidx.work.WorkInfo.State state = info.getState();
                if (state == androidx.work.WorkInfo.State.RUNNING) {
                    active = true;
                    running = true;
                    break;
                }
                if (state == androidx.work.WorkInfo.State.ENQUEUED) {
                    active = true;
                }
            }
            if (active && WebDavBackupWorker.isStaleTask(requireContext(), running)) {
                // 旧版本遗留或长时间空转的任务：再等也不会结束，直接取消并把界面恢复为可操作
                Log.w(TAG, "Canceling stale WebDAV work, summaries restored");
                WebDavBackupWorker.cancel(requireContext());
                active = false;
            }
            applyWebDavTaskState(active);
            if (!active) {
                showWebDavTaskResultIfAny();
            }
        };
        webDavWorkLiveData.observe(getViewLifecycleOwner(), webDavWorkObserver);
    }

    /**
     * 任务状态落到界面上：进行中同时禁用「备份/恢复」入口。
     * 之前只改摘要不禁用入口，用户可以在任务进行中反复点击，进而反复重建任务。
     */
    protected void applyWebDavTaskState(boolean active) {
        webDavTaskActive = active;
        Preference backup = findPreference("webdav_backup");
        if (backup != null) {
            backup.setEnabled(!active);
            backup.setSummary(active ? R.string.webdav_task_running : R.string.webdav_backup_summary);
        }
        Preference restore = findPreference("webdav_restore");
        if (restore != null) {
            restore.setEnabled(!active);
            restore.setSummary(active ? R.string.webdav_task_running : R.string.webdav_restore_summary);
        }
    }

    protected void showWebDavTaskResultIfAny() {
        if (!isActivityUsable()) return;
        SharedPreferences preferences = requireContext().getSharedPreferences(WebDavBackupWorker.RESULT_PREFS, Context.MODE_PRIVATE);
        String fav = preferences.getString("fav", null);
        String db = preferences.getString("db", null);
        String settingsStatus = preferences.getString("settings", null);
        String notesStatus = preferences.getString("notes", null);
        // 不再自动检查待确认的数据库恢复：该状态只在用户主动进入"恢复"流程时提示，
        // 避免备份操作或打开本页面时弹出与当前操作无关的数据库替换确认弹窗
        if (fav == null && db == null && settingsStatus == null && notesStatus == null) return;
        boolean restore = preferences.getBoolean("restore", false);
        boolean settingsRestored = restore && "success".equals(settingsStatus);
        preferences.edit().clear().apply();

        // 数据库恢复需要前台确认：先弹"是否用备份文件替换本地数据库"确认弹窗，
        // 替换完成后统一呈现收藏/数据库/设置分项结果的恢复结果弹窗（不先弹"等待确认"结果弹窗）。
        if ("pending".equals(db)) {
            checkPendingWebDavDatabaseRestore(fav, settingsStatus, notesStatus, restore, settingsRestored);
            return;
        }

        showWebDavResultDialog(restore, buildWebDavMessage(fav, db, settingsStatus, notesStatus, restore), settingsRestored);
    }

    // 按分项拼接结果文案；分项为 null 表示本次操作未包含该项
    protected String buildWebDavMessage(String favStatus, String dbStatus, String settingsStatus, String notesStatus, boolean restore) {
        StringBuilder message = new StringBuilder();
        if (favStatus != null) message.append(getString(R.string.webdav_favourites)).append(": ").append(webDavOutcomeText(favStatus, restore)).append('\n');
        if (dbStatus != null) message.append(getString(R.string.webdav_database)).append(": ").append(webDavOutcomeText(dbStatus, restore)).append('\n');
        if (settingsStatus != null) message.append(getString(R.string.webdav_settings)).append(": ").append(webDavOutcomeText(settingsStatus, restore)).append('\n');
        if (notesStatus != null) message.append(getString(R.string.webdav_notes)).append(": ").append(webDavOutcomeText(notesStatus, restore)).append('\n');
        return message.toString().trim();
    }

    protected void showWebDavResultDialog(boolean restore, String message) {
        showWebDavResultDialog(restore, message, false);
    }

    protected void showWebDavResultDialog(boolean restore, String message, boolean settingsRestored) {
        androidx.appcompat.app.AlertDialog dialog = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(restore ? R.string.webdav_restore : R.string.webdav_backup)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        // 设置项恢复成功后需重启应用，主题/语言/紧凑模式等才能全部生效
        if (settingsRestored) dialog.setOnDismissListener(d -> promptWebDavSettingsRestart());
        dialog.show();
    }

    protected void promptWebDavSettingsRestart() {
        if (!isActivityUsable()) return;
        new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.webdav_settings)
                .setMessage(R.string.webdav_settings_restart_prompt)
                .setNegativeButton(R.string.settings_import_restart_later, null)
                .setPositiveButton(R.string.settings_import_restart_now, (dialog, which) -> {
                    Activity activity = getActivity();
                    if (activity != null) activity.recreate();
                })
                .show();
    }

    protected String webDavOutcomeText(String status, boolean restore) {
        if ("success".equals(status)) return getString(restore ? R.string.webdav_result_restore_success : R.string.webdav_result_backup_success);
        if ("pending".equals(status)) return getString(R.string.webdav_result_pending);
        // 数据库替换被用户取消（保留待确认状态）
        if ("canceled".equals(status)) return getString(R.string.webdav_result_canceled);
        // 数据库替换过程中本地失败，已回滚保留原数据库
        if ("failed".equals(status)) return getString(R.string.webdav_restore_failed);
        if ("error_authentication".equals(status)) return getString(R.string.webdav_error_authentication);
        if ("error_permission".equals(status)) return getString(R.string.webdav_error_permission);
        if ("error_not_found".equals(status)) return getString(R.string.webdav_error_not_found);
        if ("error_protocol".equals(status)) return getString(R.string.webdav_error_protocol);
        if ("error_network".equals(status)) return getString(R.string.webdav_error_network);
        if ("error_local_database".equals(status)) return getString(R.string.webdav_error_local_database);
        if ("error_storage".equals(status)) return getString(R.string.webdav_error_storage);
        if ("error_configuration".equals(status)) return getString(R.string.webdav_error_configuration);
        if ("error_invalid_data".equals(status)) return getString(R.string.webdav_error_invalid_data);
        if ("error_empty_favourites".equals(status)) return getString(R.string.webdav_error_empty_favourites);
        return getString(R.string.webdav_error_unknown);
    }

    protected void checkPendingWebDavDatabaseRestore(String favStatus, String settingsStatus, String notesStatus, boolean restore, boolean settingsRestored) {
        if (!isActivityUsable()) return;
        SharedPreferences preferences = requireContext().getSharedPreferences("webdav_pending_restore", Context.MODE_PRIVATE);
        String path = preferences.getString("database", null);
        File file = path == null ? null : new File(path);
        if (file == null || !file.isFile()) {
            if (path != null) preferences.edit().clear().apply();
            // 无待确认的数据库：若本次还有其它分项结果，直接呈现其结果弹窗
            String message = buildWebDavMessage(favStatus, null, settingsStatus, notesStatus, restore);
            if (message.length() > 0) showWebDavResultDialog(restore, message, settingsRestored);
            return;
        }
        new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.webdav_restore)
                .setMessage(R.string.webdav_database_restore_confirm)
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> showPendingWebDavCanceledResult(favStatus, settingsStatus, notesStatus, restore, settingsRestored))
                .setPositiveButton(R.string.webdav_database_replace, (dialog, which) -> applyWebDavDatabaseRestore(file, preferences, favStatus, settingsStatus, notesStatus, restore, settingsRestored))
                .setOnCancelListener(dialog -> showPendingWebDavCanceledResult(favStatus, settingsStatus, notesStatus, restore, settingsRestored))
                .show();
    }

    // 用户取消数据库替换：保留待确认状态以便稍后重新确认，并如实反馈"已取消"结果
    protected void showPendingWebDavCanceledResult(String favStatus, String settingsStatus, String notesStatus, boolean restore, boolean settingsRestored) {
        if (!isActivityUsable()) return;
        showWebDavResultDialog(restore, buildWebDavMessage(favStatus, "canceled", settingsStatus, notesStatus, restore), settingsRestored);
    }

    protected void applyWebDavDatabaseRestore(File importedFile, SharedPreferences pending, String favStatus, String settingsStatus, String notesStatus, boolean restore, boolean settingsRestored) {
        final Context context = requireContext().getApplicationContext();
        final Activity activity = getActivity();
        if (activity == null) return;
        // 替换在后台线程进行，先提示“恢复中/替换中”，避免用户等待时以为无响应
        android.widget.Toast.makeText(context, R.string.webdav_database_restoring, android.widget.Toast.LENGTH_LONG).show();
        new Thread(() -> {
            Exception failure = null;
            try {
                WebDavBackupManager.validateDatabase(importedFile);
                File target = context.getDatabasePath("radio_droid_database");
                File backup = new File(target.getParentFile(), target.getName() + ".webdav-backup");
                RadioStationRepository repository = RadioStationRepository.getInstance(context);
                repository.closeDatabase();
                copyFile(target, backup);
                deleteDatabaseSidecars(target);
                copyFile(importedFile, target);
                WebDavBackupManager.validateDatabase(target);
                RadioStationRepository.getInstance(context).reinitializeDatabase(context);
                // 整库已替换为恢复快照：旧增量水位失效，必须重置（否则下次增量重放/漏变更）
                RadioStationRepository.getInstance(context).resetIncrementalWatermark(context);
                pending.edit().clear().apply();
                importedFile.delete();
                backup.delete();
            } catch (Exception e) {
                failure = e;
                try {
                    File target = context.getDatabasePath("radio_droid_database");
                    File backup = new File(target.getParentFile(), target.getName() + ".webdav-backup");
                    if (backup.isFile()) {
                        if (target.exists()) target.delete();
                        backup.renameTo(target);
                    }
                    RadioStationRepository.getInstance(context).reinitializeDatabase(context);
                } catch (Exception ignored) {
                }
            }
            final Exception error = failure;
            activity.runOnUiThread(() -> {
                if (!isAdded()) return;
                // 恢复结果分项：成功 / 恢复错误（校验、数据类异常）/ 恢复失败（本地替换失败已回滚保留原库）
                String dbOutcome;
                if (error == null) {
                    dbOutcome = "success";
                } else if (error instanceof WebDavException) {
                    dbOutcome = webDavErrorCode(error);
                } else {
                    dbOutcome = "failed";
                }
                showWebDavResultDialog(restore, buildWebDavMessage(favStatus, dbOutcome, settingsStatus, notesStatus, restore), settingsRestored);
            });
        }, "WebDavDatabaseRestore").start();
    }
    protected String webDavErrorCode(Exception error) {
        if (error instanceof WebDavException) {
            switch (((WebDavException) error).getKind()) {
                case AUTHENTICATION: return "error_authentication";
                case PERMISSION: return "error_permission";
                case NOT_FOUND: return "error_not_found";
                case PROTOCOL: return "error_protocol";
                case NETWORK: return "error_network";
                case LOCAL_DATABASE: return "error_local_database";
                case STORAGE: return "error_storage";
                case CONFIGURATION: return "error_configuration";
                default: return "error_invalid_data";
            }
        }
        return "error_unknown";
    }

    protected void showWebDavConfigurationDialog() {
        if (!isActivityUsable()) return;
        WebDavSettingsStore store = new WebDavSettingsStore(requireContext());
        WebDavSettings existing = null;
        try {
            existing = store.load();
        } catch (WebDavException ignored) {
        }
        // UI 美化 Phase 5 遗留补齐：改用 dialog_webdav_config.xml 的 TextInputLayout 表单，
        // 替代原先程序化 new EditText 拼装的布局，外观与设置页其它表单保持一致。
        View form = android.view.LayoutInflater.from(requireContext())
                .inflate(R.layout.dialog_webdav_config, null, false);
        final EditText url = form.findViewById(R.id.webDavUrl);
        final EditText directory = form.findViewById(R.id.webDavDirectory);
        final EditText username = form.findViewById(R.id.webDavUsername);
        final EditText password = form.findViewById(R.id.webDavPassword);
        final android.widget.TextView httpWarning = form.findViewById(R.id.webDavHttpWarning);
        httpWarning.setTextColor(statusColor(STATUS_ERROR));
        url.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                String value = s.toString().trim().toLowerCase(java.util.Locale.US);
                httpWarning.setVisibility(value.startsWith("http://") ? android.view.View.VISIBLE : android.view.View.GONE);
            }
        });
        // 从设置备份导入但本机尚无密码时 load() 返回 null，仍回填已保存的地址/目录/账号，用户只需补填密码
        String savedUrl = existing != null ? existing.getUrl() : store.getSavedUrl();
        String savedDirectory = existing != null ? existing.getDirectory() : store.getSavedDirectory();
        String savedUsername = existing != null ? existing.getUsername() : store.getSavedUsername();
        url.setText(savedUrl == null ? "" : savedUrl);
        directory.setText(savedDirectory == null ? "" : savedDirectory);
        username.setText(savedUsername == null ? "" : savedUsername);
        final WebDavSettings savedSettings = existing;
        androidx.appcompat.app.AlertDialog dialog = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.webdav_configure)
                .setView(form)
                .setNegativeButton(R.string.webdav_delete, (d, which) -> {
                    new WebDavSettingsStore(requireContext()).delete();
                    ++webDavCheckVersion;
                    webDavCheckActive = false;
                    webDavHandler.removeCallbacks(webDavBlinkRunnable);
                    refreshWebDavSummary();
                })
                .setPositiveButton(R.string.webdav_save, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                WebDavSettingsStore saveStore = new WebDavSettingsStore(requireContext());
                if (password.getText().length() == 0 && savedSettings != null) saveStore.saveKeepingPassword(url.getText().toString(), directory.getText().toString(), username.getText().toString());
                else saveStore.save(url.getText().toString(), directory.getText().toString(), username.getText().toString(), password.getText().toString());
                dialog.dismiss();
                // 保存后立即用完整配置重新测试连通性并刷新本页状态（覆盖上一次的错误信息）
                refreshWebDavSummary();
            } catch (IllegalArgumentException e) {
                // 必填项缺失（地址或密码为空）：明确提示配置不完整，表单保持打开
                Toast.makeText(requireContext(), R.string.webdav_config_incomplete, Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(requireContext(), R.string.webdav_save_failed, Toast.LENGTH_SHORT).show();
            }
        }));
        dialog.show();
    }

    protected void showWebDavOperationDialog(boolean restore) {
        if (!isActivityUsable()) return;
        if (webDavTaskActive) {
            // 入口已置灰，这里再兜一层：任务进行中重复发起只会让状态更混乱
            Toast.makeText(requireContext(), R.string.webdav_task_running, Toast.LENGTH_SHORT).show();
            return;
        }
        WebDavSettings current = null;
        try {
            current = new WebDavSettingsStore(requireContext()).load();
        } catch (WebDavException e) {
            Log.w(TAG, "WebDAV configuration unavailable", e);
        }
        if (current == null) {
            // 未配置，或导入设置后缺密码：先让用户补全配置，再选备份类型
            promptWebDavConfigIncomplete();
            return;
        }
        final WebDavSettings settings = current;
        // 仅当用户主动进入恢复流程时，才提示上次未完成的数据库替换
        if (restore && showPendingWebDavDatabaseRestoreIfAny()) return;
        String[] options = {getString(R.string.webdav_favourites), getString(R.string.webdav_database), getString(R.string.webdav_settings), getString(R.string.webdav_notes), getString(R.string.webdav_all)};
        new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(restore ? R.string.webdav_restore : R.string.webdav_backup)
                .setItems(options, (dialog, which) -> {
                    WebDavBackupType type;
                    switch (which) {
                        case 0: type = WebDavBackupType.FAVOURITES; break;
                        case 1: type = WebDavBackupType.DATABASE; break;
                        case 2: type = WebDavBackupType.SETTINGS; break;
                        case 3: type = WebDavBackupType.NOTES; break;
                        default: type = WebDavBackupType.ALL; break;
                    }
                    if (restore && (type == WebDavBackupType.FAVOURITES || type == WebDavBackupType.ALL)) {
                        // 收藏恢复默认覆盖本地列表，必须先让用户选择覆盖/合并
                        showWebDavFavouritesRestoreDialog(type);
                        return;
                    }
                    WebDavBackupWorker.enqueue(requireContext(), type, restore, WebDavBackupWorker.MODE_OVERWRITE);
                    Toast.makeText(requireContext(), R.string.webdav_task_started, Toast.LENGTH_SHORT).show();
                }).show();
    }

    // 检查是否有上次未确认的数据库恢复：存在时提示"替换 / 取消"并返回 true。
    // 点「替换」执行上次的数据库替换；点「取消」或返回键则丢弃该待确认状态（清除记录并删除临时文件），
    // 不再保留——否则每次进入恢复流程都会弹出此提示，用户只能选择替换而无法真正取消。
    protected boolean showPendingWebDavDatabaseRestoreIfAny() {
        SharedPreferences preferences = requireContext().getSharedPreferences("webdav_pending_restore", Context.MODE_PRIVATE);
        String path = preferences.getString("database", null);
        File file = path == null ? null : new File(path);
        if (file == null || !file.isFile()) {
            if (path != null) preferences.edit().clear().apply();
            return false;
        }
        Runnable discardPendingRestore = () -> {
            preferences.edit().clear().apply();
            if (file.isFile()) file.delete();
        };
        new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.webdav_restore)
                .setMessage(R.string.webdav_pending_database_restore_confirm)
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> discardPendingRestore.run())
                .setOnCancelListener(dialog -> discardPendingRestore.run())
                .setPositiveButton(R.string.webdav_database_replace, (dialog, which) -> applyWebDavDatabaseRestore(file, preferences, null, null, null, true, false))
                .show();
        return true;
    }

    protected void showWebDavFavouritesRestoreDialog(WebDavBackupType type) {
        if (!isActivityUsable()) return;
        // 说明文案为多行内容，且要求按钮顺序为「覆盖 / 合并 / 取消」、三键等距：
        // AlertDialog 自带按钮栏顺序固定（中性/否定/肯定）且间距不均，故改用自定义内容区承载按钮。
        // 必须用对话框主题 inflate，否则 ?attr/presetAccentColor 会按 Activity 主题解析。
        android.view.ContextThemeWrapper themedContext = new android.view.ContextThemeWrapper(requireContext(), Utils.getAlertDialogThemeResId(requireContext()));
        View dialogView = android.view.LayoutInflater.from(themedContext).inflate(R.layout.dialog_webdav_restore_favourites, null, false);

        androidx.appcompat.app.AlertDialog dialog = new androidx.appcompat.app.AlertDialog.Builder(requireContext(), Utils.getAlertDialogThemeResId(requireContext()))
                .setTitle(R.string.webdav_restore)
                .setView(dialogView)
                .create();

        dialogView.findViewById(R.id.buttonRestoreOverwrite).setOnClickListener(v -> {
            dialog.dismiss();
            startWebDavFavouritesRestore(type, WebDavBackupWorker.MODE_OVERWRITE);
        });
        dialogView.findViewById(R.id.buttonRestoreMerge).setOnClickListener(v -> {
            dialog.dismiss();
            startWebDavFavouritesRestore(type, WebDavBackupWorker.MODE_MERGE);
        });
        dialogView.findViewById(R.id.buttonRestoreCancel).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    protected void startWebDavFavouritesRestore(WebDavBackupType type, String favMode) {
        WebDavBackupWorker.enqueue(requireContext(), type, true, favMode);
        Toast.makeText(requireContext(), R.string.webdav_task_started, Toast.LENGTH_SHORT).show();
    }
}
