# Health Connect record class names stay readable in a stack trace and a log;
# the reflection Health Connect itself needs is covered by the consumer rules
# its AAR ships for androidx.health.platform.client.**.
-keepnames class androidx.health.connect.client.records.*Record

# A Huawei band's sync details name what stopped and why by class (a listener, an
# exception of the band's protocol); renamed, a tester's log reads "k72 stopped: lz1".
-keepnames class tech.mmarca.openwatch.devices.huawei.** extends java.lang.Throwable
-keepnames class * implements tech.mmarca.openwatch.devices.huawei.HuaweiBandListener

# kotlinx-coroutines-core ships its own consumer rules (META-INF/proguard/
# coroutines.pro) covering MainDispatcherFactory and CoroutineExceptionHandler;
# nothing to add here.

# Strip low-value release logs. Warnings and errors remain for operational failures.
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
    public static int i(...);
}
