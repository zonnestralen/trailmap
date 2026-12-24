package io.github.zonnestralen.vandaag;

import java.util.Map;

/** Reading the newest and the installed builds. "--live" asks GitHub itself. */
public class AppsTest {
    static void is(Object a, Object b) { if (!String.valueOf(a).equals(String.valueOf(b))) throw new AssertionError(a + " is not " + b); }

    public static void main(String[] args) throws Exception {
        Map<String, Integer> m = Apps.newest("003f0123 refs/tags/spits-9\n003f0123 refs/tags/spits-31\n003f refs/tags/spits-31^{}\n003f refs/tags/podcast-test-99\n003f refs/tags/podcast-57\n003f refs/tags/podcast\n003f refs/tags/build-83\n003f refs/heads/pulse-88\n003f refs/tags/other-4\n0000");
        is(m.get("spits"), 31); // not the text order, in which 9 comes last
        is(m.get("podcast"), 57); // a test build is not a release
        is(m.get("trailmap"), 83);
        is(m.get("pulse"), null);
        is(m.size(), 3);
        is(Apps.build("const BUILD = parseInt('83', 10) || 0;"), 83);
        is(Apps.build("<span id=\"ver\">Luchtig build 28</span>"), 28);
        is(Apps.build("cast-icoon.<br>Build 2</footer>"), 2);
        is(Apps.build("parseInt('__BUILD__', 10)"), 0);
        is(Apps.get("trailmap").url(83), "https://github.com/zonnestralen/trailmap/releases/download/build-83/TrailMap.apk");
        if (args.length > 0) {
            java.net.URLConnection h = new java.net.URL(Apps.REPO + ".git/info/refs?service=git-upload-pack").openConnection();
            Map<String, Integer> live = Apps.newest(new String(h.getInputStream().readAllBytes(), "UTF-8"));
            System.out.println("live: " + live);
            for (Apps.App a : Apps.ALL) if (!live.containsKey(a.id) && !a.id.equals("vandaag")) throw new AssertionError("no release of " + a.name);
        }
        System.out.println("Apps: ok");
    }
}
