/*
 * Copyright (C) 2026 The KleeUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.kleeui.phone;

import android.animation.ValueAnimator;
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.PathInterpolator;

import java.util.function.IntConsumer;

final class PhoneDock extends ViewGroup {
    private static final String ENABLED_SETTING = "klee_liquid_glass_enabled";
    private static final String STRENGTH_SETTING = "klee_liquid_glass_strength";
    private static final String[] ICONS = {"phone", "contacts", "star"};
    private static final int LIGHT = 0xfff3f3f3;
    private static final String REFRACTION =
            "uniform shader image;\n"
            + "uniform float2 size;\n"
            + "uniform float gutter;\n"
            + "uniform float depth;\n"
            + "uniform float shift;\n"
            + "half4 main(float2 p) {\n"
            + "    float2 offset = p - gutter - size * 0.5;\n"
            + "    float radius = size.y * 0.5;\n"
            + "    float2 spine = float2(size.x * 0.5 - radius, 0.0);\n"
            + "    float2 normal = offset - clamp(offset, -spine, spine);\n"
            + "    float distance = length(normal);\n"
            + "    float rim = smoothstep(radius - depth, radius, distance);\n"
            + "    return image.eval(p - shift * rim * rim * normal / max(distance, 0.01));\n"
            + "}\n";

    private final float density;
    private final int accent;
    private final int background;
    private final int surface;
    private final int raisedSurface;
    private final int gutter;
    private final IntConsumer listener;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF capsule = new RectF();
    private final RectF rim = new RectF();
    private final RectF highlight = new RectF();
    private final Path clip = new Path();
    private final Matrix lightPosition = new Matrix();
    private final RadialGradient light = new RadialGradient(0, 0, 1,
            new int[]{0xd9ffffff, 0x62ffffff, 0x06ffffff, 0x00ffffff},
            new float[]{0f, 0.31f, 0.83f, 1f}, Shader.TileMode.CLAMP);
    private final RenderNode sample = new RenderNode("Phone dock backdrop");
    private final int[] sourceOrigin = new int[2];
    private final int[] dockOrigin = new int[2];
    private final ContentObserver settingsObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) {
            refreshSettings();
        }
    };
    private final ViewTreeObserver.OnPreDrawListener backdropListener = this::recordBackdrop;

    private View backdrop;
    private ViewTreeObserver observer;
    private Shader baseShade;
    private Shader borderShade;
    private ValueAnimator animation;
    private int selected;
    private int activePointer = MotionEvent.INVALID_POINTER_ID;
    private float spotlightX;
    private float pressure;
    private boolean glass = true;
    private boolean strong;
    private boolean hasEffect;

    PhoneDock(Context context, String[] labels, IntConsumer listener) {
        super(context);
        this.listener = listener;
        accent = context.getColor(R.color.phone_accent);
        background = context.getColor(R.color.phone_background);
        surface = context.getColor(R.color.phone_surface);
        raisedSurface = context.getColor(R.color.phone_surface_high);
        density = getResources().getDisplayMetrics().density;
        gutter = Math.round(dp(16));
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        for (int i = 0; i < ICONS.length; i++) {
            Tab tab = new Tab(context, labels[i], ICONS[i]);
            int index = i;
            tab.setOnClickListener(view -> selectFromInput(index));
            addView(tab);
        }
        getChildAt(0).setSelected(true);
    }

    void setSelected(int index) {
        if (index < 0 || index >= getChildCount() || index == selected) return;
        getChildAt(selected).setSelected(false);
        selected = index;
        getChildAt(selected).setSelected(true);
        getChildAt(selected).invalidate();
        if (activePointer == MotionEvent.INVALID_POINTER_ID) animateTo(tabCenter(selected), 0f, 260);
    }

    /** The backdrop must exclude the dock from its view hierarchy. */
    void setBackdrop(View source) {
        if (backdrop == source) return;
        backdrop = source;
        sample.discardDisplayList();
        updateObserver();
        invalidate();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(Math.round(dp(228)), widthMeasureSpec);
        int height = resolveSize(Math.round(dp(54)), heightMeasureSpec);
        setMeasuredDimension(width, height);
        for (int i = 0; i < getChildCount(); i++) {
            int itemWidth = width * (i + 1) / getChildCount() - width * i / getChildCount();
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(itemWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        }
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int offset = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            child.layout(offset, 0, offset + child.getMeasuredWidth(), child.getMeasuredHeight());
            offset += child.getMeasuredWidth();
        }
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        capsule.set(0, 0, width, height);
        clip.reset();
        clip.addRoundRect(capsule, height / 2f, height / 2f, Path.Direction.CW);
        stopAnimation();
        spotlightX = tabCenter(selected);
        pressure = 0f;
        sample.discardDisplayList();
        hasEffect = false;
        updateMaterial();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ContentResolver resolver = getContext().getContentResolver();
        resolver.registerContentObserver(Settings.System.getUriFor(ENABLED_SETTING), false, settingsObserver);
        resolver.registerContentObserver(Settings.System.getUriFor(STRENGTH_SETTING), false, settingsObserver);
        refreshSettings();
    }

    @Override protected void onDetachedFromWindow() {
        getContext().getContentResolver().unregisterContentObserver(settingsObserver);
        removeBackdropListener();
        sample.discardDisplayList();
        stopAnimation();
        activePointer = MotionEvent.INVALID_POINTER_ID;
        spotlightX = tabCenter(selected);
        pressure = 0f;
        super.onDetachedFromWindow();
    }

    private void refreshSettings() {
        ContentResolver resolver = getContext().getContentResolver();
        boolean newGlass = Settings.System.getInt(resolver, ENABLED_SETTING, 1) == 1;
        boolean newStrong = Settings.System.getInt(resolver, STRENGTH_SETTING, 1) == 2;
        if (glass != newGlass || strong != newStrong) {
            glass = newGlass;
            strong = newStrong;
            sample.discardDisplayList();
            hasEffect = false;
            updateMaterial();
            invalidate();
        }
        updateObserver();
    }

    private void updateObserver() {
        if (Build.VERSION.SDK_INT >= 31 && glass && backdrop != null && isAttachedToWindow()) {
            if (observer == null) {
                observer = getViewTreeObserver();
                observer.addOnPreDrawListener(backdropListener);
            }
        } else {
            removeBackdropListener();
        }
    }

    private void removeBackdropListener() {
        if (observer != null) {
            if (observer.isAlive()) observer.removeOnPreDrawListener(backdropListener);
            observer = null;
        }
    }

    private void updateMaterial() {
        float width = getWidth();
        float height = getHeight();
        if (width <= 0 || height <= 0) return;
        int top = withAlpha(raisedSurface, strong ? 0x95 : 0xc3);
        int bottom = withAlpha(surface, strong ? 0xab : 0xd9);
        baseShade = new LinearGradient(0f, 0f, 0f, height, top, bottom, Shader.TileMode.CLAMP);
        borderShade = new LinearGradient(0, 0, width, height, strong
                ? new int[]{0xa0ffffff, 0x26ffffff, 0x6cffffff}
                : new int[]{0x48ffffff, 0x09ffffff, 0x30ffffff},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
    }

    private boolean recordBackdrop() {
        if (Build.VERSION.SDK_INT < 31 || backdrop == null || getWidth() == 0 || getHeight() == 0
                || !isShown() || !isHardwareAccelerated() || !backdrop.isShown()) {
            if (sample.hasDisplayList()) {
                sample.discardDisplayList();
                invalidate();
            }
            return true;
        }
        if (!hasEffect) {
            sample.setPosition(0, 0, getWidth() + 2 * gutter, getHeight() + 2 * gutter);
            sample.setRenderEffect(backdropEffect());
            hasEffect = true;
        }
        backdrop.getLocationInWindow(sourceOrigin);
        getLocationInWindow(dockOrigin);
        boolean firstSample = !sample.hasDisplayList();
        RecordingCanvas canvas = sample.beginRecording();
        try {
            canvas.drawColor(background);
            canvas.translate(sourceOrigin[0] - dockOrigin[0] + gutter,
                    sourceOrigin[1] - dockOrigin[1] + gutter);
            canvas.clipRect(0, 0, backdrop.getWidth(), backdrop.getHeight());
            backdrop.draw(canvas);
        } finally {
            sample.endRecording();
        }
        // Once attached to the dock's display list, the RenderNode updates during the same frame.
        if (firstSample) invalidate();
        return true;
    }

    private RenderEffect backdropEffect() {
        float radius = dp(strong ? 5f : 8f);
        RenderEffect blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP);
        if (Build.VERSION.SDK_INT < 33) return blur;
        try {
            RuntimeShader shader = new RuntimeShader(REFRACTION);
            shader.setFloatUniform("size", getWidth(), getHeight());
            shader.setFloatUniform("gutter", gutter);
            shader.setFloatUniform("depth", dp(strong ? 13f : 8f));
            shader.setFloatUniform("shift", dp(strong ? 10f : 4f));
            return RenderEffect.createChainEffect(
                    RenderEffect.createRuntimeShaderEffect(shader, "image"), blur);
        } catch (IllegalArgumentException | IllegalStateException unsupported) {
            return blur;
        }
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        float radius = capsule.height() / 2f;
        boolean live = glass && canvas.isHardwareAccelerated() && sample.hasDisplayList();
        int save = canvas.save();
        canvas.clipPath(clip);
        if (live) {
            int translated = canvas.save();
            canvas.translate(-gutter, -gutter);
            canvas.drawRenderNode(sample);
            canvas.restoreToCount(translated);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(live ? Color.WHITE : surface);
        paint.setShader(live ? baseShade : null);
        canvas.drawRoundRect(capsule, radius, radius, paint);
        paint.setShader(null);

        float pressureWidth = dp((strong ? 8f : 5f) * pressure);
        float width = getWidth() / (float) getChildCount() - dp(8) + pressureWidth;
        float inset = dp(4f - 1.2f * pressure);
        highlight.set(spotlightX - width / 2f, inset, spotlightX + width / 2f, capsule.bottom - inset);
        paint.setColor(withAlpha(accent, (int) (12 + pressure * (glass ? 19 : 13))));
        float rounding = highlight.height() / 2f;
        canvas.drawRoundRect(highlight, rounding, rounding, paint);
        if (glass && pressure > 0f) {
            lightPosition.setScale(width * (strong ? 0.95f : 0.8f), radius * 1.64f);
            lightPosition.postTranslate(spotlightX, capsule.centerY() + dp(4));
            light.setLocalMatrix(lightPosition);
            paint.setColor(Color.WHITE);
            paint.setAlpha(Math.round(pressure * (strong ? 245f : 203f)));
            paint.setShader(light);
            canvas.drawRect(capsule, paint);
            paint.setShader(null);
        }

        float stroke = Math.max(1f, dp(strong && glass ? 1f : 0.75f));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(glass ? Color.WHITE : 0x3cffffff);
        paint.setShader(glass ? borderShade : null);
        rim.set(capsule);
        rim.inset(stroke / 2f, stroke / 2f);
        canvas.drawRoundRect(rim, rim.height() / 2f, rim.height() / 2f, paint);
        paint.setShader(null);
        canvas.restoreToCount(save);
        super.dispatchDraw(canvas);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                activePointer = event.getPointerId(0);
                spotlightX = clampToTabs(event.getX());
                animateTo(spotlightX, 1f, 135);
                return true;
            case MotionEvent.ACTION_MOVE:
                int activeIndex = event.findPointerIndex(activePointer);
                if (activeIndex >= 0) {
                    spotlightX = clampToTabs(event.getX(activeIndex));
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                int pointerIndex = event.getActionIndex();
                if (event.getPointerId(pointerIndex) != activePointer) return true;
                int replacement = pointerIndex == 0 ? 1 : 0;
                activePointer = event.getPointerId(replacement);
                spotlightX = clampToTabs(event.getX(replacement));
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                activePointer = MotionEvent.INVALID_POINTER_ID;
                float x = event.getX();
                float y = event.getY();
                if (x >= -dp(16) && x <= getWidth() + dp(16)
                        && y >= -dp(16) && y <= getHeight() + dp(16)) {
                    int index = Math.min(getChildCount() - 1,
                            Math.max(0, (int) (x * getChildCount() / getWidth())));
                    getChildAt(index).performClick();
                } else {
                    animateTo(tabCenter(selected), 0f, 225);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                activePointer = MotionEvent.INVALID_POINTER_ID;
                animateTo(tabCenter(selected), 0f, 225);
                return true;
            default:
                return true;
        }
    }

    private void selectFromInput(int index) {
        if (index != selected) {
            setSelected(index);
            listener.accept(index);
        } else {
            animateTo(tabCenter(index), 0f, 225);
        }
    }

    private void animateTo(float targetX, float targetPressure, long duration) {
        stopAnimation();
        float startX = spotlightX;
        float startPressure = pressure;
        animation = ValueAnimator.ofFloat(0f, 1f);
        animation.setDuration(duration);
        animation.setInterpolator(new PathInterpolator(0.18f, 0.77f, 0.28f, 1f));
        animation.addUpdateListener(animator -> {
            float progress = (float) animator.getAnimatedValue();
            if (activePointer == MotionEvent.INVALID_POINTER_ID) spotlightX = startX + (targetX - startX) * progress;
            pressure = startPressure + (targetPressure - startPressure) * progress;
            invalidate();
        });
        animation.start();
    }

    private void stopAnimation() {
        if (animation != null) {
            animation.cancel();
            animation = null;
        }
    }

    private float tabCenter(int index) {
        return getWidth() * (index + 0.5f) / getChildCount();
    }

    private float clampToTabs(float x) {
        return Math.max(tabCenter(0), Math.min(x, tabCenter(getChildCount() - 1)));
    }

    private float dp(float size) {
        return density * size;
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private final class Tab extends View {
        private final String label;
        private final String icon;
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF iconBounds = new RectF();
        private CharSequence visibleLabel;

        private Tab(Context context, String label, String icon) {
            super(context);
            this.label = label;
            this.icon = icon;
            setContentDescription(label);
            setFocusable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(dp(10));
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            float center = width / 2f;
            float top = height / 2f - dp(17);
            iconBounds.set(center - dp(10), top, center + dp(10), top + dp(20));
            visibleLabel = TextUtils.ellipsize(label, text, Math.max(0, width - dp(8)), TextUtils.TruncateAt.END);
        }

        @Override protected void onDraw(Canvas canvas) {
            int color = isSelected() ? accent : LIGHT;
            PhoneIcon.draw(canvas, icon, iconBounds, color);
            text.setColor(color);
            canvas.drawText(visibleLabel, 0, visibleLabel.length(), iconBounds.centerX(),
                    iconBounds.bottom + dp(12), text);
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Button");
            info.setSelected(isSelected());
        }
    }
}
