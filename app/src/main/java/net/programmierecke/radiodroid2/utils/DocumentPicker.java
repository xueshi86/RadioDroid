package net.programmierecke.radiodroid2.utils;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

/**
 * 导出/导入文件的位置记忆。
 *
 * 导出走 {@code ACTION_CREATE_DOCUMENT}、导入走 {@code ACTION_OPEN_DOCUMENT}，系统文档选择器
 * 对这两类动作分别记忆位置，因此用户导出到某个文件夹后，导入时仍要从头翻找。这里在导出成功
 * 后记录文件位置，导入时通过 {@code EXTRA_INITIAL_URI} 把选择器直接定位到该目录。
 */
public final class DocumentPicker {

    /** 上次导出数据库备份的位置 */
    public static final String KEY_DATABASE = "last_export_uri_database";
    /** 上次导出设置备份的位置 */
    public static final String KEY_SETTINGS = "last_export_uri_settings";
    /** 上次导出电台备注的位置 */
    public static final String KEY_NOTES = "last_export_uri_notes";
    /** 上次导出收藏（M3U）的位置 */
    public static final String KEY_FAVOURITES = "last_export_uri_favourites";

    private DocumentPicker() {
    }

    /** 记录一次成功导出：下次同类导入时作为文件选择器的初始目录。 */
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

    /**
     * 把导出文件的 document URI 换算成所在目录的 URI；无法换算时（如下载管理器的数字 ID）
     * 直接返回文件 URI，系统文档选择器会打开其所在目录。
     */
    @NonNull
    private static Uri toFolderUri(@NonNull Uri fileUri) {
        try {
            String docId = DocumentsContract.getDocumentId(fileUri);
            int slash = docId.lastIndexOf('/');
            if (slash <= 0) {
                return fileUri;
            }
            return DocumentsContract.buildDocumentUri(fileUri.getAuthority(), docId.substring(0, slash));
        } catch (Exception e) {
            return fileUri;
        }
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
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, toFolderUri(lastExport));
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
