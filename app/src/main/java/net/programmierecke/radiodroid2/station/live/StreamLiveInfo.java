package net.programmierecke.radiodroid2.station.live;

import android.os.Build;
import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;

import net.programmierecke.radiodroid2.BuildConfig;

import java.util.HashMap;
import java.util.Map;

public class StreamLiveInfo implements Parcelable {

    final private String TAG = "StreamLiveInfo";

    public StreamLiveInfo(Map<String, String> rawMetadata) {
        this.rawMetadata = rawMetadata;

        if (rawMetadata != null && rawMetadata.containsKey("StreamTitle")) {
            title = rawMetadata.get("StreamTitle");

            // 空白归一：部分电台（如 ICECAST 服务器）返回仅含空格的 StreamTitle，
            // TextUtils.isEmpty 将其判为非空，导致「正在播放」行与曲目历史显示空白。
            // 将纯空白标题归一为空串，走统一的未知兜底。
            if (title != null && title.trim().isEmpty()) {
                Log.w(TAG, "StreamLiveInfo构造函数 - StreamTitle仅为空白('" + title + "')，归一为空串");
                title = "";
            }

            // 编码修复（详细过程见 debugLog）
            if (title != null && !title.isEmpty()) {
                title = fixEncodingIssues(title);
            }

            if (!TextUtils.isEmpty(title)) {
                // 尝试智能解析元数据
                parseMetadataIntelligently(title);
            } else if (title != null && title.isEmpty()) {
                // 处理空字符串情况（可能是检测到数据损坏）
                Log.w(TAG, "StreamLiveInfo构造函数 - 检测到空标题，可能是数据损坏");
                // 保持artist和track为空字符串，不进行解析
            }
        } else {
            Log.w(TAG, "StreamLiveInfo构造函数 - 原始元数据为空或不包含StreamTitle");
        }

        // 兜底：智能解析出的 artist/track 也可能为空白（如「歌手 - 」这类畸形标题），
        // 统一归一为空串，保证 hasArtistAndTrack() 与 UI 未知兜底判定一致
        if (artist.trim().isEmpty()) {
            artist = "";
        }
        if (track.trim().isEmpty()) {
            track = "";
        }

        // 诊断日志统一收敛到 debug 构建：每次元数据更新仅此一行，
        // 携带原始输入与最终结果，足够定位乱码/误拆问题（release 构建零输出）
        debugLog("解析完成: 原始元数据=" + rawMetadata + " -> 艺术家='" + artist + "', 曲目='" + track + "'");
    }

