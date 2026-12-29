package neel.nex.player;

import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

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
abstract class SmbSetupStateChunk extends ThemedActivity {
    protected abstract SmbSetupActivity selfSmbSetupActivity();

    protected TextView status;
    protected RecyclerView list;
    protected ServerListAdapter adapter;
    protected Button btnScan;
    protected ImageView scanSpinner;
    protected final List<SmbClient.SmbServer> foundServers = new ArrayList<>();
    protected String currentHost;
    protected String pendingUser = "";
    protected String pendingPass = "";
    /** 4.5.0: scan generation — forgetting a server bumps it, so
     *  a scan still in flight cannot re-cache the forgotten host. */
    protected volatile int listingGen = 0;
    /** 4.5.0: DataWipe generation when the pending login was
     *  obtained (see BrowserActivity.credGen). */
    protected long credGen = DataWipe.generation();
    protected SmbClient smb; // H1: built in onCreate with Context
}
