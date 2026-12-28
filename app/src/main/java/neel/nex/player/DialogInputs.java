package neel.nex.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Visual styling for code-created dialog content, plus the one
 * SMB sign-in dialog both entry points share.
 *
 * 26 Dec 2026 redesign: the SMB login dialog read as stock
 * Android (device screenshot) — fields filled with the same
 * nexCard colour as the dialog surface, so they were thin
 * outlines; stock title/message typography; unstyled
 * checkboxes; all-caps text buttons. The sign-in dialog now
 * follows the app's own Favorites dialog pattern: a custom
 * root on favorites_dialog_bg, server icon tile + title/
 * subtitle header, labelled inset-well fields (nexBg fill on
 * the nexCard surface), an inline Show/Hide password toggle,
 * one themed Remember row, and a full-width primary Connect
 * pill with Guest/Cancel pills below. Every colour resolves
 * through the host activity's nex* theme attrs, so White,
 * Dark and Dimm render the same designed dialog in their own
 * palette.
 *
 * style()/padDialog()/topMargin() serve the other code-created
 * dialogs; style() now uses the same standard inset-well field
 * as the sign-in dialog. wirePasswordToggle() is shared with
 * the manual add-server form's inline Show/Hide.
 *
 * TV port (7.0.0 SMB fixes): same shared dialog, sized up for
 * the couch (64dp fields, larger type/buttons, wider cap) and
 * D-pad-first — every control is focusable with a visible
 * focused state (accent stroke/fill; the phone ripple-only
 * backgrounds show nothing under D-pad focus), Show/Hide stays
 * inside the password field and is reachable with Right from
 * it, and focus starts in the username field.
 */
final class DialogInputs {
    private DialogInputs() {}

    /** Standard input height everywhere (Material text-field
     *  height): sign-in dialog, manual add-server form (NexInput
     *  style) and every code-created dialog field. Exact, not a
     *  minimum — minHeight let boxes render thin/uneven on device
     *  (screenshot 26 Dec 2026: claimed 52dp, read as narrow). */
    static final int INPUT_HEIGHT_DP = 64;
    /** Width reserved inside a password field for Show/Hide. */
    static final int TOGGLE_WIDTH_DP = 80;

    /** Apply the standard input look to a code-created dialog
     *  field: 56dp exact, 16dp inset, inset-well fill (nexBg on
     *  the nexCard dialog surface — the old input_bg fill matched
     *  the surface and the box vanished into a thin outline). */
    static void style(EditText et) {
        Context ctx = et.getContext();
        et.setBackgroundResource(R.drawable.dialog_input_bg);
        et.setMinHeight(dp(ctx, INPUT_HEIGHT_DP));
        et.setIncludeFontPadding(false);
        et.setPaddingRelative(dp(ctx, 16), 0, dp(ctx, 16), 0);
        et.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        et.setTextSize(17f);
        et.setTextColor(Themes.color(ctx, R.attr.nexText));
        et.setHintTextColor(Themes.color(ctx, R.attr.nexText2));
    }

    /** Standard dialog content padding: 24dp sides (dp-scaled,
     *  never raw px), 8dp above the first field, none below —
     *  the dialog's own button bar provides the bottom spacing. */
    static void padDialog(LinearLayout layout) {
        Context ctx = layout.getContext();
        layout.setPadding(dp(ctx, 24), dp(ctx, 8), dp(ctx, 24), 0);
    }

    /** Full-width child with a dp top margin, for spacing stacked
     *  boxed fields / hints inside a dialog layout. */
    static void topMargin(View v, int marginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(v.getContext(), marginDp);
        v.setLayoutParams(lp);
    }

