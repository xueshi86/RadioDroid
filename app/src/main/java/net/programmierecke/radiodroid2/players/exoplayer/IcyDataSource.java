package net.programmierecke.radiodroid2.players.exoplayer;


import android.net.Uri;
import android.util.Log;

import androidx.annotation.OptIn;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DataSourceException;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.TransferListener;

import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static net.programmierecke.radiodroid2.Utils.getMimeType;
import static okhttp3.internal.Util.closeQuietly;

/**
 * An {@link HttpDataSource} that uses {@link OkHttpClient},
 * retrieves stream's {@link ShoutcastInfo} and {@link StreamLiveInfo} if any,
 * attempts to reconnect if connection is lost. These distinguishes it from {@link DefaultHttpDataSource}.
 * <p>
 * When connection is lost attempts to reconnect will made alongside with calling
 * {@link IcyDataSourceListener#onDataSourceConnectionLost()}.
 * After reconnecting time has passed
 * {@link IcyDataSourceListener#onDataSourceConnectionLostIrrecoverably()} will be called.
 **/
// 本类使用 Media3 标记 @UnstableApi 的底层 API（数据源/编解码器选择/事件线程等），
// 媒体3 官方对 unstable API 的语义在 patch 版本间相对稳定；以 @OptIn 显式声明依赖
@OptIn(markerClass = UnstableApi.class)
public class IcyDataSource implements HttpDataSource {

    public static final long DEFAULT_TIME_UNTIL_STOP_RECONNECTING = 2 * 60 * 1000; // 2 minutes

    public static final long DEFAULT_DELAY_BETWEEN_RECONNECTIONS = 0;

    public interface IcyDataSourceListener {
        /**
         * Called on first connection and after successful reconnection.
         */
        void onDataSourceConnected();

        /**
         * Called when connection is lost and reconnection attempts will be made.
         */
        void onDataSourceConnectionLost();

        /**
         * Called when data source gives up reconnecting.
         */
        void onDataSourceConnectionLostIrrecoverably();

        void onDataSourceShoutcastInfo(@Nullable ShoutcastInfo shoutcastInfo);

        void onDataSourceStreamLiveInfo(StreamLiveInfo streamLiveInfo);

        void onDataSourceBytesRead(byte[] buffer, int offset, int length);

        void onDataSourceContentType(String contentType);

        /**
         * 每次新的 HTTP 请求建立连接后调用一次（HLS 播放列表与媒体分片都会调用）。
         * HLS 的播放列表和每个媒体分片都是独立请求，上层据此识别分片边界，
         * 并可区分播放列表请求与媒体数据请求。
         *
         * @param uri               本次请求的地址
         * @param isPlaylistRequest 是否为 HLS 播放列表请求
         */
        void onDataSourceRequestOpened(Uri uri, boolean isPlaylistRequest);
    }

    private static final String TAG = "IcyDataSource";

    private DataSpec dataSpec;

    private final OkHttpClient httpClient;
    private final TransferListener transferListener;
    private final IcyDataSourceListener dataSourceListener;

    private Request request;

    private ResponseBody responseBody;
    private Map<String, List<String>> responseHeaders;

    int metadataBytesToSkip = 0;
    int remainingUntilMetadata = Integer.MAX_VALUE;
    private boolean opened;

    /**
     * 当前请求是否为 HLS 播放列表（.m3u8）。播放列表是文本内容，不属于音频数据，
     * 必须排除在录音字节流之外，否则会把 m3u8 文本混入录音文件导致其损坏。
     */
    private boolean isPlaylistRequest;

    ShoutcastInfo shoutcastInfo;
    private StreamLiveInfo streamLiveInfo;

    public IcyDataSource(@NonNull OkHttpClient httpClient,
                         @NonNull TransferListener listener,
                         @NonNull IcyDataSourceListener dataSourceListener) {
        this.httpClient = httpClient;
        this.transferListener = listener;
        this.dataSourceListener = dataSourceListener;
    }

    @Override
    public long open(DataSpec dataSpec) throws HttpDataSourceException {
        close();

        this.dataSpec = dataSpec;

        final boolean allowGzip = (dataSpec.flags & DataSpec.FLAG_ALLOW_GZIP) != 0;

        HttpUrl url = HttpUrl.parse(dataSpec.uri.toString());
        Request.Builder builder = new Request.Builder().url(url)
                .addHeader("Icy-MetaData", "1");

        if (!allowGzip) {
            builder.addHeader("Accept-Encoding", "identity");
        }

        request = builder.build();

        return connect();
    }

