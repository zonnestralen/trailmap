package io.github.zonnestralen.podcast;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.SAXParserFactory;

/** Podcast RSS parser. Plain Java, so it is unit-tested without a phone. */
final class Feed {
    static final int MAX_ITEMS = 1000;

    static final class Item {
        String guid = "", title = "", url = "", image = "", desc = "", chapters = "";
        /** The podcast's own transcript (Podcasting 2.0), the best kind offered: its address and type. */
        String transcript = "", transcriptType = "";
        long pub, durMs;
    }

    String title = "", author = "", image = "", desc = "", lang = "";
    final List<Item> items = new ArrayList<>();

    private static final class Done extends SAXException { }

    /** The podcast's own title and description from the start of its feed (it may be cut off). Null when there is none. */
    static Feed about(byte[] head) {
        Feed f = new Feed();
        try {
            SAXParserFactory.newInstance().newSAXParser().parse(new InputSource(new java.io.ByteArrayInputStream(head)), f.new Handler());
        } catch (Exception e) {
            // cut off, or enough items: what came before is enough
        }
        return f.desc.isEmpty() ? null : f;
    }

    static Feed parse(InputStream in) throws IOException {
        Feed f = new Feed();
        try {
            SAXParserFactory.newInstance().newSAXParser().parse(new InputSource(in), f.new Handler());
        } catch (Done d) {
            // enough items
        } catch (SAXException | javax.xml.parsers.ParserConfigurationException e) {
            if (f.items.isEmpty()) throw new IOException("This is not a readable podcast feed");
            // a feed that breaks halfway still gives the newest episodes
        }
        if (f.title.isEmpty() && f.items.isEmpty()) throw new IOException("No podcast found in this feed");
        return f;
    }

    private final class Handler extends DefaultHandler {
        private final StringBuilder text = new StringBuilder();
        private final List<String> path = new ArrayList<>();
        private Item item;

        @Override public InputSource resolveEntity(String p, String s) {
            return new InputSource(new StringReader("")); // never load external entities
        }

        private String name(String local, String q) {
            return (q == null || q.isEmpty() ? local : q).toLowerCase(Locale.ROOT);
        }

        @Override public void startElement(String uri, String local, String q, Attributes a) {
            String n = name(local, q);
            path.add(n);
            text.setLength(0);
            if (n.equals("item")) {
                item = new Item();
            } else if (n.equals("enclosure") && item != null) {
                String type = val(a, "type"), url = val(a, "url");
                if (item.url.isEmpty() && !url.isEmpty() && !type.startsWith("image") && !type.startsWith("video")) item.url = url;
            } else if (n.equals("podcast:chapters") && item != null) {
                item.chapters = val(a, "url");
            } else if (n.equals("podcast:transcript") && item != null) {
                String u = val(a, "url"), ty = val(a, "type");
                if (!u.isEmpty() && rank(ty) > rank(item.transcriptType)) { item.transcript = u; item.transcriptType = ty.isEmpty() ? "text/plain" : ty; }
            } else if (n.equals("itunes:image")) {
                String href = val(a, "href");
                if (item != null) item.image = href;
                else if (!href.isEmpty()) image = href;
            }
        }

        /** Timed kinds first: they let a search jump to the moment. */
        private int rank(String type) {
            if (type == null || type.isEmpty()) return 0;
            String t = type.toLowerCase(Locale.ROOT);
            return t.contains("json") ? 5 : t.contains("vtt") ? 4 : t.contains("srt") || t.contains("subrip") ? 3 : t.contains("html") ? 2 : 1;
        }

        private String val(Attributes a, String k) {
            String v = a.getValue(k);
            return v == null ? "" : v.trim();
        }

        @Override public void characters(char[] c, int s, int l) {
            if (text.length() < 20000) text.append(c, s, l);
        }

        @Override public void endElement(String uri, String local, String q) throws SAXException {
            String n = name(local, q);
            path.remove(path.size() - 1);
            String parent = path.isEmpty() ? "" : path.get(path.size() - 1);
            String t = text.toString().trim();
            text.setLength(0);
            if (item != null) {
                if (n.equals("item")) {
                    if (!item.url.isEmpty()) {
                        if (item.guid.isEmpty()) item.guid = item.url;
                        if (item.title.isEmpty()) item.title = "Untitled episode";
                        items.add(item);
                    }
                    item = null;
                    if (items.size() >= MAX_ITEMS) throw new Done();
                } else if (parent.equals("item")) {
                    switch (n) {
                        case "title": item.title = plain(t).replace('\n', ' '); break;
                        case "guid": item.guid = t; break;
                        case "pubdate": item.pub = date(t); break;
                        case "itunes:duration": item.durMs = duration(t); break;
                        case "content:encoded": item.desc = cut(plain(t)); break;
                        case "description":
                        case "itunes:summary": if (item.desc.isEmpty()) item.desc = cut(plain(t)); break;
                        default:
                    }
                }
            } else if (parent.equals("channel")) {
                if (n.equals("title")) title = plain(t).replace('\n', ' ');
                else if (n.equals("language")) lang = plain(t);
                else if (n.equals("itunes:author")) author = plain(t);
                else if (n.equals("description") || n.equals("itunes:summary") && desc.isEmpty()) desc = cut(plain(t));
            } else if (parent.equals("image") && n.equals("url") && image.isEmpty()) {
                image = t;
            }
        }
    }

