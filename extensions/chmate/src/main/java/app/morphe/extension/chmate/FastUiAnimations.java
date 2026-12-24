package app.morphe.extension.chmate;

/** Lets users skip the slow native Compose transitions in ChMate 242. */
public final class FastUiAnimations {
    public static final String KEY = "skipSlowUiAnimations";

    public static boolean enabled() {
        return FeatureSwitches.enabled(KEY, true);
    }

    private FastUiAnimations() { }
}
