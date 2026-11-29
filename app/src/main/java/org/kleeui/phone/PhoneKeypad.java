/*
 * Copyright (C) 2026 The KleeUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.kleeui.phone;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Consumer;

final class PhoneKeypad extends LinearLayout {
    private static final int INK = 0xfff1f2f3;
    private static final int SECONDARY = 0xffa5a8ac;
    private static final int GREEN = 0xff5aa654;
    private static final String KEYS = "123456789*0#";
    private static final String[] SUBTITLES = {
        "\u221e", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "(P)", "+", "(W)"
    };

    private final TextView numberView;
    private final View callButton;
    private final View deleteButton;
    private final int accent;
    private String number = "";
    private Runnable numberChanged;

    PhoneKeypad(Context context, Runnable close, Consumer<String> dial) {
        super(context);
        accent = context.getColor(R.color.phone_accent);
        setOrientation(VERTICAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        GradientDrawable sheet = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{context.getColor(R.color.phone_surface), context.getColor(R.color.phone_background)});
        int radius = dp(32);
        sheet.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        setBackground(sheet);
        setPadding(0, dp(16), 0, 0);

        ScrollView scrollingKeys = new ScrollView(context);
        scrollingKeys.setVerticalScrollBarEnabled(false);
        scrollingKeys.setOverScrollMode(OVER_SCROLL_NEVER);
        addView(scrollingKeys, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout keys = new LinearLayout(context);
        keys.setOrientation(VERTICAL);
        keys.setPadding(dp(16), 0, dp(16), 0);
        scrollingKeys.addView(keys, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        numberView = label(INK);
        numberView.setGravity(Gravity.CENTER);
        numberView.setSingleLine(true);
        numberView.setEllipsize(TextUtils.TruncateAt.START);
        numberView.setAutoSizeTextTypeUniformWithConfiguration(16, 32, 1, TypedValue.COMPLEX_UNIT_SP);
        numberView.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        numberView.setVisibility(GONE);
        keys.addView(numberView, new LayoutParams(LayoutParams.MATCH_PARENT, dp(52)));

        for (int start = 0; start < KEYS.length(); start += 3) {
            LinearLayout row = new LinearLayout(context);
            keys.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, dp(58)));
            for (int column = start; column < start + 3; column++) {
                row.addView(digit(context, KEYS.charAt(column), SUBTITLES[column]), new LayoutParams(0, -1, 1f));
            }
        }

        LinearLayout actions = new LinearLayout(context);
        actions.setPadding(dp(16), 0, dp(16), 0);
        LayoutParams actionsSize = new LayoutParams(LayoutParams.MATCH_PARENT, dp(54));
        actionsSize.topMargin = dp(3);
        addView(actions, actionsSize);
        View closeButton = iconAction("keypad", R.string.keypad_close, 24, accent, false);
        closeButton.setOnClickListener(view -> close.run());
        addAction(actions, closeButton, 48);
        callButton = iconAction("phone", R.string.call_phone, 29, Color.WHITE, true);
        callButton.setOnClickListener(view -> {
            if (!number.isEmpty()) dial.accept(number);
        });
        callButton.setEnabled(false);
        addAction(actions, callButton, 54);
        deleteButton = iconAction("backspace", R.string.keypad_delete, 23, SECONDARY, false);
        deleteButton.setEnabled(false);
        deleteButton.setOnClickListener(view -> {
            if (!number.isEmpty()) setNumber(number.substring(0, number.offsetByCodePoints(number.length(), -1)));
        });
        deleteButton.setOnLongClickListener(view -> {
            setNumber("");
            return true;
        });
        addAction(actions, deleteButton, 48);
    }

    void setDockClearance(int pixels) {
        int clearance = Math.max(0, pixels);
        if (clearance != getPaddingBottom()) setPadding(0, getPaddingTop(), 0, clearance);
    }

    View getCallButton() {
        return callButton;
    }

    void setNumberChanged(Runnable listener) {
        numberChanged = listener;
    }

    void setNumber(String value) {
        String next = value == null ? "" : value;
        if (number.equals(next)) return;
        number = next;
        boolean hasNumber = !next.isEmpty();
        numberView.setText(next);
        numberView.setVisibility(hasNumber ? VISIBLE : GONE);
        callButton.setEnabled(hasNumber);
        deleteButton.setEnabled(hasNumber);
        if (numberChanged != null) numberChanged.run();
    }

    String getNumber() {
        return number;
    }

    private View digit(Context context, char value, String subtext) {
        LinearLayout button = new LinearLayout(context) {
            @Override public CharSequence getAccessibilityClassName() {
                return android.widget.Button.class.getName();
            }
        };
        button.setOrientation(VERTICAL);
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setContentDescription(Character.toString(value));
        button.setBackground(ripple(Color.TRANSPARENT, dp(24)));
        button.setOnClickListener(view -> setNumber(number + value));
        if (value == '0' || value == '*' || value == '#') {
            char longPressValue = value == '0' ? '+' : value == '*' ? ',' : ';';
            button.setOnLongClickListener(view -> {
                setNumber(number + longPressValue);
                return true;
            });
        }

        TextView glyph = label(INK);
        glyph.setText(value == '*' ? "\u2217" : Character.toString(value));
        glyph.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        glyph.setAutoSizeTextTypeUniformWithConfiguration(16, 26, 1, TypedValue.COMPLEX_UNIT_SP);
        glyph.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        button.addView(glyph, new LayoutParams(LayoutParams.MATCH_PARENT, dp(32)));

        TextView subtitle = label(SECONDARY);
        subtitle.setText(subtext);
        subtitle.setAutoSizeTextTypeUniformWithConfiguration(7, 10, 1, TypedValue.COMPLEX_UNIT_SP);
        subtitle.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        button.addView(subtitle, new LayoutParams(LayoutParams.MATCH_PARENT, dp(15)));
        return button;
    }

    private TextView label(int color) {
        TextView view = new TextView(getContext());
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setMaxLines(1);
        return view;
    }

    private void addAction(LinearLayout actions, View button, int size) {
        LinearLayout cell = new LinearLayout(getContext());
        cell.setGravity(Gravity.CENTER);
        cell.addView(button, new LayoutParams(dp(size), dp(size)));
        actions.addView(cell, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
    }

    private View iconAction(String icon, int label, int iconSize, int color, boolean green) {
        View view = new View(getContext()) {
            private final RectF bounds = new RectF();

            @Override protected void onDraw(Canvas canvas) {
                float half = dp(iconSize) / 2f;
                float x = getWidth() / 2f;
                float y = getHeight() / 2f;
                bounds.set(x - half, y - half, x + half, y + half);
                PhoneIcon.draw(canvas, icon, bounds, color);
            }

            @Override public CharSequence getAccessibilityClassName() {
                return android.widget.Button.class.getName();
            }
        };
        view.setBackground(ripple(green ? GREEN : Color.TRANSPARENT, dp(30)));
        view.setContentDescription(getResources().getString(label));
        view.setFocusable(true);
        return view;
    }

    private RippleDrawable ripple(int color, float radius) {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(color);
        fill.setCornerRadius(radius);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        int rippleColor = Color.argb(0x30, Color.red(accent), Color.green(accent), Color.blue(accent));
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), fill, mask);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