    private long connect() throws HttpDataSourceException {
        Response response;
        try {
            response = httpClient.newCall(request).execute();
        } catch (IOException e) {
            throw new HttpDataSourceException("Unable to connect to " + dataSpec.uri.toString(), e,
                    dataSpec, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, HttpDataSourceException.TYPE_OPEN);
        }

        final int responseCode = response.code();

        if (!response.isSuccessful()) {
            final Map<String, List<String>> headers = request.headers().toMultimap();
            // Media3 构造签名：(code, responseMessage, cause, headers, dataSpec, responseBody)
            throw new InvalidResponseCodeException(responseCode, response.message(), null, headers, dataSpec, null);
        }

        responseBody = response.body();
        assert responseBody != null;

        responseHeaders = response.headers().toMultimap();

        final MediaType contentType = responseBody.contentType();

        final String type = contentType == null ? getMimeType(dataSpec.uri.toString(), "audio/mpeg") : contentType.toString().toLowerCase();

        // 判定是否为 HLS 播放列表请求：优先看 Content-Type，兜底看 URI 的 .m3u8 后缀
        // （部分服务器会用 application/octet-stream 等类型返回播放列表）
        isPlaylistRequest = type.contains("mpegurl") || isM3u8Uri(dataSpec.uri);

        if (dataSourceListener != null) {
            dataSourceListener.onDataSourceContentType(type);
        }

        if (!REJECT_PAYWALL_TYPES.apply(type)) {
            close();
            throw new InvalidContentTypeException(type, dataSpec);
        }

        opened = true;

        dataSourceListener.onDataSourceConnected();
        transferListener.onTransferStart(this, dataSpec, true);

        // 通知上层本次请求已建立（用于识别 HLS 分片边界与分片容器格式）
        dataSourceListener.onDataSourceRequestOpened(dataSpec.uri, isPlaylistRequest);

        if (isPlaylistRequest) {
            return responseBody.contentLength();
        } else {
            // try to get shoutcast information from stream connection
            shoutcastInfo = ShoutcastInfo.Decode(response);
            dataSourceListener.onDataSourceShoutcastInfo(shoutcastInfo);

            metadataBytesToSkip = 0;
            if (shoutcastInfo != null) {
                remainingUntilMetadata = shoutcastInfo.metadataOffset;
            } else {
                remainingUntilMetadata = Integer.MAX_VALUE;
            }

            return responseBody.contentLength();
        }
    }

    @Override
    public void close() throws HttpDataSourceException {
        if (opened) {
            opened = false;
            transferListener.onTransferEnd(this, dataSpec, true);
        }

        if (responseBody != null) {
            closeQuietly(responseBody);
            responseBody = null;
        }
    }

    @Override
    public int read(byte[] buffer, int offset, int readLength) throws HttpDataSourceException {
        try {
            final int bytesTransferred = readInternal(buffer, offset, readLength);
            transferListener.onBytesTransferred(this, dataSpec, true, bytesTransferred);
            return bytesTransferred;
        } catch (HttpDataSourceException readError) {
            dataSourceListener.onDataSourceConnectionLost();
            throw readError;
        }
    }

    void sendToDataSourceListenersWithoutMetadata(byte[] buffer, int offset, int bytesAvailable) {
        // 上一轮不完整 metadata 块遗留的字节，先整体跳过（不混入音频输出）
        int canSkip = Math.min(metadataBytesToSkip, bytesAvailable);
        offset += canSkip;
        bytesAvailable -= canSkip;
        metadataBytesToSkip -= canSkip;
        remainingUntilMetadata -= canSkip;

        while (bytesAvailable > 0) {
            // 当前 buffer 跨过下一个 metadata 边界
            if (bytesAvailable > remainingUntilMetadata) {
                // 边界前的音频先行输出
                if (remainingUntilMetadata > 0) {
                    dataSourceListener.onDataSourceBytesRead(buffer, offset, remainingUntilMetadata);
                    offset += remainingUntilMetadata;
                    bytesAvailable -= remainingUntilMetadata;
                }

                // offset 现指向 metadata 长度字节（=size*16 bytes 的 metadata）
                int metadataSizeByte = buffer[offset] & 0xFF;
                int metaBlockBytes = metadataSizeByte * 16; // metadata 数据，不含长度字节本身

                if (bytesAvailable >= metaBlockBytes + 1) {
                    // 完整块：跳过 1 个长度字节 + metadata 数据，下一边界间距重置
                    if (metaBlockBytes > 0) {
                        byte[] metadataBytes = new byte[metaBlockBytes];
                        System.arraycopy(buffer, offset + 1, metadataBytes, 0, metaBlockBytes);
                        processMetadataBlock(metadataBytes);
                    }
                    offset += metaBlockBytes + 1;
                    bytesAvailable -= metaBlockBytes + 1;
                    metadataBytesToSkip = 0;
                    remainingUntilMetadata = shoutcastInfo.metadataOffset;
                } else {
                    // 不完整块（buffer 截断）：已到位部分先解析，剩余字节数记入 metadataBytesToSkip，
                    // 并在下一边界间距中计入待跳过的部分
                    Log.w(TAG, "Incomplete metadata block, need " + (metaBlockBytes + 1) + " bytes, but only " + bytesAvailable + " available");
                    if (bytesAvailable > 1) {
                        int availableDataSize = bytesAvailable - 1;
                        byte[] partialMetadataBytes = new byte[availableDataSize];
                        System.arraycopy(buffer, offset + 1, partialMetadataBytes, 0, availableDataSize);
                        processMetadataBlock(partialMetadataBytes);
                    }
                    metadataBytesToSkip = metaBlockBytes - (bytesAvailable - 1);
                    offset += bytesAvailable;
                    bytesAvailable = 0;
                    remainingUntilMetadata = shoutcastInfo.metadataOffset + metadataBytesToSkip;
                }
            }

            // 输出普通音频直到边界或 buffer 尾
            int bytesLeft = Math.min(bytesAvailable, remainingUntilMetadata);
            if (bytesLeft > 0) {
                dataSourceListener.onDataSourceBytesRead(buffer, offset, bytesLeft);
                offset += bytesLeft;
                bytesAvailable -= bytesLeft;
                remainingUntilMetadata -= bytesLeft;
            }
        }
    }

