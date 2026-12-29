package neel.nex.player;

import android.app.Activity;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.appcompat.app.AlertDialog;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import jcifs.smb.SmbException;
import jcifs.smb.SmbFile;

/**
 * 4.1: Rename (⋮ menu, design §4.11) for local and SMB files/folders,
 * plus the small URI helpers Rename and Move share.
 *
 * Rename runs on a background thread; the result comes back on the UI
 * thread. On success the caller moves everything remembered about the
 * item (KeyMigrator) from the old URI to the new one. Nothing is ever
 * overwritten: an existing name is refused before the rename — except
 * a case-only rename on a case-insensitive filesystem, which goes
 * through a temporary name in two steps.
 *
 * Every path calls the listener exactly once (success, failure, or
 * needs-sign-in), so the rename dialog can never be left with its OK
 * button disabled and no explanation. SMB logins are tried in order:
 * the login this screen is using, the saved login for the host, then
 * guest/anonymous (a guest-writable share renames without any saved
 * login). A logon failure falls through to the next candidate; when
 * no authenticated candidate worked, the listener is asked to offer
 * sign-in and resume the same rename with the login just typed.
 */
final class FileOps {
    private FileOps() {}

    interface RenameListener {
        void onRenamed(String newUri);
        void onFailed(String reason);
        void onNeedsSignIn();
    }

    interface SignInListener {
        /** user is "" for Guest. */
        void onSignIn(String user, String pass);
        void onCancelled();
    }

    /** Characters no file name may contain on Android or an SMB share. */
    private static final String FORBIDDEN = "/\\:*?\"<>|";

    /** Null when the name is fine, else the reason it is not.
     *  The typed name is never silently altered: leading spaces are
     *  kept (both filesystems allow them), and a trailing space is
     *  kept locally — only SMB/Windows-style servers strip/reject a
     *  trailing dot or space, so only there is it refused, honestly,
     *  instead of being trimmed behind the user's back. */
    static String validateName(String name) {
        return validateName(name, true);
    }

