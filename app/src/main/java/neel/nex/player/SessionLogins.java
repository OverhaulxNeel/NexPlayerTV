package neel.nex.player;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 5.3: "Remember password" unticked at sign-in. The server and user
 *  are still saved (so the server stays in Network), but the password
 *  is kept only here, in memory, until the app process ends; after
 *  that the sign-in asks again. Keyed by the same host string Prefs
 *  uses. */
final class SessionLogins {
    private static final Set<String> SESSION_ONLY = new HashSet<>();
    private static final Map<String, String[]> LOGINS = new HashMap<>();

    private SessionLogins() {}

    /** The sign-in's checkbox: false = keep the password for this
     *  session only; true = save it as before (clears any session one). */
    static synchronized void setRemember(String rawHost, boolean remember) {
        String host = DataWipe.normalizeHost(rawHost);
        if (host.isEmpty()) return;
        if (remember) {
            SESSION_ONLY.remove(host);
            LOGINS.remove(host);
        } else {
            SESSION_ONLY.add(host);
        }
    }

    static synchronized boolean sessionOnly(String host) {
        return SESSION_ONLY.contains(DataWipe.normalizeHost(host));
    }

    static synchronized void put(String host, String user, String pass) {
        String h = DataWipe.normalizeHost(host);
        if (h.isEmpty() || user == null) return;
        LOGINS.put(h, new String[]{user, pass == null ? "" : pass});
    }

    /** The session password for this host and user, or null. */
    static synchronized String passFor(String host, String user) {
        if (user == null) return null;
        String[] l = LOGINS.get(DataWipe.normalizeHost(host));
        return l != null && l[0].equals(user) ? l[1] : null;
    }

    /** Forget a server: its session login goes too. */
    static synchronized void forget(String host) {
        String h = DataWipe.normalizeHost(host);
        SESSION_ONLY.remove(h);
        LOGINS.remove(h);
    }

    static synchronized void forgetMatching(DataWipe.KeyMatcher m) {
        if (m == null) return;
        SESSION_ONLY.removeIf(m::matches);
        LOGINS.keySet().removeIf(m::matches);
    }

    static synchronized void clearAll() {
        SESSION_ONLY.clear();
        LOGINS.clear();
    }
}
