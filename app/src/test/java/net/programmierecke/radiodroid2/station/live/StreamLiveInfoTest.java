package net.programmierecke.radiodroid2.station.live;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 ICY StreamTitle 的艺术家/曲目分割逻辑。
 * 重点回归：广播自动化系统的非音乐节目标识（如 iHeart 电台的「Spot Block - End」）
 * 不得被按「艺术家 - 曲目」误拆。
 */
@Tag("metadata")
class StreamLiveInfoTest {

    private StreamLiveInfo parse(String streamTitle) {
        Map<String, String> raw = new HashMap<>();
        raw.put("StreamTitle", streamTitle);
        return new StreamLiveInfo(raw);
    }

    @Test
    void spotBlockWithDash_notSplitIntoArtistAndTrack() {
        StreamLiveInfo info = parse("Spot Block - End");
        // 核心回归：不得把「Spot Block」当艺术家、「End」当曲目
        assertNotEquals("Spot Block", info.getArtist());
        assertEquals("Spot Block - End", info.getTrack());
    }

    @Test
    void spotBlockWithoutDash_keptAsWholeProgramName() {
        StreamLiveInfo info = parse("Spot Block End");
        assertNotEquals("Spot", info.getArtist());
        assertEquals("Spot Block End", info.getTrack());
    }

    @Test
    void commercialBreak_keptAsWholeProgramName() {
        StreamLiveInfo info = parse("Commercial Break");
        assertNotEquals("Commercial", info.getArtist());
        assertEquals("Commercial Break", info.getTrack());
    }

    @Test
    void normalSong_withDash_parsedCorrectly() {
        StreamLiveInfo info = parse("Justin Bieber - Sorry");
        assertEquals("Justin Bieber", info.getArtist());
        assertEquals("Sorry", info.getTrack());
    }

    @Test
    void songTitleContainingIdentifierWords_notMisdetected() {
        StreamLiveInfo info = parse("Queen - News of the World");
        assertEquals("Queen", info.getArtist());
        assertEquals("News of the World", info.getTrack());
    }

    @Test
    void bareTitle_withoutDash_keptAsWholeTrack() {
        StreamLiveInfo info = parse("Anti-Hero");
        // 无「 - 」分隔时整体作为曲目，不得按单词内的连字符拆出假艺术家
        assertNotEquals("Anti", info.getArtist());
        assertTrue(info.getTrack().toLowerCase().contains("anti-hero"));
    }

    @Test
    void allCapsArtist_preservedAsIs() {
        // 全大写艺术家不再被改写为首字母大写（MGMT 本就是全大写正式名称）
        StreamLiveInfo info = parse("MGMT - Kids");
        assertEquals("MGMT", info.getArtist());
        assertEquals("Kids", info.getTrack());
    }

    @Test
    void allCapsTrack_preservedAsIs() {
        StreamLiveInfo info = parse("DAFT PUNK - HARDER BETTER FASTER STRONGER");
        assertEquals("DAFT PUNK", info.getArtist());
        assertEquals("HARDER BETTER FASTER STRONGER", info.getTrack());
    }

    @Test
    void featMarker_splitWithSpaceBoundaries() {
        StreamLiveInfo info = parse("Justin Bieber Feat. Ludacris - All Night");
        assertEquals("Justin Bieber", info.getArtist());
        assertEquals("All Night (feat. Ludacris)", info.getTrack());
    }

    @Test
    void artistContainingWithSubstring_notSplit() {
        // "with" 只在两侧有空格的独立单词时分割，含 with 字样的连写名不得拆碎
        StreamLiveInfo info = parse("Witwith - Song");
        assertEquals("Witwith", info.getArtist());
        assertEquals("Song", info.getTrack());
    }

    @Test
    void iHeartFieldFormat_spotBlockArtistNotKeptAsArtist() {
        // iHeart 实际下发的字段串形如 title="End",artist="Spot Block",song_spot="T"...
        // 串首是 title= 而不是 Spot Block，整串检测不命中，必须在解析后再复核拆出的艺术家
        StreamLiveInfo info = parse("title=\"End\",artist=\"Spot Block\",song_spot=\"T\",MediaBaseId=\"0\"");
        assertNotEquals("Spot Block", info.getArtist());
        assertNotEquals("End", info.getTrack());
        assertTrue(info.getTrack().contains("Spot Block"));
    }

    @Test
    void quotedSpotBlock_stillDetectedAsProgramIdentifier() {
        // 带引号/前置空白的标记不得绕过锚定匹配（曾因串首噪声被继续按「 - 」拆分）
        StreamLiveInfo info = parse("\u00A0\"Spot Block - End\"");
        assertNotEquals("Spot Block", info.getArtist());
        assertTrue(info.getTrack().contains("Spot Block"));
    }
}
