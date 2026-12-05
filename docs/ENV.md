# 本机环境说明（WSL2）

仓库本身不包含任何镜像/代理/IPv6 配置（`settings.gradle.kts` 只用 `google()` + `mavenCentral()`）。
如果你的网络环境访问 `dl.google.com` / `repo.maven.apache.org` 困难，请在本机侧解决，不要把参数提交进仓库。

## WSL2 已验证可用的等价命令

```bash
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 \
JDK_JAVA_OPTIONS="-Djava.net.preferIPv6Addresses=true" \
GRADLE_OPTS="-Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7890 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7890 -Dhttp.nonProxyHosts=localhost|127.0.0.1" \
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleDebug
```

说明：

- `-Djava.net.preferIPv6Addresses=true`：部分 WSL2 内核上 Java 的 IPv4-mapped 回环 socket 收不到连接，客户端进程需要该参数才能连上（single-use）daemon。
- `GRADLE_OPTS` 代理：Gradle 不读取 `http_proxy` 环境变量，代理必须用 JVM 系统属性传入。端口按本机代理（如 mihomo 7890）调整。
- 无代理时可改走镜像：`~/.gradle/init.gradle`（用户级，不进仓库）追加 `maven.aliyun.com` 的 google/public 仓库即可。
- 内存受限机器：`gradle.properties` 已限堆 1536m、关闭并行；如仍 OOM 可临时加 `org.gradle.jvmargs` 覆盖。
