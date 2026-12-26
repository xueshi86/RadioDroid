package net.programmierecke.radiodroid2.players;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class StationStreamResolverTest {

    @Test
    void stripSuffixRemovesBracketVariantSuffix() {
        assertEquals("怀集音乐之声", StationStreamResolver.stripSuffix("怀集音乐之声(AAC)"));
        assertEquals("BIG BIG MIX – 乐享音乐 标清",
                StationStreamResolver.stripSuffix("BIG BIG MIX – 乐享音乐 标清（HLS）"));
        assertEquals("普通电台", StationStreamResolver.stripSuffix("普通电台"));
        assertEquals("", StationStreamResolver.stripSuffix(null));
    }

    @Test
    void normalizeBaseNameIgnoresCaseAndRepeatedSpaces() {
        assertEquals(StationStreamResolver.normalizeBaseName("怀集音乐之声"),
                StationStreamResolver.normalizeBaseName("怀集音乐之声 (AAC)"));
        assertEquals("big big mix", StationStreamResolver.normalizeBaseName("BIG  BIG MIX （HLS）"));
    }

    @Test
    void extractUrlKbpsFindsBitrateMarker() {
        assertEquals(64, StationStreamResolver.extractUrlKbps(
                "https://lhttp.qingting.fm/live/4804/64k.mp3"));
        assertEquals(24, StationStreamResolver.extractUrlKbps(
                "https://ls-hw.qtfm.cn/live/4804/24k.m3u8?format=aac"));
        assertEquals(128, StationStreamResolver.extractUrlKbps(
                "https://example.com/stream/128k.mp3"));
        assertEquals(0, StationStreamResolver.extractUrlKbps("https://example.com/live/stream.mp3"));
        assertEquals(0, StationStreamResolver.extractUrlKbps(null));
    }

    @Test
    void sameUrlComparesTrimmedStrings() {
        assertTrue(StationStreamResolver.sameUrl("https://a/b", " https://a/b "));
        assertFalse(StationStreamResolver.sameUrl("http://a/b", "https://a/b"));
        assertFalse(StationStreamResolver.sameUrl(null, "https://a/b"));
    }
}
