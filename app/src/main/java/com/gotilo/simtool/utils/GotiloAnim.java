package com.gotilo.simtool.utils;

import android.view.View;
import android.view.animation.AnimationUtils;
import android.view.animation.OvershootInterpolator;

import com.gotilo.simtool.R;

/**
 * Optional extra animations for the GotiLo theme.
 * Everything else (screen transitions, card entrances, button press effects)
 * already works from XML with no code.
 */
public final class GotiloAnim {

    private GotiloAnim() {
        // Prevent instantiation
    }

    /** Shake a view, e.g. the PIN dots after a wrong PIN: GotiloAnim.shake(dotsContainer); */
    public static void shake(View view) {
        if (view == null) return;
        view.startAnimation(AnimationUtils.loadAnimation(view.getContext(), R.anim.shake));
    }

    /** Gentle endless "breathing" for live status pills/badges. Call stopPulse() to end it. */
    public static void pulse(View view) {
        if (view == null) return;
        view.startAnimation(AnimationUtils.loadAnimation(view.getContext(), R.anim.pulse));
    }

    public static void stopPulse(View view) {
        if (view == null) return;
        view.clearAnimation();
    }

    /** Pop a view in (e.g. a status chip whose text just changed to ON). */
    public static void popIn(View view) {
        if (view == null) return;
        view.setScaleX(0.85f);
        view.setScaleY(0.85f);
        view.setAlpha(0f);
        view.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(320)
                .setInterpolator(new OvershootInterpolator(2f))
                .start();
    }

    /** Fill-in bounce for a PIN dot when a digit is entered. */
    public static void dotTap(View view) {
        if (view == null) return;
        view.animate().cancel();
        view.setScaleX(1.35f);
        view.setScaleY(1.35f);
        view.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(220)
                .setInterpolator(new OvershootInterpolator(3f))
                .start();
    }
}