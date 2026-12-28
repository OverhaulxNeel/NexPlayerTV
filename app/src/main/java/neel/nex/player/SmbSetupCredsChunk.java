package neel.nex.player;

import android.content.Intent;
import android.widget.CheckBox;
import android.widget.EditText;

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
abstract class SmbSetupCredsChunk extends SmbSetupSharesChunk {
    protected void askCredentialsForServer(final String host, String prefillUser) {
        // One shared designed sign-in dialog (DialogInputs);
        // this caller keeps only its semantics: open the server
        // root — VLC lists its shares there.
        DialogInputs.signInDialog(this, host, prefillUser, true,
                new DialogInputs.SignInCallback() {
                    @Override public void onConnect(String user, String pass,
                                                    boolean remember) {
                        // Answered: the forget marker never asks again.
                        DataWipe.clearForgotten(host);
                        pendingUser = user;
                        pendingPass = pass; // never trimmed (helper)
                        SessionLogins.setRemember(host, remember);
                        // No save here: persisted only once the
                        // Browser listing proves the login (see
                        // BrowserSignInChunk.loadShares/BrowserLoad).
                        openShare(host, "", pendingUser, pendingPass, true);
                    }
                    @Override public void onGuest() {
                        DataWipe.clearForgotten(host);
                        pendingUser = "";
                        pendingPass = "";
                        openShare(host, "", "", "", false);
                    }
                });
    }

    protected void connectManual() {
        String host = text(R.id.etHost);
        String share = text(R.id.etShare);
        // v8: the Share field is OPTIONAL — blank means auto-detect
        // (usually the USB share). And if the typed "share" equals the host
        // itself or the host's NBNS hostname (e.g. typing "the home router" as
        // the share), it is NOT a share name — treat it as blank, never
        // as a share. A blank share opens the share list, not an empty
        // folder.
        if (!share.isEmpty()) {
            String hostName = SmbClient.displayNameFor(host);
            if (share.equalsIgnoreCase(host) || share.equalsIgnoreCase(hostName)) share = "";
        }
        String user = text(R.id.etUser);
        // A password must NEVER be trimmed — a leading/trailing space is part of it.
        String pass = textRaw(R.id.etPass);
        if (pass.isEmpty() && !user.isEmpty()) {
            // Blank = keep the saved password for this host/user.
            String[] saved = new Prefs(this).credsFor(host);
            if (saved != null && saved[0].equals(user)) pass = saved[1];
        }
        if (host.isEmpty()) {
            status.setText(R.string.smb_enter_host);
            return;
        }
        // "010.0.0.1" is not a safe spelling: some resolvers read
        // the octet as octal and reach a different (public) host.
        // Refuse it honestly instead of reinterpreting it.
        if (DlnaClient.hasLeadingZeroOctet(host)
                || !NetworkGuard.validSmbHost(host)) {
            // M10: host grammar — user@evil, evil/path, :port,
            // ?/# and friends must never reach a built URI.
            status.setText(R.string.smb_invalid_host);
            return;
        }
        if (!share.isEmpty() && !NetworkGuard.validShareName(share)) {
            status.setText(R.string.smb_invalid_host);
            return;
        }
        // A manual CONNECT is the user answering with a login
        // (or guest fields) themselves: clear any forget marker
        // so the Browser shares/folder opens directly, with no
        // sign-in page in between — as before.
        DataWipe.clearForgotten(host);
        // A wrong login is not poison: a later "denied" listing
        // re-prompts in BrowserActivity (its failure path).
        pendingUser = user;
        pendingPass = pass;
        android.widget.CheckBox remember = findViewById(R.id.cbRememberPass);
        if (remember != null) SessionLogins.setRemember(host, remember.isChecked());
        // Never persist pre-verification (empty-password or not):
        // after a forget it resurrected the "Saved login" marker
        // and the keystore supplied the real password silently.
        // The Browser listing saves the login once proven; the
        // connect below still opens directly with what was typed.
        openShare(host, share, user, pass, !user.isEmpty());
    }

    protected void openShare(String host, String share, String user, String pass,
                             boolean explicitSignIn) {
        // v5: do NOT save credentials here — they are unverified at
        // this point (manual CONNECT, a saved-login tap, or the
        // sign-in dialog, whose callers save before calling). A
        // failed attempt must not poison the saved set, or later
        // taps skip the sign-in prompt and silently try the wrong
        // password. Credentials are saved only after a successful
        // share/folder listing (BrowserActivity).
        // Blank share (auto-detect): smb://host/ is the server root —
        // BrowserActivity lists its shares, it never opens an empty folder.
        // Record-on-proof: this tap only ARMS the network-identity
        // record; BrowserActivity records it when the listing
        // actually succeeds with a login. A failed/hostile tap
        // records nothing. A5(ii): only an explicit typed sign-in
        // may replace a trusted network identity; a saved-login
        // tap arms record-if-none only.
        if (explicitSignIn) SecUtil.armIdentityRecordExplicit(host);
        else SecUtil.armIdentityRecord(host);
        String uri = "smb://" + host + "/"
                + (share == null || share.isEmpty() ? ""
                        : NetworkGuard.encodeSegment(share));
        Intent i = new Intent(this, BrowserActivity.class);
        i.putExtra(BrowserActivity.EXTRA_MODE, BrowserActivity.MODE_SMB);
        i.putExtra(BrowserActivity.EXTRA_URI, uri);
        i.putExtra(BrowserActivity.EXTRA_TITLE, share == null || share.isEmpty() ? host : share);
        i.putExtra(BrowserActivity.EXTRA_SMB_USER, user);
        i.putExtra(BrowserActivity.EXTRA_SMB_PASS, pass);
        startActivity(i);
        // v15: do NOT call finishSetup() here — it now navigates to
        // Home, which would land on top of the BrowserActivity just
        // opened. Just mark the first run done; the user comes back
        // here with Back, and CONTINUE takes them Home from there.
        new Prefs(this).setFirstRunDone();
    }

    /** v15 fix 4: CONTINUE used to do NOTHING visible — finishSetup()
     *  only marked the first run done and never navigated anywhere,
     *  so after a manual CONNECT there was no way forward and SMB
     *  User Mode was a dead end ("no meaning of SMB user mode").
     *  CONTINUE now takes the user into Home, where the connected
     *  server stays one tap away (Home -> Local Network -> the home router,
     *  saved login, no re-typing). */
    protected void finishSetup() {
        new Prefs(this).setFirstRunDone();
        // Flavour home (TvHomeActivity on TV), task cleared so
        // Back cannot return into setup.
        Intent i = HomeRouter.homeIntent(this);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        finish();
    }

    protected String text(int id) {
        return ((EditText) findViewById(id)).getText().toString().trim();
    }

    /** Raw text, untrimmed — for passwords only. */
    protected String textRaw(int id) {
        return ((EditText) findViewById(id)).getText().toString();
    }
}
