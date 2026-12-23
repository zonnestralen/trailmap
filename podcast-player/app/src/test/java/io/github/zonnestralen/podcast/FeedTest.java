package io.github.zonnestralen.podcast;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class FeedTest {
    private static Feed parse(String s) throws IOException {
        return Feed.parse(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)));
    }

    private static final String FEED = "<?xml version='1.0' encoding='UTF-8'?><rss xmlns:itunes='x' xmlns:content='y'><channel>"
            + "<title>Pivot &amp; friends</title><language>en-us</language><itunes:author>Vox</itunes:author><itunes:image href='http://a/show.jpg'/>"
            + "<image><url>http://a/old.jpg</url><title>Not the title</title></image>"
            + "<item><title>One</title><guid>g1</guid><pubDate>Fri, 18 Dec 2026 10:00:00 -0000</pubDate><itunes:duration>1:02:03</itunes:duration>"
            + "<itunes:image href='http://a/e.jpg'/><description><![CDATA[<p>Hello&nbsp;you</p><p>Bye</p>]]></description>"
            + "<enclosure url='http://a/1.mp3?x=1&amp;y=2' type='audio/mpeg' length='5'/></item>"
            + "<item><title>No audio</title></item>"
            + "<item><title>Two</title><itunes:duration>3723</itunes:duration><enclosure url='http://a/2.mp3'/></item>";

    @Test public void readsAFeed() throws Exception {
        Feed f = parse(FEED + "</channel></rss>");
        assertEquals("Pivot & friends", f.title);
        assertEquals("Vox", f.author);
        assertEquals("en-us", f.lang);
        assertEquals("http://a/show.jpg", f.image);
        assertEquals(2, f.items.size());
        Feed.Item i = f.items.get(0);
        assertEquals("http://a/1.mp3?x=1&y=2", i.url);
        assertEquals("http://a/e.jpg", i.image);
        assertEquals("Hello you\n\nBye", i.desc);
        assertEquals(3723000, i.durMs);
        assertEquals(1797588000000L, i.pub);
        assertEquals("http://a/2.mp3", f.items.get(1).guid);
        assertEquals(3723000, f.items.get(1).durMs);
    }

    @Test public void accents() throws Exception {
        Feed f = parse("<rss><channel><title>Het Uur</title><item><title>E&amp;eacute;n</title><description>Co&amp;ouml;rdinatie &amp;euro; 5 &amp;Uuml; &amp;nonsense;</description>"
                + "<enclosure url='http://a/1.mp3'/></item></channel></rss>");
        assertEquals("Eén", f.items.get(0).title);
        assertEquals("Coördinatie € 5 Ü &nonsense;", f.items.get(0).desc);
    }

    @Test public void words() {
        assertEquals(" the daily 2 ", Text.words("The Daily: #2!"));
        assertFalse(Text.words("The Daily").contains(Text.words("ai")));
    }

    @Test public void keepsEpisodesOfABrokenFeed() throws Exception {
        assertEquals(2, parse(FEED + "<item><title>Oops</item>").items.size());
    }

    @Test(expected = IOException.class) public void refusesAWebPage() throws Exception { parse("<html><body><p>Hi</body></html>"); }

    @Test public void dates() {
        long t = 1797588000000L;
        assertEquals(t, Feed.date("Fri, 18 Dec 2026 10:00:00 GMT"));
        assertEquals(t, Feed.date("18 Dec 2026 11:00:00 +0100"));
        assertEquals(t, Feed.date("2026-12-18T10:00:00Z"));
        assertEquals(0, Feed.date("soon"));
    }

    @Test public void findsTheFeedOfAPage() {
        assertEquals("/feed?a=1&b=2", Feed.linkIn("<head><link rel=\"alternate\" type=\"application/rss+xml\" href=\"/feed?a=1&amp;b=2\"></head>"));
        assertNull(Feed.linkIn("<html></html>"));
    }
}
