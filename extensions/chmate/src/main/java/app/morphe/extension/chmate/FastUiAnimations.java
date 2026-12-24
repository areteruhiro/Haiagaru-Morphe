package app.morphe.extension.chmate;

/** Lets users skip the slow native Compose transitions in ChMate 242. */
public final class FastUiAnimations {
    public static final String KEY = "skipSlowUiAnimations";

    public static boolean enabled() {
        return FeatureSwitches.enabled(KEY, true);
    }

    /** Native fragments on older builds use View animations for the same transitions. */
    public static android.view.animation.Animation animation() {
        if (!enabled()) return null;
        android.view.animation.Animation animation = new android.view.animation.Animation() {};
        animation.setDuration(0);
        return animation;
    }

    private FastUiAnimations() { }
}
