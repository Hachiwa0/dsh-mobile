pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
// B3 构建可复现：toolchain 自动下载源（foojay）。本机已有 JDK 21 时优先自动探测，缺才下载；
// 供 daemon JVM criteria（gradle-daemon-jvm.properties，JDK 21）与 jvmToolchain(21) 使用。
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "dsh-mobile"
include(":app")
