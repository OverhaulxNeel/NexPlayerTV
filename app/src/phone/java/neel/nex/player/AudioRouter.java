package neel.nex.player;

import android.app.Activity;
import android.content.Intent;

import java.util.ArrayList;

/**
 * v2.3-tv: flavour routing for audio taps — one class per flavour
 * source set, like HomeRouter. The phone flavour keeps the old
 * behaviour (audio opens in the video player, exactly as before
 * v2.3). This tree's phone flavour is not shipped; the real phone
 * line lives in phone-final and has its own audio player + service.
 */
public final class AudioRouter {
    private AudioRouter() {}

    public static void openAudio(Activity activity, MediaItem item,
            ArrayList<String> queueUris, ArrayList<String> queueTitles,
            String folderUri, String smbUser, String smbPass,
            boolean forceV1, String domain) {
        String playUri = item.isSmb ? SmbClient.stripCredentials(item.uri) : item.uri;
        Intent i = new Intent(activity, PlayerActivity.class);
        i.putExtra(PlayerActivity.EXTRA_URI, playUri);
        i.putExtra(PlayerActivity.EXTRA_TITLE, item.name);
        i.putExtra(PlayerActivity.EXTRA_SMB_USER, smbUser);
        i.putExtra(PlayerActivity.EXTRA_SMB_PASS, smbPass);
        i.putExtra(PlayerActivity.EXTRA_SMB_FORCE_V1, forceV1);
        i.putExtra(PlayerActivity.EXTRA_SMB_DOMAIN, domain);
        i.putExtra(PlayerActivity.EXTRA_FOLDER_URI, folderUri);
        activity.startActivity(i);
    }
}
