# Network libraries use reflection / service loading for crypto providers and algorithms.
-keep class net.schmizz.sshj.** { *; }
-keep class com.hierynomus.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
-dontwarn org.slf4j.**
-dontwarn com.sun.jna.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn okhttp3.internal.platform.**
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
# smbj: mbassador event bus finds handlers by annotation; the EL filter and GSS-API login are unused.
-keep class net.engio.mbassy.** { *; }
-dontwarn javax.el.**
-dontwarn javax.security.auth.login.**
# commons-net creates FTP list parsers by class name.
-keep class org.apache.commons.net.ftp.parser.** { *; }

# smbj-rpc references java.rmi.UnmarshalException (not on Android) only when a DCE/RPC reply is
# malformed; SmbFileSystem catches the resulting LinkageError and reports the share list as failed.
-dontwarn java.rmi.**
