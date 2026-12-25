# XCT Voice v15 hardening — R8 obfuscation.
# App classes (codes.xct.voice.*) are obfuscated except manifest components,
# which R8 keeps automatically. Chaquopy's Java API is reached from native
# code (libchaquopy_java.so) and Python by class name, so it must keep its
# names; everything else shrinks/obfuscates.
-keep class com.chaquo.** { *; }
-keep interface com.chaquo.** { *; }
-dontwarn com.chaquo.**

# Strip source-file/line info from the dex.
-renamesourcefileattribute SourceFile
-keepattributes !SourceFile,!LineNumberTable

# Aggressive repackaging of obfuscated classes.
-repackageclasses ''
-allowaccessmodification
