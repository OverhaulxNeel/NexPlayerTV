package neel.nex.player;

import android.app.Activity;
import android.content.Intent;

import java.util.ArrayList;

/**
 * v2.3-tv: flavour routing for audio taps — one class per flavour
 * source set, like HomeRouter. TV opens TvAudioPlayerActivity (the
 * TV audio screen: engine-owning, no background play). The phone
 * flavour's router opens the video player instead (this tree's
 * phone flavour is not shipped; the real phone line lives in
 * phone-final and has its own audio player + service).
 */
public final class AudioRouter {
    private AudioRouter() {}

    public static void openAudio(Activity activity, MediaItem item,
            ArrayList<String> queueUris, ArrayList<String> queueTitles,
            String folderUri, String smbUser, String smbPass,
            boolean forceV1, String domain) {
        Intent i = new Intent(activity, TvAudioPlayerActivity.class);
        i.putExtra(TvAudioPlayerActivity.EXTRA_URI,
                item.isSmb ? SmbClient.stripCredentials(item.uri) : item.uri);
        i.putExtra(TvAudioPlayerActivity.EXTRA_TITLE, item.name);
        i.putStringArrayListExtra(TvAudioPlayerActivity.EXTRA_QUEUE_URIS, queueUris);
        i.putStringArrayListExtra(TvAudioPlayerActivity.EXTRA_QUEUE_TITLES, queueTitles);
        i.putExtra(TvAudioPlayerActivity.EXTRA_FOLDER_URI, folderUri);
        i.putExtra(TvAudioPlayerActivity.EXTRA_SMB_USER, smbUser);
        i.putExtra(TvAudioPlayerActivity.EXTRA_SMB_PASS, smbPass);
        i.putExtra(TvAudioPlayerActivity.EXTRA_SMB_FORCE_V1, forceV1);
        i.putExtra(TvAudioPlayerActivity.EXTRA_SMB_DOMAIN, domain);
        activity.startActivity(i);
    }
}
