package dev.layali.tv;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.zip.GZIPInputStream;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

/**
 * Streaming XMLTV parser. Pure Java (SAX, works on Android and the JDK).
 * Only programmes for wanted channel ids inside [fromMs, toMs) are kept, and the
 * total kept is capped, so a profile-sized guide for 100k+ channels stays bounded.
 */
public final class XmltvParser {

    private XmltvParser() {}

    public static Map<String, List<EpgProgramme>> parse(InputStream raw, Set<String> wanted,
                                                        long fromMs, long toMs, int maxTotal) throws Exception {
        return parse(raw, wanted, fromMs, toMs, maxTotal, 0L);
    }

    /** deadlineMs > 0 aborts a huge guide parse, keeping programmes found so far. */
    public static Map<String, List<EpgProgramme>> parse(InputStream raw, Set<String> wanted,
                                                        long fromMs, long toMs, int maxTotal,
                                                        long deadlineMs) throws Exception {
        Handler h = new Handler(wanted, fromMs, toMs, maxTotal, deadlineMs);
        SAXParserFactory f = SAXParserFactory.newInstance();
        f.setNamespaceAware(false);
        // v1.93: guide URL is panel-supplied; forbid DTD/XXE.
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        try { f.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        try { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false); } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        f.setXIncludeAware(false);
        SAXParser p = f.newSAXParser();
        try {
            p.parse(new InputSource(maybeGunzip(raw)), h);
        } catch (SAXException e) {
            if (!"epg cap".equals(e.getMessage())
                    && !"epg deadline".equals(e.getMessage())) throw e;
        }
        for (List<EpgProgramme> l : h.out.values()) {
            Collections.sort(l, new Comparator<EpgProgramme>() {
                @Override public int compare(EpgProgramme a, EpgProgramme b) {
                    return Long.compare(a.startMs, b.startMs);
                }
            });
        }
        return h.out;
    }

    public static Map<String, List<EpgProgramme>> parse(File file, Set<String> wanted,
                                                        long fromMs, long toMs, int maxTotal) throws Exception {
        return parse(file, wanted, fromMs, toMs, maxTotal, 0L);
    }

    public static Map<String, List<EpgProgramme>> parse(File file, Set<String> wanted,
                                                        long fromMs, long toMs, int maxTotal,
                                                        long deadlineMs) throws Exception {
        try (InputStream in = new FileInputStream(file)) {
            return parse(in, wanted, fromMs, toMs, maxTotal, deadlineMs);
        }
    }

    private static InputStream maybeGunzip(InputStream in) throws IOException {
        PushbackInputStream pb = new PushbackInputStream(in, 2);
        int b1 = pb.read(), b2 = pb.read();
        if (b2 >= 0) pb.unread(b2);
        if (b1 >= 0) pb.unread(b1);
        if (b1 == 0x1f && b2 == 0x8b) return new GZIPInputStream(pb);
        return pb;
    }

    /** XMLTV timestamps: "yyyyMMddHHmmss +0530", seconds/timezone optional. */
    public static long parseTime(String s) {
        if (s == null) return -1;
        String t = s.trim().replace(' ', 'T');
        // Split local part and offset: ...T150000+0530 / ...T150000Z / ...T150000
        String offset = null;
        int plus = t.lastIndexOf('+');
        int minus = t.indexOf('-', 10); // offset sign after the local date-time part
        int z = t.indexOf('Z');
        String local = t;
        if (z >= 0) {
            offset = "GMT";
            local = t.substring(0, z);
        } else if (plus > 10) {
            offset = "GMT" + t.substring(plus);
            local = t.substring(0, plus);
        } else if (minus > 10) {
            offset = "GMT" + t.substring(minus);
            local = t.substring(0, minus);
        }
        String[] fmts = {"yyyyMMddHHmmss", "yyyyMMddHHmm"};
        for (String fmt : fmts) {
            try {
                SimpleDateFormat df = new SimpleDateFormat(fmt, Locale.US);
                df.setLenient(false);
                if (offset != null) {
                    try { df.setTimeZone(TimeZone.getTimeZone(offset)); } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
                }
                Date d = df.parse(local);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {
                // try the next shape
            }
        }
        return -1;
    }

    private static final class Handler extends DefaultHandler {
        final Set<String> wanted;
        final long fromMs, toMs;
        final int maxTotal;
        final long deadlineAt;
        final Map<String, List<EpgProgramme>> out = new HashMap<>();
        int total;

        String curChannel;
        long curStart, curEnd;
        String curTitle = "", curDesc = "", curCategory = "";
        String field;
        final StringBuilder text = new StringBuilder();

        Handler(Set<String> wanted, long fromMs, long toMs, int maxTotal, long deadlineMs) {
            this.wanted = wanted;
            this.fromMs = fromMs;
            this.toMs = toMs;
            this.maxTotal = maxTotal;
            this.deadlineAt = deadlineMs > 0 ? System.currentTimeMillis() + deadlineMs : 0L;
        }

        @Override public void startElement(String uri, String local, String qName, Attributes a)
                throws SAXException {
            String tag = qName.toLowerCase(Locale.ROOT);
            if (tag.equals("programme")) {
                if (deadlineAt > 0 && (total & 1023) == 0
                        && System.currentTimeMillis() > deadlineAt) {
                    throw new SAXException("epg deadline");
                }
                curChannel = a.getValue("channel");
                curStart = parseTime(a.getValue("start"));
                curEnd = parseTime(a.getValue("stop"));
                curTitle = curDesc = curCategory = "";
                field = null;
            } else if (curChannel != null && (tag.equals("title") || tag.equals("desc") || tag.equals("category"))) {
                field = tag;
                text.setLength(0);
            }
        }

        @Override public void characters(char[] ch, int start, int length) {
            if (field != null) text.append(ch, start, length);
        }

        @Override public void endElement(String uri, String local, String qName) throws SAXException {
            String tag = qName.toLowerCase(Locale.ROOT);
            if (tag.equals(field)) {
                String v = text.toString().trim();
                if (tag.equals("title")) curTitle = v;
                else if (tag.equals("desc")) curDesc = v;
                else curCategory = v;
                field = null;
            } else if (tag.equals("programme") && curChannel != null) {
                if (wanted == null || wanted.contains(curChannel)) {
                    if (curStart >= 0 && curEnd > curStart && curEnd > fromMs && curStart < toMs) {
                        if (total >= maxTotal) throw new SAXException("epg cap");
                        List<EpgProgramme> l = out.get(curChannel);
                        if (l == null) { l = new ArrayList<>(); out.put(curChannel, l); }
                        l.add(new EpgProgramme(curChannel, curStart, curEnd, curTitle, curDesc, curCategory));
                        total++;
                    }
                }
                curChannel = null;
            }
        }
    }
}