    private static String cut(String s) { return s.length() > 4000 ? s.substring(0, 4000) + "…" : s; }

    /** "1:02:03", "62:03" or "3723" to milliseconds; 0 when unknown. */
    static long duration(String s) {
        try {
            long sec = 0;
            for (String p : s.trim().split(":")) sec = sec * 60 + (long) Double.parseDouble(p.trim());
            return Math.max(0, sec * 1000);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static long date(String s) {
        String t = s.trim().replaceFirst("^[A-Za-z]+,\\s*", "");
        for (String p : new String[]{"d MMM yyyy HH:mm:ss Z", "d MMM yyyy HH:mm:ss z", "d MMM yyyy HH:mm Z",
                "d MMM yyyy HH:mm z", "yyyy-MM-dd'T'HH:mm:ssXXX"}) {
            Date d = new SimpleDateFormat(p, Locale.US).parse(t, new ParsePosition(0));
            if (d != null) return d.getTime();
        }
        return 0;
    }

    private static final Pattern ENTITY = Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);");

    /** HTML to readable plain text. */
    static String plain(String h) {
        String s = h;
        if (s.indexOf('<') >= 0) {
            s = s.replaceAll("\\s*\\n\\s*", " ")
                    .replaceAll("(?i)<br\\s*/?>|</li>|</h\\d>", "\n").replaceAll("(?i)</p>", "\n\n")
                    .replaceAll("(?i)<li[^>]*>", "• ").replaceAll("</?[a-zA-Z!][^>]*>", "");
        }
        if (s.indexOf('&') >= 0) {
            Matcher m = ENTITY.matcher(s);
            StringBuffer b = new StringBuffer();
            while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement(entity(m.group(1), m.group())));
            s = m.appendTail(b).toString();
        }
        return s.replace('\u00a0', ' ').replaceAll("[ \\t]+", " ").replaceAll(" ?\\n ?", "\n")
                .replaceAll("\\n{3,}", "\n\n").trim();
    }

    private static String entity(String e, String raw) {
        try {
            if (e.startsWith("#x")) return new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
            if (e.startsWith("#")) return new String(Character.toChars(Integer.parseInt(e.substring(1))));
        } catch (IllegalArgumentException x) {
            return raw;
        }
        switch (e) {
            case "amp": return "&";
            case "lt": return "<";
            case "gt": return ">";
            case "quot": return "\"";
            case "apos": case "rsquo": case "lsquo": return "'";
            case "ldquo": case "rdquo": return "\"";
            case "nbsp": return " ";
            case "ndash": return "–";
            case "mdash": return "—";
            case "hellip": return "…";
            case "bull": case "middot": return "•";
            case "euro": return "€";
            case "pound": return "£";
            case "deg": return "°";
            case "copy": return "©";
            case "reg": return "®";
            case "trade": return "™";
            case "laquo": return "«";
            case "raquo": return "»";
            case "sbquo": return "‚";
            case "bdquo": return "„";
            case "szlig": return "ß";
            case "aelig": return "æ";
            case "oslash": return "ø";
            default:
        }
        // letters with an accent: &eacute; &euml; &Uuml;
        Matcher m = ACCENT.matcher(e);
        if (!m.matches()) return raw;
        String mark = m.group(2);
        char c = mark.equals("acute") ? '\u0301' : mark.equals("grave") ? '\u0300' : mark.equals("circ") ? '\u0302' : mark.equals("uml") ? '\u0308'
                : mark.equals("tilde") ? '\u0303' : mark.equals("cedil") ? '\u0327' : '\u030A';
        return java.text.Normalizer.normalize(m.group(1) + c, java.text.Normalizer.Form.NFC);
    }

    private static final Pattern ACCENT = Pattern.compile("([a-zA-Z])(acute|grave|circ|uml|tilde|cedil|ring)");

    private static final Pattern LINK = Pattern.compile("(?i)<link\\b[^>]*application/rss\\+xml[^>]*>");
    private static final Pattern HREF = Pattern.compile("(?i)href\\s*=\\s*[\"']([^\"']+)");

    /** The RSS address a web page points to, or null. */
    static String linkIn(String html) {
        Matcher m = LINK.matcher(html);
        if (!m.find()) return null;
        Matcher h = HREF.matcher(m.group());
        return h.find() ? h.group(1).replace("&amp;", "&") : null;
    }
}
