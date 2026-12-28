package neel.nex.player;

import java.util.Locale;

/** Pure network-input guards (phone 7.5.0 VAPT Group A port): host grammar,
 *  URI segment encoding, playlist/dot-segment rejection,
 *  native-dialog host mismatch and proven-logon detection.
 *  No Android, no I/O — unit-tested. Callers keep their
 *  existing behaviour for every input these accept. */
final class NetworkGuard {
    private NetworkGuard() {}

    // ---------------------------------------------------------- hosts

    /** A host the user may type / discovery may list: a private
     *  IPv4 literal, a bracketed-or-bare private IPv6 literal,
     *  or a plain hostname (letters/digits/dash/dot/underscore,
     *  no leading/trailing dot or dash per label). Anything
     *  carrying URI structure (@ / \ :port ? # % space control)
     *  is refused, so a typed host can never smuggle userinfo,
     *  a path or a port into a built smb:// URI. Grammar only:
     *  a deliberately typed public address stays the user's
     *  choice; discovery/cache paths gate to private LAN
     *  addresses separately (isPrivateLiteral). */
    static boolean validSmbHost(String host) {
        if (host == null) return false;
        String h = host.trim();
        if (h.isEmpty() || h.length() > 253) return false;
        if (!h.equals(host)) return false;
        for (int i = 0; i < h.length(); i++) {
            char c = h.charAt(i);
            if (c <= 0x20 || c == 0x7f) return false;
        }
        if (isIpv4Literal(h)) return validIpv4(h);
        if (h.indexOf(':') >= 0) return validIpv6(h);
        return validHostname(h);
    }

    static boolean isIpv4Literal(String h) {
        if (h == null) return false;
        String[] p = h.split("\\.", -1);
        if (p.length != 4) return false;
        for (String octet : p) {
            if (octet.isEmpty() || octet.length() > 3) return false;
            for (int i = 0; i < octet.length(); i++)
                if (!Character.isDigit(octet.charAt(i))) return false;
        }
        return true;
    }

    /** Dotted quad, no leading-zero octet (octal ambiguity). */
    static boolean validIpv4(String h) {
        if (!isIpv4Literal(h)) return false;
        for (String octet : h.split("\\.", -1)) {
            if (octet.length() > 1 && octet.charAt(0) == '0') return false;
            if (Integer.parseInt(octet) > 255) return false;
        }
        return true;
    }

