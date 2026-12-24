package io.github.zonnestralen.vandaag;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** All apps of Chris that Vandaag shows and updates. No Android classes, so test/AppsTest.java runs it on its own. */
final class Apps {
    private Apps() { }

    static final String REPO = "https://github.com/zonnestralen/trailmap";

    static final class App {
        final String id, pkg, name, tag, file;
        /** Has a tile (see tile/README.md). */
        final boolean tile;

        App(String id, String pkg, String name, String tag, String file, boolean tile) {
            this.id = id; this.pkg = "io.github.zonnestralen." + pkg; this.name = name; this.tag = tag; this.file = file; this.tile = tile;
        }

        String url(int build) { return REPO + "/releases/download/" + tag + "-" + build + "/" + file; }
    }

    /** patch_manifest.py reads the packages from these lines. Vandaag itself comes last: updating it closes the app. */
    static final App[] ALL = {
        new App("spits", "spits", "SpitsTracker", "spits", "Spits.apk", true),
        new App("luchtig", "luchtig", "Luchtig", "luchtig", "Luchtig.apk", true),
        new App("charge", "charge", "Charge Planner", "charge", "ChargePlanner.apk", true),
        new App("klimaat", "klimaat", "Klimaat", "klimaat", "Klimaat.apk", true),
        new App("dansrooster", "dansrooster", "Dansrooster", "dansrooster", "Dansrooster.apk", true),
        new App("pulse", "pulse", "Pulse", "pulse", "Pulse.apk", false),
        new App("trailmap", "trailmap", "TrailMap", "build", "TrailMap.apk", false),
        new App("weerjaren", "weerjaren", "Weerjaren", "weerjaren", "Weerjaren.apk", false),
        new App("nieuws", "evidesnieuws", "Evides Nieuws", "nieuws", "EvidesNieuws.apk", false),
        new App("vista", "vista", "NYT Player", "vista", "Vista.apk", false),
        new App("podcast", "podcast", "ChrisCast", "podcast", "PodcastPlayer.apk", false),
        new App("kvw", "keuringsdienst", "Keuringsdienst", "kvw", "Keuringsdienst.apk", false),
        new App("vandaag", "vandaag", "Vandaag", "vandaag", "Vandaag.apk", false),
    };

    static App get(String id) {
        for (App a : ALL) if (a.id.equals(id)) return a;
        return null;
    }

    private static final Pattern TAG = Pattern.compile("refs/tags/([a-z-]+)-(\\d{1,9})(?=\\s|$)");

    /** The newest build per app, from the list of tags that git itself reads: one small request, without GitHub's hourly limit. */
    static Map<String, Integer> newest(String refs) {
        Map<String, Integer> top = new HashMap<>(), out = new HashMap<>();
        Matcher m = TAG.matcher(refs);
        while (m.find()) top.merge(m.group(1), Integer.parseInt(m.group(2)), Math::max);
        for (App a : ALL) if (top.containsKey(a.tag)) out.put(a.id, top.get(a.tag));
        return out;
    }

    private static final Pattern BUILD = Pattern.compile("parseInt\\('(\\d+)'|\\b[Bb]uild (\\d+)</");

    /** Most apps have version 1 for Android, whatever build they are; the real number is in their web page. 0 = not found. */
    static int build(String page) {
        Matcher m = BUILD.matcher(page);
        return m.find() ? Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2)) : 0;
    }
}
