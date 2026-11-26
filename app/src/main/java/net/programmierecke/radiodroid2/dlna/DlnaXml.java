package net.programmierecke.radiodroid2.dlna;

import android.util.Xml;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.xmlpull.v1.XmlPullParser;

import java.io.StringReader;
import java.net.URL;

/**
 * DLNA 相关的 XML 解析与构造工具。
 */
public final class DlnaXml {

    private DlnaXml() {
    }

    /**
     * 解析设备描述 XML，提取友好名称、UDN 以及 AVTransport/RenderingControl 的 controlURL。
     *
     * @return 不是可用的 MediaRenderer 时返回 null
     */
    @Nullable
    public static DlnaDevice parseDeviceDescription(@NonNull String location, @NonNull String xml) {
        String friendlyName = null;
        String modelName = null;
        String udn = null;
        String serviceType = null;
        String avTransportUrl = null;
        String renderingControlUrl = null;

        try {
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            parser.setInput(new StringReader(xml));

            int event = parser.getEventType();
            String tag = null;
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    tag = parser.getName();
                } else if (event == XmlPullParser.TEXT && tag != null) {
                    String text = parser.getText();
                    text = text == null ? "" : text.trim();
                    if (!text.isEmpty()) {
                        if ("friendlyName".equals(tag)) {
                            if (friendlyName == null) friendlyName = text;
                        } else if ("modelName".equals(tag)) {
                            if (modelName == null) modelName = text;
                        } else if ("UDN".equals(tag)) {
                            if (udn == null) udn = text;
                        } else if ("serviceType".equals(tag)) {
                            serviceType = text;
                        } else if ("controlURL".equals(tag)) {
                            String resolved = resolveUrl(location, text);
                            if (resolved != null && serviceType != null) {
                                if (serviceType.contains(":service:AVTransport:")) {
                                    avTransportUrl = resolved;
                                } else if (serviceType.contains(":service:RenderingControl:")) {
                                    renderingControlUrl = resolved;
                                }
                            }
                        }
                    }
                } else if (event == XmlPullParser.END_TAG && "service".equals(parser.getName())) {
                    serviceType = null;
                }
                event = parser.next();
            }
        } catch (Exception e) {
            return null;
        }

        if (udn == null || avTransportUrl == null) {
            return null;
        }

        return new DlnaDevice(udn, friendlyName, modelName, location, avTransportUrl, renderingControlUrl);
    }

    /**
     * 构造多数渲染器都能接受的 DIDL-Lite 元数据。
     */
    @NonNull
    public static String buildDidlLite(@Nullable String title, @NonNull String url) {
        String safeTitle = escape(title == null || title.isEmpty() ? "Radio" : title);
        String safeUrl = escape(url);
        String mime = guessMimeType(url);
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"radiodroid\" parentID=\"0\" restricted=\"1\">"
                + "<dc:title>" + safeTitle + "</dc:title>"
                + "<upnp:class>object.item.audioItem.radio</upnp:class>"
                + "<res protocolInfo=\"http-get:*:" + mime + ":*\">" + safeUrl + "</res>"
                + "</item></DIDL-Lite>";
    }

    @NonNull
    private static String guessMimeType(@NonNull String url) {
        String lower = url.toLowerCase();
        if (lower.contains(".m3u8")) {
            return "application/vnd.apple.mpegurl";
        }
        if (lower.contains(".aac")) {
            return "audio/aac";
        }
        if (lower.contains(".mp4") || lower.contains(".m4a")) {
            return "audio/mp4";
        }
        return "audio/mpeg";
    }

    @Nullable
    private static String resolveUrl(@NonNull String base, @NonNull String path) {
        try {
            return new URL(new URL(base), path).toString();
        } catch (Exception e) {
            return null;
        }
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
