package android.app;

/** JVM-only test double; enough of ActivityOptions for MiStepDesktopLaunchBridge.abortCallerRemoteTransition. */
public class ActivityOptions {
    public Object remoteTransition;
    public Object remoteAnimationAdapter;

    public ActivityOptions() {}

    public static ActivityOptions fromBundle(android.os.Bundle bundle) {
        if (bundle == null) return null;
        Object o = bundle.getRawObject("options");
        return o instanceof ActivityOptions ? (ActivityOptions) o : null;
    }

    public Object getRemoteTransition() { return remoteTransition; }
    public Object getRemoteAnimationAdapter() { return remoteAnimationAdapter; }
}
