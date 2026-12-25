package neel.nex.player;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;

/** TV audio queue rows: focusable cards, current track in the
 *  theme accent ink, the rest in card text colours resolved from
 *  the app theme (the player theme text is white on black). */
final class TvAudioQueueAdapter extends RecyclerView.Adapter<TvAudioQueueAdapter.QVH> {
    interface Listener { void onQueueTrack(int position); }

    private final Listener listener;
    private final int titleColor;
    private final int indexColor;
    private ArrayList<String> titles = new ArrayList<>();
    private int currentIndex = -1;

    TvAudioQueueAdapter(Listener listener, int titleColor, int indexColor) {
        this.listener = listener;
        this.titleColor = titleColor;
        this.indexColor = indexColor;
    }

    void setData(ArrayList<String> titles, int currentIndex) {
        this.titles = titles == null ? new ArrayList<String>() : titles;
        this.currentIndex = currentIndex;
        notifyDataSetChanged();
    }

    void setCurrent(int currentIndex) {
        int old = this.currentIndex;
        this.currentIndex = currentIndex;
        if (old >= 0) notifyItemChanged(old);
        if (currentIndex >= 0) notifyItemChanged(currentIndex);
    }

    @Override public QVH onCreateViewHolder(ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.audio_queue_row, parent, false);
        return new QVH(v);
    }

    @Override public void onBindViewHolder(final QVH h, int position) {
        String name = position < titles.size() ? titles.get(position) : "";
        h.title.setText(name == null ? "" : name);
        boolean current = position == currentIndex;
        int accent = ThemeHelper.resolveColor(h.itemView.getContext(), R.attr.nexBlueDark);
        h.title.setTextColor(current ? accent : titleColor);
        h.index.setText(String.valueOf(position + 1));
        h.index.setTextColor(current ? accent : indexColor);
        h.itemView.setSelected(current);
        h.itemView.setContentDescription(name);
        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int pos = h.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) listener.onQueueTrack(pos);
            }
        });
    }

    @Override public void onViewRecycled(QVH h) {
        super.onViewRecycled(h);
    }

    @Override public int getItemCount() { return titles.size(); }

    static class QVH extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView index;
        QVH(View v) {
            super(v);
            title = v.findViewById(R.id.queueRowTitle);
            index = v.findViewById(R.id.queueRowIndex);
        }
    }
}