    private void processMetadataBlock(byte[] metadataBytes) {
        if (metadataBytes == null || metadataBytes.length == 0) {
            return;
        }

        int actualLength = metadataBytes.length;
        while (actualLength > 0 && metadataBytes[actualLength - 1] == 0) {
            actualLength--;
        }

        if (actualLength == 0) {
            return;
        }

        boolean isMetadataValid = false;
        for (int i = 0; i < actualLength - 10; i++) {
            if (metadataBytes[i] == 'S' && metadataBytes[i+1] == 't' && metadataBytes[i+2] == 'r' &&
                metadataBytes[i+3] == 'e' && metadataBytes[i+4] == 'a' && metadataBytes[i+5] == 'm' &&
                metadataBytes[i+6] == 'T' && metadataBytes[i+7] == 'i' && metadataBytes[i+8] == 't' &&
                metadataBytes[i+9] == 'l' && metadataBytes[i+10] == 'e') {
                isMetadataValid = true;
                break;
            }
        }

        if (!isMetadataValid) {
            return;
        }

        String metadataString = null;
        String[] encodings = {"ISO-8859-1", "UTF-8", "GBK", "GB2312", "Big5"};

        for (String encoding : encodings) {
            try {
                metadataString = new String(metadataBytes, 0, actualLength, encoding);
                if (metadataString.contains("StreamTitle") && metadataString.length() > 10) {
                    break;
                }
            } catch (Exception ignored) {
            }
        }

        if (metadataString == null) {
            return;
        }

        Map<String, String> metadataMap = parseMetadataString(metadataString);

        if (metadataMap.containsKey("StreamTitle")) {
            String streamTitle = metadataMap.get("StreamTitle");
            if (streamTitle != null && !streamTitle.trim().isEmpty()) {
                StreamLiveInfo streamLiveInfo = new StreamLiveInfo(metadataMap);
                dataSourceListener.onDataSourceStreamLiveInfo(streamLiveInfo);
            }
        }
    }
    
    private Map<String, String> parseMetadataString(String metadataString) {
        Map<String, String> metadataMap = new java.util.HashMap<>();

        if (metadataString == null || metadataString.isEmpty()) {
            return metadataMap;
        }

        String[] pairs = metadataString.split(";");

        for (String pair : pairs) {
            if (pair.isEmpty()) {
                continue;
            }

            int equalsIndex = pair.indexOf('=');
            if (equalsIndex == -1) {
                continue;
            }

            String key = pair.substring(0, equalsIndex).trim();
            String value = pair.substring(equalsIndex + 1).trim();

            if (value.length() >= 2 &&
                ((value.charAt(0) == '\'' && value.charAt(value.length() - 1) == '\'') ||
                 (value.charAt(0) == '"' && value.charAt(value.length() - 1) == '"'))) {
                value = value.substring(1, value.length() - 1);
            }

            metadataMap.put(key, value);
        }

        return metadataMap;
    }

    private int readInternal(byte[] buffer, int offset, int readLength) throws HttpDataSourceException {
        if (responseBody == null) {
            throw new HttpDataSourceException(dataSpec, PlaybackException.ERROR_CODE_IO_UNSPECIFIED, HttpDataSourceException.TYPE_READ);
        }

        InputStream stream = responseBody.byteStream();

        int bytesRead = 0;
        try {
            bytesRead = stream.read(buffer, offset, readLength);
        } catch (IOException e) {
            throw new HttpDataSourceException(e, dataSpec, PlaybackException.ERROR_CODE_IO_UNSPECIFIED, HttpDataSourceException.TYPE_READ);
        }

        // HLS 播放列表为文本，转发给录音监听器会污染录音文件，故直接跳过
        if (!isPlaylistRequest) {
            sendToDataSourceListenersWithoutMetadata(buffer, offset, bytesRead);
        }

        return bytesRead;
    }

    private static boolean isM3u8Uri(Uri uri) {
        if (uri == null) {
            return false;
        }
        String path = uri.getPath();
        return path != null && path.toLowerCase().endsWith(".m3u8");
    }

    @Override
    public Uri getUri() {
        return dataSpec.uri;
    }

    @Override
    public void setRequestProperty(String name, String value) {
        // Ignored
    }

    @Override
    public void clearRequestProperty(String name) {
        // Ignored
    }

    @Override
    public void clearAllRequestProperties() {
        // Ignored
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return responseHeaders;
    }

    @Override
    public int getResponseCode() {
        return 0;
    }

    @Override
    public void addTransferListener(TransferListener transferListener) {

    }
}
