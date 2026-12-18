package com.ajayrajesh.musify.audio.source;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Minimal Subsonic / OpenSubsonic client (Navidrome, Gonic, Airsonic, ...) that finds a GENUINE
 * FLAC copy of a track on a self-hosted server and builds a raw (non-transcoded) stream URL.
 *
 * Honesty rules baked in:
 *  - Only tracks whose server-reported suffix / content type is FLAC are ever returned.
 *  - Bit depth / sample rate are reported only if the server supplies them (OpenSubsonic
 *    `bitDepth` / `samplingRate`); otherwise they are 0 = "unknown", never guessed.
 *  - The stream URL uses format=raw, so the server must not transcode.
 *
 * Authentication uses the standard salted-token scheme (t = md5(password + salt)). Only the
 * salt and token are kept, never the password. Network calls are blocking: call off the main thread.
 */
public final class SubsonicFlacClient {
    private static final String API_VERSION = "1.16.1";
    private static final String CLIENT_NAME = "Musify";
    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 6000;
    private static final int MAX_BODY_BYTES = 2 * 1024 * 1024;

    /** Connection settings. Holds a salt+token, not the password. */
    public static final class Config {
        public final String baseUrl;
        public final String username;
        public final String salt;
        public final String token;

        public Config(String baseUrl, String username, String salt, String token) {
            this.baseUrl = normalizeBaseUrl(baseUrl);
            this.username = username == null ? "" : username.trim();
            this.salt = salt == null ? "" : salt;
            this.token = token == null ? "" : token;
        }

        public boolean isComplete() {
            return !baseUrl.isEmpty() && !username.isEmpty() && !salt.isEmpty() && !token.isEmpty();
        }
    }

    /** A genuine-FLAC candidate reported by the server. 0 / "" = not reported. */
    public static final class Match {
        public final String id;
        public final String title;
        public final String artist;
        public final String suffix;
        public final String contentType;
        public final int bitDepth;
        public final int samplingRateHz;
        public final int bitRateKbps;
        public final int channelCount;
        public final long sizeBytes;
        public final int durationSec;
        public final String streamUrl;

        Match(String id, String title, String artist, String suffix, String contentType, int bitDepth,
              int samplingRateHz, int bitRateKbps, int channelCount, long sizeBytes, int durationSec, String streamUrl) {
            this.id = id; this.title = title; this.artist = artist; this.suffix = suffix;
            this.contentType = contentType; this.bitDepth = bitDepth; this.samplingRateHz = samplingRateHz;
            this.bitRateKbps = bitRateKbps; this.channelCount = channelCount; this.sizeBytes = sizeBytes;
            this.durationSec = durationSec; this.streamUrl = streamUrl;
        }

        /** True only when the server itself says this file is 24-bit at 44.1 kHz. */
        public boolean serverReportsFlac24At44k() {
            return bitDepth == 24 && samplingRateHz == 44100;
        }

        /** Truthful label built only from what the server reported. */
        public String describeFormat() {
            StringBuilder sb = new StringBuilder("FLAC");
            if (bitDepth > 0) sb.append(" \u2022 ").append(bitDepth).append("-bit");
            if (samplingRateHz > 0) {
                sb.append(" / ");
                double khz = samplingRateHz / 1000.0;
                sb.append(khz == Math.floor(khz) ? String.valueOf((int) khz) : String.format(Locale.US, "%.1f", khz)).append(" kHz");
            }
            if (bitDepth <= 0 && samplingRateHz <= 0) sb.append(" (bit depth / rate not reported by server)");
            return sb.toString();
        }
    }

    private final Config config;

    public SubsonicFlacClient(Config config) {
        if (config == null || !config.isComplete()) throw new IllegalArgumentException("incomplete config");
        this.config = config;
    }

    // ------------------------------------------------------------ config helpers

