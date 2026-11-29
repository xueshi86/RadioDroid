package net.programmierecke.radiodroid2.updater;

public class UpdateInfo {
    public final String latestVersion;
    public final String apkUrl;
    public final String apkFileName;
    public final long apkSize;
    /** GitHub Release 页面地址，用于查看完整更新说明 */
    public final String releaseUrl;
    public final boolean hasUpdate;

    public UpdateInfo(String latestVersion, String apkUrl, String apkFileName, long apkSize,
                      String releaseUrl, boolean hasUpdate) {
        this.latestVersion = latestVersion;
        this.apkUrl = apkUrl;
        this.apkFileName = apkFileName;
        this.apkSize = apkSize;
        this.releaseUrl = releaseUrl;
        this.hasUpdate = hasUpdate;
    }
}
