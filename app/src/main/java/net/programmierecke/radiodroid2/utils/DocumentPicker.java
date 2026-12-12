package net.programmierecke.radiodroid2.utils;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.util.Log;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 导出/导入文件的位置记忆。
 *
 * 导出走 {@code ACTION_CREATE_DOCUMENT}、导入走 {@code ACTION_OPEN_DOCUMENT}，系统文档选择器
 * 对这两类动作分别记忆位置，因此用户导出到某个文件夹后，导入时仍要从头翻找。这里在导出成功
 * 后记录文件位置，导入时通过 {@code EXTRA_INITIAL_URI} 把选择器直接定位到该目录。
 */
public final class DocumentPicker {

    private static final String TAG = "DocumentPicker";

    /** 上次导出数据库备份的位置 */
    public static final String KEY_DATABASE = "last_export_uri_database";
    /** 上次导出设置备份的位置 */
    public static final String KEY_SETTINGS = "last_export_uri_settings";
    /** 上次导出电台备注的位置 */
    public static final String KEY_NOTES = "last_export_uri_notes";
    /** 上次导出收藏（M3U）的位置 */
    public static final String KEY_FAVOURITES = "last_export_uri_favourites";
    /** 备用导入方案（小米等厂商）记住的备份文件夹 tree URI */
    public static final String KEY_IMPORT_TREE = "import_tree_uri";

    private DocumentPicker() {
    }

