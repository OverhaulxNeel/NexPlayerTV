package neel.nex.player;

/**
 * SMB User Mode setup: auto-scan the network for SMB servers, tap a server
 * to open its root in BrowserActivity, where VLC lists its shares.
 * Manual entry is always available (prefilled with the author's router the router's address).
 * Saved servers are remembered in Prefs.
 *
 * v4 credential fix (root cause of the v3 "Access denied" with no prompt):
 *  savedCreds() used to return ["",""] when a saved entry had an empty
 *  username — e.g. an entry saved by a Guest tap or a manual CONNECT with
 *  blank fields. onRowClick treated that non-null result as "we have
 *  credentials" and listed shares as guest, the router rejected it, and
 *  the old setup share page only wrote "Access denied" into the status
 *  line with no way to retry. Now: an empty username is NOT a saved
 *  credential (see Prefs.credsFor), tapping a server with no real saved
 *  login ALWAYS shows the username/password dialog FIRST (its Guest
 *  button is the guest path — no guest-first probe), a failed Browser
 *  listing offers the dialog again, and saved entries are deduped by host
 *  (Prefs.saveServer) so a stale empty entry can never shadow real creds.
 */
/** Chunk of SmbSetupActivity — split for size only; behavior identical to the
 *  original single file. See SmbSetupActivity for the assembled class. */
abstract class SmbSetupSharesChunk extends SmbSetupListChunk {
    // Cross-chunk declarations (implemented in a later chunk).
    protected abstract void askCredentialsForServer(final String host, String prefillUser);
    protected abstract void openShare(String host, String share, String user, String pass,
                                      boolean explicitSignIn);
    protected void onServerClick(SmbClient.SmbServer server) {
        currentHost = server.address;
        // Saved credentials for this server? Use them first — but ONLY
        // if a real username was saved. An empty username is guest,
        // not a saved login, and must NOT skip the prompt. A saved
        // login always wins over the forget marker below: login
        // alone goes straight to the shares, as before — the
        // marker only covers the no-saved-login tap right after
        // a forget, and only until it is answered once.
        String[] saved = new Prefs(this).credsFor(currentHost);
        // M12: a saved login is auto-sent on tap only when this
        // network is not provably a different one than the
        // trusted record. Known-different = ask (the dialog
        // prefilled with the saved user; answering it is an
        // explicit sign-in). Unknown identity keeps the
        // long-standing tap behaviour.
        if (saved != null
                && SecUtil.identityKnownDifferent(this, currentHost)) {
            pendingUser = "";
            pendingPass = "";
            askCredentialsForServer(server.address, saved[0]);
            return;
        }
        if (saved != null) {
            // Saved credentials exist: use them directly, silently, no
            // re-prompt — like VLC. Login alone, VLC handles the
            // rest: open the server root (smb://host/) in
            // BrowserActivity, whose VLC browse lists the shares.
            // No setup share page in between, no share-name popup
            // after it. A wrong saved password re-prompts there.
            pendingUser = saved[0];
            pendingPass = saved[1];
            openShare(currentHost, "", pendingUser, pendingPass, false);
        } else {
            // No saved login (including forgotten this session):
            // ask FIRST, live — the dialog's Guest button is the
            // guest path. No guest-first background probe and no
            // denied-share popup after it: on a login-required
            // server the probe only burned a STATUS_LOGON_FAILURE
            // round-trip before this same dialog, and after a
            // forget it listed shares as guest, then popped the
            // sign-in on the denied share tap. Connect/Guest in
            // the dialog clears the forget marker
            // (DataWipe.clearForgotten) and opens the root.
            pendingUser = "";
            pendingPass = "";
            askCredentialsForServer(server.address, "");
        }
    }
}
