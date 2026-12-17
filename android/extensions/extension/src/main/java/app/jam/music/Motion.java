package app.jam.music;

import android.animation.Animator;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ContentResolver;
import android.provider.Settings;
import android.view.ViewPropertyAnimator;
import android.view.animation.Animation;

/**
 * Quicker animations for the ones Apple Music starts from its code. The patch puts these methods in the place of
 * Android's: the same arguments, a shorter time. The animations of its resources were shortened by the patch itself.
 */
public final class Motion {
    static final int DEFAULT = 40;
    /** Longer ones are spinners, the playing bars, a moving cover: they keep their pace. */
    private static final long LONGEST_MS = 900;

    private static volatile int percent = DEFAULT;

    private Motion() {}

    static void read() {
        percent = (int) Math.max(1, Math.min(100, Store.number("motion", DEFAULT)));
    }

    static int percent() {
        return percent;
    }

    static long shorter(long ms) {
        return ms <= 0 || ms > LONGEST_MS ? ms : Math.max(1, ms * percent / 100);
    }

    public static ValueAnimator setDuration(ValueAnimator animator, long ms) {
        return animator.setDuration(shorter(ms));
    }

    public static ObjectAnimator setDuration(ObjectAnimator animator, long ms) {
        return animator.setDuration(shorter(ms));
    }

    public static AnimatorSet setDuration(AnimatorSet animator, long ms) {
        return animator.setDuration(shorter(ms));
    }

    public static Animator setDuration(Animator animator, long ms) {
        return animator.setDuration(shorter(ms));
    }

    public static ViewPropertyAnimator setDuration(ViewPropertyAnimator animator, long ms) {
        return animator.setDuration(shorter(ms));
    }

    public static void setDuration(Animation animation, long ms) {
        animation.setDuration(shorter(ms));
    }

    /**
     * Compose asks Android how long animations should last: Jam's answer goes on top of the phone's. Its spinners follow
     * the same number, so it never goes under the usual choice.
     */
    public static float getFloat(ContentResolver resolver, String name, float fallback) {
        float value = Settings.Global.getFloat(resolver, name, fallback);
        return Settings.Global.ANIMATOR_DURATION_SCALE.equals(name) ? value * Math.max(percent, DEFAULT) / 100f : value;
    }
}
