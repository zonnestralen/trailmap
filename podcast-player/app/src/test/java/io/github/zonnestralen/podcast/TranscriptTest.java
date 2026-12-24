package io.github.zonnestralen.podcast;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class TranscriptTest {
    @Test public void webVtt() {
        String vtt = "WEBVTT\n\nNOTE made by hand\n\n00:00:01.000 --> 00:00:04.000\n<v Kara>Welcome to Pivot.</v>\n\n"
                + "00:00:05.500 --> 00:00:09.000\nToday: <b>Nvidia</b> and the chips.\n\n"
                + "00:00:30.000 --> 00:00:33.000\nSupport for the show comes from\n\n"
                + "01:02:03.250 --> 01:02:05.000\nBye.\n";
        List<Transcript.Seg> l = Transcript.parse(vtt, "text/vtt");
        assertEquals(3, l.size());
        assertEquals(1000, l.get(0).at);
        assertEquals("Kara: Welcome to Pivot. Today: Nvidia and the chips.", l.get(0).text);
        assertEquals(30000, l.get(1).at);
        assertEquals(3723250, l.get(2).at);
    }

    @Test public void srtWithCommas() {
        String srt = "1\n00:00:02,500 --> 00:00:04,000\nHello there\n\n2\n00:00:25,000 --> 00:00:27,000\nLater on\n";
        List<Transcript.Seg> l = Transcript.parse(srt, "application/x-subrip");
        assertEquals(2, l.size());
        assertEquals(2500, l.get(0).at);
        assertEquals("Hello there", l.get(0).text);
        assertEquals("Later on", l.get(1).text);
    }

    @Test public void json() {
        String js = "{\"version\":\"1.0.0\",\"segments\":[{\"speaker\":\"A\",\"startTime\":0.5,\"endTime\":2,\"body\":\"One\"},"
                + "{\"startTime\":3.25,\"body\":\"two\"},{\"startTime\":40,\"body\":\"three\"}]}";
        List<Transcript.Seg> l = Transcript.parse(js, "application/json");
        assertEquals(2, l.size());
        assertEquals(500, l.get(0).at);
        assertEquals("One two", l.get(0).text);
        assertEquals(40000, l.get(1).at);
    }

    @Test public void htmlHasNoTimes() {
        List<Transcript.Seg> l = Transcript.parse("<html><body><p>Hello &amp; welcome.</p><p>Second line.</p><script>x()</script></body></html>", "text/html");
        assertEquals(1, l.size());
        assertEquals(-1, l.get(0).at);
        assertEquals("Hello & welcome. Second line.", l.get(0).text);
    }

    @Test public void phoneWords() {
        List<Transcript.Seg> l = Transcript.words(Arrays.asList("1000 1300 hello", "1400 1800 world", "bad", "25000 25400 again"));
        assertEquals(2, l.size());
        assertEquals("hello world", l.get(0).text);
        assertEquals(25000, l.get(1).at);
    }

    @Test public void chapters() {
        List<Transcript.Seg> l = Transcript.chapters("{\"chapters\":[{\"startTime\":0,\"title\":\"Intro\"},{\"startTime\":61.5,\"title\":\"Hidden\",\"toc\":false},{\"startTime\":120,\"title\":\"AI news\"}]}");
        assertEquals(2, l.size());
        assertEquals(120000, l.get(1).at);
    }

    @Test public void matchQuery() {
        assertEquals("nvidia* s* chips*", Transcript.match("Nvidia's chips").replace("  ", " "));
        assertEquals("", Transcript.match(" ?! "));
    }
}