    /** "Remember password" row, themed and aligned to the fields:
     *  48dp touch row, 15sp nexText, checked nexAccentFg /
     *  unchecked nexOff in White, Dark and Dimm. */
    static void styleCheckRow(CheckBox cb) {
        Context ctx = cb.getContext();
        cb.setTextSize(17f);
        cb.setTextColor(Themes.color(ctx, R.attr.nexText));
        cb.setMinHeight(dp(ctx, 56));
        cb.setGravity(Gravity.CENTER_VERTICAL);
        cb.setPaddingRelative(dp(ctx, 12), 0, dp(ctx, 12), 0);
        cb.setCompoundDrawablePadding(dp(ctx, 10));
        // D-pad: focused row gets the accent-soft fill + stroke
        // (ripple alone is invisible under remote focus).
        cb.setBackground(focusBg(ctx, 12));
        cb.setForeground(ctx.getDrawable(R.drawable.ripple_r12));
        cb.setFocusable(true);
        cb.setButtonTintList(new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_checked},
                        new int[]{}},
                new int[]{Themes.color(ctx, R.attr.nexAccentFg),
                        Themes.color(ctx, R.attr.nexOff)}));
    }

    /** Wire an inline Show/Hide toggle that lives INSIDE the
     *  password field: right-aligned, vertically centred, full
     *  field height (56dp) x 64dp touch target. The field keeps
     *  64dp end padding so typed text never runs under it.
     *  Masking order preserved: single-line was set by the caller
     *  before the password input type; toggling only swaps the
     *  variation + transformation and restores the selection.
     *  The password text itself is never trimmed or altered. */
    static void wirePasswordToggle(final TextView toggle,
                                   final EditText etPass) {
        if (toggle == null || etPass == null) return;
        toggle.setTag(Boolean.FALSE);
        // D-pad-visible focused state wherever the toggle lives
        // (sign-in dialog + manual form); ripple is press only.
        toggle.setBackground(focusBg(toggle.getContext(), 999));
        toggle.setForeground(
                toggle.getContext().getDrawable(R.drawable.ripple_r999));
        toggle.setText(R.string.smb_show);
        toggle.setContentDescription(
                toggle.getContext().getString(R.string.smb_show_password));
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean shown = !Boolean.TRUE.equals(toggle.getTag());
                toggle.setTag(shown);
                int selStart = etPass.getSelectionStart();
                int selEnd = etPass.getSelectionEnd();
                etPass.setInputType(InputType.TYPE_CLASS_TEXT | (shown
                        ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                etPass.setTransformationMethod(shown
                        ? HideReturnsTransformationMethod.getInstance()
                        : PasswordTransformationMethod.getInstance());
                int len = etPass.getText().length();
                etPass.setSelection(Math.max(0, Math.min(selStart, len)),
                        Math.max(0, Math.min(selEnd, len)));
                toggle.setText(shown ? R.string.smb_hide : R.string.smb_show);
                toggle.setContentDescription(toggle.getContext().getString(
                        shown ? R.string.smb_hide_password
                                : R.string.smb_show_password));
            }
        });
    }

    /** Back to masked + "Show" (e.g. after Forget clears the
     *  manual form, so the next password typed is not exposed). */
    static void resetPasswordToggle(TextView toggle, EditText etPass) {
        if (etPass != null) {
            etPass.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            etPass.setTransformationMethod(
                    PasswordTransformationMethod.getInstance());
        }
        if (toggle != null) {
            toggle.setTag(Boolean.FALSE);
            toggle.setText(R.string.smb_show);
            toggle.setContentDescription(toggle.getContext()
                    .getString(R.string.smb_show_password));
        }
    }

    // ------------------------------------------------ SMB sign-in

    interface SignInCallback {
        void onConnect(String user, String pass, boolean remember);
        void onGuest();
    }

    /**
     * The SMB sign-in dialog, shared by BrowserActivity and
     * SmbSetupActivity (previously two near-identical copies
     * that had already drifted: different hints, different
     * password transformation, Cancel only in one).
     *
     * Behaviour preserved exactly: username trimmed, password
     * read untrimmed, single-line set BEFORE the password
     * input type (the plain-text masking bug), IME Next moves
     * username -> password, IME Done/Enter acts as Connect,
     * Remember defaults from SessionLogins, and the window is
     * top-anchored with ADJUST_PAN so the keyboard never
     * covers the buttons. Callers keep their own semantics
     * (save login, open shares/folder). The dialog window
     * itself is guarded here (tapjacking + FLAG_SECURE) so no
     * caller can forget it — the setup caller previously did.
     */
    static AlertDialog signInDialog(final Activity a, final String host,
                                    String prefillUser, boolean showCancel,
                                    final SignInCallback cb) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.favorites_dialog_bg);
        root.setPadding(dp(a, 24), dp(a, 28), dp(a, 24), dp(a, 28));

        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        LinearLayout form = new LinearLayout(a);
        form.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(form, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        // Wrap height (a weighted child in a wrap-content root
        // can collapse); capped after show below so the action
        // buttons stay pinned and reachable at large font
        // scales / with the keyboard open.
        root.addView(scroll, matchWrap());

        // Header: server icon tile + title/subtitle.
        LinearLayout header = new LinearLayout(a);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout tile = new FrameLayout(a);
        GradientDrawable tileBg = new GradientDrawable();
        tileBg.setShape(GradientDrawable.RECTANGLE);
        tileBg.setCornerRadius(dp(a, 12));
        tileBg.setColor(Themes.color(a, R.attr.nexAccentSoft));
        tile.setBackground(tileBg);
        ImageView icon = new ImageView(a);
        icon.setImageResource(R.drawable.ic_server);
        icon.setColorFilter(Themes.color(a, R.attr.nexAccentFg));
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(
                dp(a, 26), dp(a, 26), Gravity.CENTER);
        tile.addView(icon, iconLp);
        header.addView(tile, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)));
        LinearLayout titles = new LinearLayout(a);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titlesLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titlesLp.setMarginStart(dp(a, 12));
        TextView title = new TextView(a);
        title.setText(a.getString(R.string.smb_sign_in_title, host));
        title.setTextSize(24f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(Themes.color(a, R.attr.nexText));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(title);
        TextView subtitle = new TextView(a);
        subtitle.setText(R.string.smb_sign_in_msg);
        subtitle.setTextSize(16f);
        subtitle.setLineSpacing(0f, 1.15f);
        subtitle.setTextColor(Themes.color(a, R.attr.nexText2));
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(a, 3);
        subtitle.setLayoutParams(subLp);
        titles.addView(subtitle);
        header.addView(titles, titlesLp);
        form.addView(header);

        // Username.
        form.addView(fieldLabel(a, a.getString(R.string.browser_username), 20));
        final EditText etUser = new EditText(a);
        fieldWell(etUser);
        etUser.setHint(R.string.smb_user_hint);
        if (prefillUser != null && !prefillUser.isEmpty()) {
            etUser.setText(prefillUser);
            etUser.setSelection(etUser.getText().length());
        }
        etUser.setSingleLine(true);
        etUser.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        form.addView(etUser, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(a, INPUT_HEIGHT_DP)));

        // Password, with an inline Show/Hide toggle.
        form.addView(fieldLabel(a, a.getString(R.string.browser_password), 16));
        FrameLayout passWrap = new FrameLayout(a);
        final EditText etPass = new EditText(a);
        fieldWell(etPass);
        etPass.setHint(R.string.smb_pass_hint);
        etPass.setPaddingRelative(dp(a, 16), 0, dp(a, TOGGLE_WIDTH_DP), 0);
        // Single-line FIRST, then password input type, then the
        // masking transformation explicitly: the reverse order
        // dropped masking and showed the password in plain text.
        etPass.setSingleLine(true);
        etPass.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setTransformationMethod(PasswordTransformationMethod.getInstance());
        etPass.setSaveEnabled(false); // never in view-state bundles
        etPass.setImeOptions(EditorInfo.IME_ACTION_DONE);
        passWrap.addView(etPass, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        final TextView toggle = new TextView(a);
        toggle.setTextSize(15f);
        toggle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        toggle.setTextColor(Themes.color(a, R.attr.nexAccentInk));
        toggle.setGravity(Gravity.CENTER);
        toggle.setIncludeFontPadding(false);
        toggle.setMinWidth(dp(a, 64));
        toggle.setPaddingRelative(dp(a, 14), 0, dp(a, 14), 0);
        // Inside-field Show/Hide, D-pad focusable: focused state
        // is the accent-soft pill + stroke, ripple stays press
        // feedback only.
        toggle.setBackground(focusBg(a, 999));
        toggle.setForeground(a.getDrawable(R.drawable.ripple_r999));
        toggle.setClickable(true);
        toggle.setFocusable(true);
        wirePasswordToggle(toggle, etPass);
        // Inside the field, vertically centred: 40dp pill ripple
        // fully inside the 56dp box (full-height r12 ripple bled
        // over the field's r14 border — Show looked misaligned /
        // hanging on device), 8dp end margin, text centred on
        // the field's 16dp inset line. Same geometry as the
        // manual add-server page toggle.
        FrameLayout.LayoutParams toggleLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, dp(a, 48),
                Gravity.END | Gravity.CENTER_VERTICAL);
        toggleLp.setMarginEnd(dp(a, 8));
        passWrap.addView(toggle, toggleLp);
        form.addView(passWrap, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(a, INPUT_HEIGHT_DP)));

        // Case-sensitivity hint, directly under the password.
        TextView hint = new TextView(a);
        hint.setText(R.string.smb_password_hint_case);
        hint.setTextSize(14f);
        hint.setLineSpacing(0f, 1.2f);
        hint.setTextColor(Themes.color(a, R.attr.nexText2));
        hint.setPaddingRelative(dp(a, 16), 0, dp(a, 16), 0);
        LinearLayout.LayoutParams hintLp = matchWrap();
        hintLp.topMargin = dp(a, 8);
        hint.setLayoutParams(hintLp);
        form.addView(hint);

        // Remember row.
        final CheckBox cbRemember = new CheckBox(a);
        styleCheckRow(cbRemember);
        cbRemember.setText(R.string.smb_remember_password);
        cbRemember.setChecked(!SessionLogins.sessionOnly(host));
        LinearLayout.LayoutParams remLp = matchWrap();
        remLp.topMargin = dp(a, 6);
        cbRemember.setLayoutParams(remLp);
        form.addView(cbRemember);

        // Actions, pinned below the scrolling form.
        final AlertDialog dialog = new AlertDialog.Builder(a)
                .setView(root)
                .create();
        Button connect = new Button(a);
        connect.setText(R.string.smb_connect);
        connect.setTextSize(18f);
        connect.setTypeface(Typeface.DEFAULT_BOLD);
        connect.setTextColor(Themes.color(a, R.attr.nexOnAccent));
        connect.setAllCaps(false);
        connect.setBackground(pill(a, R.attr.nexAccent, true));
        connect.setForeground(a.getDrawable(R.drawable.ripple_white_r24));
        connect.setStateListAnimator(null);
        connect.setElevation(0f);
        LinearLayout.LayoutParams connLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(a, 60));
        connLp.topMargin = dp(a, 16);
        connect.setLayoutParams(connLp);
        connect.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String user = etUser.getText().toString().trim();
                String pass = etPass.getText().toString(); // never trim
                boolean remember = cbRemember.isChecked();
                dialog.dismiss();
                cb.onConnect(user, pass, remember);
            }
        });
        root.addView(connect);

        LinearLayout secondary = new LinearLayout(a);
        secondary.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams secLp = matchWrap();
        secLp.topMargin = dp(a, 10);
        secondary.setLayoutParams(secLp);
        Button guest = secondaryButton(a, a.getString(R.string.smb_guest),
                R.attr.nexAccentSoft, R.attr.nexAccentInk);
        guest.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                cb.onGuest();
            }
        });
        secondary.addView(guest, new LinearLayout.LayoutParams(
                0, dp(a, 56), 1f));
        if (showCancel) {
            Button cancel = secondaryButton(a,
                    a.getString(android.R.string.cancel),
                    R.attr.nexMuted, R.attr.nexText);
            LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                    0, dp(a, 56), 1f);
            cancelLp.setMarginStart(dp(a, 10));
            cancel.setLayoutParams(cancelLp);
            cancel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dialog.dismiss();
                }
            });
            secondary.addView(cancel);
        }
        root.addView(secondary);

        // Password Enter acts as Connect.
        etPass.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId,
                                                    KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null
                            && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                            && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    connect.performClick();
                    return true;
                }
                return false;
            }
        });

        // Password lives only until dismiss (Connect copies it
        // into a String first); clear the field either way.
        dialog.setOnDismissListener(d -> etPass.setText(""));
        dialog.show();
        SecUtil.guardSensitiveWindow(dialog.getWindow());
        scroll.post(new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing()) return;
                Window w = dialog.getWindow();
                if (w == null) return;
                int maxDialogH = (int) (a.getResources()
                        .getDisplayMetrics().heightPixels * 0.80f);
                int dialogH = w.getDecorView().getHeight();
                if (dialogH > maxDialogH) {
                    LinearLayout.LayoutParams lp =
                            (LinearLayout.LayoutParams) scroll.getLayoutParams();
                    lp.height = Math.max(0,
                            maxDialogH - (dialogH - scroll.getHeight()));
                    scroll.setLayoutParams(lp);
                }
            }
        });
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            // Field width ≈ manual page: window screen-32dp
            // (capped 420dp), root side padding 16dp. The old
            // 0.92*screen-48dp made popup fields ~45dp narrower
            // than manual at the same 56dp height — thin pills.
            int width = Math.min(
                    a.getResources().getDisplayMetrics().widthPixels
                            - dp(a, 64),
                    dp(a, 640));
            win.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
            win.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.gravity = Gravity.TOP;
            lp.y = dp(a, 40);
            win.setAttributes(lp);
        }
        // D-pad chain: Right from password reaches Show/Hide
        // inside the field, Left returns, Down from Show/Hide
        // lands on Remember. Focus starts in the username.
        etUser.setId(View.generateViewId());
        etPass.setId(View.generateViewId());
        toggle.setId(View.generateViewId());
        cbRemember.setId(View.generateViewId());
        etPass.setNextFocusRightId(toggle.getId());
        toggle.setNextFocusLeftId(etPass.getId());
        toggle.setNextFocusDownId(cbRemember.getId());
        etUser.post(new Runnable() {
            @Override public void run() { etUser.requestFocus(); }
        });
        return dialog;
    }

    /** Focus-visible background for in-field/row controls:
     *  accent-soft fill + 3dp accent stroke while D-pad focused,
     *  transparent otherwise. */
    static StateListDrawable focusBg(Context ctx, int radiusDp) {
        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(dp(ctx, radiusDp));
        focused.setColor(Themes.color(ctx, R.attr.nexAccentSoft));
        focused.setStroke(dp(ctx, 3), Themes.color(ctx, R.attr.nexAccentFg));
        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.RECTANGLE);
        normal.setCornerRadius(dp(ctx, radiusDp));
        normal.setColor(Color.TRANSPARENT);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    /** 13sp medium field label with the sign-in spacing. */
    private static TextView fieldLabel(Context ctx, String text, int topDp) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(15f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(Themes.color(ctx, R.attr.nexText));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(ctx, topDp);
        lp.bottomMargin = dp(ctx, 6);
        t.setLayoutParams(lp);
        return t;
    }

    /** Sign-in field: standard 56dp exact inset well — nexBg
     *  fill on the nexCard dialog surface (the old input_bg fill
     *  matched the surface and vanished), r14, hairline divider
     *  stroke, 2dp accent stroke while focused. Exact height via
     *  setHeight AND the caller's 56dp layout params: minHeight
     *  alone rendered thin/uneven on device. */
    private static void fieldWell(EditText et) {
        Context ctx = et.getContext();
        et.setBackgroundResource(R.drawable.dialog_input_bg);
        et.setMinHeight(dp(ctx, INPUT_HEIGHT_DP));
        et.setPaddingRelative(dp(ctx, 16), 0, dp(ctx, 16), 0);
        et.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        et.setIncludeFontPadding(false);
        et.setTextSize(17f);
        et.setTextColor(Themes.color(ctx, R.attr.nexText));
        et.setHintTextColor(Themes.color(ctx, R.attr.nexText2));
    }

    private static Button secondaryButton(Activity a, String text,
                                          int fillAttr, int textAttr) {
        Button b = new Button(a);
        b.setText(text);
        b.setTextSize(17f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Themes.color(a, textAttr));
        b.setAllCaps(false);
        b.setBackground(pill(a, fillAttr, false));
        b.setForeground(a.getDrawable(R.drawable.ripple_r999));
        b.setStateListAnimator(null);
        b.setElevation(0f);
        return b;
    }

    /** Pill fill with a visible D-pad focused state (2dp accent
     *  stroke) — the token drawables have none, so TV focus was
     *  invisible on dialog buttons. */
    private static StateListDrawable pill(Context ctx, int fillAttr,
                                          boolean primary) {
        int radius = primary ? 24 : 999;
        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(dp(ctx, radius));
        focused.setColor(Themes.color(ctx, fillAttr));
        focused.setStroke(dp(ctx, 3), Themes.color(ctx, R.attr.nexAccentFg));
        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.RECTANGLE);
        normal.setCornerRadius(dp(ctx, radius));
        normal.setColor(Themes.color(ctx, fillAttr));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }
}
