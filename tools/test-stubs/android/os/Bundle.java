package android.os;

/** JVM-only test double (shadows android.jar at runtime) used by DesktopLaunchBridgeAbortTest. */
public class Bundle {
    private final java.util.HashMap<String, Object> values = new java.util.HashMap<>();

    public Bundle() {}
    public Bundle(Bundle other) { if (other != null) values.putAll(other.values); }

    /** Test-only helper (not part of Android Bundle API). */
    public void putObject(String key, Object value) { values.put(key, value); }
    public Object getRawObject(String key) { return values.get(key); }
    public Object get(String key) { return values.get(key); }
    public void putString(String key, String value) { values.put(key, value); }
    public String getString(String key) { return (String) values.get(key); }
}
