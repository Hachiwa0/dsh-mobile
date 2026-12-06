# 本机环境说明（WSL2）

## JDK（构建可复现，B3）

工程已做三层固定（B3 落地后**无需手动 export** 也能开箱构建）：

1. `gradle/gradle-daemon-jvm.properties`：daemon JVM criteria 固定 JDK 21
   （Gradle 8.14.3 起支持；本机装有 JDK 21 则自动探测，没有则自动下载）。
2. `app/build.gradle.kts` 的 `jvmToolchain(21)`：编译固定 JDK 21
   （compileOptions 仍是 17，产出 17 字节码，两者并存合法）。
3. `gradlew` 默认注入 `-Djava.net.preferIPv6Addresses=true`：本机 WSL2 内核上
   IPv4-mapped 回环 socket 收不到连接，客户端必须走 IPv6 回环（::1）连 daemon
   （已显式设置 `JDK_JAVA_OPTIONS` 时尊重用户值）。

如需手动指定（例如 CI 排查）：

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$JAVA_HOME/bin:$PATH"
```

## 原生契约快照（覆盖门禁，B1）

`scripts/native-contract.json` 是原生 `@Remote` 端点与事件全集的快照，CI 上
`scripts/coverage.py` 靠它出覆盖矩阵。**升级 DSH 后必须重跑
`python3 scripts/export-native-contract.py` 并把更新后的快照随升级一起提交**，
否则 CI 门禁比对的是旧契约，新端点/事件会漏登记。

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
