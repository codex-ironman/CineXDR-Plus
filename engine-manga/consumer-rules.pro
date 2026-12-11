# The manga host and the libraries extensions use are a DEX of their own (manga-runtime.jar, an asset), loaded beside
# the app: none of them is kept here. What extensions take from the app itself (Kotlin, AndroidX's preferences) is
# kept by engine-android's rules.
-keep class com.cinexdr.manga.boot.** { *; }
