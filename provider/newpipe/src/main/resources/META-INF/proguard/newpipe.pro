-keep class org.schabi.newpipe.extractor.NewPipe { *; }
-keep class org.schabi.newpipe.extractor.ServiceList { *; }

-keep class org.schabi.newpipe.extractor.services.youtube.** {
    public protected <fields>;
    public protected <methods>;
}

-keep class org.schabi.newpipe.extractor.stream.** {
    public protected <fields>;
    public protected <methods>;
}

-keep class org.schabi.newpipe.extractor.downloader.** {
    public protected <fields>;
    public protected <methods>;
}

## Rules for NewPipeExtractor
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.tools.**

# Rhino optional dependencies not available on Android
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
