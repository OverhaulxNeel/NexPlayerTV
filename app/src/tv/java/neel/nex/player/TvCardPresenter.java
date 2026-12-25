package neel.nex.player;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.leanback.widget.Presenter;

/**
 * Renders a TvCard (tv_card.xml) inside a Leanback row. The card root
 * uses tv_card_bg — a plain card that gains a blue focus ring when the
 * D-pad lands on it, so focus is always visible.
 */
public class TvCardPresenter extends Presenter {

    @Override public ViewHolder onCreateViewHolder(ViewGroup parent) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.tv_card, parent, false);
        return new ViewHolder(v);
    }

    @Override public void onBindViewHolder(ViewHolder viewHolder, Object item) {
        TvCard card = (TvCard) item;
        View v = viewHolder.view;
        ((ImageView) v.findViewById(R.id.tvCardIcon)).setImageResource(card.iconRes);
        ((TextView) v.findViewById(R.id.tvCardTitle)).setText(card.title);
        // v3.0-tv (phone 2.5.9: no "Folder" subtitle on favourite
        // cards): a favourite card carries an empty subtitle, and
        // the subtitle line is hidden for it — icon + name only,
        // vertically centred by the card's centre gravity. Other
        // cards always have a subtitle, so their look is unchanged.
        // Visibility is set in BOTH branches: recycled views must
        // never keep a hidden subtitle (or a shown one) from the
        // card they rendered before.
        View badge = v.findViewById(R.id.tvCardBadge);
        if (badge != null) badge.setVisibility(card.badge ? View.VISIBLE : View.GONE);
        v.setContentDescription(card.title
                + (card.subtitle == null || card.subtitle.isEmpty()
                        ? "" : ", " + card.subtitle)
                + (card.badge ? ", update available" : ""));
        TextView sub = v.findViewById(R.id.tvCardSub);
        if (card.subtitle == null || card.subtitle.isEmpty()) {
            sub.setVisibility(View.GONE);
        } else {
            sub.setVisibility(View.VISIBLE);
            sub.setText(card.subtitle);
        }
    }

    @Override public void onUnbindViewHolder(ViewHolder viewHolder) {
    }
}
