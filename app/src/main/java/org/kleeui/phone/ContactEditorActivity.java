/*
 * Copyright (C) 2026 The KleeUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.kleeui.phone;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract.Intents.Insert;
import android.provider.ContactsContract.CommonDataKinds.Email;
import android.provider.ContactsContract.CommonDataKinds.Event;
import android.provider.ContactsContract.CommonDataKinds.Im;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.ContactsContract.CommonDataKinds.Relation;
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal;
import android.provider.ContactsContract.CommonDataKinds.Website;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class ContactEditorActivity extends Activity {
    static final String EXTRA_PROFILE = "org.kleeui.phone.EDIT_PROFILE";
    private static final int PICK_PHOTO = 19;
    private static final int PICK_RINGTONE = 20;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int TEXT = 0xfff2f2f4;
    private static final int HINT = 0xffc4c3ca;
    private static final int WORDS = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private ContactEditorData.Draft draft;
    private CompletableFuture<Uri> saving;
    private int accent, background, surface, raised, outline;
    private boolean profile, nameExpanded, moreExpanded, dirty, loaded, keyboardVisible;
    private FrameLayout root, sheet;
    private LinearLayout content, nameDetails, phoneRows, extras;
    private ScrollView scroll;
    private View header, saveButton;
    private EditorIcon nameArrow;
    private EditText nameField;
    private ImageView portraitImage;
    private EditorIcon portraitPlaceholder;
    private TextView ringtoneValue;
    private Intent pendingPickerData;
    private int pendingPickerRequest;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        profile = getIntent().getBooleanExtra(EXTRA_PROFILE, false);
        accent = getColor(R.color.phone_accent);
        background = getColor(R.color.phone_background);
        surface = getColor(R.color.phone_surface);
        raised = getColor(R.color.phone_surface_high);
        outline = getColor(R.color.phone_outline);

        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarContrastEnforced(false);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        createSheet();

        Retained old = (Retained) getLastNonConfigurationInstance();
        if (old != null) {
            draft = old.draft;
            saving = old.saving;
            showForm(state);
            watchSave();
            return;
        }
        CompletableFuture.supplyAsync(() -> ContactEditorData.load(getApplicationContext(), profile), IO)
                .whenComplete((loadedDraft, error) -> runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    if (error != null) {
                        toast(R.string.contact_editor_load_failed);
                        finish();
                        return;
                    }
                    draft = loadedDraft;
                    if (state != null && state.getBoolean("loaded")) {
                        restoreDraft(state);
                    } else if (!profile) {
                        String number = getIntent().getStringExtra(Insert.PHONE);
                        if (number != null && !number.trim().isEmpty()) {
                            draft.phones.add(new ContactEditorData.Entry(number, Phone.TYPE_MOBILE));
                            dirty = true;
                        }
                    }
                    showForm(state);
                }));
    }

    @Override public Object onRetainNonConfigurationInstance() {
        return loaded ? new Retained(draft, saving) : null;
    }

    private void createSheet() {
        root = new FrameLayout(this);
        root.setBackgroundColor(background);
        sheet = new FrameLayout(this);
        float radius = dp(34);
        GradientDrawable rounded = new GradientDrawable();
        rounded.setColor(surface);
        rounded.setCornerRadius(radius);
        sheet.setBackground(rounded);
        sheet.setClipToOutline(true);
        root.addView(sheet, frame(MATCH, MATCH, Gravity.TOP));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sheet.addView(scroll, frame(MATCH, MATCH, Gravity.TOP));

        LinearLayout toolbar = row();
        toolbar.setPadding(dp(16), 0, dp(16), 0);
        header = toolbar;
        EditorIcon close = button("close", R.string.contact_editor_close);
        close.setOnClickListener(view -> closeEditor());
        toolbar.addView(close, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView title = text(getString(profile ? R.string.contact_edit_profile : R.string.contact_create),
                22, TEXT, true);
        title.setPadding(dp(9), 0, dp(6), 0);
        title.setAccessibilityHeading(true);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, MATCH, 1));
        saveButton = button("save", R.string.contact_editor_save);
        saveButton.setOnClickListener(view -> save());
        toolbar.addView(saveButton, new LinearLayout.LayoutParams(dp(42), dp(42)));
        sheet.addView(toolbar, frame(MATCH, dp(74), Gravity.TOP));
        updateSave();
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> header.setBackgroundColor(
                y == 0 ? Color.TRANSPARENT : Color.argb(242, Color.red(surface),
                        Color.green(surface), Color.blue(surface))));

        setContentView(root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
            keyboardVisible = insets.isVisible(WindowInsets.Type.ime());
            root.setPadding(bars.left, bars.top + dp(8), bars.right, Math.max(0, keyboard.bottom));
            if (content != null) content.setPadding(dp(16), dp(90), dp(16),
                    dp(22) + (keyboardVisible ? 0 : bars.bottom));
            return insets;
        });
    }

    private void showForm(Bundle state) {
        if (state != null && state.getBoolean("loaded")) {
            nameExpanded = state.getBoolean("nameExpanded");
            moreExpanded = state.getBoolean("moreExpanded");
            dirty = state.getBoolean("dirty");
        }
        content = column();
        content.setFocusableInTouchMode(true);
        content.setPadding(dp(16), dp(90), dp(16), dp(22));
        scroll.addView(content, frame(MATCH, WRAP, Gravity.TOP));
        addPortrait();

        LinearLayout names = card(content);
        LinearLayout firstName = row();
        names.addView(firstName, new LinearLayout.LayoutParams(MATCH, dp(64)));
        nameField = edit(R.string.contact_editor_name, WORDS, draft.name, value -> draft.name = value);
        firstName.addView(nameField, new LinearLayout.LayoutParams(0, MATCH, 1));
        nameArrow = new EditorIcon("down", HINT);
        nameArrow.setBackground(ripple(Color.TRANSPARENT, 24, 0));
        firstName.addView(nameArrow, new LinearLayout.LayoutParams(dp(48), dp(48)));
        nameArrow.setOnClickListener(view -> {
            animateLayout();
            if (nameExpanded && nameDetails.findFocus() != null) hideKeyboardAndClearFocus();
            nameExpanded = !nameExpanded;
            showNameDetails();
        });
        nameDetails = column();
        names.addView(nameDetails);
        addNameDetail(R.string.contact_editor_company, WORDS, draft.company, value -> draft.company = value);
        addNameDetail(R.string.contact_editor_job, WORDS, draft.title, value -> draft.title = value);
        addNameDetail(R.string.contact_editor_note, InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
                draft.note, value -> draft.note = value);
        showNameDetails();

        phoneRows = card(content);
        if (draft.phones.isEmpty()) draft.phones.add(new ContactEditorData.Entry("", Phone.TYPE_MOBILE));
        showPhoneRows(null);

        LinearLayout moreCard = card(content);
        LinearLayout moreRow = row();
        moreCard.addView(moreRow, new LinearLayout.LayoutParams(MATCH, dp(57)));
        TextView moreLabel = text(getString(R.string.contact_editor_more), 17, TEXT, true);
        moreLabel.setPadding(dp(12), 0, 0, 0);
        moreRow.addView(moreLabel, new LinearLayout.LayoutParams(0, MATCH, 1));
        EditorIcon moreArrow = new EditorIcon("down", HINT);
        moreArrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        moreRow.addView(moreArrow, new LinearLayout.LayoutParams(dp(48), dp(48)));
        moreCard.setContentDescription(getString(R.string.contact_editor_more));
        moreCard.setFocusable(true);
        moreCard.setOnClickListener(view -> {
            animateLayout();
            moreExpanded = true;
            moreCard.setVisibility(View.GONE);
            extras.setVisibility(View.VISIBLE);
        });

        extras = column();
        content.addView(extras);
        addEntries(R.string.contact_editor_email, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                draft.emails, Email.TYPE_OTHER);
        addEntries(R.string.contact_editor_website, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                draft.websites, Website.TYPE_OTHER);
        addEntries(R.string.contact_editor_social, InputType.TYPE_CLASS_TEXT, draft.socials, Im.TYPE_OTHER);
        addEntries(R.string.contact_editor_address, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS,
                draft.addresses, StructuredPostal.TYPE_OTHER);
        addBirthday();
        addEntries(R.string.contact_editor_relation, WORDS, draft.relationships, Relation.TYPE_RELATIVE);
        if (!profile) {
            action(card(extras), getString(R.string.contact_editor_groups), accent,
                    view -> pickGroups());
            addRingtone();
        }
        action(card(extras), getString(R.string.contact_editor_less), HINT, view -> {
            if (extras.findFocus() != null) hideKeyboardAndClearFocus();
            animateLayout();
            moreExpanded = false;
            extras.setVisibility(View.GONE);
            moreCard.setVisibility(View.VISIBLE);
        });
        moreCard.setVisibility(moreExpanded ? View.GONE : View.VISIBLE);
        extras.setVisibility(moreExpanded ? View.VISIBLE : View.GONE);

        loaded = true;
        updateSave();
        root.requestApplyInsets();
        content.requestFocus();
        if (state != null && state.getBoolean("loaded")) {
            int focused = state.getInt("focus", -1);
            ArrayList<EditText> fields = new ArrayList<>();
            collectFields(content, fields);
            if (focused >= 0 && focused < fields.size() && fields.get(focused).isShown()) {
                EditText field = fields.get(focused);
                field.requestFocus();
                field.setSelection(Math.min(field.length(), Math.max(0, state.getInt("selection"))));
                if (state.getBoolean("keyboard")) showKeyboard(field);
            }
            scroll.post(() -> scroll.scrollTo(0, state.getInt("scroll")));
        } else if (!profile) {
            showKeyboard(nameField);
        }
        if (pendingPickerData != null) {
            handlePickerResult(pendingPickerRequest, pendingPickerData);
            pendingPickerData = null;
        }
    }

    private void addPortrait() {
        FrameLayout portrait = new FrameLayout(this);
        portrait.setBackground(shape(outline, 64, 0));
        portrait.setClipToOutline(true);
        portraitPlaceholder = new EditorIcon("person", TEXT);
        portraitPlaceholder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        portrait.addView(portraitPlaceholder, frame(MATCH, MATCH, Gravity.CENTER));
        portraitImage = new ImageView(this);
        portraitImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        portrait.addView(portraitImage, frame(MATCH, MATCH, Gravity.CENTER));
        TextView edit = text(getString(R.string.contact_editor_photo_action), 14, Color.WHITE, false);
        edit.setGravity(Gravity.CENTER);
        edit.setBackgroundColor(0x92000000);
        portrait.addView(edit, frame(MATCH, dp(24), Gravity.BOTTOM));
        portrait.setContentDescription(getString(R.string.contact_editor_edit_photo));
        portrait.setFocusable(true);
        portrait.setOnClickListener(view -> editPortrait());
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(124), dp(124));
        size.gravity = Gravity.CENTER_HORIZONTAL;
        size.topMargin = dp(1);
        size.bottomMargin = dp(37);
        content.addView(portrait, size);
        showPhoto();
    }

    private void showPhoto() {
        if (draft.photo == null) {
            portraitImage.setImageURI(draft.photoUri);
        } else if (draft.photo.length == 0) {
            portraitImage.setImageDrawable(null);
        } else {
            portraitImage.setImageBitmap(android.graphics.BitmapFactory.decodeByteArray(
                    draft.photo, 0, draft.photo.length));
        }
        portraitPlaceholder.setVisibility(portraitImage.getDrawable() == null ? View.VISIBLE : View.INVISIBLE);
    }

    private void editPortrait() {
        if (portraitImage.getDrawable() == null) {
            pickPhoto();
        } else {
            new AlertDialog.Builder(this).setTitle(R.string.contact_editor_edit_photo).setItems(
                    new CharSequence[]{getText(R.string.contact_editor_select_photo),
                            getText(R.string.contact_editor_remove_photo)}, (dialog, which) -> {
                        if (which == 0) pickPhoto();
                        else {
                            draft.photo = new byte[0];
                            showPhoto();
                            changed();
                        }
                    }).show();
        }
    }

    private void pickPhoto() {
        Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                .addCategory(Intent.CATEGORY_OPENABLE);
        launchPicker(open, PICK_PHOTO);
    }

    private void addNameDetail(int label, int type, String value, Consumer<String> setter) {
        divide(nameDetails);
        nameDetails.addView(edit(label, type, value, setter), new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void showNameDetails() {
        nameDetails.setVisibility(nameExpanded ? View.VISIBLE : View.GONE);
        nameArrow.setRotation(nameExpanded ? 180 : 0);
        nameArrow.setContentDescription(getString(nameExpanded ? R.string.contact_editor_collapse_name
                : R.string.contact_editor_expand_name));
    }

    private void showPhoneRows(ContactEditorData.Entry focus) {
        phoneRows.removeAllViews();
        boolean full = profile || draft.phones.size() > 1 || !draft.phones.get(0).value.isEmpty();
        for (ContactEditorData.Entry entry : draft.phones) {
            if (phoneRows.getChildCount() > 0) divide(phoneRows);
            LinearLayout line = row();
            phoneRows.addView(line, new LinearLayout.LayoutParams(MATCH, dp(61)));
            TextView type = text(phoneLabel(entry), 15, TEXT, false);
            type.setGravity(Gravity.CENTER);
            type.setPadding(dp(9), 0, dp(6), 0);
            type.setBackground(ripple(Color.TRANSPARENT, 24, 0));
            type.setOnClickListener(view -> pickType(entry, type));
            line.addView(type, new LinearLayout.LayoutParams(WRAP, dp(48)));
            type.setVisibility(full ? View.VISIBLE : View.GONE);
            View typeDivider = new View(this);
            typeDivider.setBackgroundColor(outline);
            line.addView(typeDivider, new LinearLayout.LayoutParams(dp(1), dp(13)));
            typeDivider.setVisibility(type.getVisibility());
            EditText number = edit(R.string.contact_editor_number, InputType.TYPE_CLASS_PHONE, entry.value, value -> {
                entry.value = value;
                if (!value.trim().isEmpty()) {
                    type.setVisibility(View.VISIBLE);
                    typeDivider.setVisibility(View.VISIBLE);
                    if (phoneRows.getTag() instanceof View) ((View) phoneRows.getTag()).setVisibility(View.VISIBLE);
                }
            });
            number.setTextColor(accent);
            line.addView(number, new LinearLayout.LayoutParams(0, MATCH, 1));
            if (draft.phones.size() > 1) {
                EditorIcon remove = new EditorIcon("minus", HINT);
                remove.setContentDescription(getString(R.string.contact_editor_remove_number));
                remove.setOnClickListener(view -> {
                    if (number.hasFocus()) hideKeyboardAndClearFocus();
                    animateLayout();
                    draft.phones.remove(entry);
                    showPhoneRows(null);
                    changed();
                });
                line.addView(remove, new LinearLayout.LayoutParams(dp(48), dp(48)));
            }
            if (entry == focus) {
                showKeyboard(number);
            }
        }
        LinearLayout add = column();
        phoneRows.addView(add);
        phoneRows.setTag(add);
        divide(add);
        LinearLayout addRow = action(add, getString(R.string.contact_editor_add_number), accent, view -> {
            animateLayout();
            ContactEditorData.Entry blank = new ContactEditorData.Entry("", Phone.TYPE_MOBILE);
            draft.phones.add(blank);
            showPhoneRows(blank);
        });
        EditorIcon plus = new EditorIcon("plus", background);
        plus.setBackground(shape(accent, 16, 0));
        plus.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(25), dp(25));
        size.rightMargin = dp(13);
        addRow.addView(plus, size);
        add.setVisibility(full ? View.VISIBLE : View.GONE);
    }

    private String phoneLabel(ContactEditorData.Entry entry) {
        return Phone.getTypeLabel(getResources(), entry.type, entry.label).toString() + " ▾";
    }

    private void pickType(ContactEditorData.Entry entry, TextView label) {
        int[] types = {Phone.TYPE_MOBILE, Phone.TYPE_HOME, Phone.TYPE_WORK, Phone.TYPE_MAIN, Phone.TYPE_OTHER,
                Phone.TYPE_CUSTOM};
        CharSequence[] labels = new CharSequence[types.length];
        int chosen = -1;
        for (int i = 0; i < types.length; i++) {
            labels[i] = types[i] == Phone.TYPE_CUSTOM ? getText(R.string.contact_editor_type_label)
                    : Phone.getTypeLabel(getResources(), types[i], "");
            if (types[i] == entry.type) chosen = i;
        }
        new AlertDialog.Builder(this).setTitle(R.string.contact_editor_number_type)
                .setSingleChoiceItems(labels, chosen, (dialog, which) -> {
                    dialog.dismiss();
                    if (types[which] == Phone.TYPE_CUSTOM) {
                        EditText custom = edit(R.string.contact_editor_type_label, WORDS, entry.label, null);
                        AlertDialog prompt = new AlertDialog.Builder(this).setTitle(R.string.contact_editor_type_label)
                                .setView(custom).setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(android.R.string.ok, (d, w) -> {
                                    String value = custom.getText().toString().trim();
                                    if (!value.isEmpty()) setType(entry, label, Phone.TYPE_CUSTOM, value);
                                }).create();
                        prompt.show();
                    } else setType(entry, label, types[which], "");
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void setType(ContactEditorData.Entry entry, TextView label, int type, String custom) {
        entry.type = type;
        entry.label = custom;
        label.setText(phoneLabel(entry));
        changed();
    }

    private void addEntries(int label, int inputType, List<ContactEditorData.Entry> entries, int defaultType) {
        LinearLayout card = card(extras);
        if (entries.isEmpty()) entries.add(new ContactEditorData.Entry("", defaultType));
        for (ContactEditorData.Entry entry : entries) {
            if (card.getChildCount() > 0) divide(card);
            card.addView(edit(label, inputType, entry.value, value -> entry.value = value));
        }
    }

    private void addBirthday() {
        if (draft.birthdays.isEmpty()) draft.birthdays.add(new ContactEditorData.Entry("", Event.TYPE_BIRTHDAY));
        LinearLayout card = card(extras);
        for (ContactEditorData.Entry birthday : draft.birthdays) {
            if (card.getChildCount() > 0) divide(card);
            LinearLayout row = action(card, birthdayLabel(birthday), birthday.value.isEmpty() ? HINT : TEXT,
                    view -> pickBirthday(birthday, (TextView) ((LinearLayout) view).getChildAt(0)));
            row.setContentDescription(getString(R.string.contact_editor_birthday));
        }
    }

    private String birthdayLabel(ContactEditorData.Entry birthday) {
        return birthday.value.isEmpty() ? getString(R.string.contact_editor_birthday) : birthday.value;
    }

    private void pickBirthday(ContactEditorData.Entry birthday, TextView label) {
        LocalDate date = LocalDate.now();
        if (!birthday.value.isEmpty()) {
            try {
                date = LocalDate.parse(birthday.value.startsWith("--") ? "2000-" + birthday.value.substring(2)
                        : birthday.value);
            } catch (DateTimeParseException ignored) {
                // Leave older provider values intact until a new date is picked.
            }
        }
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, day) -> {
            birthday.value = LocalDate.of(year, month + 1, day).toString();
            label.setText(birthdayLabel(birthday));
            label.setTextColor(TEXT);
            changed();
        }, date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
        picker.setButton(AlertDialog.BUTTON_NEUTRAL, getText(R.string.contact_editor_clear), (dialog, which) -> {
            birthday.value = "";
            label.setText(birthdayLabel(birthday));
            label.setTextColor(HINT);
            changed();
        });
        picker.show();
    }

    private void pickGroups() {
        if (draft.availableGroups.isEmpty()) {
            toast(R.string.contact_editor_no_groups);
            return;
        }
        CharSequence[] names = new CharSequence[draft.availableGroups.size()];
        boolean[] selected = new boolean[names.length];
        for (int i = 0; i < names.length; i++) {
            ContactEditorData.Group group = draft.availableGroups.get(i);
            names[i] = group.title;
            selected[i] = draft.groupIds.contains(group.id);
        }
        new AlertDialog.Builder(this).setTitle(R.string.contact_editor_groups)
                .setMultiChoiceItems(names, selected, (dialog, which, checked) -> selected[which] = checked)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    draft.groupIds.clear();
                    for (int i = 0; i < names.length; i++) {
                        if (selected[i]) draft.groupIds.add(draft.availableGroups.get(i).id);
                    }
                    changed();
                }).show();
    }

    private void addRingtone() {
        LinearLayout row = action(card(extras), getString(R.string.contact_editor_ringtone), TEXT,
                view -> pickRingtone());
        ringtoneValue = text("", 15, HINT, false);
        ringtoneValue.setMaxWidth(dp(135));
        ringtoneValue.setSingleLine();
        ringtoneValue.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(ringtoneValue, new LinearLayout.LayoutParams(WRAP, MATCH));
        EditorIcon arrow = new EditorIcon("right", HINT);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(34), dp(42)));
        updateRingtoneLabel();
    }

    private void updateRingtoneLabel() {
        if (draft.ringtone == null) {
            ringtoneValue.setText(R.string.contact_editor_default);
        } else if (draft.ringtone.isEmpty()) {
            ringtoneValue.setText(R.string.contact_editor_silent);
        } else {
            String selected = draft.ringtone;
            ringtoneValue.setText(R.string.contact_editor_ringtone);
            CompletableFuture.supplyAsync(() -> {
                Ringtone tone = RingtoneManager.getRingtone(getApplicationContext(), Uri.parse(selected));
                return tone == null ? null : tone.getTitle(getApplicationContext());
            }, IO).thenAccept(title -> runOnUiThread(() -> {
                if (!isDestroyed() && selected.equals(draft.ringtone) && title != null) ringtoneValue.setText(title);
            }));
        }
    }

    private void pickRingtone() {
        Uri current = draft.ringtone == null ? RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                : draft.ringtone.isEmpty() ? null : Uri.parse(draft.ringtone);
        launchPicker(new Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, current), PICK_RINGTONE);
    }

    private void launchPicker(Intent intent, int request) {
        try {
            startActivityForResult(intent, request);
        } catch (android.content.ActivityNotFoundException error) {
            toast(R.string.no_external_app);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (!loaded) {
            pendingPickerRequest = request;
            pendingPickerData = data;
            return;
        }
        handlePickerResult(request, data);
    }

    private void handlePickerResult(int request, Intent data) {
        if (request == PICK_RINGTONE) {
            Uri uri = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            draft.ringtone = uri == null ? "" : RingtoneManager.isDefault(uri) ? null : uri.toString();
            updateRingtoneLabel();
            changed();
        } else if (request == PICK_PHOTO && data.getData() != null) {
            try {
                Bitmap image = ImageDecoder.decodeBitmap(
                        ImageDecoder.createSource(getContentResolver(), data.getData()), (decoder, info, source) -> {
                            int width = info.getSize().getWidth();
                            int height = info.getSize().getHeight();
                            float scale = Math.min(1f, 320f / Math.max(width, height));
                            decoder.setTargetSize(Math.max(1, Math.round(scale * width)),
                                    Math.max(1, Math.round(scale * height)));
                            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        });
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try {
                    if (!image.compress(Bitmap.CompressFormat.JPEG, 90, bytes)) {
                        throw new IOException("Could not encode contact photo");
                    }
                } finally {
                    image.recycle();
                }
                draft.photo = bytes.toByteArray();
                showPhoto();
                changed();
            } catch (IOException | RuntimeException error) {
                toast(R.string.contact_editor_photo_failed);
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("loaded", loaded);
        if (!loaded) return;
        state.putBoolean("nameExpanded", nameExpanded);
        state.putBoolean("moreExpanded", moreExpanded);
        state.putBoolean("dirty", dirty);
        state.putBoolean("keyboard", keyboardVisible);
        state.putInt("scroll", scroll.getScrollY());
        ArrayList<EditText> fields = new ArrayList<>();
        collectFields(content, fields);
        state.putInt("focus", fields.indexOf(getCurrentFocus()));
        if (getCurrentFocus() instanceof EditText) {
            state.putInt("selection", ((EditText) getCurrentFocus()).getSelectionStart());
        }
        state.putString("name", draft.name);
        state.putString("company", draft.company);
        state.putString("title", draft.title);
        state.putString("note", draft.note);
        state.putString("ringtone", draft.ringtone);
        state.putByteArray("photo", draft.photo);
        state.putLongArray("groups", draft.groupIds.stream().mapToLong(Long::longValue).toArray());
        storeEntries(state, "phones", draft.phones);
        storeEntries(state, "emails", draft.emails);
        storeEntries(state, "websites", draft.websites);
        storeEntries(state, "socials", draft.socials);
        storeEntries(state, "addresses", draft.addresses);
        storeEntries(state, "birthdays", draft.birthdays);
        storeEntries(state, "relationships", draft.relationships);
    }

    private static void collectFields(View view, List<EditText> fields) {
        if (view instanceof EditText) {
            fields.add((EditText) view);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectFields(group.getChildAt(i), fields);
        }
    }

    private void restoreDraft(Bundle state) {
        draft.name = state.getString("name", "");
        draft.company = state.getString("company", "");
        draft.title = state.getString("title", "");
        draft.note = state.getString("note", "");
        draft.ringtone = state.getString("ringtone");
        draft.photo = state.getByteArray("photo");
        draft.groupIds.clear();
        long[] groups = state.getLongArray("groups");
        if (groups != null) for (long id : groups) draft.groupIds.add(id);
        restoreEntries(state, "phones", draft.phones);
        restoreEntries(state, "emails", draft.emails);
        restoreEntries(state, "websites", draft.websites);
        restoreEntries(state, "socials", draft.socials);
        restoreEntries(state, "addresses", draft.addresses);
        restoreEntries(state, "birthdays", draft.birthdays);
        restoreEntries(state, "relationships", draft.relationships);
    }

    private static void storeEntries(Bundle state, String key, List<ContactEditorData.Entry> entries) {
        ArrayList<Bundle> stored = new ArrayList<>(entries.size());
        for (ContactEditorData.Entry entry : entries) {
            Bundle row = new Bundle();
            row.putLong("id", entry.id);
            row.putInt("type", entry.type);
            row.putString("value", entry.value);
            row.putString("label", entry.label);
            stored.add(row);
        }
        state.putParcelableArrayList(key, stored);
    }

    private static void restoreEntries(Bundle state, String key, List<ContactEditorData.Entry> entries) {
        ArrayList<Bundle> stored = state.getParcelableArrayList(key);
        if (stored == null) return;
        entries.clear();
        for (Bundle row : stored) entries.add(new ContactEditorData.Entry(row.getLong("id"),
                row.getString("value", ""), row.getInt("type"), row.getString("label", "")));
    }

    private void changed() {
        dirty = true;
        updateSave();
    }

    private void updateSave() {
        boolean enabled = loaded && saving == null && (draft.hasData() || profile && dirty && draft.hasProfile());
        saveButton.setEnabled(enabled);
        saveButton.setAlpha(enabled ? 1f : .38f);
    }

    private void save() {
        if (!saveButton.isEnabled()) return;
        hideKeyboardAndClearFocus();
        ContactEditorData.Draft snapshot = draft;
        saving = CompletableFuture.supplyAsync(() -> {
            try {
                return ContactEditorData.save(getApplicationContext(), snapshot);
            } catch (Exception error) {
                throw new CompletionException(error);
            }
        }, IO);
        watchSave();
    }

    private void watchSave() {
        if (saving == null) return;
        content.setVisibility(View.INVISIBLE);
        updateSave();
        saving.whenComplete((uri, error) -> runOnUiThread(() -> {
            if (isDestroyed() || isFinishing()) return;
            saving = null;
            if (error != null) {
                content.setVisibility(View.VISIBLE);
                updateSave();
                android.util.Log.w("ContactEditor", "Contact provider save failed", error);
                toast(R.string.contact_editor_save_failed);
                return;
            }
            setResult(RESULT_OK, new Intent().setData(uri));
            finish();
        }));
    }

    @Override public void onBackPressed() {
        closeEditor();
    }

    private void closeEditor() {
        if (saving != null) return;
        if (!dirty) finish();
        else new AlertDialog.Builder(this).setTitle(R.string.contact_editor_discard_title)
                .setNegativeButton(R.string.contact_editor_keep_editing, null)
                .setPositiveButton(R.string.contact_editor_discard, (dialog, which) -> finish()).show();
    }

    private void hideKeyboardAndClearFocus() {
        View focused = getCurrentFocus();
        if (focused != null) keyboard().hideSoftInputFromWindow(focused.getWindowToken(), 0);
        content.requestFocus();
    }

    private void showKeyboard(EditText field) {
        field.requestFocus();
        field.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && field.hasFocus()) {
                keyboard().showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 220);
    }

    private InputMethodManager keyboard() {
        return getSystemService(InputMethodManager.class);
    }

    private void animateLayout() {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        AutoTransition transition = new AutoTransition();
        transition.setDuration(200);
        transition.setInterpolator(new PathInterpolator(.2f, .8f, .2f, 1f));
        TransitionManager.beginDelayedTransition(content, transition);
    }

    private EditText edit(int label, int type, String value, Consumer<String> change) {
        EditText field = new EditText(this);
        field.setHint(label);
        field.setTextColor(TEXT);
        field.setHintTextColor(HINT);
        field.setTextSize(17);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setInputType(type);
        field.setSingleLine((type & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0);
        field.setBackground(null);
        field.setIncludeFontPadding(false);
        field.setMinHeight(dp(59));
        field.setPadding(dp(12), dp(10), dp(12), dp(10));
        field.setText(value);
        if (change != null) {
            field.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    change.accept(s.toString());
                    changed();
                }
                @Override public void afterTextChanged(Editable s) {}
            });
        }
        return field;
    }

    private LinearLayout action(LinearLayout card, String label, int color, View.OnClickListener listener) {
        LinearLayout row = row();
        row.setMinimumHeight(dp(60));
        card.addView(row, new LinearLayout.LayoutParams(MATCH, dp(60)));
        TextView caption = text(label, 17, color, false);
        caption.setPadding(dp(12), 0, dp(6), 0);
        row.addView(caption, new LinearLayout.LayoutParams(0, MATCH, 1));
        row.setContentDescription(label);
        row.setFocusable(true);
        row.setOnClickListener(listener);
        return row;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = column();
        card.setBackground(shape(raised, 20, 0));
        card.setClipToOutline(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.bottomMargin = dp(12);
        parent.addView(card, params);
        return card;
    }

    private void divide(LinearLayout column) {
        View divider = new View(this);
        divider.setBackgroundColor(outline);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, 1);
        params.setMargins(dp(12), 0, dp(12), 0);
        column.addView(divider, params);
    }

    private TextView text(String label, int sp, int color, boolean strong) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setTextColor(color);
        text.setTextSize(sp);
        if (strong) text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }

    private EditorIcon button(String icon, int label) {
        EditorIcon button = new EditorIcon(icon, TEXT);
        button.setContentDescription(getString(label));
        button.setFocusable(true);
        button.setBackground(ripple(surface, 23, outline));
        return button;
    }

    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (stroke != 0) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private RippleDrawable ripple(int color, int radius, int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(0x24ffffff), shape(color, radius, stroke),
                shape(Color.WHITE, radius, 0));
    }

    private FrameLayout.LayoutParams frame(int width, int height, int gravity) {
        return new FrameLayout.LayoutParams(width, height, gravity);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(int message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private static final class Retained {
        final ContactEditorData.Draft draft;
        final CompletableFuture<Uri> saving;

        Retained(ContactEditorData.Draft draft, CompletableFuture<Uri> saving) {
            this.draft = draft;
            this.saving = saving;
        }
    }

    private final class EditorIcon extends View {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String icon;

        EditorIcon(String icon, int color) {
            super(ContactEditorActivity.this);
            this.icon = icon;
            pen.setColor(color);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeWidth(dp(1.5f));
        }

        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f;
            float y = getHeight() / 2f;
            int size = dp(6);
            switch (icon) {
                case "person":
                    canvas.drawCircle(x, getHeight() * .40f, getWidth() * .17f, pen);
                    canvas.drawOval(x - getWidth() * .34f, getHeight() * .65f,
                            x + getWidth() * .34f, getHeight() * 1.17f, pen);
                    break;
                case "close":
                    canvas.drawLine(x - size, y - size, x + size, y + size, pen);
                    canvas.drawLine(x - size, y + size, x + size, y - size, pen);
                    break;
                case "save":
                    canvas.drawLine(x - dp(9), y - dp(1), x - dp(3), y + dp(5), pen);
                    canvas.drawLine(x - dp(3), y + dp(5), x + dp(9), y - dp(7), pen);
                    break;
                case "down":
                    canvas.drawLine(x - size, y - dp(3), x, y + dp(3), pen);
                    canvas.drawLine(x, y + dp(3), x + size, y - dp(3), pen);
                    break;
                case "right":
                    canvas.drawLine(x - dp(2), y - size, x + dp(3), y, pen);
                    canvas.drawLine(x + dp(3), y, x - dp(2), y + size, pen);
                    break;
                case "plus":
                    canvas.drawLine(x, y - size, x, y + size, pen);
                    // fall through
                case "minus":
                    canvas.drawLine(x - size, y, x + size, y, pen);
                    break;
            }
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            if (isClickable()) info.setClassName(android.widget.Button.class.getName());
        }
    }
}
