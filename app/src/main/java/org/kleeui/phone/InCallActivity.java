package org.kleeui.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telecom.Call;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.PathInterpolator;
import android.widget.Chronometer;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public final class InCallActivity extends Activity {
    private static final int SUBTITLE = 0xffb9b9c0;
    private static final int RED = 0xffe34347;
    private static final int GREEN = 0xff26964f;
    // At this luminance, black and white have equal contrast against the fill color.
    private static final float LIGHT_FILL_LUMINANCE = .179f;
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private static final PathInterpolator EASE = new PathInterpolator(.2f, .8f, .2f, 1f);
    private final Runnable listener = this::render;
    private PhoneInCallService service;
    private Call call;
    private LinearLayout body;
    private LinearLayout controls;
    private TextView avatar;
    private TextView caller;
    private TextView number;
    private TextView state;
    private TextView secondLine;
    private TextView digits;
    private Chronometer elapsed;
    private ImageButton mute;
    private ImageButton speaker;
    private ImageButton keypad;
    private ImageButton hold;
    private TextView holdLabel;
    private AlertDialog accountsDialog;
    private AlertDialog audioDialog;
    private boolean accountDialogShown;
    private AlertDialog postDialDialog;
    private boolean keypadVisible;
    private boolean controlsRinging;
    private boolean controlsKeypad;
    private long timerBase;
    private int accent;
    private int buttonSurface;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable closeCallScreen = () -> {
        if (service == null || service.primaryCall() == null) finish();
    };

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        accent = getColor(R.color.phone_accent);
        buttonSurface = getColor(R.color.phone_surface_high);
        getWindow().setDecorFitsSystemWindows(false);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(getColor(R.color.phone_surface));
        body = column();
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(body, new ScrollView.LayoutParams(MATCH, WRAP));
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            body.setPadding(safe.left + dp(16), safe.top + dp(12), safe.right + dp(16), safe.bottom + dp(20));
            return insets;
        });
        setContentView(scroll);
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) bars.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        addIdentity();
        controls = column();
        controls.setGravity(Gravity.CENTER_HORIZONTAL);
        body.addView(controls, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (savedState != null) keypadVisible = savedState.getBoolean("keypadVisible");
        applyIntent(getIntent());
        body.setAlpha(0f);
        body.setTranslationY(dp(16));
        body.animate().alpha(1f).translationY(0).setInterpolator(EASE).setDuration(280).start();
    }

    @Override protected void onStart() {
        super.onStart();
        service = PhoneInCallService.activeService();
        if (service != null) {
            service.addListener(listener);
            service.handleAnswerIntent(getIntent());
        }
        render();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyIntent(intent);
        if (service != null) service.handleAnswerIntent(intent);
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("keypadVisible", keypadVisible);
    }

    @Override protected void onStop() {
        main.removeCallbacks(closeCallScreen);
        if (service != null) service.removeListener(listener);
        service = null;
        elapsed.stop();
        closeDialogs();
        super.onStop();
    }

    private void applyIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(PhoneInCallService.EXTRA_SHOW_KEYPAD, false)) {
            keypadVisible = true;
        }
    }

    private void addIdentity() {
        LinearLayout identity = column();
        identity.setGravity(Gravity.CENTER);
        identity.setMinimumHeight(dp(170));
        body.addView(identity, new LinearLayout.LayoutParams(MATCH, WRAP, 1f));
        avatar = label(35, accent);
        avatar.setGravity(Gravity.CENTER);
        GradientDrawable portraitBackground = circle(buttonSurface);
        portraitBackground.setStroke(dp(1), getColor(R.color.phone_outline));
        avatar.setBackground(portraitBackground);
        avatar.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams portrait = new LinearLayout.LayoutParams(dp(92), dp(92));
        portrait.bottomMargin = dp(16);
        identity.addView(avatar, portrait);
        caller = label(29, Color.WHITE);
        caller.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        caller.setMaxLines(2);
        caller.setEllipsize(TextUtils.TruncateAt.END);
        identity.addView(caller, new LinearLayout.LayoutParams(MATCH, WRAP));
        number = label(16, SUBTITLE);
        number.setMaxLines(1);
        number.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        identity.addView(number);
        state = label(16, SUBTITLE);
        identity.addView(state);
        elapsed = new Chronometer(this);
        elapsed.setTextSize(16);
        elapsed.setTextColor(accent);
        identity.addView(elapsed);
        secondLine = label(14, SUBTITLE);
        secondLine.setPadding(0, dp(10), 0, 0);
        secondLine.setMaxLines(1);
        secondLine.setEllipsize(TextUtils.TruncateAt.END);
        identity.addView(secondLine, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void render() {
        Call current = service == null ? null : service.primaryCall();
        if (current == null) {
            closeDialogs();
            if (call == null) {
                finish();
            } else if (!main.hasCallbacks(closeCallScreen)) {
                state.setText(R.string.incall_finished);
                state.setVisibility(View.VISIBLE);
                elapsed.stop();
                elapsed.setVisibility(View.GONE);
                controls.animate().alpha(0f).setDuration(220).start();
                main.postDelayed(closeCallScreen, 420);
            }
            return;
        }
        main.removeCallbacks(closeCallScreen);
        boolean callChanged = call != current;
        if (callChanged) {
            if (call != null) keypadVisible = false;
            timerBase = 0;
            call = current;
            closeDialogs();
        }
        boolean incoming = PhoneInCallService.ringing(call);
        int callState = PhoneInCallService.state(call);
        CharSequence title = PhoneInCallService.name(this, call);
        CharSequence detail = PhoneInCallService.number(call);
        caller.setText(title);
        avatar.setText(Character.isLetter(Character.codePointAt(title, 0))
                ? new String(Character.toChars(Character.toUpperCase(Character.codePointAt(title, 0)))) : "?");
        number.setText(detail);
        number.setVisibility(TextUtils.isEmpty(detail) || TextUtils.equals(detail, title) ? View.GONE : View.VISIBLE);
        long connected = call.getDetails() == null ? 0 : call.getDetails().getConnectTimeMillis();
        boolean active = callState == Call.STATE_ACTIVE && connected > 0;
        if (active && (timerBase == 0 || elapsed.getVisibility() != View.VISIBLE)) {
            timerBase = SystemClock.elapsedRealtime() - Math.max(0L, System.currentTimeMillis() - connected);
            elapsed.setBase(timerBase);
        }
        if (active) elapsed.start();
        else elapsed.stop();
        elapsed.setVisibility(active ? View.VISIBLE : View.GONE);
        state.setVisibility(active ? View.GONE : View.VISIBLE);
        state.setText(status(callState, incoming));
        Call other = service.secondaryCall(call);
        secondLine.setVisibility(other == null ? View.GONE : View.VISIBLE);
        secondLine.setOnClickListener(null);
        secondLine.setContentDescription(null);
        if (other != null) {
            boolean held = PhoneInCallService.state(other) == Call.STATE_HOLDING;
            CharSequence otherName = PhoneInCallService.name(this, other);
            secondLine.setText(getString(held ? R.string.incall_on_hold_with : R.string.incall_other_call, otherName));
            if (held && callState == Call.STATE_ACTIVE) {
                secondLine.setContentDescription(getString(R.string.incall_resume_with, otherName));
                secondLine.setOnClickListener(view -> service.toggleHold(other));
            }
        }
        if (callChanged || controlsRinging != incoming || controlsKeypad != (keypadVisible && !incoming)) {
            buildControls(incoming);
        }
        if (!incoming && !keypadVisible) updateControls(callState);
        if (callState == Call.STATE_SELECT_PHONE_ACCOUNT) showAccounts();
        else if (accountsDialog != null) accountsDialog.dismiss();
        showPostDial();
    }

    private int status(int callState, boolean incoming) {
        if (incoming) return R.string.incall_incoming;
        switch (callState) {
            case Call.STATE_HOLDING: return R.string.incall_on_hold;
            case Call.STATE_ACTIVE: return R.string.incall_active;
            case Call.STATE_DISCONNECTING: return R.string.incall_finished;
            case Call.STATE_SELECT_PHONE_ACCOUNT: return R.string.incall_select_account;
            default: return R.string.incall_connecting;
        }
    }

    private void buildControls(boolean ringing) {
        controlsRinging = ringing;
        controlsKeypad = !ringing && keypadVisible;
        controls.removeAllViews();
        if (ringing) {
            LinearLayout actions = actionRow();
            addControl(actions, android.R.drawable.sym_action_call, R.string.incall_decline, RED, 136,
                    view -> service.end(call));
            addControl(actions, android.R.drawable.sym_action_call, R.string.incall_answer, GREEN, 0,
                    view -> service.answer(call));
        } else {
            if (keypadVisible) addKeypad();
            else {
                LinearLayout options = actionRow();
                mute = addControl(options, android.R.drawable.ic_btn_speak_now, R.string.incall_mute, buttonSurface, 0,
                        view -> service.setMuted(!service.muted()));
                keypad = addControl(options, android.R.drawable.ic_dialog_dialer, R.string.incall_keypad, buttonSurface, 0,
                        view -> toggleKeypad());
                speaker = addControl(options, android.R.drawable.ic_lock_silent_mode_off,
                        R.string.incall_audio, buttonSurface, 0, view -> selectAudio());
                LinearLayout holdRow = actionRow();
                hold = addControl(holdRow, android.R.drawable.ic_media_pause, R.string.incall_hold, buttonSurface, 0,
                        view -> service.toggleHold(call));
                holdLabel = (TextView) ((LinearLayout) hold.getParent()).getChildAt(1);
            }
            LinearLayout actions = actionRow();
            if (keypadVisible) addControl(actions, android.R.drawable.ic_dialog_dialer,
                    R.string.incall_hide_keypad, buttonSurface, 0, view -> toggleKeypad());
            addControl(actions, android.R.drawable.sym_action_call, R.string.incall_end, RED, 136,
                    view -> service.end(call));
        }
        controls.animate().cancel();
        controls.setAlpha(.38f);
        controls.setTranslationY(dp(13));
        controls.animate().alpha(1f).translationY(0f).setDuration(230).setInterpolator(EASE).start();
    }

    private void updateControls(int callState) {
        Call.Details details = call.getDetails();
        boolean muteEnabled = details != null && details.can(Call.Details.CAPABILITY_MUTE);
        boolean canHold = callState == Call.STATE_HOLDING || details != null && details.can(Call.Details.CAPABILITY_HOLD);
        setControl(mute, muteEnabled, service.muted());
        setControl(keypad, callState == Call.STATE_ACTIVE, false);
        setControl(hold, canHold, callState == Call.STATE_HOLDING);
        int holdText = callState == Call.STATE_HOLDING ? R.string.incall_resume : R.string.incall_hold;
        holdLabel.setText(holdText);
        hold.setContentDescription(getText(holdText));
        hold.setTooltipText(getText(holdText));
        List<PhoneInCallService.AudioRoute> routes = service.audioRoutes();
        boolean speakerSelected = false;
        for (PhoneInCallService.AudioRoute route : routes) {
            if (route.selected && route.isSpeaker()) speakerSelected = true;
        }
        setControl(speaker, routes.size() > 1, speakerSelected);
    }

    private void setControl(ImageButton control, boolean enabled, boolean selected) {
        control.setEnabled(enabled);
        control.setAlpha(enabled ? 1f : .45f);
        if (control.isSelected() != selected) {
            control.setSelected(selected);
            control.setBackground(ripple(selected ? accent : buttonSurface));
            control.setColorFilter(selected && Color.luminance(accent) > LIGHT_FILL_LUMINANCE
                    ? Color.BLACK : Color.WHITE);
        }
    }

    private void selectAudio() {
        List<PhoneInCallService.AudioRoute> routes = service.audioRoutes();
        if (routes.size() < 2 || audioDialog != null) return;
        CharSequence[] labels = new CharSequence[routes.size()];
        int selected = -1;
        for (int i = 0; i < routes.size(); i++) {
            labels[i] = routes.get(i).label;
            if (routes.get(i).selected) selected = i;
        }
        if (selected >= 0 && routes.size() == 2) {
            service.selectAudioRoute(routes.get(1 - selected));
        } else {
            audioDialog = new AlertDialog.Builder(this).setTitle(R.string.incall_audio)
                    .setSingleChoiceItems(labels, selected, (dialog, index) -> {
                        if (service != null) service.selectAudioRoute(routes.get(index));
                        dialog.dismiss();
                    }).show();
            audioDialog.setOnDismissListener(dialog -> audioDialog = null);
        }
    }

    private void showAccounts() {
        if (accountDialogShown || call.getDetails() == null) return;
        Bundle extras = call.getDetails().getExtras();
        if (extras == null) return;
        @SuppressWarnings("deprecation")
        ArrayList<PhoneAccountHandle> handles = extras.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS);
        if (handles == null || handles.isEmpty()) return;
        TelecomManager telecom = getSystemService(TelecomManager.class);
        CharSequence[] names = new CharSequence[handles.size()];
        for (int i = 0; i < names.length; i++) {
            PhoneAccount account = null;
            try {
                account = telecom.getPhoneAccount(handles.get(i));
            } catch (SecurityException ignored) {
                // The platform can hide details for accounts owned by another app.
            }
            names[i] = account == null ? getString(R.string.incall_account_number, i + 1) : account.getLabel();
        }
        Call selectedCall = call;
        accountDialogShown = true;
        accountsDialog = new AlertDialog.Builder(this).setTitle(R.string.incall_select_account)
                .setItems(names, (dialog, index) -> selectedCall.phoneAccountSelected(handles.get(index), false))
                .setOnCancelListener(dialog -> {
                    if (service != null) service.end(selectedCall);
                }).show();
        accountsDialog.setOnDismissListener(dialog -> accountsDialog = null);
    }

    private void showPostDial() {
        String remaining = service.postDialDigits(call);
        if (remaining == null || postDialDialog != null) return;
        Call pending = call;
        postDialDialog = new AlertDialog.Builder(this).setTitle(R.string.incall_send_digits)
                .setMessage(remaining)
                .setPositiveButton(R.string.incall_continue, (dialog, which) -> proceed(pending, true))
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> proceed(pending, false))
                .setOnCancelListener(dialog -> proceed(pending, false)).show();
        postDialDialog.setOnDismissListener(dialog -> postDialDialog = null);
    }

    private void proceed(Call target, boolean send) {
        if (service != null) service.continuePostDial(target, send);
    }

    private void closeDialogs() {
        if (accountsDialog != null) accountsDialog.dismiss();
        if (postDialDialog != null) postDialDialog.dismiss();
        if (audioDialog != null) audioDialog.dismiss();
        accountDialogShown = false;
    }

    private void toggleKeypad() {
        keypadVisible = !keypadVisible;
        render();
    }

    private void addKeypad() {
        digits = label(20, Color.WHITE);
        digits.setSingleLine();
        digits.setEllipsize(TextUtils.TruncateAt.START);
        controls.addView(digits, new LinearLayout.LayoutParams(MATCH, dp(32)));
        String keys = "123456789*0#";
        for (int row = 0; row < 4; row++) {
            LinearLayout line = actionRow();
            for (int col = 0; col < 3; col++) {
                char key = keys.charAt(row * 3 + col);
                TextView button = label(23, Color.WHITE);
                button.setText(String.valueOf(key));
                button.setBackground(ripple(buttonSurface));
                button.setOnClickListener(view -> {
                    if (service == null || call == null || PhoneInCallService.state(call) != Call.STATE_ACTIVE) return;
                    service.playTone(call, key);
                    digits.append(String.valueOf(key));
                });
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(64), dp(52));
                size.setMargins(dp(7), 0, dp(7), 0);
                line.addView(button, size);
            }
        }
    }

    private ImageButton addControl(LinearLayout row, int icon, int description, int fill, int rotation,
                                   View.OnClickListener action) {
        LinearLayout item = column();
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams itemSize = new LinearLayout.LayoutParams(0, WRAP, 1f);
        itemSize.setMargins(dp(2), 0, dp(2), 0);
        row.addView(item, itemSize);
        ImageButton button = new ImageButton(this);
        button.setImageResource(icon);
        button.setColorFilter(Color.WHITE);
        button.setBackground(ripple(fill));
        button.setPadding(dp(16), dp(16), dp(16), dp(16));
        button.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        button.setContentDescription(getText(description));
        button.setTooltipText(getText(description));
        button.setRotation(rotation);
        button.setOnClickListener(action);
        item.addView(button, new LinearLayout.LayoutParams(dp(62), dp(62)));
        TextView text = label(13, Color.WHITE);
        text.setText(description);
        text.setPadding(dp(1), dp(5), dp(1), 0);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(text, new LinearLayout.LayoutParams(MATCH, WRAP));
        return button;
    }

    private LinearLayout actionRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(300), WRAP);
        size.topMargin = dp(10);
        controls.addView(row, size);
        return row;
    }

    private TextView label(float size, int color) {
        TextView label = new TextView(this);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setGravity(Gravity.CENTER);
        return label;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private RippleDrawable ripple(int color) {
        return new RippleDrawable(ColorStateList.valueOf(0x44c5c5cc), circle(color), circle(Color.WHITE));
    }

    private GradientDrawable circle(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        return drawable;
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
