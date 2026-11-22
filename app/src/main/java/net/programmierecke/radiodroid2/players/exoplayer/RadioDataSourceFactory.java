package net.programmierecke.radiodroid2.players.exoplayer;

import android.util.Log;

import androidx.annotation.OptIn;
import androidx.annotation.NonNull;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.TransferListener;

import net.programmierecke.radiodroid2.BuildConfig;

import okhttp3.OkHttpClient;

// 本类使用 Media3 标记 @UnstableApi 的底层 API（数据源/编解码器选择/事件线程等），
// 媒体3 官方对 unstable API 的语义在 patch 版本间相对稳定；以 @OptIn 显式声明依赖
@OptIn(markerClass = UnstableApi.class)
public class RadioDataSourceFactory implements DataSource.Factory {

    private static final String TAG = "RadioDataSourceFactory";

    private OkHttpClient httpClient;
    private final TransferListener transferListener;
    private IcyDataSource.IcyDataSourceListener dataSourceListener;
    private long retryTimeout;
    private long retryDelay;
    private int createCount;

    public RadioDataSourceFactory(@NonNull OkHttpClient httpClient,
                                  @NonNull TransferListener transferListener,
                                  @NonNull IcyDataSource.IcyDataSourceListener dataSourceListener,
                                  long retryTimeout,
                                  long retryDelay) {
        this.httpClient = httpClient;
        this.transferListener = transferListener;
        this.dataSourceListener = dataSourceListener;
        this.retryTimeout = retryTimeout;
        this.retryDelay = retryDelay;
    }

    @Override
    public DataSource createDataSource() {
        createCount++;
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "createDataSource() called, count=" + createCount);
        }
        return new IcyDataSource(httpClient, transferListener, dataSourceListener);
    }
}
