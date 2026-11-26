package net.programmierecke.radiodroid2.dlna;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 极简 UPnP SOAP 客户端，只覆盖 AVTransport 与 RenderingControl 的必要动作。
 */
public class DlnaSoapClient {
    private static final String TAG = "DlnaSoapClient";

    private static final String SERVICE_AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1";
    private static final String SERVICE_RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1";
    private static final MediaType SOAP_CONTENT_TYPE =
            MediaType.parse("text/xml; charset=\"utf-8\"");

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build();

    public void setAvTransportUri(@NonNull DlnaDevice device, @NonNull String url,
                                  @Nullable String title) throws IOException {
        String metadata = escape(DlnaXml.buildDidlLite(title, url));
        String inner = "<InstanceID>0</InstanceID>"
                + "<CurrentURI>" + escape(url) + "</CurrentURI>"
                + "<CurrentURIMetaData>" + metadata + "</CurrentURIMetaData>";
        invoke(device.avTransportControlUrl, SERVICE_AV_TRANSPORT, "SetAVTransportURI", inner);
    }

    public void play(@NonNull DlnaDevice device) throws IOException {
        invoke(device.avTransportControlUrl, SERVICE_AV_TRANSPORT, "Play",
                "<InstanceID>0</InstanceID><Speed>1</Speed>");
    }

    public void pause(@NonNull DlnaDevice device) throws IOException {
        invoke(device.avTransportControlUrl, SERVICE_AV_TRANSPORT, "Pause",
                "<InstanceID>0</InstanceID>");
    }

    public void stop(@NonNull DlnaDevice device) throws IOException {
        invoke(device.avTransportControlUrl, SERVICE_AV_TRANSPORT, "Stop",
                "<InstanceID>0</InstanceID>");
    }

    @NonNull
    public String getTransportState(@NonNull DlnaDevice device) throws IOException {
        String body = invoke(device.avTransportControlUrl, SERVICE_AV_TRANSPORT, "GetTransportInfo",
                "<InstanceID>0</InstanceID>");
        String state = tagValue(body, "CurrentTransportState");
        return state != null ? state : "UNKNOWN";
    }

    public void setVolume(@NonNull DlnaDevice device, int volume) throws IOException {
        if (device.renderingControlUrl == null) {
            return;
        }
        int clamped = Math.max(0, Math.min(100, volume));
        invoke(device.renderingControlUrl, SERVICE_RENDERING_CONTROL, "SetVolume",
                "<InstanceID>0</InstanceID><Channel>Master</Channel>"
                        + "<DesiredVolume>" + clamped + "</DesiredVolume>");
    }

    public int getVolume(@NonNull DlnaDevice device) throws IOException {
        if (device.renderingControlUrl == null) {
            return -1;
        }
        String body = invoke(device.renderingControlUrl, SERVICE_RENDERING_CONTROL, "GetVolume",
                "<InstanceID>0</InstanceID><Channel>Master</Channel>");
        String value = tagValue(body, "CurrentVolume");
        if (value != null) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException ignored) {
            }
        }
        return -1;
    }

    @NonNull
    private String invoke(@NonNull String controlUrl, @NonNull String serviceType,
                          @NonNull String action, @NonNull String innerXml) throws IOException {
        String envelope = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\""
                + " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
                + "<s:Body>"
                + "<u:" + action + " xmlns:u=\"" + serviceType + "\">"
                + innerXml
                + "</u:" + action + ">"
                + "</s:Body>"
                + "</s:Envelope>";

        Request request = new Request.Builder()
                .url(controlUrl)
                .header("SOAPACTION", "\"" + serviceType + "#" + action + "\"")
                .header("Connection", "close")
                .post(RequestBody.create(SOAP_CONTENT_TYPE, envelope))
                .build();

        Response response = httpClient.newCall(request).execute();
        try {
            String body = response.body() != null ? response.body().string() : "";
            if (!response.isSuccessful()) {
                throw new IOException("UPnP " + action + " failed: HTTP " + response.code() + " " + body);
            }
            return body;
        } finally {
            response.close();
        }
    }

    @Nullable
    private static String tagValue(@NonNull String xml, @NonNull String tag) {
        Pattern pattern = Pattern.compile("<" + tag + ">([^<]*)</" + tag + ">");
        Matcher matcher = pattern.matcher(xml);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    @NonNull
    private static String escape(@NonNull String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
