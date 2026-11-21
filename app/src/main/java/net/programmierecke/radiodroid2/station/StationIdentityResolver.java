package net.programmierecke.radiodroid2.station;

import android.content.Context;

import net.programmierecke.radiodroid2.database.RadioStationRepository;

import java.util.HashSet;
import java.util.Set;

/**
 * 电台身份解析：把本地保存（收藏、历史、导入文件）的旧电台条目对应到当前数据库中的电台。
 *
 * <p>radio-browser 重建电台后 UUID 会变化，因此按「UUID（含别名） -> 名称 -> 流地址」依次回查：
 * 流地址匹配时再校验名称相似度，避免同一路流被其他电台复用时张冠李戴。</p>
 */
public final class StationIdentityResolver {
    private static final int SCORE_NAME_CONTAINS = 100;

    // 电台名中过于通用、不足以判断是否为同一电台的词，参与名称比对时忽略
    private static final Set<String> GENERIC_NAME_TOKENS = new HashSet<>(java.util.Arrays.asList(
            "radio", "fm", "am", "tv", "live", "online", "stream", "streaming", "music", "channel"));

    private StationIdentityResolver() {
    }

    /** 返回当前数据库中对应的电台；无法可靠匹配时返回 null。 */
    public static DataRadioStation resolve(Context context, RadioStationRepository repository, DataRadioStation station) {
        if (repository == null || station == null) {
            return null;
        }
        String uuid = StationUuidAliases.resolve(context, station.StationUuid);
        DataRadioStation details = hasText(uuid) ? repository.getStationByUuid(uuid) : null;
        if (details != null) {
            return details;
        }
        // 流地址是「实际播放的是哪一台」的最强证据：唯一命中直接采用；
        // 同一路流被多个电台复用时取名称最接近的候选，名称毫无关联则不采用
        if (hasText(station.StreamUrl)) {
            DataRadioStation bestCandidate = null;
            int bestScore = 0;
            int candidateCount = 0;
            for (DataRadioStation candidate : repository.getStationsByUrl(station.StreamUrl)) {
                candidateCount++;
                if (bestCandidate == null) {
                    bestCandidate = candidate;
                }
                int score = stationNameMatchScore(station.Name, candidate.Name);
                if (score > bestScore) {
                    bestScore = score;
                    bestCandidate = candidate;
                }
            }
            if (candidateCount == 1 || bestScore > 0) {
                return bestCandidate;
            }
        }
        if (hasText(station.Name)) {
            details = repository.getStationByName(station.Name);
        }
        return details;
    }

    /** 电台名是否可用于回查（非空）。 */
    static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /**
     * 计算两个电台名的相近程度：归一化后互相包含视为同一电台（返回 100），
     * 否则按相同词元数量计分（忽略 radio、fm、music 等通用词）。
     */
    private static int stationNameMatchScore(String nameA, String nameB) {
        String normalizedA = normalizeStationName(nameA);
        String normalizedB = normalizeStationName(nameB);
        if (normalizedA.isEmpty() || normalizedB.isEmpty()) {
            return 0;
        }
        if (normalizedA.contains(normalizedB) || normalizedB.contains(normalizedA)) {
            return SCORE_NAME_CONTAINS;
        }
        Set<String> tokensA = extractNameTokens(nameA);
        tokensA.retainAll(extractNameTokens(nameB));
        return tokensA.size();
    }

    private static Set<String> extractNameTokens(String name) {
        Set<String> tokens = new HashSet<>();
        if (name == null) {
            return tokens;
        }
        for (String token : name.toLowerCase().split("[^\\p{L}\\p{N}]+")) {
            if (token.length() >= 3 && !GENERIC_NAME_TOKENS.contains(token)) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static String normalizeStationName(String name) {
        if (name == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                builder.append(Character.toLowerCase(c));
            }
        }
        return builder.toString();
    }
}