    static String validateName(String name, boolean isSmb) {
        if (name == null || name.trim().isEmpty()) return "Type a name.";
        if (name.equals(".") || name.equals("..")) return "That name isn’t allowed.";
        if (SecUtil.hasBidiControls(name)) {
            return "A name can’t contain direction-control characters.";
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 32 || FORBIDDEN.indexOf(c) >= 0) {
                return "A name can’t contain " + (c < 32 ? "control characters" : "“" + c + "”") + ".";
            }
        }
        if (isSmb && (name.endsWith(".") || name.endsWith(" "))) {
            return "A name on a network share can’t end with a dot or a space.";
        }
        // Filesystems cap a name at 255 BYTES (UTF-8), not
        // characters — a 200-char CJK name is 600 bytes and would
        // fail opaquely at the server.
        if (name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 255)
            return "That name is too long.";
        if (isSmb && isReservedName(name))
            return "That name isn\u2019t allowed on a network share.";
        return null;
    }

    /** SMB/Windows reserved device names: creating "CON" or
     *  "aux.txt" on a share fails (or aliases a device on some
     *  servers). Pure; unit-tested. */
    static boolean isReservedName(String name) {
        if (name == null) return false;
        String stem = name.trim();
        int dot = stem.indexOf('.');
        if (dot >= 0) stem = stem.substring(0, dot);
        stem = stem.toUpperCase(java.util.Locale.US);
        switch (stem) {
            case "CON": case "PRN": case "AUX": case "NUL":
                return true;
            default:
                return stem.matches("COM[1-9]|LPT[1-9]");
        }
    }

    /** True when a URI carries a "." or ".." path segment, raw or
     *  percent-encoded, or an encoded separator (%2f/%5c) inside a
     *  segment. Delete/copy containment refuses these outright
     *  (D1): normalizeForCompare RESOLVES dot segments, so a
     *  crafted "smb://h/share/%2e%2e/other" would normalize outside
     *  the share while a raw prefix check saw it as inside. Local
     *  paths only get the raw-segment check: "%2e%2e" is a legal
     *  local filename and must stay deletable. */
    static boolean hasDotSegment(String uri) {
        if (uri == null) return false;
        boolean smb = uri.startsWith("smb://");
        String u = smb ? SmbClient.stripCredentials(uri) : uri;
        for (String seg : u.split("/", -1)) {
            if (seg.equals(".") || seg.equals("..")) return true;
            if (!smb) continue;
            String low = seg.toLowerCase(java.util.Locale.US);
            if (low.contains("%2f") || low.contains("%5c")) return true;
            String dec = low.replace("%2e", ".");
            if (dec.equals(".") || dec.equals("..")) return true;
        }
        return false;
    }

    /** Symlink test that also sees DANGLING links (File.exists()
     *  follows them). Mirrors SecUtil.isSymlink; kept here so the
     *  file-ops group needs no credential-file edit. */
    static boolean isSymlink(File f) {
        if (f == null) return false;
        try {
            return android.system.OsConstants.S_ISLNK(
                    android.system.Os.lstat(f.getPath()).st_mode);
        } catch (Exception e) {
            try {
                File parent = f.getParentFile();
                if (parent == null) return false;
                return !new File(parent.getCanonicalFile(), f.getName())
                        .getPath().equals(f.getCanonicalPath());
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    /** The item's own name split into the editable part and the fixed
     *  extension (".mkv"). Folders and names without a dot have no
     *  extension; a leading dot (".hidden") is part of the name. */
    static String[] splitExtension(MediaItem item) {
        String n = item.name;
        int dot = n.lastIndexOf('.');
        if (item.isDirectory || dot <= 0 || n.length() - dot > 6) return new String[]{n, ""};
        return new String[]{n.substring(0, dot), n.substring(dot)};
    }

    /** Parent folder URI of an item (trailing slash for SMB). */
    static String parentOf(MediaItem item) {
        if (item.isSmb) {
            String u = KeyMigrator.norm(item.uri);
            int i = u.lastIndexOf('/');
            return i > 0 ? u.substring(0, i + 1) : u + "/";
        }
        File p = new File(item.uri).getParentFile();
        return p == null ? "/" : p.getAbsolutePath();
    }

    /**
     * URI of a child named `name` inside folder `parent`, in the same
     * form the listings use: a plain path locally; for SMB the
     * libVLC-browse form, so history keys line up with the next
     * listing exactly.
     *
     * Encoding decision (R9): libVLC lists SMB items with the URI it
     * composed natively (VlcSmb.browse takes m.getUri() verbatim).
     * VLC's URI encoder percent-encodes everything outside the
     * RFC 3986 pchar set — unreserved (A-Za-z0-9-._~) plus sub-delims
     * (!$&'()*+,;=) plus ':' and '@' stay literal; space, brackets,
     * '#', '?', '%', '"', '<', '>', '\\', '^', '`', '{', '|', '}' and
     * every non-ASCII byte are %XX (uppercase hex, UTF-8). So
     * "Movie (2024) [1080p].mkv" lists as
     * "Movie%20(2024)%20%5B1080p%5D.mkv" — parentheses literal,
     * brackets and spaces encoded. The old encoder also encoded the
     * sub-delims, so a renamed/moved file's migrated key never
     * matched its next listing and resume/track picks were lost.
     * This matches the pchar set exactly; it still wants one
     * on-device check with a bracketed name (not device-verified).
     */
    static String childUri(String parent, String name, boolean isSmb, boolean isDir) {
        if (!isSmb) return new File(parent, name).getAbsolutePath();
        String base = parent.endsWith("/") ? parent : parent + "/";
        return base + encodeSegment(name) + (isDir ? "/" : "");
    }

    /** childUri for a relative path ("Season 1/Ep 2.mkv"): every
     *  segment encoded the same way, separators kept. */
    static String childRelUri(String parent, String rel, boolean isSmb, boolean isDir) {
        if (!isSmb) return new File(parent, rel).getAbsolutePath();
        String base = parent.endsWith("/") ? parent : parent + "/";
        StringBuilder b = new StringBuilder(base);
        String[] segs = rel.split("/", -1);
        for (int i = 0; i < segs.length; i++) {
            if (i > 0) b.append('/');
            b.append(encodeSegment(segs[i]));
        }
        if (isDir) b.append('/');
        return b.toString();
    }

    static String encodeSegment(String s) {
        // A "." / ".." segment must never reach a server or disk
        // as navigation: encode its dots so it is a literal name
        // (copy paths additionally refuse such names outright).
        if (".".equals(s)) return "%2E";
        if ("..".equals(s)) return "%2E%2E";
        StringBuilder b = new StringBuilder();
        for (byte by : s.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            int c = by & 0xFF;
            boolean safe = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '.' || c == '_' || c == '~'
                    || c == '!' || c == '$' || c == '&' || c == '\'' || c == '(' || c == ')'
                    || c == '*' || c == '+' || c == ',' || c == ';' || c == '='
                    || c == ':' || c == '@';
            if (safe) b.append((char) c);
            else b.append('%').append(String.format(java.util.Locale.US, "%02X", c));
        }
        return b.toString();
    }

    /**
     * Canonical form for COMPARISONS only (never stored): credentials
     * stripped, SMB path percent-decoded, separators unified,
     * duplicate slashes collapsed, "." / ".." segments resolved,
     * trailing slash dropped, and SMB URIs case-folded (SMB/Windows
     * servers are case-insensitive, so "smb://NAS/TV" and
     * "smb://nas/tv" are the same folder). Local paths keep their
     * case (ext4/f2fs are case-sensitive) but get the same separator
     * and dot-segment treatment. This is what move-into-itself and
     * same-folder checks must compare — raw string equality let
     * "TV/../TV", "%54V" or a case variant slip past.
     */
    static String normalizeForCompare(String uri) {
        if (uri == null) return "";
        boolean smb = uri.startsWith("smb://");
        String u = smb ? SmbClient.decodeSmbPath(SmbClient.stripCredentials(uri)) : uri;
        u = u.replace('\\', '/');
        String prefix = "";
        if (smb) {
            prefix = "smb://";
            u = u.substring(prefix.length());
        } else if (u.startsWith("/")) {
            prefix = "/";
            u = u.substring(1);
        }
        List<String> segs = new ArrayList<>();
        for (String seg : u.split("/", -1)) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (seg.equals("..")) {
                // Never pop the SMB host segment.
                if (segs.size() > (smb ? 1 : 0)) segs.remove(segs.size() - 1);
                continue;
            }
            segs.add(seg);
        }
        StringBuilder joined = new StringBuilder(prefix);
        for (int i = 0; i < segs.size(); i++) {
            if (i > 0) joined.append('/');
            joined.append(segs.get(i));
        }
        return smb ? joined.toString().toLowerCase(java.util.Locale.US) : joined.toString();
    }

    /** True when dest is strictly inside folder, segment-aware
     *  (normalized: decoded, dot-segments resolved, SMB case-fold).
     *  "smb://h/share2/x" is NOT inside "smb://h/share". */
    static boolean isStrictlyInside(String destUri, String folderUri) {
        // D1: dot segments (raw or encoded) are refused, never
        // resolved into a different folder than the one shown.
        if (hasDotSegment(destUri) || hasDotSegment(folderUri)) return false;
        String d = normalizeForCompare(destUri);
        String f = normalizeForCompare(folderUri);
        return !f.isEmpty() && d.startsWith(f + "/");
    }

    /** True when dest is src itself or inside src (both normalized). */
    static boolean isSameOrInside(String destUri, String srcUri) {
        String d = normalizeForCompare(destUri), s = normalizeForCompare(srcUri);
        return d.equals(s) || d.startsWith(s + "/");
    }

    static boolean samePlace(String a, String b) {
        return normalizeForCompare(a).equals(normalizeForCompare(b));
    }

    /** SMB login for a URI: the one this screen is using, else the one
     *  saved for the host. Null when there is none. */
    static String[] credsFor(Activity a, String uri, String user, String pass) {
        if (user != null && !user.isEmpty()) return new String[]{user, pass == null ? "" : pass};
        try {
            String[] saved = new Prefs(a).autoCredsFor(SmbClient.hostOf(uri));
            if (saved != null) return saved;
        } catch (Exception ignored) {}
        return null;
    }

    /** Ordered login candidates for an SMB rename: this screen's
     *  login, the saved login (when different), then guest. */
    private static List<String[]> credCandidates(Activity a, MediaItem item,
                                                 String user, String pass) {
        List<String[]> out = new ArrayList<>();
        if (user != null && !user.isEmpty()) out.add(new String[]{user, pass == null ? "" : pass});
        try {
            String[] saved = new Prefs(a).autoCredsFor(SmbClient.hostOf(item.uri));
            if (saved != null && (out.isEmpty() || !saved[0].equals(out.get(0)[0])
                    || !saved[1].equals(out.get(0)[1]))) {
                out.add(saved);
            }
        } catch (Exception ignored) {}
        out.add(new String[]{"", ""}); // guest/anonymous, last
        return out;
    }

    static void rename(Activity a, MediaItem item, String newName,
                       SmbClient smb, String user, String pass,
                       RenameListener l) {
        rename(a, item, newName, smb, user, pass, true, l);
    }

    /**
     * allowSignInAsk=false on the resumed attempt after sign-in, so a
     * still-wrong login reports honestly instead of looping dialogs.
     */
    static void rename(final Activity a, final MediaItem item, final String newName,
                       final SmbClient smb, final String user, final String pass,
                       final boolean allowSignInAsk, final RenameListener l) {
        final String newUri = childUri(parentOf(item), newName, item.isSmb, item.isDirectory);
        if (!item.isSmb && FileDeleter.storagePermissionMissing(a)) {
            FileDeleter.askStoragePermission(a);
            // Always call back: the dialog re-enables its OK button
            // and shows why, instead of dead-ending disabled.
            l.onFailed(a.getString(R.string.rename_no_permission));
            return;
        }
        final List<String[]> candidates = item.isSmb
                ? credCandidates(a, item, user, pass) : null;
        new Thread(new Runnable() {
            @Override public void run() {
                Outcome out = item.isSmb
                        ? renameSmb(a, item, newName, newUri, smb, candidates)
                        : renameLocal(a, item, newName, newUri);
                final Outcome fOut = out;
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (fOut.kind == Outcome.OK) {
                            // State moves even if the screen is gone.
                            KeyMigrator.move(a, item.uri, newUri, item.isDirectory);
                            if (a.isFinishing() || a.isDestroyed()) return;
                            l.onRenamed(newUri);
                        } else if (fOut.kind == Outcome.NEEDS_SIGN_IN && allowSignInAsk) {
                            if (a.isFinishing() || a.isDestroyed()) return;
                            l.onNeedsSignIn();
                        } else {
                            if (a.isFinishing() || a.isDestroyed()) return;
                            l.onFailed(fOut.message != null ? fOut.message
                                    : a.getString(R.string.rename_signin_rejected));
                        }
                    }
                });
            }
        }, "nex-rename").start();
    }

    private static final class Outcome {
        static final int OK = 0, FAILED = 1, NEEDS_SIGN_IN = 2;
        final int kind;
        final String message;
        private Outcome(int k, String m) { kind = k; message = m; }
        static Outcome ok() { return new Outcome(OK, null); }
        static Outcome failed(String m) { return new Outcome(FAILED, m); }
        static Outcome signIn() { return new Outcome(NEEDS_SIGN_IN, null); }
    }

    private static Outcome renameLocal(Activity a, MediaItem item, String newName, String newUri) {
        try {
            File src = new File(item.uri), dst = new File(newUri);
            if (!src.exists()) return Outcome.failed(a.getString(R.string.rename_gone));
            boolean caseOnly = newName.equalsIgnoreCase(item.name) && !newName.equals(item.name);
            if (dst.exists() && !caseOnly) {
                return Outcome.failed(a.getString(R.string.rename_exists, newName));
            }
            if (caseOnly && dst.exists()) {
                // Case-insensitive filesystem (FAT USB/SD): the
                // destination "exists" because it IS the source.
                // Two steps via a temporary name in the same folder.
                File tmp = tempSibling(src);
                if (tmp == null || !src.renameTo(tmp)) {
                    return Outcome.failed(a.getString(R.string.rename_not_allowed_local));
                }
                // C3: on a case-SENSITIVE filesystem dst.exists()
                // meant a DISTINCT file. Proof: after moving src
                // aside, dst must be gone; if it is still there it
                // is another file — roll back and refuse.
                if (dst.exists() || isSymlink(dst)) {
                    tmp.renameTo(src);
                    return Outcome.failed(a.getString(R.string.rename_exists, newName));
                }
                if (!tmp.renameTo(dst)) {
                    tmp.renameTo(src); // roll back, best effort
                    return Outcome.failed(a.getString(R.string.rename_not_allowed_local));
                }
                return Outcome.ok();
            }
            // No-overwrite race: renameTo() on POSIX silently
            // REPLACES a destination created after the exists()
            // check above. For a plain file on API 26+, claim the
            // destination name atomically with a hard link first
            // (fails if the name was taken), then drop the old
            // name. Filesystems without hard links (FAT USB) and
            // folders fall back to renameTo after a last-moment
            // recheck that also sees dangling symlinks.
            if (!item.isDirectory && !isSymlink(src)
                    && android.os.Build.VERSION.SDK_INT >= 26) {
                try {
                    java.nio.file.Files.createLink(dst.toPath(), src.toPath());
                    if (!src.delete()) {
                        dst.delete(); // roll back the new name
                        return Outcome.failed(
                                a.getString(R.string.rename_not_allowed_local));
                    }
                    return Outcome.ok();
                } catch (java.nio.file.FileAlreadyExistsException e) {
                    return Outcome.failed(
                            a.getString(R.string.rename_exists, newName));
                } catch (Exception ignored) {
                    // No hard-link support here; fall through.
                }
            }
            if (isSymlink(dst) || dst.exists()) {
                return Outcome.failed(a.getString(R.string.rename_exists, newName));
            }
            if (!src.renameTo(dst)) {
                return Outcome.failed(a.getString(R.string.rename_not_allowed_local));
            }
            return Outcome.ok();
        } catch (Exception e) {
            NexLog.survived("rename", e);
            return Outcome.failed(a.getString(R.string.rename_failed,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private static File tempSibling(File src) {
        File parent = src.getParentFile();
        if (parent == null) return null;
        for (int i = 0; i < 20; i++) {
            File t = new File(parent, ".nex-rename-" + System.nanoTime() + "-" + i);
            if (!t.exists()) return t;
        }
        return null;
    }

    private static Outcome renameSmb(Activity a, MediaItem item, String newName, String newUri,
                                     SmbClient smb, List<String[]> candidates) {
        boolean triedAuthenticated = false;
        Outcome last = null;
        for (String[] creds : candidates) {
            boolean guest = creds[0].isEmpty();
            if (!guest) triedAuthenticated = true;
            try {
                SmbFile src = smb.openFile(item.uri, creds[0], creds[1]);
                SmbFile dst = smb.openFile(newUri, creds[0], creds[1]);
                if (!src.exists()) {
                    // A wrong login can make the source invisible;
                    // only the last candidate may call it gone.
                    last = Outcome.failed(a.getString(R.string.rename_gone));
                    continue;
                }
                boolean caseOnly = newName.equalsIgnoreCase(item.name)
                        && !newName.equals(item.name);
                if (dst.exists() && !caseOnly) {
                    return Outcome.failed(a.getString(R.string.rename_exists, newName));
                }
                if (caseOnly && dst.exists()) {
                    String tmpUri = childUri(parentOf(item),
                            ".nex-rename-" + System.nanoTime(), true, item.isDirectory);
                    SmbFile tmp = smb.openFile(tmpUri, creds[0], creds[1]);
                    src.renameTo(tmp);
                    // C3: distinct-file proof as local — dst still
                    // existing after src moved aside = another file.
                    if (dst.exists()) {
                        try { tmp.renameTo(src); } catch (Exception ignored) {}
                        return Outcome.failed(a.getString(R.string.rename_exists, newName));
                    }
                    try {
                        tmp.renameTo(dst);
                    } catch (Exception e) {
                        try { tmp.renameTo(src); } catch (Exception ignored) {}
                        throw e;
                    }
                } else {
                    src.renameTo(dst);
                }
                return Outcome.ok();
            } catch (Exception e) {
                NexLog.survived("rename", e);
                String m = e.getMessage() == null ? "" : e.getMessage();
                int status = e instanceof SmbException ? ((SmbException) e).getNtStatus() : 0;
                if (status == 0xC000006D || m.contains("LOGON_FAILURE")) {
                    // Wrong-but-present login: fall through to the
                    // saved login, then guest, then offer sign-in.
                    last = Outcome.signIn();
                    continue;
                }
                if (status == 0xC0000022 || m.contains("ACCESS_DENIED")
                        || m.contains("Access is denied")) {
                    // Guest denied may just mean "sign in"; an
                    // authenticated denial may mean this login lacks
                    // rights while the saved one has them — try the
                    // next candidate before giving up.
                    last = guest && !triedAuthenticated ? Outcome.signIn()
                            : Outcome.failed(a.getString(R.string.rename_not_allowed_server));
                    continue;
                }
                if (m.contains("SHARING_VIOLATION")) {
                    return Outcome.failed(a.getString(R.string.rename_in_use));
                }
                return Outcome.failed(a.getString(R.string.rename_failed,
                        m.isEmpty() ? e.getClass().getSimpleName() : m));
            }
        }
        return last != null ? last : Outcome.signIn();
    }

    /**
     * Own sign-in dialog for flows BrowserActivity's sign-in cannot
     * resume (rename, Details): collects the login, saves it like the
     * browser does, and hands it back so the SAME operation resumes.
     * Guest is offered too. Cancelling is reported, never a dead end.
     */
    static void showSignIn(final Activity a, final String host, final SignInListener l) {
        if (a.isFinishing() || a.isDestroyed()) { l.onCancelled(); return; }
        LinearLayout layout = new LinearLayout(a);
        layout.setOrientation(LinearLayout.VERTICAL);
        DialogInputs.padDialog(layout);
        final EditText etUser = new EditText(a);
        DialogInputs.style(etUser);
        etUser.setHint(R.string.signin_username);
        etUser.setSingleLine(true);
        final EditText etPass = new EditText(a);
        DialogInputs.style(etPass);
        DialogInputs.topMargin(etPass, 12);
        etPass.setHint(R.string.signin_password);
        etPass.setSingleLine(true);
        etPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setSaveEnabled(false);
        layout.addView(etUser);
        layout.addView(etPass);
        final boolean[] answered = {false};
        AlertDialog dlg = new AlertDialog.Builder(a)
                .setTitle(a.getString(R.string.signin_title, host))
                .setMessage(R.string.signin_message)
                .setView(layout)
                .setPositiveButton(R.string.signin_connect, (d, w) -> {
                    answered[0] = true;
                    String u = etUser.getText().toString().trim();
                    String p = etPass.getText().toString(); // never trim a password
                    // User answered: clear any forget marker. No
                    // pre-verification save — a listing proves and
                    // saves a login, this dialog only resumes the op.
                    DataWipe.clearForgotten(host);
                    // Typed sign-in: arm record-on-proof (the
                    // next proven listing records; expiry keeps
                    // a stale arm from trusting a later network).
                    if (!u.isEmpty()) SecUtil.armIdentityRecordExplicit(host);
                    l.onSignIn(u, p);
                })
                .setNeutralButton(R.string.signin_guest, (d, w) -> {
                    answered[0] = true;
                    DataWipe.clearForgotten(host);
                    l.onSignIn("", "");
                })
                .setNegativeButton(android.R.string.cancel, (d, w) -> {
                    answered[0] = true;
                    l.onCancelled();
                })
                .setOnDismissListener(d -> {
                    etPass.setText("");
                    if (!answered[0]) l.onCancelled();
                })
                .create();
        dlg.show();
    }
}