    public static Config configFromPassword(String baseUrl, String username, String password) {
        byte[] saltBytes = new byte[8];
        new SecureRandom().nextBytes(saltBytes);
        String salt = hex(saltBytes);
        return new Config(baseUrl, username, salt, md5Hex(password + salt));
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String u = raw.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (u.endsWith("/rest")) u = u.substring(0, u.length() - 5);
        if (!u.isEmpty() && !u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        return u;
    }

    // ------------------------------------------------------------ API

    /** @return null if the server accepted the credentials, otherwise a short error description. */
    public String ping() {
        try {
            Document d = getXml(endpoint("ping.view", ""));
            return statusError(d);
        } catch (Exception e) {
            return "Server unreachable: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /**
     * Finds the best genuine-FLAC match for a track, or null. Never throws for network/parse
     * problems: a failure simply means "no genuine FLAC available right now".
     */
    public Match findFlac(String title, String artist, int durationSec) {
        try {
            String q = (cleanArtist(artist) + " " + cleanTitle(title)).trim();
            if (q.isEmpty()) return null;
            Document d = getXml(endpoint("search3.view",
                    "&query=" + enc(q) + "&songCount=20&artistCount=0&albumCount=0"));
            if (statusError(d) != null) return null;
            NodeList songs = d.getElementsByTagName("song");
            List<Scored> found = new ArrayList<>();
            String nt = norm(cleanTitle(title));
            String na = norm(cleanArtist(artist));
            for (int i = 0; i < songs.getLength(); i++) {
                Element s = (Element) songs.item(i);
                if (!isFlac(s.getAttribute("suffix"), s.getAttribute("contentType"))) continue;
                String st = norm(cleanTitle(s.getAttribute("title")));
                String sa = norm(cleanArtist(s.getAttribute("artist")));
                if (nt.isEmpty() || st.isEmpty()) continue;
                boolean titleOk = st.equals(nt) || (Math.min(st.length(), nt.length()) >= 5 && (st.contains(nt) || nt.contains(st)));
                if (!titleOk) continue;
                boolean artistOk = na.isEmpty() || sa.isEmpty() || sa.contains(na) || na.contains(sa);
                if (!artistOk) continue;
                int dur = intAttr(s, "duration");
                if (durationSec > 0 && dur > 0 && Math.abs(dur - durationSec) > 4) continue;
                int score = (st.equals(nt) ? 4 : 1) + (sa.equals(na) ? 2 : 0)
                        + (durationSec > 0 && dur > 0 ? 2 - Math.min(2, Math.abs(dur - durationSec) / 2) : 0);
                found.add(new Scored(score, s));
            }
            if (found.isEmpty()) return null;
            Scored best = found.get(0);
            for (Scored sc : found) if (sc.score > best.score) best = sc;
            return toMatch(best.el);
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------ internals

    private static final class Scored {
        final int score; final Element el;
        Scored(int score, Element el) { this.score = score; this.el = el; }
    }

    private Match toMatch(Element s) {
        String id = s.getAttribute("id");
        if (id.isEmpty()) return null;
        return new Match(id, s.getAttribute("title"), s.getAttribute("artist"),
                s.getAttribute("suffix"), s.getAttribute("contentType"),
                intAttr(s, "bitDepth"), intAttr(s, "samplingRate"), intAttr(s, "bitRate"),
                intAttr(s, "channelCount"), longAttr(s, "size"), intAttr(s, "duration"),
                endpoint("stream.view", "&id=" + enc(id) + "&format=raw"));
    }

    static boolean isFlac(String suffix, String contentType) {
        String sfx = suffix == null ? "" : suffix.trim().toLowerCase(Locale.ROOT);
        String ct = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        return sfx.equals("flac") || ct.equals("audio/flac") || ct.equals("audio/x-flac");
    }

    private String endpoint(String method, String extraQuery) {
        return config.baseUrl + "/rest/" + method + "?u=" + enc(config.username)
                + "&t=" + enc(config.token) + "&s=" + enc(config.salt)
                + "&v=" + API_VERSION + "&c=" + CLIENT_NAME + extraQuery;
    }

    private static String statusError(Document d) {
        Element root = d.getDocumentElement();
        if (root == null || !"subsonic-response".equals(root.getTagName())) return "Not a Subsonic server response";
        if ("ok".equals(root.getAttribute("status"))) return null;
        NodeList errs = root.getElementsByTagName("error");
        if (errs.getLength() > 0) {
            Element e = (Element) errs.item(0);
            String msg = e.getAttribute("message");
            return msg.isEmpty() ? "Server error " + e.getAttribute("code") : msg;
        }
        return "Server returned an error";
    }

    private Document getXml(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        c.setRequestProperty("Accept", "text/xml, application/xml");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > MAX_BODY_BYTES) throw new IOException("Response too large");
                }
            }
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            // Hardening is best-effort: the JVM's Xerces supports this feature, Android's parser may throw
            // for unknown features (and does not resolve external entities anyway).
            try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Exception ignored) { }
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            return b.parse(new InputSource(new StringReader(new String(bo.toByteArray(), StandardCharsets.UTF_8))));
        } finally {
            c.disconnect();
        }
    }

    private static int intAttr(Element e, String name) {
        try { return Integer.parseInt(e.getAttribute(name).trim()); } catch (Exception ex) { return 0; }
    }

    private static long longAttr(Element e, String name) {
        try { return Long.parseLong(e.getAttribute(name).trim()); } catch (Exception ex) { return 0L; }
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    static String cleanArtist(String a) {
        if (a == null) return "";
        String r = a.replaceAll("(?i)\\s*-\\s*topic\\s*$", "").replaceAll("(?i)vevo$", "");
        return r.trim();
    }

    static String cleanTitle(String t) {
        if (t == null) return "";
        String r = t.replaceAll("(?i)[\\(\\[]\\s*(official|lyric|lyrics|audio|video|music video|hd|hq|4k|visualizer)[^\\)\\]]*[\\)\\]]", " ");
        return r.replaceAll("\\s+", " ").trim();
    }

    static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static String md5Hex(String s) {
        try {
            return hex(MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
