# These SMBJ paths require desktop Java Kerberos, which TV never selects.
-dontwarn org.ietf.jgss.**

# SMBJ's MBassador listeners have no expression filters.
-dontwarn javax.el.**
-keepclassmembers class * {
    @net.engio.mbassy.listener.Handler <methods>;
}