    /** IPv6 literal, bare or [bracketed]: strict group grammar so
     *  an IPv4:port string can never masquerade as IPv6. An
     *  embedded dotted-quad is allowed only as the last group. */
    static boolean validIpv6(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]"))
            h = h.substring(1, h.length() - 1);
        int zone = h.indexOf('%');
        if (zone >= 0) h = h.substring(0, zone);
        if (h.indexOf(':') < 0 || h.contains(":::")) return false;
        int dc = h.indexOf("::");
        if (dc >= 0 && h.indexOf("::", dc + 2) >= 0) return false;
        String[] groups = h.split(":", -1);
        int count = 0;
        for (int i = 0; i < groups.length; i++) {
            String g = groups[i];
            if (g.isEmpty()) continue; // part of "::"
            if (g.indexOf('.') >= 0) {
                if (i != groups.length - 1 || !validIpv4(g)) return false;
                count += 2;
                continue;
            }
            if (g.length() > 4) return false;
            for (int j = 0; j < g.length(); j++) {
                char c = g.charAt(j);
                if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')))
                    return false;
            }
            count++;
        }
        // "::" compresses at least one group; without it exactly 8.
        return dc >= 0 ? count < 8 : count == 8;
    }

    /** Private/link-local IPv6 literal, bare or [bracketed],
     *  optional zone id stripped for the check. */
    static boolean isPrivateIpv6(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]"))
            h = h.substring(1, h.length() - 1);
        int zone = h.indexOf('%');
        if (zone >= 0) h = h.substring(0, zone);
        if (!validIpv6(h)) return false;
        String first = h.split(":", -1)[0];
        if (first.isEmpty()) return false; // "::" starts at 0
        int head = Integer.parseInt(first, 16);
        // fe80::/10 link-local, fc00::/7 unique-local.
        return (head & 0xffc0) == 0xfe80 || (head & 0xfe00) == 0xfc00;
    }

    /** A literal address (v4 or v6) inside the LAN ranges. */
    static boolean isPrivateLiteral(String host) {
        return DlnaClient.isPrivateV4(host) || isPrivateIpv6(host);
    }

    static boolean validHostname(String h) {
        if (h == null || h.isEmpty() || h.length() > 253) return false;
        if (h.startsWith(".") || h.endsWith(".")) return false;
        if (h.contains("..")) return false;
        for (String label : h.split("\\.", -1)) {
            if (label.isEmpty() || label.length() > 63) return false;
            if (label.startsWith("-") || label.endsWith("-")) return false;
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == '-' || c == '_';
                if (!ok) return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------- segments

    /** Percent-encode ONE URI path segment (share/folder/file
     *  name): every byte outside RFC 3986 unreserved + a small
     *  sub-delim set that is safe inside a segment. '/' '\'
     *  '?' '#' '@' ':' '%' space and controls always encode,
     *  so a server-supplied name can never become navigation,
     *  userinfo or a query. A name that is exactly "." or
     *  ".." encodes its dots (%2e) so it stays a literal name. */
    static String encodeSegment(String name) {
        if (name == null) return "";
        if (name.equals(".") || name.equals(".."))
            return name.replace(".", "%2e");
        try {
            byte[] bytes = name.getBytes("UTF-8");
            StringBuilder out = new StringBuilder(bytes.length);
            for (byte b : bytes) {
                int v = b & 0xff;
                boolean safe = (v >= 'A' && v <= 'Z') || (v >= 'a' && v <= 'z')
                        || (v >= '0' && v <= '9')
                        || v == '-' || v == '.' || v == '_' || v == '~'
                        || v == '!' || v == '$' || v == '&' || v == '\''
                        || v == '(' || v == ')' || v == '*' || v == '+'
                        || v == ',' || v == ';' || v == '=';
                if (safe) {
                    out.append((char) v);
                } else {
                    out.append('%');
                    out.append("0123456789ABCDEF".charAt((v >> 4) & 0xf));
                    out.append("0123456789ABCDEF".charAt(v & 0xf));
                }
            }
            return out.toString();
        } catch (Exception e) {
            return name;
        }
    }

    /** A share name safe to open: non-empty, no separators or
     *  URI structure, not a dot segment. Spaces and unicode
     *  stay allowed (real share names have them); the URI
     *  builder encodes them. */
    static boolean validShareName(String share) {
        if (share == null) return false;
        String s = share.trim();
        if (s.isEmpty() || s.length() > 255) return false;
        if (s.equals(".") || s.equals("..")) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7f || c == '/' || c == '\\'
                    || c == '?' || c == '#') return false;
        }
        return true;
    }

    /** True when any path segment of a URI (after %-decoding
     *  that segment) is "." or ".." or carries a backslash —
     *  navigation a listing must never hand back. Query and
     *  fragment are not path. */
    static boolean hasDotSegment(String uri) {
        if (uri == null) return true;
        String s = uri;
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        int h = s.indexOf('#');
        if (h >= 0) s = s.substring(0, h);
        int scheme = s.indexOf("://");
        if (scheme >= 0) {
            int slash = s.indexOf('/', scheme + 3);
            if (slash < 0) return false;
            s = s.substring(slash + 1);
        }
        for (String seg : s.split("/", -1)) {
            String d = decodeSegment(seg);
            if (d.equals(".") || d.equals("..")) return true;
            if (d.indexOf('\\') >= 0) return true;
            if (d.indexOf('\0') >= 0) return true;
        }
        return false;
    }

    /** %-decode one segment (UTF-8 bytes, '+' stays literal). */
    static String decodeSegment(String seg) {
        if (seg == null || seg.indexOf('%') < 0) return seg == null ? "" : seg;
        try {
            byte[] bytes = seg.getBytes("UTF-8");
            java.io.ByteArrayOutputStream out =
                    new java.io.ByteArrayOutputStream(bytes.length);
            for (int i = 0; i < bytes.length; i++) {
                int b = bytes[i] & 0xff;
                if (b == '%' && i + 2 < bytes.length) {
                    int hi = Character.digit((char) bytes[i + 1], 16);
                    int lo = Character.digit((char) bytes[i + 2], 16);
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi << 4) | lo);
                        i += 2;
                        continue;
                    }
                }
                out.write(b);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return seg;
        }
    }

    // ------------------------------------------------------- playlist

    private static final String[] PLAYLIST_EXT = {
            "m3u", "m3u8", "pls", "xspf", "asx", "wax", "wvx", "wmx",
            "ram", "smil", "mpd", "cue", "strm"};

    /** Playlist/manifest type by name or URI path extension
     *  (decoded, query/fragment ignored). A network playlist
     *  can name arbitrary other hosts/schemes, so DLNA/SMB
     *  listings and playback refuse these outright. */
    static boolean isPlaylistName(String nameOrUri) {
        String ext = extensionOf(nameOrUri);
        if (ext == null) return false;
        for (String p : PLAYLIST_EXT) if (p.equals(ext)) return true;
        return false;
    }

    static String extensionOf(String nameOrUri) {
        if (nameOrUri == null) return null;
        String s = nameOrUri;
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        int h = s.indexOf('#');
        if (h >= 0) s = s.substring(0, h);
        int slash = s.lastIndexOf('/');
        String last = slash >= 0 ? s.substring(slash + 1) : s;
        last = decodeSegment(last);
        int semi = last.indexOf(';');
        if (semi >= 0) last = last.substring(0, semi);
        int dot = last.lastIndexOf('.');
        if (dot <= 0 || dot == last.length() - 1) return null;
        String e = last.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (e.length() > 8) return null;
        for (int i = 0; i < e.length(); i++) {
            char c = e.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')))
                return null;
        }
        return e;
    }

    /** True when a name/URI carries an .apk extension anywhere
     *  a parser might honour it: final extension, %-encoded,
     *  or followed by ';' parameters / a NUL. */
    static boolean looksLikeApk(String nameOrUri) {
        if (nameOrUri == null) return false;
        String s = decodeSegment(nameOrUri).toLowerCase(Locale.ROOT);
        int i = s.indexOf(".apk");
        while (i >= 0) {
            int after = i + 4;
            if (after >= s.length()) return true;
            char c = s.charAt(after);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')))
                return true;
            i = s.indexOf(".apk", i + 1);
        }
        return false;
    }

    // --------------------------------------------------- dialog guard

    /** The native login dialog carries no server identity in
     *  its API (title/text/default-user only). When its text
     *  DOES name a host — an smb/http URI authority or an IPv4
     *  literal — and none of the named hosts is the pending
     *  browse host (or its alias), the dialog belongs to some
     *  other native operation and must not be answered with
     *  the pending login. No host named = no evidence either
     *  way; the caller's single-use/expiry rules decide. */
    static boolean dialogHostMismatch(String title, String text,
                                      String pendingHost, String aliasHost) {
        String all = (title == null ? "" : title) + "\n"
                + (text == null ? "" : text);
        java.util.Set<String> named = new java.util.HashSet<>();
        java.util.regex.Matcher uri = java.util.regex.Pattern
                .compile("(?i)[a-z][a-z0-9+.-]*://([^/\\s'\"<>]+)")
                .matcher(all);
        while (uri.find()) {
            String auth = uri.group(1);
            int at = auth.lastIndexOf('@');
            if (at >= 0) auth = auth.substring(at + 1);
            named.add(stripPort(auth));
        }
        java.util.regex.Matcher ip = java.util.regex.Pattern
                .compile("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b")
                .matcher(all);
        while (ip.find()) named.add(ip.group());
        if (named.isEmpty()) return false;
        for (String n : named) {
            if (sameHost(n, pendingHost) || sameHost(n, aliasHost))
                return false;
        }
        return true;
    }

    private static String stripPort(String authority) {
        if (authority == null) return "";
        String a = authority.trim();
        if (a.startsWith("[")) {
            int close = a.indexOf(']');
            return close >= 0 ? a.substring(1, close) : a;
        }
        int colon = a.indexOf(':');
        return colon >= 0 ? a.substring(0, colon) : a;
    }

    private static boolean sameHost(String a, String b) {
        return a != null && b != null && !b.isEmpty()
                && a.trim().equalsIgnoreCase(b.trim());
    }

    /** Pending-login window: answered only while the browse
     *  that armed it is still the current generation and the
     *  short expiry has not passed. */
    static boolean pendingLoginUsable(long armedAtMs, long nowMs,
                                      long ttlMs, long armedGeneration,
                                      long currentGeneration,
                                      boolean alreadyAnswered) {
        if (alreadyAnswered) return false;
        if (armedGeneration != currentGeneration) return false;
        if (armedAtMs <= 0 || nowMs < armedAtMs) return false;
        return nowMs - armedAtMs <= ttlMs;
    }

    // --------------------------------------------------------- misc

    /** Proven logon failure in an exception chain's text —
     *  the only failure a WORKGROUP-domain retry may follow.
     *  A transport/negotiation error proves nothing about the
     *  domain and must not re-send the credential. */
    static boolean isProvenLogonFailure(String chainText) {
        if (chainText == null) return false;
        String s = chainText.toUpperCase(Locale.ROOT);
        return s.contains("STATUS_LOGON_FAILURE")
                || s.contains("0XC000006D")
                || s.contains("STATUS_WRONG_PASSWORD")
                || s.contains("0XC000006A")
                || s.contains("STATUS_NO_SUCH_USER")
                || s.contains("0XC0000064")
                || s.contains("STATUS_ACCOUNT_RESTRICTION")
                || s.contains("0XC000006E");
    }

    /** Display/option-safe cap: controls become spaces, length
     *  bounded. For titles/ids echoed into logs, errors and
     *  media options. */
    static String capDisplay(String s, int max) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(Math.min(s.length(), max));
        for (int i = 0; i < s.length() && out.length() < max; i++) {
            char c = s.charAt(i);
            out.append(c >= 0x20 && c != 0x7f ? c : ' ');
        }
        return out.toString().trim();
    }

    /** One-line option value (no CR/LF/control injection). */
    static boolean optionValueSafe(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7f) return false;
        }
        return true;
    }
}
