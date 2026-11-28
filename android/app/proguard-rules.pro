-keep class org.webrtc.** { *; }
-keep class org.jni_zero.** { *; }
-keep class kotlinx.serialization.** { *; }
-keep class com.google.mlkit.common.internal.CommonComponentRegistrar { *; }
-keep class com.google.mlkit.common.sdkinternal.SharedPrefManager { *; }
-keepclassmembers class com.opencloudgaming.opennow.** {
    @kotlinx.serialization.Serializable *;
}
-keepclassmembers class org.webrtc.audio.JavaAudioDeviceModule {
    public *** audioOutput;
}
-keepclassmembers class org.webrtc.audio.WebRtcAudioTrack {
    private android.media.AudioTrack audioTrack;
}
