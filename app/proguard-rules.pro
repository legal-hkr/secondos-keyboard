# The app's R8 rules (as the family's). The libraries (kotlinx.serialization) bring their own.

# Enum values are stored by name (DataStore settings): keep the names as written, whatever R8 makes of the classes around them.
-keepclassmembers enum sh.hnet.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Stack traces stay readable enough to report
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
