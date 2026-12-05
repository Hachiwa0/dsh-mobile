pluginManagement {
    repositories {
        // Google Maven 直连镜像（maven.google.com 在本机直连超时，它只是 301 到这里）
        maven("https://dl.google.com/dl/android/maven2") {
            content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google.*"); includeGroupByRegex("androidx.*") }
        }
        // WSL2 + preferIPv6Addresses 下，官方 repo.maven.apache.org / plugins.gradle.org 的真 AAAA 不可达（无全局 IPv6）。
        // 阿里云镜像解析为 v4-mapped 地址（Java 视为 IPv4），与已验证可用的 dl.google.com 同款。见 ENV-BASELINE.md §4。
        maven("https://maven.aliyun.com/repository/public")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://dl.google.com/dl/android/maven2") {
            content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google.*"); includeGroupByRegex("androidx.*") }
        }
        maven("https://maven.aliyun.com/repository/public")
    }
}
rootProject.name = "dsh-mobile"
include(":app")