    /**
     * debug 构建专用的诊断日志入口。release 构建直接短路，
     * 避免逐字符 Unicode dump、字节 dump 等高频诊断日志的开销。
     */
    private void debugLog(String message) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, message);
        }
    }

    /**
     * 尝试修复编码问题，使用多种编码组合检测和修复
     * @param input 可能存在编码问题的字符串
     * @return 修复后的字符串
     */
    private String fixEncodingIssues(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        
        // 如果字符串看起来已经是合理的，直接返回
        if (isReasonableString(input)) {
            return input;
        }
        
        try {
            // 编码修复尝试列表，按优先级排序
            String[][] encodingPairs = {
                {"ISO-8859-1", "UTF-8"},   // 最常见的情况：UTF-8被错误地用ISO-8859-1解码
                {"GBK", "UTF-8"},          // 中文常见情况：UTF-8被错误地用GBK解码
                {"ISO-8859-1", "GBK"},     // 中文情况：GBK被错误地用ISO-8859-1解码
                {"ISO-8859-1", "GB2312"},   // 中文旧编码情况
                {"ISO-8859-1", "Big5"},     // 繁体中文情况
                {"UTF-8", "ISO-8859-1"},   // 反向情况：ISO-8859-1被错误地用UTF-8解码
                {"GB2312", "UTF-8"},       // 中文情况：UTF-8被错误地用GB2312解码
                {"Big5", "UTF-8"}          // 繁体中文情况：UTF-8被错误地用Big5解码
            };
            
            for (String[] pair : encodingPairs) {
                try {
                    // 尝试将字符串按源编码转换为字节，然后按目标编码解码
                    byte[] bytes = input.getBytes(pair[0]);
                    String fixedString = new String(bytes, pair[1]);
                    
                    // 检查修复后的字符串是否合理
                    if (isReasonableString(fixedString) && !fixedString.equals(input)) {
                        debugLog("fixEncodingIssues - 成功修复编码问题，使用组合: " + pair[0] + " -> " + pair[1]);
                        debugLog("fixEncodingIssues - 原始字符串: " + input);
                        debugLog("fixEncodingIssues - 修复后字符串: " + fixedString);
                        return fixedString;
                    }
                } catch (Exception e) {
                    // 忽略单个编码组合的异常，继续尝试下一个
                    Log.d(TAG, "fixEncodingIssues - 尝试编码组合 " + pair[0] + " -> " + pair[1] + " 失败: " + e.getMessage());
                }
            }
            
            // 尝试直接检测UTF-8编码
            if (isUtf8Encoded(input)) {
                try {
                    byte[] bytes = input.getBytes("ISO-8859-1");
                    String fixedString = new String(bytes, "UTF-8");
                    if (isReasonableString(fixedString)) {
                        debugLog("fixEncodingIssues - 直接检测到UTF-8编码并修复");
                        return fixedString;
                    }
                } catch (Exception e) {
                    Log.d(TAG, "fixEncodingIssues - UTF-8直接检测失败: " + e.getMessage());
                }
            }
            
            debugLog("fixEncodingIssues - 无法自动修复编码问题，返回原始字符串");
            return input;
            
        } catch (Exception e) {
            Log.e(TAG, "fixEncodingIssues - 修复编码时出错: " + e.getMessage());
            return input;
        }
    }
    
    /**
     * 检测字符串是否可能是UTF-8编码被错误解码
     * @param input 要检测的字符串
     * @return 如果可能是UTF-8编码返回true，否则返回false
     */
    private boolean isUtf8Encoded(String input) {
        if (input == null || input.isEmpty()) {
            return false;
        }
        
        int consecutiveInvalidChars = 0;
        int potentialUtf8Sequences = 0;
        
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            
            // 检测常见的UTF-8编码错误模式
            // 例如：Ã¥Â¦Â -> 如 (UTF-8: E5 A6 82)
            if ((c >= 0xC0 && c <= 0xDF) || // UTF-8 2字节前缀
                (c >= 0xE0 && c <= 0xEF) || // UTF-8 3字节前缀
                (c >= 0xF0 && c <= 0xF7)) { // UTF-8 4字节前缀
                potentialUtf8Sequences++;
                consecutiveInvalidChars = 0;
            } else if (c >= 0x80 && c <= 0xBF) { // UTF-8 后续字节
                if (i > 0) {
                    char prevChar = input.charAt(i - 1);
                    if ((prevChar >= 0xC0 && prevChar <= 0xF7)) {
                        // 这是一个有效的UTF-8后续字节
                        consecutiveInvalidChars = 0;
                    } else {
                        consecutiveInvalidChars++;
                    }
                } else {
                    consecutiveInvalidChars++;
                }
            } else if (c < 0x20 || c == 0x7F) {
                // 控制字符，可能表示编码问题
                consecutiveInvalidChars++;
            } else {
                // 普通ASCII字符
                consecutiveInvalidChars = 0;
            }
            
            // 如果连续出现太多无效字符，可能不是UTF-8
            if (consecutiveInvalidChars > 3) {
                return false;
            }
        }
        
        // 如果有足够多的潜在UTF-8序列，认为可能是UTF-8编码
        return potentialUtf8Sequences > input.length() * 0.1; // 至少10%的字符是潜在的UTF-8序列
    }
    
    /**
     * 检查字符串是否"合理"（即不太可能是乱码）
     * @param str 要检查的字符串
     * @return 如果字符串合理返回true，否则返回false
     */
    private boolean isReasonableString(String str) {
        if (str == null || str.isEmpty()) {
            return false;
        }
        
        // 检查是否包含中文字符
        int chineseCharCount = 0;
        int totalCharCount = str.length();
        
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            // 中文字符的Unicode范围
            if ((c >= 0x4E00 && c <= 0x9FFF) || 
                (c >= 0x3400 && c <= 0x4DBF) ||
                (c >= 0x20000 && c <= 0x2A6DF) ||
                (c >= 0x2A700 && c <= 0x2B73F) ||
                (c >= 0x2B740 && c <= 0x2B81F) ||
                (c >= 0x2B820 && c <= 0x2CEAF) ||
                (c >= 0xF900 && c <= 0xFAFF) ||
                (c >= 0x2F800 && c <= 0x2FA1F)) {
                chineseCharCount++;
            }
        }
        
        // 如果中文字符占比超过30%，认为是合理的中文文本
        double chineseRatio = (double) chineseCharCount / totalCharCount;
        if (chineseRatio > 0.3) {
            debugLog("isReasonableString - 中文字符占比: " + chineseRatio + ", 认为是合理的中文文本");
            return true;
        }
        
        // 检查是否包含常见的英文单词字符
        int englishCharCount = 0;
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == ' ') {
                englishCharCount++;
            }
        }
        
        // 如果英文字符占比超过70%，认为是合理的英文文本
        double englishRatio = (double) englishCharCount / totalCharCount;
        if (englishRatio > 0.7) {
            debugLog("isReasonableString - 英文字符占比: " + englishRatio + ", 认为是合理的英文文本");
            return true;
        }
        
        debugLog("isReasonableString - 中文字符占比: " + chineseRatio + ", 英文字符占比: " + englishRatio + ", 认为不是合理的文本");
        return false;
    }

    public @NonNull
    String getTitle() {
        return title;
    }

    public
    boolean hasArtistAndTrack() {
        return ! (artist.isEmpty() || track.isEmpty());
    }

    public @NonNull
    String getArtist() {
        return artist;
    }

    public @NonNull
    String getTrack() {
        return track;
    }

    public Map<String, String> getRawMetadata() {
        return rawMetadata;
    }

    private String title = "";
    private String artist = "";
    private String track = "";
    private Map<String, String> rawMetadata;

    protected StreamLiveInfo(Parcel in) {
        title = in.readString();
        artist = in.readString();
        track = in.readString();
        // readMap 要求非 null 目标 Map；旧版两参重载已过时，API 34+ 走带类型参数的版本
        rawMetadata = new HashMap<>();
        readMapCompat(in);
    }

    @SuppressWarnings("deprecation")
    private void readMapCompat(Parcel in) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            in.readMap(rawMetadata, String.class.getClassLoader(), String.class, String.class);
        } else {
            in.readMap(rawMetadata, String.class.getClassLoader());
        }
    }

    public static final Creator<StreamLiveInfo> CREATOR = new Creator<StreamLiveInfo>() {
        @Override
        public StreamLiveInfo createFromParcel(Parcel in) {
            return new StreamLiveInfo(in);
        }

        @Override
        public StreamLiveInfo[] newArray(int size) {
            return new StreamLiveInfo[size];
        }
    };

    @Override
    public int describeContents() {
        return 0;
    }

    /**
     * 智能解析元数据，处理不同格式的电台信息
     * @param title 原始标题字符串
     */
    /**
     * 智能元信息解析，支持多种格式和极端情况
     * 使用简化的解析策略，优先处理常见格式，然后处理特殊格式
     */
    private void parseMetadataIntelligently(String title) {
        debugLog("=== parseMetadataIntelligently开始 ===");
        debugLog("parseMetadataIntelligently - 原始标题: " + title);
        
        // 默认值
        artist = "";
        track = "";
        
        // 预处理标题
        String originalTitle = title;
        title = preprocessTitle(title);
        debugLog("parseMetadataIntelligently - 预处理后标题: " + title);
        
        if (title.isEmpty()) {
            Log.w(TAG, "parseMetadataIntelligently - 预处理后标题为空，返回");
            return;
        }
        
        // 检查是否包含过多问号，如果是则忽略此元数据
        if (isMetadataCorrupted(title)) {
            Log.w(TAG, "parseMetadataIntelligently - 检测到元数据损坏，忽略此元数据");
            return;
        }
        
        boolean parseSuccess = false;

        // 非音乐节目标识检测：广播自动化系统（如 iHeart 电台）在广告块/节目段发送
        // 「Spot Block - End」「Commercial Break」等标记，虽常带「 - 」分隔符但并非
        // 「艺术家 - 曲目」结构。必须先于常规分割识别，否则被误拆出假艺术家/假曲目。
        if (isNonMusicProgramIdentifier(title)) {
            debugLog("parseMetadataIntelligently - 检测到非音乐节目标识，整体作为节目名: '" + title + "'");
            artist = "";
            track = title;
            parseSuccess = true;
        }
        // 简化的解析流程：一次遍历尝试所有格式
        if (!parseSuccess) {
            try {
                // 1. 首先尝试字段格式解析（如title=, artist=, text=等）
                if (title.contains("=") && (title.contains("text=") || title.contains("title=") || title.contains("artist="))) {
                    parseSuccess = parseFieldFormats(title);
                }
                // 2. 如果不是字段格式，尝试标准格式解析
                if (!parseSuccess) {
                    parseSuccess = parseStandardFormats(title);
                }
                // 3. 如果标准格式解析失败，尝试特殊格式解析
                if (!parseSuccess) {
                    parseSuccess = parseSpecialFormats(title);
                }
                // 4. 作为最后手段，尝试智能分割
                if (!parseSuccess) {
                    parseAsLastResort(title);
                    parseSuccess = true; // 最后手段总是会产生结果
                }
            } catch (Exception e) {
                Log.e(TAG, "parseMetadataIntelligently - 解析过程中出错: " + e.getMessage(), e);
                // 出错时使用安全的默认值
                artist = "Unknown Artist";
                track = "Unknown Track";
            }
        }
        
        // 字段格式复核：iHeart 等自动化电台会把曲目信息以
        //   title="End",artist="Spot Block",song_spot="T",...
        // 这样的字段串下发，整串检测在解析链前端不命中（串首是 title= 而不是 Spot Block），
        // 于是「Spot Block」被当成艺术家、广告段标记「End」被当成曲目。
        // 因此解析成功后再对拆出来的艺术家值复核一次：它本身是广告块/节目段标记时，
        // 说明这不是「艺术家 - 曲目」结构，还原为单一节目名。
        if (parseSuccess && artist != null && !artist.isEmpty() && isNonMusicProgramIdentifier(artist)) {
            debugLog("parseMetadataIntelligently - 解析出的艺术家为非音乐节目标识，还原为节目名: '" + artist + "'");
            final String programName = (track == null || track.isEmpty()) ? artist : artist + " - " + track;
            artist = "";
            track = programName;
        }

        // 清理结果
        cleanParsingResults();
        
        debugLog("parseMetadataIntelligently - 最终解析结果 - 艺术家: '" + artist + "', 歌曲: '" + track + "'");
        debugLog("=== parseMetadataIntelligently结束 ===");
    }
    
    /**
     * 从包含text字段的字符串中提取歌曲名
     * @param input 包含text字段的字符串
     * @return 提取的歌曲名
     */
    private String extractTextValue(String input) {
        // 查找text字段
        int textIndex = input.indexOf("text=");
        if (textIndex == -1) {
            return input;
        }
        
        // 跳过"text="
        int valueStart = textIndex + 5;
        
        // 检查是否有引号
        if (valueStart < input.length() && input.charAt(valueStart) == '"') {
            // 找到匹配的结束引号
            int valueEnd = input.indexOf('"', valueStart + 1);
            if (valueEnd != -1) {
                return input.substring(valueStart + 1, valueEnd);
            }
        }
        
        // 如果没有引号，查找下一个空格或字段结束
        int valueEnd = input.indexOf(' ', valueStart);
        if (valueEnd == -1) {
            valueEnd = input.length();
        }
        
        return input.substring(valueStart, valueEnd);
    }
    
    /**
     * 从包含指定字段的字符串中提取字段值
     * @param input 包含字段的字符串
     * @param fieldName 字段名（如"title"或"artist"）
     * @return 提取的字段值
     */
    private String extractFieldValue(String input, String fieldName) {
        debugLog("=== extractFieldValue开始 ===");
        debugLog("extractFieldValue - 输入字符串: " + input);
        debugLog("extractFieldValue - 字段名: " + fieldName);
        
        // 构建字段模式，如title="
        String fieldPattern = fieldName + "=\"";
        debugLog("extractFieldValue - 查找模式: " + fieldPattern);
        
        int fieldIndex = input.indexOf(fieldPattern);
        debugLog("extractFieldValue - 字段位置: " + fieldIndex);
        
        if (fieldIndex == -1) {
            debugLog("extractFieldValue - 未找到字段，返回空字符串");
            return "";
        }
        
        // 跳过字段名和等号和引号
        int valueStart = fieldIndex + fieldPattern.length();
        debugLog("extractFieldValue - 值开始位置: " + valueStart);
        
        // 找到匹配的结束引号
        int valueEnd = input.indexOf('"', valueStart);
        debugLog("extractFieldValue - 值结束位置: " + valueEnd);
        
        if (valueEnd != -1) {
            String extractedValue = input.substring(valueStart, valueEnd);
            debugLog("extractFieldValue - 提取的值: '" + extractedValue + "'");
            return extractedValue;
        }
        
        // 如果没有找到结束引号，返回空字符串
        debugLog("extractFieldValue - 未找到结束引号，返回空字符串");
        return "";
    }
    
    /**
     * 从包含text字段的字符串中提取歌曲名（改进版本）
     * @param input 包含text字段的字符串
     * @return 提取的歌曲名
     */
    private String extractTextValueImproved(String input) {
        // 查找text字段
        int textIndex = input.indexOf("text=");
        if (textIndex == -1) {
            return "";
        }
        
        // 跳过"text="
        int valueStart = textIndex + 5;
        
        // 检查是否有引号
        if (valueStart < input.length() && input.charAt(valueStart) == '"') {
            // 找到匹配的结束引号
            int valueEnd = input.indexOf('"', valueStart + 1);
            if (valueEnd != -1) {
                return input.substring(valueStart + 1, valueEnd);
            }
        }
        
        // 如果没有引号，查找下一个空格或字段结束
        int valueEnd = input.indexOf(' ', valueStart);
        if (valueEnd == -1) {
            valueEnd = input.length();
        }
        
        return input.substring(valueStart, valueEnd);
    }
    
    /**
     * 检查元数据是否损坏
     * @param title 要检查的标题
     * @return 如果元数据损坏返回true，否则返回false
     */
    private boolean isMetadataCorrupted(String title) {
        if (title == null || title.isEmpty()) {
            return false;
        }
        
        // 计算问号字符的数量
        int questionMarkCount = 0;
        for (int i = 0; i < title.length(); i++) {
            if (title.charAt(i) == '?') {
                questionMarkCount++;
            }
        }
        
        // 计算控制字符的数量
        int controlCharCount = 0;
        for (int i = 0; i < title.length(); i++) {
            char c = title.charAt(i);
            if (Character.isISOControl(c) && c != '\t' && c != '\n' && c != '\r') {
                controlCharCount++;
            }
        }
        
        // 计算问号和控制字符的比例
        double questionMarkRatio = (double) questionMarkCount / title.length();
        double controlCharRatio = (double) controlCharCount / title.length();
        
        // 放宽损坏检测标准：
        // 1. 问号比例超过50%才认为损坏（之前是30%）
        // 2. 控制字符比例超过20%才认为损坏（之前是10%）
        // 3. 只有在标题很短（小于10字符）且包含多个问号（大于等于2个）时才认为损坏
        boolean isCorrupted = (questionMarkRatio > 0.5) || 
                             (controlCharRatio > 0.2) || 
                             (questionMarkCount >= 2 && title.length() < 10);
        
        if (BuildConfig.DEBUG && isCorrupted) {
            Log.d(TAG, "isMetadataCorrupted - 检测到损坏的元数据: '" + title + 
                  "', 问号数量: " + questionMarkCount + 
                  ", 控制字符数量: " + controlCharCount +
                  ", 总长度: " + title.length() + 
                  ", 问号比例: " + String.format("%.2f", questionMarkRatio) +
                  ", 控制字符比例: " + String.format("%.2f", controlCharRatio));
        } else if (BuildConfig.DEBUG && questionMarkCount > 0) {
            Log.d(TAG, "isMetadataCorrupted - 元数据包含问号但未达到损坏阈值: '" + title + 
                  "', 问号数量: " + questionMarkCount + 
                  ", 总长度: " + title.length() + 
                  ", 问号比例: " + String.format("%.2f", questionMarkRatio));
        }
        
        return isCorrupted;
    }

    /**
     * 检测标题是否为广播自动化系统的非音乐节目标识（广告块、报时、新闻播报等）。
     * 这类标记常带「 - 」分隔符（如 iHeart 电台的「Spot Block - End」），但并非
     * 「艺术家 - 曲目」结构，绝不能按常规分割，否则产生假艺术家/假曲目。
     * 模式全部锚定整串、大小写不敏感、收敛于广播自动化常用词汇，
     * 不做子串匹配，避免误伤包含相同单词的真实歌曲（如「News of the World」）。
     */
    private boolean isNonMusicProgramIdentifier(String title) {
        if (title == null || title.isEmpty()) return false;

        String t = title.toLowerCase(java.util.Locale.ROOT);
        // 归一空白（含不间断空格等 Unicode 空白）、剥掉串首的引号/标点/零宽字符，
        // 再归一「-」两侧空格：否则「"Spot Block - End"」「\u00A0Spot Block - End」
        // 这类带前缀噪声的标记会绕过锚定匹配，继续走「艺术家 - 曲目」分割
        t = t.replaceAll("[\\s\\u00A0\\u2007\\u202F]+", " ").trim();
        t = t.replaceAll("^[^\\p{L}\\p{N}]+", "");
        t = t.replaceAll("\\s*-\\s*", " - ");

        String[] patterns = {
            "^spot\\s*-?\\s*block.*",                                        // Spot Block / Spot Block - End / Spot Block Start
            "^(commercial|advertisements?|ads?)(\\s+(block|break|set|cluster|break))?((\\s+-\\s+|\\s+)(end|start|end\\s+of\\s+break))?$",
            "^(legal|station)\\s+(id|identification).*$",                    // Legal ID / Station Identification
            "^id(\\s+identification)?$",                                     // ID
            "^break(\\s+(block|set|feeder))?((\\s+-\\s+|\\s+)(end|start))?$",
            "^(psa|public\\s+service\\s+announcement).*$",
            "^promo(tion)?(\\s+(block|set))?((\\s+-\\s+|\\s+)(end|start))?$",
            "^(news|weather|traffic|sports)(\\s+(block|break|report|update|watch|center|roundup))?((\\s+-\\s+|\\s+)(end|start|top))?$",
            "^(top\\s+of\\s+(the\\s+)?hour|time\\s+check|station\\s+voice)$"
        };
        for (String p : patterns) {
            if (t.matches(p)) return true;
        }
        return false;
    }
    
    /**
     * 预处理标题，移除无效字符和标准化格式
     */
    private String preprocessTitle(String title) {
        if (title == null || title.trim().isEmpty()) {
            return "";
        }
        
        // 移除控制字符（保留常见的空白字符）
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < title.length(); i++) {
            char c = title.charAt(i);
            if (c == '\t' || c == '\n' || c == '\r' || !Character.isISOControl(c)) {
                cleaned.append(c);
            }
        }
        
        String result = cleaned.toString().trim();
        
        // 处理一些常见的格式问题
        result = result.replaceAll("^\\s*[-=]+\\s*", ""); // 移除开头的-或=
        result = result.replaceAll("\\s*[-=]+\\s*$", ""); // 移除结尾的-或=
        result = result.replaceAll("\\s+", " "); // 标准化空白字符
        
        return result;
    }
    
    /**
     * 解析标准格式和常见变体
     */
    private boolean parseStandardFormats(String title) {
        // 如果包含字段格式，不使用标准格式解析
        if (title.contains("text=") || title.contains("title=") || title.contains("artist=")) {
            debugLog("parseStandardFormats - 检测到字段格式，跳过标准格式解析");
            return false;
        }
        
        // 标准格式 "艺术家 - 歌曲名"
        if (title.contains(" - ")) {
            String[] parts = title.split(" - ", 2);
            artist = parts[0].trim();
            track = parts[1].trim();
            
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parseStandardFormats - 使用标准格式解析");
            }
            return true;
        }
        
        // 包含"+"分隔符的格式（处理一些特殊格式）
        if (title.contains("+")) {
            return parsePlusSeparatedFormat(title);
        }
        
        return false;
    }
    
    /**
     * 解析包含+分隔符的格式
     */
    private boolean parsePlusSeparatedFormat(String title) {
        // 将所有"+"替换为空格
        String normalizedTitle = title.replace("+", " ");

        // 仅接受空格包裹的「 - 」分隔符（裸「-」会把连字词拆出假艺术家）
        if (normalizedTitle.contains(" - ")) {
            String[] parts = normalizedTitle.split(" - ", 2);

            if (parts.length >= 2) {
                artist = parts[0].trim();
                track = parts[1].trim();

                // 检查并移除重复的艺术家名称
                if (track.startsWith(artist)) {
                    track = track.substring(artist.length()).trim();
                }

                debugLog("parsePlusSeparatedFormat - 使用+替换为空格，-作为分隔符解析");
                return true;
            }
        }

        // 如果没有「 - 」分隔符，整个字符串作为歌曲名
        artist = "";
        track = normalizedTitle;

        debugLog("parsePlusSeparatedFormat - 使用+替换为空格，但没有-分隔符");
        return true;
    }
    
    /**
     * 解析特殊格式和极端情况
     */
    private boolean parseSpecialFormats(String title) {
        // 处理空艺术家字段的情况：" - 歌曲名"
        if (title.startsWith(" - ")) {
            String remaining = title.substring(3).trim();
            if (!remaining.isEmpty()) {
                artist = "Unknown Artist";
                track = remaining;
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "parseSpecialFormats - 检测到空艺术家字段，艺术家设为: " + artist + ", 歌曲名: " + track);
                }
                return true;
            }
        }
        
        // 处理只有歌曲名的情况
        if (!title.contains(" - ") && !title.contains("=") && !title.contains("+")) {
            artist = "";
            track = title;
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parseSpecialFormats - 检测到只有歌曲名的情况");
            }
            return true;
        }
        
        // 处理包含多个分隔符的情况
        if (title.split(" - ").length > 2) {
            String[] parts = title.split(" - ", 3);
            if (parts.length >= 3) {
                // 可能是 "艺术家 - 专辑 - 歌曲名" 格式
                artist = parts[0].trim();
                track = parts[2].trim(); // 取最后一部分作为歌曲名
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "parseSpecialFormats - 检测到多分隔符格式，可能是艺术家-专辑-歌曲名");
                }
                return true;
            }
        }
        
        // 处理包含HTML实体或特殊字符的情况
        if (title.contains("&amp;") || title.contains("&quot;") || title.contains("&lt;") || title.contains("&gt;")) {
            return parseWithHtmlEntities(title);
        }
        
        // 处理包含过多空白字符的情况
        if (title.matches(".*\\s{3,}.*")) {
            return parseWithExcessiveWhitespace(title);
        }
        
        // 处理包含URL或链接的情况
        if (title.matches(".*https?://.*") || title.matches(".*www\\..*")) {
            return parseWithUrl(title);
        }
        
        // 处理包含非标准字符的情况
        if (title.matches(".*[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F].*")) {
            return parseWithControlCharacters(title);
        }
        
        return false;
    }
    
    /**
     * 解析字段格式（如text=, title=等）
     */
    private boolean parseFieldFormats(String title) {
        debugLog("=== parseFieldFormats开始 ===");
        debugLog("parseFieldFormats - 输入标题: " + title);
        debugLog("parseFieldFormats - 标题长度: " + title.length());
        
        try {
            // 包含text字段的格式
            if (title.contains("text=")) {
                debugLog("parseFieldFormats - 检测到text字段，调用parseTextFieldFormat");
                return parseTextFieldFormat(title);
            }
            
            // 包含title和artist字段的格式
            if (title.contains("title=") && title.contains("artist=")) {
                debugLog("parseFieldFormats - 检测到title和artist字段");
                
                String extractedArtist = extractFieldValue(title, "artist");
                String extractedTrack = extractFieldValue(title, "title");
                
                debugLog("parseFieldFormats - 提取的artist原始值: '" + extractedArtist + "'");
                debugLog("parseFieldFormats - 提取的track原始值: '" + extractedTrack + "'");
                
                artist = extractedArtist;
                track = extractedTrack;
                
                debugLog("parseFieldFormats - 最终artist: '" + artist + "'");
                debugLog("parseFieldFormats - 最终track: '" + track + "'");
                
                return true;
            }
            
            // 只包含title字段的格式
            if (title.contains("title=") && !title.contains("artist=")) {
                debugLog("parseFieldFormats - 检测到只有title字段");
                track = extractFieldValue(title, "title");
                artist = "Unknown Artist";
                return true;
            }
            
            // 只包含artist字段的格式
            if (title.contains("artist=") && !title.contains("title=")) {
                debugLog("parseFieldFormats - 检测到只有artist字段");
                artist = extractFieldValue(title, "artist");
                track = "Unknown Track";
                return true;
            }
            
            // 支持以冒号分隔的字段格式（如title:value）
            if (title.matches(".*\\w+:[^=].*")) {
                debugLog("parseFieldFormats - 检测到冒号分隔的字段格式");
                return parseColonSeparatedFields(title);
            }
            
            debugLog("parseFieldFormats - 未检测到已知的字段格式");
            return false;
        } catch (Exception e) {
            Log.e(TAG, "parseFieldFormats - 解析字段格式时出错: " + e.getMessage(), e);
            return false;
        }
    }
    
    /**
     * 解析冒号分隔的字段格式（如title:value）
     */
    private boolean parseColonSeparatedFields(String title) {
        try {
            // 尝试匹配title:value格式
            if (title.contains("title:") && title.contains("artist:")) {
                // 提取artist和title
                String extractedArtist = extractColonFieldValue(title, "artist");
                String extractedTrack = extractColonFieldValue(title, "title");
                
                artist = extractedArtist;
                track = extractedTrack;
                return true;
            } else if (title.contains("title:")) {
                // 只提取title
                track = extractColonFieldValue(title, "title");
                artist = "Unknown Artist";
                return true;
            } else if (title.contains("artist:")) {
                // 只提取artist
                artist = extractColonFieldValue(title, "artist");
                track = "Unknown Track";
                return true;
            }
            return false;
        } catch (Exception e) {
            Log.e(TAG, "parseColonSeparatedFields - 解析冒号分隔字段时出错: " + e.getMessage(), e);
            return false;
        }
    }
    
    /**
     * 从冒号分隔的字符串中提取字段值
     */
    private String extractColonFieldValue(String input, String fieldName) {
        try {
            String pattern = fieldName + ":";
            int fieldIndex = input.indexOf(pattern);
            if (fieldIndex == -1) {
                return "";
            }
            
            int valueStart = fieldIndex + pattern.length();
            int valueEnd = input.indexOf(" ", valueStart);
            if (valueEnd == -1) {
                valueEnd = input.indexOf(";", valueStart);
            }
            if (valueEnd == -1) {
                valueEnd = input.length();
            }
            
            return input.substring(valueStart, valueEnd).trim();
        } catch (Exception e) {
            Log.e(TAG, "extractColonFieldValue - 提取冒号字段值时出错: " + e.getMessage(), e);
            return "";
        }
    }
    
    /**
     * 解析包含text字段的格式
     */
    private boolean parseTextFieldFormat(String title) {
        debugLog("=== parseTextFieldFormat开始 ===");
        debugLog("parseTextFieldFormat - 输入标题: " + title);
        
        try {
            // 尝试从text字段前提取艺术家
            int textIndex = title.indexOf("text=");
            debugLog("parseTextFieldFormat - text=位置: " + textIndex);
            
            if (textIndex > 0) {
                // 查找text字段前的艺术家名称
                String beforeText = title.substring(0, textIndex).trim();
                debugLog("parseTextFieldFormat - text字段前内容: '" + beforeText + "'");
                
                // 处理多种分隔符情况
                String[] separators = {" - ", "-", " | ", "|", ": ", ":"};
                boolean foundSeparator = false;
                
                for (String separator : separators) {
                    if (beforeText.contains(separator)) {
                        int separatorIndex = beforeText.lastIndexOf(separator);
                        artist = beforeText.substring(0, separatorIndex).trim();
                        debugLog("parseTextFieldFormat - 使用分隔符 '" + separator + "' 提取艺术家: '" + artist + "'");
                        foundSeparator = true;
                        break;
                    }
                }
                
                if (!foundSeparator) {
                    // 如果没有找到分隔符，直接使用整个前缀作为艺术家
                    artist = beforeText;
                    debugLog("parseTextFieldFormat - 直接使用text前内容作为艺术家: '" + artist + "'");
                }
            } else {
                debugLog("parseTextFieldFormat - text字段位于开头，无法从前缀提取艺术家");
                artist = "";
            }
            
            // 提取text字段值
            String textValue = extractTextValueImproved(title);
            debugLog("parseTextFieldFormat - 提取的text值: '" + textValue + "'");
            
            if (textValue.isEmpty()) {
                // 如果提取失败，尝试使用原始方法
                textValue = extractTextValue(title);
                debugLog("parseTextFieldFormat - 原始方法提取的text值: '" + textValue + "'");
            }
            
            track = textValue;
            
            // 处理特殊情况：如果艺术家为空且track不为空
            if ((artist == null || artist.trim().isEmpty()) && !track.isEmpty()) {
                // 检查是否是特殊标识模式
                if (track.matches(".*\\b(ID|LEGAL|SPOT|PROMO|COMMERCIAL|ADVERTISEMENT|BLOCK|INTRO|OUTRO)\\b.*") || 
                    track.matches(".*\\b\\d{2,3}_.*") || // 匹配类似"04_"或"123_"的模式
                    track.matches(".*[A-Z]{3,4}\\s*-\\s*[A-Z]+.*") || // 匹配类似"WEGR - LEGAL"的模式
                    track.matches(".*\\bSPOT\\s+BLOCK\\b.*") || // 匹配"Spot Block"相关模式
                    track.matches(".*\\bBREAK\\b.*") || // 匹配广告插播
                    track.matches(".*\\bSTATION\\b.*") || // 匹配电台标识
                    track.matches(".*\\bBUMPER\\b.*")) { // 匹配过渡片段
                    // 如果是特殊标识模式，不进行分割
                    debugLog("parseTextFieldFormat - 检测到特殊标识模式，不进行分割");
                    artist = "Unknown Artist";
                } 
                // 检查track是否包含多个单词
                else if (track.split("\\s+").length > 2) {
                    // 尝试智能分割
                    String[] words = track.split("\\s+", 3);
                    if (words.length >= 3) {
                        artist = words[0] + " " + words[1];
                        track = words[2];
                        debugLog("parseTextFieldFormat - 检测到多词track，分割为艺术家: '" + artist + "', 曲目: '" + track + "'");
                    } else if (words.length == 2) {
                        artist = words[0];
                        track = words[1];
                        debugLog("parseTextFieldFormat - 检测到两词track，分割为艺术家: '" + artist + "', 曲目: '" + track + "'");
                    }
                } else {
                    // 设置默认艺术家
                    debugLog("parseTextFieldFormat - 艺术家为空但track不为空，设置为'Unknown Artist'");
                    artist = "Unknown Artist";
                }
            }
            
            debugLog("parseTextFieldFormat - 最终artist: '" + artist + "'");
            debugLog("parseTextFieldFormat - 最终track: '" + track + "'");
            
            return true;
        } catch (Exception e) {
            Log.e(TAG, "parseTextFieldFormat - 解析text字段格式时出错: " + e.getMessage(), e);
            return false;
        }
    }
    
    /**
     * 作为最后手段的智能分割
     */
    private void parseAsLastResort(String title) {
        // 首先尝试使用各种分隔符进行智能分割。
        // 只接受空格包裹的分隔符（「 - 」「 | 」等）：裸「-」「|」「/」会把
        // 「Anti-Hero」「AC/DC」这类连字/含符号的词拆出假艺术家，禁止使用。
        String[] separators = {" - ", " | ", " / ", ": "};
        
        for (String separator : separators) {
            if (title.contains(separator)) {
                String[] parts = title.split(separator, 2);
                if (parts.length >= 2) {
                    artist = parts[0].trim();
                    track = parts[1].trim();
                    
                    // 检查分割后的合理性
                    if (artist.length() > 0 && track.length() > 0 && 
                        artist.length() < 50 && track.length() < 100) {
                        if (BuildConfig.DEBUG) {
                            Log.d(TAG, "parseAsLastResort - 使用分隔符 '" + separator + "' 成功分割");
                        }
                        return;
                    }
                }
            }
        }
        
        // 尝试基于大写字母的分割（假设艺术家和歌曲名都以大写字母开头）
        if (title.matches(".*[A-Z].*[A-Z].*")) {
            String[] words = title.split("\\s+");
            // 只有当单词数量足够多时才尝试分割（至少5个单词）
            if (words.length >= 5) {
                // 尝试在中间位置分割
                int midPoint = words.length / 2;
                artist = String.join(" ", java.util.Arrays.copyOfRange(words, 0, midPoint));
                track = String.join(" ", java.util.Arrays.copyOfRange(words, midPoint, words.length));
                
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "parseAsLastResort - 基于大写字母分割成功");
                }
                return;
            }
        }
        
        // 尝试基于引号的分割（如"Artist" "Song"）
        if (title.matches(".*\".*\".*\".*\".*")) {
            String[] quotedParts = title.split("\"");
            if (quotedParts.length >= 5) {
                artist = quotedParts[1].trim();
                track = quotedParts[3].trim();
                
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "parseAsLastResort - 基于引号分割成功");
                }
                return;
            }
        }
        
        // 如果所有分割都失败，检查标题长度
        if (title.length() > 60) {
            // 对于长标题，尝试在中间位置分割
            int midPoint = title.length() / 2;
            // 尝试在最近的空格处分割
            int splitPoint = title.lastIndexOf(' ', midPoint);
            if (splitPoint > 0) {
                artist = title.substring(0, splitPoint).trim();
                track = title.substring(splitPoint + 1).trim();
                
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "parseAsLastResort - 长标题在中间位置分割成功");
                }
                return;
            }
        }
        
        // 如果所有分割都失败，整个标题作为艺术家名
        artist = title;
        track = "";
        
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "parseAsLastResort - 所有分割失败，整个标题作为艺术家名");
        }
    }
    
    /**
     * 清理解析结果
     */
    private void cleanParsingResults() {
        // 清理艺术家名
        if (artist != null) {
            artist = artist.trim();
            
            // 移除各种引号和特殊字符
            artist = removeQuotes(artist);
            
            // 移除括号内容和元数据标记
            artist = artist.replaceAll("\\s*\\[.*?\\]\\s*", " "); // 移除方括号内容
            artist = artist.replaceAll("\\s*\\((Live|Remix|Edit|Version|Cover|Acoustic|Demo|Instrumental|Explicit|Official|Audio|Extended|Radio|Single|Album|Original|Remastered|Unplugged|Live Session|Studio Version|Alternate Version|Clean|Dirty)\\)\\s*", " "); // 移除常见元数据标记
            artist = artist.replaceAll("\\s*\\(\\d{4}\\)\\s*", " "); // 移除年份
            
            // 移除多余的空白和特殊字符
            artist = artist.replaceAll("\\s+", " ");
            artist = artist.replaceAll("[\\p{Cntrl}]", ""); // 移除控制字符
            
            // 移除常见的无用前缀和后缀
            artist = artist.replaceAll("^(Artist:|artist:|Artist |artist |Performer:|performer:|Performer |performer )", "");
            artist = artist.replaceAll("\\s*[-:–—]\\s*(Live|Remix|Edit|Version|Cover)\\s*$", "");
            artist = artist.replaceAll("[\\s\\r\\n]*[-:–—=+~][\\s\\r\\n]*$", ""); // 移除末尾的分隔符

            // 注：不再对全大写艺术家做首字母大写改写——MGMT、HAIM 等本就是全大写
            // 正式名称，且忠实展示电台原始输出优先于格式美化

            // 处理feat.格式（多种变体）
            artist = handleFeatInArtist(artist);
        }
        
        // 清理歌曲名
        if (track != null) {
            track = track.trim();
            
            // 移除各种引号和特殊字符
            track = removeQuotes(track);
            
            // 移除括号内容和元数据标记
            track = track.replaceAll("\\s*\\[.*?\\]\\s*", " "); // 移除方括号内容
            track = track.replaceAll("\\s*\\((Live|Remix|Edit|Version|Cover|Acoustic|Demo|Instrumental|Explicit|Official|Audio|Extended|Radio|Single|Album|Original|Remastered|Unplugged|Live Session|Studio Version|Alternate Version|Clean|Dirty)\\)\\s*", " "); // 移除常见元数据标记
            track = track.replaceAll("\\s*\\(\\d{4}\\)\\s*", " "); // 移除年份
            
            // 移除多余的空白和特殊字符
            track = track.replaceAll("\\s+", " ");
            track = track.replaceAll("[\\p{Cntrl}]", ""); // 移除控制字符
            
            // 移除常见的无用前缀和后缀
            track = track.replaceAll("^(Title:|title:|Track:|track:|Song:|song:|Title |title |Track |track |Song |song |Music:|music:|Music |music )", "");
            track = track.replaceAll("\\s*[-:–—]\\s*(Live|Remix|Edit|Version|Cover|Official|Audio)\\s*$", "");
            track = track.replaceAll("[\\s\\r\\n]*[-:–—=+~][\\s\\r\\n]*$", ""); // 移除末尾的分隔符

            // 注：不再对全大写曲目做首字母大写改写，忠实展示电台原始输出
        }
        
        // 最终修剪
        if (artist != null) {
            artist = artist.trim();
        }
        if (track != null) {
            track = track.trim();
        }
        
        // 处理空值情况
        if (artist == null || artist.isEmpty()) {
            artist = "Unknown Artist";
        }
        
        if (track == null || track.isEmpty()) {
            track = "Unknown Track";
        }
        
        // 处理解析结果过于相似的情况（可能是分割错误）
        if (artist != null && track != null && !artist.isEmpty() && !track.isEmpty()) {
            // 检查艺术家和歌曲名是否过于相似
            double similarity = calculateSimilarity(artist, track);
            if (similarity > 0.8 || artist.equals(track)) {
                // 如果相似度超过80%或完全相同，可能是分割错误
                track = artist;
                artist = "Unknown Artist";
                
                Log.d(TAG, "cleanParsingResults - 检测到艺术家和歌曲名过于相似，调整为Unknown Artist");
            }
        }
        
        // 处理歌曲名包含完整艺术家信息的情况
        if (artist != null && track != null && !artist.isEmpty() && !track.isEmpty() && 
            track.startsWith(artist) && track.length() > artist.length() + 5) {
            // 如果歌曲名以艺术家名开头且长度明显更长，可能是分割错误
            String remaining = track.substring(artist.length()).trim();
            if (remaining.startsWith("-") || remaining.startsWith(":")) {
                remaining = remaining.substring(1).trim();
            }
            if (!remaining.isEmpty()) {
                track = remaining;
                Log.d(TAG, "cleanParsingResults - 检测到歌曲名包含完整艺术家信息，调整歌曲名为: " + track);
            }
        }
    }
    
    /**
     * 移除字符串中的各种引号
     */
    private String removeQuotes(String input) {
        if (input == null) return input;
        
        // 移除双引号、单引号、反引号等
        input = input.replaceAll("^[\"'`]+|[\"'`]+$", "");
        input = input.replaceAll("^[\"'`]+|[\"'`]+$", ""); // 再次执行以处理嵌套引号
        
        return input;
    }
    
    /**
     * 处理艺术家名中的feat.格式（多种变体）
     */
    private String handleFeatInArtist(String artist) {
        if (artist == null || artist.isEmpty()) return artist;

        // 只在独立单词且两侧有空格时分割（大小写不敏感）：
        // 裸子串匹配会把 "Witwith" 这类含 "with" 字样的艺术家名拆碎
        String[] featPatterns = {
            "\\s+feat\\.\\s+", "\\s+ft\\.\\s+", "\\s+featuring\\s+", "\\s+with\\s+"
        };

        for (String pattern : featPatterns) {
            String[] parts = artist.split("(?i)" + pattern, 2);
            if (parts.length > 1) {
                String mainArtist = parts[0].trim();
                String featArtists = parts[1].trim();

                // 将feat.信息添加到歌曲名中（feat 尾部为空时不追加）
                if (!featArtists.isEmpty() && track != null && !track.isEmpty()) {
                    track += " (feat. " + featArtists + ")";
                }

                debugLog("cleanParsingResults - 处理艺术家名包含feat类标记的情况");
                return mainArtist;
            }
        }

        return artist;
    }
    
    /**
     * 计算两个字符串的相似度（基于编辑距离）
     */
    private double calculateSimilarity(String s1, String s2) {
        if (s1 == null || s2 == null) return 0.0;
        if (s1.equals(s2)) return 1.0;
        
        int maxLength = Math.max(s1.length(), s2.length());
        if (maxLength == 0) return 1.0;
        
        // 使用简化的编辑距离计算
        int distance = levenshteinDistance(s1, s2);
        return 1.0 - ((double) distance / maxLength);
    }
    
    /**
     * 计算Levenshtein编辑距离
     */
    private int levenshteinDistance(String s1, String s2) {
        int[] costs = new int[s2.length() + 1];
        
        for (int i = 0; i <= s1.length(); i++) {
            int lastValue = i;
            for (int j = 0; j <= s2.length(); j++) {
                if (i == 0) {
                    costs[j] = j;
                } else if (j > 0) {
                    int newValue = costs[j - 1];
                    if (s1.charAt(i - 1) != s2.charAt(j - 1)) {
                        newValue = Math.min(Math.min(newValue, lastValue), costs[j]) + 1;
                    }
                    costs[j - 1] = lastValue;
                    lastValue = newValue;
                }
            }
            if (i > 0) {
                costs[s2.length()] = lastValue;
            }
        }
        
        return costs[s2.length()];
    }
    
    /**
     * 处理包含多个分隔符的情况
     */
    private boolean parseMultipleSeparators(String title) {
        // 尝试找到最合理的分割点
        String[] parts = title.split("\\s*-\\s*", 3);
        
        if (parts.length >= 3) {
            // 如果有三个部分，可能是"艺术家 - 专辑 - 歌曲"格式
            artist = parts[0].trim();
            track = parts[2].trim(); // 使用第三部分作为歌曲名
            
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parseMultipleSeparators - 使用三段式分割: " + artist + " - " + track);
            }
            return true;
        } else if (parts.length >= 2) {
            // 如果只有两个部分，使用标准分割
            artist = parts[0].trim();
            track = parts[1].trim();
            
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parseMultipleSeparators - 使用两段式分割: " + artist + " - " + track);
            }
            return true;
        }
        
        return false;
    }
    
    /**
     * 处理包含HTML实体或特殊字符的情况
     */
    private boolean parseWithHtmlEntities(String title) {
        // 解码HTML实体
        String decodedTitle = title
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&apos;", "'");
        
        // 尝试解析解码后的标题
        if (parseStandardFormats(decodedTitle)) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parseWithHtmlEntities - HTML实体解码后成功解析");
            }
            return true;
        }
        
        // 如果解码后仍然无法解析，使用解码后的标题作为歌曲名
        artist = "Unknown Artist";
        track = decodedTitle.trim();
        
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "parseWithHtmlEntities - HTML实体解码后使用整个标题作为歌曲名");
        }
        return true;
    }
    
    /**
     * 处理包含过多空白字符的情况
     */
    private boolean parseWithExcessiveWhitespace(String title) {
        // 标准化空白字符
        String normalizedTitle = title.replaceAll("\\s{3,}", " - ");
        
        // 尝试解析标准化后的标题
        if (parseStandardFormats(normalizedTitle)) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parseWithExcessiveWhitespace - 标准化空白字符后成功解析");
            }
            return true;
        }
        
        // 如果标准化后仍然无法解析，进一步处理
        normalizedTitle = normalizedTitle.replaceAll("\\s+", " ").trim();
        
        // 尝试再次解析
        if (parseStandardFormats(normalizedTitle)) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parseWithExcessiveWhitespace - 进一步标准化空白字符后成功解析");
            }
            return true;
        }
        
        // 如果仍然无法解析，使用标准化后的标题作为歌曲名
        artist = "Unknown Artist";
        track = normalizedTitle;
        
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "parseWithExcessiveWhitespace - 标准化空白字符后使用整个标题作为歌曲名");
        }
        return true;
    }
    
    /**
     * 处理包含URL或链接的情况
     */
    private boolean parseWithUrl(String title) {
        // 移除URL和链接
        String withoutUrl = title.replaceAll("https?://[^\\s]+", "");
        withoutUrl = withoutUrl.replaceAll("www\\.[^\\s]+", "");
        
        // 清理多余的空白字符
        withoutUrl = withoutUrl.replaceAll("\\s+", " ").trim();
        
        // 尝试解析移除URL后的标题
        if (parseStandardFormats(withoutUrl)) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parseWithUrl - 移除URL后成功解析");
            }
            return true;
        }
        
        // 如果移除URL后仍然无法解析，使用移除URL后的标题作为歌曲名
        artist = "Unknown Artist";
        track = withoutUrl;
        
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "parseWithUrl - 移除URL后使用整个标题作为歌曲名");
        }
        return true;
    }
    
    /**
     * 处理包含控制字符的情况
     */
    private boolean parseWithControlCharacters(String title) {
        // 移除控制字符
        String cleanTitle = title.replaceAll("[\\p{Cntrl}&&[^\r\n\t]]", "");
        
        // 尝试解析清理后的标题
        if (parseStandardFormats(cleanTitle)) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "parseWithControlCharacters - 移除控制字符后成功解析");
            }
            return true;
        }
        
        // 如果清理后仍然无法解析，使用清理后的标题作为歌曲名
        artist = "Unknown Artist";
        track = cleanTitle;
        
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "parseWithControlCharacters - 移除控制字符后使用整个标题作为歌曲名");
        }
        return true;
    }

    @Override
    public void writeToParcel(Parcel parcel, int i) {
        parcel.writeString(title);
        parcel.writeString(artist);
        parcel.writeString(track);
        parcel.writeMap(rawMetadata);
    }
}
