# ics-openvpn talks to its VPN process over AIDL and reads its profile classes by reflection;
# the openvpn module's consumer rules keep those. Nothing else in the app needs keeping.

# Play's in-app review library points at an annotation that isn't shipped; it isn't needed at run time.
-dontwarn com.google.android.gms.common.annotation.NoNullnessRewrite
