# Cast: the OptionsProvider is created by class name from the manifest meta-data.
-keep class app.ftbtv.feature.mobile.cast.CastOptionsProvider { <init>(); *; }
# Mobile-only navigation routes are serializable.
-keep class app.ftbtv.feature.mobile.nav.** { *; }
