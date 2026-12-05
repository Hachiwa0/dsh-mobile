# =============================================================================
# S5 release: R8 + shrinkResources rules (dsh-mobile 0.5.0)
# =============================================================================

# ---------- kotlinx.serialization ----------
# @Serializable 类保留类名（JSON 字段名/多态 type 判别依赖）
-keepnames @kotlinx.serialization.Serializable class **

# 生成的 $$serializer 保持完整
-keep,includedescriptorclasses class **$$serializer { *; }

# Companion 里的 serializer(...) 工厂不能被删/改名
-keepclassmembers class ** {
    *** Companion;
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}

# 单例 object 的 serializer（kotlinx.serialization 官方规则）
-if @kotlinx.serialization.Serializable class ** {
    public static ** INSTANCE;
}
-keepclassmembers class <1> {
    public static <1> INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}

-if @kotlinx.serialization.Serializable class ** {
    public static **$Companion Companion;
}
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}

-if @kotlinx.serialization.Serializable class ** {
    public static **$** Companion;
}
-keepclassmembers class <1> {
    public static <1>$** Companion;
}

-if @kotlinx.serialization.Serializable class **$** {
    static **$Companion Companion;
}
-keepclassmembers class <1>$<2> {
    static <1>$<2>$Companion Companion;
}

# ---------- kotlinx.coroutines ----------
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}
-dontwarn kotlinx.coroutines.debug.**
-dontwarn kotlinx.coroutines.debug.internal.**
-dontwarn java.lang.management.ManagementFactory

# ---------- OkHttp / Okio ----------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ---------- Compose / AndroidX ----------
# Compose 由 AGP consumer 规则处理，无需额外 keep；仅补杂项 dontwarn
-dontwarn org.slf4j.**
-dontwarn org.jacoco.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn java.lang.invoke.StringConcatFactory
