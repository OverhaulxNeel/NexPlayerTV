package neel.nex.player;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import androidx.appcompat.app.AppCompatActivity;

/** Base for themed TV screens: White or Dimm. */
public abstract class ThemedActivity extends AppCompatActivity {
    private String createdTheme;

    // 4.5.7 ghost fix: the old focus "glide" scaled the newly focused
    // view 0.985 -> 1.015 while the previous row shrank back to 1.0.
    // Full-width Settings/About rows therefore grew past their card
    // edges and over their neighbours, and the moving scaled text
    // read as doubled/ghosted rows during D-pad movement (video
    // 979c7314). Focus movement is now the selector's own clean
    // background crossfade only — no scale, no overlap, text never
    // moves. Do not re-add a scale-settle here.
    @Override protected void onCreate(Bundle savedInstanceState) {
        createdTheme = new Prefs(this).theme();
        Themes.applyNightMode(createdTheme);
        Themes.applyTo(this, createdTheme);
        super.onCreate(savedInstanceState);
        // No whole-screen/activity transition animation.
        // Screens open and close without a custom window animation
        // (slide/fade caused ghosting on TV). Rotation jump-cut
        // (phone 7.0.0) on every themed window for the same
        // reason: no crossfade snapshot of the outgoing page.
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.rotationAnimation =
                    WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT;
            getWindow().setAttributes(lp);
        } catch (Exception ignored) {}
    }

    @Override protected void onPause() {
        cancelAnimations(getWindow().getDecorView());
        super.onPause();
    }

    private static void cancelAnimations(View v) {
        if (v == null) return;
        v.animate().cancel();
        v.clearAnimation();
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                cancelAnimations(g.getChildAt(i));
        }
    }

    @Override protected void onResume() {
        super.onResume();
        String now = new Prefs(this).theme();
        if (createdTheme != null && !createdTheme.equals(now)) {
            createdTheme = now;
            recreate();
        }
    }

    protected void onThemeChosen(String theme) {
        new Prefs(this).setTheme(theme);
        Themes.applyNightMode(theme);
        if (!theme.equals(createdTheme)) {
            createdTheme = theme;
            recreate();
        }
    }
}
