# ics-openvpn talks to its VPN process over AIDL and reads its profile classes by reflection;
# the openvpn module's consumer rules keep those. Nothing else in the app needs keeping.

# Play's in-app review library points at an annotation that isn't shipped; it isn't needed at run time.
-dontwarn com.google.android.gms.common.annotation.NoNullnessRewrite

# Ads build: Google's ads library brings WorkManager 2.7 (Room 2.2), which creates its database by
# reflection (WorkDatabase_Impl). R8 removes that class's constructor and the app crashes at launch
# ("Failed to create an instance of androidx.work.impl.WorkDatabase"); seen in Marriage Points.
# Keep every Room database. No effect on the plain build, which has no Room.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