    /**
     * 记录一次成功导出：下次同类导入时作为快捷导入的候选文件与选择器初始目录。
     */
    public static void rememberExport(@NonNull Context context, @NonNull String key, @Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext())
                .edit().putString(key, uri.toString()).apply();
    }

    @Nullable
    public static Uri getLastExportUri(@NonNull Context context, @NonNull String key) {
        String saved = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext())
                .getString(key, null);
        if (saved == null || saved.isEmpty()) {
            return null;
        }
        try {
            return Uri.parse(saved);
        } catch (Exception e) {
            return null;
        }
    }

    /** 备用导入方案记住的备份文件夹 tree URI；未选择过时返回 null。 */
    @Nullable
    public static Uri getImportTreeUri(@NonNull Context context) {
        return getLastExportUri(context, KEY_IMPORT_TREE);
    }

    /**
     * 备用导入方案（小米/Redmi/POCO 等厂商选择器）：记住用户选定的备份文件夹。
     *
     * 通过 {@code ACTION_OPEN_DOCUMENT_TREE} 取得文件夹 tree URI 后持久化持有读取授权
     * （SAF 文件夹授权不受厂商选择器差异影响），之后导入时即可在应用内列出该文件夹
     * 的文件供直接点选，完全绕开厂商文件选择器；更换文件夹时释放旧授权，
     * 避免累积超出系统持久化授权上限。
     */
    public static void rememberImportTree(@NonNull Context context, @NonNull Uri treeUri) {
        ContentResolver resolver = context.getApplicationContext().getContentResolver();
        try {
            resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception e) {
            // 无持久化授权则不记忆：记忆了也无法在后续会话中读取
            Log.w(TAG, "takePersistableUriPermission failed for " + treeUri);
            return;
        }
        Uri previous = getImportTreeUri(context);
        if (previous != null && !previous.equals(treeUri)) {
            try {
                resolver.releasePersistableUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
        PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext())
                .edit().putString(KEY_IMPORT_TREE, treeUri.toString()).apply();
    }

    /**
     * 是否需要备用导入方案：小米/Redmi/POCO（HyperOS/MIUI）的「安全访问」选择器
     * 完全忽略 {@code EXTRA_INITIAL_URI}，导入时总是从「最近/浏览」开始；
     * 原生 Android 的 DocumentsUI 支持该参数，保持原有行为不变。
     */
    public static boolean needsAltImportFlow() {
        String manufacturer = Build.MANUFACTURER;
        if (manufacturer == null) {
            return false;
        }
        manufacturer = manufacturer.toLowerCase(Locale.ROOT);
        return manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco");
    }

    /** 备份文件夹中的一份候选文件：显示名 + 可直接打开读取的 document URI。 */
    public static final class BackupDocument {
        public final String displayName;
        public final Uri uri;

        BackupDocument(@NonNull String displayName, @NonNull Uri uri) {
            this.displayName = displayName;
            this.uri = uri;
        }
    }

    /**
     * 列出备份文件夹中指定扩展名的文件（按文件名倒序，文件名内嵌时间戳即最新在前）。
     * 通过 tree URI 的 SAF 目录树查询实现，不依赖 File API 与存储权限，
     * 也不受分区存储对目录列表的过滤影响。查询失败返回空列表。
     *
     * @param extension 目标文件扩展名（不区分大小写，如 "db"、"json"、"m3u"）
     */
    @NonNull
    public static List<BackupDocument> listTreeBackups(@NonNull Context context, @NonNull Uri treeUri,
                                                       @NonNull String extension) {
        return listTreeBackups(context, treeUri, extension, null);
    }

    /**
     * 同上，但按文件名特征过滤：
     * 设置备份与电台备注备份扩展名相同（都是 .json），只按扩展名列文件会把两类备份混在一起，
     * 用户很容易选错。这里用导出文件名中的类型段（"Settings" / "Notes"）区分，
     * 若该文件夹里没有任何匹配项则退回按扩展名列出，保证仍能导入被改名的旧文件。
     *
     * @param fileNameHint 文件名特征（如 "Settings"、"Notes"），为 null 时只按扩展名过滤
     */
    @NonNull
    public static List<BackupDocument> listTreeBackups(@NonNull Context context, @NonNull Uri treeUri,
                                                       @NonNull String extension,
                                                       @Nullable String fileNameHint) {
        List<BackupDocument> all = listTreeBackupsByExtension(context, treeUri, extension);
        if (fileNameHint == null || fileNameHint.isEmpty()) {
            return all;
        }
        String hint = fileNameHint.toLowerCase(Locale.ROOT);
        List<BackupDocument> matched = new ArrayList<>();
        for (BackupDocument document : all) {
            if (document.displayName.toLowerCase(Locale.ROOT).contains(hint)) {
                matched.add(document);
            }
        }
        return matched.isEmpty() ? all : matched;
    }

    @NonNull
    private static List<BackupDocument> listTreeBackupsByExtension(@NonNull Context context, @NonNull Uri treeUri,
                                                                   @NonNull String extension) {
        List<BackupDocument> result = new ArrayList<>();
        try {
            String suffix = "." + extension.toLowerCase(Locale.ROOT);
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri));
            Cursor cursor = context.getApplicationContext().getContentResolver().query(childrenUri,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE},
                    null, null, null);
            if (cursor != null) {
                try {
                    while (cursor.moveToNext()) {
                        String mime = cursor.getString(2);
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                            continue;
                        }
                        String name = cursor.getString(1);
                        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(suffix)) {
                            continue;
                        }
                        String docId = cursor.getString(0);
                        if (docId != null) {
                            result.add(new BackupDocument(name,
                                    DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)));
                        }
                    }
                } finally {
                    cursor.close();
                }
            }
            Collections.sort(result, (a, b) -> b.displayName.compareTo(a.displayName));
        } catch (Exception e) {
            Log.w(TAG, "list tree backups failed: " + e);
        }
        return result;
    }

    /**
     * 把导出文件的 document URI 换算成所在目录的 URI。
     *
     * 厂商差异处理：部分厂商（如小米）从「下载」目录保存文件时返回下载管理器的
     * 数字 ID document URI，此时按文件 URI 或按 ID 截断出的父目录都无法被选择器解析，
     * 导入时会回退到「最近/浏览」页面。这里优先反查下载条目的真实路径并换算为
     * 外部存储的目录 document URI（厂商选择器普遍支持），无法反查时兜底到 Download 根目录。
     */
    @NonNull
    private static Uri toFolderUri(@NonNull Context context, @NonNull Uri fileUri) {
        try {
            String authority = fileUri.getAuthority();
            String docId = DocumentsContract.getDocumentId(fileUri);

            if ("com.android.providers.downloads.documents".equals(authority)) {
                Uri folder = folderUriFromDownloadDocument(context, docId);
                if (folder != null) {
                    return folder;
                }
                // 实在无法定位真实路径：退回公共 Download 根目录（外部存储 document URI）
                return DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents", "Download");
            }

            int slash = docId.lastIndexOf('/');
            if (slash <= 0) {
                return fileUri;
            }
            return DocumentsContract.buildDocumentUri(authority, docId.substring(0, slash));
        } catch (Exception e) {
            return fileUri;
        }
    }

    /**
     * 从下载管理器 document URI 反推所在文件夹。
     *
     * @param docId 文档 ID：可能为 "raw:/storage/..."（带真实路径）或纯数字 ID（无路径）
     * @return 所在目录的 externalstorage document URI；无法定位时返回 null
     */
    @Nullable
    private static Uri folderUriFromDownloadDocument(@NonNull Context context, @NonNull String docId) {
        String realPath = null;
        if (docId.startsWith("raw:")) {
            realPath = docId.substring("raw:".length());
        } else if (docId.matches("\\d+")) {
            // 数字 ID：查询下载条目的本地文件路径（该条目由本应用经 CREATE_DOCUMENT 创建，可查）
            try {
                android.database.Cursor cursor = context.getContentResolver().query(
                        Uri.parse("content://downloads/all_downloads/" + docId),
                        new String[]{"_data"}, null, null, null);
                if (cursor != null) {
                    try {
                        if (cursor.moveToFirst()) {
                            realPath = cursor.getString(0);
                        }
                    } finally {
                        cursor.close();
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (realPath == null) {
            return null;
        }
        int slash = realPath.lastIndexOf('/');
        // 父目录必须比 /storage/emulated/0 更深，否则无法表示为 primary: 文档
        if (slash <= "/storage/emulated/0".length()) {
            return null;
        }
        String primarySubPath = "primary:" + realPath.substring("/storage/emulated/0/".length(), slash);
        return DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents", primarySubPath);
    }

    /**
     * 给手工构造的 {@code ACTION_OPEN_DOCUMENT}/{@code ACTION_CREATE_DOCUMENT} 补上
     * 上次导出目录。API 26 以下不生效（系统忽略该 extra）。
     */
    public static void applyInitialUri(@NonNull Context context, @NonNull Intent intent, @NonNull String key) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        Uri lastExport = getLastExportUri(context, key);
        if (lastExport != null) {
            Uri folderUri = toFolderUri(context, lastExport);
            Log.d(TAG, "initial uri: lastExport=" + lastExport + " -> folder=" + folderUri);
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, folderUri);
        }
    }

    /**
     * {@link ActivityResultContracts.OpenDocument} 变体：若上次导出过同类文件，打开文件选择器
     * 时直接定位到该目录。{@code EXTRA_INITIAL_URI} 自 API 26 起生效，更低版本被系统忽略，
     * 行为与原先一致。
     */
    public static class OpenDocumentAtLastExport extends ActivityResultContracts.OpenDocument {
        private final String key;

        public OpenDocumentAtLastExport(@NonNull String key) {
            this.key = key;
        }

        @NonNull
        @Override
        public Intent createIntent(@NonNull Context context, @NonNull String[] input) {
            Intent intent = super.createIntent(context, input);
            applyInitialUri(context, intent, key);
            return intent;
        }
    }
}
